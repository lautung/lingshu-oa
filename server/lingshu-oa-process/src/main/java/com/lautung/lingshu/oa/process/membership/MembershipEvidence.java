package com.lautung.lingshu.oa.process.membership;

import java.util.List;

/**
 * 审批引擎的读侧形状：当前任务的 assignee 与候选用户。生产上由 ApprovalEngine 的
 * Flowable 适配器实现；成员资格不再单独注入本接口，而是经 PendingWorklist.handlers
 * 读取同一份引擎事实（ADR 0076）。
 */
public interface MembershipEvidence {

    List<CurrentTask> currentTasks(String processInstanceId);

    /**
     * 引擎侧任务快照：assignee、候选用户与任务名称（ADR 0069 多人来源按候选用户下发）。
     * 候选用户为空列表表示没有候选（BPMN 写死 assignee 的任务）；{@code name} 是
     * BPMN userTask 的 name（#597 待办选择展示），无名称时为 null。
     */
    record CurrentTask(String taskId, String assignee, List<String> candidates, String name,
                       String nodeId) {

        public CurrentTask {
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
        }

        /** 兼容构造：无任务名称、无节点标识。 */
        public CurrentTask(String taskId, String assignee, List<String> candidates, String name) {
            this(taskId, assignee, candidates, name, null);
        }

        /** 兼容构造：无任务名称。 */
        public CurrentTask(String taskId, String assignee, List<String> candidates) {
            this(taskId, assignee, candidates, null, null);
        }

        /** 兼容构造：无候选用户、无任务名称（纯 assignee 任务）。 */
        public CurrentTask(String taskId, String assignee) {
            this(taskId, assignee, List.of(), null, null);
        }
    }
}
