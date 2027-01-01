package com.lautung.lingshu.oa.vo.kb;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库全文检索命中（#640 T11 / #651，ADR 0112）：按文档聚合，一条命中代表一篇可读文档。
 * 草稿命中 {@code versionNo = 0}、{@code status = 0}；发布命中返回命中版本号（默认当前版本）。
 */
@Data
@Schema(description = "知识库检索命中")
public class KbSearchHitVo {

    @Schema(description = "文档 id")
    private Long docId;

    @Schema(description = "所属空间 id")
    private Long spaceId;

    @Schema(description = "所属空间名称")
    private String spaceName;

    @Schema(description = "命中版本号（草稿命中为 0）")
    private Integer versionNo;

    @Schema(description = "文档当前版本号")
    private Integer currentVersion;

    @Schema(description = "命中标题（历史命中为对应版本快照标题）")
    private String title;

    @Schema(description = "文档状态（0 草稿 / 1 已发布）")
    private Integer status;

    @Schema(description = "是否命中历史版本（versionNo < currentVersion）")
    private boolean history;

    @Schema(description = "命中分块序号（草稿命中为 0）")
    private Integer chunkNo;

    @Schema(description = "命中片段纯文本摘录")
    private String snippet;

    @Schema(description = "相关度")
    private Double score;

    @Schema(description = "命中版本发布时间")
    private LocalDateTime publishTime;
}
