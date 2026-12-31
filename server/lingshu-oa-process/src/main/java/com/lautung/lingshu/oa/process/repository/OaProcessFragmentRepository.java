package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessFragment;
import com.lautung.lingshu.oa.process.mapper.OaProcessFragmentMapper;
import org.springframework.stereotype.Repository;

/**
 * 审批流程片段持久化入口（#609，ADR 0086）：列表按创建倒序分页；软删走 CrudRepository。
 */
@Repository
public class OaProcessFragmentRepository
        extends CrudRepository<OaProcessFragmentMapper, ProcessFragment> {

    /** 未删除片段分页，按 id 倒序（最新保存在前）。 */
    public IPage<ProcessFragment> pageAll(Page<ProcessFragment> page) {
        return baseMapper.selectPage(page, new LambdaQueryWrapper<ProcessFragment>()
                .orderByDesc(ProcessFragment::getId));
    }
}
