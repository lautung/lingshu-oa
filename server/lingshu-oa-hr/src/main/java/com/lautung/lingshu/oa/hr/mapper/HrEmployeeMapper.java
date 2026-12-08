package com.lautung.lingshu.oa.hr.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeAccountVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeStatsVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeVo;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

/**
 * 员工档案 Mapper（#377，ADR 0071）：列表/详情 join 账号名、部门名、岗位名与直属上级名。
 *
 * <p>数据范围（ADR 0053/0057）落到 {@code hr_employee.dept_id}（部门列）与
 * {@code hr_employee.user_id}（本人列）；部门/本人集都空时是 {@code 1 = 0}，不是全表。
 * 详情与删除同档，不能靠 ID 绕过列表范围。手写 SQL 显式带存活过滤（ADR 0050）。
 */
public interface HrEmployeeMapper extends BaseMapper<HrEmployee> {

    IPage<HrEmployeeVo> selectEmployeePage(Page<HrEmployeeVo> page,
                                           @Param("query") HrEmployeeQueryVo query,
                                           @Param("deptIds") List<Long> deptIds,
                                           @Param("scope") DataScope scope,
                                           @Param("today") LocalDate today,
                                           @Param("expiringUntil") LocalDate expiringUntil);

    HrEmployeeVo selectEmployeeDetail(@Param("id") Long id,
                                      @Param("scope") DataScope scope,
                                      @Param("today") LocalDate today,
                                      @Param("expiringUntil") LocalDate expiringUntil);

    HrEmployeeStatsVo selectEmployeeStats(@Param("scope") DataScope scope,
                                          @Param("today") LocalDate today,
                                          @Param("expiringUntil") LocalDate expiringUntil);

    /** 直属上级候选：只列在职档案，并按数据范围收口（与列表同档，不能靠下拉枚举全公司）。 */
    List<HrEmployeeVo> selectLeaderOptions(@Param("excludeId") Long excludeId,
                                           @Param("scope") DataScope scope);

    /**
     * 可绑定账号（#377）：只列启用且在数据范围内、未被其他未删除档案占用的账号；
     * {@code employeeId} 非空时把自己当前的绑定留在候选里（编辑补绑场景）。
     */
    List<HrEmployeeAccountVo> selectBindableAccounts(@Param("employeeId") Long employeeId,
                                                     @Param("scope") DataScope scope);

    /**
     * 已用的最大工号（含软删行：唯一索引不随软删释放，工号不回收）。
     * 按位数降序再按字符串降序取最大，避免 {@code EMP9999 > EMP10000} 的字典序反转。
     */
    @Select("select employee_no from hr_employee where employee_no like 'EMP%' "
            + "order by length(employee_no) desc, employee_no desc limit 1")
    String selectMaxEmployeeNo();

    /** 行锁读在职/存活档案，串行化同一员工的并发提交与审批终态回写（InnoDB REPEATABLE READ）。 */
    @Select("select * from hr_employee where id = #{id} and is_deleted = 0 for update")
    HrEmployee selectByIdForUpdate(@Param("id") Long id);

    /** 录入错误删除前释放身份证唯一索引（ADR 0071；与用户删名同一做法）。 */
    @Update("update hr_employee set id_card = null where id = #{id}")
    int releaseIdCard(@Param("id") Long id);
}
