package com.lautung.lingshu.oa.hr.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeAccountVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRehireRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeStatsVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeVo;

import java.util.List;

/**
 * 员工档案（#377，ADR 0071）：建档/编辑/再入职/录入错误删除、列表与详情读（五档数据范围）、
 * 本页只读下拉。组织归属由档案写回账号：建档、编辑与再入职在同一事务镜像
 * {@code sys_user.dept_id} 与 {@code sys_user_post}。
 */
public interface HrEmployeeService {

    IPage<HrEmployeeVo> page(Page<HrEmployeeVo> page, HrEmployeeQueryVo query,
                             List<Long> deptSubtreeIds, DataScope scope);

    HrEmployeeVo detail(Long id, DataScope scope);

    HrEmployeeStatsVo stats(DataScope scope);

    void saveEmployee(HrEmployeeSaveRequest request, Long operatorUserId, DataScope scope);

    void updateEmployee(HrEmployeeUpdateRequest request, DataScope scope);

    void rehire(Long id, HrEmployeeRehireRequest request, Long operatorUserId, DataScope scope);

    void removeEmployee(Long id, DataScope scope);

    List<HrEmployeeAccountVo> bindableAccounts(Long employeeId, DataScope scope);

    List<HrEmployeeVo> leaderOptions(Long excludeId, DataScope scope);

    /** 启用部门树（停用部门连同下级一并去掉）：下拉选项的语义 owner 在服务层，controller 只做传输。 */
    List<SysDept> enabledDeptTree();

    /** 员工详情的劳动合同只读区：先按五档范围核对档案，再返回该员工的合同列表。 */
    List<HrContractVo> contracts(Long employeeId, DataScope scope);
}
