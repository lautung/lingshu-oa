package com.lautung.lingshu.oa.kb.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.mapper.KbImageMapper;
import com.lautung.lingshu.oa.model.kb.KbImage;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

/**
 * 知识库正文图片元数据持久化入口（#454，ADR 0086）：按文档查询、孤儿候选与绑定/解绑更新
 * 收在这里，service 不再构造 Wrapper。
 */
@Repository
public class KbImageRepository extends CrudRepository<KbImageMapper, KbImage> {

    /** 某文档当前绑定的图片行。 */
    public List<KbImage> listByDocId(Long docId) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbImage>()
                .eq(KbImage::getDocId, docId));
    }

    /** 未绑定且最后更新不晚于 cutoff 的图片行（孤儿清理候选）。 */
    public List<KbImage> listOrphansBefore(Date cutoff) {
        return baseMapper.selectList(new LambdaQueryWrapper<KbImage>()
                .isNull(KbImage::getDocId)
                .le(KbImage::getUpdateTime, cutoff));
    }

    /** CAS 删除孤儿行：带 {@code doc_id IS NULL}，返回受影响行数（0 表示刚被绑定）。 */
    public int deleteOrphan(Long imageId) {
        return baseMapper.delete(new LambdaQueryWrapper<KbImage>()
                .eq(KbImage::getId, imageId)
                .isNull(KbImage::getDocId));
    }

    /** CAS 绑定图片到文档：带 {@code doc_id IS NULL}，返回受影响行数（0 表示已被其他文档占用）。 */
    public int bindToDoc(Long imageId, Long docId) {
        LambdaUpdateWrapper<KbImage> update = new LambdaUpdateWrapper<>();
        update.eq(KbImage::getId, imageId)
                .isNull(KbImage::getDocId)
                .set(KbImage::getDocId, docId)
                .set(KbImage::getUpdateTime, new Date());
        return baseMapper.update(null, update);
    }

    /**
     * 解除图片绑定并刷新 update_time；updateById 会忽略 null 字段，必须走 wrapper 显式 set null，
     * 孤儿清理以「最后更新」起算 24 小时。
     */
    public void unbindFromDoc(Long imageId) {
        LambdaUpdateWrapper<KbImage> update = new LambdaUpdateWrapper<>();
        update.eq(KbImage::getId, imageId)
                .set(KbImage::getDocId, null)
                .set(KbImage::getUpdateTime, new Date());
        baseMapper.update(null, update);
    }
}
