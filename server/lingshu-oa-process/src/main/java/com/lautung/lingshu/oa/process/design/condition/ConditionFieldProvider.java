package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;
import java.util.Map;

/**
 * 业务字段提供方端口（ADR 0094）：业务模块声明允许参与判断的条件字段及服务端可信取值逻辑，
 * 如真实报销单的报销合计、申请部门和申请人（#577 接入）。process 不依赖业务域，
 * 由业务域实现本接口并注册为 Spring bean。
 */
public interface ConditionFieldProvider {

    /** 对应 {@code oa_business_template.business_type}（如 {@code expense.claim}）。 */
    String businessType();

    /** 该业务提供、可参与条件判断的字段目录（稳定字段标识 + 业务名称 + 类型）。 */
    List<ConditionFieldDefinition> fields();

    /**
     * 在审批发起事务内从可信业务数据取值（服务端重算，而非客户端摘要）。
     * 返回值按 {@link #fields()} 的字段标识索引；缺失字段按可选空值处理。
     */
    Map<String, Object> values(BusinessConditionContext context);
}
