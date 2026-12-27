package com.lautung.lingshu.oa.notice.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.notice.Notice;
import com.lautung.lingshu.oa.model.notice.NoticeImage;
import com.lautung.lingshu.oa.notice.image.NoticeImageContent;
import com.lautung.lingshu.oa.notice.image.NoticeImageStore;
import com.lautung.lingshu.oa.notice.image.NoticeImageTypes;
import com.lautung.lingshu.oa.notice.repository.NoticeImageRepository;
import com.lautung.lingshu.oa.notice.repository.NoticeRepository;
import com.lautung.lingshu.oa.vo.notice.NoticeImageVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 公告图片的生命周期（ADR 0055）：服务端转存、元数据行、绑定重算、删公告清对象、孤儿清理。
 *
 * <p>绑定判据：只有「上传人是当前编辑者」或「已经绑定在本公告」的图片可以被正文引用；
 * 别人上传的未绑定图片不能被绑走，避免借公告把他人图片变成可读。
 *
 * <p>读判据：上传人对自己的图片始终可读（草稿绑定也要能预览）；其他登录用户只能读
 * 「绑定在已发布且未删除公告」的图片。
 *
 * <p>事务内的对象删除都挂在事务 {@code afterCommit}：行回滚时对象还在，重试仍可复用；提交后删对象
 * 失败只留 WARN，孤儿对象不阻塞业务。上传的对象写入在数据库事务外、元数据落库走短事务，
 * 落库失败时在事务外立即补偿删除已上传对象（#511）。持久化经 Repository（#446，ADR 0086），
 * S3 对象逻辑不动。
 */
@Service
public class NoticeImageService {

    private static final Logger log = LoggerFactory.getLogger(NoticeImageService.class);
    private static final String OBJECT_PREFIX = "notices/";
    private static final long ORPHAN_TTL_HOURS = 24L;

    private final NoticeImageRepository imageRepository;
    private final NoticeRepository noticeRepository;
    private final NoticeImageStore imageStore;
    /** 上传元数据的短事务：对象存储 I/O 不放进来（#511）。 */
    private final TransactionTemplate transactions;

    public NoticeImageService(
            NoticeImageRepository imageRepository,
            NoticeRepository noticeRepository,
            NoticeImageStore imageStore,
            PlatformTransactionManager transactionManager) {
        this.imageRepository = imageRepository;
        this.noticeRepository = noticeRepository;
        this.imageStore = imageStore;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * 上传一张图片：5 MB 上限、只收 jpeg/png/gif/webp、Content-Type 与魔数必须一致。
     * 对象进现有私有桶的 {@code notices/} 前缀，元数据先不绑定公告。
     *
     * <p>对象存储 {@code put} 在数据库事务外执行，只有元数据 {@code save} 放进短事务；
     * 落库失败或事务回滚时补偿删除已上传对象，避免长 I/O 持有连接或留下孤儿对象（#511）。
     */
    public NoticeImageVo upload(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(201, "图片不能为空");
        }
        if (file.getSize() > NoticeImageTypes.MAX_BYTES) {
            throw new BusinessException(201, "图片超过 5 MB 限制");
        }
        String declared = NoticeImageTypes.normalize(file.getContentType());
        if (!NoticeImageTypes.isAllowed(declared)) {
            throw new BusinessException(201, "图片类型不支持");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException exception) {
            throw new BusinessException(201, "图片读取失败");
        }
        if (content.length == 0) {
            throw new BusinessException(201, "图片不能为空");
        }
        if (content.length > NoticeImageTypes.MAX_BYTES) {
            throw new BusinessException(201, "图片超过 5 MB 限制");
        }
        String detected = NoticeImageTypes.detect(content);
        if (detected == null) {
            // 含 SVG：声明什么类型都不放行，魔数识别不出来就是拒绝。
            throw new BusinessException(201, "图片类型不支持");
        }
        if (!detected.equals(declared)) {
            throw new BusinessException(201, "图片内容与类型不一致");
        }

        String objectKey = OBJECT_PREFIX + UUID.randomUUID();
        imageStore.put(objectKey, content, detected);
        NoticeImage image = new NoticeImage();
        image.setUploaderId(userId);
        image.setObjectKey(objectKey);
        image.setContentType(detected);
        image.setSize((long) content.length);
        try {
            transactions.executeWithoutResult(status -> {
                if (!imageRepository.save(image)) {
                    throw new IllegalStateException("公告图片保存失败");
                }
            });
        } catch (RuntimeException exception) {
            deleteObjectQuietly(objectKey);
            throw exception;
        }
        return new NoticeImageVo(image.getId(), imageUrl(image.getId()));
    }

    /**
     * 读图片：登录即可。上传人对自己的图片始终可读（含草稿绑定，编辑器预览依赖它）；
     * 其他登录用户只允许读「绑定在已发布且未删除公告」的图片。
     * 其余情况按无权处理（205）；行不存在按不存在处理（201）。
     */
    public NoticeImageContent read(Long userId, Long imageId) {
        NoticeImage image = imageId == null ? null : imageRepository.getById(imageId);
        if (image == null) {
            throw new BusinessException(201, "图片不存在");
        }
        if (!Objects.equals(image.getUploaderId(), userId)) {
            if (image.getNoticeId() == null) {
                throw new BusinessException(205, "没有操作权限");
            }
            // getById 带 @TableLogic：软删公告等同不存在，不需要额外判断 is_deleted。
            Notice notice = noticeRepository.getById(image.getNoticeId());
            if (notice == null || !Integer.valueOf(Notice.STATUS_PUBLISHED).equals(notice.getStatus())) {
                throw new BusinessException(205, "没有操作权限");
            }
        }
        if (!NoticeImageTypes.isAllowed(image.getContentType())) {
            throw new BusinessException(201, "图片类型不支持");
        }
        byte[] content;
        try {
            content = imageStore.get(image.getObjectKey());
        } catch (RuntimeException exception) {
            log.warn("Unable to read notice image object id={}", image.getId());
            content = null;
        }
        if (content == null || content.length == 0) {
            throw new BusinessException(201, "图片不存在");
        }
        return new NoticeImageContent(content, image.getContentType());
    }

    /**
     * 按正文里出现的图片 URL 重算绑定：新出现的绑到本公告，已移除的解除绑定。
     * 解除绑定后由孤儿清理在 24 小时后删除对象与行。
     */
    @Transactional
    public void rebind(Long userId, Long noticeId, Set<Long> desiredImageIds) {
        Set<Long> desired = desiredImageIds == null ? Set.of() : new HashSet<>(desiredImageIds);
        desired.remove(null);

        // 先校验、再动手（#511，ADR 0033）：旧实现先解绑再校验，目标图片不合法时既产生写，
        // 又会把已绑定图片的错误路径变成「先解绑后报错」。一次批量加载全部目标图片。
        List<Long> toBind = new ArrayList<>();
        if (!desired.isEmpty()) {
            Map<Long, NoticeImage> imagesById = new HashMap<>();
            for (NoticeImage image : imageRepository.listByIds(desired)) {
                imagesById.put(image.getId(), image);
            }
            for (Long imageId : desired) {
                NoticeImage image = imagesById.get(imageId);
                if (image == null) {
                    throw new BusinessException(201, "公告图片不存在");
                }
                if (Objects.equals(image.getNoticeId(), noticeId)) {
                    continue;
                }
                if (image.getNoticeId() != null) {
                    throw new BusinessException(201, "公告图片已被使用");
                }
                if (!Objects.equals(image.getUploaderId(), userId)) {
                    throw new BusinessException(201, "公告图片不存在");
                }
                toBind.add(imageId);
            }
        }

        List<Long> toUnbind = new ArrayList<>();
        for (NoticeImage image : imageRepository.listByNoticeId(noticeId)) {
            if (!desired.contains(image.getId())) {
                toUnbind.add(image.getId());
            }
        }
        if (!toUnbind.isEmpty()) {
            imageRepository.unbindAllFromNotice(toUnbind, noticeId);
        }
        if (toBind.size() == 1) {
            // 条件更新：只有仍未绑定的行能被绑定；并发抢同一张图时至多一方成功。
            if (imageRepository.bindToNotice(toBind.get(0), noticeId) == 0) {
                throw new BusinessException(201, "公告图片已被使用");
            }
        } else if (!toBind.isEmpty()) {
            // 多张图一条语句批量 CAS 绑定，任一被并发占用则整体回滚并拒绝。
            if (imageRepository.bindAllToNotice(toBind, noticeId) != toBind.size()) {
                throw new BusinessException(201, "公告图片已被使用");
            }
        }
    }

    /** 删公告：删除其绑定图片的行，对象在提交后删除（回滚时对象保留）。 */
    @Transactional
    public void deleteForNotice(Long noticeId) {
        List<NoticeImage> images = imageRepository.listByNoticeId(noticeId);
        for (NoticeImage image : images) {
            imageRepository.removeById(image.getId());
            deleteObjectAfterCommit(image.getObjectKey());
        }
    }

    /**
     * 孤儿清理：未绑定且最后更新超过 24 小时的图片，先以 {@code notice_id IS NULL} 的 CAS 删除行，
     * 提交后再删对象（#511）。行删除失败或 CAS 冲突（期间被并发 rebind 绑回）跳过该行；对象删除
     * 失败只留 WARN，行已删不可用行重试；并发 rebind 不会裂图。
     * 与附件的 pending 清理同一形状（每小时一次），测试直接调本方法。
     */
    @Scheduled(
            fixedDelayString = "${lingshu.oa.notices.cleanup-interval:PT1H}",
            initialDelayString = "${lingshu.oa.notices.cleanup-interval:PT1H}")
    @Transactional
    public void cleanupOrphans() {
        Date cutoff = Date.from(Instant.now().minusSeconds(ORPHAN_TTL_HOURS * 3600));
        List<NoticeImage> orphans = imageRepository.listOrphansBefore(cutoff);
        for (NoticeImage orphan : orphans) {
            try {
                // 先删行（带 notice_id IS NULL 的 CAS）、提交后再删对象（#511）：反过来或无条件删行，
                // 会与并发 rebind 竞态——刚被绑回公告的图片对象被删了但行还在，页面上永久裂图。
                int removed = imageRepository.deleteOrphan(orphan.getId());
                if (removed == 0) {
                    continue;
                }
                deleteObjectAfterCommit(orphan.getObjectKey());
            } catch (RuntimeException exception) {
                log.warn("Unable to collect orphan notice image id={}", orphan.getId());
            }
        }
    }

    private void deleteObjectAfterCommit(String objectKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteObjectQuietly(objectKey);
                }
            });
            return;
        }
        deleteObjectQuietly(objectKey);
    }

    private void deleteObjectQuietly(String objectKey) {
        try {
            imageStore.delete(objectKey);
        } catch (RuntimeException exception) {
            log.warn("Unable to delete notice image object after commit");
        }
    }

    private String imageUrl(Long imageId) {
        return "/admin/notices/images/" + imageId;
    }
}
