package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrContractEmployeeOptionVo;
import com.lautung.lingshu.oa.vo.hr.HrContractQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 劳动合同 Mapper（#376 骨架 + #378 读面，ADR 0071 §劳动合同）。
 *
 * <p>数据范围（ADR 0053/0057）落在关联员工 <em>当前</em> {@code hr_employee.dept_id}（部门列）
 * 与 {@code hr_employee.user_id}（本人列）；部门/本人集都空时是 {@code 1 = 0}，不是全表。
 * 详情与按员工读同档，不能靠 ID 绕过列表范围。手写 SQL 显式带两表存活过滤（ADR 0050）。
 */
public interface HrEmployeeContractMapper extends BaseMapper<HrEmployeeContract> {

    IPage<HrContractVo> selectContractPage(Page<HrContractVo> page,
                                           @Param("query") HrContractQueryVo query,
                                           @Param("deptIds") List<Long> deptIds,
                                           @Param("scope") DataScope scope,
                                           @Param("today") LocalDate today,
                                           @Param("expiringUntil") LocalDate expiringUntil);

    HrContractVo selectContractDetail(@Param("id") Long id, @Param("scope") DataScope scope);

    /** 某员工的全部合同（详情区/按员工读)；同档范围，范围外员工返回空列表。 */
    List<HrContractVo> selectContractsByEmployee(@Param("employeeId") Long employeeId,
                                                 @Param("scope") DataScope scope);

    /** 合同页的员工候选：只列未删除档案，同样按员工当前部门/账号套范围。 */
    List<HrContractEmployeeOptionVo> selectEmployeeOptions(@Param("scope") DataScope scope);
}
