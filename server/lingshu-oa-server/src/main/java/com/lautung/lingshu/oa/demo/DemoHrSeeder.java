package com.lautung.lingshu.oa.demo;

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
            reanchorExpiringContract(today);
        } catch (RuntimeException e) {
            log.warn("Compose 演示人事种子重锚失败，演示栈继续: {}", e.getMessage(), e);
        }
    }

    /** 待入职档案：入职日期回到「今天 +15 天」，派生状态重新是「待入职」。 */
    private void reanchorPendingOnboard(LocalDate today) {
        // 只重锚仍在职的行（status = 1）：演示里把这条档案离职/删除后，历史日期不该被搬回去。
        int updated = jdbcTemplate.update(
                "UPDATE hr_employee SET hire_date = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE employee_no = ? AND status = 1 AND is_deleted = 0",
                today.plusDays(PENDING_ONBOARD_DAYS), PENDING_ONBOARD_EMPLOYEE_NO);
        if (updated == 0) {
            log.info("演示待入职档案 {} 不存在或已离职，跳过重锚", PENDING_ONBOARD_EMPLOYEE_NO);
        }
    }

    /** 演示合同：整段一年期平移，结束日期回到「今天 +20 天」，重新落进 30 天到期窗口。 */
    private void reanchorExpiringContract(LocalDate today) {
        // 只重锚仍生效的行（status = 1）：演示里把这份合同终止/续签后，历史日期不该被搬回去。
        int updated = jdbcTemplate.update(
                "UPDATE hr_employee_contract SET start_date = ?, end_date = ?, signed_date = ?, "
                        + "update_time = CURRENT_TIMESTAMP WHERE remark = ? AND status = 1 AND is_deleted = 0",
                today.minusDays(CONTRACT_START_DAYS_AGO), today.plusDays(CONTRACT_END_DAYS),
                today.minusDays(CONTRACT_START_DAYS_AGO), EXPIRING_CONTRACT_REMARK);
        if (updated == 0) {
            log.info("演示到期合同不存在或已终止/续签，跳过重锚");
        }
    }
}
