package com.lautung.lingshu.oa.kb.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.mapper.KbDocMapper;
import com.lautung.lingshu.oa.kb.mapper.KbDocMemberMapper;
import com.lautung.lingshu.oa.kb.mapper.KbSpaceMapper;
import com.lautung.lingshu.oa.kb.mapper.KbSpaceMemberMapper;
import com.lautung.lingshu.oa.kb.mapper.KbUserDeptMapper;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.model.kb.KbBusinessTypes;
import com.lautung.lingshu.oa.model.kb.KbDoc;
import com.lautung.lingshu.oa.model.kb.KbDocMember;
import com.lautung.lingshu.oa.model.kb.KbNodeType;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.kb.KbSpaceMember;
import com.lautung.lingshu.oa.model.kb.KbTargetType;
import com.lautung.lingshu.oa.process.attachment.AttachmentService;
import com.lautung.lingshu.oa.vo.kb.KbDeptRefVo;
import com.lautung.lingshu.oa.vo.kb.KbDocAttachmentVo;
import com.lautung.lingshu.oa.vo.kb.KbDocDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbDocTreeNodeVo;
import com.lautung.lingshu.oa.vo.kb.KbDocUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberVo;
import com.lautung.lingshu.oa.vo.kb.KbNodeMoveRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 办事面知识库协同实现（#393，ADR 0081）。
 */
@Service
public class KbWorkServiceImpl implements KbWorkService {

    private static final int MAX_TREE_DEPTH = 8;
    private static final int STATUS_DRAFT = 0;
    private static final int STATUS_ACTIVE = 1;

    private final KbSpaceMapper spaceMapper;
    private final KbSpaceMemberMapper spaceMemberMapper;
    private final KbDocMapper docMapper;
    private final KbDocMemberMapper docMemberMapper;
    private final KbUserDeptMapper userDeptMapper;
    private final KbPermissionService permissionService;
    private final KbContentSanitizer contentSanitizer;
    private final KbImageService imageService;
    private final AttachmentService attachmentService;

    public KbWorkServiceImpl(KbSpaceMapper spaceMapper,
                             KbSpaceMemberMapper spaceMemberMapper,
                             KbDocMapper docMapper,
                             KbDocMemberMapper docMemberMapper,
                             KbUserDeptMapper userDeptMapper,
                             KbPermissionService permissionService,
                             KbContentSanitizer contentSanitizer,
                             KbImageService imageService,
                             AttachmentService attachmentService) {
        this.spaceMapper = spaceMapper;
        this.spaceMemberMapper = spaceMemberMapper;
        this.docMapper = docMapper;
        this.docMemberMapper = docMemberMapper;
        this.userDeptMapper = userDeptMapper;
        this.permissionService = permissionService;
        this.contentSanitizer = contentSanitizer;
        this.imageService = imageService;
        this.attachmentService = attachmentService;
    }

    @Override
    public List<KbSpaceVo> listVisibleSpaces(Long userId) {
        Long deptId = permissionService.resolveUserDeptId(userId);
        List<KbSpace> allSpaces = spaceMapper.selectList(new LambdaQueryWrapper<KbSpace>()
                .orderByAsc(KbSpace::getSortNo)
                .orderByAsc(KbSpace::getId));
        if (allSpaces.isEmpty()) {
            return List.of();
        }
        Set<Long> sharedSpaceIds = new HashSet<>(docMapper.selectSpaceIdsWithSharedDocs(userId, deptId));
        Set<Long> ownerIds = allSpaces.stream().map(KbSpace::getOwnerId).collect(Collectors.toSet());
        Map<Long, String> ownerNames = resolveUserNames(ownerIds);

        List<KbSpaceVo> visible = new ArrayList<>();
        for (KbSpace space : allSpaces) {
            KbRole effectiveRole = permissionService.resolveEffectiveSpaceRole(userId, deptId, space);
            if (effectiveRole == null && !sharedSpaceIds.contains(space.getId())) {
                continue;
            }
            KbSpaceVo vo = new KbSpaceVo();
            vo.setId(space.getId());
            vo.setName(space.getName());
            vo.setDescription(space.getDescription());
            vo.setVisibility(space.getVisibility());
            vo.setOwnerId(space.getOwnerId());
            vo.setOwnerName(ownerNames.get(space.getOwnerId()));
            vo.setStatus(space.getStatus());
            vo.setSortNo(space.getSortNo());
            // myRole 给原始角色（#398）：归档降级只该影响「能不能写」，不该让空间管理员
            // 在前端丢掉管理标志——否则他连只读的协作者抽屉都打不开。
            // 读写能力判定由页面按 status + myRole 组合（canEditInSpace 已判 status），
            // 服务端写路径各自 recheck 归档，不靠这个字段兜底。
            vo.setMyRole(effectiveRole != null ? effectiveRole.name() : null);
            vo.setCreateTime(space.getCreateTime());
            vo.setUpdateTime(space.getUpdateTime());
            visible.add(vo);
        }
        return visible;
    }

    @Override
    public List<KbUserRefVo> listEnabledUsers() {
        return userDeptMapper.selectEnabledUserRefs();
    }

    @Override
    public List<KbDeptRefVo> listEnabledDepts() {
        return userDeptMapper.selectEnabledDeptRefs();
    }

    @Override
    public List<KbMemberVo> listSpaceMembers(Long userId, Long spaceId) {
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawRole != KbRole.ADMIN) {
            throw forbidden();
        }
        List<KbSpaceMember> members = spaceMemberMapper.selectList(
                new LambdaQueryWrapper<KbSpaceMember>()
                        .eq(KbSpaceMember::getSpaceId, spaceId)
                        .orderByAsc(KbSpaceMember::getId));
        return toMemberVos(members.stream().map(m -> new MemberRow(
                m.getId(), m.getTargetType(), m.getTargetId(), m.getRole(), m.getCreateTime(), m.getUpdateTime()
        )).toList());
    }

    @Override
    @Transactional
    public KbMemberVo upsertSpaceMember(Long userId, Long spaceId, KbMemberRequest request) {
        // 首条 DB 语句即空间行锁（#398）：协作者增删改要串行，否则「最后一名管理员」守卫
        // 与并发降级/删除会双双通过，空间失去管理员。
        KbSpace space = requireSpaceForUpdate(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawRole != KbRole.ADMIN) {
            throw forbidden();
        }
        requireActiveSpace(space);

        KbTargetType targetType = requireTargetType(request.getTargetType());
        KbRole role = KbRole.fromCode(request.getRole());
        if (role == null) {
            throw new BusinessException(201, "空间协作者角色不合法");
        }
        String targetName = requireAliveTarget(targetType, request.getTargetId());

        KbSpaceMember existing = spaceMemberMapper.selectOne(
                new LambdaQueryWrapper<KbSpaceMember>()
                        .eq(KbSpaceMember::getSpaceId, spaceId)
                        .eq(KbSpaceMember::getTargetType, targetType.name())
                        .eq(KbSpaceMember::getTargetId, request.getTargetId()));
        if (existing != null) {
            if (KbRole.ADMIN.name().equals(existing.getRole()) && role != KbRole.ADMIN) {
                requireAnotherAdminExists(spaceId, existing.getId());
            }
            existing.setRole(role.name());
            spaceMemberMapper.updateById(existing);
            return toMemberVo(existing.getId(), existing.getTargetType(), existing.getTargetId(),
                    targetName, existing.getRole(), existing.getCreateTime(), existing.getUpdateTime());
        }

        KbSpaceMember member = new KbSpaceMember();
        member.setSpaceId(spaceId);
        member.setTargetType(targetType.name());
        member.setTargetId(request.getTargetId());
        member.setRole(role.name());
        spaceMemberMapper.insert(member);
        return toMemberVo(member.getId(), member.getTargetType(), member.getTargetId(),
                targetName, member.getRole(), member.getCreateTime(), member.getUpdateTime());
    }

    @Override
    @Transactional
    public void removeSpaceMember(Long userId, Long spaceId, Long memberId) {
        // 首条 DB 语句即空间行锁（#398）：与降级同一把锁，串行化「最后一名管理员」判定。
        KbSpace space = requireSpaceForUpdate(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawRole != KbRole.ADMIN) {
            throw forbidden();
        }
        requireActiveSpace(space);

        KbSpaceMember member = spaceMemberMapper.selectById(memberId);
        if (member == null || !spaceId.equals(member.getSpaceId())) {
            throw new BusinessException(201, "空间协作者不存在");
        }
        if (KbRole.ADMIN.name().equals(member.getRole())) {
            requireAnotherAdminExists(spaceId, member.getId());
        }
        spaceMemberMapper.deleteById(memberId);
    }

    @Override
    public List<KbMemberVo> listDocMembers(Long userId, Long docId) {
        KbDoc doc = requireDocNode(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        List<KbDocMember> members = docMemberMapper.selectList(
                new LambdaQueryWrapper<KbDocMember>()
                        .eq(KbDocMember::getDocId, docId)
                        .orderByAsc(KbDocMember::getId));
        return toMemberVos(members.stream().map(m -> new MemberRow(
                m.getId(), m.getTargetType(), m.getTargetId(), m.getRole(), m.getCreateTime(), m.getUpdateTime()
        )).toList());
    }

    @Override
    @Transactional
    public KbMemberVo upsertDocMember(Long userId, Long docId, KbMemberRequest request) {
        KbDoc doc = requireDocNode(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        requireActiveSpace(space);

        KbTargetType targetType = requireTargetType(request.getTargetType());
        KbRole role = KbRole.fromCode(request.getRole());
        if (role == null || role == KbRole.ADMIN) {
            throw new BusinessException(201, "文档协作者仅支持 READ 或 EDIT");
        }
        String targetName = requireAliveTarget(targetType, request.getTargetId());

        KbDocMember existing = docMemberMapper.selectOne(
                new LambdaQueryWrapper<KbDocMember>()
                        .eq(KbDocMember::getDocId, docId)
                        .eq(KbDocMember::getTargetType, targetType.name())
                        .eq(KbDocMember::getTargetId, request.getTargetId()));
        if (existing != null) {
            existing.setRole(role.name());
            docMemberMapper.updateById(existing);
            return toMemberVo(existing.getId(), existing.getTargetType(), existing.getTargetId(),
                    targetName, existing.getRole(), existing.getCreateTime(), existing.getUpdateTime());
        }

        KbDocMember member = new KbDocMember();
        member.setDocId(docId);
        member.setTargetType(targetType.name());
        member.setTargetId(request.getTargetId());
        member.setRole(role.name());
        docMemberMapper.insert(member);
        return toMemberVo(member.getId(), member.getTargetType(), member.getTargetId(),
                targetName, member.getRole(), member.getCreateTime(), member.getUpdateTime());
    }

    @Override
    @Transactional
    public void removeDocMember(Long userId, Long docId, Long memberId) {
        KbDoc doc = requireDocNode(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        requireActiveSpace(space);

        KbDocMember member = docMemberMapper.selectById(memberId);
        if (member == null || !docId.equals(member.getDocId())) {
            throw new BusinessException(201, "文档协作者不存在");
        }
        docMemberMapper.deleteById(memberId);
    }

    @Override
    public List<KbDocTreeNodeVo> getTree(Long userId, Long spaceId) {
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);

        List<KbDoc> allNodes = docMapper.selectTreeNodesBySpace(spaceId);
        List<Long> docIds = allNodes.stream()
                .filter(n -> KbNodeType.DOC.name().equals(n.getNodeType()))
                .map(KbDoc::getId)
                .toList();
        Map<Long, KbRole> docMemberRoles = permissionService.resolveDocMemberRoles(userId, deptId, docIds);

        List<KbDoc> visibleDocs = new ArrayList<>();
        for (KbDoc node : allNodes) {
            if (KbNodeType.DOC.name().equals(node.getNodeType())) {
                if (permissionService.canReadDoc(userId, node, rawSpaceRole, docMemberRoles.get(node.getId()))) {
                    visibleDocs.add(node);
                }
            }
        }
        if (rawSpaceRole == null && visibleDocs.isEmpty()) {
            throw forbidden();
        }

        Set<Long> requiredFolderIds = new HashSet<>();
        if (rawSpaceRole == null) {
            for (KbDoc doc : visibleDocs) {
                addAncestorIds(doc.getAncestors(), requiredFolderIds);
            }
        }

        List<KbDoc> visibleNodes = new ArrayList<>();
        for (KbDoc node : allNodes) {
            if (KbNodeType.FOLDER.name().equals(node.getNodeType())) {
                if (rawSpaceRole != null || requiredFolderIds.contains(node.getId())) {
                    visibleNodes.add(node);
                }
            } else if (permissionService.canReadDoc(userId, node, rawSpaceRole, docMemberRoles.get(node.getId()))) {
                visibleNodes.add(node);
            }
        }

        Map<Long, String> userNames = resolveNodeUserNames(visibleNodes);
        Map<Long, KbDocTreeNodeVo> voById = new LinkedHashMap<>();
        for (KbDoc node : visibleNodes) {
            voById.put(node.getId(), toTreeNodeVo(node, space, userId, rawSpaceRole,
                    docMemberRoles.get(node.getId()), userNames));
        }

        List<KbDocTreeNodeVo> roots = new ArrayList<>();
        for (KbDocTreeNodeVo vo : voById.values()) {
            Long parentId = vo.getParentId();
            if (parentId == null || parentId == 0L || !voById.containsKey(parentId)) {
                roots.add(vo);
            } else {
                voById.get(parentId).getChildren().add(vo);
            }
        }
        return roots;
    }

    @Override
    public List<KbDocTreeNodeVo> searchByTitle(Long userId, Long spaceId, String keyword) {
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        boolean hasSharedDoc = docMapper.selectSpaceIdsWithSharedDocs(userId, deptId).contains(spaceId);
        if (rawSpaceRole == null && !hasSharedDoc) {
            throw forbidden();
        }
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }

        String pattern = "%" + escapeLike(keyword.trim()) + "%";
        List<KbDoc> matches = docMapper.searchByTitle(spaceId, pattern);
        List<Long> docIds = matches.stream()
                .filter(n -> KbNodeType.DOC.name().equals(n.getNodeType()))
                .map(KbDoc::getId)
                .toList();
        Map<Long, KbRole> docMemberRoles = permissionService.resolveDocMemberRoles(userId, deptId, docIds);

        List<KbDoc> visible = new ArrayList<>();
        for (KbDoc node : matches) {
            if (KbNodeType.FOLDER.name().equals(node.getNodeType())) {
                if (rawSpaceRole != null) {
                    visible.add(node);
                }
            } else if (permissionService.canReadDoc(userId, node, rawSpaceRole, docMemberRoles.get(node.getId()))) {
                visible.add(node);
            }
        }
        if (rawSpaceRole == null && visible.isEmpty()) {
            // 单篇分享用户（rawSpaceRole == null 但有 kb_doc_member）检索无命中是正常的
            // 「没搜到」，不是无权：无空间角色也无任何命中时才是真的进不来这个空间。
            if (hasSharedDoc) {
                return List.of();
            }
            throw forbidden();
        }

        Map<Long, String> userNames = resolveNodeUserNames(visible);
        List<KbDocTreeNodeVo> result = new ArrayList<>(visible.size());
        for (KbDoc node : visible) {
            result.add(toTreeNodeVo(node, space, userId, rawSpaceRole,
                    docMemberRoles.get(node.getId()), userNames));
        }
        return result;
    }

    @Override
    @Transactional
    public KbDocTreeNodeVo createFolder(Long userId, KbFolderSaveRequest request) {
        // 首条 DB 语句即空间行锁（#398）：与 moveNode/removeFolder 串行，父目录的深度与存在性
        // 判定不会读到并发移动之前的旧树形。
        KbSpace space = requireSpaceForUpdate(request.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
        requireActiveSpace(space);

        long parentId = request.getParentId() == null ? 0L : request.getParentId();
        String ancestors;
        if (parentId == 0L) {
            ancestors = ",0,";
        } else {
            KbDoc parent = docMapper.selectById(parentId);
            if (parent == null || !space.getId().equals(parent.getSpaceId())
                    || !KbNodeType.FOLDER.name().equals(parent.getNodeType())) {
                throw new BusinessException(201, "目标父目录不存在或不是有效目录");
            }
            ancestors = parent.getAncestors() + parent.getId() + ",";
            if (depthOfAncestors(ancestors) > MAX_TREE_DEPTH) {
                throw new BusinessException(201, "目录树深度不能超过 8 级");
            }
        }

        KbDoc folder = new KbDoc();
        folder.setSpaceId(space.getId());
        folder.setParentId(parentId);
        folder.setAncestors(ancestors);
        folder.setNodeType(KbNodeType.FOLDER.name());
        folder.setTitle(request.getTitle().trim());
        folder.setContent(null);
        folder.setStatus(STATUS_ACTIVE);
        folder.setSortNo(request.getSortNo() == null ? 0 : request.getSortNo());
        folder.setCreatedBy(userId);
        folder.setUpdatedBy(userId);
        docMapper.insert(folder);

        Map<Long, String> userNames = resolveNodeUserNames(List.of(folder));
        return toTreeNodeVo(folder, space, userId, rawSpaceRole, null, userNames);
    }

    @Override
    @Transactional
    public KbDocTreeNodeVo updateFolder(Long userId, KbFolderUpdateRequest request) {
        // 引导读只为拿 space_id；与 createFolder/moveNode/removeFolder 同一把空间行锁（#398），
        // 让「同空间结构写」在同一把锁上串行——并发移动/删除时标题与排序不会写回已迁走的节点。
        KbDoc folderRef = docMapper.selectById(request.getId());
        if (folderRef == null || !KbNodeType.FOLDER.name().equals(folderRef.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        KbSpace space = requireSpaceForUpdate(folderRef.getSpaceId());
        KbDoc folder = docMapper.selectById(request.getId());
        if (folder == null || !KbNodeType.FOLDER.name().equals(folder.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
        requireActiveSpace(space);

        folder.setTitle(request.getTitle().trim());
        if (request.getSortNo() != null) {
            folder.setSortNo(request.getSortNo());
        }
        folder.setUpdatedBy(userId);
        docMapper.updateById(folder);

        Map<Long, String> userNames = resolveNodeUserNames(List.of(folder));
        return toTreeNodeVo(folder, space, userId, rawSpaceRole, null, userNames);
    }

    @Override
    @Transactional
    public KbDocTreeNodeVo moveNode(Long userId, Long nodeId, KbNodeMoveRequest request) {
        // 引导读只为拿到 space_id；锁住空间行后重读节点，后续深度/父目录判定才基于最新树形（#398）。
        KbDoc nodeRef = docMapper.selectById(nodeId);
        if (nodeRef == null) {
            throw new BusinessException(201, "节点不存在");
        }
        KbSpace space = requireSpaceForUpdate(nodeRef.getSpaceId());
        KbDoc node = docMapper.selectById(nodeId);
        if (node == null) {
            throw new BusinessException(201, "节点不存在");
        }
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = KbNodeType.DOC.name().equals(node.getNodeType())
                ? permissionService.resolveDocMemberRole(userId, deptId, nodeId)
                : null;
        // 与 updateDoc 同一门槛：先过草稿隔离（canReadDoc），再判归档，最后看有效写权。
        // 顺序不能反：resolveEffectiveDocRole 在归档空间会把角色降级成 READ，先判它就等于
        // 让 requireActiveSpace 成为死代码，归档空间的写会返回 205 而不是 201「只读」。
        // 只判 rawEffectiveRole 又会跳过草稿隔离，让空间 EDIT 移动他人隐藏草稿并读出标题。
        if (!permissionService.canReadDoc(userId, node, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        requireActiveSpace(space);
        // 搬动目录树是空间级结构写（#398）：只持单篇文档 EDIT 的协作者不能把节点搬来搬去，
        // 否则他能把别人文档挂到自己目录下、或把文档移出原作者可见范围。要求空间级 EDIT 起。
        if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(
                space, rawSpaceRole, docMemberRole);
        if (effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }

        long targetParentId = request.getTargetParentId();
        String newAncestors;
        if (targetParentId == 0L) {
            newAncestors = ",0,";
        } else {
            if (nodeId.equals(targetParentId)) {
                throw new BusinessException(201, "不能将节点移动到自身下");
            }
            KbDoc targetParent = docMapper.selectById(targetParentId);
            if (targetParent == null || !space.getId().equals(targetParent.getSpaceId())
                    || !KbNodeType.FOLDER.name().equals(targetParent.getNodeType())) {
                throw new BusinessException(201, "目标父节点必须为同空间有效目录");
            }
            if (targetParent.getAncestors() != null
                    && targetParent.getAncestors().contains("," + nodeId + ",")) {
                throw new BusinessException(201, "不能将目录移动到自身或子目录下");
            }
            newAncestors = targetParent.getAncestors() + targetParent.getId() + ",";
        }

        int oldDepth = depthOfAncestors(node.getAncestors());
        int newDepth = depthOfAncestors(newAncestors);
        int subtreeHeight = 0;
        String oldChildPrefix = node.getAncestors() + node.getId() + ",";
        if (KbNodeType.FOLDER.name().equals(node.getNodeType())) {
            List<KbDoc> descendants = docMapper.selectSubtreeNodes(
                    space.getId(), escapeLike(oldChildPrefix) + "%");
            for (KbDoc child : descendants) {
                int relDepth = depthOfAncestors(child.getAncestors()) - oldDepth;
                if (relDepth > subtreeHeight) {
                    subtreeHeight = relDepth;
                }
            }
        }
        if (newDepth + subtreeHeight > MAX_TREE_DEPTH) {
            throw new BusinessException(201, "目录树深度不能超过 8 级");
        }

        String newChildPrefix = newAncestors + node.getId() + ",";
        node.setParentId(targetParentId);
        node.setAncestors(newAncestors);
        if (request.getSortNo() != null) {
            node.setSortNo(request.getSortNo());
        }
        node.setUpdatedBy(userId);
        docMapper.updateById(node);

        if (KbNodeType.FOLDER.name().equals(node.getNodeType())
                && !oldChildPrefix.equals(newChildPrefix)) {
            docMapper.replaceSubtreeAncestors(
                    space.getId(), oldChildPrefix, newChildPrefix, escapeLike(oldChildPrefix) + "%");
        }

        Map<Long, String> userNames = resolveNodeUserNames(List.of(node));
        return toTreeNodeVo(node, space, userId, rawSpaceRole, docMemberRole, userNames);
    }

    @Override
    @Transactional
    public void removeFolder(Long userId, Long folderId) {
        // 引导读只为拿 space_id；空间行锁后再读目录，空目录判定基于最新树形（#398）。
        KbDoc folderRef = docMapper.selectById(folderId);
        if (folderRef == null || !KbNodeType.FOLDER.name().equals(folderRef.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        KbSpace space = requireSpaceForUpdate(folderRef.getSpaceId());
        KbDoc folder = docMapper.selectById(folderId);
        if (folder == null || !KbNodeType.FOLDER.name().equals(folder.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        boolean canDelete = rawSpaceRole == KbRole.ADMIN
                || (rawSpaceRole == KbRole.EDIT && userId.equals(folder.getCreatedBy()));
        if (!canDelete) {
            throw forbidden();
        }
        requireActiveSpace(space);

        if (docMapper.countAliveChildren(folderId) > 0) {
            throw new BusinessException(201, "目录下仍有子节点，无法删除");
        }
        docMapper.deleteById(folderId);
    }

    @Override
    public KbDocDetailVo getDocDetail(Long userId, Long docId) {
        KbDoc doc = requireDoc(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        return toDocDetailVo(doc, space, userId, rawSpaceRole, docMemberRole);
    }

    @Override
    @Transactional
    public KbDocDetailVo createDoc(Long userId, KbDocSaveRequest request) {
        KbSpace space = requireSpace(request.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
        requireActiveSpace(space);

        int targetStatus = request.getStatus() == null ? STATUS_DRAFT : request.getStatus();
        if (targetStatus != STATUS_DRAFT && targetStatus != STATUS_ACTIVE) {
            throw new BusinessException(201, "文档状态不合法");
        }

        long parentId = request.getParentId() == null ? 0L : request.getParentId();
        String ancestors;
        if (parentId == 0L) {
            ancestors = ",0,";
        } else {
            KbDoc parent = docMapper.selectById(parentId);
            if (parent == null || !space.getId().equals(parent.getSpaceId())
                    || !KbNodeType.FOLDER.name().equals(parent.getNodeType())) {
                throw new BusinessException(201, "目标父目录不存在或不是有效目录");
            }
            ancestors = parent.getAncestors() + parent.getId() + ",";
            if (depthOfAncestors(ancestors) > MAX_TREE_DEPTH) {
                throw new BusinessException(201, "目录树深度不能超过 8 级");
            }
        }

        String sanitized = contentSanitizer.sanitize(request.getContent());
        KbDoc doc = new KbDoc();
        doc.setSpaceId(space.getId());
        doc.setParentId(parentId);
        doc.setAncestors(ancestors);
        doc.setNodeType(KbNodeType.DOC.name());
        doc.setTitle(request.getTitle().trim());
        doc.setContent(sanitized);
        doc.setStatus(targetStatus);
        doc.setSortNo(request.getSortNo() == null ? 0 : request.getSortNo());
        doc.setCreatedBy(userId);
        doc.setUpdatedBy(userId);
        if (targetStatus == STATUS_ACTIVE) {
            doc.setPublishTime(LocalDateTime.now());
        }
        docMapper.insert(doc);

        imageService.rebind(userId, doc.getId(), contentSanitizer.imageIds(sanitized));
        KbDoc saved = docMapper.selectById(doc.getId());
        return toDocDetailVo(saved != null ? saved : doc, space, userId, rawSpaceRole, null);
    }

    @Override
    @Transactional
    public KbDocDetailVo updateDoc(Long userId, KbDocUpdateRequest request) {
        KbDoc doc = requireDoc(request.getId());
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        // 归档先于有效角色：归档空间的有效角色已被降级为 READ，先判角色就永远到不了这里。
        requireActiveSpace(space);
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        if (effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }

        if (request.getStatus() != null) {
            int targetStatus = request.getStatus();
            if (targetStatus != STATUS_DRAFT && targetStatus != STATUS_ACTIVE) {
                throw new BusinessException(201, "文档状态不合法");
            }
            if (Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus()) && targetStatus == STATUS_DRAFT) {
                if (!userId.equals(doc.getCreatedBy()) && rawSpaceRole != KbRole.ADMIN) {
                    throw forbidden();
                }
                doc.setStatus(STATUS_DRAFT);
            } else if (Integer.valueOf(STATUS_DRAFT).equals(doc.getStatus()) && targetStatus == STATUS_ACTIVE) {
                doc.setStatus(STATUS_ACTIVE);
                doc.setPublishTime(LocalDateTime.now());
            }
        }

        String sanitized = contentSanitizer.sanitize(request.getContent());
        doc.setTitle(request.getTitle().trim());
        doc.setContent(sanitized);
        if (request.getSortNo() != null) {
            doc.setSortNo(request.getSortNo());
        }
        doc.setUpdatedBy(userId);
        // CAS 更新（#398）：并发删文档时 updateById 会命中 0 行但仍继续 rebind，
        // 把图片绑到已删文档上，留下永远清理不到的孤儿 kb_image。0 行即按「文档不存在」拒绝。
        int changed = docMapper.updateById(doc);
        if (changed == 0) {
            throw new BusinessException(201, "文档不存在或已被删除");
        }

        imageService.rebind(userId, doc.getId(), contentSanitizer.imageIds(sanitized));
        KbDoc updated = docMapper.selectById(doc.getId());
        return toDocDetailVo(updated != null ? updated : doc, space, userId, rawSpaceRole, docMemberRole);
    }

    @Override
    @Transactional
    public KbDocDetailVo publishDoc(Long userId, Long docId) {
        KbDoc doc = requireDoc(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        // 归档先于有效角色（同上）：归档后有效角色是 READ，先判角色只会给出 205。
        requireActiveSpace(space);
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        if (effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }

        if (!Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus())) {
            doc.setStatus(STATUS_ACTIVE);
            doc.setPublishTime(LocalDateTime.now());
        }
        doc.setUpdatedBy(userId);
        docMapper.updateById(doc);

        KbDoc updated = docMapper.selectById(doc.getId());
        return toDocDetailVo(updated != null ? updated : doc, space, userId, rawSpaceRole, docMemberRole);
    }

    @Override
    @Transactional
    public KbDocDetailVo withdrawDoc(Long userId, Long docId) {
        KbDoc doc = requireDoc(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        // 归档先于有效角色（与 updateDoc/moveNode 一致，#398）：归档空间的有效角色已被降级为
        // READ，先判角色只会返回 205；这里统一成 201「空间已归档，当前为只读状态」。
        requireActiveSpace(space);
        // 撤回是写操作：作者/ADMIN 之外还要仍具备写权，否则被移出空间的作者可以把
        // 已发布文档打回草稿并读回正文（ADR 0081 §草稿隔离）。
        requireDocMemberManager(userId, doc, space, rawSpaceRole);

        doc.setStatus(STATUS_DRAFT);
        doc.setUpdatedBy(userId);
        docMapper.updateById(doc);

        KbDoc updated = docMapper.selectById(doc.getId());
        return toDocDetailVo(updated != null ? updated : doc, space, userId, rawSpaceRole, docMemberRole);
    }

    @Override
    @Transactional
    public void removeDoc(Long userId, Long docId) {
        KbDoc doc = requireDoc(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        // 归档先于有效角色（与 updateDoc/withdrawDoc 一致，#398）：归档空间有效角色为 READ，
        // 先判角色只会返回 205 而不是 201「空间已归档」。
        requireActiveSpace(space);
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        boolean canDelete = rawSpaceRole == KbRole.ADMIN
                || (effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT)
                && userId.equals(doc.getCreatedBy()));
        if (!canDelete) {
            throw forbidden();
        }

        docMapper.deleteById(doc.getId());
        docMemberMapper.delete(new LambdaQueryWrapper<KbDocMember>().eq(KbDocMember::getDocId, doc.getId()));
        imageService.deleteForDoc(doc.getId());
        attachmentService.softDeleteBusinessAttachments(KbBusinessTypes.KB_DOC, doc.getId());
    }

    private KbSpace requireSpace(Long spaceId) {
        KbSpace space = spaceMapper.selectById(spaceId);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    /** 空间行锁定读（#398）：结构写路径的事务内首条 DB 语句，同空间写串行化。 */
    private KbSpace requireSpaceForUpdate(Long spaceId) {
        KbSpace space = spaceId == null ? null : spaceMapper.selectByIdForUpdate(spaceId);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    private KbDoc requireDoc(Long docId) {
        KbDoc doc = docMapper.selectById(docId);
        if (doc == null) {
            throw new BusinessException(201, "文档不存在");
        }
        if (!KbNodeType.DOC.name().equals(doc.getNodeType())) {
            throw new BusinessException(201, "目录不支持文档正文操作");
        }
        return doc;
    }

    private KbDoc requireDocNode(Long docId) {
        KbDoc doc = docMapper.selectById(docId);
        if (doc == null) {
            throw new BusinessException(201, "文档不存在");
        }
        if (!KbNodeType.DOC.name().equals(doc.getNodeType())) {
            throw new BusinessException(201, "目录不支持单独设置文档协作者");
        }
        return doc;
    }

    private void requireActiveSpace(KbSpace space) {
        if (permissionService.isArchived(space)) {
            throw new BusinessException(201, "空间已归档，当前为只读状态");
        }
    }

    /**
     * 文档协作者管理门槛（ADR 0081 §草稿隔离）：管理员或文档创建人，且当前仍是该文档的可写成员。
     *
     * <p>后者不是冗余：创建人被移出受限空间、或空间角色降级为 READ 后，只判「作者/ADMIN」
     * 会让他给自己重新写入 {@code EDIT} 协作者行，或以 {@code withdrawDoc} 把已发布文档
     * 打回草稿后重新读回正文——权限收窄必须真的生效。
     */
    private void requireDocMemberManager(Long userId, KbDoc doc, KbSpace space, KbRole rawSpaceRole) {
        if (!userId.equals(doc.getCreatedBy()) && rawSpaceRole != KbRole.ADMIN) {
            throw forbidden();
        }
        if (rawSpaceRole == KbRole.ADMIN) {
            return;
        }
        KbRole docMemberRole = permissionService.resolveDocMemberRole(
                userId, permissionService.resolveUserDeptId(userId), doc.getId());
        if (!permissionService.canReadDoc(userId, doc, rawSpaceRole, docMemberRole)) {
            throw forbidden();
        }
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(
                space, rawSpaceRole, docMemberRole);
        if (effectiveRole == null || !effectiveRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
    }

    private KbTargetType requireTargetType(String code) {
        KbTargetType type = KbTargetType.fromCode(code);
        if (type == null) {
            throw new BusinessException(201, "协作者目标类型不合法");
        }
        return type;
    }

    private String requireAliveTarget(KbTargetType type, Long targetId) {
        if (type == KbTargetType.USER) {
            if (userDeptMapper.countAliveUser(targetId) == 0) {
                throw new BusinessException(201, "目标用户不存在或已删除");
            }
            List<KbUserRefVo> refs = userDeptMapper.selectUserRefs(List.of(targetId));
            return refs.isEmpty() ? "" : refs.get(0).getDisplayName();
        }
        if (userDeptMapper.countAliveDept(targetId) == 0) {
            throw new BusinessException(201, "目标部门不存在或已删除");
        }
        List<KbDeptRefVo> refs = userDeptMapper.selectDeptRefs(List.of(targetId));
        return refs.isEmpty() ? "" : refs.get(0).getName();
    }

    private void requireAnotherAdminExists(Long spaceId, Long excludingMemberId) {
        long otherAdmins = spaceMemberMapper.selectCount(
                new LambdaQueryWrapper<KbSpaceMember>()
                        .eq(KbSpaceMember::getSpaceId, spaceId)
                        .eq(KbSpaceMember::getRole, KbRole.ADMIN.name())
                        .ne(KbSpaceMember::getId, excludingMemberId));
        if (otherAdmins == 0) {
            throw new BusinessException(201, "空间至少保留一名管理员");
        }
    }

    private BusinessException forbidden() {
        return new BusinessException(205, "没有操作权限");
    }

    private int depthOfAncestors(String ancestors) {
        if (ancestors == null || ancestors.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String part : ancestors.split(",")) {
            if (!part.isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private void addAncestorIds(String ancestors, Set<Long> out) {
        if (ancestors == null) {
            return;
        }
        for (String part : ancestors.split(",")) {
            if (!part.isEmpty() && !"0".equals(part)) {
                try {
                    out.add(Long.parseLong(part));
                } catch (NumberFormatException ignored) {
                    // ignore non-numeric
                }
            }
        }
    }

    private String escapeLike(String value) {
        return value.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    private Map<Long, String> resolveUserNames(Set<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userDeptMapper.selectUserRefs(userIds).stream()
                .collect(Collectors.toMap(KbUserRefVo::getId, KbUserRefVo::getDisplayName, (a, b) -> a));
    }

    private Map<Long, String> resolveNodeUserNames(List<KbDoc> nodes) {
        Set<Long> userIds = new HashSet<>();
        for (KbDoc node : nodes) {
            if (node.getCreatedBy() != null) {
                userIds.add(node.getCreatedBy());
            }
            if (node.getUpdatedBy() != null) {
                userIds.add(node.getUpdatedBy());
            }
        }
        return resolveUserNames(userIds);
    }

    /**
     * 分享/撤回标志与写权限同口径（#398）：{@code requireDocMemberManager}/{@code removeDoc} 要求
     * 「作者或 ADMIN **且** 当前仍有文档级写权」，前端标志必须一致——否则被移出空间的作者
     * 仍看到「分享/撤回」按钮，点下去报 205。
     */
    private boolean canManageDoc(Boolean active, KbRole rawSpaceRole, KbRole effectiveRole,
                                 Long userId, KbDoc doc) {
        if (!Boolean.TRUE.equals(active)) {
            return false;
        }
        if (rawSpaceRole == KbRole.ADMIN) {
            return true;
        }
        return userId.equals(doc.getCreatedBy())
                && effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT);
    }

    private KbDocTreeNodeVo toTreeNodeVo(KbDoc node,
                                         KbSpace space,
                                         Long userId,
                                         KbRole rawSpaceRole,
                                         KbRole docMemberRole,
                                         Map<Long, String> userNames) {
        boolean active = !permissionService.isArchived(space);
        boolean isFolder = KbNodeType.FOLDER.name().equals(node.getNodeType());
        KbRole effectiveRole = isFolder
                ? (rawSpaceRole != null && !active ? KbRole.READ : rawSpaceRole)
                : permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);

        boolean canEdit = active && effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT);
        boolean canDelete = canDeleteNode(active, rawSpaceRole, effectiveRole, userId, node);
        boolean canShare = !isFolder && canManageDoc(active, rawSpaceRole, effectiveRole, userId, node);

        KbDocTreeNodeVo vo = new KbDocTreeNodeVo();
        vo.setId(node.getId());
        vo.setSpaceId(node.getSpaceId());
        vo.setParentId(node.getParentId());
        vo.setAncestors(node.getAncestors());
        vo.setNodeType(node.getNodeType());
        vo.setTitle(node.getTitle());
        vo.setStatus(node.getStatus());
        vo.setSortNo(node.getSortNo());
        vo.setCreatedBy(node.getCreatedBy());
        vo.setCreatedByName(userNames.get(node.getCreatedBy()));
        vo.setUpdatedBy(node.getUpdatedBy());
        vo.setUpdatedByName(userNames.get(node.getUpdatedBy()));
        vo.setPublishTime(node.getPublishTime());
        vo.setCreateTime(node.getCreateTime());
        vo.setUpdateTime(node.getUpdateTime());
        vo.setCanEdit(canEdit);
        vo.setCanDelete(canDelete);
        vo.setCanShare(canShare);
        return vo;
    }

    private KbDocDetailVo toDocDetailVo(KbDoc doc,
                                        KbSpace space,
                                        Long userId,
                                        KbRole rawSpaceRole,
                                        KbRole docMemberRole) {
        boolean active = !permissionService.isArchived(space);
        KbRole effectiveRole = permissionService.resolveEffectiveDocRole(space, rawSpaceRole, docMemberRole);
        boolean canEdit = active && effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT);
        boolean canDelete = canDeleteNode(active, rawSpaceRole, effectiveRole, userId, doc);
        boolean canShare = canManageDoc(active, rawSpaceRole, effectiveRole, userId, doc);
        boolean canWithdraw = canShare && Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus());

        Map<Long, String> userNames = resolveNodeUserNames(List.of(doc));
        List<KbDocAttachmentVo> attachments = attachmentService
                .listAttachedBusinessViews(KbBusinessTypes.KB_DOC, doc.getId())
                .stream()
                .map(v -> new KbDocAttachmentVo(v.id(), v.fileName(), v.contentType(), v.sizeBytes()))
                .toList();

        KbDocDetailVo vo = new KbDocDetailVo();
        vo.setId(doc.getId());
        vo.setSpaceId(doc.getSpaceId());
        vo.setParentId(doc.getParentId());
        vo.setAncestors(doc.getAncestors());
        vo.setNodeType(doc.getNodeType());
        vo.setTitle(doc.getTitle());
        vo.setContent(doc.getContent());
        vo.setStatus(doc.getStatus());
        vo.setSortNo(doc.getSortNo());
        vo.setCreatedBy(doc.getCreatedBy());
        vo.setCreatedByName(userNames.get(doc.getCreatedBy()));
        vo.setUpdatedBy(doc.getUpdatedBy());
        vo.setUpdatedByName(userNames.get(doc.getUpdatedBy()));
        vo.setPublishTime(doc.getPublishTime());
        vo.setCreateTime(doc.getCreateTime());
        vo.setUpdateTime(doc.getUpdateTime());
        vo.setMyRole(effectiveRole != null ? effectiveRole.name() : null);
        vo.setCanEdit(canEdit);
        vo.setCanDelete(canDelete);
        vo.setCanShare(canShare);
        vo.setCanWithdraw(canWithdraw);
        vo.setAttachments(attachments);
        return vo;
    }

    private boolean canDeleteNode(boolean active,
                                  KbRole rawSpaceRole,
                                  KbRole effectiveRole,
                                  Long userId,
                                  KbDoc node) {
        return active && (rawSpaceRole == KbRole.ADMIN
                || (effectiveRole != null && effectiveRole.atLeast(KbRole.EDIT)
                && userId.equals(node.getCreatedBy())));
    }

    private List<KbMemberVo> toMemberVos(List<MemberRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = new HashSet<>();
        Set<Long> deptIds = new HashSet<>();
        for (MemberRow row : rows) {
            if (KbTargetType.USER.name().equals(row.targetType())) {
                userIds.add(row.targetId());
            } else if (KbTargetType.DEPT.name().equals(row.targetType())) {
                deptIds.add(row.targetId());
            }
        }
        Map<Long, String> userNames = resolveUserNames(userIds);
        Map<Long, String> deptNames = deptIds.isEmpty()
                ? Map.of()
                : userDeptMapper.selectDeptRefs(deptIds).stream()
                .collect(Collectors.toMap(KbDeptRefVo::getId, KbDeptRefVo::getName, (a, b) -> a));

        List<KbMemberVo> result = new ArrayList<>(rows.size());
        for (MemberRow row : rows) {
            String targetName = KbTargetType.USER.name().equals(row.targetType())
                    ? userNames.get(row.targetId())
                    : deptNames.get(row.targetId());
            result.add(toMemberVo(row.id(), row.targetType(), row.targetId(),
                    targetName, row.role(), row.createTime(), row.updateTime()));
        }
        return result;
    }

    private KbMemberVo toMemberVo(Long id, String targetType, Long targetId,
                                  String targetName, String role,
                                  java.util.Date createTime, java.util.Date updateTime) {
        KbMemberVo vo = new KbMemberVo();
        vo.setId(id);
        vo.setTargetType(targetType);
        vo.setTargetId(targetId);
        vo.setTargetName(targetName);
        vo.setRole(role);
        vo.setCreateTime(createTime);
        vo.setUpdateTime(updateTime);
        return vo;
    }

    private record MemberRow(Long id, String targetType, Long targetId, String role,
                             java.util.Date createTime, java.util.Date updateTime) {
    }
}
