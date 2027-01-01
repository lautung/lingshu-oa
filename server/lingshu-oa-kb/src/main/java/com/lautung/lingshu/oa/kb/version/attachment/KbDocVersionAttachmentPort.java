package com.lautung.lingshu.oa.kb.version.attachment;

import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.service.impl.KbPermissionService;
import com.lautung.lingshu.oa.kb.version.repository.KbDocVersionRepository;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocVersion;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessPort;
import org.springframework.stereotype.Component;

/**
 * 知识文档版本快照的附件访问端口（#640 T08 / #648，ADR 0110）：业务键 {@code kb.doc.version}，
 * 业务主键为 {@code kb_doc_version.id}。
 *
 * <ul>
 *   <li>下载：版本存在 → 所属文档存在未删且为 {@code DOC} → 当前用户可读该文档（含草稿隔离）
 *       <b>且</b> 有效角色 {@code >= EDIT}。只读用户不得拿历史附件；归档空间有效角色降级为 READ，
 *       自然被拒（spec「仍受空间归档和草稿隔离约束」）。</li>
 *   <li>上传 / 移除：恒拒。版本附件只能由发布快照复制产生，不可增删。</li>
 *   <li>不可见与不存在同答 {@code false}，不泄露存在性。</li>
 * </ul>
 *
 * <p>持久化经 Repository（ADR 0086）。
 */
@Component
public class KbDocVersionAttachmentPort implements BusinessAttachmentAccessPort {

    private final KbDocVersionRepository versionRepository;
    private final KbDocRepository docRepository;
    private final KbSpaceRepository spaceRepository;
    private final KbPermissionService permissionService;

    public KbDocVersionAttachmentPort(KbDocVersionRepository versionRepository,
                                      KbDocRepository docRepository,
                                      KbSpaceRepository spaceRepository,
                                      KbPermissionService permissionService) {
        this.versionRepository = versionRepository;
        this.docRepository = docRepository;
        this.spaceRepository = spaceRepository;
        this.permissionService = permissionService;
    }

    @Override
    public String businessType() {
        return KbBusinessTypes.KB_DOC_VERSION;
    }

    /** 超限文案的业务主体名（实际上永不上传，只满足端口契约）。 */
    @Override
    public String attachmentSubject() {
        return "文档版本";
    }

    @Override
    public boolean canUpload(SysUser user, Long businessId) {
        return false;
    }

    @Override
    public boolean canDownload(SysUser user, Long businessId) {
        if (user == null || user.getId() == null || businessId == null) {
            return false;
        }
        KbDocVersion version = versionRepository.getById(businessId);
        if (version == null || version.getDocId() == null) {
            return false;
        }
        KbDoc doc = docRepository.getById(version.getDocId());
        if (doc == null || !KbNodeType.DOC.name().equals(doc.getNodeType())) {
            return false;
        }
        KbSpace space = spaceRepository.getById(doc.getSpaceId());
        if (space == null) {
            return false;
        }
        Long userId = user.getId();
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            return false;
        }
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        return effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT);
    }
}
