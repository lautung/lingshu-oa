package com.lautung.lingshu.oa.auth.service.impl;

import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePort;
import com.lautung.lingshu.oa.auth.archive.EmployeeArchivePorts;
import com.lautung.lingshu.oa.auth.repository.SysDeptRepository;
import com.lautung.lingshu.oa.auth.repository.SysUserRepository;
import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.vo.system.SysUserOptionVo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 部门维护（#247）。ancestors 的唯一写入点：新增按父级路径拼出 {@code ,0,id,} 形状，
 * 移动时把旧前缀整体换成新前缀，子树的相对后缀不变，所以一次前缀替换就是整棵子树重算。
 * 持久化经 Repository（#455，ADR 0086）。
 */
@Service
public class SysDeptServiceImpl implements SysDeptService {

    private static final long ROOT_PARENT_ID = 0L;

    private final SysDeptRepository deptRepository;

    private final SysUserRepository userRepository;

    /** 人事档案引用端口（#376，ADR 0071）：hr 未装配时按无引用处理。 */
    private final ObjectProvider<EmployeeArchivePort> employeeArchivePort;

    public SysDeptServiceImpl(SysDeptRepository deptRepository,
                              SysUserRepository userRepository,
                              ObjectProvider<EmployeeArchivePort> employeeArchivePort) {
        this.deptRepository = deptRepository;
        this.userRepository = userRepository;
        this.employeeArchivePort = employeeArchivePort;
    }

    @Override
    public List<SysDept> findTree() {
        List<SysDept> all = deptRepository.findAllOrdered();
        return buildTree(all);
    }

    @Override
    public List<Long> findSubtreeIds(Long deptId) {
        // 已删/不存在的部门没有可选子树：返回空集让调用方得到零行，而不是整表。
        if (deptId == null || getById(deptId) == null) {
            return List.of();
        }
        return deptRepository.selectSubtreeIds(deptId);
    }

    @Override
    @Transactional
    public void saveDept(SysDept dept) {
        Long parentId = dept.getParentId() == null ? ROOT_PARENT_ID : dept.getParentId();
        String parentPath = validateParent(parentId, null);
        dept.setParentId(parentId);
        dept.setAncestors(null);
        if (dept.getStatus() == null) {
            dept.setStatus(1);
        }
        if (!deptRepository.save(dept)) {
            throw new BusinessException(201, "部门保存失败");
        }
        SysDept path = new SysDept();
        path.setId(dept.getId());
        path.setAncestors(parentPath + dept.getId() + ",");
        if (!deptRepository.updateById(path)) {
            throw new BusinessException(201, "部门保存失败");
        }
        dept.setAncestors(path.getAncestors());
    }

    @Override
    @Transactional
    public void updateDept(SysDept dept) {
        updateDept(dept, dept != null && dept.getLeaderUserId() != null);
    }

    @Override
    @Transactional
    public void updateDept(SysDept dept, boolean leaderUserIdSpecified) {
        // 行锁读作为事务首条查询：并发移动同一部门时串行化，避免用旧路径覆盖另一笔已提交的子树重算。
        SysDept existing = dept.getId() == null ? null : deptRepository.findByIdForUpdate(dept.getId());
        if (existing == null) {
            throw new BusinessException(201, "部门不存在");
        }
        boolean moving = dept.getParentId() != null
                && !dept.getParentId().equals(existing.getParentId());
        if (moving) {
            String newPath = validateParent(dept.getParentId(), existing.getId())
                    + existing.getId() + ",";
            recomputeSubtree(existing, newPath);
            dept.setAncestors(newPath);
        }
        if (!deptRepository.updateById(dept)) {
            throw new BusinessException(201, "部门更新失败");
        }
        // #286/#479：只有请求显式携带 leaderUserId（含 null）时才写 leader_user_id；
        // updateById 的默认 NOT_NULL 策略会吞掉 null，因此显式设/清走专用语句，省略时保留旧值。
        if (leaderUserIdSpecified && deptRepository.updateLeaderUserId(dept.getId(), dept.getLeaderUserId()) <= 0) {
            throw new BusinessException(201, "部门更新失败");
        }
    }

    @Override
    @Transactional
    public void removeDept(Long id) {
        // 行锁读作为事务首条查询（#639 review）：与 updateDept 同一锁序，并发删除/移动按部门串行化。
        SysDept dept = id == null ? null : deptRepository.findByIdForUpdate(id);
        if (dept == null) {
            throw new BusinessException(201, "部门不存在");
        }
        if (deptRepository.countChildren(id) > 0) {
            throw new BusinessException(201, "该部门存在下级部门，不允许删除");
        }
        if (userRepository.countByDeptId(id) > 0) {
            throw new BusinessException(201, "该部门存在用户，不允许删除");
        }
        // 档案引用也算删除保护（#376，ADR 0071）：无账号的档案（待入职/已离职）同样占着该部门。
        if (EmployeeArchivePorts.resolve(employeeArchivePort).isDeptReferenced(id)) {
            throw new BusinessException(201, "该部门存在人事档案，不允许删除");
        }
        if (!deptRepository.removeById(id)) {
            throw new BusinessException(201, "部门删除失败");
        }
    }

    @Override
    public List<SysUserOptionVo> findEnabledUserOptions() {
        List<SysUser> users = userRepository.findEnabledOrderedByUsername();
        return users.stream()
                .map(user -> new SysUserOptionVo(user.getId(), user.getUsername(), user.getName()))
                .toList();
    }

    @Override
    public SysDept getById(Serializable id) {
        return deptRepository.getById(id);
    }

    @Override
    public List<SysDept> list() {
        return deptRepository.list();
    }

    @Override
    public List<SysDept> listByIds(Collection<? extends Serializable> ids) {
        return deptRepository.findByIds(ids);
    }

    /**
     * 校验父级并返回其「作为前缀」的路径（不含新部门自身）：根为 {@code ,0,}。
     *
     * @param movingId 被移动的部门 id（新增为 null）：父级指向自己或是自己的下级都拒绝。
     */
    private String validateParent(Long parentId, Long movingId) {
        if (parentId == null || parentId == ROOT_PARENT_ID) {
            return "," + ROOT_PARENT_ID + ",";
        }
        if (movingId != null && parentId.equals(movingId)) {
            throw new BusinessException(201, "上级部门不能是自己");
        }
        SysDept parent = getById(parentId);
        if (parent == null) {
            throw new BusinessException(201, "上级部门不存在");
        }
        String parentPath = pathOf(parent);
        if (movingId != null && parentPath.contains("," + movingId + ",")) {
            throw new BusinessException(201, "不能把部门移动到自己的下级部门");
        }
        return parentPath;
    }

    /** 旧前缀整体换成新前缀：dept 自身与所有后代共用同一段相对后缀。 */
    private void recomputeSubtree(SysDept existing, String newPath) {
        String oldPath = pathOf(existing);
        List<SysDept> descendants = deptRepository.findDescendants(oldPath, existing.getId());
        for (SysDept descendant : descendants) {
            String ancestorPath = descendant.getAncestors();
            if (ancestorPath == null || !ancestorPath.startsWith(oldPath)) {
                continue;
            }
            SysDept update = new SysDept();
            update.setId(descendant.getId());
            update.setAncestors(newPath + ancestorPath.substring(oldPath.length()));
            if (!deptRepository.updateById(update)) {
                throw new BusinessException(201, "部门更新失败");
            }
        }
    }

    /** 包裹逗号路径；历史行缺 ancestors 时按「根下的一级节点」兜底，避免拼出非法前缀。 */
    private String pathOf(SysDept dept) {
        if (StringUtils.hasText(dept.getAncestors())) {
            return dept.getAncestors();
        }
        return "," + ROOT_PARENT_ID + "," + dept.getId() + ",";
    }

    /** 按 parentId 一次分组装配，不递归、不按层多次查库；父级缺席的孤儿按根展示。 */
    private List<SysDept> buildTree(List<SysDept> all) {
        Map<Long, SysDept> byId = new LinkedHashMap<>();
        for (SysDept dept : all) {
            dept.setChildren(new ArrayList<>());
            byId.put(dept.getId(), dept);
        }
        List<SysDept> roots = new ArrayList<>();
        for (SysDept dept : all) {
            SysDept parent = dept.getParentId() == null ? null : byId.get(dept.getParentId());
            if (parent == null || parent.getId().equals(dept.getId())) {
                roots.add(dept);
            } else {
                parent.getChildren().add(dept);
            }
        }
        return roots;
    }
}
