package com.lautung.lingshu.oa.demo.mapper;

import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 报销演示种子运行期重锚（#489，ADR 0086）：将 V146 演示报销单的提交/审批/付款时刻与
 * 明细/发票日期按运行期当月重锚，避免每月 1 日（{@code CURRENT_DATE - 1} 跨入上月）与跨年漂移。
 */
public interface DemoExpenseMapper {

    Optional<Long> findUserIdByUsername(@Param("username") String username);

    int reanchorSeedClaims(
            @Param("anchorTime") LocalDateTime anchorTime,
            @Param("aliceId") Long aliceId,
            @Param("bobId") Long bobId,
            @Param("reasonApprovedUnpaid") String reasonApprovedUnpaid,
            @Param("reasonSubmitted") String reasonSubmitted,
            @Param("reasonDraft") String reasonDraft,
            @Param("reasonPaid") String reasonPaid);

    int reanchorSeedItems(
            @Param("anchorDate") LocalDate anchorDate,
            @Param("aliceId") Long aliceId,
            @Param("bobId") Long bobId,
            @Param("reasonApprovedUnpaid") String reasonApprovedUnpaid,
            @Param("reasonSubmitted") String reasonSubmitted,
            @Param("reasonDraft") String reasonDraft,
            @Param("reasonPaid") String reasonPaid,
            @Param("itemDescription") String itemDescription,
            @Param("draftItemDescription") String draftItemDescription);

    int reanchorSeedInvoices(
            @Param("anchorDate") LocalDate anchorDate,
            @Param("aliceId") Long aliceId,
            @Param("reasonApprovedUnpaid") String reasonApprovedUnpaid,
            @Param("invoiceNo") String invoiceNo);
}
