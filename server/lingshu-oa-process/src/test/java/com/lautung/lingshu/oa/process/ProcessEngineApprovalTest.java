package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.framework.page.PageWindow;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.common.engine.api.delegate.event.AbstractFlowableEventListener;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventType;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.delegate.event.FlowableActivityEvent;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ProcessEngineApprovalTest {

    private static final String NO_END_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:activiti="http://activiti.org/bpmn"
                         targetNamespace="http://www.activiti.org/processdef">
              <process id="approvalNoEnd" isExecutable="true">
                <startEvent id="start"/>
                <userTask id="only" name="仅审批" activiti:assignee="zhangsan"/>
                <sequenceFlow id="flow1" sourceRef="start" targetRef="only"/>
              </process>
            </definitions>
            """;

    private ProcessEngine processEngine;

    @BeforeEach
    public void startEngine() {
        processEngine = ProcessEngineConfiguration
                .createStandaloneInMemProcessEngineConfiguration()
                .setHistory("full")
                .setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE)
                .setJdbcUrl("jdbc:h2:mem:approval-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1")
                .buildProcessEngine();
        processEngine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("process/approval-two-step.bpmn20.xml")
                .deploy();
    }

    @AfterEach
    public void stopEngine() {
        if (processEngine != null) {
            processEngine.close();
        }
    }

    private Task taskOfInstance(String processInstanceId) {
        return ProcessEngineApproval.pendingTasks(processEngine.getTaskService(), "zhangsan", 0, 10)
                .stream()
                .filter(task -> processInstanceId.equals(task.getProcessInstanceId()))
                .findFirst()
                .orElseThrow();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("并发合同等待超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("并发合同被中断", e);
        }
    }

    @Test
    public void pendingQueryReturnsTaskAssignedToCurrentUser() {
        ProcessInstance instance = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "12");

        List<Task> zhangsan = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10);
        List<Task> lisi = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10);

        assertEquals(1, zhangsan.size());
        assertEquals(instance.getId(), zhangsan.get(0).getProcessInstanceId());
        assertEquals("12", processEngine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(zhangsan.get(0).getProcessInstanceId())
                .singleResult()
                .getBusinessKey());
        assertTrue(lisi.isEmpty());
        assertEquals(1L, ProcessEngineApproval.pendingCount(processEngine.getTaskService(), "zhangsan"));
    }

    @Test
    public void completeMovesTaskFromPendingToNextAssignee() {
        processEngine.getRuntimeService().startProcessInstanceByKey("approvalTwoStep", "12");
        Task pending = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);

        ProcessEngineApproval.complete(processEngine.getTaskService(), pending.getId());

        assertTrue(ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).isEmpty());
        assertEquals(1, ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).size());
    }

    @Test
    public void rejectRewiresCurrentNodeToEndAndLeavesLaterInstancesIntact() {
        ProcessInstance rejected = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "12");
        Task first = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);

        ProcessEngineApproval.rejectToEnd(
                processEngine.getRuntimeService(),
                processEngine.getRepositoryService(),
                processEngine.getTaskService(),
                processEngine.getManagementService(),
                first.getId(),
                "审批被拒绝");

        assertTrue(ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).isEmpty());
        assertTrue(ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).isEmpty());
        assertNotNull(processEngine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(rejected.getId())
                .singleResult()
                .getEndTime());

        processEngine.getRuntimeService().startProcessInstanceByKey("approvalTwoStep", "13");
        Task nextFirst = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);
        ProcessEngineApproval.complete(processEngine.getTaskService(), nextFirst.getId());
        assertEquals(1, ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).size());
    }

    @Test
    public void rejectCancelsOtherParallelBranchTasksWithReasonAndCompletesInstance() {
        processEngine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("process/approval-parallel.bpmn20.xml")
                .deploy();
        ProcessInstance instance = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalParallel", "77");
        Task rejectingTask = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);
        Task otherBranchTask = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).get(0);

        ProcessEngineApproval.rejectToEnd(
                processEngine.getRuntimeService(),
                processEngine.getRepositoryService(),
                processEngine.getTaskService(),
                processEngine.getManagementService(),
                rejectingTask.getId(),
                "审批被拒绝");

        assertTrue(ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).isEmpty(),
                "拒绝人不再有待处理");
        assertTrue(ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).isEmpty(),
                "其他并行路径的活动任务必须一并取消，不留残留待办");
        assertEquals(0L, processEngine.getTaskService().createTaskQuery()
                .processInstanceId(instance.getId()).count(), "整实例不应再有活动任务");
        assertEquals(0L, processEngine.getRuntimeService().createProcessInstanceQuery()
                .processInstanceId(instance.getId()).count(), "整实例应结束");
        HistoricProcessInstance historic = processEngine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertNotNull(historic.getEndTime());
        assertEquals("completed", historic.getState(),
                "拒绝仍是走到结束节点完成流程，不是撤回的 cancelled 语义（ADR 0087）");
        HistoricTaskInstance cancelled = processEngine.getHistoryService()
                .createHistoricTaskInstanceQuery()
                .taskId(otherBranchTask.getId())
                .singleResult();
        assertEquals("审批被拒绝", cancelled.getDeleteReason(),
                "被取消任务必须记录取消原因");
    }

    private static final String CALL_ACTIVITY_PARENT_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:activiti="http://activiti.org/bpmn"
                         targetNamespace="http://www.activiti.org/processdef">
              <process id="approvalCallParent" isExecutable="true">
                <startEvent id="start"/>
                <parallelGateway id="fork"/>
                <userTask id="first" name="一审" activiti:assignee="zhangsan"/>
                <callActivity id="call" calledElement="approvalCallChild"/>
                <parallelGateway id="join"/>
                <endEvent id="end"/>
                <sequenceFlow id="flow1" sourceRef="start" targetRef="fork"/>
                <sequenceFlow id="flow2" sourceRef="fork" targetRef="first"/>
                <sequenceFlow id="flow3" sourceRef="fork" targetRef="call"/>
                <sequenceFlow id="flow4" sourceRef="first" targetRef="join"/>
                <sequenceFlow id="flow5" sourceRef="call" targetRef="join"/>
                <sequenceFlow id="flow6" sourceRef="join" targetRef="end"/>
              </process>
            </definitions>
            """;

    private static final String CALL_ACTIVITY_CHILD_BPMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:activiti="http://activiti.org/bpmn"
                         targetNamespace="http://www.activiti.org/processdef">
              <process id="approvalCallChild" isExecutable="true">
                <startEvent id="childStart"/>
                <userTask id="childTask" name="子流程审批" activiti:assignee="lisi"/>
                <endEvent id="childEnd"/>
                <sequenceFlow id="childFlow1" sourceRef="childStart" targetRef="childTask"/>
                <sequenceFlow id="childFlow2" sourceRef="childTask" targetRef="childEnd"/>
              </process>
            </definitions>
            """;

    @Test
    public void rejectCancelsCallActivitySubProcessInstanceAndItsTasks() {
        processEngine.getRepositoryService()
                .createDeployment()
                .addString("process/approval-call-parent.bpmn20.xml", CALL_ACTIVITY_PARENT_BPMN)
                .addString("process/approval-call-child.bpmn20.xml", CALL_ACTIVITY_CHILD_BPMN)
                .deploy();
        ProcessInstance parent = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalCallParent", "88");
        Task rejectingTask = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);
        Task childTask = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).get(0);
        assertEquals(1L, processEngine.getRuntimeService().createProcessInstanceQuery()
                .processDefinitionKey("approvalCallChild").count(), "子流程实例应已启动");

        ProcessEngineApproval.rejectToEnd(
                processEngine.getRuntimeService(),
                processEngine.getRepositoryService(),
                processEngine.getTaskService(),
                processEngine.getManagementService(),
                rejectingTask.getId(),
                "审批被拒绝");

        assertTrue(ProcessEngineApproval.pendingTasks(
                        processEngine.getTaskService(), "lisi", 0, 10).isEmpty(),
                "CallActivity 子流程待办不得残留");
        assertEquals(0L, processEngine.getTaskService().createTaskQuery()
                .taskId(childTask.getId()).count(), "子流程任务应被删除");
        assertEquals(0L, processEngine.getRuntimeService().createProcessInstanceQuery()
                .processDefinitionKey("approvalCallChild").count(), "子流程实例应被取消");
        HistoricTaskInstance cancelledChild = processEngine.getHistoryService()
                .createHistoricTaskInstanceQuery()
                .taskId(childTask.getId())
                .singleResult();
        assertEquals("审批被拒绝", cancelledChild.getDeleteReason(), "子流程任务记录取消原因");
        HistoricProcessInstance childHistoric = processEngine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(childTask.getProcessInstanceId())
                .singleResult();
        assertNotNull(childHistoric.getEndTime(), "子流程历史实例应结束");
        assertEquals("cancelled", childHistoric.getState(), "子流程按取消语义收尾");
        assertNotNull(processEngine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(parent.getId())
                .singleResult()
                .getEndTime(), "主实例仍按拒绝结束节点完成");
    }

    @Test
    public void rejectFailsExplicitlyWhenFlowHasNoEndEventAndKeepsTaskActive() {
        processEngine.getRepositoryService()
                .createDeployment()
                .addString("process/approval-no-end.bpmn20.xml", NO_END_BPMN)
                .deploy();
        ProcessInstance instance = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalNoEnd", "99");
        Task task = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);

        FlowableException failure = assertThrows(FlowableException.class,
                () -> ProcessEngineApproval.rejectToEnd(
                        processEngine.getRuntimeService(),
                        processEngine.getRepositoryService(),
                        processEngine.getTaskService(),
                        processEngine.getManagementService(),
                        task.getId(),
                        "审批被拒绝"));

        assertTrue(failure.getMessage().contains("结束节点"),
                "缺失终点必须显式命名失败原因，不静默返回");
        assertEquals(1L, processEngine.getTaskService().createTaskQuery().taskId(task.getId()).count(),
                "拒绝终结失败后引擎任务必须保持活动（与审批账本审批中一致）");
        assertEquals(1L, processEngine.getRuntimeService().createProcessInstanceQuery()
                .processInstanceId(instance.getId()).count());
        assertNull(processEngine.getHistoryService().createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId()).singleResult().getEndTime());
    }

    @Test
    public void rejectDoesNotMutateSharedBpmnModelWhileConcurrentApprovalAdvances() throws Exception {
        ProcessInstance rejecting = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "12");
        ProcessInstance normal = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "13");
        Task rejectingTask = taskOfInstance(rejecting.getId());
        Task normalTask = taskOfInstance(normal.getId());

        CountDownLatch reachedEnd = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AbstractFlowableEventListener endBlocker = new AbstractFlowableEventListener() {
            @Override
            public void onEvent(FlowableEvent event) {
                if (event.getType() == FlowableEngineEventType.ACTIVITY_STARTED
                        && event instanceof FlowableActivityEvent activity
                        && "end".equals(activity.getActivityId())
                        && rejecting.getId().equals(activity.getProcessInstanceId())) {
                    reachedEnd.countDown();
                    await(release);
                }
            }

            @Override
            public boolean isFailOnException() {
                return true;
            }

            @Override
            public Collection<? extends FlowableEventType> getTypes() {
                return Set.of(FlowableEngineEventType.ACTIVITY_STARTED);
            }
        };
        processEngine.getRuntimeService()
                .addEventListener(endBlocker, FlowableEngineEventType.ACTIVITY_STARTED);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> rejectingFuture = executor.submit(() -> ProcessEngineApproval.rejectToEnd(
                    processEngine.getRuntimeService(),
                    processEngine.getRepositoryService(),
                    processEngine.getTaskService(),
                    processEngine.getManagementService(),
                    rejectingTask.getId(),
                    "审批被拒绝"));
            assertTrue(reachedEnd.await(10, TimeUnit.SECONDS), "拒绝终结应进入结束节点");
            BpmnModel shared = processEngine.getRepositoryService()
                    .getBpmnModel(rejectingTask.getProcessDefinitionId());
            FlowNode first = (FlowNode) shared.getMainProcess().getFlowElement("first");
            assertEquals(List.of("flow2"),
                    first.getOutgoingFlows().stream().map(SequenceFlow::getId).toList(),
                    "拒绝终结进行中不得改写共享 BpmnModel");

            ProcessEngineApproval.complete(processEngine.getTaskService(), normalTask.getId());
            List<Task> lisiTasks = ProcessEngineApproval.pendingTasks(
                    processEngine.getTaskService(), "lisi", 0, 10);
            assertTrue(lisiTasks.stream().anyMatch(task -> normal.getId().equals(task.getProcessInstanceId())),
                    "并发正常通过应进入第二节点，不受拒绝路径污染");

            release.countDown();
            rejectingFuture.get(10, TimeUnit.SECONDS);
            assertNotNull(processEngine.getHistoryService()
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(rejecting.getId())
                    .singleResult()
                    .getEndTime());
        } finally {
            release.countDown();
            processEngine.getRuntimeService().removeEventListener(endBlocker);
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    public void currentTasksTreatBlankProcessInstanceIdAsEmpty() {
        assertTrue(ProcessEngineApproval.currentTasks(processEngine.getTaskService(), null).isEmpty());
        assertTrue(ProcessEngineApproval.currentTasks(processEngine.getTaskService(), "").isEmpty());
    }

    @Test
    public void businessKeysResolveRunningInstancesInOneBatch() {
        ProcessInstance instance = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "12");

        Map<String, String> keys = ProcessEngineApproval.businessKeys(
                processEngine.getRuntimeService(),
                Set.of(instance.getId(), "missing"));

        assertEquals(Map.of(instance.getId(), "12"), keys,
                "存在的实例按 id 映射 businessKey，缺失实例不进映射");
        assertTrue(ProcessEngineApproval.businessKeys(
                processEngine.getRuntimeService(), Set.of()).isEmpty());
        assertTrue(ProcessEngineApproval.businessKeys(processEngine.getRuntimeService(), null).isEmpty());
    }

    @Test
    public void businessKeysAcceptsExactlyThePageWindowLimitAndRejectsBeyondIt() {
        Set<String> fullPage = new HashSet<>();
        for (int i = 0; i < (int) PageWindow.MAX_LIMIT; i++) {
            fullPage.add("missing-" + i);
        }

        // 恰好 MAX_LIMIT 放行：整页回查集合是唯一合法调用形态，缺失实例不进映射。
        assertTrue(ProcessEngineApproval.businessKeys(
                processEngine.getRuntimeService(), fullPage).isEmpty(),
                "恰好一页上限的集合必须放行");

        fullPage.add("over-limit");
        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
                () -> ProcessEngineApproval.businessKeys(processEngine.getRuntimeService(), fullPage));
        assertTrue(rejected.getMessage().contains(String.valueOf(PageWindow.MAX_LIMIT)),
                "拒绝消息必须说明上限来源（PageWindow.MAX_LIMIT）");
    }

    @Test
    public void reassignPermanentlyMovesTaskAndDropsTransferrerCandidateLink() {
        ProcessInstance instance = processEngine.getRuntimeService()
                .startProcessInstanceByKey("approvalTwoStep", "12");
        Task first = ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "zhangsan", 0, 10).get(0);
        // 转办人同时是候选人（动态审批人来源）时的关键边界：候选身份必须一并移除，
        // 否则转办经手人借候选链接继续出现在待处理并可处理（#288，ADR 0068）。
        processEngine.getTaskService().addUserIdentityLink(
                first.getId(), "zhangsan", org.flowable.identitylink.api.IdentityLinkType.CANDIDATE);
        ProcessEngineApproval.reassign(
                processEngine.getTaskService(), first.getId(), "zhangsan", "lisi");

        Task reassigned = processEngine.getTaskService()
                .createTaskQuery().taskId(first.getId()).singleResult();
        assertEquals("lisi", reassigned.getAssignee());
        assertTrue(ProcessEngineApproval.pendingTasks(
                        processEngine.getTaskService(), "zhangsan", 0, 10).isEmpty(),
                "转办经手人不得再出现在待处理（assignee 与候选身份都已移除）");
        assertEquals(1, ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "lisi", 0, 10).size());
        assertEquals(instance.getId(), reassigned.getProcessInstanceId());
    }

    @Test
    public void reassignRejectsMissingTaskWithNamedNotFound() {
        assertThrows(org.flowable.common.engine.api.FlowableObjectNotFoundException.class,
                () -> ProcessEngineApproval.reassign(
                        processEngine.getTaskService(), "missing-task", "zhangsan", "lisi"));
    }

    @Test
    public void candidateTasksArePendingForTheCandidateUntilClaimed() {
        // 待处理第二源（#288，ADR 0068 修订 ADR 0045）：未认领任务上候选人与 assignee 同查；
        // 任务被认领后（assignee 非空）原候选人不再以候选人身份出现在待处理（处理即认领）。
        org.flowable.task.api.Task unclaimed = processEngine.getTaskService().newTask();
        unclaimed.setName("candidate-task");
        processEngine.getTaskService().saveTask(unclaimed);
        processEngine.getTaskService().addUserIdentityLink(
                unclaimed.getId(), "wangwu", org.flowable.identitylink.api.IdentityLinkType.CANDIDATE);

        assertEquals(1, ProcessEngineApproval.pendingTasks(
                processEngine.getTaskService(), "wangwu", 0, 10).size());
        assertEquals(1L, ProcessEngineApproval.pendingCount(processEngine.getTaskService(), "wangwu"));

        processEngine.getTaskService().claim(unclaimed.getId(), "zhangsan");
        assertEquals(0, ProcessEngineApproval.pendingTasks(
                        processEngine.getTaskService(), "wangwu", 0, 10).size(),
                "被认领后原候选人的待处理行消失（Flowable taskCandidateOrAssigned 语义）");
        assertEquals(1L, ProcessEngineApproval.pendingCount(processEngine.getTaskService(), "zhangsan"));
        processEngine.getTaskService().deleteTask(unclaimed.getId(), true);
    }
}
