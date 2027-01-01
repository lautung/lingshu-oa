package com.lautung.lingshu.oa.kb.version.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.kb.version.service.KbDocVersionService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionCompareRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识文档版本读面（#640 T08 / #648，ADR 0110，编排决策 D7）：挂在办事前缀 {@code /admin/kb/work} 下，
 * 登录即有、不挂 {@code @BackofficeCheck}、不记 {@code @OperLog}（全部只读，不写任何数据）。
 *
 * <p>恢复版本 / 恢复草稿发布等写动作由 T10 另加。
 */
@Tag(name = "知识库文档版本接口")
@RestController
@RequestMapping("/admin/kb/work/docs/{docId}/versions")
public class KbDocVersionController {

    private final KbDocVersionService versionService;

    public KbDocVersionController(KbDocVersionService versionService) {
        this.versionService = versionService;
    }

    @Operation(summary = "文档版本列表（最新在前；需可读且有效角色 ≥ EDIT）")
    @GetMapping
    public Result listVersions(@PathVariable Long docId) {
        return Result.ok(versionService.listVersions(LoginUserInfoHelper.getUserId(), docId));
    }

    @Operation(summary = "文档版本详情：标题 / 正文 / 图片 id / 附件（需可读且有效角色 ≥ EDIT）")
    @GetMapping("/{versionNo}")
    public Result getVersion(@PathVariable Long docId, @PathVariable int versionNo) {
        return Result.ok(versionService.getVersion(LoginUserInfoHelper.getUserId(), docId, versionNo));
    }

    @Operation(summary = "任意两版对比：标题差异 + 正文文本块级 ops（需可读且有效角色 ≥ EDIT）")
    @GetMapping("/diff")
    public Result diff(@PathVariable Long docId,
                       @RequestParam int from,
                       @RequestParam int to) {
        return Result.ok(versionService.diff(LoginUserInfoHelper.getUserId(), docId, from, to));
    }

    @Operation(summary = "本地未保存草稿与当前内容对比（保存冲突后；需可读）")
    @PostMapping("/diff-against-current")
    public Result diffAgainstCurrent(@PathVariable Long docId,
                                     @Valid @RequestBody KbDocVersionCompareRequest request) {
        return Result.ok(versionService.diffAgainstCurrent(LoginUserInfoHelper.getUserId(), docId, request));
    }
}
