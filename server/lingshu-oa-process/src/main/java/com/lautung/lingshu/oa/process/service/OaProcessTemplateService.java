package com.lautung.lingshu.oa.process.service;

import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.vo.process.BusinessTemplateBindingVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateApprovalDetailVo;
import com.lautung.lingshu.oa.vo.process.ProcessTemplateDetailVo;

import java.util.List;

/**
 * <p>
 * 审批模板 服务类
 * </p>
 *
 * @since 2023-02-14
 */
public interface OaProcessTemplateService extends ApprovalTemplate {

    /** 确认/修改模板用途（#567）：未发布模板可改；首次发布后固定；UNKNOWN 旧模板可确认一次。 */
    ProcessTemplateDetailVo updatePurpose(Long templateId, String purpose, String businessType);

    /** 全部业务绑定及模板信息。 */
    List<BusinessTemplateBindingVo> listBusinessBindings();

    /** 某业务类型绑定/换绑到指定业务模板（模板层 id）；事务内原子替换。 */
    BusinessTemplateBindingVo bindBusinessTemplate(String businessType, Long templateId);

    /** 可选择的业务类型（已注册审批回调的业务域）。 */
    List<String> listBusinessTypes();

    /**
     * 启用或停用模板（#568，ADR 0093）：停用只改启停标记，不改变已发布内容、当前生效版本
     * 与未发布版本；启用前按同一发起资格与发布证据判定核验当前生效版本。
     */
    ProcessTemplateDetailVo setEnabled(Long templateId, boolean enabled);

    /** 指定业务类型声明的条件字段目录（业务模块提供方，未注册返回空表，#577）。 */
    List<ConditionFieldDefinition> listConditionFields(String businessType);

    /**
     * 办事发起页读取模板（review #587）：只返回已发布版本发起所需字段（表单、名称、类型与
     * 可发起状态），不返回版本清单、未发布版本、历史版本设计定义/表单与审批人规则；
     * 未发布或不存在返回 null。管理端模板详情仍走 {@link ApprovalTemplate#read(Long)}。
     */
    ProcessTemplate readForInitiation(Long id);

    /**
     * 审批详情读取审批绑定版本的模板投影（review #587）：仅返回该版本发起/展示所需字段，
     * 不返回版本清单、其他版本、未发布草稿、设计定义、审批人规则或内部存储路径。
     * 审批成员无需模板管理权限即可读取本投影；管理端模板详情仍走 {@link ApprovalTemplate#read(Long)}。
     */
    ProcessTemplateApprovalDetailVo readForApprovalDetail(Long versionId);

    /**
     * 预约到期执行（#604）：调度在持有版本行锁的事务内调用；跳过「待执行预约锁定」拒绝，
     * 其余校验（修订、用途、发布检查、模拟依据、风险警告确认与发布说明）与立即发布相同。
     */
    void publishScheduled(Long id, Integer expectedRevision, List<String> confirmedWarnings,
                          Long operatorId, String releaseNote);

    /**
     * 按任意版本 id 解析所属模板的当前生效版本（#571，ADR 0093）：办事发起页在旧版本
     * 被拒绝或旧链接打开时加载新版表单定义做字段兼容复核；不存在或模板无当前版本返回 null。
     * 返回同样经发起字段投影（不暴露设计定义与版本清单）。
     */
    ProcessTemplate resolveCurrentVersion(Long versionId);
}
