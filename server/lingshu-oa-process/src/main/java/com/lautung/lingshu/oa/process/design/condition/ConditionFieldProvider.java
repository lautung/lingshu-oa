package com.lautung.lingshu.oa.process.design.condition;

import java.util.List;
import java.util.Map;

/**
 * 业务字段提供方端口（ADR 0094）：业务模块声明允许参与判断的条件字段及服务端可信取值逻辑。
 * 每个业务类型一个提供方（按 {@link #businessType()} 索引），由业务域实现本接口并注册为
 * Spring bean——这是业务条件字段目录的唯一扩展点；已接入真实报销单（#577/#596 明细与发起时
 * 附件统计）、请假单（#593）、加班单（#594）以及调岗单/离职单（#595）。process 不依赖业务域。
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
