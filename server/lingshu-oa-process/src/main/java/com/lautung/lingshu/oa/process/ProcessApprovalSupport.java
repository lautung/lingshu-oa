package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 审批动作与详情：把 oa_process 账本收成合同面字段。
 * 列表行的组装在 {@code com.lautung.lingshu.oa.process.read.LedgerApprovalListReader}（#181）。
 *
 * <p>动作层（ADR 0068，#287）：账本行的动作类型、文案与写入形状的唯一 owner。
 * {@code action_type} 是已处理白名单（APPROVE/REJECT）与动作语义的唯一判据；
 * {@code description} 继续唯一拥有人类可读文案（ADR 0043）。
 */
public final class ProcessApprovalSupport {

    private ProcessApprovalSupport() {
    }

    /**
     * 发起申请流转记录的固定文案：它与审批动作记录共享 status=1，只按文案区分的历史已由
     * V136 回填成 action_type 接管（已处理白名单），文案本身仍保留给时间线展示。
     */
    public static final String INITIATION_DESCRIPTION = "发起申请";

    /** 已撤回（ADR 0068）：oa_process.status 的撤回终态，撤回不可恢复。 */
    public static final int WITHDRAWN_STATUS = -2;

    /** 拒绝整实例收尾时被取消任务/未决加签任务的取消原因（#598）：与引擎删除原因同口径。 */
    public static final String REJECT_CANCEL_REASON = "审批被拒绝";

    /** 撤回时未决加签任务的取消原因（#598）：与引擎撤回删除原因同口径。 */
    public static final String WITHDRAW_CANCEL_REASON = "申请人撤回";

    /** 催办窗口（ADR 0068）：24 小时内最多一次催办；同一窗口也是待处理行催办标记的判定窗口。 */
    public static final java.time.Duration URGE_MARK_WINDOW = java.time.Duration.ofHours(24);

    /** 超时自动催办间隔（#603）：同一任务首次到期催办后，每 24 小时最多自动催办一次。 */
    public static final java.time.Duration AUTO_URGE_INTERVAL = java.time.Duration.ofHours(24);

    /**
     * 加签任务 ID 命名空间（评审 OCR2 S3）：引擎任务与加签任务共用自增数字字符串会在
     * pendingTasks 去重与写入解析上产生语义冲突，加签统一 {@code sign:<id>}，引擎任务保持裸数字。
     */
    public static final String SIGN_TASK_ID_PREFIX = "sign:";

    public static String signTaskId(Long id) {
        return id == null ? null : SIGN_TASK_ID_PREFIX + id;
    }

    /** 仅 {@code sign:<数字>} 识别为加签任务主键；裸数字一律归引擎任务。 */
    public static Long parseSignTaskId(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            return null;
        }
        String trimmed = taskId.trim();
        if (!trimmed.startsWith(SIGN_TASK_ID_PREFIX)) {
            return null;
        }
        String raw = trimmed.substring(SIGN_TASK_ID_PREFIX.length());
        if (raw.isEmpty()) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (!Character.isDigit(raw.charAt(i))) {
                return null;
            }
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    /** 待处理行动作面（#288）：通过/拒绝、候选人之一（处理即认领）、加签处理。 */
    public static final String ACTION_KIND_APPROVE = "APPROVE";
    public static final String ACTION_KIND_CANDIDATE = "CANDIDATE";
    public static final String ACTION_KIND_ADD_SIGN = "ADD_SIGN";

    /**
     * 账本动作类型（V136 列）。OTHER 只由历史回填产生，新写入不使用；APPROVER_FALLBACK 为
     * 系统启用备用审批人留痕（#601）；REASSIGN 为异常改派留痕（#602）；AUTO_URGE 为超时
     * 自动催办（#603），与手动整单催办 URGE 区分来源。
     */
    public enum ApprovalActionType {
        INITIATE, APPROVE, REJECT, TRANSFER, ADD_SIGN, URGE, WITHDRAW, APPROVER_FALLBACK,
        REASSIGN, AUTO_URGE, OTHER
    }

    /** 加签类型（V137 sign_type 列，ADR 0068）：前加签先由加签人处理，后加签原处理人先通过。 */
    public enum AddSignType {
        BEFORE, AFTER;

        /** 解析持久化字符串，非 BEFORE/AFTER 返回 null。 */
        public static AddSignType parseOrNull(String raw) {
            if (AFTER.name().equals(raw)) {
                return AFTER;
            }
            if (BEFORE.name().equals(raw)) {
                return BEFORE;
            }
            return null;
        }

        /** 同一引擎任务存在双批次时的确定性归约（#302）：AFTER 优先于 BEFORE，与输入顺序无关。 */
        public static AddSignType preferAfter(AddSignType current, AddSignType incoming) {
            return current == AFTER || incoming == AFTER ? AFTER : BEFORE;
        }
    }

    /** 加签任务状态（V137 status 列）：DESTROYED 是审批终态时未决加签任务的收场。 */
    public enum AddSignStatus {
        PENDING, APPROVED, REJECTED, DESTROYED
    }

    /**
     * 一次账本动作的写入形状：动作类型、该动作时审批所处状态与文案，
     * 以及动作对象（单目标动作才有 id；催办/加签发起等多人集合只落顿号连接的姓名）。
     */
    public record ApprovalAction(
            ApprovalActionType actionType, Integer status, String description,
            Long targetUserId, String targetUserName,
            Long previousUserId, String previousUserName, String reason) {

        /** 兼容构造：无原处理人与原因列（既有动作使用）。 */
        public ApprovalAction(ApprovalActionType actionType, Integer status, String description,
                              Long targetUserId, String targetUserName) {
            this(actionType, status, description, targetUserId, targetUserName, null, null, null);
        }

        public static ApprovalAction initiate() {
            return new ApprovalAction(ApprovalActionType.INITIATE, 1, INITIATION_DESCRIPTION, null, null);
        }

        public static ApprovalAction decision(Integer status) {
            return switch (status) {
                case 1 -> new ApprovalAction(ApprovalActionType.APPROVE, 1, "已通过", null, null);
                case -1 -> new ApprovalAction(ApprovalActionType.REJECT, -1, "已拒绝", null, null);
                default -> throw new IllegalArgumentException("非法审批状态：" + status);
            };
        }

        public static ApprovalAction withdraw() {
            return new ApprovalAction(ApprovalActionType.WITHDRAW, WITHDRAWN_STATUS, "已撤回", null, null);
        }

        /** 催办对象是当前全部处理人（含候选人）：一行记录，姓名顿号连接，target_user_id 留空。 */
        public static ApprovalAction urge(String targetNames) {
            return new ApprovalAction(ApprovalActionType.URGE, 1, "已催办", null,
                    truncateTargetNames(targetNames));
        }

        /**
         * 超时自动催办（#603）：系统留痕，只列本次到期任务的待处理人姓名，与手动 URGE
         * 区分来源（action_type=AUTO_URGE）；不改状态、不另发通知，不进任何人的已处理。
         */
        public static ApprovalAction autoUrge(String targetNames) {
            return new ApprovalAction(ApprovalActionType.AUTO_URGE, 1, "超时自动催办", null,
                    truncateTargetNames(targetNames));
        }

        /** 转办对象是单个目标用户：target 列落目标（操作人是转办经手人）。 */
        public static ApprovalAction transfer(Long targetUserId, String targetUserName) {
            return new ApprovalAction(ApprovalActionType.TRANSFER, 1, "已转办", targetUserId, targetUserName);
        }

        /** 加签对象是加签人清单：一行记录，姓名顿号连接，target_user_id 留空。 */
        public static ApprovalAction addSign(String targetNames) {
            return new ApprovalAction(ApprovalActionType.ADD_SIGN, 1, "已加签", null, targetNames);
        }

        /** 组织缺员启用备用审批人（#601）：系统留痕，文案含节点与启用原因，目标为备用审批人姓名。 */
        public static ApprovalAction approverFallback(String description, String targetNames) {
            return new ApprovalAction(ApprovalActionType.APPROVER_FALLBACK, 1, description, null, targetNames);
        }

        /**
         * 审批异常受限改派（#602）：记录原处理人、新处理人、操作者与必填原因；文案含原/新处理人与原因
         * （详情时间轴可见），结构化列保留原处理人与原因。
         */
        public static ApprovalAction reassign(Long previousUserId, String previousUserName,
                                              Long targetUserId, String targetUserName, String reason) {
            String oldName = previousUserName == null || previousUserName.isBlank() ? "未知用户" : previousUserName;
            String newName = targetUserName == null || targetUserName.isBlank() ? "未知用户" : targetUserName;
            String trimmedReason = reason == null ? "" : reason.trim();
            String description = truncate("异常改派：" + oldName + " → " + newName + "；原因：" + trimmedReason, 255);
            return new ApprovalAction(ApprovalActionType.REASSIGN, 1, description, targetUserId, targetUserName,
                    previousUserId, previousUserName, truncate(trimmedReason, 500));
        }

        private static String truncate(String value, int limit) {
            if (value == null || value.length() <= limit) {
                return value;
            }
            return value.substring(0, limit);
        }
    }

    /**
     * 目标姓名列宽（评审 OCR2 S4）：与 {@code ApproverBackupRecorder} 同口径截断到 200，
     * 避免或签节点候选名单或长姓名顿号连接后超出 target_user_name 列宽导致写库回滚。
     */
    public static final int TARGET_USER_NAME_LIMIT = 200;

    public static String truncateTargetNames(String value) {
        if (value == null || value.length() <= TARGET_USER_NAME_LIMIT) {
            return value;
        }
        return value.substring(0, TARGET_USER_NAME_LIMIT);
    }

    /** 加签等待文案（waitingDescription 同族）：等待文案仍由 description 唯一拥有（ADR 0043）。 */
    public static String addSignWaitingDescription(List<String> signAssigneeNames) {
        return "等待" + String.join(",", signAssigneeNames) + "加签";
    }

    public static void applyOutcome(Process process, Integer status, List<String> nextApproverNames, boolean hasNextTask) {
        if (hasNextTask) {
            process.setDescription(ProcessStartSupport.waitingDescription(nextApproverNames));
            process.setStatus(1);
            return;
        }
        if (status != null && status == 1) {
            process.setDescription("审批完成（通过）");
            process.setStatus(2);
            return;
        }
        process.setDescription("审批完成（拒绝）");
        process.setStatus(-1);
    }

    /** 撤回终态（applyOutcome 邻域的终态映射）：状态 -2，description 与状态档同源。 */
    public static void applyWithdrawn(Process process) {
        process.setStatus(WITHDRAWN_STATUS);
        process.setDescription("审批已撤回");
    }

    public static Map<String, Object> showPayload(
            Process process,
            List<ProcessRecord> processRecordList,
            Object processTemplate,
            boolean isApprove,
            Object viewerPendingRow
    ) {
        return showPayload(process, processRecordList, processTemplate, isApprove,
                viewerPendingRow, List.of());
    }

    /**
     * 审批详情响应（#580 起带条件判断记录）：{@code conditionRecords} 是按查看者过滤/脱敏后的
     * 历史判断记录列表，无记录的旧审批为空列表，前端明确展示「无判断记录」而不虚构依据。
     */
    public static Map<String, Object> showPayload(
            Process process,
            List<ProcessRecord> processRecordList,
            Object processTemplate,
            boolean isApprove,
            Object viewerPendingRow,
            List<?> conditionRecords
    ) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("process", process);
        payload.put("processRecordList", processRecordList);
        payload.put("processTemplate", processTemplate);
        payload.put("isApprove", isApprove);
        payload.put("pendingRow", viewerPendingRow);
        payload.put("conditionRecords", conditionRecords == null ? List.of() : conditionRecords);
        return payload;
    }
}
