package com.lautung.lingshu.oa.schedule.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.schedule.service.MeetingRoomService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomSaveRequest;
import com.lautung.lingshu.oa.vo.schedule.MeetingRoomUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会议室管理（#389，ADR 0080 §3/§6）：页面 {@code /business/meeting/room}，
 * 写动作分别挂 {@code meeting:room:add|edit|remove|status} 并记操作日志。
 *
 * <p>资源配置不套数据范围（ADR 0080 §6）：能进这一页的人都能读全部会议室。
 */
@Tag(name = "会议室管理接口")
@RestController
@RequestMapping("/admin/schedule/rooms")
public class MeetingRoomController {

    private final MeetingRoomService roomService;

    public MeetingRoomController(MeetingRoomService roomService) {
        this.roomService = roomService;
    }

    @BackofficeCheck("/business/meeting/room")
    @Operation(summary = "会议室列表（含停用）")
    @GetMapping
    public Result list() {
        return Result.ok(roomService.list());
    }

    @BackofficeCheck("/business/meeting/room")
    @Operation(summary = "启用会议室下拉")
    @GetMapping("enabled")
    public Result enabled() {
        return Result.ok(roomService.listEnabled());
    }

    @BackofficeCheck(value = "/business/meeting/room", permission = "meeting:room:add")
    @Operation(summary = "新建会议室")
    @OperLog(title = "会议·新建会议室", businessType = BusinessType.CREATE)
    @PostMapping("save")
    public Result save(@Valid @RequestBody MeetingRoomSaveRequest request) {
        return Result.ok(roomService.save(request));
    }

    @BackofficeCheck(value = "/business/meeting/room", permission = "meeting:room:edit")
    @Operation(summary = "修改会议室")
    @OperLog(title = "会议·修改会议室", businessType = BusinessType.UPDATE)
    @PutMapping("update")
    public Result update(@Valid @RequestBody MeetingRoomUpdateRequest request) {
        return Result.ok(roomService.update(request));
    }

    @BackofficeCheck(value = "/business/meeting/room", permission = "meeting:room:status")
    @Operation(summary = "启用/停用会议室")
    @OperLog(title = "会议·启停会议室", businessType = BusinessType.UPDATE)
    @PostMapping("{id}/status/{status}")
    public Result changeStatus(@PathVariable Long id, @PathVariable Integer status) {
        return Result.ok(roomService.changeStatus(id, status));
    }

    @BackofficeCheck(value = "/business/meeting/room", permission = "meeting:room:remove")
    @Operation(summary = "删除会议室（有历史预约只能停用）")
    @OperLog(title = "会议·删除会议室", businessType = BusinessType.DELETE)
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        roomService.remove(id);
        return Result.ok(null);
    }
}
