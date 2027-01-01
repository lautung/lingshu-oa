package com.lautung.lingshu.oa.kb.search.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.search.mapper.KbChunkMapper;
import com.lautung.lingshu.oa.model.kb.KbChunk;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 检索分块持久化入口（#651，ADR 0112）：Wrapper 只在本包出现；重建按 (doc_id, version_no)
 * 整版删除后重新插入，保证重复执行幂等。
 */
@Repository
public class KbChunkRepository extends CrudRepository<KbChunkMapper, KbChunk> {

    public void deleteByDocAndVersion(Long docId, Integer versionNo) {
        baseMapper.delete(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getDocId, docId)
                .eq(KbChunk::getVersionNo, versionNo));
    }

    public void deleteByDoc(Long docId) {
        baseMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getDocId, docId));
    }

    public long countByDocAndVersion(Long docId, Integer versionNo) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getDocId, docId)
                .eq(KbChunk::getVersionNo, versionNo));
        return count == null ? 0L : count;
    }

    public List<KbChunk> listByDocAndVersion(Long docId, Integer versionNo) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getDocId, docId)
                .eq(KbChunk::getVersionNo, versionNo)
                .orderByAsc(KbChunk::getChunkNo));
    }

    public List<KbChunk> listByDoc(Long docId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getDocId, docId)
                .orderByAsc(KbChunk::getVersionNo)
                .orderByAsc(KbChunk::getChunkNo));
    }
}
