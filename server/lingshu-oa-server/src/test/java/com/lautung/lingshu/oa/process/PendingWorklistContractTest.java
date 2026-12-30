package com.lautung.lingshu.oa.process;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.framework.observability.SlowSqlCollector;
import com.lautung.lingshu.oa.framework.observability.SlowSqlCollector.SlowSqlEntry;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.approval.TestApprovalEngine;
import com.lautung.lingshu.oa.process.read.ApprovalListReader;
import com.lautung.lingshu.oa.process.service.Approval;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.vo.process.AddSignVo;
import com.lautung.lingshu.oa.vo.process.ProcessFormVo;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import org.flowable.engine.HistoryService;
import org.junit.jupiter.api.AfterEach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 待处理列表合同（#468）：同一审批同时命中引擎源与加签源时每人每审批一行（引擎源优先、
 * 字段不互相覆盖、total 不重复计数）；显示名解析按一次批量查询取全，不逐 username 查库。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:lingshu_oa_pending_worklist_contract;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP",
        "lingshu.oa.sql.slow-sql.enabled=true",
        "lingshu.oa.sql.slow-sql.threshold-ms=0"
})
@ActiveProfiles("test")
@Import(com.lautung.lingshu.oa.support.TestApprovalEngineConfig.class)
@Sql({"/auth-contract-schema.sql", "/approval-contract-schema.sql"})
public class PendingWorklistContractTest {

    private static final String APPROVE = "APPROVE";

    /** 只按 SQL 文本认「查 sys_user 表」，不钉 MyBatis-Plus 语句 id（#461 review）。 */
    private static final Pattern SYS_USER_QUERY = Pattern.compile("(?is)\\bfrom\\s+sys_user\\b");

    @Autowired
    private Approval approval;

    @Autowired
    private ApprovalListReader approvalListReader;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestApprovalEngine testApprovalEngine;

    @Autowired
    private SlowSqlCollector slowSqlCollector;

    @BeforeEach
    public void deployParallelTemplate() throws Exception {
        testApprovalEngine.reset();
        runtimeService.createProcessInstanceQuery().list()
                .forEach(instance -> runtimeService.deleteProcessInstance(instance.getId(), "contract-reset"));
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("approvalParallel")
                .list()
                .forEach(definition -> repositoryService.deleteDeployment(definition.getDeploymentId(), true));
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        ProcessTemplate template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "approvalParallel.zip", "application/zip", parallelZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    @Test
    public void sameApprovalHittingEngineAndAddSignSourcesYieldsOneEngineRow() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");
        SysUser lisi = user(4L, "lisi", "李四");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo zhangsanRow = pending(zhangsan).getRecords().get(0);
        Long processId = zhangsanRow.getId();
        String engineTaskId = zhangsanRow.getTaskId();
        assertEquals(APPROVE, zhangsanRow.getActionKind());

        // 并行分支上李四的任务加签给张三：张三同时命中本审批的引擎 assignee 与加签任务两源。
        String lisiTaskId = pending(lisi).getRecords().get(0).getTaskId();
        approval.addSign(lisi, processId, addSignVo(lisiTaskId, 1, List.of(3L)));
        assertEquals(1L, count("SELECT COUNT(*) FROM oa_process_add_sign_task WHERE process_id = "
                + processId + " AND assignee_id = 3 AND status = 'PENDING'"));

        IPage<ProcessVo> page = pending(zhangsan);

        assertEquals(1, page.getTotal(), "同一审批同时命中两源 total 只计一行");
        assertEquals(1, page.getRecords().size(), "同一审批同时命中两源不得产生重复行");
        ProcessVo row = page.getRecords().get(0);
        assertEquals(processId, row.getId());
        assertEquals(engineTaskId, row.getTaskId(), "引擎源优先，行字段不得被加签源覆盖");
        assertEquals(APPROVE, row.getActionKind());
        assertFalse(Boolean.TRUE.equals(row.getSuspended()));
    }

    @Test
    public void pendingHandlerNamesBatchResolveEngineUsernamesInOneQuery() {
        SysUser alice = user(2L, "alice", "小艾");
        SysUser zhangsan = user(3L, "zhangsan", "张三");

        approval.startUp(alice, publishedLeaveForm());
        ProcessVo zhangsanRow = pending(zhangsan).getRecords().get(0);
        Long processId = zhangsanRow.getId();
        String taskId = zhangsanRow.getTaskId();
        // 一审任务改造成多候选人：显示名投影需要解析李四、小叶两个 username。
        taskService.unclaim(taskId);
        taskService.addUserIdentityLink(taskId, "lisi", IdentityLinkType.CANDIDATE);
        taskService.addUserIdentityLink(taskId, "eve", IdentityLinkType.CANDIDATE);

        List<SlowSqlEntry> before = slowSqlCollector.snapshot();
        approval.urge(alice, processId);
        List<String> sysUserQueries = freshEntries(before, slowSqlCollector.snapshot()).stream()
                .map(SlowSqlEntry::sql)
                .filter(sql -> sql != null && SYS_USER_QUERY.matcher(sql).find())
                .toList();

        assertEquals(1, sysUserQueries.size(),
                "显示名投影必须一次批量取用户，不得逐 username 查库: " + sysUserQueries);
        String targets = jdbcTemplate.queryForObject(
                "SELECT target_user_name FROM oa_process_record "
                        + "WHERE process_id = ? AND action_type = 'URGE'",
                String.class, processId);
        assertEquals(Set.of("李四", "小叶"),
                Set.copyOf(List.of(targets.split("、"))),
                "显示名解析结果不变: " + targets);
    }

    private static List<SlowSqlEntry> freshEntries(List<SlowSqlEntry> before, List<SlowSqlEntry> after) {
        int fresh = after.size();
        if (!before.isEmpty()) {
            for (int i = 0; i < after.size(); i++) {
                if (after.get(i) == before.get(0)) {
                    fresh = i;
                    break;
                }
            }
        }
        return after.subList(0, fresh);
    }

    private IPage<ProcessVo> pending(SysUser user) {
        return approvalListReader.pending(new Page<>(1, 10), user);
    }

    private long count(String sql) {
        Long result = jdbcTemplate.queryForObject(sql, Long.class);
        return result == null ? 0L : result;
    }

    private static AddSignVo addSignVo(String taskId, int signType, List<Long> assigneeIds) {
        AddSignVo vo = new AddSignVo();
        vo.setTaskId(taskId);
        vo.setSignType(signType);
        vo.setAssigneeIds(assigneeIds);
        return vo;
    }

    private static ProcessFormVo publishedLeaveForm() {
        ProcessFormVo form = new ProcessFormVo();
        form.setProcessTemplateId(1L);
        form.setProcessTypeId(1L);
        form.setFormValues("{\"formData\":{\"days\":1},\"formShowData\":{\"请假天数\":1}}");
        return form;
    }

    private static SysUser user(Long id, String username, String name) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername(username);
        user.setName(name);
        return user;
    }

    private static byte[] parallelZip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream bpmn = PendingWorklistContractTest.class.getClassLoader()
                     .getResourceAsStream("process/approval-parallel.bpmn20.xml");
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (bpmn == null) {
                throw new IllegalStateException("并行审批合同 BPMN 不存在");
            }
            zip.putNextEntry(new ZipEntry("approval-parallel.bpmn20.xml"));
            bpmn.transferTo(zip);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @TestConfiguration
    static class InMemoryRedisConfig {
        @Bean
        @Primary
        public RedisTemplate<String, String> redisTemplate() {
            return new com.lautung.lingshu.oa.support.InMemoryRedisTemplate();
        }
    }
    @AfterEach
    void clearFlowableEngineState() {
        FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
    }

}
