package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessFragment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批流程片段 Mapper（#609）：持久化入口只经
 * {@link com.lautung.lingshu.oa.process.repository.OaProcessFragmentRepository}。
 */
@Mapper
public interface OaProcessFragmentMapper extends BaseMapper<ProcessFragment> {
}
