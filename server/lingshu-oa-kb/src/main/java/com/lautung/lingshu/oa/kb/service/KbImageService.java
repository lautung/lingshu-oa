package com.lautung.lingshu.oa.kb.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.image.KbImageContent;
import com.lautung.lingshu.oa.kb.image.KbImageStore;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbImageRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.service.impl.KbPermissionService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.kb.version.repository.KbDocVersionRepository;
import com.lautung.lingshu.oa.kb.version.repository.KbDocRestoreDraftRepository;
import com.lautung.lingshu.oa.kb.version.service.KbDocVersionDigest;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import com.lautung.lingshu.oa.model.kb.KbImage;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.storage.image.ImageContentTypes;
import com.lautung.lingshu.oa.vo.kb.KbImageVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 知识库正文内嵌图片的生命周期（#394，ADR 0081）：
 * <ul>
 *   <li>上传：校验空间/文档可写权（或新建草稿意图），复用 {@link ImageContentTypes} 魔数校验（≤5MB、禁 SVG），
 *       存私有桶 {@code kb/images/} 前缀，{@code doc_id} 初始为 {@code NULL}。</li>
 *   <li>读取：上传人本人（未绑定草稿预览）或对所绑未删文档有读权（含草稿隔离）；图片虽绑定在文档上但
 *       <b>不被当前正文引用</b>（只剩历史版本引用）时属历史内容，另要求有效角色 ≥ EDIT（#649，D17）。</li>
 *   <li>绑定：仅允许绑定 {@code doc_id IS NULL && uploader_id == currentUser} 或已绑定本 {@code doc_id} 的图片。</li>
 *   <li>解绑（#648，ADR 0110 修订 ADR 0081「移除即解绑」）：当前正文不再引用 <b>且</b> 没有任何版本快照引用
 *       （T10 再加「没有恢复草稿引用」）的图片才解绑；被历史版本引用的图保持 {@code doc_id}，
 *       {@code read} 的文档读权鉴权照旧成立，历史版本里的 {@code <img>} 不裂。</li>
 *   <li>清理：{@code @Scheduled} 每小时清理超过 24 小时未绑定孤儿；删文档时 {@code afterCommit} 清理
 *       （删文档 = 全部版本不可见 = 可清对象，语义不变）。</li>
 * </ul>
 *
 * <p>持久化经 Repository（#454，ADR 0086），S3 对象逻辑保持不动。
 */
@Service
public class KbImageService {

    private static final Logger log = LoggerFactory.getLogger(KbImageService.class);
    private static final String OBJECT_PREFIX = "kb/images/";
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final long ORPHAN_TTL_HOURS = 24L;
    private static final Set<String> ALLOWED_TYPES = Set.of(
            ImageContentTypes.JPEG,
            ImageContentTypes.PNG,
            ImageContentTypes.GIF,
            ImageContentTypes.WEBP);

    private final KbImageRepository imageRepository;
    private final KbDocRepository docRepository;
    private final KbSpaceRepository spaceRepository;
    private final KbPermissionService permissionService;
    private final KbImageStore imageStore;
    private final KbDocVersionRepository versionRepository;
    private final KbDocRestoreDraftRepository drafts;
    private final KbContentSanitizer contentSanitizer;

    public KbImageService(KbImageRepository imageRepository,
                          KbDocRepository docRepository,
                          KbSpaceRepository spaceRepository,
                          KbPermissionService permissionService,
                          KbImageStore imageStore,
                          KbDocVersionRepository versionRepository,
                          KbDocRestoreDraftRepository drafts,
                          KbContentSanitizer contentSanitizer) {
        this.imageRepository = imageRepository;
        this.docRepository = docRepository;
        this.spaceRepository = spaceRepository;
        this.permissionService = permissionService;
        this.imageStore = imageStore;
        this.versionRepository = versionRepository;
        this.drafts = drafts;
        this.contentSanitizer = contentSanitizer;
    }

    @Transactional
    public KbImageVo upload(Long userId, MultipartFile file, Long spaceId, Long docId) {
        requireWriteIntentIfScoped(userId, spaceId, docId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(201, "图片不能为空");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(201, "图片超过 5 MB 限制");
        }
        String declared = ImageContentTypes.normalize(file.getContentType());
        if (declared == null || !ALLOWED_TYPES.contains(declared)) {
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
        if (content.length > MAX_BYTES) {
            throw new BusinessException(201, "图片超过 5 MB 限制");
        }
        String detected = ImageContentTypes.detect(content);
        if (detected == null || !ALLOWED_TYPES.contains(detected)) {
            throw new BusinessException(201, "图片类型不支持");
        }
        if (!detected.equals(declared)) {
            throw new BusinessException(201, "图片内容与类型不一致");
        }

        String objectKey = OBJECT_PREFIX + UUID.randomUUID();
        imageStore.put(objectKey, content, detected);
        KbImage image = new KbImage();
        image.setDocId(null);
        image.setUploaderId(userId);
        image.setObjectKey(objectKey);
        image.setContentType(detected);
        image.setSize((long) content.length);
        try {
            imageRepository.save(image);
        } catch (RuntimeException exception) {
            deleteObjectQuietly(objectKey);
            throw exception;
        }
        return new KbImageVo(image.getId(), imageUrl(image.getId()));
    }

    public KbImageContent read(Long userId, Long imageId) {
        KbImage image = imageId == null ? null : imageRepository.getById(imageId);
        if (image == null) {
            throw new BusinessException(201, "图片不存在");
        }
        if (image.getDocId() == null) {
            if (!Objects.equals(image.getUploaderId(), userId)) {
                throw new BusinessException(205, "没有操作权限");
            }
        } else {
            KbDoc doc = docRepository.getById(image.getDocId());
            if (doc == null || !KbNodeType.DOC.name().equals(doc.getNodeType())) {
                throw new BusinessException(205, "没有操作权限");
            }
            KbSpace space = spaceRepository.getById(doc.getSpaceId());
            if (space == null) {
                throw new BusinessException(205, "没有操作权限");
            }
            Long deptId = permissionService.resolveUserDeptId(userId);
            KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
            KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
            if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
                throw new BusinessException(205, "没有操作权限");
            }
            // 历史图片直链规则（#649，D17）：图片「绑过就不解绑」，被历史版本引用但当前正文不再引用的
            // 图片仍挂在文档上——它属历史内容，文档可读之外还要求有效角色 ≥ EDIT。只读用户只能拿到
            // 当前正文引用的图片；归档空间有效角色降级为 READ，自然被拒。
            if (!currentContentImageIds(doc).contains(imageId)
                    && !hasEditRole(space, rawSpaceRole, docMemberRole)) {
                throw new BusinessException(205, "没有操作权限");
            }
        }
        if (image.getContentType() == null || !ALLOWED_TYPES.contains(image.getContentType())) {
            throw new BusinessException(201, "图片类型不支持");
        }
        byte[] content;
        try {
            content = imageStore.get(image.getObjectKey());
        } catch (RuntimeException exception) {
            log.warn("Unable to read kb image object id={}", image.getId());
            content = null;
        }
        if (content == null || content.length == 0) {
            throw new BusinessException(201, "图片不存在");
        }
        return new KbImageContent(content, image.getContentType());
    }

    @Transactional
    public void rebind(Long userId, Long docId, Set<Long> desiredImageIds) {
        Set<Long> desired = desiredImageIds == null ? Set.of() : new HashSet<>(desiredImageIds);
        desired.remove(null);

        // 先校验、再动手（ADR 0033 校验先于写）：原来边解绑边校验，目标图片不合法时
        // 已经把本文档原有图片全部解绑，异常回滚前页面看到的是「图片全没了」。
        List<Long> toBind = new ArrayList<>();
        for (Long imageId : desired) {
            KbImage image = imageRepository.getById(imageId);
            if (image == null) {
                throw new BusinessException(201, "知识库图片不存在");
            }
            if (Objects.equals(image.getDocId(), docId)) {
                continue;
            }
            if (image.getDocId() != null) {
                throw new BusinessException(201, "知识库图片已被其他文档使用");
            }
            if (!Objects.equals(image.getUploaderId(), userId)) {
                throw new BusinessException(201, "知识库图片不存在");
            }
            toBind.add(imageId);
        }

        List<KbImage> bound = imageRepository.listByDocId(docId);
        // 被任一版本快照引用的图片「绑过就不解绑」（#648，ADR 0110）：当前版本移除图片时保留历史引用，
        // 所有有效引用（当前正文 + 全部版本）都消失后才允许解绑进孤儿清理。
        Set<Long> referencedByVersions = imageIdsReferencedByVersions(docId);
        for (KbImage image : bound) {
            if (!desired.contains(image.getId()) && !referencedByVersions.contains(image.getId())) {
                imageRepository.unbindFromDoc(image.getId());
            }
        }
        for (Long imageId : toBind) {
            bind(imageId, docId);
        }
    }

    private Set<Long> imageIdsReferencedByVersions(Long docId) {
        Set<Long> ids = new HashSet<>();
        var draft = drafts.getById(docId);
        if (draft != null) {
            ids.addAll(KbDocVersionDigest.parseIds(draft.getImageIds()));
        }
        for (KbDocVersion version : versionRepository.listByDocIdOrderByVersionNoDesc(docId)) {
            ids.addAll(KbDocVersionDigest.parseIds(version.getImageIds()));
        }
        return ids;
    }

    @Transactional
    public void deleteForDoc(Long docId) {
        List<KbImage> images = imageRepository.listByDocId(docId);
        for (KbImage image : images) {
            imageRepository.removeById(image.getId());
            deleteObjectAfterCommit(image.getObjectKey());
        }
    }

    @Scheduled(
            fixedDelayString = "${lingshu.oa.kb.cleanup-interval:PT1H}",
            initialDelayString = "${lingshu.oa.kb.cleanup-interval:PT1H}")
    @Transactional
    public void cleanupOrphans() {
        Date cutoff = Date.from(Instant.now().minusSeconds(ORPHAN_TTL_HOURS * 3600));
        List<KbImage> orphans = imageRepository.listOrphansBefore(cutoff);
        for (KbImage orphan : orphans) {
            try {
                // 先删行、后删对象，且删行必须带 `doc_id IS NULL`：反过来（或无条件删行）
                // 会与并发 rebind 竞态——刚被绑回某文档的图片，对象被删了但行还在，页面上永久裂图。
                // 行没删掉说明它已被别人绑定，对象必须保留。
                int removed = imageRepository.deleteOrphan(orphan.getId());
                if (removed == 0) {
                    continue;
                }
                deleteObjectAfterCommit(orphan.getObjectKey());
            } catch (RuntimeException exception) {
                log.warn("Unable to collect orphan kb image id={}", orphan.getId());
            }
        }
    }

    /** 文档当前正文（`kb_doc.content`）引用的图片 id；只经 {@link KbContentSanitizer#imageIds} 抽取，不复制正则。 */
    private Set<Long> currentContentImageIds(KbDoc doc) {
        return doc == null ? Set.of() : contentSanitizer.imageIds(doc.getContent());
    }

    /** 有效角色 ≥ EDIT：与版本读面、历史附件端口同一口径（归档降级后为 READ，不满足）。 */
    private boolean hasEditRole(KbSpace space, KbRole rawSpaceRole, KbRole docMemberRole) {
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        return effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT);
    }

    private void requireWriteIntentIfScoped(Long userId, Long spaceId, Long docId) {        if (docId == null && spaceId == null) {
            // 两者都没有就没有任何可判定的写意（#398）：原先直接 return，等于允许任何登录用户
            // 往私有桶写对象——图片行没有任何空间/文档归属，日后也无从判定读权。
            throw new BusinessException(201, "上传知识库图片必须指定空间或文档");
        }
        if (docId != null) {
            KbDoc doc = docRepository.getById(docId);
            if (doc == null || !KbNodeType.DOC.name().equals(doc.getNodeType())) {
                throw new BusinessException(201, "知识文档不存在");
            }
            KbSpace space = spaceRepository.getById(doc.getSpaceId());
            if (space == null) {
                throw new BusinessException(201, "知识空间不存在");
            }
            if (permissionService.isArchived(space)) {
                throw new BusinessException(201, "知识空间已归档，不可编辑");
            }
            Long deptId = permissionService.resolveUserDeptId(userId);
            KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
            KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
            KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
            if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)
                    || effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
                throw new BusinessException(205, "没有操作权限");
            }
            return;
        }
        if (spaceId != null) {
            KbSpace space = spaceRepository.getById(spaceId);
            if (space == null) {
                throw new BusinessException(201, "知识空间不存在");
            }
            if (permissionService.isArchived(space)) {
                throw new BusinessException(201, "知识空间已归档，不可编辑");
            }
            Long deptId = permissionService.resolveUserDeptId(userId);
            KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
            if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
                throw new BusinessException(205, "没有操作权限");
            }
        }
    }

    private void bind(Long imageId, Long docId) {
        // 带 `doc_id IS NULL` 的 CAS：并发 rebind/清理同时抢同一张图时，只有一方能绑成功，
        // 另一方拿到 0 行必须失败，否则两张文档会互相覆盖对方的图片归属。
        if (imageRepository.bindToDoc(imageId, docId) == 0) {
            throw new BusinessException(201, "知识库图片已被其他文档使用");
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
            log.warn("Unable to delete kb image object");
        }
    }

    public static String imageUrl(Long imageId) {
        return "/admin/kb/images/" + imageId;
    }
}
