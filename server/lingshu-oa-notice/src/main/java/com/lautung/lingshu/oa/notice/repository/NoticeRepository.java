package com.lautung.lingshu.oa.notice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.notice.Notice;
import com.lautung.lingshu.oa.notice.mapper.NoticeMapper;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 公告持久化入口（#446，ADR 0086）：读侧可见性、未读子查询、管理分页与排序收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class NoticeRepository extends CrudRepository<NoticeMapper, Notice> {

    /** 「全部公告」分页：已发布且未删除，可选只看未读；{@code publish_time DESC, id DESC}。 */
    public IPage<Notice> pageFeed(Page<Notice> page, Long userId, boolean unreadOnly) {
        LambdaQueryWrapper<Notice> query = publishedQuery();
        if (unreadOnly) {
            query.apply(unreadSubquery(), userId);
        }
        query.orderByDesc(Notice::getPublishTime).orderByDesc(Notice::getId);
        return baseMapper.selectPage(page, query);
    }

    /** 铃铛弹层：最近 {@code limit} 条未读，同一排序。 */
    public List<Notice> listUnread(Long userId, int limit) {
        LambdaQueryWrapper<Notice> query = publishedQuery();
        query.apply(unreadSubquery(), userId)
                .orderByDesc(Notice::getPublishTime)
                .orderByDesc(Notice::getId)
                .last("LIMIT " + limit);
        return baseMapper.selectList(query);
    }

    /** 未读角标：已发布且未删除、且当前用户没有回执的公告数。 */
    public long countUnread(Long userId) {
        LambdaQueryWrapper<Notice> query = publishedQuery();
        query.apply(unreadSubquery(), userId);
        Long count = baseMapper.selectCount(query);
        return count == null ? 0L : count;
    }

    /** 管理列表：标题/类型/状态过滤，排除软删；{@code create_time DESC, id DESC}。 */
    public IPage<Notice> pageAdmin(
            Page<Notice> page, String title, Integer type, Integer status) {
        LambdaQueryWrapper<Notice> query = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(title)) {
            query.like(Notice::getTitle, title.trim());
        }
        if (type != null) {
            query.eq(Notice::getType, type);
        }
        if (status != null) {
            query.eq(Notice::getStatus, status);
        }
        query.orderByDesc(Notice::getCreateTime).orderByDesc(Notice::getId);
        return baseMapper.selectPage(page, query);
    }

    private LambdaQueryWrapper<Notice> publishedQuery() {
        return new LambdaQueryWrapper<Notice>().eq(Notice::getStatus, Notice.STATUS_PUBLISHED);
    }

    /** 未读 = 没有本用户未删除的回执；子查询按参数绑定，不拼 SQL 片段。 */
    private String unreadSubquery() {
        return "NOT EXISTS (SELECT 1 FROM oa_notice_read r WHERE r.notice_id = oa_notice.id "
                + "AND r.user_id = {0} AND r.is_deleted = 0)";
    }
}
