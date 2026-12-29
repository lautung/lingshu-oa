package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.demo.mapper.DemoExpenseMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 报销演示种子重锚持久化入口（#489，ADR 0086）。
 */
@Repository
public class DemoExpenseRepository {

    public record SeedCriteria(
            LocalDate anchorDate,
            LocalDateTime anchorTime,
            Long aliceId,
            Long bobId,
            String reasonApprovedUnpaid,
            String reasonSubmitted,
            String reasonDraft,
            String reasonPaid,
            String itemDescription,
            String draftItemDescription,
            String invoiceNo) {
    }

    private final DemoExpenseMapper expenseMapper;

    public DemoExpenseRepository(DemoExpenseMapper expenseMapper) {
        this.expenseMapper = expenseMapper;
    }

    public Optional<Long> findUserIdByUsername(String username) {
        return expenseMapper.findUserIdByUsername(username);
    }

    public int reanchorSeedClaims(SeedCriteria criteria) {
        return expenseMapper.reanchorSeedClaims(criteria);
    }

    public int reanchorSeedItems(SeedCriteria criteria) {
        return expenseMapper.reanchorSeedItems(criteria);
    }

    public int reanchorSeedInvoices(SeedCriteria criteria) {
        return expenseMapper.reanchorSeedInvoices(criteria);
    }
}
