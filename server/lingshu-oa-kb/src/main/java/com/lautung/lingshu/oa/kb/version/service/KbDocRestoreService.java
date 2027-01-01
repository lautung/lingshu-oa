package com.lautung.lingshu.oa.kb.version.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.AttachmentObjectRef;
import com.lautung.lingshu.oa.kb.version.repository.KbDocRestoreDraftRepository;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocRestoreDraft;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocAttachmentVo;
import com.lautung.lingshu.oa.vo.kb.KbDocFileDiffVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Function;

@Service
public class KbDocRestoreService {
    private final KbDocVersionService versions;
    private final KbDocRestoreDraftRepository drafts;
    private final KbSpaceRepository spaces;
    private final TransactionTemplate transactions;
    private final KbDocRepository docs;
    private final KbImageService images;
    private final KbContentSanitizer sanitizer;
    private final AttachmentService attachments;

    public KbDocRestoreService(KbDocVersionService versions, KbDocRestoreDraftRepository drafts,
                               KbSpaceRepository spaces, PlatformTransactionManager manager,
                               KbDocRepository docs, KbImageService images, KbContentSanitizer sanitizer,
                               AttachmentService attachments) {
        this.docs = docs;
        this.images = images;
        this.sanitizer = sanitizer;
        this.attachments = attachments;
        this.versions = versions;
        this.drafts = drafts;
        this.spaces = spaces;
        this.transactions = new TransactionTemplate(manager);
    }

    public record Preview(String draftId, int baseRevision, int currentVersion, KbDocVersionDetailVo source,
                          KbDocFileDiffVo<KbDocAttachmentVo> attachmentDiff) {}

    private Preview preview(KbDoc doc, KbDocRestoreDraft draft, KbDocVersionDetailVo source) {
        return new Preview(draft.getDraftId(), draft.getBaseRevision(), doc.getCurrentVersion(), source,
                versions.diffCurrentAttachments(source.getId(), doc.getId()));
    }

    public Preview create(Long userId, Long docId, int versionNo, int baseRevision) {
        return locked(userId, docId, doc -> {
            requireBaseline(doc, baseRevision);
            if (drafts.getById(docId) != null) {
                throw new BusinessException(201, "已有恢复草稿，请刷新后查看");
            }
            KbDocVersionDetailVo source = versions.getVersion(userId, docId, versionNo);
            KbDocRestoreDraft draft = new KbDocRestoreDraft();
            draft.setDocId(docId);
            draft.setDraftId(UUID.randomUUID().toString());
            draft.setBaseRevision(baseRevision);
            draft.setBaseAttachmentIds(KbDocVersionDigest.jsonIds(versions.currentAttachmentIds(docId)));
            draft.setCreatedBy(userId);
            draft.setSourceVersionNo(versionNo);
            draft.setTitle(source.getTitle());
            draft.setContent(source.getContent());
            draft.setImageIds(KbDocVersionDigest.jsonIds(source.getImageIds()));
            draft.setAttachmentIds(KbDocVersionDigest.jsonIds(source.getAttachments().stream()
                    .map(file -> file.getId()).toList()));
            drafts.save(draft);
            return preview(doc, draft, source);
        });
    }

    public Preview preview(Long userId, Long docId) {
        KbDoc doc = versions.requireReadableDoc(userId, docId, true);
        KbDocRestoreDraft draft = drafts.getById(docId);
        return draft == null ? null : preview(doc, draft,
                versions.getVersion(userId, docId, draft.getSourceVersionNo()));
    }

    public void publish(Long userId, Long docId, String draftId, int baseRevision) {
        locked(userId, docId, doc -> {
            KbDocRestoreDraft draft = requireDraft(docId, draftId);
            requireBaseline(doc, draft.getBaseRevision());
            requireBaseline(doc, baseRevision);
            if (!draft.getBaseAttachmentIds().equals(KbDocVersionDigest.jsonIds(versions.currentAttachmentIds(docId)))) {
                throw new BusinessException(201, "文档已被他人修改，请对比后再保存");
            }
            KbDocVersionDetailVo source = versions.getVersion(userId, docId, draft.getSourceVersionNo());
            String content = sanitizer.sanitize(draft.getContent());
            if (docs.updateDocEditable(docId, doc.getSpaceId(), draft.getTitle(), content,
                    1, LocalDateTime.now(), doc.getSortNo(), userId, baseRevision) != 1) {
                throw new BusinessException(201, "文档已被他人修改，请对比后再保存");
            }
            var imageIds = sanitizer.imageIds(content);
            images.rebind(userId, docId, imageIds);
            if (!objectKeys(KbBusinessTypes.KB_DOC, docId).equals(
                    objectKeys(KbBusinessTypes.KB_DOC_VERSION, source.getId()))) {
                attachments.clearAttachedBusinessFiles(KbBusinessTypes.KB_DOC, docId);
                attachments.copyBusinessAttachmentsSharingObject(KbBusinessTypes.KB_DOC_VERSION,
                        source.getId(), KbBusinessTypes.KB_DOC, docId);
            }
            versions.snapshotIfChanged(userId, docs.getById(docId), content, imageIds);
            return drafts.removeById(docId);
        });
    }

    private List<String> objectKeys(String type, Long id) {
        return attachments.listAttachedBusinessObjectRefs(type, id).stream()
                .map(AttachmentObjectRef::objectKey).sorted().toList();
    }

    public void cancel(Long userId, Long docId, String draftId) {
        locked(userId, docId, doc -> {
            requireDraft(docId, draftId);
            return drafts.removeById(docId);
        });
    }

    private KbDocRestoreDraft requireDraft(Long docId, String draftId) {
        KbDocRestoreDraft draft = drafts.getById(docId);
        if (draft == null || !draftId.equals(draft.getDraftId())) {
            throw new BusinessException(201, "恢复草稿已变化，请刷新后查看");
        }
        return draft;
    }

    private void requireBaseline(KbDoc doc, int revision) {
        if (doc.getRevision() != revision || doc.getStatus() != 1) {
            throw new BusinessException(201, "文档已被他人修改，请对比后再保存");
        }
    }

    private <ResultType> ResultType locked(Long userId, Long docId, Function<KbDoc, ResultType> action) {
        Long spaceId = versions.requireReadableDoc(userId, docId, true).getSpaceId();
        return transactions.execute(status -> {
            spaces.findByIdForUpdate(spaceId).orElseThrow(() -> new BusinessException(201, "知识空间不存在"));
            return action.apply(versions.requireReadableDoc(userId, docId, true));
        });
    }
}
