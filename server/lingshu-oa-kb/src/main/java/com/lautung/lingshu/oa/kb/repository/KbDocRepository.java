package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbDocMapper;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识目录与文档持久化入口（#454，ADR 0086）：XML 树/检索/子树更新与条件列更新收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class KbDocRepository extends CrudRepository<KbDocMapper, KbDoc> {

    /** 查询空间内全部未删节点元数据（不读 content）。 */
    public List<KbDoc> listTreeNodesBySpace(Long spaceId) {
        return baseMapper.selectTreeNodesBySpace(spaceId);
    }

    /**
     * 按标题 LIKE 检索空间内可读节点元数据（不读 content）；可读谓词在 SQL 内由
     * {@code readableDocPredicate} 唯一 owner 判定（#651，ADR 0112）。
     */
    public List<KbDoc> searchByTitle(Long spaceId, String keywordPattern, Long userId, Long deptId) {
        return baseMapper.searchByTitle(spaceId, keywordPattern, userId, deptId);
    }

    /** 查询子树节点（用于计算子树高度及移动时重算 ancestors）。 */
    public List<KbDoc> listSubtreeNodes(Long spaceId, String prefixPattern) {
        return baseMapper.selectSubtreeNodes(spaceId, prefixPattern);
    }

    /** 统计空间内未软删节点总数（删空间前校验空空间）。 */
    public int countAliveBySpace(Long spaceId) {
        return baseMapper.countAliveBySpace(spaceId);
    }

    /**
     * 批量统计一批空间内未软删节点数：spaceId → 节点数（#507，中 60）。
     * 空集合直接返回空表，不查库。
     */
    public Map<Long, Long> countAliveBySpaces(Collection<Long> spaceIds) {
        if (spaceIds == null || spaceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> counts = new HashMap<>();
        for (Map<String, Object> row : baseMapper.countAliveBySpaces(spaceIds)) {
            counts.put(((Number) row.get("space_id")).longValue(),
                    ((Number) row.get("doc_count")).longValue());
        }
        return counts;
    }

    /** 统计父节点下未软删子节点数（删目录前校验空目录）。 */
    public int countAliveChildren(Long parentId) {
        return baseMapper.countAliveChildren(parentId);
    }

    /** 查询用户通过文档级分享直接命中的空间 id 列表（用于 PRIVATE 空间单篇分享可见）。 */
    public List<Long> listSpaceIdsWithSharedDocs(Long userId, Long deptId) {
        return baseMapper.selectSpaceIdsWithSharedDocs(userId, deptId);
    }

    /** 批量更新子树 ancestors 前缀（移动目录同事务调用）。 */
    public int replaceSubtreeAncestors(Long spaceId, String oldPrefix, String newPrefix,
                                       String prefixPattern) {
        return baseMapper.replaceSubtreeAncestors(spaceId, oldPrefix, newPrefix, prefixPattern);
    }

    /**
     * 只写目录展示与排序列：整行回写会把引导读到的旧 {@code parent_id/ancestors} 写回，
     * 覆盖并发移动刚做的搬迁。
     */
    public int updateFolderDisplay(Long id, Long spaceId, String title, Integer sortNo,
                                   Long updatedBy) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .set(KbDoc::getTitle, title)
                .set(KbDoc::getSortNo, sortNo)
                .set(KbDoc::getUpdatedBy, updatedBy);
        return baseMapper.update(null, update);
    }

    /**
     * 只写结构列（{@code parent_id/ancestors/sort_no/updated_by}）：整行回写会用引导读到的
     * 旧正文覆盖并发编辑。
     */
    public int updateNodeStructure(Long id, Long spaceId, Long parentId, String ancestors,
                                   Integer sortNo, Long updatedBy) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .set(KbDoc::getParentId, parentId)
                .set(KbDoc::getAncestors, ancestors)
                .set(KbDoc::getSortNo, sortNo)
                .set(KbDoc::getUpdatedBy, updatedBy);
        return baseMapper.update(null, update);
    }

    /** CAS 软删目录（BaseMapper 删除经 {@code @TableLogic}）。 */
    public int softDeleteFolder(Long id, Long spaceId, String nodeType) {
        return baseMapper.delete(new LambdaQueryWrapper<KbDoc>()
                .eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .eq(KbDoc::getNodeType, nodeType));
    }

    /**
     * 只写文档编辑允许列（#506）：{@code title/content/status/publish_time/sort_no/updated_by}，
     * 不碰 {@code parent_id/ancestors/node_type}，避免整行回写覆盖并发移动或状态流转。
     * 显式 set 让 {@code publish_time} 可写 null；传实体壳刷新 {@code update_time}（ADR 0031）。
     *
     * <p>编辑基线（#648，ADR 0110）：每次写标题/正文都 {@code revision = revision + 1}；{@code baseRevision}
     * 非空时追加 {@code AND revision = ?} 做 CAS，0 行即与他人保存冲突（或并发删文档）。
     */
    public int updateDocEditable(Long id, Long spaceId, String title, String content,
                                 Integer status, LocalDateTime publishTime, Integer sortNo,
                                 Long updatedBy, Integer baseRevision) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .eq(KbDoc::getNodeType, KbNodeType.DOC.name())
                .set(KbDoc::getTitle, title)
                .set(KbDoc::getContent, content)
                .set(KbDoc::getStatus, status)
                .set(KbDoc::getPublishTime, publishTime)
                .set(KbDoc::getSortNo, sortNo)
                .set(KbDoc::getUpdatedBy, updatedBy)
                .setSql("revision = revision + 1");
        if (baseRevision != null) {
            update.eq(KbDoc::getRevision, baseRevision);
        }
        return baseMapper.update(new KbDoc(), update);
    }

    /**
     * 发布 CAS（#506）：只写 {@code status=1/publish_time/updated_by}，保留并发编辑的标题、正文与父级；
     * 推进编辑基线（#648）。
     */
    public int markDocPublished(Long id, Long spaceId, LocalDateTime publishTime, Long updatedBy) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .eq(KbDoc::getNodeType, KbNodeType.DOC.name())
                .set(KbDoc::getStatus, 1)
                .set(KbDoc::getPublishTime, publishTime)
                .set(KbDoc::getUpdatedBy, updatedBy)
                .setSql("revision = revision + 1");
        return baseMapper.update(new KbDoc(), update);
    }

    /**
     * 撤回 CAS（#506）：只写 {@code status=0/updated_by}，保留并发编辑的正文与父级；推进编辑基线（#648）。
     */
    public int markDocWithdrawn(Long id, Long spaceId, Long updatedBy) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .eq(KbDoc::getNodeType, KbNodeType.DOC.name())
                .set(KbDoc::getStatus, 0)
                .set(KbDoc::getUpdatedBy, updatedBy)
                .setSql("revision = revision + 1");
        return baseMapper.update(new KbDoc(), update);
    }

    /** 版本快照写入后把文档的当前版本号推进到 {@code versionNo}（#648，ADR 0110；不改 update_time）。 */
    public int updateCurrentVersion(Long id, Long spaceId, int versionNo) {
        LambdaUpdateWrapper<KbDoc> update = new LambdaUpdateWrapper<>();
        update.eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .set(KbDoc::getCurrentVersion, versionNo);
        return baseMapper.update(null, update);
    }

    /** CAS 软删文档（BaseMapper 逻辑删经 {@code @TableLogic}，只作用于 DOC 节点）。 */
    public int softDeleteDoc(Long id, Long spaceId) {
        return baseMapper.delete(new LambdaQueryWrapper<KbDoc>()
                .eq(KbDoc::getId, id)
                .eq(KbDoc::getSpaceId, spaceId)
                .eq(KbDoc::getNodeType, KbNodeType.DOC.name()));
    }
}
