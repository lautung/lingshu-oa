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

    private final DemoExpenseMapper expenseMapper;

    public DemoExpenseRepository(DemoExpenseMapper expenseMapper) {
        this.expenseMapper = expenseMapper;
    }

    public Optional<Long> findUserIdByUsername(String username) {
        return expenseMapper.findUserIdByUsername(username);
    }

    public int reanchorSeedClaims(
            LocalDateTime anchorTime,
            Long aliceId,
            Long bobId,
            String reasonApprovedUnpaid,
            String reasonSubmitted,
            String reasonDraft,
            String reasonPaid) {
        return expenseMapper.reanchorSeedClaims(
                anchorTime, aliceId, bobId,
                reasonApprovedUnpaid, reasonSubmitted, reasonDraft, reasonPaid);
    }

    public int reanchorSeedItems(
            LocalDate anchorDate,
            Long aliceId,
            Long bobId,
            String reasonApprovedUnpaid,
            String reasonSubmitted,
            String reasonDraft,
            String reasonPaid,
            String itemDescription,
            String draftItemDescription) {
        return expenseMapper.reanchorSeedItems(
                anchorDate, aliceId, bobId,
                reasonApprovedUnpaid, reasonSubmitted, reasonDraft, reasonPaid,
                itemDescription, draftItemDescription);
    }

    public int reanchorSeedInvoices(
            LocalDate anchorDate,
            Long aliceId,
            String reasonApprovedUnpaid,
            String invoiceNo) {
        return expenseMapper.reanchorSeedInvoices(
                anchorDate, aliceId, reasonApprovedUnpaid, invoiceNo);
    }
}
