package com.lautung.lingshu.oa.notice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.notice.NoticeRead;
import com.lautung.lingshu.oa.notice.mapper.NoticeReadMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 公告已读回执持久化入口（#446，ADR 0086）：回执判存与按公告批量读回收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class NoticeReadRepository extends CrudRepository<NoticeReadMapper, NoticeRead> {

    /** 指定用户是否已有该公告的回执。 */
    public boolean existsByNoticeAndUser(Long noticeId, Long userId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<NoticeRead>()
                .eq(NoticeRead::getNoticeId, noticeId)
                .eq(NoticeRead::getUserId, userId));
        return count != null && count > 0;
    }

    /** 指定用户在一批公告中的回执行。 */
    public List<NoticeRead> listByUserAndNoticeIds(Long userId, List<Long> noticeIds) {
        return baseMapper.selectList(new LambdaQueryWrapper<NoticeRead>()
                .eq(NoticeRead::getUserId, userId)
                .in(NoticeRead::getNoticeId, noticeIds));
    }
}
