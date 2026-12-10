package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 人事演示种子的启动重锚（#407）：V144 的日期是相对 {@code CURRENT_DATE} 写的，而 Flyway 迁移
 * 只在建卷时执行一次。卷长期存活时「今天 +15 天入职」「今天 +20 天到期」会漂进过去，
 * 派生口径随之失效——员工页的「待入职」筛选与「30 天内到期」角标空掉，J3 接口用例转红。
 *
 * <p>与 {@link DemoScheduleSeeder} 同形：每次启动按业务「今天」重新锚定种子行的日期列，
 * 只更新、不插入。判重键用工号 {@code EMP0004} 与合同备注「演示合同（30 天内到期）」，
 * 测试自建的档案与合同不会被改写。
 *
 * <p>「今天」取 JVM 的 {@link LocalDate#now()}：读面（{@code HrEmployeeMapper} 的
 * {@code #{today}}）用的就是这个时钟，两边必须同源（ADR 0031 的三处时区钉法）。种子行被删过
 * 时只记日志，不阻断演示栈启动。
 */
@Component
@Profile("demo")
public class DemoHrSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoHrSeeder.class);

    /** 待入职演示档案的工号（V144 §演示档案）。 */
    private static final String PENDING_ONBOARD_EMPLOYEE_NO = "EMP0004";

    /**
     * 三条在职演示档案的工号（V144 §演示档案）。它们的入职日是「当年 1 月 5 日」，在 1 月 1–4 日
     * 建卷时会落进未来、派生为「待入职」（#411）。
     *
     * <p>写成三个常量而不是集合：{@code IN (?, ?, ?)} 的占位符个数没有编译期约束，用集合
     * 只能靠 {@code get(0..2)} 取值，多一个工号会被 SQL 静默忽略。
     */
    private static final String IN_SERVICE_EMPLOYEE_NO_1 = "EMP0001";
    private static final String IN_SERVICE_EMPLOYEE_NO_2 = "EMP0002";
    private static final String IN_SERVICE_EMPLOYEE_NO_3 = "EMP0003";

    /** 演示合同挂靠的档案工号（V144 §30 天内到期合同），也是合同重锚的判重键之一。 */
    private static final String CONTRACT_EMPLOYEE_NO = "EMP0001";

    /** 待入职档案相对今天的天数（V144 的 {@code CURRENT_DATE + INTERVAL '15' DAY}）。 */
    private static final int PENDING_ONBOARD_DAYS = 15;

    /** 30 天内到期演示合同的备注，也是判重键。 */
    private static final String EXPIRING_CONTRACT_REMARK = "演示合同（30 天内到期）";

    /** 合同相对今天的天数：开始/签署 345 天前、到期 20 天后（一年期落在 30 天窗口内）。 */
    private static final int CONTRACT_START_DAYS_AGO = 345;
    private static final int CONTRACT_END_DAYS = 20;

    private final JdbcTemplate jdbcTemplate;

    public DemoHrSeeder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void seed() {
        try {
            LocalDate today = LocalDate.now();
            reanchorPendingOnboard(today);
            reanchorInServiceHireDates(today);
            reanchorExpiringContract(today);
        } catch (RuntimeException e) {
            log.warn("Compose 演示人事种子重锚失败，演示栈继续: {}", e.getMessage(), e);
        }
    }

    /** 待入职档案：入职日期回到「今天 +15 天」，派生状态重新是「待入职」。 */
    private void reanchorPendingOnboard(LocalDate today) {
        // 只重锚仍在职的行：演示里把这条档案离职/删除后，历史日期不该被搬回去。
        int updated = jdbcTemplate.update(
                "UPDATE hr_employee SET hire_date = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE employee_no = ? AND status = ? AND is_deleted = 0",
                today.plusDays(PENDING_ONBOARD_DAYS), PENDING_ONBOARD_EMPLOYEE_NO,
                HrEmployee.STATUS_ACTIVE);
        if (updated == 0) {
            log.warn("演示待入职档案 {} 不存在或已离职，跳过重锚", PENDING_ONBOARD_EMPLOYEE_NO);
        }
    }

    /**
     * 三条在职档案：入职日是「当年 1 月 5 日」，在 1 月 1–4 日建卷时会比今天大 1–4 天，
     * 派生状态算成「待入职」，员工页的「在职」计数少 3（#411）。
     *
     * <p>只把<em>落在未来</em>的行拉回今天；1 月 5 日及之后建卷时它已是过去，必须原样保留——
     * 入职日是一条真实语义，不是可以随便归零的展示值。条件写在 SQL 里，重放幂等。
     */
    private void reanchorInServiceHireDates(LocalDate today) {
        int updated = jdbcTemplate.update(
                "UPDATE hr_employee SET hire_date = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE employee_no IN (?, ?, ?) AND status = ? AND is_deleted = 0 "
                        + "AND hire_date > ?",
                today, IN_SERVICE_EMPLOYEE_NO_1, IN_SERVICE_EMPLOYEE_NO_2, IN_SERVICE_EMPLOYEE_NO_3,
                HrEmployee.STATUS_ACTIVE, today);
        if (updated > 0) {
            log.info("演示在职档案入职日落在未来，已拉回今天 {} 条（元旦 1–4 日建卷的窗口）", updated);
        }
    }

    /** 演示合同：整段一年期平移，结束日期回到「今天 +20 天」，重新落进 30 天到期窗口。 */
    private void reanchorExpiringContract(LocalDate today) {
        // 判重键必须是「工号 + 备注」：备注是用户可写的自由文本，只按备注匹配会把别人
        // 恰好同名备注的合同日期静默改掉。status = 1 限定使演示里已终止/已续签的行不被搬回去。
        int updated = jdbcTemplate.update(
                "UPDATE hr_employee_contract SET start_date = ?, end_date = ?, signed_date = ?, "
                        + "update_time = CURRENT_TIMESTAMP WHERE remark = ? AND status = ? AND is_deleted = 0 "
                        + "AND employee_id IN (SELECT e.id FROM hr_employee e "
                        + "WHERE e.employee_no = ? AND e.is_deleted = 0)",
                today.minusDays(CONTRACT_START_DAYS_AGO), today.plusDays(CONTRACT_END_DAYS),
                today.minusDays(CONTRACT_START_DAYS_AGO), EXPIRING_CONTRACT_REMARK,
                HrEmployeeContract.STATUS_ACTIVE, CONTRACT_EMPLOYEE_NO);
        if (updated == 0) {
            log.warn("演示到期合同不存在或已终止/续签，跳过重锚");
        }
    }
}
