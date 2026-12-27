package com.lautung.lingshu.oa.kb.service.impl;

import com.lautung.lingshu.oa.kb.repository.KbDocMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocMember;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.kb.KbSpaceMember;
import com.lautung.lingshu.oa.model.kb.KbTargetType;
import com.lautung.lingshu.oa.model.kb.KbVisibility;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库权限解析器（#393，ADR 0081）：
 * <ul>
 *   <li>空间有效角色 = max(visibility 默认角色, kb_space_member 中命中的 USER/DEPT 角色)</li>
 *   <li>文档有效角色 = max(空间角色, kb_doc_member 中命中的 USER/DEPT 角色)，只扩权不收窄</li>
 *   <li>草稿（status=0）仅创建人、空间 ADMIN 与显式 kb_doc_member 可见</li>
 *   <li>归档空间（status=0）对读侧降级为只读，写侧全部拦截</li>
 * </ul>
 */
@Service
public class KbPermissionService {

    private final KbSpaceMemberRepository spaceMemberRepository;
    private final KbDocMemberRepository docMemberRepository;
    private final KbUserDeptRepository userDeptRepository;

    public KbPermissionService(KbSpaceMemberRepository spaceMemberRepository,
                               KbDocMemberRepository docMemberRepository,
                               KbUserDeptRepository userDeptRepository) {
        this.spaceMemberRepository = spaceMemberRepository;
        this.docMemberRepository = docMemberRepository;
        this.userDeptRepository = userDeptRepository;
    }

    public Long resolveUserDeptId(Long userId) {
        return userDeptRepository.findDeptId(userId).orElse(null);
    }

    /**
     * 解析用户在空间内的原始角色（不考虑归档降级）。
     */
    public KbRole resolveRawSpaceRole(Long userId, Long deptId, KbSpace space) {
        return resolveRawSpaceRole(userId, deptId, space, spaceMemberRepository.listBySpaceId(space.getId()));
    }

    /**
     * 用已批量预取的协作者行解析原始角色（#507）：与逐空间查询同一判定，不访问数据库。
     */
    public KbRole resolveRawSpaceRole(Long userId, Long deptId, KbSpace space,
                                      List<KbSpaceMember> members) {
        KbRole role = defaultRoleForVisibility(userId, space);
        for (KbSpaceMember member : members) {
            if (matchesTarget(member.getTargetType(), member.getTargetId(), userId, deptId)) {
                role = KbRole.max(role, KbRole.fromCode(member.getRole()));
            }
        }
        return role;
    }

    /**
     * 解析用户在空间内的读侧有效角色（归档空间降级为 READ）。
     */
    public KbRole resolveEffectiveSpaceRole(Long userId, Long deptId, KbSpace space) {
        return resolveEffectiveSpaceRole(space, resolveRawSpaceRole(userId, deptId, space));
    }

    /** 由已解析的原始角色推导读侧有效角色（归档降级 READ），不查库（#507）。 */
    public KbRole resolveEffectiveSpaceRole(KbSpace space, KbRole raw) {
        if (raw == null) {
            return null;
        }
        if (isArchived(space)) {
            return KbRole.READ;
        }
        return raw;
    }

    /**
     * 批量解析用户在某空间内对各文档的显式 kb_doc_member 角色。
     */
    public Map<Long, KbRole> resolveDocMemberRoles(Long userId, Long deptId, List<Long> docIds) {
        Map<Long, KbRole> result = new HashMap<>();
        if (docIds == null || docIds.isEmpty()) {
            return result;
        }
        List<KbDocMember> members = docMemberRepository.listByDocIds(docIds);
        for (KbDocMember member : members) {
            if (matchesTarget(member.getTargetType(), member.getTargetId(), userId, deptId)) {
                KbRole parsed = KbRole.fromCode(member.getRole());
                if (parsed != null) {
                    result.merge(member.getDocId(), parsed, KbRole::max);
                }
            }
        }
        return result;
    }

    public KbRole resolveDocMemberRole(Long userId, Long deptId, Long docId) {
        List<KbDocMember> members = docMemberRepository.listByDocId(docId);
        KbRole role = null;
        for (KbDocMember member : members) {
            if (matchesTarget(member.getTargetType(), member.getTargetId(), userId, deptId)) {
                role = KbRole.max(role, KbRole.fromCode(member.getRole()));
            }
        }
        return role;
    }

    /**
     * 可读一行节点。
     *
     * <p>草稿（{@code status = 0}）的可见面是「创建人 + 空间 ADMIN + 显式文档协作者」，但创建人
     * 这一支必须**同时**仍有本空间的角色或文档级角色（#398）：被移出 RESTRICTED/PRIVATE 空间的
     * 作者若只凭 {@code created_by} 放行，继续能读草稿正文、父目录标题、草稿内嵌图片与附件——
     * 权限收窄必须真的生效。已发布文档不受此限（空间级或文档级有角色即可读）。
     */
    public boolean canReadDoc(Long userId, KbDoc doc, KbRole rawSpaceRole, KbRole docMemberRole) {
        if (rawSpaceRole == null && docMemberRole == null) {
            return false;
        }
        if (doc.getStatus() != null && doc.getStatus() == 0) {
            return rawSpaceRole == KbRole.ADMIN
                    || docMemberRole != null
                    || (rawSpaceRole != null && userId.equals(doc.getCreatedBy()));
        }
        return true;
    }

    public KbRole resolveEffectiveDocRole(KbSpace space, KbRole rawSpaceRole, KbRole docMemberRole) {
        KbRole raw = KbRole.max(rawSpaceRole, docMemberRole);
        if (raw == null) {
            return null;
        }
        if (isArchived(space)) {
            return KbRole.READ;
        }
        return raw;
    }

    public boolean isArchived(KbSpace space) {
        return space.getStatus() != null && space.getStatus() == 0;
    }

    private KbRole defaultRoleForVisibility(Long userId, KbSpace space) {
        KbVisibility visibility = KbVisibility.fromCode(space.getVisibility());
        if (visibility == null) {
            return null;
        }
        return switch (visibility) {
            case ALL_READ -> KbRole.READ;
            case ALL_EDIT -> KbRole.EDIT;
            case RESTRICTED -> null;
            case PRIVATE -> userId.equals(space.getOwnerId()) ? KbRole.ADMIN : null;
        };
    }

    private boolean matchesTarget(String targetType, Long targetId, Long userId, Long deptId) {
        KbTargetType type = KbTargetType.fromCode(targetType);
        if (type == KbTargetType.USER) {
            return userId.equals(targetId);
        }
        if (type == KbTargetType.DEPT) {
            return deptId != null && deptId.equals(targetId);
        }
        return false;
    }
}
