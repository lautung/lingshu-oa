package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessConditionRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批条件判断记录 Mapper（#580）：持久化入口只经
 * {@link com.lautung.lingshu.oa.process.repository.OaProcessConditionRecordRepository}。
 */
@Mapper
public interface OaProcessConditionRecordMapper extends BaseMapper<ProcessConditionRecord> {
}
