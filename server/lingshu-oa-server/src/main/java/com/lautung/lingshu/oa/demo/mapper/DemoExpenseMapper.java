package com.lautung.lingshu.oa.demo.mapper;

import com.lautung.lingshu.oa.demo.repository.DemoExpenseRepository.SeedCriteria;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/**
 * 报销演示种子运行期重锚（#489，ADR 0086）：将 V146 演示报销单的提交/审批/付款时刻与
 * 明细/发票日期按运行期当月重锚，避免每月 1 日（{@code CURRENT_DATE - 1} 跨入上月）与跨年漂移。
 */
public interface DemoExpenseMapper {

    Optional<Long> findUserIdByUsername(@Param("username") String username);

    int reanchorSeedClaims(@Param("criteria") SeedCriteria criteria);

    int reanchorSeedItems(@Param("criteria") SeedCriteria criteria);

    int reanchorSeedInvoices(@Param("criteria") SeedCriteria criteria);
}
