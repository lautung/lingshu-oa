package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识文档版本列表项（#640 T08 / #648，ADR 0110）：只给能读文档且有效角色 ≥ EDIT 的用户，不回传正文。
 */
@Data
@Schema(description = "知识文档版本列表项")
public class KbDocVersionVo {

    @Schema(description = "版本行 id")
    private Long id;

    @Schema(description = "版本号")
    private Integer versionNo;

    @Schema(description = "该版本的标题")
    private String title;

    @Schema(description = "编辑人 id")
    private Long editorId;

    @Schema(description = "编辑人展示名")
    private String editorName;

    @Schema(description = "发布（生效）时间")
    private LocalDateTime publishTime;

    @Schema(description = "变更说明")
    private String changeNote;

    @Schema(description = "是否带内容摘要值（回填基线与运行时快照都带）")
    private boolean hasDigest;
}
