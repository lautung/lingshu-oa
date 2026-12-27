package com.lautung.lingshu.oa.hr.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.hr.mapper.HrEmployeeContractMapper;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrContractEmployeeOptionVo;
import com.lautung.lingshu.oa.vo.hr.HrContractQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

/**
 * 劳动合同持久化入口（#451，ADR 0086）：范围分页/详情/按员工/员工候选、判存与状态 CAS
 * 收在这里，service 不再构造 Wrapper。数据范围落在关联员工当前部门/账号快照（XML 不变）。
 */
@Repository
public class HrEmployeeContractRepository extends CrudRepository<HrEmployeeContractMapper, HrEmployeeContract> {

    /** 合同分页：五档范围与合同类型/到期/关键字筛选都落在 XML。 */
    public IPage<HrContractVo> page(Page<HrContractVo> page, HrContractQueryVo query,
                                    List<Long> deptIds, DataScope scope,
                                    LocalDate today, LocalDate expiringUntil) {
        return baseMapper.selectContractPage(page, query, deptIds, scope, today, expiringUntil);
    }

    /** 带五档数据范围的合同详情；范围外或不存在返回 null。 */
    public HrContractVo findScopedDetail(Long id, DataScope scope) {
        return baseMapper.selectContractDetail(id, scope);
    }

    /** 某员工的全部合同；同档范围，范围外员工返回空列表。 */
    public List<HrContractVo> listByEmployee(Long employeeId, DataScope scope) {
        return baseMapper.selectContractsByEmployee(employeeId, scope);
    }

    /** 合同页的员工候选：只列未删除档案，按员工当前部门/账号套范围。 */
    public List<HrContractEmployeeOptionVo> employeeOptions(DataScope scope) {
        return baseMapper.selectEmployeeOptions(scope);
    }

    /** 该员工是否存在未删除劳动合同（删除保护用）。 */
    public boolean existsAliveByEmployeeId(Long employeeId) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<HrEmployeeContract>()
                .eq(HrEmployeeContract::getEmployeeId, employeeId)
                .eq(HrEmployeeContract::getIsDeleted, 0));
        return count != null && count > 0;
    }

    /** 续签 CAS：仅「生效」合同可改为「已续签」；返回影响行数供 service 翻译 201。 */
    public int markRenewedIfActive(Long id) {
        LambdaUpdateWrapper<HrEmployeeContract> update = new LambdaUpdateWrapper<>();
        update.eq(HrEmployeeContract::getId, id)
                .eq(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_ACTIVE)
                .set(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_RENEWED);
        return baseMapper.update(new HrEmployeeContract(), update);
    }

    /** 终止 CAS：仅「生效」合同可改为「已终止」；返回影响行数供 service 翻译 201。 */
    public int markTerminatedIfActive(Long id) {
        LambdaUpdateWrapper<HrEmployeeContract> update = new LambdaUpdateWrapper<>();
        update.eq(HrEmployeeContract::getId, id)
                .eq(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_ACTIVE)
                .set(HrEmployeeContract::getStatus, HrEmployeeContract.STATUS_TERMINATED);
        return baseMapper.update(new HrEmployeeContract(), update);
    }
}
