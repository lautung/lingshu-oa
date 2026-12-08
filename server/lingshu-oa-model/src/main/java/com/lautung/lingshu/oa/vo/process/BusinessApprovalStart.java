package com.lautung.lingshu.oa.vo.process;

import com.lautung.lingshu.oa.model.system.SysUser;

import java.util.List;

/**
 * 业务审批发起命令（ADR 0067，#289）：业务域经
 * {@code com.lautung.lingshu.oa.process.business.BusinessApprovalStarter} 提交。
 *
 * @param applicant      发起人（业务域从自己的会话解析）
 * @param businessType   业务类型（值域 {@code <域>.<单据>}，如 hr.transfer）；必须已注册回调
 * @param businessId     业务单据 id（单据表不存 process_id，回写按回调、详情按两列回查）
 * @param idempotencyKey 客户端生成的提交标识（必填；缺失/空白/超长 201——业务单据的重放代价
 *                       大于通用审批，不提供「缺省不去重」档）
 * @param summaryText    提交快照摘要文本：process 侧写进 {@code form_values} 的
 *                       {@code formShowData}（现有详情页渲染路径直接可用），提交时定稿，
 *                       之后改单据不影响在途审批
 * @param ccUserIds      可选抄送人（发起时绑定）
 * @param attachmentSnapshots 可选业务附件快照来源（ADR 0072）：一组「业务键 + 待复制 id」。
 *                       在 {@code oa_process} 落库之后、引擎启动之前，process 把它们复制成审批
 *                       自己的副本；空列表表示不复制（审批侧的补传仍走成员资格端口）。
 *                       用列表是因为一张单据可能有多张发票、每张发票各是一组业务键
 */
public record BusinessApprovalStart(
		SysUser applicant,
		String businessType,
		Long businessId,
		String idempotencyKey,
		String summaryText,
		List<Long> ccUserIds,
		List<BusinessAttachmentSnapshot> attachmentSnapshots) {

	public BusinessApprovalStart {
		ccUserIds = ccUserIds == null ? List.of() : List.copyOf(ccUserIds);
		attachmentSnapshots = attachmentSnapshots == null
				? List.of() : List.copyOf(attachmentSnapshots);
	}

	/** 兼容旧形状（不带附件快照）。 */
	public BusinessApprovalStart(
			SysUser applicant,
			String businessType,
			Long businessId,
			String idempotencyKey,
			String summaryText,
			List<Long> ccUserIds) {
		this(applicant, businessType, businessId, idempotencyKey, summaryText, ccUserIds, List.of());
	}
}
