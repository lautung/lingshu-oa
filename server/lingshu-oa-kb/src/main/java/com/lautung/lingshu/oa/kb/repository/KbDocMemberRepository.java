package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbDocMemberMapper;
import com.lautung.lingshu.oa.model.kb.KbDocMember;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 知识文档协作者持久化入口（#454，ADR 0086）：按文档查询、目标查重与按文档删除收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class KbDocMemberRepository extends CrudRepository<KbDocMemberMapper, KbDocMember> {

    /** 某文档的全部协作者行（权限解析用）。 */
    public List<KbDocMember> listByDocId(Long docId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbDocMember>()
                .eq(KbDocMember::getDocId, docId));
    }

    /** 某文档的全部协作者行，按 id 升序（列表展示用）。 */
    public List<KbDocMember> listByDocIdOrderById(Long docId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbDocMember>()
                .eq(KbDocMember::getDocId, docId)
                .orderByAsc(KbDocMember::getId));
    }

    /** 批量查询多篇文档的协作者行（树/搜索权限解析用）。 */
    public List<KbDocMember> listByDocIds(Collection<Long> docIds) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbDocMember>()
                .in(KbDocMember::getDocId, docIds));
    }

    /** 按文档与目标查找已有协作者行（upsert 去重）。 */
    public Optional<KbDocMember> findByDocAndTarget(Long docId, String targetType, Long targetId) {
        return Optional.ofNullable(baseMapper.selectOne(new LambdaQueryWrapper<KbDocMember>()
                .eq(KbDocMember::getDocId, docId)
                .eq(KbDocMember::getTargetType, targetType)
                .eq(KbDocMember::getTargetId, targetId)));
    }

    /** 删除某文档的全部协作者行（删文档时同事务调用）。 */
    public int deleteByDocId(Long docId) {
        return baseMapper.delete(new LambdaQueryWrapper<KbDocMember>()
                .eq(KbDocMember::getDocId, docId));
    }
}
