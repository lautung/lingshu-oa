package com.lautung.lingshu.oa.kb.search.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.kb.search.service.KbSearchReindexService;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.vo.kb.KbReindexStatusVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库检索索引后台维护（#640 T11 / #651，ADR 0112 / 编排 D7/D13）：
 * 页面授予 {@code /business/kb/spaces} + 按钮点 {@code kb:reindex}；写动作记操作日志。
 */
@Tag(name = "知识库检索索引维护接口")
@RestController
@RequestMapping("/admin/kb/admin")
public class KbSearchAdminController {

    private final KbSearchReindexService reindexService;

    public KbSearchAdminController(KbSearchReindexService reindexService) {
        this.reindexService = reindexService;
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:reindex")
    @Operation(summary = "为全部已发布文档入队检索索引重建任务")
    @OperLog(title = "知识库·重建检索索引", businessType = BusinessType.UPDATE)
    @PostMapping("reindex")
    public Result<KbReindexStatusVo> reindex() {
        return Result.ok(reindexService.reindex());
    }

    @BackofficeCheck(value = "/business/kb/spaces", permission = "kb:reindex")
    @Operation(summary = "重建任务进度（按 Outbox 状态计数）")
    @GetMapping("reindex/status")
    public Result<KbReindexStatusVo> status() {
        return Result.ok(reindexService.status());
    }
}
