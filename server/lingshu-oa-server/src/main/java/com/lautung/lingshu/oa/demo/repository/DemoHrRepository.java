package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoHrMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/**
 * 人事演示种子重锚的持久化入口（#457，ADR 0086）：普通 {@code @Repository} 包装只读/写
 * 自定义 SQL Mapper（不继承 {@code CrudRepository}），返回受影响行数供调用方记日志。
 */
@Repository
public class DemoHrRepository {

    private final DemoHrMapper hrMapper;

    public DemoHrRepository(DemoHrMapper hrMapper) {
        this.hrMapper = hrMapper;
    }

    /** 待入职档案入职日重锚；返回更新行数。 */
    public int reanchorPendingOnboard(LocalDate hireDate, String employeeNo, int status) {
        return hrMapper.reanchorPendingOnboard(hireDate, employeeNo, status);
    }

    /** 三条在职档案未来入职日拉回 today；返回更新行数。 */
    public int reanchorInServiceHireDates(LocalDate hireDate, String employeeNo1, String employeeNo2,
                                          String employeeNo3, int status, LocalDate today) {
        return hrMapper.reanchorInServiceHireDates(
                hireDate, employeeNo1, employeeNo2, employeeNo3, status, today);
    }

    /** 演示合同按「工号 + 备注」重锚；返回更新行数。 */
    public int reanchorExpiringContract(LocalDate startDate, LocalDate endDate, LocalDate signedDate,
                                        String remark, int status, String employeeNo) {
        return hrMapper.reanchorExpiringContract(
                startDate, endDate, signedDate, remark, status, employeeNo);
    }
}
