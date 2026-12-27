package com.lautung.lingshu.oa.kb.service.impl;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.kb.repository.KbDocRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceMemberRepository;
import com.lautung.lingshu.oa.kb.repository.KbSpaceRepository;
import com.lautung.lingshu.oa.kb.repository.KbUserDeptRepository;
import com.lautung.lingshu.oa.kb.service.KbSpaceService;
import com.lautung.lingshu.oa.model.kb.KbRole;
import com.lautung.lingshu.oa.model.kb.KbSpace;
import com.lautung.lingshu.oa.model.kb.KbSpaceMember;
import com.lautung.lingshu.oa.model.kb.KbTargetType;
import com.lautung.lingshu.oa.model.kb.KbVisibility;
import com.lautung.lingshu.oa.vo.kb.KbSpaceSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 后台知识空间管理实现（#393，ADR 0081；持久化经 Repository，#454 ADR 0086）。
 */
@Service
public class KbSpaceServiceImpl implements KbSpaceService {

    private static final int STATUS_ACTIVE = 1;
    private static final int STATUS_ARCHIVED = 0;

    private final KbSpaceRepository spaceRepository;
    private final KbSpaceMemberRepository spaceMemberRepository;
    private final KbDocRepository docRepository;
    private final KbUserDeptRepository userDeptRepository;

    public KbSpaceServiceImpl(KbSpaceRepository spaceRepository,
                              KbSpaceMemberRepository spaceMemberRepository,
                              KbDocRepository docRepository,
                              KbUserDeptRepository userDeptRepository) {
        this.spaceRepository = spaceRepository;
        this.spaceMemberRepository = spaceMemberRepository;
        this.docRepository = docRepository;
        this.userDeptRepository = userDeptRepository;
    }

    @Override
    public List<KbSpaceVo> listAll() {
        List<KbSpace> spaces = spaceRepository.listOrdered();
        return toVos(spaces);
    }

    @Override
    @Transactional
    public KbSpaceVo save(Long currentUserId, KbSpaceSaveRequest request) {
        KbVisibility visibility = requireVisibility(request.getVisibility());
        Set<Long> adminIds = new LinkedHashSet<>();
        if (request.getAdminUserIds() != null) {
            for (Long uid : request.getAdminUserIds()) {
                if (uid != null) {
                    adminIds.add(uid);
                }
            }
        }
        if (adminIds.isEmpty()) {
            throw new BusinessException(201, "请至少指定一名空间管理员");
        }
        for (Long adminId : adminIds) {
            if (!userDeptRepository.existsAliveUser(adminId)) {
                throw new BusinessException(201, "指定的管理员用户不存在或已删除");
            }
        }

        Long ownerId = adminIds.contains(currentUserId)
                ? currentUserId
                : adminIds.iterator().next();

        KbSpace space = new KbSpace();
        space.setName(request.getName().trim());
        space.setDescription(trimToNull(request.getDescription()));
        space.setVisibility(visibility.name());
        space.setOwnerId(ownerId);
        space.setStatus(STATUS_ACTIVE);
        space.setSortNo(request.getSortNo() == null ? 0 : request.getSortNo());
        spaceRepository.save(space);

        for (Long adminId : adminIds) {
            KbSpaceMember member = new KbSpaceMember();
            member.setSpaceId(space.getId());
            member.setTargetType(KbTargetType.USER.name());
            member.setTargetId(adminId);
            member.setRole(KbRole.ADMIN.name());
            spaceMemberRepository.save(member);
        }

        return toVo(space, resolveOwnerName(ownerId));
    }

    @Override
    @Transactional
    public KbSpaceVo update(KbSpaceUpdateRequest request) {
        // 静态值域校验先于拿锁（#506；HTTP 侧由 DTO @Valid 前置）。
        KbVisibility visibility = requireVisibility(request.getVisibility());
        // 首条 DB 语句即空间行锁（#398）：与办事面的结构写在同一把锁上串行。
        KbSpace space = requireSpaceForUpdate(request.getId());
        String description = trimToNull(request.getDescription());
        int sortNo = request.getSortNo() != null
                ? request.getSortNo()
                : (space.getSortNo() == null ? 0 : space.getSortNo());
        // 列级显式 set（#506）：清空简介需要写入 NULL，updateById 的空值策略会跳过 description。
        int changed = spaceRepository.updateProfile(
                space.getId(), request.getName().trim(), description, visibility.name(), sortNo);
        if (changed == 0) {
            throw new BusinessException(201, "知识空间不存在");
        }
        KbSpace updated = spaceRepository.getById(space.getId());
        return toVo(updated, resolveOwnerName(updated.getOwnerId()));
    }

    @Override
    @Transactional
    public KbSpaceVo changeStatus(Long id, Integer status) {
        if (status == null || (status != STATUS_ACTIVE && status != STATUS_ARCHIVED)) {
            throw new BusinessException(201, "空间状态不合法");
        }
        // 归档/恢复同样先锁空间行（#398）：归档与结构写交错时，结构写读到的必须是最终状态。
        KbSpace space = requireSpaceForUpdate(id);
        space.setStatus(status);
        spaceRepository.updateById(space);
        return toVo(space, resolveOwnerName(space.getOwnerId()));
    }

    @Override
    @Transactional
    public void remove(Long id) {
        // 首条 DB 语句即空间行锁（#398）：否则「数存活节点 → 删空间」与并发的建子节点会双双
        // 通过，删掉一个刚有文档的空间，留下指向不存在空间的孤儿节点。
        requireSpaceForUpdate(id);
        if (docRepository.countAliveBySpace(id) > 0) {
            throw new BusinessException(201, "空间内仍有目录或文档，无法删除");
        }
        spaceMemberRepository.deleteBySpaceId(id);
        spaceRepository.removeById(id);
    }

    @Override
    public List<KbUserRefVo> listEnabledUsers() {
        return userDeptRepository.listEnabledUserRefs();
    }

    private KbSpace requireSpace(Long id) {
        KbSpace space = spaceRepository.getById(id);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    /** 空间行锁定读（#398）：删/改空间的事务内首条 DB 语句，与办事面结构写同一把锁。 */
    private KbSpace requireSpaceForUpdate(Long id) {
        KbSpace space = id == null ? null : spaceRepository.findByIdForUpdate(id).orElse(null);
        if (space == null) {
            throw new BusinessException(201, "知识空间不存在");
        }
        return space;
    }

    private KbVisibility requireVisibility(String code) {
        KbVisibility visibility = KbVisibility.fromCode(code);
        if (visibility == null) {
            throw new BusinessException(201, "空间可见范围不合法");
        }
        return visibility;
    }

    private List<KbSpaceVo> toVos(List<KbSpace> spaces) {
        if (spaces.isEmpty()) {
            return List.of();
        }
        Set<Long> ownerIds = spaces.stream()
                .map(KbSpace::getOwnerId)
                .collect(Collectors.toSet());
        Map<Long, String> ownerNames = userDeptRepository.listUserRefs(ownerIds).stream()
                .collect(Collectors.toMap(KbUserRefVo::getId, KbUserRefVo::getDisplayName, (a, b) -> a));
        Map<Long, Long> docCounts = docRepository.countAliveBySpaces(
                spaces.stream().map(KbSpace::getId).toList());
        List<KbSpaceVo> result = new ArrayList<>(spaces.size());
        for (KbSpace space : spaces) {
            result.add(toVo(space, ownerNames.get(space.getOwnerId()),
                    docCounts.getOrDefault(space.getId(), 0L) == 0));
        }
        return result;
    }

    private KbSpaceVo toVo(KbSpace space, String ownerName) {
        return toVo(space, ownerName, docRepository.countAliveBySpace(space.getId()) == 0);
    }

    private KbSpaceVo toVo(KbSpace space, String ownerName, boolean empty) {
        KbSpaceVo vo = new KbSpaceVo();
        vo.setId(space.getId());
        vo.setName(space.getName());
        vo.setDescription(space.getDescription());
        vo.setVisibility(space.getVisibility());
        vo.setOwnerId(space.getOwnerId());
        vo.setOwnerName(ownerName);
        vo.setStatus(space.getStatus());
        vo.setSortNo(space.getSortNo());
        vo.setEmpty(empty);
        vo.setCreateTime(space.getCreateTime());
        vo.setUpdateTime(space.getUpdateTime());
        return vo;
    }

    private String resolveOwnerName(Long ownerId) {
        if (ownerId == null) {
            return null;
        }
        List<KbUserRefVo> refs = userDeptRepository.listUserRefs(List.of(ownerId));
        return refs.isEmpty() ? null : refs.get(0).getDisplayName();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
