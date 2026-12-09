package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 同空间移动目录或文档（#393）。
 */
@Data
@Schema(description = "同空间移动节点")
public class KbNodeMoveRequest {

    @NotNull(message = "目标父节点 id 不能为空")
    @Schema(description = "目标父目录 id（顶层传 0）")
    private Long targetParentId;

    @Schema(description = "同级排序")
    private Integer sortNo;
}
