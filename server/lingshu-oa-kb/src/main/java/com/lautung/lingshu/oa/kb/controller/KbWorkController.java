package com.lautung.lingshu.oa.kb.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.kb.KbDocSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbDocUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberRequest;
import com.lautung.lingshu.oa.vo.kb.KbNodeMoveRequest;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 办事面知识库协同接口（#393，ADR 0081）：登录即有，不挂 {@code @BackofficeCheck}。
 */
@Tag(name = "知识库办事协同接口")
@RestController
@RequestMapping("/admin/kb/work")
public class KbWorkController {

    private final KbWorkService workService;

    public KbWorkController(KbWorkService workService) {
        this.workService = workService;
    }

    @Operation(summary = "当前用户可见的知识空间列表")
    @GetMapping("spaces")
    public Result spaces() {
        return Result.ok(workService.listVisibleSpaces(LoginUserInfoHelper.getUserId()));
    }

    @Operation(summary = "启用用户选项（协作者选择器）")
    @GetMapping("users")
    public Result users() {
        return Result.ok(workService.listEnabledUsers());
    }

    @Operation(summary = "启用部门选项（协作者选择器）")
    @GetMapping("depts")
    public Result depts() {
        return Result.ok(workService.listEnabledDepts());
    }

    @Operation(summary = "空间协作者列表（空间 ADMIN 可查）")
    @GetMapping("spaces/{spaceId}/members")
    public Result listSpaceMembers(@PathVariable Long spaceId) {
        return Result.ok(workService.listSpaceMembers(LoginUserInfoHelper.getUserId(), spaceId));
    }

    @Operation(summary = "新增或更新空间协作者（空间 ADMIN 可写）")
    @PutMapping("spaces/{spaceId}/members")
    public Result upsertSpaceMember(@PathVariable Long spaceId,
                                    @Valid @RequestBody KbMemberRequest request) {
        return Result.ok(workService.upsertSpaceMember(LoginUserInfoHelper.getUserId(), spaceId, request));
    }

    @Operation(summary = "移除空间协作者（空间 ADMIN 可写，不可删最后一名 ADMIN）")
    @DeleteMapping("spaces/{spaceId}/members/{memberId}")
    public Result removeSpaceMember(@PathVariable Long spaceId, @PathVariable Long memberId) {
        workService.removeSpaceMember(LoginUserInfoHelper.getUserId(), spaceId, memberId);
        return Result.ok(null);
    }

    @Operation(summary = "文档协作者列表（文档创建人或空间 ADMIN 可查）")
    @GetMapping("docs/{docId}/members")
    public Result listDocMembers(@PathVariable Long docId) {
        return Result.ok(workService.listDocMembers(LoginUserInfoHelper.getUserId(), docId));
    }

    @Operation(summary = "新增或更新文档协作者（文档创建人或空间 ADMIN 可写）")
    @PutMapping("docs/{docId}/members")
    public Result upsertDocMember(@PathVariable Long docId,
                                  @Valid @RequestBody KbMemberRequest request) {
        return Result.ok(workService.upsertDocMember(LoginUserInfoHelper.getUserId(), docId, request));
    }

    @Operation(summary = "移除文档协作者（文档创建人或空间 ADMIN 可写）")
    @DeleteMapping("docs/{docId}/members/{memberId}")
    public Result removeDocMember(@PathVariable Long docId, @PathVariable Long memberId) {
        workService.removeDocMember(LoginUserInfoHelper.getUserId(), docId, memberId);
        return Result.ok(null);
    }

    @Operation(summary = "空间目录树查询（按当前用户权限过滤草稿）")
    @GetMapping("spaces/{spaceId}/tree")
    public Result tree(@PathVariable Long spaceId) {
        return Result.ok(workService.getTree(LoginUserInfoHelper.getUserId(), spaceId));
    }

    @Operation(summary = "按标题 LIKE 检索空间内可读节点")
    @GetMapping("spaces/{spaceId}/search")
    public Result search(@PathVariable Long spaceId,
                         @RequestParam(required = false, defaultValue = "") String keyword) {
        return Result.ok(workService.searchByTitle(LoginUserInfoHelper.getUserId(), spaceId, keyword));
    }

    @Operation(summary = "新建目录")
    @PostMapping("folders")
    public Result createFolder(@Valid @RequestBody KbFolderSaveRequest request) {
        return Result.ok(workService.createFolder(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "重命名或调整目录排序")
    @PutMapping("folders")
    public Result updateFolder(@Valid @RequestBody KbFolderUpdateRequest request) {
        return Result.ok(workService.updateFolder(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "同空间移动目录或文档")
    @PutMapping("nodes/{id}/move")
    public Result moveNode(@PathVariable Long id, @Valid @RequestBody KbNodeMoveRequest request) {
        return Result.ok(workService.moveNode(LoginUserInfoHelper.getUserId(), id, request));
    }

    @Operation(summary = "删除空目录")
    @DeleteMapping("folders/{id}")
    public Result removeFolder(@PathVariable Long id) {
        workService.removeFolder(LoginUserInfoHelper.getUserId(), id);
        return Result.ok(null);
    }

    @Operation(summary = "读取知识文档详情（含正文与文末附件）")
    @GetMapping("docs/{id}")
    public Result docDetail(@PathVariable Long id) {
        return Result.ok(workService.getDocDetail(LoginUserInfoHelper.getUserId(), id));
    }

    @Operation(summary = "新建知识文档（草稿或直接发布）")
    @PostMapping("docs")
    public Result createDoc(@Valid @RequestBody KbDocSaveRequest request) {
        return Result.ok(workService.createDoc(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "更新知识文档（原地编辑或发布）")
    @PutMapping("docs")
    public Result updateDoc(@Valid @RequestBody KbDocUpdateRequest request) {
        return Result.ok(workService.updateDoc(LoginUserInfoHelper.getUserId(), request));
    }

    @Operation(summary = "发布知识文档草稿")
    @PostMapping("docs/{id}/publish")
    public Result publishDoc(@PathVariable Long id) {
        return Result.ok(workService.publishDoc(LoginUserInfoHelper.getUserId(), id));
    }

    @Operation(summary = "撤回已发布文档为草稿（仅创建人或空间 ADMIN）")
    @PostMapping("docs/{id}/withdraw")
    public Result withdrawDoc(@PathVariable Long id) {
        return Result.ok(workService.withdrawDoc(LoginUserInfoHelper.getUserId(), id));
    }

    @Operation(summary = "软删知识文档（同时清理内嵌图片与文末附件）")
    @DeleteMapping("docs/{id}")
    public Result removeDoc(@PathVariable Long id) {
        workService.removeDoc(LoginUserInfoHelper.getUserId(), id);
        return Result.ok(null);
    }
}
