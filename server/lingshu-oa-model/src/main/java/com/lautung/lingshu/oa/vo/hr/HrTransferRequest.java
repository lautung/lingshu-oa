package com.lautung.lingshu.oa.vo.hr;

import com.lautung.lingshu.oa.model.hr.HrTransfer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * 调岗单写请求的公共核心（#379，ADR 0071 §调岗单）：Save/Update 两半共享字段。
 *
 * <p>员工在职、新部门与新岗位存在且启用、无同类型在途单据等跨字段与状态规则在
 * service / 适配器里做命名拒绝（201），这里只做形状校验（ADR 0068 校验先于写）。
 * 员工只在新建时必填（{@link HrTransferSaveRequest} 覆盖 getter）；修改不换员工。
 */
@Data
@Schema(description = "调岗单写请求")
public abstract class HrTransferRequest {

    @Schema(description = "员工档案 id（新建必填；修改不换员工）")
    private Long employeeId;

    @NotNull(message = "新部门不能为空")
    @Schema(description = "新部门 id")
    private Long newDeptId;

    @NotNull(message = "新岗位不能为空")
    @Schema(description = "新岗位 id（单值）")
    private Long newPostId;

    @NotNull(message = "生效日期不能为空")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @Schema(description = "生效日期")
    private LocalDate effectiveDate;

    @Size(max = 255, message = "原因过长")
    @Schema(description = "原因")
    private String reason;

    /** 落库骨架：状态、快照列与 id 由 service / 适配器填。 */
    public HrTransfer toEntity() {
        HrTransfer transfer = new HrTransfer();
        transfer.setEmployeeId(employeeId);
        transfer.setNewDeptId(newDeptId);
        transfer.setNewPostId(newPostId);
        transfer.setEffectiveDate(effectiveDate);
        transfer.setReason(normalizedReason());
        return transfer;
    }

    /** 只在实体上覆盖可写列（更新用）；不改员工与状态。 */
    public void applyTo(HrTransfer target) {
        target.setNewDeptId(newDeptId);
        target.setNewPostId(newPostId);
        target.setEffectiveDate(effectiveDate);
        target.setReason(normalizedReason());
    }

    private String normalizedReason() {
        if (reason == null) {
            return null;
        }
        String trimmed = reason.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
