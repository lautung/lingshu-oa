package com.lautung.lingshu.oa.process.attachment;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.model.process.Process;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.membership.ApprovalMembership;
import com.lautung.lingshu.oa.process.membership.ApprovalMembershipResolver;
import com.lautung.lingshu.oa.process.repository.AttachmentRepository;
import com.lautung.lingshu.oa.process.repository.OaProcessRepository;
import com.lautung.lingshu.oa.storage.StorageS3Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);
    private static final Pattern CONTENT_TYPE = Pattern.compile("^[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+$");

    private final AttachmentRepository attachmentRepository;
    private final OaProcessRepository processRepository;
    private final AttachmentObjectStore objectStore;
    private final StorageS3Properties properties;
    private final ApprovalMembershipResolver membershipResolver;
    private final BusinessAttachmentAccessRegistry businessAccessRegistry;

    public AttachmentService(
            AttachmentRepository attachmentRepository,
            OaProcessRepository processRepository,
            AttachmentObjectStore objectStore,
            StorageS3Properties properties,
            ApprovalMembershipResolver membershipResolver,
            BusinessAttachmentAccessRegistry businessAccessRegistry) {
        this.attachmentRepository = attachmentRepository;
        this.processRepository = processRepository;
        this.objectStore = objectStore;
        this.properties = properties;
        this.membershipResolver = membershipResolver;
        this.businessAccessRegistry = businessAccessRegistry;
    }

    @Transactional
    public AttachmentUploadGrant createUpload(SysUser user, AttachmentUploadRequest request) {
        validateRequest(request);
        if (properties.getMaxFileSizeBytes() > 0 && request.getSizeBytes() > properties.getMaxFileSizeBytes()) {
            throw new BusinessException(201, "附件超过大小限制");
        }

        String draftId = null;
        Process process = null;
        String businessType = null;
        Long businessId = null;
        if (request.getBusinessType() != null || request.getBusinessId() != null) {
            requireBusinessAttachmentShape(request);
            businessType = request.getBusinessType().trim();
            businessId = request.getBusinessId();
            if (request.getProcessId() != null || StringUtils.hasText(request.getDraftId())) {
                throw new BusinessException(201, "业务附件不能同时绑定审批或草稿");
            }
            requireBusinessUploadAllowed(user, businessType, businessId);
            requireWithinBusinessAttachmentLimit(businessType, businessId, false);
        } else if (request.getProcessId() == null) {
            draftId = validDraftId(request.getDraftId());
        } else {
            process = processRepository.getById(request.getProcessId());
            if (!membershipResolver.resolve(user, process).canUpload()) {
                throw denied();
            }
        }

        String storageId = UUID.randomUUID().toString();
        Attachment attachment = new Attachment();
        attachment.setOwnerUserId(user.getId());
        attachment.setProcessId(process == null ? null : process.getId());
        attachment.setBusinessType(businessType);
        attachment.setBusinessId(businessId);
        attachment.setDraftId(draftId);
        attachment.setStorageId(storageId);
        attachment.setObjectKey(pendingKey(storageId));
        attachment.setFileName(safeFileName(request.getFileName()));
        attachment.setContentType(request.getContentType());
        attachment.setSizeBytes(request.getSizeBytes());
        attachment.setStatus(Attachment.UPLOADING);
        Date expiresAt = Date.from(Instant.now().plus(properties.getUploadUrlTtl()));
        attachment.setUploadExpiresAt(expiresAt);
        attachmentRepository.save(attachment);

        String uploadUrl = objectStore.presignUpload(
                attachment.getObjectKey(), attachment.getContentType(), properties.getUploadUrlTtl());
        return new AttachmentUploadGrant(
                attachment.getId(), uploadUrl, Map.of("Content-Type", attachment.getContentType()), expiresAt);
    }

    @Transactional
    public AttachmentView completeUpload(SysUser user, Long attachmentId) {
        Attachment attachment = attachmentRepository.getById(attachmentId);
        requireUploadingByOwner(user, attachment);
        if (attachment.getUploadExpiresAt() != null && attachment.getUploadExpiresAt().before(new Date())) {
            throw new BusinessException(201, "附件上传凭证已过期，请重新选择文件");
        }
        if (attachment.getProcessId() != null) {
            Process process = processRepository.getById(attachment.getProcessId());
            if (!membershipResolver.resolve(user, process).canUpload()) {
                throw denied();
            }
        } else if (attachment.getBusinessType() != null) {
            requireBusinessUploadAllowed(user, attachment.getBusinessType(), attachment.getBusinessId());
            attachment = attachmentRepository.getByIdForUpdate(attachmentId);
            requireUploadingByOwner(user, attachment);
            requireWithinBusinessAttachmentLimit(attachment.getBusinessType(), attachment.getBusinessId(), true);
        }

        AttachmentObjectStore.StoredObject uploaded = objectStore.head(attachment.getObjectKey());
        if (uploaded.sizeBytes() != attachment.getSizeBytes()
                || !attachment.getContentType().equalsIgnoreCase(uploaded.contentType())) {
            throw new BusinessException(201, "附件内容与登记信息不一致");
        }

        if (attachment.getProcessId() == null && attachment.getBusinessType() == null) {
            attachment.setStatus(Attachment.PENDING);
        } else {
            // 审批附件与业务附件都在确认后转永久对象并直接 ATTACHED：业务附件不进 pending 的
            // 24 小时清理（ADR 0072）。
            String temporaryKey = attachment.getObjectKey();
            String permanentKey = permanentKey(attachment.getStorageId());
            // 与 bindDraft 同口径：事务回滚时删除已复制出的永久对象，临时对象保留供重试。
            deleteBoundCopyOnRollback(permanentKey);
            objectStore.copy(temporaryKey, permanentKey);
            attachment.setObjectKey(permanentKey);
            attachment.setTemporaryObjectKey(temporaryKey);
            attachment.setStatus(Attachment.ATTACHED);
            deleteAfterCommit(temporaryKey);
        }
        attachmentRepository.updateById(attachment);
        return AttachmentView.from(attachment);
    }

    @Transactional
    public void bindDraft(SysUser user, String draftId, List<Long> attachmentIds, Long processId) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        String validatedDraftId = validDraftId(draftId);
        Set<Long> requestedIds = new HashSet<>(attachmentIds);
        if (requestedIds.size() != attachmentIds.size() || requestedIds.contains(null)) {
            throw new BusinessException(201, "附件列表无效");
        }

        List<Attachment> pending = attachmentRepository.listPendingForBindingForUpdate(
                user.getId(), validatedDraftId,
                Date.from(Instant.now().minus(properties.getPendingTtl())), requestedIds);
        if (pending.size() != requestedIds.size()) {
            throw new BusinessException(201, "所选附件不存在、尚未上传完成或已被绑定");
        }
        for (Attachment attachment : pending) {
            String temporaryKey = pendingKey(attachment.getStorageId());
            String permanentKey = permanentKey(attachment.getStorageId());
            deleteBoundCopyOnRollback(permanentKey);
            objectStore.copy(temporaryKey, permanentKey);
            attachment.setObjectKey(permanentKey);
            attachment.setTemporaryObjectKey(temporaryKey);
            attachment.setProcessId(processId);
            attachment.setDraftId(null);
            attachment.setStatus(Attachment.ATTACHED);
            attachmentRepository.updateById(attachment);
            deleteAfterCommit(temporaryKey);
        }
    }

    public List<AttachmentView> listDraft(SysUser user, String draftId) {
        String validatedDraftId = validDraftId(draftId);
        Date createdAfter = Date.from(Instant.now().minus(properties.getPendingTtl()));
        return attachmentRepository.listPendingDraft(user.getId(), validatedDraftId, createdAfter)
                .stream().map(AttachmentView::from).toList();
    }

    public ProcessAttachmentList listForProcess(SysUser user, Long processId) {
        Process process = processRepository.getById(processId);
        ApprovalMembership membership = membershipResolver.resolve(user, process);
        if (!membership.canRead()) {
            throw denied();
        }
        return new ProcessAttachmentList(
                attachmentRepository.listAttachedByProcessId(processId).stream()
                        .map(AttachmentView::from).toList(),
                membership.canUpload());
    }

    @Transactional
    public void deletePending(SysUser user, Long attachmentId) {
        Attachment attachment = attachmentRepository.getById(attachmentId);
        if (attachment == null || !user.getId().equals(attachment.getOwnerUserId())
                || attachment.getProcessId() != null
                || !(Attachment.PENDING.equals(attachment.getStatus())
                || Attachment.UPLOADING.equals(attachment.getStatus()))) {
            throw denied();
        }
        attachment.setStatus(Attachment.DELETED);
        attachmentRepository.updateById(attachment);
        deleteAfterCommit(pendingKey(attachment.getStorageId()));
        deleteAfterCommit(permanentKey(attachment.getStorageId()));
    }

    public AttachmentDownloadGrant createDownloadGrant(
            SysUser user, Long processId, Long attachmentId) {
        Attachment attachment = attachmentRepository.getById(attachmentId);
        if (attachment == null || !processId.equals(attachment.getProcessId())
                || !Attachment.ATTACHED.equals(attachment.getStatus())) {
            throw denied();
        }
        Process process = processRepository.getById(processId);
        if (!membershipResolver.resolve(user, process).canRead()) {
            throw denied();
        }
        Date expiresAt = Date.from(Instant.now().plus(properties.getDownloadUrlTtl()));
        String url = objectStore.presignDownload(
                attachment.getObjectKey(), attachment.getFileName(), properties.getDownloadUrlTtl());
        return new AttachmentDownloadGrant(url, expiresAt);
    }

    // ---------------------------------------------------------------------
    // 业务附件分支（#383，ADR 0072）：按 business_type + business_id 读写，权限由业务域端口回答。
    // ---------------------------------------------------------------------

    /** 列出某业务行上已确认的附件；读写判定都由业务域端口回答，不可见一律 205。 */
    public List<AttachmentView> listForBusiness(SysUser user, String businessType, Long businessId) {
        requireBusinessReadAllowed(user, businessType, businessId);
        return listAttachedBusinessViews(businessType, businessId);
    }

    /** 业务域内部读取已确认附件（调用方已完成权限校验，不依赖 {@code SysUser}）。 */
    public List<AttachmentView> listAttachedBusinessViews(String businessType, Long businessId) {
        if (!StringUtils.hasText(businessType) || businessId == null) {
            return List.of();
        }
        return attachmentRepository.listAttachedByBusiness(businessType.trim(), businessId)
                .stream().map(AttachmentView::from).toList();
    }

    /**
     * 业务域内部读取已确认附件及其对象键（#649，ADR 0110）：供「跨版本复用文件」的业务键判定同一文件
     * （如知识文档版本附件按 {@code objectKey} 比较）。{@link AttachmentView} 刻意不带对象键，
     * 这里是只读投影，不另复制一份 Mapper；调用方已完成权限校验。
     */
    public List<AttachmentObjectRef> listAttachedBusinessObjectRefs(String businessType, Long businessId) {
        if (!StringUtils.hasText(businessType) || businessId == null) {
            return List.of();
        }
        return attachmentRepository.listAttachedByBusiness(businessType.trim(), businessId).stream()
                .map(AttachmentObjectRef::from)
                .toList();
    }

    /**
     * 业务域内部批量读取多行已确认附件（#504，低 228-1）：一次查询按 business_id 分组返回，
     * 空集合短回路不查库；组内保持按附件 id 升序。
     */
    public Map<Long, List<AttachmentView>> listAttachedBusinessViews(
            String businessType, Collection<Long> businessIds) {
        if (!StringUtils.hasText(businessType) || businessIds == null || businessIds.isEmpty()) {
            return Map.of();
        }
        List<Attachment> rows = attachmentRepository.listAttachedByBusinesses(
                businessType.trim(), businessIds);
        Map<Long, List<AttachmentView>> grouped = new LinkedHashMap<>();
        for (Attachment row : rows) {
            grouped.computeIfAbsent(row.getBusinessId(), key -> new ArrayList<>())
                    .add(AttachmentView.from(row));
        }
        return grouped;
    }

    /** 业务附件下载凭证：先校验业务读权，再按行确认归属，不靠 ID 绕过。 */
    public AttachmentDownloadGrant createBusinessDownloadGrant(
            SysUser user, String businessType, Long businessId, Long attachmentId) {
        requireBusinessReadAllowed(user, businessType, businessId);
        Attachment attachment = attachmentRepository.getById(attachmentId);
        if (attachment == null
                || !Attachment.ATTACHED.equals(attachment.getStatus())
                || !businessType.trim().equals(attachment.getBusinessType())
                || !businessId.equals(attachment.getBusinessId())) {
            throw denied();
        }
        Date expiresAt = Date.from(Instant.now().plus(properties.getDownloadUrlTtl()));
        String url = objectStore.presignDownload(
                attachment.getObjectKey(), attachment.getFileName(), properties.getDownloadUrlTtl());
        return new AttachmentDownloadGrant(url, expiresAt);
    }

    /**
     * 移除业务附件（软删元数据）：业务侧先校验可写，再把行置 {@code DELETED}；对象在同一
     * 事务的 {@code afterCommit} 里按引用计数物理删——只有当没有任何未删附件行再引用这个
     * {@code object_key} 时才删 S3 对象（ADR 0072）。
     */
    @Transactional
    public void removeBusinessAttachment(
            SysUser user, String businessType, Long businessId, Long attachmentId) {
        requireBusinessUploadAllowed(user, businessType, businessId);
        Attachment attachment = attachmentRepository.getById(attachmentId);
        if (attachment == null
                || Attachment.DELETED.equals(attachment.getStatus())
                || !businessType.trim().equals(attachment.getBusinessType())
                || !businessId.equals(attachment.getBusinessId())) {
            throw denied();
        }
        attachment.setStatus(Attachment.DELETED);
        attachmentRepository.updateById(attachment);
        deleteBusinessObjectAfterCommit(attachment.getObjectKey());
    }

    /**
     * 业务单元内部软删（删发票、删草稿单据时由业务域调用，不再重复权限判定）：把某业务行上
     * 的附件全部置 {@code DELETED}，并登记提交后按引用计数清理对象。返回被软删的行数。
     */
    @Transactional
    public int softDeleteBusinessAttachments(String businessType, Long businessId) {
        if (!StringUtils.hasText(businessType) || businessId == null) {
            return 0;
        }
        return softDeleteRows(attachmentRepository.listNotDeletedByBusiness(businessType, businessId));
    }

    @Transactional
    public void clearAttachedBusinessFiles(String businessType, Long businessId) {
        softDeleteRows(attachmentRepository.listAttachedByBusiness(businessType, businessId));
    }

    private int softDeleteRows(List<Attachment> rows) {
        for (Attachment attachment : rows) {
            attachment.setStatus(Attachment.DELETED);
            attachmentRepository.updateById(attachment);
            deleteBusinessObjectAfterCommit(attachment.getObjectKey());
        }
        return rows.size();
    }

    /**
     * 业务审批快照复制（ADR 0072）：把业务附件原行复制成审批拥有的新行——新 {@code storage_id}、
     * 新永久 {@code object_key}、{@code process_id} 指向新审批、业务键留空；对象也复制为独立
     * 对象，不与业务附件共享 {@code object_key}。在同一事务内由发起流程调用（{@code oa_process}
     * 落库之后、引擎启动之前），业务附件行原样保留。
     */
    @Transactional
    public void copyBusinessAttachmentsToProcess(
            String businessType, Long businessId, Long processId, Long ownerUserId,
            List<Long> attachmentIds) {
        if (!StringUtils.hasText(businessType) || businessId == null || processId == null
                || attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        List<Attachment> sources = attachmentRepository.listAttachedByBusinessAndIds(
                businessType, businessId, attachmentIds);
        if (sources.size() != new HashSet<>(attachmentIds).size()) {
            throw new BusinessException(201, "待快照的业务附件不存在或尚未完成上传");
        }
        for (Attachment source : sources) {
            String storageId = UUID.randomUUID().toString();
            String targetKey = permanentKey(storageId);
            deleteBoundCopyOnRollback(targetKey);
            objectStore.copy(source.getObjectKey(), targetKey);

            Attachment snapshot = new Attachment();
            snapshot.setOwnerUserId(ownerUserId != null ? ownerUserId : source.getOwnerUserId());
            snapshot.setProcessId(processId);
            snapshot.setStorageId(storageId);
            snapshot.setObjectKey(targetKey);
            snapshot.setFileName(source.getFileName());
            snapshot.setContentType(source.getContentType());
            snapshot.setSizeBytes(source.getSizeBytes());
            snapshot.setStatus(Attachment.ATTACHED);
            attachmentRepository.save(snapshot);
        }
    }

    /**
     * 同一对象在两条业务行之间共享引用（#648，ADR 0110「版本持有自己的行」）：把源业务行上已确认的
     * 附件各复制成目标业务键的新行——新 {@code storage_id}（唯一键要求）、<b>同一</b> {@code object_key}、
     * 直接 {@code ATTACHED}，<b>不复制对象</b>。这样 {@code deleteIfUnreferenced} 的引用计数天然认
     * 目标行：源行软删后对象仍被目标行引用而保留，所有引用都软删后才物理删。
     *
     * <p>与 {@link #copyBusinessAttachmentsToProcess} 的区别：那边是审批快照要独立对象，这边是版本
     * 快照跨版本复用同一文件。在同一事务内由业务域调用，源行原样保留。返回复制出的附件行 id。
     */
    @Transactional
    public List<Long> copyBusinessAttachmentsSharingObject(String sourceType, Long sourceId,
                                                           String targetType, Long targetId) {
        if (!StringUtils.hasText(sourceType) || sourceId == null
                || !StringUtils.hasText(targetType) || targetId == null) {
            return List.of();
        }
        List<Attachment> sources = attachmentRepository.listAttachedByBusiness(sourceType, sourceId);
        List<Long> copiedIds = new ArrayList<>(sources.size());
        for (Attachment source : sources) {
            Attachment copy = new Attachment();
            copy.setOwnerUserId(source.getOwnerUserId());
            copy.setStorageId(UUID.randomUUID().toString());
            copy.setObjectKey(source.getObjectKey());
            copy.setFileName(source.getFileName());
            copy.setContentType(source.getContentType());
            copy.setSizeBytes(source.getSizeBytes());
            copy.setStatus(Attachment.ATTACHED);
            copy.setBusinessType(targetType);
            copy.setBusinessId(targetId);
            attachmentRepository.save(copy);
            copiedIds.add(copy.getId());
        }
        return copiedIds;
    }

    private void requireBusinessAttachmentShape(AttachmentUploadRequest request) {
        if (!StringUtils.hasText(request.getBusinessType()) || request.getBusinessId() == null) {
            throw new BusinessException(201, "业务附件必须同时给出业务类型与业务标识");
        }
    }

    private void requireBusinessUploadAllowed(SysUser user, String businessType, Long businessId) {
        BusinessAttachmentAccessPort port = businessAccessRegistry.get(businessType);
        if (port == null) {
            throw denied();
        }
        port.lockForWrite(businessId);
        if (!port.canUpload(user, businessId)) {
            throw denied();
        }
    }

    private void requireUploadingByOwner(SysUser user, Attachment attachment) {
        if (attachment == null || !user.getId().equals(attachment.getOwnerUserId())
                || !Attachment.UPLOADING.equals(attachment.getStatus())) {
            throw denied();
        }
    }

    private void requireBusinessReadAllowed(SysUser user, String businessType, Long businessId) {
        BusinessAttachmentAccessPort port = businessAccessRegistry.get(businessType);
        if (port == null || !port.canDownload(user, businessId)) {
            throw denied();
        }
    }

    private void requireWithinBusinessAttachmentLimit(
            String businessType, Long businessId, boolean completingOnlyAttached) {
        BusinessAttachmentAccessPort port = businessAccessRegistry.get(businessType);
        if (port == null || port.maxAttachmentsPerBusiness() <= 0) {
            return;
        }
        long count = completingOnlyAttached
                ? attachmentRepository.countAttachedByBusiness(businessType, businessId)
                : attachmentRepository.countNotDeletedByBusiness(businessType, businessId);
        if (count >= port.maxAttachmentsPerBusiness()) {
            throw new BusinessException(201,
                    port.attachmentSubject() + "附件数量不能超过 " + port.maxAttachmentsPerBusiness() + " 个");
        }
    }

    /**
     * 业务对象按引用计数物理删（ADR 0072）：只在没有任何未删附件行再用同一 {@code object_key}
     * 时删。登记在事务提交后执行，回滚时不动对象；提交前的软删已经离开 {@code ATTACHED}，
     * 计数只数未删行。
     */
    private void deleteBusinessObjectAfterCommit(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteIfUnreferenced(objectKey);
                }
            });
            return;
        }
        deleteIfUnreferenced(objectKey);
    }

    private void deleteIfUnreferenced(String objectKey) {
        long remaining = attachmentRepository.countNotDeletedByObjectKey(objectKey);
        if (remaining > 0) {
            return;
        }
        try {
            objectStore.delete(objectKey);
        } catch (RuntimeException exception) {
            log.warn("Unable to delete unreferenced business attachment object");
        }
    }

    @Scheduled(
            fixedDelayString = "${lingshu.oa.attachments.cleanup-interval:PT1H}",
            initialDelayString = "${lingshu.oa.attachments.cleanup-interval:PT1H}")
    @Transactional
    public void cleanupExpiredPending() {
        Date cutoff = Date.from(Instant.now().minus(properties.getPendingTtl()));
        for (Attachment attachment : attachmentRepository.listExpiredPending(cutoff)) {
            try {
                objectStore.delete(pendingKey(attachment.getStorageId()));
                // 永久对象不能无条件删：审批快照会与业务附件共享 object_key（ADR 0011/0072），
                // 另一行仍在引用时删掉对象就是「元数据还在、文件已失效」。走引用计数。
                String permanentKey = permanentKey(attachment.getStorageId());
                attachmentRepository.removeById(attachment.getId());
                deleteBusinessObjectAfterCommit(permanentKey);
            } catch (RuntimeException exception) {
                log.warn("Unable to collect expired pending attachment metadata id={}", attachment.getId());
            }
        }

        for (Attachment attachment
                : attachmentRepository.listAttachedWithExpiredTemporaryKey(new Date())) {
            try {
                objectStore.delete(attachment.getTemporaryObjectKey());
                attachmentRepository.clearTemporaryObjectKey(attachment.getId());
            } catch (RuntimeException exception) {
                log.warn("Unable to collect temporary object for attached metadata id={}", attachment.getId());
            }
        }
    }

    private void validateRequest(AttachmentUploadRequest request) {
        if (request == null || request.getFileName() == null || request.getSizeBytes() == null) {
            throw new BusinessException(201, "附件信息无效");
        }
        String contentType = StringUtils.hasText(request.getContentType())
                ? request.getContentType().trim()
                : "application/octet-stream";
        if (contentType.length() > 255 || !CONTENT_TYPE.matcher(contentType).matches()) {
            throw new BusinessException(201, "附件类型无效");
        }
        request.setContentType(contentType);
    }

    private String validDraftId(String draftId) {
        try {
            return UUID.fromString(draftId).toString();
        } catch (RuntimeException exception) {
            throw new BusinessException(201, "附件草稿无效");
        }
    }

    private String safeFileName(String fileName) {
        String normalized = fileName.replace('\\', '/');
        int lastSeparator = normalized.lastIndexOf('/');
        String baseName = normalized.substring(lastSeparator + 1);
        String cleaned = baseName.replaceAll("[\\p{Cntrl}]", "_").trim();
        if (!StringUtils.hasText(cleaned)) {
            throw new BusinessException(201, "附件文件名无效");
        }
        return cleaned.length() <= 255 ? cleaned : cleaned.substring(cleaned.length() - 255);
    }

    private String pendingKey(String storageId) {
        return "pending/" + storageId;
    }

    private String permanentKey(String storageId) {
        return "attachments/" + storageId;
    }

    private void deleteAfterCommit(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        objectStore.delete(key);
                    } catch (RuntimeException exception) {
                        log.warn("Unable to delete temporary attachment object after commit");
                    }
                }
            });
            return;
        }
        try {
            objectStore.delete(key);
        } catch (RuntimeException exception) {
            log.warn("Unable to delete temporary attachment object");
        }
    }

    /**
     * The permanent copy is the only object created by binding. On rollback the pending/temporary
     * object must survive so the same attachment can be retried; the copied permanent object must not.
     */
    private void deleteBoundCopyOnRollback(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    objectStore.delete(key);
                } catch (RuntimeException exception) {
                    log.warn("Unable to delete bound attachment object after rollback key={}", key);
                }
            }
        });
    }

    private BusinessException denied() {
        return new BusinessException(205, "没有操作权限");
    }
}
