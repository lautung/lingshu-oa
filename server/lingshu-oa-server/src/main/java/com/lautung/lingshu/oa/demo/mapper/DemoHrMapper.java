package com.lautung.lingshu.oa.demo.mapper;

import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

/**
 * 人事演示种子重锚（#457，ADR 0086）：三条相对日期 UPDATE 原样搬入 XML，
 * {@code status = 1}、{@code is_deleted = 0} 与合同「工号 + 备注」判重条件保持原语义。
 */
public interface DemoHrMapper {

    /** 待入职档案：入职日重锚到指定日期。 */
    int reanchorPendingOnboard(@Param("hireDate") LocalDate hireDate,
                               @Param("employeeNo") String employeeNo,
                               @Param("status") int status);

    /** 三条在职档案：只把落在未来（{@code hire_date > today}）的入职日拉回 today。 */
    int reanchorInServiceHireDates(@Param("hireDate") LocalDate hireDate,
                                   @Param("employeeNo1") String employeeNo1,
                                   @Param("employeeNo2") String employeeNo2,
                                   @Param("employeeNo3") String employeeNo3,
                                   @Param("status") int status,
                                   @Param("today") LocalDate today);

    /** 演示合同：按「工号 + 备注」判重并整段平移一年期日期。 */
    int reanchorExpiringContract(@Param("startDate") LocalDate startDate,
                                 @Param("endDate") LocalDate endDate,
                                 @Param("signedDate") LocalDate signedDate,
                                 @Param("remark") String remark,
                                 @Param("status") int status,
                                 @Param("employeeNo") String employeeNo);
}
