package com.lautung.lingshu.oa.vo.kb;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 检索 Mapper 的原始命中行（#651）：不直接出接口，由搜索服务生成片段摘录后映射为
 * {@link KbSearchHitVo}；草稿命中的 {@code chunkText} 是未清洗 HTML，其余为分块纯文本。
 */
@Data
public class KbSearchCandidate {

    private Long docId;
    private Integer versionNo;
    private String title;
    private Integer chunkNo;
    private String chunkText;
    private Double score;
    private Integer currentVersion;
    private Integer status;
    private Long spaceId;
    private String spaceName;
    private LocalDateTime publishTime;
}
