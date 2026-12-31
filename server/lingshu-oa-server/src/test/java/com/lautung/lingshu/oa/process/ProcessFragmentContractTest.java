package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.fragment.ProcessFragmentService;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批流程片段合同（#609，审批二期 P8a）：
 * <ul>
 *   <li>保存、列表、修改、删除片段与非片段模板设计隔离，权限沿用模板设计权限（add/edit）；</li>
 *   <li>两个模板插入同一片段得到全新标识的独立副本，分别修改后互不影响，原片段也不变；</li>
 *   <li>插入后按目标模板重新校验（三层嵌套等），遵守已发布版本冻结与旧模拟失效；</li>
 *   <li>插入后的副本步骤在同一审批实例内顺序执行，不产生子流程。</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_process_fragment_609;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class ProcessFragmentContractTest {

    private static final String API = "/admin/process/processTemplate/fragments";
    private static final String PREFIX = "t609";

    private static final long DEPT = 6090L;
    private static final long APPLICANT = 60901L;
    private static final long APPROVER_A = 60902L;
    private static final long APPROVER_B = 60903L;
    private static final long APPROVER_C = 60904L;
    private static final long PAGE_ONLY_USER = 60911L;
    private static final long EDITOR_USER = 60912L;
    private static final long ADDER_USER = 60913L;
    private static final long SIM_ONLY_USER = 60914L;
    private static final long ROLE_PAGE_ONLY = 6091L;
    private static final long ROLE_EDITOR = 6092L;
    private static final long ROLE_ADDER = 6093L;
    private static final long ROLE_SIM_ONLY = 6094L;

    private static final String APPROVAL_A = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\","
            + "\"type\":\"APPROVAL\",\"name\":\"部门初审\","
            + "\"approver\":{\"sourceType\":\"USER\",\"targetId\":" + APPROVER_A + "}}]}";

    private static final String APPROVAL_B = "{\"version\":1,\"nodes\":["
            + "{\"id\":\"node_1\",\"type\":\"APPROVAL\",\"name\":\"部门初审\","
            + "\"approver\":{\"sourceType\":\"USER\",\"targetId\":" + APPROVER_A + "}},"
            + "{\"id\":\"node_2\",\"type\":\"APPROVAL\",\"name\":\"总经理审批\","
            + "\"approver\":{\"sourceType\":\"USER\",\"targetId\":" + APPROVER_B + "}}]}";

    /** 含节点配置（审批人/备用审批人/自审策略/会签/时限），用于验证复制完整性。 */
    private static final String CONFIG_FRAGMENT = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"财务复核",
               "approver":{"sourceType":"USER","targetId":60903},
               "backupApprover":{"sourceType":"USER","targetId":60904},
               "selfApproval":{"mode":"TRANSFER","transferUser":60902},
               "approvalMode":"COUNTERSIGN","timeLimitHours":24,
               "position":{"x":10,"y":20}},
              {"id":"node_2","type":"APPROVAL","name":"出纳复核",
               "approver":{"sourceType":"USER","targetId":60904},
               "position":{"x":10,"y":60}}
            ]}
            """;

    private static final String EXEC_FRAGMENT = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"财务复核",
               "approver":{"sourceType":"USER","targetId":60903}},
              {"id":"node_2","type":"APPROVAL","name":"出纳复核",
               "approver":{"sourceType":"USER","targetId":60904}}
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
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, "
                + "status, is_deleted) VALUES (?, 0, ?, 't609部门', 1, 1, 0)",
                DEPT, ",0," + DEPT + ",");
        insertUser(APPLICANT, "t609-applicant", "t609申请人", DEPT);
        insertUser(APPROVER_A, "t609-approver-a", "t609审批人甲", DEPT);
        insertUser(APPROVER_B, "t609-approver-b", "t609审批人乙", DEPT);
        insertUser(APPROVER_C, "t609-approver-c", "t609审批人丙", DEPT);
        insertUser(PAGE_ONLY_USER, "t609-page-only", "t609仅页面用户", DEPT);
        insertUser(EDITOR_USER, "t609-editor", "t609设计用户", DEPT);
        insertUser(ADDER_USER, "t609-adder", "t609新增用户", DEPT);
        insertUser(SIM_ONLY_USER, "t609-sim-only", "t609仅模拟用户", DEPT);
    }

    @AfterEach
    void cleanup() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        resetFixtures();
    }

    @Test
    void savesListsUpdatesDeletesFragmentsAndEnforcesDesignPermissions() throws Exception {
        String admin = adminToken();
        String definition = CONFIG_FRAGMENT;

        JsonNode created = saveFragmentRaw("t609财务复核片段", definition, admin);
        assertEquals(200, created.path("code").asInt(), created.toString());
        long fragmentId = created.path("data").path("id").asLong();
        assertEquals("t609财务复核片段", created.path("data").path("name").asText());
        String normalizedDefinition = normalized(definition);
        assertEquals(normalizedDefinition, created.path("data").path("definition").asText());
        assertEquals("2 个审批节点", created.path("data").path("summary").asText());
        assertEquals(normalizedDefinition, jdbcTemplate.queryForObject(
                "SELECT definition FROM oa_process_fragment WHERE id = ?", String.class, fragmentId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_fragment WHERE id = ? "
                + "AND is_deleted = 0", fragmentId));

        JsonNode list = listFragments(admin);
        assertEquals(200, list.path("code").asInt(), list.toString());
        JsonNode records = list.path("data").path("records");
        assertTrue(containsFragment(records, fragmentId));
        JsonNode listed = fragmentById(records, fragmentId);
        assertFalse(listed.has("definition"));
        assertEquals("2 个审批节点", listed.path("summary").asText());
        assertEquals(normalizedDefinition, fragmentDetailData(fragmentId, admin)
                .path("definition").asText());

        // 修改片段本身不改变任何已保存模板（此处分片尚无模板引用，更新名称与定义成功）。
        String updatedDefinition = CONFIG_FRAGMENT.replace("财务复核", "财务复审");
        JsonNode updated = updateFragmentRaw(fragmentId, "t609财务复审片段", updatedDefinition, admin);
        assertEquals(200, updated.path("code").asInt(), updated.toString());
        assertEquals("t609财务复审片段", updated.path("data").path("name").asText());
        assertEquals(normalized(updatedDefinition), fragmentDetailData(fragmentId, admin)
                .path("definition").asText());

        // 非法内容 201 命名拒绝：空片段、结构损坏、并行节点、条件缺少默认分支。
        expectCode(post(API).header("token", admin).contentType(MediaType.APPLICATION_JSON)
                .content(fragmentBody("t609空", "{\"version\":1,\"nodes\":[]}")), 201);
        expectCode(post(API).header("token", admin).contentType(MediaType.APPLICATION_JSON)
                .content(fragmentBody("t609坏", "{broken")), 201);
        String parallel = "{\"version\":1,\"nodes\":[{\"id\":\"par_1\",\"type\":\"PARALLEL\","
                + "\"name\":\"并行\",\"paths\":[]}]}";
        JsonNode parallelError = saveFragmentRaw("t609并行", parallel, admin);
        assertEquals(201, parallelError.path("code").asInt());
        assertEquals("流程片段只支持连续审批节点或条件分支",
                parallelError.path("message").asText());
        String noDefault = "{\"version\":1,\"nodes\":[{\"id\":\"cond_1\",\"type\":\"CONDITION\","
                + "\"name\":\"金额分流\",\"branches\":[{\"id\":\"branch_1\",\"name\":\"大额\","
                + "\"groups\":[{\"conditions\":[{\"field\":\"amount\",\"operator\":\"GT\","
                + "\"value\":\"1\"}]}],\"nodes\":[]}]}]}";
        JsonNode defaultError = saveFragmentRaw("t609缺默认", noDefault, admin);
        assertEquals(201, defaultError.path("code").asInt());
        assertEquals("条件分支节点[金额分流]缺少默认分支", defaultError.path("message").asText());

        // 权限矩阵：页面只读可列片段，不能写入；add/edit 设计权限可保存/修改/删除；
        // 仅模拟权限不能写入。
        grantBackoffice(ROLE_PAGE_ONLY, PAGE_ONLY_USER, "t609-page-only",
                "/system/processSet/processTemplate", null);
        grantBackoffice(ROLE_EDITOR, EDITOR_USER, "t609-editor",
                "/system/processSet/processTemplate", "process:template:edit");
        grantBackoffice(ROLE_ADDER, ADDER_USER, "t609-adder",
                "/system/processSet/processTemplate", "process:template:add");
        grantBackoffice(ROLE_SIM_ONLY, SIM_ONLY_USER, "t609-sim-only",
                "/system/processSet/processTemplate", "process:template:simulate");
        String pageOnly = authTokens.token(PAGE_ONLY_USER, "t609-page-only");
        String editor = authTokens.token(EDITOR_USER, "t609-editor");
        String adder = authTokens.token(ADDER_USER, "t609-adder");
        String simOnly = authTokens.token(SIM_ONLY_USER, "t609-sim-only");

        assertTrue(containsFragment(listRecords(listFragments(pageOnly)), fragmentId));
        assertEquals(normalized(updatedDefinition), fragmentDetailData(fragmentId, pageOnly)
                .path("definition").asText());
        expectCode(post(API).header("token", pageOnly).contentType(MediaType.APPLICATION_JSON)
                .content(fragmentBody("t609越权", definition)), 205);
        expectCode(put(API + "/" + fragmentId).header("token", pageOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(fragmentBody("t609越权", definition)), 205);
        expectCode(delete(API + "/" + fragmentId).header("token", pageOnly), 205);
        expectCode(post(API + "/" + fragmentId + "/insert").header("token", pageOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content(insertBody(APPROVAL_A, null, null)), 205);
        expectCode(post(API).header("token", simOnly).contentType(MediaType.APPLICATION_JSON)
                .content(fragmentBody("t609越权", definition)), 205);
        expectCode(delete(API + "/" + fragmentId).header("token", simOnly), 205);

        JsonNode editorSaved = saveFragmentRaw("t609设计保存", definition, editor);
        assertEquals(200, editorSaved.path("code").asInt(), editorSaved.toString());
        long editorFragmentId = editorSaved.path("data").path("id").asLong();
        JsonNode adderSaved = saveFragmentRaw("t609新增保存", definition, adder);
        assertEquals(200, adderSaved.path("code").asInt(), adderSaved.toString());
        long adderFragmentId = adderSaved.path("data").path("id").asLong();
        // 任一设计权限都可把片段插入到尚未保存的新模板设计（纯转换，不落库）。
        JsonNode insertedByAdder = insertFragmentRaw(adderFragmentId, APPROVAL_A, null, null, adder);
        assertEquals(200, insertedByAdder.path("code").asInt(), insertedByAdder.toString());
        JsonNode insertedByEditor = insertFragmentRaw(editorFragmentId, APPROVAL_A, "node_1",
                null, editor);
        assertEquals(200, insertedByEditor.path("code").asInt(), insertedByEditor.toString());

        // 删除片段：软删后列表不再出现；再次删除明确 201。
        expectCode(delete(API + "/" + fragmentId).header("token", admin), 200);
        assertFalse(containsFragment(listRecords(listFragments(admin)), fragmentId));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_fragment WHERE id = ? "
                + "AND is_deleted = 1", fragmentId));
        JsonNode missing = deleteFragmentRaw(fragmentId, admin);
        assertEquals(201, missing.path("code").asInt());
        assertEquals("流程片段不存在", missing.path("message").asText());
    }

    @Test
    void twoTemplatesInsertSameFragmentAsIndependentCopiesAndModifyIndependently() throws Exception {
        String admin = adminToken();
        long fragmentId = saveFragment("t609配置片段", CONFIG_FRAGMENT, admin);
        String originalFragment = fragmentDetailData(fragmentId, admin)
                .path("definition").asText();

        long templateA = saveVisual("t609模板甲", APPROVAL_A);
        long templateB = saveVisual("t609模板乙", APPROVAL_B);

        JsonNode insertA = insertFragmentRaw(fragmentId, APPROVAL_A, "node_1", templateA, admin);
        assertEquals(200, insertA.path("code").asInt(), insertA.toString());
        String designA = insertA.path("data").path("designDefinition").asText();
        List<String> insertedA = insertedNodeIds(insertA);
        assertEquals(2, insertedA.size());
        assertTrue(insertedA.stream().noneMatch(id -> id.equals("node_1")
                || id.equals("node_2")));
        assertEquals(List.of("node_1", insertedA.get(0), insertedA.get(1)),
                nodeIdsInRoot(designA));
        updateDesign(templateA, designA, admin);

        JsonNode insertB = insertFragmentRaw(fragmentId, APPROVAL_B, "node_1", templateB, admin);
        assertEquals(200, insertB.path("code").asInt(), insertB.toString());
        String designB = insertB.path("data").path("designDefinition").asText();
        List<String> insertedB = insertedNodeIds(insertB);
        assertEquals(2, insertedB.size());
        assertTrue(insertedB.stream().noneMatch(id -> id.equals("node_1")
                || id.equals("node_2")));
        assertEquals(List.of("node_1", insertedB.get(0), insertedB.get(1), "node_2"),
                nodeIdsInRoot(designB));
        updateDesign(templateB, designB, admin);

        // 两个模板各自插入得到全新标识（不与各自目标已有节点重号）；原片段定义保持原样。
        assertTrue(java.util.Collections.disjoint(insertedA, List.of("node_1")));
        assertEquals(originalFragment,
                fragmentDetailData(fragmentId, admin).path("definition").asText());
        JsonNode firstInsertedA = rootNode(designA, insertedA.get(0));
        assertEquals("财务复核", firstInsertedA.path("name").asText());
        assertEquals("USER", firstInsertedA.path("approver").path("sourceType").asText());
        assertEquals(APPROVER_B, firstInsertedA.path("approver").path("targetId").asLong());
        assertEquals(APPROVER_C,
                firstInsertedA.path("backupApprover").path("targetId").asLong());
        assertEquals("TRANSFER", firstInsertedA.path("selfApproval").path("mode").asText());
        assertEquals(APPROVER_A,
                firstInsertedA.path("selfApproval").path("transferUser").asLong());
        assertEquals("COUNTERSIGN", firstInsertedA.path("approvalMode").asText());
        assertEquals(24, firstInsertedA.path("timeLimitHours").asInt());

        // 分别修改：只改模板甲的副本（改名、改审批人、删除副本第二个节点），模板乙与原片段不变。
        JsonNode modifiedA = modifyDesign(designA, insertedA.get(0), "模板甲专属复核", 60904);
        modifiedA = removeRootNode(modifiedA, insertedA.get(1));
        updateDesign(templateA, objectMapper.writeValueAsString(modifiedA), admin);

        String designBAfter = storedDesign(templateB);
        assertEquals(designB, designBAfter);
        assertEquals("财务复核", rootNode(designBAfter, insertedB.get(0)).path("name").asText());
        assertEquals(APPROVER_B,
                rootNode(designBAfter, insertedB.get(0)).path("approver").path("targetId").asLong());
        assertEquals("出纳复核", rootNode(designBAfter, insertedB.get(1)).path("name").asText());
        String designAAfter = storedDesign(templateA);
        assertEquals("模板甲专属复核",
                rootNode(designAAfter, insertedA.get(0)).path("name").asText());
        assertEquals(APPROVER_C,
                rootNode(designAAfter, insertedA.get(0)).path("approver").path("targetId").asLong());
        assertNullRootNode(designAAfter, insertedA.get(1));
        assertEquals(originalFragment,
                fragmentDetailData(fragmentId, admin).path("definition").asText());

        // 修改原片段本身，也不改变已插入两个模板的副本。
        String refreshedFragment = CONFIG_FRAGMENT.replace("财务复核", "财务总复核");
        assertEquals(200, updateFragmentRaw(fragmentId, "t609配置片段改",
                refreshedFragment, admin).path("code").asInt());
        assertEquals(designAAfter, storedDesign(templateA));
        assertEquals(designBAfter, storedDesign(templateB));
    }

    @Test
    void insertedFragmentRunsInsideTheSameApprovalInstance() throws Exception {
        String admin = adminToken();
        long fragmentId = saveFragment("t609执行片段", EXEC_FRAGMENT, admin);
        long templateId = saveVisual("t609执行模板", APPROVAL_A);
        JsonNode insert = insertFragmentRaw(fragmentId, APPROVAL_A, "node_1", templateId, admin);
        assertEquals(200, insert.path("code").asInt(), insert.toString());
        List<String> inserted = insertedNodeIds(insert);
        String design = insert.path("data").path("designDefinition").asText();
        updateDesign(templateId, design, admin);

        simulateAndPublish(templateId, admin);

        SysUser applicant = user(APPLICANT, "t609-applicant", "t609申请人");
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"reason\":\"片段执行\"}}");
        approval.startUp(applicant, form);
        Long processId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process WHERE process_template_id = ? ORDER BY id DESC LIMIT 1",
                Long.class, templateId);
        String processInstanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?",
                String.class, processId);
        assertNotNull(processInstanceId);

        // 依次由部门初审（原节点）、插入副本节点 1、插入副本节点 2 处理，均在同一审批实例。
        List<Long> approvers = List.of(APPROVER_A, APPROVER_B, APPROVER_C);
        for (int index = 0; index < approvers.size(); index++) {
            long approverId = approvers.get(index);
            SysUser approver = user(approverId, usernameOf(approverId), nameOf(approverId));
            List<ProcessVo> pending = approvalListReader
                    .pending(new Page<>(1, 10), approver).getRecords().stream()
                    .filter(row -> processId.equals(row.getId()))
                    .toList();
            assertEquals(1, pending.size(), "approver " + approverId + " should have one task");
            ApprovalVo decision = new ApprovalVo();
            decision.setProcessId(processId);
            decision.setTaskId(pending.get(0).getTaskId());
            decision.setStatus(1);
            approval.approve(approver, decision);
            assertEquals(index == approvers.size() - 1 ? 2 : 1,
                    jdbcTemplate.queryForObject(
                            "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
        }

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
        Set<String> activityIds = new HashSet<>();
        for (HistoricActivityInstance activity :
                historyService.createHistoricActivityInstanceQuery()
                        .processInstanceId(processInstanceId).list()) {
            activityIds.add(activity.getActivityId());
        }
        assertTrue(activityIds.contains("node_1"), activityIds.toString());
        assertTrue(activityIds.contains(inserted.get(0)), activityIds.toString());
        assertTrue(activityIds.contains(inserted.get(1)), activityIds.toString());
        // 只有这一个审批实例（没有子流程实例）。
        assertEquals(1L, historyService.createHistoricProcessInstanceQuery().count());
    }

    @Test
    void insertRevalidatesTargetStructureRespectsFreezeAndInvalidatesOldSimulation() throws Exception {
        String admin = adminToken();
        long fragmentId = saveFragment("t609结构片段", CONFIG_FRAGMENT, admin);
        long templateId = saveVisual("t609流程模板", APPROVAL_A);

        // 插入后按目标模板结构重新校验：目标内层分支已是第三层，插入两层条件片段被拒。
        String nestedFragment = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"外层分流",
                   "branches":[{"id":"branch_1","name":"甲",
                     "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],
                     "nodes":[
                       {"id":"cond_2","type":"CONDITION","name":"内层分流",
                        "branches":[{"id":"branch_1","name":"乙",
                          "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"2"}]}],
                          "nodes":[]}],
                        "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                     ]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        long nestedFragmentId = saveFragment("t609嵌套片段", nestedFragment, admin);
        String deepTarget = """
                {"version":1,"nodes":[
                  {"id":"cond_1","type":"CONDITION","name":"目标外层",
                   "branches":[{"id":"branch_1","name":"目标分支",
                     "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"0"}]}],
                     "nodes":[
                       {"id":"cond_2","type":"CONDITION","name":"目标内层",
                        "branches":[{"id":"branch_1","name":"目标内层分支",
                          "groups":[{"conditions":[{"field":"amount","operator":"GT","value":"3"}]}],
                          "nodes":[
                            {"id":"node_1","type":"APPROVAL","name":"目标审批",
                             "approver":{"sourceType":"USER","targetId":60902}}
                          ]}],
                        "defaultBranch":{"id":"cond_2_default","name":"默认分支","nodes":[]}}
                     ]}],
                   "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
                ]}
                """;
        JsonNode tooDeep = insertFragmentRaw(nestedFragmentId, deepTarget, "node_1", null, admin);
        assertEquals(201, tooDeep.path("code").asInt(), tooDeep.toString());
        assertEquals("条件分支最多嵌套三层", tooDeep.path("message").asText());

        // 锚点不存在明确拒绝。
        JsonNode missingAnchor = insertFragmentRaw(fragmentId, APPROVAL_A, "missing", templateId, admin);
        assertEquals(201, missingAnchor.path("code").asInt(), missingAnchor.toString());
        assertEquals("插入位置节点不存在", missingAnchor.path("message").asText());

        // 先用旧设计做一次成功模拟（同版模拟使发布检查可发布）。
        JsonNode simulation = simulate(templateId, APPLICANT, Map.of(), admin);
        assertEquals(200, simulation.path("code").asInt(), simulation.toString());
        assertTrue(simulation.path("data").path("success").asBoolean());
        JsonNode checkBefore = publishCheck(templateId, admin);
        assertTrue(checkBefore.path("data").path("simulationValid").asBoolean());
        String oldFingerprint = checkBefore.path("data").path("contentFingerprint").asText();

        // 插入片段并保存：结构变更后旧模拟失效，不能直接发布。
        JsonNode insert = insertFragmentRaw(fragmentId, APPROVAL_A, "node_1", templateId, admin);
        assertEquals(200, insert.path("code").asInt(), insert.toString());
        updateDesign(templateId, insert.path("data").path("designDefinition").asText(), admin);
        JsonNode checkAfter = publishCheck(templateId, admin);
        assertFalse(checkAfter.path("data").path("simulationValid").asBoolean());
        assertNotEquals(oldFingerprint,
                checkAfter.path("data").path("contentFingerprint").asText());
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, templateId);
        Map<String, Object> publishBody = new LinkedHashMap<>();
        publishBody.put("revision", revision);
        publishBody.put("releaseNote", "t609 旧模拟不可发布");
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : checkAfter.path("data").path("warnings")) {
            warnings.add(warning.path("code").asText(""));
        }
        publishBody.put("confirmedWarnings", warnings);
        expectCode(post("/admin/process/processTemplate/publish/" + templateId)
                .header("token", admin).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(publishBody)), 201);

        // 重新模拟并发布（模拟覆盖新设计后发布成功）。
        simulateAndPublish(templateId, admin);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, templateId));

        // 已发布版本冻结：再插入片段（带目标版本 id）明确拒绝，已保存设计不变。
        String frozenDesign = storedDesign(templateId);
        JsonNode frozen = insertFragmentRaw(fragmentId, frozenDesign, "node_1", templateId, admin);
        assertEquals(201, frozen.path("code").asInt(), frozen.toString());
        assertEquals("已发布的审批模板不能保存", frozen.path("message").asText());
        assertEquals(frozenDesign, storedDesign(templateId));

        // 新模板（无 id）仍可插入片段（不落库）；公开片段列表仍正常可读。
        JsonNode newTemplateInsert = insertFragmentRaw(fragmentId, APPROVAL_A, null, null, admin);
        assertEquals(200, newTemplateInsert.path("code").asInt(), newTemplateInsert.toString());
    }

    @Test
    void rejectsOversizedDefinitionsNormalizesStoredJsonAndPaginatesSummaries() throws Exception {
        String admin = adminToken();
        String withUnknownFields = """
                {"version":1,"nodes":[
                  {"id":"node_1","type":"APPROVAL","name":"规范化审批",
                   "approver":{"sourceType":"USER","targetId":60902},
                   "unknownField":"drop-me"},
                  {"id":"node_2","type":"APPROVAL","name":"二级审批",
                   "approver":{"sourceType":"USER","targetId":60903}}
                ],"extraRoot":true}
                """;
        JsonNode saved = saveFragmentRaw("t609规范化片段", withUnknownFields, admin);
        assertEquals(200, saved.path("code").asInt(), saved.toString());
        long fragmentId = saved.path("data").path("id").asLong();
        String stored = jdbcTemplate.queryForObject(
                "SELECT definition FROM oa_process_fragment WHERE id = ?", String.class, fragmentId);
        assertEquals(normalized(withUnknownFields), stored);
        assertEquals(stored, saved.path("data").path("definition").asText());
        assertFalse(stored.contains("unknownField"));
        assertFalse(stored.contains("extraRoot"));
        assertEquals("2 个审批节点", saved.path("data").path("summary").asText());

        // 超限定义 201 且先于结构解析与写库：即使内容还有其它结构问题也只报大小上限。
        String oversized = "{\"version\":1,\"nodes\":[{\"id\":\"node_1\",\"type\":\"APPROVAL\","
                + "\"name\":\"" + "名".repeat(100_000) + "\"}]}";
        assertTrue(oversized.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                > ProcessFragmentService.DEFINITION_MAX_BYTES);
        JsonNode rejected = saveFragmentRaw("t609超限片段", oversized, admin);
        assertEquals(201, rejected.path("code").asInt(), rejected.toString());
        assertEquals(ProcessFragmentService.DEFINITION_TOO_LARGE_MESSAGE,
                rejected.path("message").asText());
        assertEquals(0L, count("SELECT COUNT(*) FROM oa_process_fragment WHERE name = ?",
                "t609超限片段"));
        JsonNode insertRejected = insertFragmentRaw(fragmentId, oversized, null, null, admin);
        assertEquals(201, insertRejected.path("code").asInt(), insertRejected.toString());
        assertEquals(ProcessFragmentService.DESIGN_DEFINITION_TOO_LARGE_MESSAGE,
                insertRejected.path("message").asText());

        // 插入请求超限先于版本冻结校验/结构解析，不改任何数据。
        JsonNode rejectedOnFrozen = insertFragmentRaw(fragmentId, oversized, "node_1", 999999L, admin);
        assertEquals(201, rejectedOnFrozen.path("code").asInt(), rejectedOnFrozen.toString());
        assertEquals(ProcessFragmentService.DESIGN_DEFINITION_TOO_LARGE_MESSAGE,
                rejectedOnFrozen.path("message").asText());

        // 分页摘要：page/limit 生效、latest-first、列表不含完整定义；详情接口返回完整定义。
        saveFragment("t609分页片段一", APPROVAL_A, admin);
        saveFragment("t609分页片段二", APPROVAL_A, admin);
        JsonNode page1 = listFragments(admin, 1, 2);
        assertEquals(200, page1.path("code").asInt(), page1.toString());
        JsonNode pageData = page1.path("data");
        assertEquals(2, pageData.path("records").size());
        assertTrue(pageData.path("total").asLong() >= 3);
        assertTrue(pageData.path("pages").asLong() >= 2);
        assertTrue(pageData.path("records").get(0).path("id").asLong()
                > pageData.path("records").get(1).path("id").asLong());
        for (JsonNode row : pageData.path("records")) {
            assertFalse(row.has("definition"), row.toString());
            assertTrue(row.path("summary").asText().endsWith("个审批节点"), row.toString());
        }
        JsonNode page2 = listFragments(admin, 2, 2);
        assertEquals(200, page2.path("code").asInt(), page2.toString());
        assertEquals(1, page2.path("data").path("records").size());
        assertTrue(fragmentById(page2.path("data").path("records"), fragmentId)
                .path("summary").asText().contains("2 个审批节点"));
        JsonNode detail = fragmentDetailData(fragmentId, admin);
        assertEquals("t609规范化片段", detail.path("name").asText());
        assertEquals(stored, detail.path("definition").asText());
        assertEquals("2 个审批节点", detail.path("summary").asText());

        // 分页边界：limit 超过上限 201 拒绝，缺省分页可用。
        JsonNode overLimit = listFragmentsRaw(admin, "?page=1&limit=501");
        assertEquals(201, overLimit.path("code").asInt(), overLimit.toString());
        assertEquals("每页记录数必须在 1 到 500 之间", overLimit.path("message").asText());
        JsonNode defaultPage = listFragmentsRaw(admin, "");
        assertEquals(200, defaultPage.path("code").asInt(), defaultPage.toString());
        assertTrue(defaultPage.path("data").path("records").isArray());
        assertFalse(defaultPage.path("data").path("records").get(0).has("definition"));

        // 详情读取沿用模板页授予；不存在片段明确 201。
        JsonNode missing = fragmentDetailRaw(fragmentId + 9999, admin);
        assertEquals(201, missing.path("code").asInt(), missing.toString());
        assertEquals("流程片段不存在", missing.path("message").asText());
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private void grantBackoffice(long roleId, long userId, String username,
                                 String pagePath, String permission) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, 1, 0)", roleId, username, username.replace('-', '_'));
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) VALUES (?, ?, 0)",
                roleId, userId);
        grantMenu(roleId, pagePath);
        if (permission != null) {
            grantMenu(roleId, permission);
        }
    }

    private void grantMenu(long roleId, String pagePathOrPerm) {
        Integer menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE (path = ? OR perms = ?) AND is_deleted = 0 ORDER BY id LIMIT 1",
                Integer.class, pagePathOrPerm, pagePathOrPerm);
        assertNotNull(menuId, "缺少菜单/按钮种子: " + pagePathOrPerm);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void insertUser(long id, String username, String name, Long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, status, dept_id, "
                + "is_deleted) VALUES (?, ?, '', ?, 1, ?, 0)", id, username, name, deptId);
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private String usernameOf(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT username FROM sys_user WHERE id = ?", String.class, id);
    }

    private String nameOf(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT name FROM sys_user WHERE id = ?", String.class, id);
    }

    private String fragmentBody(String name, String definition) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("definition", definition);
        return objectMapper.writeValueAsString(body);
    }

    private JsonNode saveFragmentRaw(String name, String definition, String token) throws Exception {
        String body = mockMvc.perform(post(API)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(fragmentBody(name, definition)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private long saveFragment(String name, String definition, String token) throws Exception {
        JsonNode response = saveFragmentRaw(name, definition, token);
        assertEquals(200, response.path("code").asInt(), response.toString());
        return response.path("data").path("id").asLong();
    }

    private JsonNode updateFragmentRaw(long id, String name, String definition, String token)
            throws Exception {
        String body = mockMvc.perform(put(API + "/" + id)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(fragmentBody(name, definition)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode deleteFragmentRaw(long id, String token) throws Exception {
        String body = mockMvc.perform(delete(API + "/" + id).header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode listFragments(String token) throws Exception {
        return listFragmentsRaw(token, "");
    }

    private JsonNode listFragments(String token, int page, int limit) throws Exception {
        return listFragmentsRaw(token, "?page=" + page + "&limit=" + limit);
    }

    private JsonNode listFragmentsRaw(String token, String query) throws Exception {
        String body = mockMvc.perform(get(API + query).header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode listRecords(JsonNode listResponse) {
        return listResponse.path("data").path("records");
    }

    private JsonNode fragmentDetailRaw(long id, String token) throws Exception {
        String body = mockMvc.perform(get(API + "/" + id).header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private JsonNode fragmentDetailData(long id, String token) throws Exception {
        JsonNode response = fragmentDetailRaw(id, token);
        assertEquals(200, response.path("code").asInt(), response.toString());
        return response.path("data");
    }

    private static String normalized(String definition) {
        return ProcessDesignDefinition.serialize(
                ProcessDesignDefinition.parseForSaveModel(definition));
    }

    private String insertBody(String designDefinition, String afterNodeId, Long versionId)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("designDefinition", designDefinition);
        if (afterNodeId != null) {
            body.put("afterNodeId", afterNodeId);
        }
        if (versionId != null) {
            body.put("versionId", versionId);
        }
        return objectMapper.writeValueAsString(body);
    }

    private JsonNode insertFragmentRaw(long fragmentId, String designDefinition, String afterNodeId,
                                      Long templateId, String token) throws Exception {
        String body = mockMvc.perform(post(API + "/" + fragmentId + "/insert")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(insertBody(designDefinition, afterNodeId, templateId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private boolean containsFragment(JsonNode list, long id) {
        for (JsonNode item : list) {
            if (item.path("id").asLong() == id) {
                return true;
            }
        }
        return false;
    }

    private JsonNode fragmentById(JsonNode list, long id) {
        for (JsonNode item : list) {
            if (item.path("id").asLong() == id) {
                return item;
            }
        }
        throw new AssertionError("未找到片段 " + id);
    }

    private List<String> insertedNodeIds(JsonNode response) {
        List<String> ids = new ArrayList<>();
        for (JsonNode id : response.path("data").path("insertedNodeIds")) {
            ids.add(id.asText());
        }
        return ids;
    }

    private List<String> nodeIdsInRoot(String designJson) throws Exception {
        List<String> ids = new ArrayList<>();
        for (JsonNode node : objectMapper.readTree(designJson).path("nodes")) {
            ids.add(node.path("id").asText());
        }
        return ids;
    }

    private JsonNode rootNode(String designJson, String nodeId) throws Exception {
        for (JsonNode node : objectMapper.readTree(designJson).path("nodes")) {
            if (nodeId.equals(node.path("id").asText())) {
                return node;
            }
        }
        throw new AssertionError("未找到根节点 " + nodeId);
    }

    private void assertNullRootNode(String designJson, String nodeId) throws Exception {
        for (JsonNode node : objectMapper.readTree(designJson).path("nodes")) {
            if (nodeId.equals(node.path("id").asText())) {
                throw new AssertionError("节点应已删除: " + nodeId);
            }
        }
    }

    private String storedDesign(long templateId) {
        return jdbcTemplate.queryForObject(
                "SELECT design_definition FROM oa_process_template WHERE id = ?",
                String.class, templateId);
    }

    private JsonNode modifyDesign(String designJson, String nodeId, String newName, long newTarget)
            throws Exception {
        JsonNode root = objectMapper.readTree(designJson);
        for (JsonNode node : root.path("nodes")) {
            if (nodeId.equals(node.path("id").asText())) {
                ((tools.jackson.databind.node.ObjectNode) node).put("name", newName);
                ((tools.jackson.databind.node.ObjectNode) node).withObject("approver")
                        .put("targetId", newTarget);
            }
        }
        return root;
    }

    private JsonNode removeRootNode(JsonNode root, String nodeId) {
        tools.jackson.databind.node.ArrayNode nodes =
                (tools.jackson.databind.node.ArrayNode) root.path("nodes");
        for (int index = 0; index < nodes.size(); index++) {
            if (nodeId.equals(nodes.get(index).path("id").asText())) {
                nodes.remove(index);
                break;
            }
        }
        return root;
    }

    private JsonNode simulate(long versionId, long applicantId, Map<String, Object> testData,
                              String token) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicantId", applicantId);
        body.put("testData", testData);
        String response = mockMvc.perform(post("/admin/process/processTemplate/simulate/" + versionId)
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private JsonNode publishCheck(long versionId, String token) throws Exception {
        String body = mockMvc.perform(get("/admin/process/processTemplate/publishCheck/" + versionId)
                        .header("token", token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private void simulateAndPublish(long versionId, String token) throws Exception {
        JsonNode simulation = simulate(versionId, APPLICANT, Map.of(), token);
        assertEquals(200, simulation.path("code").asInt(), simulation.toString());
        assertTrue(simulation.path("data").path("success").asBoolean(), simulation.toString());
        JsonNode check = publishCheck(versionId, token).path("data");
        List<String> warnings = new ArrayList<>();
        for (JsonNode warning : check.path("warnings")) {
            warnings.add(warning.path("code").asText(""));
        }
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("revision", revision == null ? 0 : revision);
        body.put("releaseNote", "t609 发布");
        body.put("confirmedWarnings", warnings);
        JsonNode published = objectMapper.readTree(mockMvc.perform(
                        post("/admin/process/processTemplate/publish/" + versionId)
                                .header("token", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertEquals(200, published.path("code").asInt(), published.toString());
    }

    private long saveVisual(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        body.put("purpose", "GENERAL");
        String response = mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode tree = objectMapper.readTree(response);
        assertEquals(200, tree.path("code").asInt(), tree.toString());
        return tree.path("data").path("id").asLong();
    }

    private void updateDesign(long versionId, String design, String token) throws Exception {
        String name = jdbcTemplate.queryForObject(
                "SELECT name FROM oa_process_template WHERE id = ?", String.class, versionId);
        Integer revision = jdbcTemplate.queryForObject(
                "SELECT revision FROM oa_process_template WHERE id = ?", Integer.class, versionId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", versionId);
        body.put("revision", revision == null ? 0 : revision);
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        String response = mockMvc.perform(put("/admin/process/processTemplate/update")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode tree = objectMapper.readTree(response);
        assertEquals(200, tree.path("code").asInt(), tree.toString());
    }

    private void expectCode(RequestBuilder request, int expectedCode) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM oa_process_fragment WHERE name LIKE 't609%' "
                + "OR created_by BETWEEN 60901 AND 60999");
        jdbcTemplate.update("DELETE FROM oa_process_template_simulation WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't609%')");
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't609%')");
        jdbcTemplate.update("DELETE FROM oa_process_approver_rule WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't609%')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE process_template_id IN "
                + "(SELECT id FROM oa_process_template WHERE name LIKE 't609%')");
        jdbcTemplate.update("DELETE FROM oa_process_template WHERE name LIKE 't609%'");
        jdbcTemplate.update("DELETE FROM oa_process_template_def WHERE name LIKE 't609%'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 6091 AND 6099");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 60901 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_user WHERE id BETWEEN 60901 AND 60999");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 6091 AND 6099");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id = ?", DEPT);
    }
}
