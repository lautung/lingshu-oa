package com.lautung.lingshu.oa.process.business;

import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.process.pending.PendingWorklist;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import com.lautung.lingshu.oa.vo.process.ProcessVo;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 业务键回查读能力（ADR 0067，#289）：按 {@code (business_type, business_id)} 取最近一条
 * 审批摘要，供域详情拼装「单据 + 审批摘要」。单据表不存 process_id——一张单据可积累
 * 多次审批（重提起新审批），id 最大的那条即当前真相；行取数与列形状复用共享清单
 * （OaProcessMapper.xml selectLatestBusinessRow，含 approvalRowLiveness）。
 * 本读不做成员资格 gate：调用方是业务域的详情读，可见性由域自行判定。
 */
@Service
public class BusinessApprovalReader {

	/** 历史摘要上限（#469）：详情时间线只展示最近 20 次审批，查询按同一上限收口。 */
	private static final int HISTORY_SUMMARY_LIMIT = 20;

	private final OaProcessRepository processRepository;
	private final PendingWorklist pendingWorklist;

	public BusinessApprovalReader(
			OaProcessRepository processRepository,
			PendingWorklist pendingWorklist) {
		this.processRepository = processRepository;
		this.pendingWorklist = pendingWorklist;
	}

	/** 同一业务键最近 {@value #HISTORY_SUMMARY_LIMIT} 条审批摘要（#384/#385，id 倒序最近在前）；没有审批返回空表。 */
	public List<BusinessApprovalSummary> historySummary(String businessType, Long businessId) {
		if (!StringUtils.hasText(businessType) || businessId == null) {
			return List.of();
		}
		return processRepository.listBusinessRows(businessType, businessId, HISTORY_SUMMARY_LIMIT).stream()
				.map(row -> new BusinessApprovalSummary(
						row.getId(),
						row.getStatus(),
						currentApprover(row),
						row.getDescription(),
						row.getCreateTime(),
						endTime(row)))
				.toList();
	}

	/** 最近一条审批摘要；该业务单还没有审批（或入参缺失）时返回 {@code null}。 */
	public BusinessApprovalSummary latestSummary(String businessType, Long businessId) {
		if (!StringUtils.hasText(businessType) || businessId == null) {
			return null;
		}
		ProcessVo row = processRepository.findLatestBusinessRow(businessType, businessId).orElse(null);
		return row == null ? null : summaryOf(row);
	}

	/**
	 * 批量回查每个业务单的最近一条审批摘要（#500）：一次 DB 读取回全部 business_id 的
	 * id 最大审批行，调用方按 businessId 取用；没有审批的 id 不在结果表中
	 * （入参缺失/空集返回空表）。
	 */
	public Map<Long, BusinessApprovalSummary> latestSummaries(String businessType, Collection<Long> businessIds) {
		if (!StringUtils.hasText(businessType) || businessIds == null || businessIds.isEmpty()) {
			return Map.of();
		}
		List<Long> distinctIds = businessIds.stream()
				.filter(Objects::nonNull)
				.distinct()
				.toList();
		if (distinctIds.isEmpty()) {
			return Map.of();
		}
		Map<Long, BusinessApprovalSummary> summaries = new LinkedHashMap<>();
		for (ProcessVo row : processRepository.listLatestBusinessRows(businessType, distinctIds)) {
			if (row.getBusinessId() != null) {
				summaries.put(row.getBusinessId(), summaryOf(row));
			}
		}
		return summaries;
	}

	private BusinessApprovalSummary summaryOf(ProcessVo row) {
		return new BusinessApprovalSummary(
				row.getId(),
				row.getStatus(),
				currentApprover(row),
				row.getDescription(),
				row.getCreateTime(),
				endTime(row));
	}

	/**
	 * 最近一条审批的发起人（{@code oa_process.user_id}；#379 人事异动「操作人」来源）。
	 * 业务单据表不存发起人，审批行是唯一真相；没有审批返回 {@code null}。
	 */
	public Long latestSubmissionUserId(String businessType, Long businessId) {
		if (!StringUtils.hasText(businessType) || businessId == null) {
			return null;
		}
		ProcessVo row = processRepository.findLatestBusinessRow(businessType, businessId).orElse(null);
		return row == null ? null : row.getUserId();
	}

	/**
	 * 同一张业务单、同一提交键、且仍在审批中的审批 id（#282/#294，ADR 0067/0032/0075）：
	 * 业务单据生命周期 module 的「同键重放」判定读缝。单据状态已是审批中、或唯一索引
	 * 冲突回滚后重读时，只有能在这里认出同一单据的同一在途提交才按重放返回同一条审批；
	 * 认不出（不同键、或键属于已完成的历史提交）由生命周期按 201 命名拒绝。
	 * 没有对应在途审批返回 {@code null}。
	 */
	public Long inFlightSubmissionProcessId(String businessType, Long businessId,
											Long applicantId, String idempotencyKey) {
		if (!StringUtils.hasText(businessType) || businessId == null
				|| applicantId == null || !StringUtils.hasText(idempotencyKey)) {
			return null;
		}
		Process row = processRepository
				.findInFlightSubmission(businessType, businessId, applicantId, idempotencyKey)
				.orElse(null);
		return row == null ? null : row.getId();
	}

	/**
	 * 按「业务类型 + 申请人 + 提交标识」回查仍在审批中的业务单据 id（#389 会议室预约）。
	 *
	 * <p>与 {@link #inFlightSubmissionProcessId} 的差别只在入参：预约是「新建即发起」，
	 * 唯一索引冲突回滚时调用方还没有业务 id，只能反过来用提交标识把 business_id 找回来。
	 * 返回 {@code null} 表示这条键没有对应的在途提交（不同键，或键已落在完成的提交上）。
	 */
	public Long inFlightBusinessIdByKey(String businessType, Long applicantId, String idempotencyKey) {
		if (!StringUtils.hasText(businessType) || applicantId == null
				|| !StringUtils.hasText(idempotencyKey)) {
			return null;
		}
		Process row = processRepository
				.findInFlightByApplicantAndKey(businessType, applicantId, idempotencyKey)
				.orElse(null);
		return row == null ? null : row.getBusinessId();
	}

	/** 当前审批人：仅审批中读待处理名单投影（处理人/候选人/加签人，与等待文案同口径），终态为 null。 */
	private String currentApprover(ProcessVo row) {
		if (!Integer.valueOf(1).equals(row.getStatus())
				|| !StringUtils.hasText(row.getProcessInstanceId())) {
			return null;
		}
		List<String> names = pendingWorklist.pendingHandlerNames(row.getId(), row.getProcessInstanceId());
		return names.isEmpty() ? null : String.join("、", names);
	}

	/** 终态时间：审批中的最后更新时刻不是结束时间，不下发（endTime null）。 */
	private java.util.Date endTime(ProcessVo row) {
		Integer status = row.getStatus();
		boolean terminal = status != null && (status == 2 || status == -1 || status == -2);
		return terminal ? row.getUpdateTime() : null;
	}
}
