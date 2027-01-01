package com.lautung.lingshu.oa.kb.search.repository;

import com.lautung.lingshu.oa.kb.search.mapper.KbSearchMapper;
import com.lautung.lingshu.oa.vo.kb.KbSearchCandidate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 全文检索只读入口（#651，ADR 0112）：普通只读 @Repository 包装跨表 Mapper（同 NoticeUserRepository），
 * 不继承 BaseMapper；可读谓词由 Mapper XML 唯一 owner 判定。
 */
@Repository
public class KbSearchRepository {

    private final KbSearchMapper mapper;

    public KbSearchRepository(KbSearchMapper mapper) {
        this.mapper = mapper;
    }

    public List<KbSearchCandidate> search(Long userId, Long deptId, Long spaceId,
                                          boolean includeDrafts, boolean includeArchived,
                                          boolean includeHistory, String queryText,
                                          String likePattern, long limit, long offset) {
        return mapper.search(userId, deptId, spaceId, includeDrafts, includeArchived,
                includeHistory, queryText, likePattern, limit, offset);
    }

    public long count(Long userId, Long deptId, Long spaceId,
                      boolean includeDrafts, boolean includeArchived,
                      boolean includeHistory, String queryText, String likePattern) {
        return mapper.count(userId, deptId, spaceId, includeDrafts, includeArchived,
                includeHistory, queryText, likePattern);
    }
}
