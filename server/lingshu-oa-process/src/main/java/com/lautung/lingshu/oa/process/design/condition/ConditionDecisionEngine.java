package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 受控的服务端条件判断逻辑（ADR 0092/0094）：统一处理类型转换、金额精度、空值、异常与分支优先级。
 * 纯函数、无 Flowable 依赖，供真实 Flowable 网关（{@code ConditionRouteBean}）与后续只读模拟
 * （#579）共用同一套规则，保证模拟与真实路径一致。
 *
 * <p>语义：
 * <ul>
 *   <li>分支按显示顺序判断，只返回第一条命中的分支 id；</li>
 *   <li>同一分支下组内全部满足、组间任一满足；</li>
 *   <li>字段值存在但为 null/空白：可选字段正常为空，普通比较均不命中；</li>
 *   <li>快照缺字段（映射失败）或数值格式异常：抛 {@link BusinessException}(201) 停止流转，
 *       绝不落入默认分支；</li>
 *   <li>金额/数字一律 {@link BigDecimal} 精确十进制比较，不经 double；</li>
 *   <li>部门/人员按稳定标识集合判断属于/不属于，阈值用逗号分隔多个标识（#577）；</li>
 *   <li>字段取值异常（非金额文本、非法标识等）抛 201，绝不落入默认分支。</li>
 * </ul>
 */
public final class ConditionDecisionEngine {

    private ConditionDecisionEngine() {
    }

    public static String decide(ConditionNodeRules rules, ConditionSnapshot snapshot) {
        if (rules == null) {
            throw new BusinessException(201, "条件分支规则缺失");
        }
        for (ConditionNodeRules.ConditionBranch branch : rules.branches()) {
            if (matches(branch, snapshot)) {
                return branch.id();
            }
        }
        if (!StringUtils.hasText(rules.defaultBranchId())) {
            throw new BusinessException(201, "条件分支[" + rules.nodeName() + "]缺少默认分支");
        }
        return rules.defaultBranchId();
    }

    private static boolean matches(ConditionNodeRules.ConditionBranch branch, ConditionSnapshot snapshot) {
        for (ConditionNodeRules.ConditionGroup group : branch.groups()) {
            if (groupMatches(group, snapshot, branch)) {
                return true;
            }
        }
        return false;
    }

    private static boolean groupMatches(
            ConditionNodeRules.ConditionGroup group,
            ConditionSnapshot snapshot,
            ConditionNodeRules.ConditionBranch branch) {
        if (group.conditions().isEmpty()) {
            throw new BusinessException(201, "条件分支[" + branch.name() + "]缺少判断条件");
        }
        for (ConditionNodeRules.ConditionRule rule : group.conditions()) {
            if (!ruleMatches(rule, snapshot, branch)) {
                return false;
            }
        }
        return true;
    }

    private static boolean ruleMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot snapshot,
            ConditionNodeRules.ConditionBranch branch) {
        if (!StringUtils.hasText(rule.field())) {
            throw new BusinessException(201, "条件分支[" + branch.name() + "]缺少条件字段");
        }
        ConditionSnapshot.Field field = snapshot.field(rule.field())
                .orElseThrow(() -> new BusinessException(
                        201, "条件字段[" + rule.field() + "]缺少本次审批快照值"));
        ConditionOperator operator = ConditionOperator.of(rule.operator());
        if (operator == null || !field.type().supports(operator)) {
            throw new BusinessException(201, "条件字段[" + field.displayName() + "]的比较方式无效");
        }
        if (field.value() == null) {
            // 可选字段正常为空：普通比较均不命中，可显式判断「为空」由 #578 扩展。
            return false;
        }
        if (field.value() instanceof String text && text.trim().isEmpty()) {
            return false;
        }
        if (field.type() == ConditionFieldType.USER || field.type() == ConditionFieldType.DEPT) {
            return membershipMatches(rule, field, operator);
        }
        if (!field.type().numeric()) {
            throw new BusinessException(201, "条件字段[" + field.displayName() + "]暂不支持判断");
        }
        BigDecimal actual = parseValue(field);
        BigDecimal expected = parseThreshold(rule.value(), field.displayName());
        return switch (operator) {
            case GT -> actual.compareTo(expected) > 0;
            case GTE -> actual.compareTo(expected) >= 0;
            case EQ -> actual.compareTo(expected) == 0;
            case NE -> actual.compareTo(expected) != 0;
            case LT -> actual.compareTo(expected) < 0;
            case LTE -> actual.compareTo(expected) <= 0;
            case BETWEEN -> {
                BigDecimal upper = parseThreshold(rule.valueTo(), field.displayName());
                yield actual.compareTo(expected) >= 0 && actual.compareTo(upper) <= 0;
            }
            default -> throw new BusinessException(
                    201, "条件字段[" + field.displayName() + "]的比较方式无效");
        };
    }

    private static boolean membershipMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        if (operator != ConditionOperator.IN && operator != ConditionOperator.NOT_IN) {
            throw new BusinessException(201, "条件字段[" + field.displayName() + "]的比较方式无效");
        }
        Set<String> expected = parseIdSet(rule.value(), field.displayName(), "判断阈值");
        String actual = canonicalId(String.valueOf(field.value()), field.displayName(), "取值异常");
        boolean contained = expected.contains(actual);
        return operator == ConditionOperator.IN ? contained : !contained;
    }

    private static Set<String> parseIdSet(String raw, String label, String what) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少" + what);
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String token : raw.trim().split("[\\s,，;；]+")) {
            if (!StringUtils.hasText(token)) {
                continue;
            }
            ids.add(canonicalId(token, label, what + "无效"));
        }
        if (ids.isEmpty()) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少" + what);
        }
        return ids;
    }

    private static String canonicalId(String raw, String label, String problem) {
        String trimmed = raw == null ? "" : raw.trim();
        try {
            long id = Long.parseLong(trimmed);
            if (id <= 0) {
                throw new NumberFormatException();
            }
            return Long.toString(id);
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]" + problem);
        }
    }

    private static BigDecimal parseValue(ConditionSnapshot.Field field) {
        String error = field.type() == ConditionFieldType.AMOUNT ? "金额格式异常" : "数字格式异常";
        String label = field.displayName();
        Object raw = field.value();
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof String text) {
            String trimmed = text.trim();
            try {
                return new BigDecimal(trimmed);
            } catch (NumberFormatException invalid) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
        }
        if (raw instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException invalid) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
        }
        throw new BusinessException(201, error + "：字段[" + label + "]");
    }

    private static BigDecimal parseThreshold(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少判断阈值");
        }
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]判断阈值无效");
        }
    }
}
