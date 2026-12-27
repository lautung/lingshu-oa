package com.lautung.lingshu.oa.notice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.notice.Notice;
import org.apache.ibatis.annotations.Param;

public interface NoticeMapper extends BaseMapper<Notice> {

    /**
     * 锁住公告行（#511，CODING_STANDARDS 并发节）：编辑/发布/撤回/删除的事务内首条 DB 语句，
     * 把同一公告写串行化；显式 {@code is_deleted = 0}（ADR 0050），已软删行锁不到。
     */
    Notice selectByIdForUpdate(@Param("id") Long id);
}
