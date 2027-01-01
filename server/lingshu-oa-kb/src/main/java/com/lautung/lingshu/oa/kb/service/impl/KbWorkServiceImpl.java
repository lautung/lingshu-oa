package com.lautung.lingshu.oa.kb.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.kb.service.KbImageService;
import com.lautung.lingshu.oa.kb.service.KbWorkService;
import com.lautung.lingshu.oa.kb.support.KbContentSanitizer;
import com.lautung.lingshu.oa.kb.version.service.KbDocVersionService;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 办事面知识库协同实现（#393，ADR 0081；持久化经 Repository，#454 ADR 0086）。
 */
@Service
public class KbWorkServiceImpl implements KbWorkService {

    private static final int MAX_TREE_DEPTH = 8;
    private static final int STATUS_DRAFT = 0;
    private static final int STATUS_ACTIVE = 1;
    /** 编辑基线冲突的命名拒绝（#648，ADR 0110）：客户端按此稳定文案识别冲突并保留本地修改。 */
    static final String REVISION_CONFLICT_MESSAGE = "文档已被他人修改，请对比后再保存";

    private final KbSpaceRepository spaceRepository;
    private final KbSpaceMemberRepository spaceMemberRepository;
    private final KbDocRepository docRepository;
    private final KbDocMemberRepository docMemberRepository;
    private final KbUserDeptRepository userDeptRepository;
    private final KbPermissionService permissionService;
    private final KbContentSanitizer contentSanitizer;
    private final KbImageService imageService;
    private final AttachmentService attachmentService;
    private final KbDocVersionService versionService;

    /**
     * 结构写的事务边界（#398）：引导读必须在事务<em>外</em>完成，事务内第一条 DB 语句才是
     * {@code kb_space} 行锁——先普通读会定格 InnoDB {@code REPEATABLE READ} 的读视图，
     * 锁后重读仍拿旧快照，锁等于没加（CODING_STANDARDS 并发节）。
     */
    private final TransactionTemplate transactions;

    public KbWorkServiceImpl(KbSpaceRepository spaceRepository,
                             KbSpaceMemberRepository spaceMemberRepository,
                             KbDocRepository docRepository,
                             KbDocMemberRepository docMemberRepository,
                             KbUserDeptRepository userDeptRepository,
                             KbPermissionService permissionService,
                             KbContentSanitizer contentSanitizer,
                             KbImageService imageService,
                             AttachmentService attachmentService,
                             KbDocVersionService versionService,
                             PlatformTransactionManager transactionManager) {
        this.spaceRepository = spaceRepository;
        this.spaceMemberRepository = spaceMemberRepository;
        this.docRepository = docRepository;
        this.docMemberRepository = docMemberRepository;
        this.userDeptRepository = userDeptRepository;
        this.permissionService = permissionService;
        this.contentSanitizer = contentSanitizer;
        this.imageService = imageService;
        this.attachmentService = attachmentService;
        this.versionService = versionService;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<KbSpaceVo> listVisibleSpaces(Long userId) {
        Long deptId = permissionService.resolveUserDeptId(userId);
        List<KbSpace> allSpaces = spaceRepository.listOrdered();
        if (allSpaces.isEmpty()) {
            return List.of();
        }
        Set<Long> sharedSpaceIds = new HashSet<>(docRepository.listSpaceIdsWithSharedDocs(userId, deptId));
        Set<Long> ownerIds = allSpaces.stream().map(KbSpace::getOwnerId).collect(Collectors.toSet());
        Map<Long, String> ownerNames = resolveUserNames(ownerIds);
        // 一次批量加载全部空间协作者（#507）：逐空间查询会随空间数放大成 2N 次。
        Map<Long, List<KbSpaceMember>> membersBySpace = spaceMemberRepository
                .listBySpaceIds(allSpaces.stream().map(KbSpace::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(KbSpaceMember::getSpaceId));

        List<KbSpaceVo> visible = new ArrayList<>();
        for (KbSpace space : allSpaces) {
            List<KbSpaceMember> members = membersBySpace.getOrDefault(space.getId(), List.of());
            KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space, members);
            KbRole effectiveRole = permissionService.resolveEffectiveSpaceRole(space, rawSpaceRole);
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
            // myRole 给原始角色（#398）：归档降级只影响「能不能写」，不该让空间管理员在前端
            // 丢掉管理标志——否则他连只读的协作者抽屉都打不开。写能力由页面按 status + myRole
            // 组合判定（canEditInSpace 已判 status），服务端各写路径自己 recheck 归档。
            vo.setMyRole(rawSpaceRole != null ? rawSpaceRole.name() : null);
            vo.setCreateTime(space.getCreateTime());
            vo.setUpdateTime(space.getUpdateTime());
            visible.add(vo);
        }
        return visible;
    }

    @Override
    public List<KbUserRefVo> listEnabledUsers() {
        return userDeptRepository.listEnabledUserRefs();
    }

    @Override
    public List<KbDeptRefVo> listEnabledDepts() {
        return userDeptRepository.listEnabledDeptRefs();
    }

    @Override
    public List<KbMemberVo> listSpaceMembers(Long userId, Long spaceId) {
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawRole != KbRole.ADMIN) {
            throw forbidden();
        }
        List<KbSpaceMember> members = spaceMemberRepository.listBySpaceIdOrderById(spaceId);
        return toMemberVos(members.stream().map(m -> new MemberRow(
                m.getId(), m.getTargetType(), m.getTargetId(), m.getRole(), m.getCreateTime(), m.getUpdateTime()
        )).toList());
    }

    @Override
    @Transactional
    public KbMemberVo upsertSpaceMember(Long userId, Long spaceId, KbMemberRequest request) {
        // 静态值域校验先于拿锁（#506；HTTP 侧由 DTO @Valid 前置）。
        KbTargetType targetType = requireTargetType(request.getTargetType());
        KbRole role = KbRole.fromCode(request.getRole());
        if (role == null) {
            throw new BusinessException(201, "协作者角色不合法");
        }
        // 首条 DB 语句即空间行锁（#398）：协作者增删改要串行，否则「最后一名管理员」守卫
        // 与并发降级/删除会双双通过，空间失去管理员。
        KbSpace space = requireSpaceForUpdate(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawRole != KbRole.ADMIN) {
            throw forbidden();
        }
        requireActiveSpace(space);

        String targetName = requireAliveTarget(targetType, request.getTargetId());

        KbSpaceMember existing = spaceMemberRepository
                .findBySpaceAndTarget(spaceId, targetType.name(), request.getTargetId())
                .orElse(null);
        if (existing != null) {
            if (KbRole.ADMIN.name().equals(existing.getRole()) && role != KbRole.ADMIN) {
                requireAnotherAdminExists(spaceId, existing.getId());
            }
            existing.setRole(role.name());
            spaceMemberRepository.updateById(existing);
            return toMemberVo(existing.getId(), existing.getTargetType(), existing.getTargetId(),
                    targetName, existing.getRole(), existing.getCreateTime(), existing.getUpdateTime());
        }

        KbSpaceMember member = new KbSpaceMember();
        member.setSpaceId(spaceId);
        member.setTargetType(targetType.name());
        member.setTargetId(request.getTargetId());
        member.setRole(role.name());
        try {
            spaceMemberRepository.save(member);
        } catch (DuplicateKeyException duplicate) {
            // 空间锁已串行化同空间写；唯一索引冲突仅作最后兜底，翻译为命名 201（#506）。
            throw new BusinessException(201, "空间协作者已存在");
        }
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

        KbSpaceMember member = spaceMemberRepository.getById(memberId);
        if (member == null || !spaceId.equals(member.getSpaceId())) {
            throw new BusinessException(201, "空间协作者不存在");
        }
        if (KbRole.ADMIN.name().equals(member.getRole())) {
            requireAnotherAdminExists(spaceId, member.getId());
        }
        spaceMemberRepository.removeById(memberId);
    }

    @Override
    public List<KbMemberVo> listDocMembers(Long userId, Long docId) {
        KbDoc doc = requireDocNode(docId);
        KbSpace space = requireSpace(doc.getSpaceId());
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        List<KbDocMember> members = docMemberRepository.listByDocIdOrderById(docId);
        return toMemberVos(members.stream().map(m -> new MemberRow(
                m.getId(), m.getTargetType(), m.getTargetId(), m.getRole(), m.getCreateTime(), m.getUpdateTime()
        )).toList());
    }

    @Override
    public KbMemberVo upsertDocMember(Long userId, Long docId, KbMemberRequest request) {
        // 静态值域校验先于拿锁（#506；HTTP 侧由 DTO @Valid 前置）。
        KbTargetType targetType = requireTargetType(request.getTargetType());
        KbRole role = KbRole.fromCode(request.getRole());
        if (role == null) {
            throw new BusinessException(201, "协作者角色不合法");
        }
        if (role == KbRole.ADMIN) {
            throw new BusinessException(201, "文档协作者仅支持 READ 或 EDIT");
        }
        // 引导读留事务外（#506）：事务内首条 DB 语句必须是空间行锁。
        Long spaceId = spaceIdOfDoc(docId, "目录不支持单独设置文档协作者");
        return transactions.execute(status -> applyUpsertDocMember(
                userId, docId, spaceId, targetType, role, request.getTargetId()));
    }

    /** 文档协作者 upsert 事务体：锁空间行 → 重读文档 → 权限判定 → 唯一索引兜底（#506）。 */
    private KbMemberVo applyUpsertDocMember(Long userId, Long docId, Long spaceId,
                                            KbTargetType targetType, KbRole role, Long targetId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDocNode(docId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        requireActiveSpace(space);

        String targetName = requireAliveTarget(targetType, targetId);

        KbDocMember existing = docMemberRepository
                .findByDocAndTarget(docId, targetType.name(), targetId)
                .orElse(null);
        if (existing != null) {
            existing.setRole(role.name());
            docMemberRepository.updateById(existing);
            return toMemberVo(existing.getId(), existing.getTargetType(), existing.getTargetId(),
                    targetName, existing.getRole(), existing.getCreateTime(), existing.getUpdateTime());
        }

        KbDocMember member = new KbDocMember();
        member.setDocId(docId);
        member.setTargetType(targetType.name());
        member.setTargetId(targetId);
        member.setRole(role.name());
        try {
            docMemberRepository.save(member);
        } catch (DuplicateKeyException duplicate) {
            // 空间锁已串行化同空间写；uk_kb_doc_member 冲突仅作最后兜底，翻译为命名 201（#506）。
            throw new BusinessException(201, "文档协作者已存在");
        }
        return toMemberVo(member.getId(), member.getTargetType(), member.getTargetId(),
                targetName, member.getRole(), member.getCreateTime(), member.getUpdateTime());
    }

    @Override
    public void removeDocMember(Long userId, Long docId, Long memberId) {
        Long spaceId = spaceIdOfDoc(docId, "目录不支持单独设置文档协作者");
        transactions.executeWithoutResult(status -> applyRemoveDocMember(userId, docId, spaceId, memberId));
    }

    /** 移除文档协作者事务体：锁空间行 → 重读文档 → 权限判定 → 删除行（#506）。 */
    private void applyRemoveDocMember(Long userId, Long docId, Long spaceId, Long memberId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDocNode(docId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        requireDocMemberManager(userId, doc, space, rawSpaceRole);
        requireActiveSpace(space);

        KbDocMember member = docMemberRepository.getById(memberId);
        if (member == null || !docId.equals(member.getDocId())) {
            throw new BusinessException(201, "文档协作者不存在");
        }
        if (!docMemberRepository.removeById(memberId)) {
            throw new BusinessException(201, "文档协作者不存在");
        }
    }

    @Override
    public List<KbDocTreeNodeVo> getTree(Long userId, Long spaceId) {
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);

        List<KbDoc> allNodes = docRepository.listTreeNodesBySpace(spaceId);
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
        boolean hasSharedDoc = docRepository.listSpaceIdsWithSharedDocs(userId, deptId).contains(spaceId);
        if (rawSpaceRole == null && !hasSharedDoc) {
            throw forbidden();
        }
        if (keyword == null || keyword.trim().isEmpty()) {
            return List.of();
        }

        String pattern = "%" + escapeLike(keyword.trim()) + "%";
        List<KbDoc> matches = docRepository.searchByTitle(spaceId, pattern);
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
            KbDoc parent = docRepository.getById(parentId);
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
        docRepository.save(folder);

        Map<Long, String> userNames = resolveNodeUserNames(List.of(folder));
        return toTreeNodeVo(folder, space, userId, rawSpaceRole, null, userNames);
    }

    @Override
    public KbDocTreeNodeVo updateFolder(Long userId, KbFolderUpdateRequest request) {
        // 引导读留在事务外（#398）：事务内首条 DB 语句必须是 kb_space 行锁。
        Long spaceId = spaceIdOfFolder(request.getId());
        Long folderId = transactions.execute(status -> applyFolderUpdate(
                userId, request.getId(), request.getTitle(), request.getSortNo(), spaceId));
        NodeView view = nodeViewOf(spaceId, folderId, userId);
        return toTreeNodeVo(view.node(), view.space(), userId, view.rawSpaceRole(),
                view.docMemberRole(), view.userNames());
    }

    /**
     * 改目录事务体：锁空间行 → 重读目录 → 只 set 标题/排序（#398）。
     *
     * <p>整行 {@code updateById} 会把引导前读到的旧 {@code parent_id/ancestors} 写回，正好回滚
     * 并发 {@code moveNode} 刚做的搬迁（真库已复现），所以这里只覆盖用户可见的两列。
     */
    private Long applyFolderUpdate(Long userId, Long folderId, String title, Integer sortNo,
                                   Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc folder = requireAliveFolder(folderId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        if (rawSpaceRole == null || !rawSpaceRole.atLeast(KbRole.EDIT)) {
            throw forbidden();
        }
        requireActiveSpace(space);

        int changed = docRepository.updateFolderDisplay(
                folder.getId(), space.getId(), title.trim(),
                sortNo == null ? folder.getSortNo() : sortNo, userId);
        if (changed == 0) {
            throw new BusinessException(201, "目录不存在或已被删除");
        }
        return folderId;
    }

    @Override
    public KbDocTreeNodeVo moveNode(Long userId, Long nodeId, KbNodeMoveRequest request) {
        // 引导读只为拿 space_id，必须留在事务<em>外</em>（#398）：事务内的第一条 DB 语句要是
        // kb_space 行锁，否则普通读先定格 REPEATABLE READ 读视图，锁后重读仍是旧树形。
        Long spaceId = spaceIdOfNode(nodeId);
        Long movedId = transactions.execute(status -> applyMove(userId, nodeId,
                request.getTargetParentId(), request.getSortNo(), spaceId));
        NodeView view = nodeViewOf(spaceId, movedId, userId);
        return toTreeNodeVo(view.node(), view.space(), userId, view.rawSpaceRole(),
                view.docMemberRole(), view.userNames());
    }

    /**
     * 移动事务体：首条 DB 语句锁空间行，锁后重读节点与目标父目录，按最新树形判定深度与成环。
     *
     * <p>写回只覆盖结构列（{@code parent_id/ancestors/sort_no}）并带存活条件——整行
     * {@code updateById} 会把引导前读到的旧正文明细一并写回，覆盖并发的 {@code updateDoc}（#398）。
     */
    private Long applyMove(Long userId, Long nodeId, Long targetParentIdRaw, Integer sortNo,
                           Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc node = requireAliveNode(nodeId);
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

        long targetParentId = targetParentIdRaw == null ? 0L : targetParentIdRaw;
        String newAncestors;
        if (targetParentId == 0L) {
            newAncestors = ",0,";
        } else {
            if (nodeId.equals(targetParentId)) {
                throw new BusinessException(201, "不能将节点移动到自身下");
            }
            KbDoc targetParent = docRepository.getById(targetParentId);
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
            List<KbDoc> descendants = docRepository.listSubtreeNodes(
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
        // 只写结构列（#398）：整行回写会用引导前读到的旧 content 覆盖并发编辑。
        int changed = docRepository.updateNodeStructure(
                nodeId, space.getId(), targetParentId, newAncestors,
                sortNo == null ? node.getSortNo() : sortNo, userId);
        if (changed == 0) {
            throw new BusinessException(201, "节点不存在或已被删除");
        }

        if (KbNodeType.FOLDER.name().equals(node.getNodeType())
                && !oldChildPrefix.equals(newChildPrefix)) {
            docRepository.replaceSubtreeAncestors(
                    space.getId(), oldChildPrefix, newChildPrefix, escapeLike(oldChildPrefix) + "%");
        }
        return nodeId;
    }

    @Override
    public void removeFolder(Long userId, Long folderId) {
        // 引导读留在事务外（#398）：事务内首句锁空间行后，「是否还有子节点」才基于最新树形。
        Long spaceId = spaceIdOfFolder(folderId);
        transactions.executeWithoutResult(status -> applyFolderRemoval(userId, folderId, spaceId));
    }

    /** 删目录事务体：锁空间行 → 重读目录 → 空目录判定 → CAS 软删（#398）。 */
    private void applyFolderRemoval(Long userId, Long folderId, Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc folder = requireAliveFolder(folderId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        boolean canDelete = rawSpaceRole == KbRole.ADMIN
                || (rawSpaceRole == KbRole.EDIT && userId.equals(folder.getCreatedBy()));
        if (!canDelete) {
            throw forbidden();
        }
        requireActiveSpace(space);

        if (docRepository.countAliveChildren(folderId) > 0) {
            throw new BusinessException(201, "目录下仍有子节点，无法删除");
        }
        int removed = docRepository.softDeleteFolder(
                folderId, space.getId(), KbNodeType.FOLDER.name());
        if (removed == 0) {
            throw new BusinessException(201, "目录不存在或已被删除");
        }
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
        // 静态值域校验先于拿锁（#506；HTTP 侧由 DTO @Valid 前置）。
        int targetStatus = request.getStatus() == null ? STATUS_DRAFT : request.getStatus();
        if (targetStatus != STATUS_DRAFT && targetStatus != STATUS_ACTIVE) {
            throw new BusinessException(201, "文档状态不合法");
        }
        // 首条 DB 语句即空间行锁（#398）：与 createFolder/moveNode 串行，父目录的深度与存在性
        // 判定不会读到并发移动之前的旧树形；也让「后台删空间」与建子节点在同一把锁上串行。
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
            KbDoc parent = docRepository.getById(parentId);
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
        // 首次写入即编辑基线 1（#648，ADR 0110）：后续每次写标题/正文 +1；current_version 由快照推进。
        doc.setRevision(1);
        doc.setCurrentVersion(0);
        if (targetStatus == STATUS_ACTIVE) {
            doc.setPublishTime(LocalDateTime.now());
        }
        docRepository.save(doc);

        imageService.rebind(userId, doc.getId(), contentSanitizer.imageIds(sanitized));
        // 发布入口之一（D2）：直接发布时在同一事务内经唯一写入点写 V1 快照。
        publishSnapshot(userId, docRepository.getById(doc.getId()));
        KbDoc saved = docRepository.getById(doc.getId());
        return toDocDetailVo(saved != null ? saved : doc, space, userId, rawSpaceRole, null);
    }

    @Override
    public KbDocDetailVo updateDoc(Long userId, KbDocUpdateRequest request) {
        // 静态值域校验先于拿锁（#506；HTTP 侧由 DTO @Valid 前置）。
        if (request.getStatus() != null
                && request.getStatus() != STATUS_DRAFT && request.getStatus() != STATUS_ACTIVE) {
            throw new BusinessException(201, "文档状态不合法");
        }
        // 引导读留事务外（#398/#506）：事务内首条 DB 语句必须是空间行锁。
        Long spaceId = spaceIdOfDoc(request.getId(), "目录不支持文档正文操作");
        transactions.executeWithoutResult(status -> applyDocUpdate(userId, request, spaceId));
        return docDetailOf(spaceId, request.getId(), userId);
    }

    /**
     * 编辑事务体：锁空间行 → 重读文档 → 权限判定 → 只写编辑允许列（#506）。
     *
     * <p>整行 {@code updateById} 会把引导前读到的旧 {@code parent_id/ancestors/status/publish_time}
     * 写回，覆盖并发 {@code moveNode}/发布/撤回，所以写回收口为 {@code updateDocEditable} 列级更新。
     */
    private void applyDocUpdate(Long userId, KbDocUpdateRequest request, Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDoc(request.getId());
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

        int targetStatus = doc.getStatus() == null ? STATUS_DRAFT : doc.getStatus();
        LocalDateTime publishTime = doc.getPublishTime();
        if (request.getStatus() != null) {
            int requested = request.getStatus();
            if (Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus()) && requested == STATUS_DRAFT) {
                if (!userId.equals(doc.getCreatedBy()) && rawSpaceRole != KbRole.ADMIN) {
                    throw forbidden();
                }
                targetStatus = STATUS_DRAFT;
            } else if (Integer.valueOf(STATUS_DRAFT).equals(doc.getStatus()) && requested == STATUS_ACTIVE) {
                targetStatus = STATUS_ACTIVE;
                publishTime = LocalDateTime.now();
            }
        }

        String sanitized = contentSanitizer.sanitize(request.getContent());
        int sortNo = request.getSortNo() != null
                ? request.getSortNo()
                : (doc.getSortNo() == null ? 0 : doc.getSortNo());
        // 编辑基线校验先于写（#648，ADR 0068）：带了 baseRevision 且与锁后重读的 revision 不同即命名拒绝，
        // 此刻还没有任何列被写。空间行锁已把同空间全部文档写串行化，锁后读到的就是最新基线。
        Integer baseRevision = request.getBaseRevision();
        if (baseRevision != null && !baseRevision.equals(revisionOf(doc))) {
            throw new BusinessException(201, REVISION_CONFLICT_MESSAGE);
        }
        // CAS 列级更新（#506）：并发删文档命中 0 行即拒绝，且不覆盖并发移动/状态流转；
        // revision = revision + 1 推进编辑基线，baseRevision 作为 SQL 层兜底 CAS 条件（D3）。
        int changed = docRepository.updateDocEditable(
                doc.getId(), space.getId(), request.getTitle().trim(), sanitized,
                targetStatus, publishTime, sortNo, userId, baseRevision);
        if (changed == 0) {
            if (baseRevision != null) {
                throw new BusinessException(201, REVISION_CONFLICT_MESSAGE);
            }
            throw new BusinessException(201, "文档不存在或已被删除");
        }

        imageService.rebind(userId, doc.getId(), contentSanitizer.imageIds(sanitized));
        // 发布入口之二（D2）：草稿→发布与已发布原地编辑都在同一事务、图片重绑之后经唯一写入点判定。
        publishSnapshot(userId, docRepository.getById(doc.getId()));
    }

    @Override
    public KbDocDetailVo publishDoc(Long userId, Long docId) {
        Long spaceId = spaceIdOfDoc(docId, "目录不支持文档正文操作");
        transactions.executeWithoutResult(status -> applyPublish(userId, docId, spaceId));
        return docDetailOf(spaceId, docId, userId);
    }

    /** 发布事务体：锁空间行 → 重读 → 权限判定 → 只写 status/publish_time/updated_by（#506）。 */
    private void applyPublish(Long userId, Long docId, Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDoc(docId);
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

        LocalDateTime publishTime = doc.getPublishTime();
        if (!Integer.valueOf(STATUS_ACTIVE).equals(doc.getStatus())) {
            publishTime = LocalDateTime.now();
        }
        // 0 行即「并发删文档」（#398/#506）：静默成功会让前端以为已发布，实际节点已不在。
        if (docRepository.markDocPublished(doc.getId(), space.getId(), publishTime, userId) == 0) {
            throw new BusinessException(201, "文档不存在或已被删除");
        }
        // 发布入口之三（D2）：对已发布文档重复发布时摘要相同，不增版。
        publishSnapshot(userId, docRepository.getById(doc.getId()));
    }

    /**
     * 唯一发布写入点（#648，ADR 0110 / D2）：三条发布路径都在 {@code kb_space} 行锁事务内、
     * 文档写回与图片重绑之后调用；要不要写快照由 {@link KbDocVersionService#snapshotIfChanged} 一个人决定。
     * 传入的是写回后重读的文档行，正文即刚落库的消毒后正文。
     */
    private void publishSnapshot(Long userId, KbDoc doc) {
        if (doc == null) {
            return;
        }
        versionService.snapshotIfChanged(userId, doc, doc.getContent(),
                contentSanitizer.imageIds(doc.getContent()));
    }

    private static int revisionOf(KbDoc doc) {
        return doc.getRevision() == null ? 0 : doc.getRevision();
    }

    @Override
    public KbDocDetailVo withdrawDoc(Long userId, Long docId) {
        Long spaceId = spaceIdOfDoc(docId, "目录不支持文档正文操作");
        transactions.executeWithoutResult(status -> applyWithdraw(userId, docId, spaceId));
        return docDetailOf(spaceId, docId, userId);
    }

    /** 撤回事务体：锁空间行 → 重读 → 权限判定 → 只写 status/updated_by（#506）。 */
    private void applyWithdraw(Long userId, Long docId, Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDoc(docId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        // 归档先于有效角色（与 updateDoc/moveNode 一致，#398）：归档空间的有效角色已被降级为
        // READ，先判角色只会返回 205；这里统一成 201「空间已归档，当前为只读状态」。
        requireActiveSpace(space);
        // 撤回是写操作：作者/ADMIN 之外还要仍具备写权，否则被移出空间的作者可以把
        // 已发布文档打回草稿并读回正文（ADR 0081 §草稿隔离）。
        requireDocMemberManager(userId, doc, space, rawSpaceRole);

        // 0 行即「并发删文档」（#398/#506）：静默成功会把已删文档当成撤回成功返回详情。
        if (docRepository.markDocWithdrawn(doc.getId(), space.getId(), userId) == 0) {
            throw new BusinessException(201, "文档不存在或已被删除");
        }
    }

    @Override
    public void removeDoc(Long userId, Long docId) {
        Long spaceId = spaceIdOfDoc(docId, "目录不支持文档正文操作");
        transactions.executeWithoutResult(status -> applyRemoveDoc(userId, docId, spaceId));
    }

    /** 删除事务体：锁空间行 → 重读 → 权限判定 → CAS 软删并清理协作者/图片/附件（#506）。 */
    private void applyRemoveDoc(Long userId, Long docId, Long spaceId) {
        KbSpace space = requireSpaceForUpdate(spaceId);
        KbDoc doc = requireDoc(docId);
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

        if (docRepository.softDeleteDoc(doc.getId(), space.getId()) == 0) {
            throw new BusinessException(201, "文档不存在或已被删除");
        }
        docMemberRepository.deleteByDocId(doc.getId());
        imageService.deleteForDoc(doc.getId());
        attachmentService.softDeleteBusinessAttachments(KbBusinessTypes.KB_DOC, doc.getId());
        // 删文档 = 全部版本立即不可见（#648，ADR 0110）：kb.doc 与 kb.doc.version 两类附件行都置
        // DELETED，引用计数归零后对象在 afterCommit 物理删；版本行保留不删。
        versionService.softDeleteVersionAttachments(doc.getId());
    }

    private KbSpace requireSpace(Long spaceId) {
        KbSpace space = spaceRepository.getById(spaceId);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    /** 空间行锁定读（#398）：结构写路径的事务内首条 DB 语句，同空间写串行化。 */
    private KbSpace requireSpaceForUpdate(Long spaceId) {
        KbSpace space = spaceId == null
                ? null
                : spaceRepository.findByIdForUpdate(spaceId).orElse(null);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    /**
     * 事务外引导读：只取文档节点的空间 id（#506）。必须发生在事务之外，否则先定格
     * {@code REPEATABLE READ} 读视图，事务内的空间行锁再读也只会看到旧快照。
     *
     * @param folderMessage 目标节点不是文档而是目录时的 201 文案，按调用面保持既有口径
     */
    private Long spaceIdOfDoc(Long docId, String folderMessage) {
        KbDoc ref = docId == null ? null : docRepository.getById(docId);
        if (ref == null) {
            throw new BusinessException(201, "文档不存在");
        }
        if (!KbNodeType.DOC.name().equals(ref.getNodeType())) {
            throw new BusinessException(201, folderMessage);
        }
        return ref.getSpaceId();
    }

    /** 写事务提交后重新装配文档详情（读在事务外，不带锁）。 */
    private KbDocDetailVo docDetailOf(Long spaceId, Long docId, Long userId) {
        KbDoc doc = requireDoc(docId);
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = permissionService.resolveDocMemberRole(userId, deptId, docId);
        return toDocDetailVo(doc, space, userId, rawSpaceRole, docMemberRole);
    }

    /**
     * 事务外引导读：只取节点的空间 id（#398）。这条普通读必须发生在事务之外，否则它先定格
     * {@code REPEATABLE READ} 读视图，事务内的空间行锁再读也只会看到旧快照。
     */
    private Long spaceIdOfNode(Long nodeId) {
        KbDoc ref = nodeId == null ? null : docRepository.getById(nodeId);
        if (ref == null) {
            throw new BusinessException(201, "节点不存在");
        }
        return ref.getSpaceId();
    }

    /** 事务外引导读：只取目录的空间 id（#398），同 {@link #spaceIdOfNode}。 */
    private Long spaceIdOfFolder(Long folderId) {
        KbDoc ref = folderId == null ? null : docRepository.getById(folderId);
        if (ref == null || !KbNodeType.FOLDER.name().equals(ref.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        return ref.getSpaceId();
    }

    /** 事务内重读节点（锁后）：节点可能在引导读之后被并发删除。 */
    private KbDoc requireAliveNode(Long nodeId) {
        KbDoc node = nodeId == null ? null : docRepository.getById(nodeId);
        if (node == null) {
            throw new BusinessException(201, "节点不存在");
        }
        return node;
    }

    /** 事务内重读目录（锁后）：目录可能在引导读之后被并发删除或已被改成文档。 */
    private KbDoc requireAliveFolder(Long folderId) {
        KbDoc folder = folderId == null ? null : docRepository.getById(folderId);
        if (folder == null || !KbNodeType.FOLDER.name().equals(folder.getNodeType())) {
            throw new BusinessException(201, "目录不存在");
        }
        return folder;
    }

    /** 写事务提交后重新装配一个节点视图（读在事务外，不带锁）。 */
    private NodeView nodeViewOf(Long spaceId, Long nodeId, Long userId) {
        KbDoc node = requireAliveNode(nodeId);
        KbSpace space = requireSpace(spaceId);
        Long deptId = permissionService.resolveUserDeptId(userId);
        KbRole rawSpaceRole = permissionService.resolveRawSpaceRole(userId, deptId, space);
        KbRole docMemberRole = KbNodeType.DOC.name().equals(node.getNodeType())
                ? permissionService.resolveDocMemberRole(userId, deptId, nodeId)
                : null;
        Map<Long, String> userNames = resolveNodeUserNames(List.of(node));
        return new NodeView(node, space, rawSpaceRole, docMemberRole, userNames);
    }

    /** 结构写返回视图所需的一行上下文。 */
    private record NodeView(KbDoc node, KbSpace space, KbRole rawSpaceRole,
                            KbRole docMemberRole, Map<Long, String> userNames) {
    }

    private KbDoc requireDoc(Long docId) {
        KbDoc doc = docRepository.getById(docId);
        if (doc == null) {
            throw new BusinessException(201, "文档不存在");
        }
        if (!KbNodeType.DOC.name().equals(doc.getNodeType())) {
            throw new BusinessException(201, "目录不支持文档正文操作");
        }
        return doc;
    }

    private KbDoc requireDocNode(Long docId) {
        KbDoc doc = docRepository.getById(docId);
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
            if (!userDeptRepository.existsAliveUser(targetId)) {
                throw new BusinessException(201, "目标用户不存在或已删除");
            }
            List<KbUserRefVo> refs = userDeptRepository.listUserRefs(List.of(targetId));
            return refs.isEmpty() ? "" : refs.get(0).getDisplayName();
        }
        if (!userDeptRepository.existsAliveDept(targetId)) {
            throw new BusinessException(201, "目标部门不存在或已删除");
        }
        List<KbDeptRefVo> refs = userDeptRepository.listDeptRefs(List.of(targetId));
        return refs.isEmpty() ? "" : refs.get(0).getName();
    }

    private void requireAnotherAdminExists(Long spaceId, Long excludingMemberId) {
        long otherAdmins = spaceMemberRepository.countBySpaceAndRoleExcluding(
                spaceId, KbRole.ADMIN.name(), excludingMemberId);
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
        return userDeptRepository.listUserRefs(userIds).stream()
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
        vo.setCurrentVersion(doc.getCurrentVersion() == null ? 0 : doc.getCurrentVersion());
        vo.setRevision(revisionOf(doc));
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
                : userDeptRepository.listDeptRefs(deptIds).stream()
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
