package com.lautung.lingshu.oa.process.publication;

import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.UserTask;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 上传流程 zip 里的 BPMN userTask 列表解析（ADR 0069，#285）。纯函数 module：
 * 给配置页的节点清单与发布校验「每节点至少一个来源（规则或 BPMN assignee）」共用。
 *
 * <p>与部署器同一套识别口径（.bpmn20.xml / .bpmn / .xml 条目，Flowable 转换器）：
 * 一个 zip 多个 process 时优先取 key 命中的那个，没有命中取第一个可解析的。
 * 解析不出 BPMN 抛 {@link IllegalArgumentException}——上传可以保存，发布时据此拒绝。
 */
public final class BpmnUserTasks {

    public static final String NO_BPMN_MESSAGE = BpmnProcessSelector.NO_BPMN_MESSAGE;

    private BpmnUserTasks() {
    }

    /** BPMN userTask 快照：节点 id、节点名与写死的 assignee（可空）。 */
    public record UserTaskRef(String key, String name, String assignee) {
    }

    public static List<UserTaskRef> parse(byte[] zipBytes, String processDefinitionKey) {
        Process process = BpmnProcessSelector.select(zipBytes, processDefinitionKey);
        return userTasksOf(process);
    }

    /** 节点在 BPMN userTask 清单里的步序（1 起始，失败文案用）；不存在返回 0。 */
    public static int orderOf(String taskKey, List<UserTaskRef> userTasks) {
        if (taskKey == null || userTasks == null) {
            return 0;
        }
        for (int index = 0; index < userTasks.size(); index++) {
            if (taskKey.equals(userTasks.get(index).key())) {
                return index + 1;
            }
        }
        return 0;
    }

    private static List<UserTaskRef> userTasksOf(Process process) {
        List<UserTaskRef> refs = new ArrayList<>();
        for (UserTask task : process.findFlowElementsOfType(UserTask.class)) {
            refs.add(new UserTaskRef(task.getId(), task.getName(), emptyToNull(task.getAssignee())));
        }
        return List.copyOf(refs);
    }

    private static String emptyToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }
}
