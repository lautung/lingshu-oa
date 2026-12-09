package com.lautung.lingshu.oa.schedule.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.schedule.service.ScheduleEventService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.schedule.ScheduleAttendeeResponseRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventQueryVo;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleEventUpdateRequest;
import com.lautung.lingshu.oa.vo.schedule.ScheduleMinutesRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 办事「我的日程」（#390，ADR 0080 §2/§5/§6）：登录即有、构造上只认本人身份，
 * 办事写动作不记操作日志。
 *
 * <p>端点收在 {@code /admin/schedule/my} 下，由 {@code OperLogCoverageTest} 的
 * {@code PERSONAL_PREFIXES} 豁免。他人日程只能通过 {@code free-busy} 看到「忙」时段，
 * 标题按可见性脱敏。
 */
@Tag(name = "我的日程接口")
@RestController
@RequestMapping("/admin/schedule/my")
public class ScheduleMyEventController {

    private final ScheduleEventService eventService;

    public ScheduleMyEventController(ScheduleEventService eventService) {
        this.eventService = eventService;
    }

    @Operation(summary = "我的日程（区间内本人组织或受邀）")
    @GetMapping("events")
    public Result mine(ScheduleEventQueryVo query) {
        return Result.ok(eventService.mine(LoginUserInfoHelper.getUserId(), query));
    }

    /**
     * 日程详情。
     *
     * <p>{@code {id:\\d+}} 不是装饰：不加约束时 {@code GET .../my/events/update}（PUT-only）
     * 会被这条匹配成 id="update"，Long 转换失败后兜成 200 失败信封，而不是容器级 405（#398）。
     */
    @Operation(summary = "日程详情")
    @GetMapping("events/{id:\\d+}")
    public Result detail(@PathVariable Long id) {
        return Result.ok(eventService.detail(LoginUserInfoHelper.getUserId(), id));
    }

    @Operation(summary = "新建日程（可同时预约会议室）")
    @PostMapping("events")
    public Result create(@Valid @RequestBody ScheduleEventSaveRequest request) {
        return Result.ok(eventService.create(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "修改日程（仅组织者）")
    @PutMapping("events/update")
    public Result update(@Valid @RequestBody ScheduleEventUpdateRequest request) {
        return Result.ok(eventService.update(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "取消日程（仅组织者）")
    @DeleteMapping("events/{id}")
    public Result cancel(@PathVariable Long id) {
        eventService.cancel(LoginUserInfoHelper.getUserId(), id);
        return Result.ok(null);
    }

    @Operation(summary = "受邀人响应（0 待确认 / 1 已接受 / 2 已拒绝）")
    @PostMapping("events/{id}/response")
    public Result respond(@PathVariable Long id,
                          @Valid @RequestBody ScheduleAttendeeResponseRequest request) {
        return Result.ok(eventService.respond(LoginUserInfoHelper.getUserId(), id, request));
    }

    @Operation(summary = "保存会议纪要（组织者或已接受受邀人）")
    @PutMapping("events/{id}/minutes")
    public Result saveMinutes(@PathVariable Long id,
                              @Valid @RequestBody ScheduleMinutesRequest request) {
        return Result.ok(eventService.saveMinutes(LoginUserInfoHelper.getUserId(), id, request));
    }

    @Operation(summary = "同事忙闲（标题按可见性脱敏）")
    @GetMapping("free-busy")
    public Result freeBusy(@RequestParam Long userId,
                           @RequestParam(value = "date", required = false)
                           @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return Result.ok(eventService.freeBusy(LoginUserInfoHelper.getUserId(), userId, date));
    }

    @Operation(summary = "同事下拉（启用账号）")
    @GetMapping("colleagues")
    public Result colleagues() {
        return Result.ok(eventService.colleagueOptions());
    }

    @Operation(summary = "工作台今日日程 + 待确认受邀")
    @GetMapping("today")
    public Result today() {
        return Result.ok(eventService.today(LoginUserInfoHelper.getUserId()));
    }
}
