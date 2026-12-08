package com.lautung.lingshu.oa.kb.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.kb.image.KbImageContent;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.kb.KbImageVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识库正文内嵌图片接口（#394，ADR 0081）：登录即有，不挂 {@code @BackofficeCheck}。
 */
@Tag(name = "知识库正文图片接口")
@RestController
@RequestMapping("/admin/kb/images")
public class KbImageController {

    private final KbImageService imageService;

    public KbImageController(KbImageService imageService) {
        this.imageService = imageService;
    }

    @Operation(summary = "上传知识库正文图片")
    @PostMapping
    public Result<KbImageVo> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "spaceId", required = false) Long spaceId,
            @RequestParam(value = "docId", required = false) Long docId) {
        return Result.ok(imageService.upload(LoginUserInfoHelper.getUserId(), file, spaceId, docId));
    }

    @Operation(summary = "读取知识库正文图片")
    @GetMapping("/{id}")
    public ResponseEntity<byte[]> read(@PathVariable Long id) {
        KbImageContent image = imageService.read(LoginUserInfoHelper.getUserId(), id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header("X-Content-Type-Options", "nosniff")
                .body(image.content());
    }
}
