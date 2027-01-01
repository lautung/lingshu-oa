package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbSpaceMapper;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 知识空间持久化入口（#454，ADR 0086）：排序列表与行锁读收在这里，service 不再构造 Wrapper。
 */
@Repository
public class KbSpaceRepository extends CrudRepository<KbSpaceMapper, KbSpace> {

    /** 全部空间按 sort_no、id 升序（管理列表与办事面可见空间）。 */
    public List<KbSpace> listOrdered() {
        return baseMapper.selectList(new LambdaQueryWrapper<KbSpace>()
                .orderByAsc(KbSpace::getSortNo)
                .orderByAsc(KbSpace::getId));
    }

    /**
     * 锁住空间行（#398，CODING_STANDARDS 并发节「获锁前无非锁读」）：必须在事务内作为第一条
     * DB 语句调用，把同一空间的结构写串行化。
     */
    public Optional<KbSpace> findByIdForUpdate(Long id) {
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    public void lockByDocId(Long docId) {
        baseMapper.lockByDocId(docId);
    }

    /**
     * 列级更新空间基本信息（#506）：显式 {@code set(description)} 让清空简介写入 {@code NULL}
     * （{@code updateById} 的 NOT_NULL 策略会跳过 null，页面看着清空了刷新又回来）。
     * 传非空实体壳让公共字段 handler 刷新 {@code update_time}（ADR 0031）。
     */
    public int updateProfile(Long id, String name, String description, String visibility, Integer sortNo) {
        LambdaUpdateWrapper<KbSpace> update = new LambdaUpdateWrapper<>();
        update.eq(KbSpace::getId, id)
                .set(KbSpace::getName, name)
                .set(KbSpace::getDescription, description)
                .set(KbSpace::getVisibility, visibility)
                .set(KbSpace::getSortNo, sortNo);
        return baseMapper.update(new KbSpace(), update);
    }
}
