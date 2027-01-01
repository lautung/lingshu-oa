package com.lautung.lingshu.oa.kb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 知识目录与文档 Mapper（#393）：树查询与标题检索不读取 MEDIUMTEXT 正文列。
 */
@Mapper
public interface KbDocMapper extends BaseMapper<KbDoc> {

    /** 查询空间内全部未删节点元数据（不读 content）。 */
    List<KbDoc> selectTreeNodesBySpace(@Param("spaceId") Long spaceId);

    /**
     * 按标题 LIKE 检索空间内可读节点元数据（不读 content）：可读谓词复用
     * {@code readableDocPredicate} 唯一 owner（#651，ADR 0112），与全文检索同一套规则。
     */
    List<KbDoc> searchByTitle(@Param("spaceId") Long spaceId,
                              @Param("keywordPattern") String keywordPattern,
                              @Param("userId") Long userId,
                              @Param("deptId") Long deptId);

    /** 查询子树节点（用于计算子树高度及移动时重算 ancestors）。 */
    List<KbDoc> selectSubtreeNodes(@Param("spaceId") Long spaceId, @Param("prefixPattern") String prefixPattern);

    /** 统计空间内未软删节点总数（删空间前校验空空间）。 */
    int countAliveBySpace(@Param("spaceId") Long spaceId);

    /** 批量按 space_id 分组统计未软删节点数（空间列表一次取回，避免逐空间计数）。 */
    List<java.util.Map<String, Object>> countAliveBySpaces(
            @Param("spaceIds") Collection<Long> spaceIds);

    /** 统计父节点下未软删子节点数（删目录前校验空目录）。 */
    int countAliveChildren(@Param("parentId") Long parentId);

    /** 查询用户通过文档级分享直接命中的空间 id 列表（用于 PRIVATE 空间单篇分享可见）。 */
    List<Long> selectSpaceIdsWithSharedDocs(@Param("userId") Long userId, @Param("deptId") Long deptId);

    /** 批量更新子树 ancestors 前缀（移动目录同事务调用）。 */
    int replaceSubtreeAncestors(@Param("spaceId") Long spaceId,
                                @Param("oldPrefix") String oldPrefix,
                                @Param("newPrefix") String newPrefix,
                                @Param("prefixPattern") String prefixPattern);
}
