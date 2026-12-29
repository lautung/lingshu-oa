package com.lautung.lingshu.oa.process.design.condition;

/** 业务字段提供方取值上下文（服务端可信输入，不含客户端可伪造的路径/结果）。 */
public record BusinessConditionContext(Long applicantId, String businessType, Long businessId, String formValues) {
}
