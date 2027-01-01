package com.lautung.lingshu.oa.kb.search.mapper;

import com.lautung.lingshu.oa.vo.kb.KbSearchCandidate;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 全文检索只读 Mapper（#651，ADR 0112）：SQL 在 {@code kb/mapper/xml/KbSearchMapper.xml}，
 * 可读谓词复用 {@code KbDocMapper.readableDocPredicate} 唯一 owner。
 */
public interface KbSearchMapper {

    List<KbSearchCandidate> search(@Param("userId") Long userId,
                                   @Param("deptId") Long deptId,
                                   @Param("spaceId") Long spaceId,
                                   @Param("includeDrafts") boolean includeDrafts,
                                   @Param("includeArchived") boolean includeArchived,
                                   @Param("includeHistory") boolean includeHistory,
                                   @Param("queryText") String queryText,
                                   @Param("likePattern") String likePattern,
                                   @Param("limit") long limit,
                                   @Param("offset") long offset);

    long count(@Param("userId") Long userId,
               @Param("deptId") Long deptId,
               @Param("spaceId") Long spaceId,
               @Param("includeDrafts") boolean includeDrafts,
               @Param("includeArchived") boolean includeArchived,
               @Param("includeHistory") boolean includeHistory,
               @Param("queryText") String queryText,
               @Param("likePattern") String likePattern);
}
