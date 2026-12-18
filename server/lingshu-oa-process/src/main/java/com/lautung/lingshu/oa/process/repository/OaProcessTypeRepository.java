package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessType;
import com.lautung.lingshu.oa.process.mapper.OaProcessTypeMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 审批类型持久化入口（#456，ADR 0086）。
 */
@Repository
public class OaProcessTypeRepository extends CrudRepository<OaProcessTypeMapper, ProcessType> {

    /** 全部未删审批类型。 */
    public List<ProcessType> listAll() {
        return baseMapper.selectList(new LambdaQueryWrapper<>());
    }

    /** 审批类型分页。 */
    public IPage<ProcessType> pageAll(Page<ProcessType> page) {
        return baseMapper.selectPage(page, null);
    }
}
