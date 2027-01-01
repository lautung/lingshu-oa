package com.lautung.lingshu.oa.kb.attachment;

import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.service.impl.KbPermissionService;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessPort;
import org.springframework.stereotype.Component;

/**
 * 知识库文档文末附件访问端口（#394，ADR 0081 / ADR 0072）：
 * <ul>
 *   <li>{@code kb.doc} 单文档上限 20 个附件。</li>
 *   <li>上传/移除：文档存在未删且为 {@code DOC}，空间未归档，当前用户可见该文档（含草稿隔离）且有效权限 {@code >= EDIT}。</li>
 *   <li>下载：文档存在未删且为 {@code DOC}，当前用户对文档有读权（含草稿隔离，归档空间仍可读）。</li>
 * </ul>
 *
 * <p>持久化经 Repository（#454，ADR 0086）。
 */
@Component
public class KbDocAttachmentPort implements BusinessAttachmentAccessPort {

    public static final int MAX_ATTACHMENTS_PER_DOC = 20;

    private final KbDocRepository docRepository;
    private final KbSpaceRepository spaceRepository;
    private final KbPermissionService permissionService;

    public KbDocAttachmentPort(KbDocRepository docRepository,
                               KbSpaceRepository spaceRepository,
                               KbPermissionService permissionService) {
        this.docRepository = docRepository;
        this.spaceRepository = spaceRepository;
        this.permissionService = permissionService;
    }

    @Override
    public String businessType() {
        return KbBusinessTypes.KB_DOC;
    }

    @Override
    public int maxAttachmentsPerBusiness() {
        return MAX_ATTACHMENTS_PER_DOC;
    }

    /** 超限文案的业务主体名：知识库是「单文档」上限（ADR 0081）。 */
    @Override
    public String attachmentSubject() {
        return "单文档";
    }

    @Override
    public void lockForWrite(Long businessId) {
        spaceRepository.lockByDocId(businessId);
    }

    @Override
    public boolean canUpload(SysUser user, Long businessId) {
        if (user == null || user.getId() == null || businessId == null) {
            return false;
        }
        KbDoc doc = docRepository.getById(businessId);
        if (doc == null || !KbNodeType.DOC.name().equals(doc.getNodeType())) {
            return false;
        }
        KbSpace space = spaceRepository.getById(doc.getSpaceId());
        if (space == null || permissionService.isArchived(space)) {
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

    @Override
    public boolean canDownload(SysUser user, Long businessId) {
        if (user == null || user.getId() == null || businessId == null) {
            return false;
        }
        KbDoc doc = docRepository.getById(businessId);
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
        return permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole);
    }
}
