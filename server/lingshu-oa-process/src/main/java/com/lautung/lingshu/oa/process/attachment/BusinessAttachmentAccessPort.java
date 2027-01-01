package com.lautung.lingshu.oa.process.attachment;

import com.lautung.lingshu.oa.model.system.SysUser;

/**
 * 业务附件访问端口（#383，ADR 0072）：process 只认「某业务行上的附件是否允许当前用户
 * 上传/移除与下载」，条件由业务域回答，process 不反向依赖任何业务域类型。
 *
 * <p>形状照 {@code auth/archive/EmployeeArchivePort}：端口在 process、实现 bean 由业务域
 * 提供（expense 的 {@code expense.invoice}、kb 的 {@code kb.doc}），启动时由
 * {@link BusinessAttachmentAccessRegistry} 按 {@link #businessType()} 收集。缺席的业务类型
 * 一律按拒绝处理（附件上传/下载/移除都答 false），既有行为不变。
 *
 * <p>实现约定：
 * <ul>
 *   <li>只回答「能不能」，不返回业务实体；校验目标行存在、未删、状态可写/可读由实现方
 *       一条 SQL 判完，不泄露存在性（不可见与不存在同答 false）。</li>
 *   <li>上传与移除共用 {@link #canUpload}：业务侧「可编辑」是两者的同一门槛
 *       （审批中冻结、草稿/拒绝/撤回可改）。</li>
 *   <li>实现必须无副作用、可重复调用：附件服务在同一请求里可能问多次。</li>
 * </ul>
 */
public interface BusinessAttachmentAccessPort {

    /** 本端口归属的业务类型（值域 {@code <域>.<单据>}，如 expense.invoice、kb.doc）；全局唯一。 */
    String businessType();

    default void lockForWrite(Long businessId) {
    }

    /** 当前用户能否在 {@code businessId} 上上传或移除附件（业务可编辑且用户有写权）。 */
    boolean canUpload(SysUser user, Long businessId);

    /** 当前用户能否下载 {@code businessId} 上的附件（本人或数据范围可见）。 */
    boolean canDownload(SysUser user, Long businessId);

    /** 单个业务行允许挂载的附件数量上限；{@code <= 0} 表示不限制。 */
    default int maxAttachmentsPerBusiness() {
        return 0;
    }

    /**
     * 超出上限时文案里的业务主体名（如「单文档」「发票」）。
     *
     * <p>文案由业务域给：process 不知道某个 businessType 在业务上是「文档」还是「发票」，
     * 在通用附件服务里写死任何一种都会把某个域的词带进来。
     */
    default String attachmentSubject() {
        return "业务对象";
    }
}
