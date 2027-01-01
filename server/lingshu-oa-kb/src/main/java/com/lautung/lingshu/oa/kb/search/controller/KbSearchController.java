package com.lautung.lingshu.oa.kb.search.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.kb.search.service.KbSearchService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.kb.KbSearchHitVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库全文检索接口（#640 T11 / #651，ADR 0112 / 编排 D7）：挂办事前缀 {@code /admin/kb/work} 下，
 * 登录即有、不挂 {@code @BackofficeCheck}、不记 {@code @OperLog}。
 */
@Tag(name = "知识库全文检索接口")
@RestController
@RequestMapping("/admin/kb/work")
public class KbSearchController {

    private final KbSearchService searchService;

    public KbSearchController(KbSearchService searchService) {
        this.searchService = searchService;
    }

    @Operation(summary = "按标题与正文检索可读知识文档（默认正常空间已发布当前版本）")
    @GetMapping("search")
    public Result<IPage<KbSearchHitVo>> search(
            @RequestParam(required = false, defaultValue = "") String keyword,
            @RequestParam(required = false) Long spaceId,
            @RequestParam(defaultValue = "false") boolean includeDrafts,
            @RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(defaultValue = "false") boolean includeHistory,
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "10") Long limit) {
        return Result.ok(searchService.search(LoginUserInfoHelper.getUserId(), keyword, spaceId,
                includeDrafts, includeArchived, includeHistory, page, limit));
    }
}
