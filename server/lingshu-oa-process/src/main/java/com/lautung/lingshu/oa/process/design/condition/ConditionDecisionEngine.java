package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 受控的服务端条件判断逻辑（ADR 0092/0094）：统一处理类型转换、金额精度、日期、多选、空值、
 * 异常与分支优先级。纯函数、无 Flowable 依赖，供真实 Flowable 网关（{@code ConditionRouteBean}）
 * 与只读模拟（#581）共用同一套规则，保证模拟与真实路径一致。
 *
 * <p>语义：
 * <ul>
 *   <li>分支按显示顺序判断，只返回第一条命中的分支 id；</li>
 *   <li>同一分支下组内全部满足、组间任一满足；</li>
 *   <li>可选字段正常为空（null/空白字符串/空数组）：普通比较均不命中，只有文本的显式
 *       「为空」算子在为空时命中；</li>
 *   <li>快照缺字段（映射失败）、取值格式异常（非金额/数字、非法日期、非布尔、非数组多选、
 *       非法组织标识）或阈值无效：抛 {@link BusinessException}(201) 停止流转，绝不落入默认分支；</li>
 *   <li>金额/数字一律 {@link BigDecimal} 精确十进制比较，不经 double；日期按 ISO
 *       {@code yyyy-MM-dd} 精确解析；</li>
 *   <li>九类字段按类型分派：金额/数字、单选、多选、布尔、日期、部门、人员、文本。</li>
 * </ul>
 */
public final class ConditionDecisionEngine {

    private ConditionDecisionEngine() {
    }

    /** 单个分支在本次判断中的结果（只记录实际判断过的分支）。 */
    public record BranchEvaluation(String branchId, String branchName, boolean matched) {
    }

    /**
     * 单个判断条件在一次求值中的结果（review #587）：按实际求值顺序记录；组内 AND 短路后
     * 的条件与命中分支后的后续分支都不出现。
     */
    public record RuleEvaluation(String branchId, int groupIndex, String field, boolean matched) {
    }

    /**
     * 一次分流判断的完整结果（#581 模拟复用）：选中分支、按优先级实际判断过的分支结果与
     * 逐条件求值轨迹。命中分支之后的后续分支不再判断（与真实排他网关的短路语义一致）。
     */
    public record Decision(
            String selectedBranchId,
            boolean defaultBranch,
            List<BranchEvaluation> evaluatedBranches,
            List<RuleEvaluation> evaluatedRules) {

        public Decision {
            evaluatedBranches = evaluatedBranches == null ? List.of() : List.copyOf(evaluatedBranches);
            evaluatedRules = evaluatedRules == null ? List.of() : List.copyOf(evaluatedRules);
        }

        /** 兼容旧调用（仅分支轨迹，无逐条件轨迹）。 */
        public Decision(String selectedBranchId, boolean defaultBranch,
                        List<BranchEvaluation> evaluatedBranches) {
            this(selectedBranchId, defaultBranch, evaluatedBranches, List.of());
        }
    }

    public static String decide(ConditionNodeRules rules, ConditionSnapshot snapshot) {
        return decideDetailed(rules, snapshot).selectedBranchId();
    }

    /**
     * 与 {@link #decide} 完全同一套判断（模拟与真实执行共用）：先按顺序判断分支，
     * 只记录最近实际判断过的分支，命中即停；全部未命中才走默认分支。
     */
    public static Decision decideDetailed(ConditionNodeRules rules, ConditionSnapshot snapshot) {
        if (rules == null) {
            throw new BusinessException(201, "条件分支规则缺失");
        }
        if (snapshot == null) {
            throw new BusinessException(201, "条件字段快照缺失");
        }
        List<BranchEvaluation> evaluated = new ArrayList<>();
        List<RuleEvaluation> evaluatedRules = new ArrayList<>();
        for (ConditionNodeRules.ConditionBranch branch : rules.branches()) {
            if (matches(branch, snapshot, evaluatedRules)) {
                evaluated.add(new BranchEvaluation(branch.id(), branch.name(), true));
                return new Decision(branch.id(), false, evaluated, evaluatedRules);
            }
            evaluated.add(new BranchEvaluation(branch.id(), branch.name(), false));
        }
        if (!StringUtils.hasText(rules.defaultBranchId())) {
            throw new BusinessException(201, "条件分支[" + rules.nodeName() + "]缺少默认分支");
        }
        return new Decision(rules.defaultBranchId(), true, evaluated, evaluatedRules);
    }

    private static boolean matches(
            ConditionNodeRules.ConditionBranch branch,
            ConditionSnapshot snapshot,
            List<RuleEvaluation> evaluatedRules) {
        for (int groupIndex = 0; groupIndex < branch.groups().size(); groupIndex++) {
            if (groupMatches(branch.groups().get(groupIndex), groupIndex, snapshot, branch,
                    evaluatedRules)) {
                return true;
            }
        }
        return false;
    }

    private static boolean groupMatches(
            ConditionNodeRules.ConditionGroup group,
            int groupIndex,
            ConditionSnapshot snapshot,
            ConditionNodeRules.ConditionBranch branch,
            List<RuleEvaluation> evaluatedRules) {
        if (group.conditions().isEmpty()) {
            throw new BusinessException(201, "条件分支[" + branch.name() + "]缺少判断条件");
        }
        for (ConditionNodeRules.ConditionRule rule : group.conditions()) {
            boolean matched = ruleMatches(rule, snapshot, branch);
            evaluatedRules.add(new RuleEvaluation(
                    branch.id(), groupIndex, rule.field(), matched));
            if (!matched) {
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
        // 「为空」是对空值本身命中的显式算子（仅文本支持），非空时返回 false。
        if (operator == ConditionOperator.IS_EMPTY) {
            return ConditionOperatorMatcher.isEmptyValue(field.value());
        }
        if (ConditionOperatorMatcher.isEmptyValue(field.value())) {
            // 可选字段正常为空：普通比较均不命中，交由后续分支或默认分支处理。
            return false;
        }
        try {
            return switch (field.type()) {
                case AMOUNT, NUMBER -> numericMatches(rule, field, operator);
                case DEPT, USER -> membershipMatches(rule, field, operator);
                case OPTION -> optionMatches(rule, field, operator);
                case MULTI_OPTION -> multiOptionMatches(rule, field, operator);
                case BOOLEAN -> booleanMatches(field, operator);
                case DATE -> dateMatches(rule, field, operator);
                case TEXT -> textMatches(rule, field, operator);
            };
        } catch (IllegalArgumentException unsupported) {
            throw new BusinessException(201, "条件字段[" + field.displayName() + "]的比较方式无效");
        }
    }

    private static boolean numericMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        BigDecimal actual = parseNumericValue(field);
        BigDecimal expected = parseThreshold(rule.value(), field.displayName());
        BigDecimal upper = operator == ConditionOperator.BETWEEN
                ? parseUpperThreshold(rule.valueTo(), field.displayName()) : null;
        return ConditionOperatorMatcher.numeric(operator, actual, expected, upper);
    }

    private static boolean membershipMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        if (operator != ConditionOperator.IN && operator != ConditionOperator.NOT_IN) {
            throw new BusinessException(201, "条件字段[" + field.displayName() + "]的比较方式无效");
        }
        Set<String> expected = parseIdSet(rule.value(), field.displayName(), "判断阈值");
        String actual = canonicalId(scalarText(field.value(), field.displayName()),
                field.displayName(), "取值异常");
        return ConditionOperatorMatcher.membership(operator, actual, expected);
    }

    private static boolean optionMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        String actual = scalarText(field.value(), field.displayName()).trim();
        return switch (operator) {
            case EQ, NE -> ConditionOperatorMatcher.option(operator, actual,
                    requireThreshold(rule.value(), field.displayName()), Set.of());
            case ONE_OF -> ConditionOperatorMatcher.option(operator, actual, "",
                    optionSet(rule.value(), field.displayName()));
            default -> throw new BusinessException(
                    201, "条件字段[" + field.displayName() + "]的比较方式无效");
        };
    }

    private static boolean multiOptionMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        Set<String> actual = actualOptionSet(field.value(), field.displayName());
        Set<String> expected = optionSet(rule.value(), field.displayName());
        return ConditionOperatorMatcher.multiOption(operator, actual, expected);
    }

    private static boolean booleanMatches(ConditionSnapshot.Field field, ConditionOperator operator) {
        boolean actual = parseBooleanValue(field);
        return ConditionOperatorMatcher.bool(operator, actual);
    }

    private static boolean dateMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        LocalDate actual = parseDateValue(field);
        LocalDate expected = parseDateThreshold(rule.value(), field.displayName());
        LocalDate upper = operator == ConditionOperator.BETWEEN
                ? parseDateUpperThreshold(rule.valueTo(), field.displayName()) : null;
        return ConditionOperatorMatcher.date(operator, actual, expected, upper);
    }

    private static boolean textMatches(
            ConditionNodeRules.ConditionRule rule,
            ConditionSnapshot.Field field,
            ConditionOperator operator) {
        String actual = scalarText(field.value(), field.displayName()).trim();
        return switch (operator) {
            case EQ, CONTAINS -> ConditionOperatorMatcher.text(operator, actual,
                    requireThreshold(rule.value(), field.displayName()));
            default -> throw new BusinessException(
                    201, "条件字段[" + field.displayName() + "]的比较方式无效");
        };
    }

    private static String scalarText(Object raw, String label) {
        if (raw instanceof String text) {
            return text;
        }
        if (raw instanceof Number || raw instanceof Boolean) {
            return String.valueOf(raw);
        }
        throw new BusinessException(201, "条件字段[" + label + "]取值异常");
    }

    private static Set<String> parseIdSet(String raw, String label, String what) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少" + what);
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String token : ConditionOperatorMatcher.splitTokens(raw)) {
            ids.add(canonicalId(token, label, what + "无效"));
        }
        if (ids.isEmpty()) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少" + what);
        }
        return ids;
    }

    private static String canonicalId(String raw, String label, String problem) {
        try {
            return ConditionOperatorMatcher.canonicalId(raw);
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]" + problem);
        }
    }

    private static String requireThreshold(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少判断阈值");
        }
        return raw.trim();
    }

    private static Set<String> optionSet(String raw, String label) {
        requireThreshold(raw, label);
        Set<String> options;
        try {
            options = ConditionOperatorMatcher.optionTokens(raw);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]判断阈值无效");
        }
        if (options.isEmpty()) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少判断阈值");
        }
        return options;
    }

    private static Set<String> actualOptionSet(Object raw, String label) {
        List<Object> items = new ArrayList<>();
        if (raw instanceof Collection<?> collection) {
            items.addAll(collection);
        } else if (raw != null && raw.getClass().isArray()) {
            int length = Array.getLength(raw);
            for (int i = 0; i < length; i++) {
                items.add(Array.get(raw, i));
            }
        } else {
            throw new BusinessException(201, "多选格式异常：字段[" + label + "]");
        }
        Set<String> values = new LinkedHashSet<>();
        for (Object item : items) {
            if (item == null) {
                continue;
            }
            if (!(item instanceof String || item instanceof Number || item instanceof Boolean)) {
                throw new BusinessException(201, "多选格式异常：字段[" + label + "]");
            }
            String value = String.valueOf(item).trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return values;
    }

    private static boolean parseBooleanValue(ConditionSnapshot.Field field) {
        Object raw = field.value();
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof String text) {
            String normalized = text.trim();
            if ("true".equalsIgnoreCase(normalized)) {
                return true;
            }
            if ("false".equalsIgnoreCase(normalized)) {
                return false;
            }
        }
        throw new BusinessException(201, "布尔格式异常：字段[" + field.displayName() + "]");
    }

    private static LocalDate parseDateValue(ConditionSnapshot.Field field) {
        Object raw = field.value();
        if (raw instanceof LocalDate date) {
            return date;
        }
        if (raw instanceof String text) {
            try {
                return LocalDate.parse(text.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (DateTimeParseException invalid) {
                throw new BusinessException(201, "日期格式异常：字段[" + field.displayName() + "]");
            }
        }
        throw new BusinessException(201, "日期格式异常：字段[" + field.displayName() + "]");
    }

    private static LocalDate parseDateThreshold(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少判断阈值");
        }
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]判断阈值无效");
        }
    }

    private static LocalDate parseDateUpperThreshold(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少区间上限");
        }
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]区间上限无效");
        }
    }

    private static BigDecimal parseNumericValue(ConditionSnapshot.Field field) {
        String error = field.type() == ConditionFieldType.AMOUNT ? "金额格式异常" : "数字格式异常";
        String label = field.displayName();
        Object raw = field.value();
        if (raw instanceof BigDecimal decimal) {
            if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
            return decimal;
        }
        if (raw instanceof String text) {
            String trimmed = text.trim();
            try {
                BigDecimal decimal = new BigDecimal(trimmed);
                if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                    throw new NumberFormatException();
                }
                return decimal;
            } catch (NumberFormatException invalid) {
                throw new BusinessException(201, error + "：字段[" + label + "]");
            }
        }
        if (raw instanceof Number number) {
            try {
                BigDecimal decimal = new BigDecimal(number.toString());
                if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                    throw new NumberFormatException();
                }
                return decimal;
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
            BigDecimal decimal = new BigDecimal(raw.trim());
            if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                throw new NumberFormatException();
            }
            return decimal;
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]判断阈值无效");
        }
    }

    private static BigDecimal parseUpperThreshold(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(201, "条件字段[" + label + "]缺少区间上限");
        }
        try {
            BigDecimal decimal = new BigDecimal(raw.trim());
            if (!ConditionOperatorMatcher.fitsPlainNumber(decimal)) {
                throw new NumberFormatException();
            }
            return decimal;
        } catch (NumberFormatException invalid) {
            throw new BusinessException(201, "条件字段[" + label + "]区间上限无效");
        }
    }
}
