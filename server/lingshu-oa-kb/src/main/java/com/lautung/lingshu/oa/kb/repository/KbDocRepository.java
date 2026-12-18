package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbDocMapper;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import org.springframework.stereotype.Repository;

import java.util.List;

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

    /** 按标题 LIKE 检索空间内未删节点元数据（不读 content）。 */
    public List<KbDoc> searchByTitle(Long spaceId, String keywordPattern) {
        return baseMapper.searchByTitle(spaceId, keywordPattern);
    }

    /** 查询子树节点（用于计算子树高度及移动时重算 ancestors）。 */
    public List<KbDoc> listSubtreeNodes(Long spaceId, String prefixPattern) {
        return baseMapper.selectSubtreeNodes(spaceId, prefixPattern);
    }

    /** 统计空间内未软删节点总数（删空间前校验空空间）。 */
    public int countAliveBySpace(Long spaceId) {
        return baseMapper.countAliveBySpace(spaceId);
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
}
