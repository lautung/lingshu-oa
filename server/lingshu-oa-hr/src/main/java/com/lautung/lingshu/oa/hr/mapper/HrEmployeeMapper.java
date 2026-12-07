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
     * 可绑定账号（#377）：只列启用账号，排除已被其他未删除档案占用的账号；
     * {@code employeeId} 非空时把自己当前的绑定留在候选里（编辑补绑场景）。
     */
    @Select("select u.id, u.username, u.name from sys_user u "
            + "where u.is_deleted = 0 and u.status = 1 "
            + "and (u.id not in (select e.user_id from hr_employee e "
            + "where e.is_deleted = 0 and e.user_id is not null) "
            + "or (#{employeeId} is not null and u.id = (select e.user_id from hr_employee e "
            + "where e.id = #{employeeId} and e.is_deleted = 0))) "
            + "order by u.username asc, u.id asc")
    List<HrEmployeeAccountVo> selectBindableAccounts(@Param("employeeId") Long employeeId);

    /**
     * 已用的最大工号（含软删行：唯一索引不随软删释放，工号不回收）。
     * 只认 {@code EMP} 前缀，避免与演示/夹具工号比较。
     */
    @Select("select max(employee_no) from hr_employee where employee_no like 'EMP%'")
    String selectMaxEmployeeNo();

    /** 录入错误删除前释放身份证唯一索引（ADR 0071；与用户删名同一做法）。 */
    @Update("update hr_employee set id_card = null where id = #{id}")
    int releaseIdCard(@Param("id") Long id);
}
