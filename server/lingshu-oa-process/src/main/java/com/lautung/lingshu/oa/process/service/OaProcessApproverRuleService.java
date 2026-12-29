package com.lautung.lingshu.oa.process.service;

import com.lautung.lingshu.oa.model.process.ProcessApproverRule;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.cc.CarbonCopyRecipient;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition;
import com.lautung.lingshu.oa.process.publication.BpmnUserTasks;
import com.lautung.lingshu.oa.vo.process.ApproverRuleRequest;

import java.util.List;
import java.util.Map;

/**
 * 审批人规则（ADR 0069，#285）：未发布可改（整体替换），发布时随产物冻结。
 * 本 service 拥有规则行的读写与两条校验——保存校验与发布校验（每节点至少一个来源、
 * 规则目标存在且启用），全部 201 命名拒绝。
 */
public interface OaProcessApproverRuleService {

    /** 模板的当前规则行（配置页回显）。 */
    List<ProcessApproverRule> findRules(Long templateId);

    /** 一批模板版本的规则行，按版本 id 分组（历史版本详情/列表批量展示，#570）。 */
    Map<Long, List<ProcessApproverRule>> findRulesByTemplateIds(java.util.Collection<Long> templateIds);

    /**
     * 模板上传 zip 的 BPMN userTask 清单（配置页节点来源；BPMN 解析不出时为空列表，
     * 允许保存、发布时拒绝）。
     */
    List<BpmnUserTasks.UserTaskRef> findUserTasks(ProcessTemplate template);

    /** 配置页一次读取：节点清单 + 当前规则。 */
    RuleConfig readConfig(Long templateId);

    /** 整体替换未发布模板的规则；请求为空列表即清空。校验失败 201，不落半份规则。 */
    void replaceRules(Long templateId, List<ApproverRuleRequest> requests);

    /**
     * 发布校验（在 publish 里、部署之前调用）：每个 userTask 至少一个来源
     * （规则或 BPMN assignee）、每条规则目标存在且启用、规则节点在流程里存在。
     */
    void validateForPublish(List<BpmnUserTasks.UserTaskRef> userTasks, List<ProcessApproverRule> rules);

    /**
     * 可视化设计自审策略的转交人校验（#575）：TRANSFER 节点的转交人必须存在且启用；
     * 在发布部署之前调用，失败 201 命名拒绝（校验先于写）。
     */
    void validateSelfApprovalTargets(ProcessDesignDefinition.Definition definition);

    /** 删除未发布模板时清掉它的规则行（硬删）。 */
    void removeAll(Long templateId);

    /** 复制来源版本的审批人规则到新修订版本（#569）；在调用方事务内执行。 */
    void copyRules(Long sourceTemplateId, Long targetTemplateId);

    /**
     * 规则目标选项（#286）：模板设置页审批人配置的目标下拉专用只读投影——
     * 启用角色（sys_role 无停用档，未删即可用）与启用岗位（status=1 且未删），
     * 口径与保存/发布的 {@code requireTarget} 校验一致；形状照 {id,name}（CarbonCopyRecipient）。
     */
    RuleTargets findRuleTargets();

    /** 配置页读取结果：节点清单 + 当前规则。 */
    record RuleConfig(List<BpmnUserTasks.UserTaskRef> userTasks, List<ProcessApproverRule> rules) {
    }

    /** 规则目标选项：角色、岗位与指定人员各一份 {id,name} 投影。 */
    record RuleTargets(
            List<CarbonCopyRecipient> roles,
            List<CarbonCopyRecipient> posts,
            List<CarbonCopyRecipient> users) {
    }
}
