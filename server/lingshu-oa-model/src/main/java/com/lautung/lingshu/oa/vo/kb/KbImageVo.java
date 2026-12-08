package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 知识库正文内嵌图片上传结果（#394）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "知识库正文图片")
public class KbImageVo {

    @Schema(description = "图片 id")
    private Long id;

    @Schema(description = "同源读取路径")
    private String url;
}
