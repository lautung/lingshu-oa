package com.lautung.lingshu.oa.schedule.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingForceCancelRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingQueryVo;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台预约台账（#389，ADR 0080 §6）：页面 {@code /business/meeting/booking}，
 * 按五档 {@link DataScope} 读，强制取消挂 {@code meeting:booking:cancel} 并记操作日志。
 */
@Tag(name = "会议室预约台账接口")
@RestController
@RequestMapping("/admin/schedule/bookings")
public class MeetingBookingLedgerController {

    private final MeetingBookingService bookingService;

    private final DataScopeProvider dataScopeProvider;

    public MeetingBookingLedgerController(MeetingBookingService bookingService,
                                          DataScopeProvider dataScopeProvider) {
        this.bookingService = bookingService;
        this.dataScopeProvider = dataScopeProvider;
    }

    @BackofficeCheck("/business/meeting/booking")
    @Operation(summary = "预约台账分页（五档数据范围）")
    @GetMapping("{page:\\d+}/{limit:\\d+}")
    public Result page(@PathVariable Long page, @PathVariable Long limit,
                       @Valid MeetingBookingQueryVo queryVo) {
        Page<MeetingBookingVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(bookingService.ledger(pageParam, queryVo, scope()));
    }

    /**
     * 预约台账详情。
     *
     * <p>{@code {id:\\d+}} 不是装饰：不加约束时 {@code GET .../bookings/1/cancel} 会被分页
     * 端点抢先匹配成 {@code get/1/cancel} 之外的形态并兜成 200 信封，POST-only 的取消拿不到
     * 容器级 405（#398，与 {@code ExpenseMyClaimController} 同一类缺陷）。
     */
    @BackofficeCheck("/business/meeting/booking")
    @Operation(summary = "预约台账详情")
    @GetMapping("get/{id:\\d+}")
    public Result get(@PathVariable Long id) {
        return Result.ok(bookingService.ledgerDetail(id, scope()));
    }

    @BackofficeCheck(value = "/business/meeting/booking", permission = "meeting:booking:cancel")
    @Operation(summary = "强制取消未开始的已生效预约")
    @OperLog(title = "会议·强制取消预约", businessType = BusinessType.UPDATE)
    @PostMapping("{id:\\d+}/cancel")
    public Result forceCancel(@PathVariable Long id,
                              @Valid @RequestBody(required = false)
                              MeetingBookingForceCancelRequest request) {
        String reason = request == null ? null : request.getReason();
        return Result.ok(bookingService.forceCancel(
                id, LoginUserInfoHelper.getUserId(), scope(), reason));
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
