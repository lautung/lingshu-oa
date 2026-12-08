package com.lautung.lingshu.oa.schedule.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.schedule.service.MeetingRoomService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingResubmitRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 办事「会议室预约」（#389，ADR 0080 §6）：登录即有、构造上只读本人、办事写动作不记操作日志。
 *
 * <p>端点收在 {@code /admin/schedule/my} 下，由 {@code OperLogCoverageTest} 的
 * {@code PERSONAL_PREFIXES} 豁免。
 */
@Tag(name = "我的会议室预约接口")
@RestController
@RequestMapping("/admin/schedule/my")
public class MeetingMyBookingController {

    private final MeetingBookingService bookingService;

    private final MeetingRoomService roomService;

    public MeetingMyBookingController(MeetingBookingService bookingService,
                                     MeetingRoomService roomService) {
        this.bookingService = bookingService;
        this.roomService = roomService;
    }

    /**
     * 启用会议室下拉（#390）：办事「我的日程」选会议室与「会议室预约」发起都要它。
     * <b>不能</b>复用 {@code /admin/schedule/rooms/enabled}——那个端点挂后台页面授予，
     * 办事用户没有菜单权限（205）。这里只给启用会议室的展示字段，登录即有。
     */
    @Operation(summary = "启用会议室下拉（办事面只读）")
    @GetMapping("rooms")
    public Result rooms() {
        return Result.ok(roomService.listEnabled());
    }

    @Operation(summary = "某日会议室占用时间轴（主题按可见性脱敏）")
    @GetMapping("timeline")
    public Result timeline(
            @RequestParam(value = "date", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return Result.ok(bookingService.timeline(LoginUserInfoHelper.getUserId(), date));
    }

    @Operation(summary = "我的预约（全部状态）")
    @GetMapping("bookings")
    public Result myBookings() {
        return Result.ok(bookingService.myBookings(LoginUserInfoHelper.getUserId()));
    }

    @Operation(summary = "创建预约（免审直入已生效；需审入审批中并占坑）")
    @PostMapping("bookings")
    public Result create(@Valid @RequestBody MeetingBookingSaveRequest request) {
        return Result.ok(bookingService.create(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "重提预约（拒绝/撤回后改时段）")
    @PostMapping("bookings/resubmit")
    public Result resubmit(@Valid @RequestBody MeetingBookingResubmitRequest request) {
        return Result.ok(bookingService.resubmit(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "取消我的已生效预约")
    @DeleteMapping("bookings/{id}")
    public Result cancel(@PathVariable Long id) {
        return Result.ok(bookingService.cancelByApplicant(LoginUserInfoHelper.getUserId(), id));
    }
}
