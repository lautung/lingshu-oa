package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.repository.DemoExpenseRepository;
import com.lautung.lingshu.oa.demo.repository.DemoExpenseRepository.SeedCriteria;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 报销演示种子的启动重锚（#489）：V146 使用 {@code CURRENT_DATE - INTERVAL '1' DAY}，
 * 在每月 1 日（含元旦 1 月 1 日）会落入上月或上年，且长期存活卷跨月/跨年后演示单据
 * {@code submit_time}/{@code finish_time} 也会漂出当月与当年统计口径。
 *
 * <p>每次启动按运行期当天的同月锚点（1 日取当天，其余日取昨天）重锚 4 条 V146 种子单据、
 * 明细与发票日期，保持非种子行、软删行与草稿/未付款 NULL 字段不变。
 */
@Component
@Profile("demo")
public class DemoExpenseSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoExpenseSeeder.class);

    private static final String REASON_APPROVED_UNPAID = "演示：差旅费报销（已通过待付款）";
    private static final String REASON_SUBMITTED = "演示：办公用品报销（审批中）";
    private static final String REASON_DRAFT = "演示：草稿报销（未提交）";
    private static final String REASON_PAID = "演示：通讯费报销（已付款）";
    private static final String ITEM_DESCRIPTION = "演示明细";
    private static final String DRAFT_ITEM_DESCRIPTION = "演示草稿明细";
    private static final String DEMO_INVOICE_NO = "DEMO-INV-001";

    private final DemoExpenseRepository expenseRepository;

    public DemoExpenseSeeder(DemoExpenseRepository expenseRepository) {
        this.expenseRepository = expenseRepository;
    }

    void seed() {
        seed(LocalDate.now());
    }

    void seed(LocalDate today) {
        try {
            Long aliceId = expenseRepository.findUserIdByUsername("alice").orElse(null);
            Long bobId = expenseRepository.findUserIdByUsername("bob").orElse(null);
            if (aliceId == null || bobId == null) {
                log.warn("Compose 演示用户不齐，跳过报销演示种子重锚");
                return;
            }
            LocalDate anchorDate = today.getDayOfMonth() == 1 ? today : today.minusDays(1);
            SeedCriteria criteria = new SeedCriteria(
                    anchorDate,
                    anchorDate.atTime(12, 0),
                    aliceId,
                    bobId,
                    REASON_APPROVED_UNPAID,
                    REASON_SUBMITTED,
                    REASON_DRAFT,
                    REASON_PAID,
                    ITEM_DESCRIPTION,
                    DRAFT_ITEM_DESCRIPTION,
                    DEMO_INVOICE_NO);
            expenseRepository.reanchorSeedClaims(criteria);
            expenseRepository.reanchorSeedItems(criteria);
            expenseRepository.reanchorSeedInvoices(criteria);
        } catch (RuntimeException e) {
            log.warn("Compose 演示报销种子重锚失败，演示栈继续: {}", e.getMessage(), e);
        }
    }
}
