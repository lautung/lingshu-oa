package com.lautung.lingshu.oa.kb.version.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.kb.version.service.KbDocRestoreService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/kb/work/docs/{docId}")
public class KbDocRestoreController {
    private final KbDocRestoreService restore;

    @PostMapping("/versions/{versionNo}/restore")
    public Result create(@PathVariable Long docId, @PathVariable int versionNo, @RequestParam int baseRevision) {
        return Result.ok(restore.create(LoginUserInfoHelper.getUserId(), docId, versionNo, baseRevision));
    }

    @GetMapping("/restore-draft")
    public Result preview(@PathVariable Long docId) {
        return Result.ok(restore.preview(LoginUserInfoHelper.getUserId(), docId));
    }

    @PostMapping("/restore-draft/publish")
    public Result publish(@PathVariable Long docId, @RequestParam String draftId, @RequestParam int baseRevision) {
        restore.publish(LoginUserInfoHelper.getUserId(), docId, draftId, baseRevision);
        return Result.ok();
    }

    @PostMapping("/restore-draft/cancel")
    public Result cancel(@PathVariable Long docId, @RequestParam String draftId) {
        restore.cancel(LoginUserInfoHelper.getUserId(), docId, draftId);
        return Result.ok();
    }
}
