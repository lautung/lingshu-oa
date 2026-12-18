package com.lautung.lingshu.oa.notice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.model.notice.NoticeImage;
import com.lautung.lingshu.oa.notice.mapper.NoticeImageMapper;
import org.springframework.stereotype.Repository;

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

    /** 绑定图片到公告并刷新 update_time。 */
    public void bindToNotice(Long imageId, Long noticeId) {
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.eq(NoticeImage::getId, imageId)
                .set(NoticeImage::getNoticeId, noticeId)
                .set(NoticeImage::getUpdateTime, new Date());
        baseMapper.update(null, update);
    }

    /**
     * 解除图片绑定并刷新 update_time；updateById 会忽略 null 字段，必须走 wrapper 显式 set null，
     * 孤儿清理以「最后更新」起算 24 小时。
     */
    public void unbindFromNotice(Long imageId) {
        LambdaUpdateWrapper<NoticeImage> update = new LambdaUpdateWrapper<>();
        update.eq(NoticeImage::getId, imageId)
                .set(NoticeImage::getNoticeId, null)
                .set(NoticeImage::getUpdateTime, new Date());
        baseMapper.update(null, update);
    }
}
