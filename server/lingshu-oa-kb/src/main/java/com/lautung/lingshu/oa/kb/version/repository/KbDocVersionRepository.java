package com.lautung.lingshu.oa.kb.version.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.version.mapper.KbDocVersionMapper;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 知识文档版本快照持久化入口（#648，ADR 0110）：快照只 INSERT，这里没有任何更新/删除方法。
 * 条件查询的 Wrapper 只在本包出现。
 */
@Repository
public class KbDocVersionRepository extends CrudRepository<KbDocVersionMapper, KbDocVersion> {

    /** 某文档指定版本号的快照行；不存在返回 {@code null}。 */
    public KbDocVersion findByDocIdAndVersionNo(Long docId, int versionNo) {
        return baseMapper.selectOne(new LambdaQueryWrapper<KbDocVersion>()
                .eq(KbDocVersion::getDocId, docId)
                .eq(KbDocVersion::getVersionNo, versionNo));
    }

    /** 某文档全部版本快照，按版本号倒序（最新在前）。 */
    public List<KbDocVersion> listByDocIdOrderByVersionNoDesc(Long docId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbDocVersion>()
                .eq(KbDocVersion::getDocId, docId)
                .orderByDesc(KbDocVersion::getVersionNo));
    }
}
