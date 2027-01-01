package com.lautung.lingshu.oa.notice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.notice.Notice;
import com.lautung.lingshu.oa.notice.mapper.NoticeMapper;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * 公告持久化入口（#446，ADR 0086）：读侧可见性、未读子查询、管理分页与排序收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class NoticeRepository extends CrudRepository<NoticeMapper, Notice> {

    /**
     * 锁住公告行（#511）：必须在事务内作为第一条 DB 语句调用，把同一公告的编辑/发布/撤回/删除
     * 串行化；已软删行按不存在返回空。
     */
    public Optional<Notice> findByIdForUpdate(Long id) {
        return id == null ? Optional.empty() : Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 「全部公告」分页：已发布且未删除，可选只看未读；{@code publish_time DESC, id DESC}。 */
    public IPage<Notice> pageFeed(Page<Notice> page, Long userId, boolean unreadOnly) {
        LambdaQueryWrapper<Notice> query = withListColumns(publishedQuery());
        if (unreadOnly) {
            query.apply(unreadSubquery(), userId);
        }
        query.orderByDesc(Notice::getPublishTime).orderByDesc(Notice::getId);
        return baseMapper.selectPage(page, query);
    }

    /** 铃铛弹层：最近 {@code limit} 条未读，同一排序。 */
    public List<Notice> listUnread(Long userId, int limit) {
        LambdaQueryWrapper<Notice> query = withListColumns(publishedQuery());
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

    /**
     * 管理列表：标题/类型/状态过滤，排除软删；{@code create_time DESC NULLS LAST, id DESC}
     * （旧 MySQL 降序把 NULL 排最后，#639 review；索引由 V3 改为匹配该顺序）。
     */
    public IPage<Notice> pageAdmin(
            Page<Notice> page, String title, Integer type, Integer status) {
        LambdaQueryWrapper<Notice> query = withListColumns(new LambdaQueryWrapper<>());
        if (StringUtils.hasText(title)) {
            // 既有 MySQL 排序规则大小写不敏感、PostgreSQL 的 LIKE 大小写敏感；
            // 两侧 LOWER 保持既有筛选语义（H2 同样适用），参数仍由 {0} 绑定。
            query.apply("LOWER(title) LIKE LOWER(CONCAT('%', {0}, '%'))", title.trim());
        }
        if (type != null) {
            query.eq(Notice::getType, type);
        }
        if (status != null) {
            query.eq(Notice::getStatus, status);
        }
        query.last("ORDER BY create_time DESC NULLS LAST, id DESC");
        return baseMapper.selectPage(page, query);
    }

    /**
     * 编辑 CAS（#511）：只写标题/类型/正文（更新实体壳让公共字段 handler 刷新 update_time），
     * 限定草稿或已发布状态，返回影响行数；不整行回写，避免覆盖并发发布/撤回的状态与发布人快照。
     */
    public int updateContent(Long id, String title, Integer type, String content) {
        return baseMapper.update(new Notice(), new LambdaUpdateWrapper<Notice>()
                .eq(Notice::getId, id)
                .in(Notice::getStatus, Notice.STATUS_DRAFT, Notice.STATUS_PUBLISHED)
                .set(Notice::getTitle, title)
                .set(Notice::getType, type)
                .set(Notice::getContent, content));
    }

    /**
     * 发布 CAS（#511）：只写状态/发布人快照/发布时间，限定草稿或已撤回，返回影响行数；
     * 不整行回写，避免用锁前的旧正文覆盖并发编辑。
     */
    public int publish(Long id, Long publisherId, String publisherName, Date publishTime) {
        return baseMapper.update(new Notice(), new LambdaUpdateWrapper<Notice>()
                .eq(Notice::getId, id)
                .in(Notice::getStatus, Notice.STATUS_DRAFT, Notice.STATUS_WITHDRAWN)
                .set(Notice::getStatus, Notice.STATUS_PUBLISHED)
                .set(Notice::getPublisherId, publisherId)
                .set(Notice::getPublisherName, publisherName)
                .set(Notice::getPublishTime, publishTime));
    }

    /** 撤回 CAS（#511）：限定已发布，只写状态，返回影响行数。 */
    public int withdraw(Long id) {
        return baseMapper.update(new Notice(), new LambdaUpdateWrapper<Notice>()
                .eq(Notice::getId, id)
                .eq(Notice::getStatus, Notice.STATUS_PUBLISHED)
                .set(Notice::getStatus, Notice.STATUS_WITHDRAWN));
    }

    /** 软删 CAS（#511）：逻辑删除并按影响行数确认命中未删行（@TableLogic 追加 is_deleted = 0）。 */
    public int softDelete(Long id) {
        return baseMapper.deleteById(id);
    }

    private LambdaQueryWrapper<Notice> publishedQuery() {
        return new LambdaQueryWrapper<Notice>().eq(Notice::getStatus, Notice.STATUS_PUBLISHED);
    }

    /**
     * 列表查询只取展示列，排除 MEDIUMTEXT 的 {@code content}（#507，中 60）：
     * 列表接口永不返回正文，整行加载会把大字段拖进分页查询；详情走 {@code getById}/{@code findByIdForUpdate}。
     */
    private LambdaQueryWrapper<Notice> withListColumns(LambdaQueryWrapper<Notice> query) {
        return query.select(
                Notice::getId,
                Notice::getTitle,
                Notice::getType,
                Notice::getStatus,
                Notice::getPublisherId,
                Notice::getPublisherName,
                Notice::getPublishTime,
                Notice::getCreateTime,
                Notice::getUpdateTime);
    }

    /** 未读 = 没有本用户未删除的回执；子查询按参数绑定，不拼 SQL 片段。 */
    private String unreadSubquery() {
        return "NOT EXISTS (SELECT 1 FROM oa_notice_read r WHERE r.notice_id = oa_notice.id "
                + "AND r.user_id = {0} AND r.is_deleted = 0)";
    }
}
