package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalCallback;
import com.lautung.lingshu.oa.process.business.BusinessApprovalOutcome;
import com.lautung.lingshu.oa.process.business.BusinessApprovalStarter;
import com.lautung.lingshu.oa.process.design.condition.BusinessConditionContext;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldProvider;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionSnapshot;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.support.ContractFixtures;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import com.lautung.lingshu.oa.support.InMemoryRedisTemplate;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalStart;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 九类条件字段合同（#578，ADR 0092/0094，A03）：
 * <ul>
 *   <li>金额、数字、单选、多选、布尔、日期、部门、人员、文本从设计配置、发布冻结、发起快照
 *       到真实 Flowable 排他网关执行全链路；</li>
 *   <li>组内全部满足、组间任一满足；可选空值普通比较不命中，文本可显式判断为空；</li>
 *   <li>改名不破坏字段绑定；字段删除或类型不兼容阻止发布；</li>
 *   <li>必填缺失拒绝发起；取值格式异常 201 明确失败，绝不走默认分支。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "lingshu.oa.process-definition-dir=target/test-process-definitions")
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql", "/approver-contract-schema.sql"})
class ConditionFieldTypesContractTest {

    private static final String TEST_BUSINESS_TYPE = "test.condition";
    private static final long FINANCE_ROLE_ID = 826L;
    private static final int 审批通过 = 2;

    /** 业务提供方取值：每个测试用 setProviderValues 注入，发起事务内由快照服务读取。 */
    private static final AtomicReference<Map<String, Object>> PROVIDER_VALUES =
            new AtomicReference<>(defaultValues());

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
    private BusinessApprovalStarter businessApprovalStarter;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @TestConfiguration
    static class InMemoryRedisAndConditionProviderConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new InMemoryRedisTemplate();
        }

        @Bean
        public ConditionFieldProvider testConditionFieldProvider() {
            return new ConditionFieldProvider() {
                @Override
                public String businessType() {
                    return TEST_BUSINESS_TYPE;
                }

                @Override
                public List<ConditionFieldDefinition> fields() {
                    return List.of(
                            ConditionFieldDefinition.of("amount", "金额", ConditionFieldType.AMOUNT),
                            ConditionFieldDefinition.of("days", "天数", ConditionFieldType.NUMBER),
                            ConditionFieldDefinition.of("level", "级别", ConditionFieldType.OPTION,
                                    List.of(new ConditionFieldDefinition.Option("普通", "normal"),
                                            new ConditionFieldDefinition.Option("VIP", "vip"))),
                            ConditionFieldDefinition.of("tags", "标签", ConditionFieldType.MULTI_OPTION,
                                    List.of(new ConditionFieldDefinition.Option("加班", "ot"),
                                            new ConditionFieldDefinition.Option("外派", "trip"))),
                            ConditionFieldDefinition.of("urgent", "加急", ConditionFieldType.BOOLEAN),
                            ConditionFieldDefinition.of("needDate", "需要日期", ConditionFieldType.DATE),
                            ConditionFieldDefinition.of("deptId", "部门", ConditionFieldType.DEPT),
                            ConditionFieldDefinition.of("ownerId", "人员", ConditionFieldType.USER),
                            ConditionFieldDefinition.of("reason", "事由", ConditionFieldType.TEXT));
                }

                @Override
                public Map<String, Object> values(BusinessConditionContext context) {
                    return new LinkedHashMap<>(PROVIDER_VALUES.get());
                }
            };
        }

        @Bean
        public BusinessApprovalCallback testConditionCallback() {
            return new BusinessApprovalCallback() {
                @Override
                public String businessType() {
                    return TEST_BUSINESS_TYPE;
                }

                @Override
                public void onTerminal(Long businessId, BusinessApprovalOutcome outcome) {
                    // 测试用业务单据无领域回写。
                }
            };
        }
    }

    @BeforeEach
    void setUp() {
        PROVIDER_VALUES.set(defaultValues());
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("DELETE FROM sys_role WHERE id = ?", FINANCE_ROLE_ID);
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, is_deleted) "
                + "VALUES (826, '财务负责人', 'finance_conditional', 0)");
        jdbcTemplate.update("INSERT INTO sys_user_role (role_id, user_id, is_deleted) "
                + "VALUES (826, 5, 0)");
    }

    @AfterEach
    void cleanup() {
        PROVIDER_VALUES.set(defaultValues());
        ContractFixtures.clearApproverOrganizationFixtures(jdbcTemplate);
        ContractFixtures.deleteAdHocRole(jdbcTemplate, FINANCE_ROLE_ID);
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = ?", TEST_BUSINESS_TYPE);
        jdbcTemplate.update("DELETE FROM oa_process");
    }

    private static Map<String, Object> defaultValues() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("amount", new BigDecimal("5000.01"));
        values.put("days", 3);
        values.put("level", "vip");
        values.put("tags", List.of("ot", "trip"));
        values.put("urgent", true);
        values.put("needDate", "2026-03-15");
        values.put("deptId", "801");
        values.put("ownerId", "4");
        values.put("reason", "出差拜访客户");
        return values;
    }

    private static final String ALL_TYPES_DESIGN = """
            {"version":1,"nodes":[
              {"id":"cond_1","type":"CONDITION","name":"九类分流",
               "branches":[
                 {"id":"all_match","name":"九类且组合",
                  "groups":[
                    {"conditions":[
                      {"field":"amount","operator":"GTE","value":"5000"},
                      {"field":"days","operator":"BETWEEN","value":"2","valueTo":"5"},
                      {"field":"level","operator":"ONE_OF","value":"normal,vip"},
                      {"field":"tags","operator":"CONTAINS_ALL","value":"ot,trip"},
                      {"field":"urgent","operator":"IS_TRUE"},
                      {"field":"needDate","operator":"BETWEEN","value":"2026-03-01","valueTo":"2026-03-31"},
                      {"field":"deptId","operator":"IN","value":"801,802"},
                      {"field":"ownerId","operator":"NOT_IN","value":"5,6"},
                      {"field":"reason","operator":"CONTAINS","value":"出差"}
                    ]},
                    {"conditions":[{"field":"amount","operator":"GT","value":"10000"}]}
                  ],
                  "nodes":[{"id":"node_1","type":"APPROVAL","name":"复核",
                            "approver":{"sourceType":"DEPT_LEADER"}}]},
                 {"id":"empty_text","name":"事由为空",
                  "groups":[{"conditions":[{"field":"reason","operator":"IS_EMPTY"}]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"空事由复核",
                            "approver":{"sourceType":"DEPT_LEADER"}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[
                 {"id":"node_3","type":"APPROVAL","name":"默认复核",
                  "approver":{"sourceType":"DEPT_LEADER"}}
               ]}}
            ]}
            """;

    @Test
    void nineFieldTypesRouteFromConfigThroughFrozenSnapshotToRealFlowableExecution() throws Exception {
        long templateId = publishBoundBusinessTemplate("九类条件审批", ALL_TYPES_DESIGN);

        // 九类字段同时满足：组内全部满足命中 all_match，流程停留在复核节点。
        Approval.StartOutcome allMatch = startBusiness(templateId, 101L, "nine-all");
        assertTrue(processActive(allMatch.processInstanceId()), "九类条件全部满足应命中分支");
        ConditionSnapshot snapshot = snapshotOf(allMatch.processId());
        assertEquals("5000.01", snapshot.field("amount").orElseThrow().value());
        assertEquals("3", snapshot.field("days").orElseThrow().value());
        assertEquals("vip", snapshot.field("level").orElseThrow().value());
        assertEquals(List.of("ot", "trip"), snapshot.field("tags").orElseThrow().value());
        assertEquals(true, snapshot.field("urgent").orElseThrow().value());
        assertEquals("2026-03-15", snapshot.field("needDate").orElseThrow().value());
        assertEquals("801", snapshot.field("deptId").orElseThrow().value());
        assertEquals("4", snapshot.field("ownerId").orElseThrow().value());
        assertEquals("出差拜访客户", snapshot.field("reason").orElseThrow().value());

        // 组间任一满足：第一组失败但第二组 amount>10000 成立，仍命中 all_match。
        Map<String, Object> secondGroup = defaultValues();
        secondGroup.put("amount", new BigDecimal("12000"));
        secondGroup.put("days", 9);
        secondGroup.put("level", "gold");
        secondGroup.put("tags", List.of("ot"));
        secondGroup.put("urgent", false);
        secondGroup.put("needDate", "2026-01-01");
        secondGroup.put("deptId", "803");
        secondGroup.put("ownerId", "5");
        secondGroup.put("reason", "内部采购");
        PROVIDER_VALUES.set(secondGroup);
        Approval.StartOutcome orMatch = startBusiness(templateId, 102L, "nine-or");
        assertTrue(processActive(orMatch.processInstanceId()), "组间任一满足应命中分支");

        // 可选空值：普通比较不命中且不报错；文本显式「为空」命中。
        Map<String, Object> optionalEmpty = defaultValues();
        optionalEmpty.put("days", null);
        PROVIDER_VALUES.set(optionalEmpty);
        Approval.StartOutcome emptyDefault = startBusiness(templateId, 103L, "nine-empty-default");
        assertTrue(processActive(emptyDefault.processInstanceId()),
                "可选空值普通比较不命中，走默认分支的默认复核节点");
        assertNullSnapshotValue(emptyDefault.processId(), "days");
        approvePending(zhangsan(), emptyDefault.processId());
        assertFalse(processActive(emptyDefault.processInstanceId()));
        assertEquals(审批通过, processStatus(emptyDefault.processId()));

        Map<String, Object> emptyText = defaultValues();
        emptyText.put("reason", null);
        PROVIDER_VALUES.set(emptyText);
        Approval.StartOutcome emptyTextMatch = startBusiness(templateId, 104L, "nine-empty-text");
        assertTrue(processActive(emptyTextMatch.processInstanceId()), "文本显式为空应命中");
    }

    @Test
    void abnormalValuesStopExplicitlyInsteadOfDefaultBranch() throws Exception {
        long templateId = publishBoundBusinessTemplate("九类异常取值审批", ALL_TYPES_DESIGN);

        Map<String, Object> badDate = defaultValues();
        badDate.put("needDate", "2026-02-30");
        PROVIDER_VALUES.set(badDate);
        BusinessException dateFailure = assertThrows(BusinessException.class,
                () -> startBusinessWithId(templateId, 201L, "bad-date"));
        assertEquals(201, dateFailure.getCode());
        assertEquals("日期格式异常：字段[需要日期]", dateFailure.getMessage());
        assertEquals(0L, processCountForBusiness(201L));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());

        Map<String, Object> badAmount = defaultValues();
        badAmount.put("amount", "abc");
        PROVIDER_VALUES.set(badAmount);
        BusinessException amountFailure = assertThrows(BusinessException.class,
                () -> startBusinessWithId(templateId, 202L, "bad-amount"));
        assertEquals(201, amountFailure.getCode());
        assertEquals("金额格式异常：字段[金额]", amountFailure.getMessage());
        assertEquals(0L, processCountForBusiness(202L));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());

        Map<String, Object> badBoolean = defaultValues();
        badBoolean.put("urgent", "也许");
        PROVIDER_VALUES.set(badBoolean);
        BusinessException boolFailure = assertThrows(BusinessException.class,
                () -> startBusinessWithId(templateId, 203L, "bad-bool"));
        assertEquals(201, boolFailure.getCode());
        assertEquals("布尔格式异常：字段[加急]", boolFailure.getMessage());
        assertEquals(0L, processCountForBusiness(203L));
    }

    // ------------------------------------------------------------------
    // 通用表单：七类控件从 form_props 配置到真实执行、必填/可选空值/异常
    // ------------------------------------------------------------------

    private static final String GENERIC_FORM_PROPS = """
            [
              {"type":"inputNumber","field":"amount","title":"报销金额","$required":true,
               "props":{"precision":2}},
              {"type":"inputNumber","field":"days","title":"天数"},
              {"type":"radio","field":"level","title":"级别",
               "options":[{"label":"普通","value":"normal"},{"label":"VIP","value":"vip"}]},
              {"type":"checkbox","field":"tags","title":"标签",
               "options":[{"label":"加班","value":"ot"},{"label":"外派","value":"trip"}]},
              {"type":"switch","field":"urgent","title":"加急"},
              {"type":"datePicker","field":"needDate","title":"需要日期"},
              {"type":"input","field":"reason","title":"事由"}
            ]
            """;

    private static final String GENERIC_DESIGN = """
            {"version":1,"nodes":[
              {"id":"node_1","type":"APPROVAL","name":"部门负责人审批",
               "approver":{"sourceType":"DEPT_LEADER"}},
              {"id":"cond_1","type":"CONDITION","name":"七类分流",
               "branches":[
                 {"id":"branch_1","name":"综合条件",
                  "groups":[{"conditions":[
                    {"field":"amount","operator":"BETWEEN","value":"1000","valueTo":"6000"},
                    {"field":"days","operator":"GTE","value":"3"},
                    {"field":"level","operator":"NE","value":"normal"},
                    {"field":"tags","operator":"CONTAINS_ANY","value":"ot,travel"},
                    {"field":"urgent","operator":"IS_TRUE"},
                    {"field":"needDate","operator":"BEFORE","value":"2026-04-01"},
                    {"field":"reason","operator":"EQ","value":"出差"}
                  ]}],
                  "nodes":[{"id":"node_2","type":"APPROVAL","name":"财务负责人审批",
                            "approver":{"sourceType":"ROLE","targetId":826}}]}
               ],
               "defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}
            ]}
            """;

    @Test
    void genericFormSevenTypesExecuteThroughFlowableAndOptionalEmptyFallsToDefault() throws Exception {
        long templateId = publishGenericTemplate("通用七类条件审批", GENERIC_DESIGN, GENERIC_FORM_PROPS);

        approval.startUp(lisi(), genericForm(templateId,
                "{\"amount\":\"5000.01\",\"days\":3,\"level\":\"vip\",\"tags\":[\"ot\",\"trip\"],"
                        + "\"urgent\":true,\"needDate\":\"2026-03-15\",\"reason\":\"出差\"}"));
        assertApprovalPendingFor(zhangsan());
        approvePending(zhangsan(), latestProcess());
        assertEquals(1, pendingFor(eve()).size(), "七类条件全部满足应增加财务审批");
        approvePending(eve(), latestProcess());
        assertEquals(审批通过, processStatus(latestProcess()));
        jdbcTemplate.update("DELETE FROM oa_process WHERE id = ?", latestProcess());

        // 可选字段全部为空：普通比较不命中，走默认分支（不增加财务审批）。
        approval.startUp(lisi(), genericForm(templateId, "{\"amount\":\"5000.01\"}"));
        assertApprovalPendingFor(zhangsan());
        approvePending(zhangsan(), latestProcess());
        assertTrue(pendingFor(eve()).isEmpty(), "可选空值普通比较不命中，不应命中分支");
        assertEquals(审批通过, processStatus(latestProcess()));
        ConditionSnapshot snapshot = snapshotOf(latestProcess());
        assertEquals("5000.01", snapshot.field("amount").orElseThrow().value());
        assertNullSnapshotValue(snapshot, "days");
        assertNullSnapshotValue(snapshot, "reason");
    }

    @Test
    void genericFormRequiredMissingBlocksInitiationAndAbnormalValueNeverFallsToDefault()
            throws Exception {
        long templateId = publishGenericTemplate("通用七类必填异常审批", GENERIC_DESIGN, GENERIC_FORM_PROPS);

        // 必填缺失：校验先于写，201 命名拒绝且不产生审批行。
        BusinessException required = assertThrows(BusinessException.class,
                () -> approval.startUp(lisi(), genericForm(templateId, "{\"level\":\"vip\"}")));
        assertEquals(201, required.getCode());
        assertEquals("报销金额不能为空", required.getMessage());
        assertEquals(0L, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Long.class));
        assertEquals(0L, runtimeService.createProcessInstanceQuery().count());

        for (String[] bad : List.of(
                new String[]{"{\"amount\":\"abc\"}", "金额格式异常：字段[报销金额]"},
                new String[]{"{\"amount\":\"5000.01\",\"needDate\":\"2026-02-30\"}",
                        "日期格式异常：字段[需要日期]"},
                new String[]{"{\"amount\":\"5000.01\",\"urgent\":\"也许\"}",
                        "布尔格式异常：字段[加急]"})) {
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> approval.startUp(lisi(), genericForm(templateId, bad[0])), bad[0]);
            assertEquals(201, failure.getCode(), bad[0]);
            assertEquals(bad[1], failure.getMessage(), bad[0]);
            assertEquals(0L, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM oa_process", Long.class));
            assertEquals(0L, runtimeService.createProcessInstanceQuery().count());
        }
    }

    @Test
    void renameTitleKeepsBindingWhileDeletedOrIncompatibleFieldBlocksPublish() throws Exception {
        // 改标题不破坏绑定：同一 field 标识，新标题仍可发布。
        String renamedForm = GENERIC_FORM_PROPS.replace("\"title\":\"报销金额\"", "\"title\":\"新业务名称\"");
        long renamed = saveVisualTemplate("改名条件审批", GENERIC_DESIGN, renamedForm);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + renamed)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 字段删除：目录中不存在，阻止发布并定位字段。
        String deletedField = GENERIC_FORM_PROPS.replace(
                "{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"报销金额\",\"$required\":true,\n"
                        + "   \"props\":{\"precision\":2}},",
                "");
        long deleted = saveVisualTemplate("删字段条件审批", GENERIC_DESIGN, deletedField);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + deleted)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件字段[amount]不存在"));

        // 类型不兼容：金额控件改为普通文本，GT/BETWEEN 不再受支持，阻止发布。
        String incompatible = GENERIC_FORM_PROPS.replace(
                "{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"报销金额\",\"$required\":true,\n"
                        + "   \"props\":{\"precision\":2}}",
                "{\"type\":\"input\",\"field\":\"amount\",\"title\":\"报销金额\",\"$required\":true}");
        long changed = saveVisualTemplate("类型不兼容条件审批", GENERIC_DESIGN, incompatible);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + changed)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("条件字段[报销金额]的比较方式无效"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, deleted));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process_template WHERE id = ?", Integer.class, changed));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private long publishBoundBusinessTemplate(String name, String design) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("processTypeId", 1);
        body.put("purpose", "BUSINESS");
        body.put("businessType", TEST_BUSINESS_TYPE);
        body.put("processSource", "VISUAL");
        body.put("designDefinition", design);
        body.put("formProps", "[]");
        body.put("formOptions", "{}");
        mockMvc.perform(post("/admin/process/processTemplate/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        Long versionId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM oa_process_template WHERE name = ?", Long.class, name);
        Long templateId = jdbcTemplate.queryForObject(
                "SELECT template_id FROM oa_process_template WHERE id = ?", Long.class, versionId);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + versionId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        jdbcTemplate.update("INSERT INTO oa_business_template "
                        + "(business_type, process_template_id, is_deleted) VALUES (?, ?, 0)",
                TEST_BUSINESS_TYPE, templateId);
        return versionId;
    }

    private long publishGenericTemplate(String name, String design, String formProps) throws Exception {
        long templateId = saveVisualTemplate(name, design, formProps);
        mockMvc.perform(post("/admin/process/processTemplate/publish/" + templateId)
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revision\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        return templateId;
    }

    private long saveVisualTemplate(String name, String design, String formProps) throws Exception {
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

    private Approval.StartOutcome startBusiness(long templateId, long businessId, String key) {
        return businessApprovalStarter.start(new BusinessApprovalStart(
                lisi(), TEST_BUSINESS_TYPE, businessId, key, "摘要-" + businessId,
                List.of(), List.of()));
    }

    private void startBusinessWithId(long templateId, long businessId, String key) {
        startBusiness(templateId, businessId, key);
    }

    private boolean processActive(String processInstanceId) {
        return runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).count() > 0;
    }

    private long processCountForBusiness(long businessId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE business_type = ? AND business_id = ?",
                Long.class, TEST_BUSINESS_TYPE, businessId);
    }

    private ConditionSnapshot snapshotOf(Long processId) {
        String json = jdbcTemplate.queryForObject(
                "SELECT condition_snapshot FROM oa_process WHERE id = ?", String.class, processId);
        assertNotNull(json);
        return ConditionSnapshot.parse(json);
    }

    private void assertNullSnapshotValue(Long processId, String field) {
        assertNullSnapshotValue(snapshotOf(processId), field);
    }

    private void assertNullSnapshotValue(ConditionSnapshot snapshot, String field) {
        assertTrue(snapshot.field(field).isPresent(), field + " 应存在于快照");
        assertNull(snapshot.field(field).orElseThrow().value(), field + " 应为空");
    }

    private ProcessFormVo genericForm(long templateId, String formDataJson) {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(templateId);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":" + formDataJson + "}");
        return form;
    }

    private void assertApprovalPendingFor(SysUser user) {
        assertEquals(1, pendingFor(user).size(), user.getUsername() + " 应有待处理任务");
    }

    private List<ProcessVo> pendingFor(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 20), user).getRecords();
    }

    private void approvePending(SysUser approver, Long processId) {
        ProcessVo task = pendingFor(approver).stream()
                .filter(item -> item.getId() != null && item.getId().equals(processId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到审批 " + processId + " 的待处理任务"));
        ApprovalVo decision = new ApprovalVo();
        decision.setProcessId(processId);
        decision.setTaskId(task.getTaskId());
        decision.setStatus(1);
        approval.approve(approver, decision);
    }

    private int processStatus(Long processId) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId);
        return status == null ? -99 : status;
    }

    private Long latestProcess() {
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM oa_process", Long.class);
    }

    private String adminToken() {
        Long userId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username = 'admin'", Long.class);
        return authTokens.token(userId, "admin");
    }

    private static SysUser lisi() {
        return user(4L, "lisi", "李四");
    }

    private static SysUser zhangsan() {
        return user(3L, "zhangsan", "张三");
    }

    private static SysUser eve() {
        return user(5L, "eve", "小叶");
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }
}
