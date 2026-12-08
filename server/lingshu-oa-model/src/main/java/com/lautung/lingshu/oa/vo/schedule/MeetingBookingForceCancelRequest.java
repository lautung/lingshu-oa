package com.lautung.lingshu.oa.vo.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 强制取消预约（#389/#398）：管理员取消未开始的已生效预约，可附原因。
 *
 * <p>原因列宽 255；此前直接读 {@code Map<String, String>} 的 {@code reason}，超长会在写库时
 * 由 JDBC 抛 {@code DataTruncation} 变成 500（ADR 0033 校验先于写）。请求体可省略，
 * 因此整个 DTO 允许为 {@code null}。
 */
@Data
@Schema(description = "强制取消预约")
public class MeetingBookingForceCancelRequest {

    @Size(max = 255, message = "取消原因不能超过 255 个字符")
    @Schema(description = "取消原因（可空，缺省记「管理员强制取消」）")
    private String reason;
}
