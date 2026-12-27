package com.lautung.lingshu.oa.notice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.notice.NoticeImage;
import com.lautung.lingshu.oa.notice.mapper.NoticeImageMapper;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Date;
import java.util.List;

/**
 * 公告图片元数据持久化入口（#446，ADR 0086）：绑定重算、孤儿候选与绑定/解绑更新收在这里，
 * service 不再构造 Wrapper。
 */
@Repository
public class NoticeImageRepository extends CrudRepository<NoticeImageMapper, NoticeImage> {

    /** 某公告当前绑定的图片行。 */
    public List<NoticeImage> listByNoticeId(Long noticeId) {
        return baseMapper.selectList(new LambdaQueryWrapper<NoticeImage>()
                .eq(NoticeImage::getNoticeId, noticeId));
    }

    /** 未绑定且最后更新不晚于 cutoff 的图片行（孤儿清理候选）。 */
    public List<NoticeImage> listOrphansBefore(Date cutoff) {
        return baseMapper.selectList(new LambdaQueryWrapper<NoticeImage>()
                .isNull(NoticeImage::getNoticeId)
                .le(NoticeImage::getUpdateTime, cutoff));
    }

    /** CAS 删除孤儿行：带 {@code notice_id IS NULL}，返回受影响行数（0 表示刚被绑定）。 */
    public int deleteOrphan(Long imageId) {
        return baseMapper.delete(new LambdaQueryWrapper<NoticeImage>()
                .eq(NoticeImage::getId, imageId)
                .isNull(NoticeImage::getNoticeId));
    }

    /**
     * CAS 绑定图片到公告：带 {@code notice_id IS NULL}，返回受影响行数（0 表示已被其他公告占用）。
     * 更新实体壳让公共字段 handler 刷新 {@code update_time}（ADR 0031）。
     */
    public int bindToNotice(Long imageId, Long noticeId) {
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.eq(NoticeImage::getId, imageId)
                .isNull(NoticeImage::getNoticeId)
                .set(NoticeImage::getNoticeId, noticeId);
        return baseMapper.update(new NoticeImage(), update);
    }

    /** 批量 CAS 绑定：一条语句绑定一批仍为未绑定的图片，返回受影响行数。 */
    public int bindAllToNotice(Collection<Long> imageIds, Long noticeId) {
        if (imageIds == null || imageIds.isEmpty()) {
            return 0;
        }
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.in(NoticeImage::getId, imageIds)
                .isNull(NoticeImage::getNoticeId)
                .set(NoticeImage::getNoticeId, noticeId);
        return baseMapper.update(new NoticeImage(), update);
    }

    /** 批量解除本公告的图片绑定并刷新 update_time，返回受影响行数。 */
    public int unbindAllFromNotice(Collection<Long> imageIds, Long noticeId) {
        if (imageIds == null || imageIds.isEmpty()) {
            return 0;
        }
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.in(NoticeImage::getId, imageIds)
                .eq(NoticeImage::getNoticeId, noticeId)
                .set(NoticeImage::getNoticeId, null);
        return baseMapper.update(new NoticeImage(), update);
    }

    /**
     * 解除图片绑定并刷新 update_time；updateById 会忽略 null 字段，必须走 wrapper 显式 set null，
     * 孤儿清理以「最后更新」起算 24 小时。
     */
    public void unbindFromNotice(Long imageId) {
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.eq(NoticeImage::getId, imageId)
                .set(NoticeImage::getNoticeId, null);
        baseMapper.update(new NoticeImage(), update);
    }
}
