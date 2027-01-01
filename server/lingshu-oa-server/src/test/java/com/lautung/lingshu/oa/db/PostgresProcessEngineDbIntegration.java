package com.lautung.lingshu.oa.db;

import com.lautung.lingshu.oa.process.ProcessEngineApproval;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.PostgresTestDatabase;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 PostgreSQL 上的 Flowable 8 引擎生命周期合同（#639 T03）：空 PG 启动自动建表并与
 * PG Flyway V1 业务表并存、无显式 database-type 自动探测 postgres、重启保留实例/任务/历史
 * 并可继续办理、重复初始化/升级幂等且不干扰 Flyway history、业务表与引擎实例/任务/历史关联。
 */
@PostgresDbIntegrationTest
class PostgresProcessEngineDbIntegration {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_proc_engine_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private ProcessEngine processEngine;

    @Autowired
    private Environment environment;

    @BeforeEach
    void cleanRuntimeState() {
        PostgresProcessFixtures.clearApprovalState(jdbcTemplate, runtimeService, historyService);
    }

    @AfterEach
    void clearAfterTest() {
        PostgresProcessFixtures.clearApprovalState(jdbcTemplate, runtimeService, historyService);
    }

    @Test
    void springStartsWithFlowableOnEmptyPostgresAndCoexistsWithFlywayBaseline() {
        assertEquals(3, count("SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE version IN ('1', '2', '3') AND success = TRUE"),
                "PG V1 基线、V2 唯一约束与 V3 兼容口径应由 Flyway 应用");
        assertEquals(0, count("SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE lower(script) LIKE '%act_%' OR lower(script) LIKE '%flw_%'"),
                "Flowable 引擎表不应由 Flyway 管理");

        assertTrue(tableExists("oa_process"), "业务表 oa_process 应存在");
        assertTrue(tableExists("oa_process_record"));
        assertTrue(tableExists("oa_process_add_sign_task"));
        assertTrue(tableExists("sys_user"));
        assertFalse(engineTablesInCurrentDatabase("act_").isEmpty(),
                "Flowable 应在空 PG 上自动创建 ACT_* 表");
        assertFalse(engineTablesInCurrentDatabase("flw_").isEmpty(), "Flowable 应创建 FLW_* 表");

        String schemaVersion = jdbcTemplate.queryForObject(
                "SELECT value_ FROM ACT_GE_PROPERTY WHERE name_ = 'schema.version'", String.class);
        assertNotNull(schemaVersion, "引擎 schema.version 应写入 ACT_GE_PROPERTY");
        assertFalse(schemaVersion.isBlank());

        // 未显式配置 flowable.database-type：引擎从 JDBC 连接自动探测 PostgreSQL。
        assertNull(environment.getProperty("flowable.database-type"));
        assertNull(environment.getProperty("flowable.databaseType"));
        assertEquals("postgres",
                ((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration()).getDatabaseType());
    }

    @Test
    void standaloneEngineOnFlywayBaselineAutoDetectsPostgresAndRestartKeepsState() throws Exception {
        String database = PostgresTestDatabase.createEmptyDatabase("pg_proc_engine");
        Flyway flyway = PostgresTestDatabase.flyway(
                database, PostgresDbIntegrationSupport.MIGRATION_LOCATION);
        flyway.migrate();
        assertEquals(6, queryInt(database, "SELECT COUNT(*) FROM flyway_schema_history"));
        assertTrue(engineTables(database, "act_").isEmpty(), "引擎建表前不应有 ACT_* 表");

        String instanceId;
        ProcessEngine first = standaloneEngine(database);
        try {
            assertEquals("postgres",
                    ((ProcessEngineConfigurationImpl) first.getProcessEngineConfiguration()).getDatabaseType(),
                    "standalone 引擎应自动探测 PostgreSQL，无需显式 database-type");
            assertFalse(engineTables(database, "act_").isEmpty(), "引擎首启应在既有业务表旁自动建 ACT_* 表");
            assertNotNull(queryString(database,
                    "SELECT value_ FROM ACT_GE_PROPERTY WHERE name_ = 'schema.version'"));
            assertTrue(queryInt(database, "SELECT COUNT(*) FROM flyway_schema_history") == 6,
                    "引擎建表不得写入 Flyway history");

            first.getRepositoryService().createDeployment()
                    .addClasspathResource("process/approval-two-step.bpmn20.xml")
                    .deploy();
            ProcessInstance instance = first.getRuntimeService()
                    .startProcessInstanceByKey("approvalTwoStep", "1001");
            instanceId = instance.getId();
            Task firstTask = ProcessEngineApproval.pendingTasks(
                    first.getTaskService(), "zhangsan", 0, 10).get(0);
            ProcessEngineApproval.complete(first.getTaskService(), firstTask.getId());
            assertEquals(1, ProcessEngineApproval.pendingTasks(
                    first.getTaskService(), "lisi", 0, 10).size());
        } finally {
            first.close();
        }

        // 模拟重启/升级：同一 PG 库重建引擎（database-schema-update=true），实例、任务、历史保留。
        ProcessEngine second = standaloneEngine(database);
        try {
            List<ProcessInstance> running = second.getRuntimeService()
                    .createProcessInstanceQuery().list();
            assertEquals(1, running.size(), "重启后活动实例应保留");
            assertEquals(instanceId, running.get(0).getId());
            assertEquals("1001", running.get(0).getBusinessKey());
            assertNotNull(second.getRepositoryService().createProcessDefinitionQuery()
                    .processDefinitionKey("approvalTwoStep").singleResult(), "重启后部署定义应保留");
            HistoricProcessInstance historic = second.getHistoryService()
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(instanceId).singleResult();
            assertNotNull(historic, "重启后历史实例应保留");
            assertNull(historic.getEndTime());
            assertEquals(1, second.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(instanceId).finished().count(), "第一节点完成历史应保留");
            Task secondTask = ProcessEngineApproval.pendingTasks(
                    second.getTaskService(), "lisi", 0, 10).get(0);
            assertEquals(instanceId, secondTask.getProcessInstanceId());

            ProcessEngineApproval.complete(second.getTaskService(), secondTask.getId());
            assertEquals(0L, second.getRuntimeService().createProcessInstanceQuery().count());
            HistoricProcessInstance completed = second.getHistoryService()
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(instanceId).singleResult();
            assertNotNull(completed.getEndTime(), "重启后应能继续办理直至实例结束");
            assertEquals("completed", completed.getState());
            assertEquals(2L, second.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(instanceId).finished().count());
        } finally {
            second.close();
        }

        // 升级路径：重复初始化幂等、Flyway 校验/重跑不受引擎表影响、历史数据仍在。
        assertEquals(6, queryInt(database, "SELECT COUNT(*) FROM flyway_schema_history"));
        flyway.validate();
        flyway.migrate();
        assertEquals(6, queryInt(database, "SELECT COUNT(*) FROM flyway_schema_history"),
                "Flyway 重跑与引擎表互不干扰");

        ProcessEngine third = standaloneEngine(database);
        try {
            HistoricProcessInstance completed = third.getHistoryService()
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(instanceId).singleResult();
            assertNotNull(completed);
            assertNotNull(completed.getEndTime(), "重复初始化/重启后已完成历史应保留");
            assertEquals(2L, third.getHistoryService().createHistoricTaskInstanceQuery()
                    .processInstanceId(instanceId).count());
            assertTrue(third.getRuntimeService().createProcessInstanceQuery().list().isEmpty());
        } finally {
            third.close();
        }
        assertEquals(6, queryInt(database, "SELECT COUNT(*) FROM flyway_schema_history"));
    }

    @Test
    void businessTablesLinkToEngineInstanceTaskAndHistory() throws Exception {
        String adminToken = PostgresProcessFixtures.loginAdmin(mockMvc);
        long aliceId = PostgresProcessFixtures.ensureUser(
                mockMvc, jdbcTemplate, adminToken, "pgeng_alice", "引擎小艾");
        PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "zhangsan", "张三");
        PostgresProcessFixtures.ensureUser(mockMvc, jdbcTemplate, adminToken, "lisi", "李四");
        long templateId = PostgresProcessFixtures.ensurePublishedTwoStepTemplate(
                mockMvc, jdbcTemplate, adminToken);
        String aliceToken = PostgresProcessFixtures.login(
                mockMvc, "pgeng_alice", PostgresProcessFixtures.PLAIN_PASSWORD);
        String zhangsanToken = PostgresProcessFixtures.login(
                mockMvc, "zhangsan", PostgresProcessFixtures.PLAIN_PASSWORD);
        String lisiToken = PostgresProcessFixtures.login(
                mockMvc, "lisi", PostgresProcessFixtures.PLAIN_PASSWORD);

        mockMvc.perform(post("/admin/process/startUp")
                        .header("token", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processTemplateId\":" + templateId
                                + ",\"formValues\":\"{\\\"formData\\\":{\\\"reason\\\":\\\"引擎关联\\\"}}\""
                                + ",\"idempotencyKey\":\"engine-link-key\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        Long processId = jdbcTemplate.queryForObject(
                "SELECT id FROM oa_process WHERE user_id = ? AND idempotency_key = 'engine-link-key'",
                Long.class, aliceId);
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId);
        assertNotNull(processId);
        assertNotNull(instanceId, "oa_process 应回填引擎实例 id");
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'INITIATE'"), "发起账本应关联业务行");

        assertEquals(instanceId, jdbcTemplate.queryForObject(
                "SELECT ID_ FROM ACT_RU_EXECUTION WHERE ID_ = ?", String.class, instanceId));
        assertEquals(String.valueOf(processId), jdbcTemplate.queryForObject(
                "SELECT BUSINESS_KEY_ FROM ACT_RU_EXECUTION WHERE ID_ = ?", String.class, instanceId),
                "引擎实例 businessKey 应为 oa_process.id");
        assertEquals("first", jdbcTemplate.queryForObject(
                "SELECT TASK_DEF_KEY_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId));
        assertEquals("zhangsan", jdbcTemplate.queryForObject(
                "SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId));
        assertEquals(String.valueOf(processId), jdbcTemplate.queryForObject(
                "SELECT BUSINESS_KEY_ FROM ACT_HI_PROCINST WHERE PROC_INST_ID_ = ?", String.class, instanceId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT START_TIME_ FROM ACT_HI_PROCINST WHERE PROC_INST_ID_ = ?", Object.class, instanceId));

        String firstTaskId = jdbcTemplate.queryForObject(
                "SELECT ID_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId);
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", zhangsanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + firstTaskId
                                + "\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals("second", jdbcTemplate.queryForObject(
                "SELECT TASK_DEF_KEY_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId));
        assertEquals("lisi", jdbcTemplate.queryForObject(
                "SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId));
        assertEquals(2, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId));
        assertEquals(1, count("SELECT COUNT(*) FROM oa_process_record WHERE process_id = " + processId
                + " AND action_type = 'APPROVE' AND operate_user_id = "
                + jdbcTemplate.queryForObject("SELECT id FROM sys_user WHERE username = 'zhangsan'", Long.class)));

        String secondTaskId = jdbcTemplate.queryForObject(
                "SELECT ID_ FROM ACT_RU_TASK WHERE PROC_INST_ID_ = ?", String.class, instanceId);
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", lisiToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + secondTaskId
                                + "\",\"status\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT status FROM oa_process WHERE id = ?", Integer.class, processId));
        assertEquals(0, count("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_ = '" + instanceId + "'"));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT END_TIME_ FROM ACT_HI_PROCINST WHERE PROC_INST_ID_ = ?", Object.class, instanceId));
        assertEquals(instanceId, jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE id = ?", String.class, processId));
    }

    private ProcessEngine standaloneEngine(String database) {
        return ProcessEngineConfiguration.createStandaloneProcessEngineConfiguration()
                .setJdbcUrl(PostgresTestDatabase.jdbcUrl(database))
                .setJdbcDriver("org.postgresql.Driver")
                .setJdbcUsername(PostgresTestDatabase.USER)
                .setJdbcPassword(PostgresTestDatabase.PASSWORD)
                .setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE)
                .setHistory("full")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
    }

    private List<String> engineTablesInCurrentDatabase(String prefix) {
        return jdbcTemplate.queryForList(
                "SELECT lower(table_name) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND lower(table_name) LIKE ? ORDER BY 1",
                String.class, prefix + "%");
    }

    private boolean tableExists(String tableName) {
        return count("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND lower(table_name) = '" + tableName + "'") == 1;
    }

    private long count(String sql) {
        return PostgresTestFixtures.countLong(jdbcTemplate, sql);
    }

    private static List<String> engineTables(String database, String prefix) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection connection = PostgresTestDatabase.connect(database);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT lower(table_name) FROM information_schema.tables "
                             + "WHERE table_schema = 'public' AND lower(table_name) LIKE ? ORDER BY 1")) {
            statement.setString(1, prefix + "%");
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    names.add(resultSet.getString(1));
                }
            }
        }
        return names;
    }

    private static int queryInt(String database, String sql) throws SQLException {
        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private static String queryString(String database, String sql) throws SQLException {
        try (Connection connection = PostgresTestDatabase.connect(database);
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }
}
