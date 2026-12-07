package com.lautung.lingshu.oa.vo.hr;

import com.lautung.lingshu.oa.model.hr.HrResign;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 离职单写请求的公共核心（#379，ADR 0071 §离职单）：Save/Update 两半共享字段。
 *
 * <p>员工在职、原因字典项存在且启用、无同类型在途单据等规则在 service / 适配器里做
 * 命名拒绝（201）。离职日期允许在未来（ADR 0071：通过即停用账号，不按日期定时停用）。
 * 员工只在新建时必填（{@link HrResignSaveRequest} 覆盖 getter）；修改不换员工。
 */
@Data
@Schema(description = "离职单写请求")
public abstract class HrResignRequest {

    @Schema(description = "员工档案 id（新建必填；修改不换员工）")
    private Long employeeId;

    @NotNull(message = "离职日期不能为空")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "离职日期")
    private LocalDate leaveDate;

    @Size(max = 64, message = "离职原因过长")
    @Schema(description = "离职原因（字典 hr_resign_reason 的值）")
    private String reasonCode;

    @Size(max = 500, message = "交接说明过长")
    @Schema(description = "交接说明")
    private String handoverNote;

    /** 落库骨架：状态、快照列与 id 由 service / 适配器填。 */
    public HrResign toEntity() {
        HrResign resign = new HrResign();
        resign.setEmployeeId(employeeId);
        resign.setLeaveDate(leaveDate);
        resign.setReasonCode(normalizedReasonCode());
        resign.setHandoverNote(normalizedHandover());
        return resign;
    }

    /** 只在实体上覆盖可写列（更新用）；不改员工与状态。 */
    public void applyTo(HrResign target) {
        target.setLeaveDate(leaveDate);
        target.setReasonCode(normalizedReasonCode());
        target.setHandoverNote(normalizedHandover());
    }

    private String normalizedReasonCode() {
        if (reasonCode == null) {
            return null;
        }
        String trimmed = reasonCode.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String normalizedHandover() {
        if (handoverNote == null) {
            return null;
        }
        String trimmed = handoverNote.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
