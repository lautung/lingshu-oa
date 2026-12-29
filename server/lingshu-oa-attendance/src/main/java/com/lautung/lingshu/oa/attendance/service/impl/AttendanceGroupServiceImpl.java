package com.lautung.lingshu.oa.attendance.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupMemberRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceGroupRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceShiftRepository;
import com.lautung.lingshu.oa.attendance.repository.AttendanceUserRepository;
import com.lautung.lingshu.oa.attendance.service.AttendanceGroupService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroup;
import com.lautung.lingshu.oa.model.attendance.AttendanceGroupMember;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupSaveRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupUpdateRequest;
import com.lautung.lingshu.oa.vo.attendance.AttendanceGroupVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceMemberVo;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 考勤组 CRUD 实现（#278，ADR 0073；#450 四层波，ADR 0086）。
 *
 * <p>成员替换语义对齐 #249 的 postIds 约定：save 缺省与空列表都建空组；
 * update 缺省保留、显式列表（含空列表）整体替换。成员必须存在且启用
 * （attendance 自有 repository 读 sys_user，不依赖 auth）；一人最多一组先查后插，
 * 并发漏网由 {@code uk_attendance_member_user} 兜底并翻译成同一文案（ADR 0042 同族）。
 * 成员移除与组删除都硬删关系行，审计走操作日志。
 */
@Service
public class AttendanceGroupServiceImpl implements AttendanceGroupService {

    private final AttendanceGroupRepository groupRepository;

    private final AttendanceGroupMemberRepository memberRepository;

    private final AttendanceShiftRepository shiftRepository;

    private final AttendanceUserRepository userRepository;

    public AttendanceGroupServiceImpl(AttendanceGroupRepository groupRepository,
                                      AttendanceGroupMemberRepository memberRepository,
                                      AttendanceShiftRepository shiftRepository,
                                      AttendanceUserRepository userRepository) {
        this.groupRepository = groupRepository;
        this.memberRepository = memberRepository;
        this.shiftRepository = shiftRepository;
        this.userRepository = userRepository;
    }

    @Override
    public IPage<AttendanceGroupVo> page(Page<AttendanceGroupVo> page,
                                         AttendanceGroupQueryVo query) {
        return groupRepository.pageGroups(page,
                StringUtils.hasText(query.getName()) ? query.getName() : null);
    }

    @Override
    public List<SysUser> userOptions() {
        return userRepository.listEnabledOrderedByUsername();
    }

    @Override
    @Transactional
    public void saveGroup(AttendanceGroupSaveRequest request) {
        ensureShiftExists(request.getShiftId());
        AttendanceGroup group = request.toEntity();
        group.setWorkdays(canonicalWorkdays(request.getWorkdays()));
        groupRepository.save(group);
        replaceMembers(group.getId(), request.memberUserIdsOrEmpty(), group.getId());
    }

    @Override
    @Transactional
    public void updateGroup(AttendanceGroupUpdateRequest request) {
        AttendanceGroup existing = groupRepository.getById(request.getId());
        if (existing == null) {
            throw new BusinessException(201, "考勤组不存在");
        }
        if (request.getShiftId() != null) {
            ensureShiftExists(request.getShiftId());
        }
        AttendanceGroup group = request.toEntity();
        if (request.getWorkdays() != null) {
            group.setWorkdays(canonicalWorkdays(request.getWorkdays()));
        }
        if (!groupRepository.updateById(group)) {
            throw new BusinessException(201, "考勤组不存在");
        }
        if (request.hasMemberUserIds()) {
            replaceMembers(request.getId(), request.memberUserIdsOrEmpty(), request.getId());
        }
    }

    @Override
    @Transactional
    public void removeGroup(Long id) {
        groupRepository.removeById(id);
        // 成员是纯关系表：组没了关系行也没意义，硬删不留孤儿行。
        memberRepository.deleteByGroupId(id);
    }

    @Override
    public List<AttendanceMemberVo> findMembers(Long groupId) {
        return memberRepository.listMemberRows(groupId);
    }

    private void replaceMembers(Long groupId, List<Long> memberUserIds, Long ownGroupId) {
        Set<Long> userIds = new LinkedHashSet<>(
                memberUserIds == null ? List.of() : memberUserIds);
        if (userIds.isEmpty()) {
            memberRepository.deleteByGroupId(groupId);
            return;
        }

        List<SysUser> users = userRepository.listByIds(userIds);
        List<Long> enabled = users.stream()
                .filter(user -> user.getStatus() != null && user.getStatus() == 1)
                .map(SysUser::getId)
                .toList();
        if (enabled.size() != userIds.size()) {
            throw new BusinessException(201, "考勤成员不存在或已停用");
        }

        if (memberRepository.countByUserIdsExcludingGroup(userIds, ownGroupId) > 0) {
            throw new BusinessException(201, "该用户已加入其他考勤组");
        }

        memberRepository.deleteByGroupId(groupId);
        List<AttendanceGroupMember> members = userIds.stream()
                .map(userId -> {
                    AttendanceGroupMember member = new AttendanceGroupMember();
                    member.setGroupId(groupId);
                    member.setUserId(userId);
                    return member;
                })
                .toList();
        try {
            memberRepository.saveAll(members);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(201, "该用户已加入其他考勤组");
        }
    }

    private void ensureShiftExists(Long shiftId) {
        // 班次存在性由本域 repository 直读（软删行不算存在），不再绕道 service。
        if (shiftRepository.getById(shiftId) == null) {
            throw new BusinessException(201, "绑定的班次不存在");
        }
    }

    private String canonicalWorkdays(List<Integer> workdays) {
        if (workdays == null || workdays.isEmpty()) {
            throw new BusinessException(201, "每周工作日不能为空");
        }
        for (Integer day : workdays) {
            if (day == null || day < 1 || day > 7) {
                throw new BusinessException(201, "每周工作日不合法");
            }
        }
        return workdays.stream().distinct().sorted()
                .map(String::valueOf)
                .collect(Collectors.joining(","));
    }
}
