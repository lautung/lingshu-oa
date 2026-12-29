package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.OaProcessTemplateService;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.repository.ProcessDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批设计器 18/20（#583，ADR 0093/0094/0095，A01/A06/A09/A13）：版本差异报告与正式发布。
 *
 * <p>覆盖：首次发布新增摘要；节点/阈值/分支顺序/审批人/自审策略/表单字段与必填性差异；
 * 发布说明必填与长度、修订/模拟/警告确认核验；发布记录发布人/时间/说明与操作日志；
 * 生成或部署失败不切换（回滚保留原生效版本与草稿）；上传旧包差异、下载原件与导出限制；
 * 导出生成产物与冻结产物一致；多版本重启按冻结证据恢复且不重新解释旧设计；证据不符明确失败。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class TemplateVersionDiffPublishContractTest {

    private static final String FORM_V1 = """
            [{"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
              "props":{"precision":2}},
             {"type":"input","field":"reason","title":"报销事由"}]
            """;
    private static final String FORM_V2 = """
            [{"type":"inputNumber","field":"amount","title":"报销总金额","$required":false,
              "props":{"precision":2}},
             {"type":"input","field":"remark","title":"备注"}]
            """;
    private static final String DESIGN_V1 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"},"selfApproval":{"mode":"DENY"}},
              {"id":"cond_1","type":"CONDITION","name":"金额分流",
               "branches":[
                 {"id":"branch_1","name":"超过 10000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务审批",
                            "approver":{"sourceType":"USER","targetId":5}}]},
                 {"id":"branch_2","name":"超过 5000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"5000"}]}],
                  "nodes":[{"id":"node_3","type":"APPROVAL","name":"复核",
                            "approver":{"sourceType":"USER","targetId":5}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;
    private static final String DESIGN_V2 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审核",
               "approver":{"sourceType":"ROLE","targetId":821},
               "selfApproval":{"mode":"ALLOW"}},
              {"id":"cond_1","type":"CONDITION","name":"金额阈值分流",
               "branches":[
                 {"id":"branch_2","name":"超过 8000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"8000"}]}],
                  "nodes":[
                    {"id":"node_2","type":"APPROVAL","name":"财务审批",
                     "approver":{"sourceType":"USER","targetId":3},
                     "selfApproval":{"mode":"TRANSFER","transferUser":4}},
                    {"id":"node_4","type":"APPROVAL","name":"财务复核",
                     "approver":{"sourceType":"USER","targetId":3}}
                  ]},
                 {"id":"branch_1","name":"超过 3000 元",
                  "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"3000"}]}],
                  "nodes":[]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;
    private static final String DESIGN_RESTORE_V1 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"一级审批",
               "approver":{"sourceType":"DEPT_LEADER"}}
            ]}
            """;
    private static final String DESIGN_RESTORE_V2 = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"node_2","type":"APPROVAL","name":"财务审批",
               "approver":{"sourceType":"USER","targetId":5}}
            ]}
            """;
    private static final String TAMPERED_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"被改写审批",
               "approver":{"sourceType":"DEPT_LEADER"}}
            ]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private OaProcessTemplateService processTemplateService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE id >= 100");
        jdbcTemplate.update("DELETE FROM sys_oper_log WHERE oper_url LIKE ? AND oper_param LIKE ?",
                "/admin/process/processTemplate/publish/%", "%583发布%");
    }

    // ------------------------------------------------------------------
    // A01：首次发布新增摘要 + 发布说明/发布人/时间/操作日志 + 导出与冻结一致
    // ------------------------------------------------------------------

    @Test
    void firstPublishShowsAddedSummaryAndRecordsReleaseNoteOperatorTimeAndOperLog() throws Exception {
        long versionId = saveVisual("首次发布差异模板", DESIGN_V1, FORM_V1);

        JsonNode firstCheck = check(versionId);
        JsonNode diff = firstCheck.path("diff");
        assertTrue(diff.path("firstPublish").asBoolean(), diff.toString());
        assertTrue(diff.path("hasChanges").asBoolean(), diff.toString());
        assertTrue(diff.path("summary").asText().startsWith("首次发布："), diff.toString());
        assertTrue(diff.path("summary").asText().contains("新增 3 个审批节点"), diff.toString());
        assertTrue(diff.path("summary").asText().contains("新增 1 个条件分支节点"), diff.toString());
        assertTrue(diff.path("summary").asText().contains("新增 2 个表单字段"), diff.toString());
        List<String> firstMessages = diffMessages(diff);
        assertTrue(firstMessages.stream().anyMatch(message ->
                message.contains("新增审批节点[部门负责人审批]")
                        && message.contains("部门负责人")), firstMessages.toString());
        assertTrue(firstMessages.stream().anyMatch(message ->
                message.contains("新增条件分支节点[金额分流]")
                        && message.contains("超过 10000 元 → 超过 5000 元")), firstMessages.toString());
        assertTrue(firstMessages.contains("新增表单字段[报销金额(amount)]（必填）"),
                firstMessages.toString());
        assertTrue(firstMessages.contains("新增表单字段[报销事由(reason)]（选填）"),
                firstMessages.toString());

        // 未发布可视化版本可导出生成产物；上传原件下载仅限上传版本。
        byte[] draftExport = exportArtifact(versionId);
        assertTrue(draftExport.length > 0);
        JsonNode originalRejected = getEnvelope("/admin/process/processTemplate/downloadOriginal/" + versionId);
        assertEquals(201, originalRejected.path("code").asInt(), originalRejected.toString());
        assertTrue(originalRejected.path("message").asText().contains("仅上传版本支持下载上传原件"));

        JsonNode simulation = simulate(versionId, 4L, Map.of("amount", "12000"));
        assertTrue(simulation.path("success").asBoolean(), simulation.toString());
        List<String> warnings = warningCodes(versionId);
        String note = "583首次发布：上线报销审批制度";
        JsonNode published = postPublish(versionId, revisionOf(versionId), note, warnings);
        assertEquals(200, published.path("code").asInt(), published.toString());

        Map<String, Object> publication = jdbcTemplate.queryForMap(
                "SELECT published_by, release_note, simulation_id, content_fingerprint, "
                        + "artifact_path, artifact_sha256, create_time "
                        + "FROM oa_process_template_publication WHERE process_template_id = ?",
                versionId);
        assertEquals(1L, ((Number) publication.get("published_by")).longValue());
        assertEquals(note, String.valueOf(publication.get("release_note")));
        assertNotNull(publication.get("simulation_id"));
        assertEquals(64, String.valueOf(publication.get("content_fingerprint")).length());
        assertNotNull(publication.get("create_time"));
        assertEquals(jdbcTemplate.queryForObject(
                        "SELECT MAX(id) FROM oa_process_template_simulation "
                                + "WHERE process_template_id = ? AND success = 1",
                        Long.class, versionId),
                ((Number) publication.get("simulation_id")).longValue());

        // 导出内容与冻结产物一致（草稿确定性生成产物与发布冻结产物字节相同）。
        byte[] frozen = Files.readAllBytes(artifactPath(publication));
        assertArrayEquals(draftExport, frozen);
        assertArrayEquals(frozen, exportArtifact(versionId));
        assertEquals(String.valueOf(publication.get("artifact_sha256")), sha256Hex(frozen));

        // 操作日志记录发布说明与操作人。
        Map<String, Object> operLog = jdbcTemplate.queryForMap(
                "SELECT oper_name, oper_param, result_code FROM sys_oper_log "
                        + "WHERE title = '审批模板·发布' AND oper_url = ? ORDER BY id DESC LIMIT 1",
                "/admin/process/processTemplate/publish/" + versionId);
        assertFalse(String.valueOf(operLog.get("oper_name")).isBlank());
        assertEquals("管理员", String.valueOf(operLog.get("oper_name")));
        assertTrue(String.valueOf(operLog.get("oper_param")).contains(note),
                String.valueOf(operLog.get("oper_param")));
        assertEquals(200, ((Number) operLog.get("result_code")).intValue());
    }

    // ------------------------------------------------------------------
    // A13：第二版差异报告覆盖节点/阈值/顺序/审批人/自审策略/表单必填性
    // ------------------------------------------------------------------

    @Test
    void revisionDiffReportsNodesThresholdsBranchOrderApproversSelfApprovalAndFormChanges()
            throws Exception {
        long v1 = saveVisual("版本差异基线模板", DESIGN_V1, FORM_V1);
        JsonNode v1Run = simulate(v1, 4L, Map.of("amount", "12000"));
        assertTrue(v1Run.path("success").asBoolean(), v1Run.toString());
        assertEquals(200, postPublish(v1, revisionOf(v1), "583发布：V1 基线",
                warningCodes(v1)).path("code").asInt());
        Long templateId = templateOf(v1);

        ProcessTemplate revision = processTemplateService.createRevision(templateId);
        long v2 = revision.getId();
        updateVisual(v2, "版本差异修订模板", DESIGN_V2, FORM_V2);

        JsonNode v2Check = check(v2);
        JsonNode diff = v2Check.path("diff");
        assertFalse(diff.path("firstPublish").asBoolean(true), diff.toString());
        assertEquals(1, diff.path("baselineVersionNo").asInt());
        assertEquals(2, diff.path("candidateVersionNo").asInt());
        assertTrue(diff.path("hasChanges").asBoolean(), diff.toString());
        assertTrue(diff.path("summary").asText().contains("与 V1 相比"), diff.toString());
        List<String> messages = diffMessages(diff);

        assertTrue(messages.contains("审批节点改名：[部门负责人审批] 改为 [部门负责人审核]"),
                messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.startsWith("新增审批节点[财务复核]")), messages.toString());
        assertTrue(messages.contains("删除审批节点[复核]"), messages.toString());
        assertTrue(messages.contains("条件分支节点改名：[金额分流] 改为 [金额阈值分流]"),
                messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("分支顺序变化：条件分支节点[金额阈值分流]")
                        && message.contains("从「超过 10000 元 → 超过 5000 元」")
                        && message.contains("调整为「超过 8000 元 → 超过 3000 元」")),
                messages.toString());
        assertTrue(messages.contains("条件分支改名：条件分支节点[金额阈值分流]的[超过 10000 元]改为[超过 3000 元]"),
                messages.toString());
        assertTrue(messages.contains("条件分支改名：条件分支节点[金额阈值分流]的[超过 5000 元]改为[超过 8000 元]"),
                messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("条件阈值变化：条件分支节点[金额阈值分流]分支[超过 3000 元]")
                        && message.contains("字段[报销总金额(amount)]")
                        && message.contains("从「大于 10000」改为「大于 3000」")),
                messages.toString());
        assertTrue(messages.stream().anyMatch(message ->
                message.contains("条件阈值变化：条件分支节点[金额阈值分流]分支[超过 8000 元]")
                        && message.contains("从「大于 5000」改为「大于 8000」")),
                messages.toString());
        assertTrue(messages.contains("审批人变化：审批节点[部门负责人审核]从「部门负责人」改为「角色（审批角色）」"),
                messages.toString());
        assertTrue(messages.contains("审批人变化：审批节点[财务审批]从「指定人员（小叶）」改为「指定人员（张三）」"),
                messages.toString());
        assertTrue(messages.contains("自审策略变化：审批节点[部门负责人审核]从「禁止自审」改为「允许自审」"),
                messages.toString());
        assertTrue(messages.contains("自审策略变化：审批节点[财务审批]从「禁止自审」改为「转交指定人员（李四）」"),
                messages.toString());
        assertTrue(messages.contains("表单字段[amount]标题从「报销金额」改为「报销总金额」"),
                messages.toString());
        assertTrue(messages.contains("表单字段[报销总金额(amount)]由必填改为选填"), messages.toString());
        assertTrue(messages.contains("删除表单字段[报销事由(reason)]"), messages.toString());
        assertTrue(messages.contains("新增表单字段[备注(remark)]（选填）"), messages.toString());

        JsonNode v2Run = simulate(v2, 4L, Map.of("amount", "9000"));
        assertTrue(v2Run.path("success").asBoolean(), v2Run.toString());
        assertEquals(200, postPublish(v2, revisionOf(v2), "583发布：调整金额门槛与自审转交",
                warningCodes(v2)).path("code").asInt());

        // 切换后新修订的差异基线变为当前生效的 V2；原 V1 仍为已发布历史。
        ProcessTemplate v3 = processTemplateService.createRevision(templateId);
        JsonNode v3Diff = check(v3.getId()).path("diff");
        assertFalse(v3Diff.path("firstPublish").asBoolean(true), v3Diff.toString());
        assertEquals(2, v3Diff.path("baselineVersionNo").asInt());
        assertFalse(v3Diff.path("hasChanges").asBoolean(true), v3Diff.toString());
        assertTrue(v3Diff.path("summary").asText().contains("无业务变化"), v3Diff.toString());
        assertEquals(1, statusOf(v1));
        assertEquals(v2, currentVersionId(templateId));
    }

    // ------------------------------------------------------------------
    // A09：上传旧包兼容（差异、发布说明、下载原件、导出限制）
    // ------------------------------------------------------------------

    @Test
    void uploadTemplateSupportsDiffReleaseNoteDownloadOriginalAndRejectsGeneratedExport()
            throws Exception {
        byte[] oldZip = singleTaskZip("uploadDiffKey", "上传审批");
        byte[] newZip = singleTaskZip("uploadDiffKey", "上传复核");
        long v1 = saveUpload("上传旧包差异模板", "uploadDiffKey", oldZip, FORM_V1);
        assertEquals(200, postPublish(v1, revisionOf(v1), "583发布：上传旧包首版",
                List.of()).path("code").asInt());

        byte[] downloadedV1 = downloadOriginal(v1);
        assertArrayEquals(oldZip, downloadedV1);
        JsonNode exportRejected = getEnvelope("/admin/process/processTemplate/exportArtifact/" + v1);
        assertEquals(201, exportRejected.path("code").asInt(), exportRejected.toString());
        assertTrue(exportRejected.path("message").asText().contains("仅可视化版本支持导出生成产物"));

        Long templateId = templateOf(v1);
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        var uploaded = processTemplateService.uploadProcessDefinition(
                new MockMultipartFile("file", "uploadDiffKey.zip", "application/zip", newZip));
        updateUpload(v2.getId(), "上传旧包差异修订", uploaded.processDefinitionPath(),
                uploaded.processDefinitionKey(), FORM_V2);
        jdbcTemplate.update("INSERT INTO oa_process_approver_rule "
                + "(process_template_id, task_definition_key, source_type, target_id, is_deleted) "
                + "VALUES (?, 'approval', 'ROLE', 821, 0)", v2.getId());

        JsonNode diff = check(v2.getId()).path("diff");
        assertFalse(diff.path("firstPublish").asBoolean(true), diff.toString());
        assertEquals(1, diff.path("baselineVersionNo").asInt());
        List<String> messages = diffMessages(diff);
        assertTrue(messages.contains("上传流程 zip 已更换（流程定义 key：uploadDiffKey）"),
                messages.toString());
        assertTrue(messages.contains("审批节点改名：[上传审批] 改为 [上传复核]"), messages.toString());
        assertTrue(messages.contains("审批人变化：审批节点[上传复核]从「BPMN 写死（zhangsan）」改为「角色（审批角色）」"),
                messages.toString());
        assertTrue(messages.contains("表单字段[报销总金额(amount)]由必填改为选填"), messages.toString());
        assertTrue(messages.contains("删除表单字段[报销事由(reason)]"), messages.toString());
        assertTrue(messages.contains("新增表单字段[备注(remark)]（选填）"), messages.toString());

        assertEquals(200, postPublish(v2.getId(), revisionOf(v2.getId()), "583发布：上传旧包第二版",
                List.of()).path("code").asInt());
        assertArrayEquals(newZip, downloadOriginal(v2.getId()));
        assertEquals("583发布：上传旧包第二版", jdbcTemplate.queryForObject(
                "SELECT release_note FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v2.getId()));
    }

    // ------------------------------------------------------------------
    // 发布校验：发布说明必填/长度、修订、模拟依据、警告确认；失败回退不切换
    // ------------------------------------------------------------------

    @Test
    void publishValidatesReleaseNoteRevisionWarningsAndRollsBackOnFailure() throws Exception {
        long v1 = saveVisual("发布校验与回退模板", DESIGN_V1, FORM_V1);
        JsonNode run = simulate(v1, 4L, Map.of("amount", "12000"));
        assertTrue(run.path("success").asBoolean(), run.toString());
        List<String> warnings = warningCodes(v1);
        assertFalse(warnings.isEmpty(), "V1 应存在未覆盖分支警告");

        Map<String, Object> missingNote = publishBody(revisionOf(v1), null, warnings);
        assertEquals(201, postPublishBody(v1, missingNote).path("code").asInt());
        assertEquals("发布说明不能为空", postPublishBody(v1, missingNote).path("message").asText());
        assertEquals("发布说明不能为空",
                postPublish(v1, revisionOf(v1), "   ", warnings).path("message").asText());
        JsonNode tooLong = postPublish(v1, revisionOf(v1), "长".repeat(501), warnings);
        assertEquals(201, tooLong.path("code").asInt(), tooLong.toString());
        assertTrue(tooLong.path("message").asText().contains("发布说明过长"), tooLong.toString());

        JsonNode stale = postPublish(v1, revisionOf(v1) + 5, "583发布：过期修订", warnings);
        assertEquals(201, stale.path("code").asInt(), stale.toString());
        assertTrue(stale.path("message").asText().contains("已被其他管理员更新"), stale.toString());

        JsonNode unconfirmed = postPublish(v1, revisionOf(v1), "583发布：未确认警告", List.of());
        assertEquals(201, unconfirmed.path("code").asInt(), unconfirmed.toString());
        assertTrue(unconfirmed.path("message").asText().contains("未确认的风险警告"), unconfirmed.toString());
        assertEquals(0, statusOf(v1));
        assertEquals(0L, publicationCount(v1));

        assertEquals(200, postPublish(v1, revisionOf(v1), "583发布：V1 生效", warnings).path("code").asInt());
        Long templateId = templateOf(v1);
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        String changedDesign = DESIGN_V1.replace("部门负责人审批", "部门负责人复核");
        updateVisual(v2.getId(), "发布回退模板", changedDesign, FORM_V1);
        JsonNode v2Run = simulate(v2.getId(), 4L, Map.of("amount", "12000"));
        assertTrue(v2Run.path("success").asBoolean(), v2Run.toString());
        List<String> v2Warnings = warningCodes(v2.getId());
        int v2Revision = revisionOf(v2.getId());

        jdbcTemplate.execute("ALTER TABLE oa_process_template_publication "
                + "ADD CONSTRAINT fail_publication_583 CHECK (release_note <> '失败回退测试')");
        try {
            assertThrows(RuntimeException.class, () -> processTemplateService.publish(
                    v2.getId(), v2Revision, v2Warnings, 1L, "失败回退测试"));
        } finally {
            jdbcTemplate.execute("ALTER TABLE oa_process_template_publication "
                    + "DROP CONSTRAINT IF EXISTS fail_publication_583");
        }

        assertEquals(v1, currentVersionId(templateId), "发布失败不得切换当前生效版本");
        assertEquals(0, statusOf(v2.getId()), "发布失败保留未发布版本");
        assertEquals(0L, publicationCount(v2.getId()), "发布失败不得留下发布记录");
        assertEquals("583发布：V1 生效", jdbcTemplate.queryForObject(
                "SELECT release_note FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v1));
        assertEquals(changedDesign, jdbcTemplate.queryForObject(
                "SELECT design_definition FROM oa_process_template WHERE id = ?",
                String.class, v2.getId()));
        assertEquals(1, statusOf(v1));

        // 失败后修复即可按正常流程发布并切换。
        assertEquals(200, postPublish(v2.getId(), revisionOf(v2.getId()), "583发布：失败回退后恢复",
                warningCodes(v2.getId())).path("code").asInt());
        assertEquals(v2.getId(), currentVersionId(templateId));
        assertEquals(1, statusOf(v2.getId()));
        assertEquals("583发布：失败回退后恢复", jdbcTemplate.queryForObject(
                "SELECT release_note FROM oa_process_template_publication WHERE process_template_id = ?",
                String.class, v2.getId()));
        assertEquals(1, statusOf(v1));
    }

    // ------------------------------------------------------------------
    // A09：重启按冻结证据恢复、不重新解释旧设计、证据不符明确失败
    // ------------------------------------------------------------------

    @Test
    void restartRestoresFrozenArtifactsWithoutReinterpretingDesignAndRejectsTamperedEvidence()
            throws Exception {
        long v1 = saveVisual("重启恢复模板", DESIGN_RESTORE_V1, FORM_V1);
        assertTrue(simulate(v1, 4L, Map.of("amount", "100")).path("success").asBoolean());
        assertEquals(200, postPublish(v1, revisionOf(v1), "583发布：V1",
                warningCodes(v1)).path("code").asInt());
        Long templateId = templateOf(v1);
        ProcessTemplate v2 = processTemplateService.createRevision(templateId);
        updateVisual(v2.getId(), "重启恢复模板二版", DESIGN_RESTORE_V2, FORM_V1);
        assertTrue(simulate(v2.getId(), 4L, Map.of("amount", "100")).path("success").asBoolean());
        assertEquals(200, postPublish(v2.getId(), revisionOf(v2.getId()), "583发布：V2",
                warningCodes(v2.getId())).path("code").asInt());

        Map<String, Object> pub1 = publicationRow(v1);
        Map<String, Object> pub2 = publicationRow(v2.getId());
        byte[] frozen1 = Files.readAllBytes(artifactPath(pub1));
        byte[] frozen2 = Files.readAllBytes(artifactPath(pub2));
        assertArrayEquals(frozen1, exportArtifact(v1));
        assertArrayEquals(frozen2, exportArtifact(v2.getId()));

        // 直接改写已发布版本的 design_definition（模拟记录漂移）：恢复与导出都不得重新解释旧设计。
        jdbcTemplate.update("UPDATE oa_process_template SET design_definition = ? WHERE id IN (?, ?)",
                TAMPERED_DESIGN, v1, v2.getId());
        assertArrayEquals(frozen1, exportArtifact(v1), "已发布版本导出必须返回冻结产物");
        assertArrayEquals(frozen2, exportArtifact(v2.getId()));

        String oldDefinition1 = String.valueOf(pub1.get("process_definition_id"));
        String oldDefinition2 = String.valueOf(pub2.get("process_definition_id"));
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE id IN (1, 2)");
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);

        assertEquals(2, processTemplateService.restorePublished());
        Map<String, Object> restored1 = publicationRow(v1);
        Map<String, Object> restored2 = publicationRow(v2.getId());
        assertNotEquals(oldDefinition1, String.valueOf(restored1.get("process_definition_id")));
        assertNotEquals(oldDefinition2, String.valueOf(restored2.get("process_definition_id")));
        assertNotNull(restored1.get("deployment_id"));
        assertNotNull(restored2.get("deployment_id"));
        assertEquals(String.valueOf(pub1.get("artifact_path")), String.valueOf(restored1.get("artifact_path")));
        assertEquals(String.valueOf(pub1.get("artifact_sha256")), String.valueOf(restored1.get("artifact_sha256")));

        assertEquals("visual_" + v1 + "_v1", String.valueOf(restored1.get("process_definition_key")));
        assertEquals("visual_" + v2.getId() + "_v2", String.valueOf(restored2.get("process_definition_key")));
        String bpmn1 = deployedBpmn(restored1);
        String bpmn2 = deployedBpmn(restored2);
        assertTrue(bpmn1.contains("一级审批"), bpmn1);
        assertFalse(bpmn1.contains("被改写审批"), bpmn1);
        assertTrue(bpmn2.contains("部门负责人审批"), bpmn2);
        assertTrue(bpmn2.contains("财务审批"), bpmn2);
        assertFalse(bpmn2.contains("被改写审批"), bpmn2);
        assertEquals(String.valueOf(restored1.get("artifact_path")),
                deploymentName(restored1));
        assertEquals(String.valueOf(restored2.get("artifact_path")),
                deploymentName(restored2));

        // 证据不符：冻结产物被篡改 -> 导出与恢复都明确失败，恢复事务回滚不改写已回填绑定。
        Path artifact2 = artifactPath(pub2);
        Files.write(artifact2, new byte[]{9, 9, 9}, StandardOpenOption.TRUNCATE_EXISTING);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        RuntimeException tampered = assertThrows(RuntimeException.class,
                () -> processTemplateService.restorePublished());
        assertTrue(tampered.getMessage().contains("切库恢复停止"), tampered.getMessage());
        assertTrue(tampered.getMessage().contains("发布流程 zip 缺失或内容已变化"), tampered.getMessage());
        assertEquals(String.valueOf(restored1.get("process_definition_id")),
                String.valueOf(publicationRow(v1).get("process_definition_id")),
                "恢复失败必须回滚已处理版本的绑定写入");
        JsonNode exportTampered = getEnvelope("/admin/process/processTemplate/exportArtifact/" + v2.getId());
        assertEquals(201, exportTampered.path("code").asInt(), exportTampered.toString());
        assertTrue(exportTampered.path("message").asText().contains("发布流程 zip 缺失或内容已变化"),
                exportTampered.toString());

        // 还原冻结产物后恢复成功；发布记录校验值被篡改同样明确失败。
        Files.write(artifact2, frozen2, StandardOpenOption.TRUNCATE_EXISTING);
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", "0".repeat(64), v1);
        RuntimeException mismatched = assertThrows(RuntimeException.class,
                () -> processTemplateService.restorePublished());
        assertTrue(mismatched.getMessage().contains("切库恢复停止"), mismatched.getMessage());
        jdbcTemplate.update("UPDATE oa_process_template_publication SET artifact_sha256 = ? "
                + "WHERE process_template_id = ?", String.valueOf(pub1.get("artifact_sha256")), v1);

        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        assertEquals(2, processTemplateService.restorePublished());
        assertArrayEquals(frozen2, exportArtifact(v2.getId()));
        assertEquals(1, repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("visual_" + v1 + "_v1").count());
        assertEquals(1, repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("visual_" + v2.getId() + "_v2").count());
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private long saveVisual(String name, String design, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
    }

    private void updateVisual(long versionId, String name, String design, String formProps)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revisionOf(versionId));
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private long saveUpload(String name, String key, byte[] zip, String formProps) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "UPLOAD");
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
        var uploaded = processTemplateService.uploadProcessDefinition(
                new MockMultipartFile("file", key + ".zip", "application/zip", zip));
        updateUpload(versionId, name, uploaded.processDefinitionPath(),
                uploaded.processDefinitionKey(), formProps);
        return versionId;
    }

    private void updateUpload(long versionId, String name, String path, String key, String formProps)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revisionOf(versionId));
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "UPLOAD");
        body.put("processDefinitionPath", path);
        body.put("processDefinitionKey", key);
        body.put("formProps", formProps);
        body.put("formOptions", "{}");
        mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private JsonNode simulate(long versionId, long applicantId, Map<String, Object> testData)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data");
    }

    private JsonNode check(long versionId) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
    }

    private List<String> warningCodes(long versionId) throws Exception {
        List<String> codes = new ArrayList<>();
        for (JsonNode warning : check(versionId).path("warnings")) {
            codes.add(warning.path("code").asText());
        }
        return codes;
    }

    private static List<String> diffMessages(JsonNode diff) {
        List<String> messages = new ArrayList<>();
        for (JsonNode item : diff.path("items")) {
            messages.add(item.path("message").asText());
        }
        return messages;
    }

    private Map<String, Object> publishBody(int revision, String releaseNote, List<String> warnings) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision);
        if (releaseNote != null) {
            body.put("releaseNote", releaseNote);
        }
        if (warnings != null && !warnings.isEmpty()) {
            body.put("confirmedWarnings", warnings);
        }
        return body;
    }

    private JsonNode postPublish(long versionId, int revision, String releaseNote,
                                 List<String> warnings) throws Exception {
        return postPublishBody(versionId, publishBody(revision, releaseNote, warnings));
    }

    private JsonNode postPublishBody(long versionId, Map<String, Object> body) throws Exception {
        String response = mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private JsonNode getEnvelope(String path) throws Exception {
        String response = mockMvc.perform(get(path).header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private byte[] exportArtifact(long versionId) throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/process/processTemplate/exportArtifact/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals("application/zip", result.getResponse().getContentType());
        assertTrue(result.getResponse().getHeader("Content-Disposition").contains("attachment"));
        assertTrue(result.getResponse().getHeader("Content-Disposition").contains(".zip"));
        return result.getResponse().getContentAsByteArray();
    }

    private byte[] downloadOriginal(long versionId) throws Exception {
        MvcResult result = mockMvc.perform(get("/admin/process/processTemplate/downloadOriginal/" + versionId)
                        .header("token", adminToken()))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals("application/zip", result.getResponse().getContentType());
        assertTrue(result.getResponse().getHeader("Content-Disposition").contains("attachment"));
        return result.getResponse().getContentAsByteArray();
    }

    private Map<String, Object> publicationRow(long versionId) {
        return jdbcTemplate.queryForMap(
                "SELECT process_template_id, artifact_path, artifact_sha256, process_definition_key, "
                        + "deployment_id, process_definition_id, release_note "
                        + "FROM oa_process_template_publication WHERE process_template_id = ?",
                versionId);
    }

    private static Path artifactPath(Map<String, Object> publication) {
        return Path.of("target/test-process-definitions")
                .resolve(String.valueOf(publication.get("artifact_path"))).toAbsolutePath();
    }

    private String deployedBpmn(Map<String, Object> publication) throws IOException {
        String definitionId = String.valueOf(publication.get("process_definition_id"));
        String deploymentId = String.valueOf(publication.get("deployment_id"));
        ProcessDefinition definition = repositoryService.getProcessDefinition(definitionId);
        assertNotNull(definition, "恢复后应存在流程定义 " + definitionId);
        try (InputStream stream = repositoryService.getResourceAsStream(
                deploymentId, definition.getResourceName())) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String deploymentName(Map<String, Object> publication) {
        return repositoryService.createDeploymentQuery()
                .deploymentId(String.valueOf(publication.get("deployment_id")))
                .singleResult().getName();
    }

    private int revisionOf(long versionId) {
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        return revision == null ? 0 : revision;
    }

    private int statusOf(long versionId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        return status == null ? -1 : status;
    }

    private long publicationCount(long versionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process_template_publication WHERE process_template_id = ?",
                Long.class, versionId);
        return count == null ? 0L : count;
    }

    private Long templateOf(long versionId) {
        return jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
    }

    private Long currentVersionId(Long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM oa_process_template_def WHERE id = ?",
                Long.class, templateId);
    }

    private String adminToken() {
        Long adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(adminId, "admin");
    }

    private static String sha256Hex(byte[] content) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(content));
    }

    private static byte[] singleTaskZip(String processDefinitionKey, String taskName) throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://bpmn.io/schema/bpmn">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approval" name="%s" activiti:assignee="zhangsan"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approval"/>
                    <sequenceFlow id="flow2" sourceRef="approval" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processDefinitionKey, taskName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("approval.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
