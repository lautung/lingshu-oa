package com.lautung.lingshu.oa.vo.process;

import java.util.List;

/**
 * 业务附件快照来源（#383，ADR 0072）：发起业务审批时把一组业务归属附件复制成审批自己的副本。
 *
 * <p>{@code businessType} 是附件行的业务类型（如 {@code expense.invoice}），与审批命令的
 * {@code businessType}（如 {@code expense.claim}）可能不同——一张报销单的发票文件按发票行
 * 归属，所以来源要自带业务键。{@code attachmentIds} 为空表示不复制。
 *
 * @param businessType  附件行的业务类型（{@code <域>.<单据>}）
 * @param businessId    附件行的业务标识
 * @param attachmentIds 待快照的业务附件 id 列表（只复制其中仍是 {@code ATTACHED} 的行）
 */
public record BusinessAttachmentSnapshot(
        String businessType,
        Long businessId,
        List<Long> attachmentIds) {

    public BusinessAttachmentSnapshot {
        attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
    }

    /** 没有待复制附件时返回 {@code null}，调用方按「无快照」处理。 */
    public static BusinessAttachmentSnapshot of(String businessType, Long businessId, List<Long> ids) {
        if (businessType == null || businessId == null || ids == null || ids.isEmpty()) {
            return null;
        }
        return new BusinessAttachmentSnapshot(businessType, businessId, ids);
    }
}
