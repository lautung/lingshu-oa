package com.lautung.lingshu.oa.process.approval;

import com.lautung.lingshu.oa.process.membership.MembershipEvidence;

import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审批对流程引擎的读写 port。写入命令与读取证据共用同一个实现；本 interface 不暴露 Flowable 类型，
 * 实现负责把引擎任务映射成 port 记录。{@code CurrentTask} 由父接口定义，全系统只有一份。
 */
public interface ApprovalEngine extends MembershipEvidence {

    String start(String processDefinitionId, String businessKey, Map<String, Object> variables);

    void complete(String taskId);

    /**
     * 处理动作本身认领（ADR 0069）：任务尚无 assignee 时把处理人写为 assignee；
     * 已有 assignee 时不动（认领冲突在 complete 上显式失败）。
     */
    void claim(String taskId, String username);

    void rejectToEnd(String taskId);

    /**
     * 整实例拒绝收尾（#598）：拒绝任务迁到结束节点，其他路径的活动任务/执行一并取消并记录
     * 取消原因。默认实现退回单任务终结，供既有测试替身兼容；真实适配器必须覆盖。
     */
    default void rejectToEnd(String taskId, String cancelReason) {
        rejectToEnd(taskId);
    }

    /**
     * 取消整个运行时实例（ADR 0068 撤回）：唯一入口，历史落 {@code STATE_=cancelled}。
     * 实例已不存在（并发对手已结束它）时实现抛 {@code FlowableObjectNotFoundException}。
     */
    void cancel(String processInstanceId, String reason);

    /**
     * 转办的引擎命令（ADR 0068，#288）：把任务永久改派给目标用户；转办人自己的候选身份
     * 一并移除（转办经手人只读，不得借候选身份继续处理）。任务已被并发对手处理掉时实现
     * 抛 {@code FlowableObjectNotFoundException}。
     */
    void reassign(String taskId, String fromUsername, String toUsername);

    /**
     * 待处理第一/二源（ADR 0068 修订 ADR 0045）：assignee 或候选人之一的任务
     * （Flowable {@code taskCandidateOrAssigned}）。
     */
    List<PendingTask> pendingTasks(String username, int firstResult, int maxResults);

    long pendingCount(String username);

    /**
     * 按流程实例 id 集合批量读取当前任务（评审 5107757262）：默认逐个委托 {@link #currentTasks(String)}，
     * 真实适配器一次批量查询后按实例分组。
     */
    default Map<String, List<CurrentTask>> currentTasksByProcessInstanceIds(
            Collection<String> processInstanceIds) {
        Map<String, List<CurrentTask>> result = new LinkedHashMap<>();
        if (processInstanceIds == null) {
            return result;
        }
        for (String instanceId : processInstanceIds) {
            if (instanceId != null && !instanceId.isBlank()) {
                result.put(instanceId, currentTasks(instanceId));
            }
        }
        return result;
    }

    /**
     * 会签节点上下文（#599）：任务所在节点、进入节点时冻结的会签名单与同节点当前任务
     * 处理人。或签节点/旧部署没有冻结名单时 {@code roster} 为空；任务不存在返回 null。
     * 默认实现返回 null，供既有测试替身兼容；真实适配器必须覆盖。
     */
    default CountersignContext countersignContext(String processInstanceId, String taskId) {
        return null;
    }

    /**
     * 任务所在节点（BPMN taskDefinitionKey）：用于审批推进时只解除实际越过/新到达节点的阻断。
     * 默认实现返回 null，供既有测试替身兼容；真实适配器必须覆盖。
     */
    default String taskNodeId(String taskId) {
        return null;
    }

    /** 会签节点上下文快照：节点 id、冻结名单（username 列表）与同节点当前任务处理人。 */
    record CountersignContext(String taskDefinitionKey, List<String> roster,
                              List<String> sameNodeAssignees) {

        public CountersignContext {
            roster = roster == null ? List.of() : List.copyOf(roster);
            sameNodeAssignees = sameNodeAssignees == null ? List.of() : List.copyOf(sameNodeAssignees);
        }
    }

    record PendingTask(String taskId, String processInstanceId, String businessKey,
                       String assignee, Date createTime, String name) {

        /** 兼容构造：无任务名称。 */
        public PendingTask(String taskId, String processInstanceId, String businessKey,
                           String assignee, Date createTime) {
            this(taskId, processInstanceId, businessKey, assignee, createTime, null);
        }
    }
}
