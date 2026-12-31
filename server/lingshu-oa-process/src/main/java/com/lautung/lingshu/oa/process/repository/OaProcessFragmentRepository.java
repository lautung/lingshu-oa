package com.lautung.lingshu.oa.process.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.process.ProcessFragment;
import com.lautung.lingshu.oa.process.mapper.OaProcessFragmentMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 审批流程片段持久化入口（#609，ADR 0086）：列表按创建倒序；软删走 CrudRepository。
 */
@Repository
public class OaProcessFragmentRepository
        extends CrudRepository<OaProcessFragmentMapper, ProcessFragment> {

    /** 全部未删除片段，按 id 倒序（最新保存在前）。 */
    public List<ProcessFragment> listAllNewestFirst() {
        return list(new LambdaQueryWrapper<ProcessFragment>()
                .orderByDesc(ProcessFragment::getId));
    }
}
