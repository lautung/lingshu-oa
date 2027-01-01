package com.lautung.lingshu.oa.kb.version.service;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.kb.search.repository.KbIndexOutboxRepository;
import com.lautung.lingshu.oa.kb.service.impl.KbPermissionService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.kb.version.repository.KbDocVersionRepository;
import com.lautung.lingshu.oa.kb.version.repository.KbDocRestoreDraftRepository;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.process.attachment.AttachmentView;
import com.lautung.lingshu.oa.vo.kb.KbDocAttachmentVo;
import com.lautung.lingshu.oa.vo.kb.KbDocFileDiffVo;
import com.lautung.lingshu.oa.vo.kb.KbDocDiffOpVo;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionCompareRequest;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionDiffVo;
import com.lautung.lingshu.oa.vo.kb.KbDocVersionVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 知识文档版本快照（#640 T08 / #648，ADR 0110）：
 *
 * <ul>
 *   <li><b>唯一发布写入点</b>（编排决策 D2）：{@code createDoc(status=1)}、{@code updateDoc}（草稿→发布、
 *       已发布原地编辑）与 {@code publishDoc} 三条路径都在同一把 {@code kb_space} 行锁事务内、文档写回
 *       与图片重绑之后调用 {@link #snapshotIfChanged}，由它一个人决定要不要写快照：未发布不写；
 *       {@code current_version == 0} 首次发布写 V1；标题/正文/图片 id/附件 id 任一变化（摘要不同）递增，
 *       相同不写。写快照时把当前 {@code kb.doc} 附件行复制为版本自有（同 object_key，引用计数认版本行），
 *       再推进 {@code kb_doc.current_version}。快照行只 INSERT 不 UPDATE。</li>
 *   <li><b>读面</b>（D7）：列表/详情/任意两版 diff 只对能读文档且有效角色 ≥ EDIT 的用户返回；其他按现有
 *       口径 205（不可读 / 角色不足，含归档降级与草稿隔离）或 201（文档 / 版本不存在）。
 *       「本地未保存草稿 vs 当前内容」冲突对比鉴权 = 能读文档。diff 只有 {@link KbDocVersionDiff} 一个 owner。</li>
 *   <li><b>删除</b>：删文档时把 {@code kb.doc.version} 附件行一并置 DELETED（引用计数归零后删对象），版本行保留不可见。</li>
 * </ul>
 *
 * <p>事务由调用方（{@code KbWorkServiceImpl}）持有，本类不加 {@code @Transactional}；权限判定全部复用
 * {@link KbPermissionService}，不复制第二份可见性谓词。
 */
@Service
public class KbDocVersionService {

    private static final int STATUS_ACTIVE = 1;
    private static final String NOT_FOUND = "文档不存在";
    private static final String VERSION_NOT_FOUND = "文档版本不存在";

    private final KbDocVersionRepository versionRepository;
    private final KbDocRestoreDraftRepository drafts;
    private final KbDocRepository docRepository;
    private final KbSpaceRepository spaceRepository;
    private final KbUserDeptRepository userDeptRepository;
    private final KbPermissionService permissionService;
    private final AttachmentService attachmentService;
    private final KbContentSanitizer contentSanitizer;
    private final KbIndexOutboxRepository outboxRepository;

    public KbDocVersionService(KbDocVersionRepository versionRepository,
                               KbDocRestoreDraftRepository drafts,
                               KbDocRepository docRepository,
                               KbSpaceRepository spaceRepository,
                               KbUserDeptRepository userDeptRepository,
                               KbPermissionService permissionService,
                               AttachmentService attachmentService,
                               KbContentSanitizer contentSanitizer,
                               KbIndexOutboxRepository outboxRepository) {
        this.versionRepository = versionRepository;
        this.drafts = drafts;
        this.docRepository = docRepository;
        this.spaceRepository = spaceRepository;
        this.userDeptRepository = userDeptRepository;
        this.permissionService = permissionService;
        this.attachmentService = attachmentService;
        this.contentSanitizer = contentSanitizer;
        this.outboxRepository = outboxRepository;
    }

    // ---------------------------------------------------------------------
    // 发布写入点
    // ---------------------------------------------------------------------

    /**
     * 发布生效后判定并写入快照。
     *
     * @param userId           本次保存的操作人（快照的编辑人）
     * @param doc              写回后重读的文档行（title/content/status/current_version 为最新值）
     * @param sanitizedContent 消毒后正文（与写入 {@code kb_doc.content} 的同一份）
     * @param imageIds         消毒后正文引用的图片 id（已重绑）
     * @return 本次新写的版本号；未写快照返回 {@code null}
     */
    public Integer snapshotIfChanged(Long userId, KbDoc doc, String sanitizedContent,
                                     Collection<Long> imageIds) {
        if (doc == null || !Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus())) {
            return null;
        }
        Set<Long> imageIdSet = imageIds == null ? Set.of() : new TreeSet<>(imageIds);
        List<Long> attachmentIds = currentAttachmentIds(doc.getId());
        String digest = KbDocVersionDigest.of(doc.getTitle(), sanitizedContent, imageIdSet, attachmentIds);

        int currentVersion = doc.getCurrentVersion() == null ? 0 : doc.getCurrentVersion();
        if (currentVersion > 0) {
            KbDocVersion current = versionRepository.findByDocIdAndVersionNo(doc.getId(), currentVersion);
            if (current != null && digest.equals(current.getContentDigest())) {
                return null;
            }
        }

        int nextVersion = currentVersion + 1;
        KbDocVersion version = new KbDocVersion();
        version.setDocId(doc.getId());
        version.setVersionNo(nextVersion);
        version.setTitle(doc.getTitle());
        version.setContent(sanitizedContent);
        version.setImageIds(KbDocVersionDigest.jsonIds(imageIdSet));
        version.setAttachmentIds(KbDocVersionDigest.jsonIds(attachmentIds));
        version.setContentDigest(digest);
        version.setEditorId(userId);
        version.setPublishTime(LocalDateTime.now());
        versionRepository.save(version);

        attachmentService.copyBusinessAttachmentsSharingObject(
                KbBusinessTypes.KB_DOC, doc.getId(), KbBusinessTypes.KB_DOC_VERSION, version.getId());
        docRepository.updateCurrentVersion(doc.getId(), doc.getSpaceId(), nextVersion);
        // 同事务 Outbox（#651，ADR 0112 / 编排 D11）：只入队 doc/version/目标摘要，不带内容与用户集。
        outboxRepository.enqueueVersionIndex(doc.getId(), nextVersion, digest);
        return nextVersion;
    }

    /** 文档当前挂载（ATTACHED）的 {@code kb.doc} 附件 id，升序；作为摘要输入与快照的附件引用。 */
    public List<Long> currentAttachmentIds(Long docId) {
        TreeSet<Long> ids = new TreeSet<>();
        for (AttachmentView view : attachmentService.listAttachedBusinessViews(KbBusinessTypes.KB_DOC, docId)) {
            ids.add(view.id());
        }
        return List.copyOf(ids);
    }

    /**
     * 删文档联动（ADR 0110 修订 ADR 0081「删文档清对象」）：把该文档每个版本自有的附件行置 DELETED。
     * 与 {@code kb.doc} 行一起软删后引用计数归零，对象在 afterCommit 物理删；版本行本身保留。
     * 在删文档的同一事务内调用。
     */
    public void softDeleteVersionAttachments(Long docId) {
        drafts.removeById(docId);
        for (KbDocVersion version : versionRepository.listByDocIdOrderByVersionNoDesc(docId)) {
            attachmentService.softDeleteBusinessAttachments(KbBusinessTypes.KB_DOC_VERSION, version.getId());
        }
        // 同事务 Outbox（#651）：删文档后清理由 Worker 异步清理分块；查询侧已按 is_deleted 即时隔离。
        outboxRepository.enqueueDelete(docId);
    }

    // ---------------------------------------------------------------------
    // 读面
    // ---------------------------------------------------------------------

    /** 版本列表（最新在前），只对能读文档且有效角色 ≥ EDIT 的用户。 */
    public List<KbDocVersionVo> listVersions(Long userId, Long docId) {
        requireReadableDoc(userId, docId, true);
        List<KbDocVersion> versions = versionRepository.listByDocIdOrderByVersionNoDesc(docId);
        Map<Long, String> names = editorNames(versions);
        List<KbDocVersionVo> result = new ArrayList<>(versions.size());
        for (KbDocVersion version : versions) {
            KbDocVersionVo vo = new KbDocVersionVo();
            vo.setId(version.getId());
            vo.setVersionNo(version.getVersionNo());
            vo.setTitle(version.getTitle());
            vo.setEditorId(version.getEditorId());
            vo.setEditorName(names.get(version.getEditorId()));
            vo.setPublishTime(version.getPublishTime());
            vo.setChangeNote(version.getChangeNote());
            vo.setHasDigest(version.getContentDigest() != null && !version.getContentDigest().isEmpty());
            result.add(vo);
        }
        return result;
    }

    /** 版本详情：标题 / 正文 / 图片 id / 版本自有附件行。正文回传前再消毒一次（读面输出消毒，不改快照行）。 */
    public KbDocVersionDetailVo getVersion(Long userId, Long docId, int versionNo) {
        requireReadableDoc(userId, docId, true);
        KbDocVersion version = requireVersion(docId, versionNo);
        KbDocVersionDetailVo vo = new KbDocVersionDetailVo();
        vo.setId(version.getId());
        vo.setVersionNo(version.getVersionNo());
        vo.setDocId(version.getDocId());
        vo.setTitle(version.getTitle());
        vo.setContent(sanitizedForRead(version.getContent()));
        vo.setImageIds(KbDocVersionDigest.parseIds(version.getImageIds()));
        vo.setAttachments(attachmentService.listAttachedBusinessViews(
                        KbBusinessTypes.KB_DOC_VERSION, version.getId()).stream()
                .map(v -> new KbDocAttachmentVo(v.id(), v.fileName(), v.contentType(), v.sizeBytes()))
                .toList());
        vo.setEditorId(version.getEditorId());
        vo.setEditorName(editorNames(List.of(version)).get(version.getEditorId()));
        vo.setPublishTime(version.getPublishTime());
        vo.setChangeNote(version.getChangeNote());
        vo.setContentDigest(version.getContentDigest());
        return vo;
    }

    /** 任意两版对比：标题差异 + 正文文本块级 ops + 图片 / 附件差异（from = 来源版本号，to = 目标版本号）。 */
    public KbDocVersionDiffVo diff(Long userId, Long docId, int fromVersionNo, int toVersionNo) {
        requireReadableDoc(userId, docId, true);
        KbDocVersion from = requireVersion(docId, fromVersionNo);
        KbDocVersion to = requireVersion(docId, toVersionNo);
        KbDocVersionDiffVo vo = diffOf(fromVersionNo, toVersionNo, from.getTitle(), from.getContent(),
                to.getTitle(), to.getContent());
        // 文件差异（#649）：图片按 id、附件按 object_key（版本行是各版自有的行，行 id 不同、对象键相同）
        vo.setImageDiff(KbDocVersionDiff.diffImages(
                KbDocVersionDigest.parseIds(from.getImageIds()),
                KbDocVersionDigest.parseIds(to.getImageIds())));
        vo.setAttachmentDiff(KbDocVersionDiff.diffAttachments(
                versionAttachmentFiles(from.getId()), versionAttachmentFiles(to.getId())));
        return vo;
    }

    /** 本地未保存草稿 vs 文档当前内容（保存冲突后对比），鉴权 = 能读文档；不写任何数据。 */
    public KbDocVersionDiffVo diffAgainstCurrent(Long userId, Long docId, KbDocVersionCompareRequest request) {
        KbDoc doc = requireReadableDoc(userId, docId, false);
        int currentVersion = doc.getCurrentVersion() == null ? 0 : doc.getCurrentVersion();
        KbDocVersionDiffVo vo = diffOf(currentVersion, currentVersion, doc.getTitle(), doc.getContent(),
                request.getTitle().trim(), request.getContent());
        // 回传最新基线：客户端「载入最新版本」或据此重提时改用它作 baseRevision，否则仍是过期基线。
        vo.setCurrentVersionNo(currentVersion);
        vo.setRevision(doc.getRevision() == null ? 0 : doc.getRevision());
        return vo;
    }

    private KbDocVersionDiffVo diffOf(int fromVersionNo, int toVersionNo, String fromTitle, String fromContent,
                                      String toTitle, String toContent) {
        KbDocVersionDiffVo vo = new KbDocVersionDiffVo();
        vo.setFromVersionNo(fromVersionNo);
        vo.setToVersionNo(toVersionNo);
        vo.setFromTitle(fromTitle);
        vo.setToTitle(toTitle);
        vo.setTitleChanged(!Objects.equals(fromTitle, toTitle));
        List<KbDocDiffOpVo> ops = KbDocVersionDiff.diffHtml(fromContent, toContent);
        vo.setOps(ops);
        return vo;
    }

    /** 某版本自有的附件行（{@code kb.doc.version}/{@code versionId}）连同对象键，供附件差异按对象键比较。 */
    KbDocFileDiffVo<KbDocAttachmentVo> diffCurrentAttachments(Long versionId, Long docId) {
        return KbDocVersionDiff.diffAttachments(versionAttachmentFiles(versionId),
                attachmentFiles(KbBusinessTypes.KB_DOC, docId));
    }

    private List<KbDocVersionDiff.AttachmentFile> versionAttachmentFiles(Long versionId) {
        return attachmentFiles(KbBusinessTypes.KB_DOC_VERSION, versionId);
    }

    private List<KbDocVersionDiff.AttachmentFile> attachmentFiles(String businessType, Long businessId) {
        return attachmentService.listAttachedBusinessObjectRefs(businessType, businessId).stream()
                .map(ref -> new KbDocVersionDiff.AttachmentFile(ref.toView(), ref.objectKey()))
                .toList();
    }

    /**
     * 读面输出消毒（#649）：快照行是不可变历史，无法保证每一行都经过<b>当前</b>版本的消毒规则
     * （规则会收紧；迁移回填直接复制存量正文）。历史正文只经客户端 {@code SafeRichText} 渲染，
     * 这里再过一次 {@link KbContentSanitizer} 作纵深防御；只改回传值，不改快照行。
     * {@code null} 原样回传（与 T08 合同一致：无正文就是 null）。
     */
    private String sanitizedForRead(String content) {
        return content == null ? null : contentSanitizer.sanitize(content);
    }

    // ---------------------------------------------------------------------
    // 权限与装配
    // ---------------------------------------------------------------------

    /**
     * 版本读面的文档门槛：文档存在且为 DOC（否则 201「文档不存在」，软删后同样不可见）→ 可读
     * （草稿隔离，否则 205）→ 需要时有效角色 ≥ EDIT（归档降级为 READ 自然被拒，否则 205）。
     */
    KbDoc requireReadableDoc(Long userId, Long docId, boolean requireEdit) {
        KbDoc doc = docId == null ? null : docRepository.getById(docId);
        if (doc == null || !KbNodeType.DOC.name().equals(doc.getNodeType())) {
            throw new BusinessException(201, NOT_FOUND);
        }
        KbSpace space = spaceRepository.getById(doc.getSpaceId());
        if (space == null) {
            throw new BusinessException(201, NOT_FOUND);
        }
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        if (requireEdit) {
            KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
            if (effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
                throw forbidden();
            }
        }
        return doc;
    }

    private KbDocVersion requireVersion(Long docId, int versionNo) {
        KbDocVersion version = versionRepository.findByDocIdAndVersionNo(docId, versionNo);
        if (version == null) {
            throw new BusinessException(201, VERSION_NOT_FOUND);
        }
        return version;
    }

    private Map<Long, String> editorNames(List<KbDocVersion> versions) {
        Set<Long> ids = new HashSet<>();
        for (KbDocVersion version : versions) {
            if (version.getEditorId() != null) {
                ids.add(version.getEditorId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userDeptRepository.listUserRefs(ids).stream()
                .collect(Collectors.toMap(KbUserRefVo::getId, KbUserRefVo::getDisplayName, (a, b) -> a));
    }

    private static BusinessException forbidden() {
        return new BusinessException(205, "没有操作权限");
    }
}
