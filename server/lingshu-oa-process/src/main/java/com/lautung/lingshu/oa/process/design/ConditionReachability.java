package com.lautung.lingshu.oa.process.design;

import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Branch;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.Condition;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ConditionGroup;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.ConditionNode;
import com.lautung.lingshu.oa.process.design.ProcessDesignDefinition.DesignNode;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldDefinition;
import com.lautung.lingshu.oa.process.design.condition.ConditionFieldType;
import com.lautung.lingshu.oa.process.design.condition.ConditionOperator;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 条件分支结构分析（#579，ADR 0092）：基于字段类型的有限域采样判断每条条件分支是否
 * 确定永远不可达（阻断发布）以及与更高优先级分支是否存在部分重叠（风险警告）。
 *
 * <p>语义与 {@code ConditionDecisionEngine} 一致：分支按显示顺序判断，只命中第一条；
 * 同分支组内全部满足、组间任一满足；可选空值普通比较不命中。采样点覆盖阈值本身、
 * 阈值之间的区间与两端外侧取值（数值/日期按精确十进制/日期排序），因此对受支持的
 * 类型是完备的：找不到任何满足组合时即可确定「永远不可达」，而不是启发式猜测。
 * 任何无法完备枚举的复杂输入（如选项 token 过多导致组合爆炸）保守跳过分析，不误报。
 */
public final class ConditionReachability {

    public static final String LEVEL_BLOCKING = "blocking";
    public static final String LEVEL_WARNING = "warning";

    private static final int MAX_COMBINATIONS = 200_000;
    private static final int MAX_MULTI_OPTION_TOKENS = 10;
    private static final int MAX_TEXT_LITERALS = 8;
    private static final String TEXT_SEPARATOR = "\u0001";

    /** 一条分析结论：级别（blocking/warning）、定位节点/分支与可读原因。 */
    public record Finding(String level, String nodeId, String branchId, String message) {
    }

    private ConditionReachability() {
    }

    /** 递归分析设计定义中全部条件节点（含嵌套分支）。 */
    public static List<Finding> analyze(
            ProcessDesignDefinition.Definition definition, List<ConditionFieldDefinition> catalog) {
        if (definition == null) {
            return List.of();
        }
        Map<String, ConditionFieldDefinition> fields = new LinkedHashMap<>();
        if (catalog != null) {
            for (ConditionFieldDefinition field : catalog) {
                fields.put(field.field(), field);
            }
        }
        List<Finding> findings = new ArrayList<>();
        walk(definition.nodes(), fields, findings);
        return List.copyOf(findings);
    }

    private static void walk(
            List<DesignNode> nodes,
            Map<String, ConditionFieldDefinition> fields,
            List<Finding> findings) {
        if (nodes == null) {
            return;
        }
        for (DesignNode node : nodes) {
            if (node instanceof ConditionNode condition) {
                analyzeCondition(condition, fields, findings);
                for (Branch branch : condition.branches()) {
                    walk(branch.nodes(), fields, findings);
                }
                if (condition.defaultBranch() != null) {
                    walk(condition.defaultBranch().nodes(), fields, findings);
                }
            }
        }
    }

    private static void analyzeCondition(
            ConditionNode node,
            Map<String, ConditionFieldDefinition> fields,
            List<Finding> findings) {
        if (node.branches().isEmpty()) {
            return;
        }
        try {
            analyzeBranches(node, fields, findings);
        } catch (IllegalArgumentException unsupported) {
            // 字段校验已在上游把关；分析遇到无法解析的阈值时保守跳过，不误报不可达。
        }
    }

    private static void analyzeBranches(
            ConditionNode node,
            Map<String, ConditionFieldDefinition> fields,
            List<Finding> findings) {
        // 收集节点内所有条件用到的字段及其候选取值（按字段分组，构造笛卡尔积）。
        Map<String, List<Condition>> rulesByField = new LinkedHashMap<>();
        for (Branch branch : node.branches()) {
            for (ConditionGroup group : branch.groups()) {
                for (Condition rule : group.conditions()) {
                    ConditionFieldDefinition field = fields.get(rule.field());
                    if (field == null) {
                        return;
                    }
                    rulesByField.computeIfAbsent(rule.field(), key -> new ArrayList<>()).add(rule);
                }
            }
        }
        if (rulesByField.isEmpty()) {
            return;
        }
        List<String> fieldOrder = new ArrayList<>(rulesByField.keySet());
        Map<String, ConditionFieldDefinition> fieldDefs = new LinkedHashMap<>();
        Map<String, List<Object>> candidates = new LinkedHashMap<>();
        long combinations = 1;
        for (String fieldId : fieldOrder) {
            ConditionFieldDefinition field = fields.get(fieldId);
            List<Object> values = candidatesFor(field, rulesByField.get(fieldId));
            if (values == null || values.isEmpty()) {
                return;
            }
            fieldDefs.put(fieldId, field);
            candidates.put(fieldId, values);
            combinations *= values.size();
            if (combinations > MAX_COMBINATIONS) {
                return;
            }
        }

        int branchCount = node.branches().size();
        boolean[] standalone = new boolean[branchCount];
        boolean[] reachable = new boolean[branchCount];
        boolean[][] overlap = new boolean[branchCount][branchCount];
        Map<String, Object> assignment = new LinkedHashMap<>();

        enumerate(fieldOrder, 0, candidates, assignment, () -> {
            boolean[] matched = new boolean[branchCount];
            for (int i = 0; i < branchCount; i++) {
                matched[i] = branchMatches(node.branches().get(i), fieldDefs, assignment);
            }
            for (int i = 0; i < branchCount; i++) {
                if (!matched[i]) {
                    continue;
                }
                standalone[i] = true;
                boolean preempted = false;
                for (int j = 0; j < i; j++) {
                    if (matched[j]) {
                        overlap[i][j] = true;
                        overlap[j][i] = true;
                        preempted = true;
                    }
                }
                if (!preempted) {
                    reachable[i] = true;
                }
            }
        });

        String nodeLabel = label(node.name(), node.id());
        for (int i = 0; i < branchCount; i++) {
            Branch branch = node.branches().get(i);
            String branchLabel = label(branch.name(), branch.id());
            if (!standalone[i]) {
                findings.add(new Finding(
                        LEVEL_BLOCKING,
                        node.id(),
                        branch.id(),
                        "条件分支节点[" + nodeLabel + "]的分支[" + branchLabel
                                + "]永远不可达：分支内条件相互矛盾，没有任何取值可以满足"));
                continue;
            }
            if (!reachable[i]) {
                List<String> covering = new ArrayList<>();
                for (int j = 0; j < i; j++) {
                    if (overlap[i][j]) {
                        covering.add(label(node.branches().get(j).name(), node.branches().get(j).id()));
                    }
                }
                String coveringText = covering.isEmpty() ? "前面的分支" : "更高优先级分支[" + String.join("、", covering) + "]";
                findings.add(new Finding(
                        LEVEL_BLOCKING,
                        node.id(),
                        branch.id(),
                        "条件分支节点[" + nodeLabel + "]的分支[" + branchLabel
                                + "]永远不可达：" + coveringText + "已覆盖其全部取值"));
                continue;
            }
            for (int j = 0; j < i; j++) {
                if (overlap[i][j]) {
                    Branch earlier = node.branches().get(j);
                    String earlierLabel = label(earlier.name(), earlier.id());
                    findings.add(new Finding(
                            LEVEL_WARNING,
                            node.id(),
                            branch.id(),
                            "条件分支节点[" + nodeLabel + "]的分支[" + branchLabel
                                    + "]与更高优先级分支[" + earlierLabel
                                    + "]存在部分重叠，重叠取值按更高优先级分支流转"));
                    break;
                }
            }
        }
    }

    private static void enumerate(
            List<String> fields,
            int index,
            Map<String, List<Object>> candidates,
            Map<String, Object> current,
            Runnable action) {
        if (index == fields.size()) {
            action.run();
            return;
        }
        String field = fields.get(index);
        for (Object value : candidates.get(field)) {
            current.put(field, value);
            enumerate(fields, index + 1, candidates, current, action);
        }
        current.remove(field);
    }

    private static boolean branchMatches(
            Branch branch,
            Map<String, ConditionFieldDefinition> fields,
            Map<String, Object> assignment) {
        for (ConditionGroup group : branch.groups()) {
            if (group.conditions().isEmpty()) {
                continue;
            }
            boolean all = true;
            for (Condition rule : group.conditions()) {
                ConditionFieldDefinition field = fields.get(rule.field());
                if (field == null || !ruleMatches(rule, field, assignment.get(rule.field()))) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    private static boolean ruleMatches(Condition rule, ConditionFieldDefinition field, Object raw) {
        ConditionOperator operator = ConditionOperator.of(rule.operator());
        if (operator == null || !field.type().supports(operator)) {
            throw new IllegalArgumentException("unsupported operator");
        }
        if (operator == ConditionOperator.IS_EMPTY) {
            return isEmpty(raw);
        }
        if (isEmpty(raw)) {
            return false;
        }
        ConditionFieldType type = field.type();
        return switch (type) {
            case AMOUNT, NUMBER -> numericMatches(rule, operator, (BigDecimal) raw);
            case DATE -> dateMatches(rule, operator, (LocalDate) raw);
            case BOOLEAN -> booleanMatches(operator, (Boolean) raw);
            case OPTION -> optionMatches(rule, operator, (String) raw);
            case MULTI_OPTION -> multiOptionMatches(rule, operator, raw);
            case DEPT, USER -> membershipMatches(rule, operator, (String) raw);
            case TEXT -> textMatches(rule, operator, (String) raw);
        };
    }

    private static boolean numericMatches(Condition rule, ConditionOperator operator, BigDecimal actual) {
        BigDecimal expected = new BigDecimal(rule.value().trim());
        return switch (operator) {
            case GT -> actual.compareTo(expected) > 0;
            case GTE -> actual.compareTo(expected) >= 0;
            case EQ -> actual.compareTo(expected) == 0;
            case NE -> actual.compareTo(expected) != 0;
            case LT -> actual.compareTo(expected) < 0;
            case LTE -> actual.compareTo(expected) <= 0;
            case BETWEEN -> {
                BigDecimal upper = new BigDecimal(rule.valueTo().trim());
                yield actual.compareTo(expected) >= 0 && actual.compareTo(upper) <= 0;
            }
            default -> false;
        };
    }

    private static boolean dateMatches(Condition rule, ConditionOperator operator, LocalDate actual) {
        LocalDate expected = LocalDate.parse(rule.value().trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        return switch (operator) {
            case BEFORE -> actual.isBefore(expected);
            case AFTER -> actual.isAfter(expected);
            case BETWEEN -> {
                LocalDate upper = LocalDate.parse(rule.valueTo().trim(), DateTimeFormatter.ISO_LOCAL_DATE);
                yield !actual.isBefore(expected) && !actual.isAfter(upper);
            }
            default -> false;
        };
    }

    private static boolean booleanMatches(ConditionOperator operator, Boolean actual) {
        return switch (operator) {
            case IS_TRUE -> actual;
            case IS_FALSE -> !actual;
            default -> false;
        };
    }

    private static boolean optionMatches(Condition rule, ConditionOperator operator, String raw) {
        String actual = raw.trim();
        return switch (operator) {
            case EQ -> actual.equals(rule.value().trim());
            case NE -> !actual.equals(rule.value().trim());
            case ONE_OF -> splitTokens(rule.value()).contains(actual);
            default -> false;
        };
    }

    @SuppressWarnings("unchecked")
    private static boolean multiOptionMatches(Condition rule, ConditionOperator operator, Object raw) {
        Set<String> actual = (Set<String>) raw;
        Set<String> expected = splitTokens(rule.value());
        return switch (operator) {
            case CONTAINS_ANY -> expected.stream().anyMatch(actual::contains);
            case CONTAINS_ALL -> !expected.isEmpty() && actual.containsAll(expected);
            default -> false;
        };
    }

    private static boolean membershipMatches(Condition rule, ConditionOperator operator, String raw) {
        String actual = raw.trim();
        Set<String> expected = splitTokens(rule.value());
        boolean contained = expected.contains(actual);
        return operator == ConditionOperator.IN ? contained : !contained;
    }

    private static boolean textMatches(Condition rule, ConditionOperator operator, String raw) {
        String actual = raw.trim();
        String expected = rule.value().trim();
        return switch (operator) {
            case EQ -> actual.equals(expected);
            case CONTAINS -> actual.contains(expected);
            default -> false;
        };
    }

    private static boolean isEmpty(Object raw) {
        if (raw == null) {
            return true;
        }
        if (raw instanceof String text) {
            return text.trim().isEmpty();
        }
        if (raw instanceof Set<?> set) {
            return set.isEmpty();
        }
        return false;
    }

    /** 为字段构造涵盖所有真值类别的候选取值；返回 null 表示无法完备枚举，需保守跳过。 */
    private static List<Object> candidatesFor(
            ConditionFieldDefinition field, List<Condition> rules) {
        return switch (field.type()) {
            case AMOUNT, NUMBER -> numericCandidates(rules);
            case DATE -> dateCandidates(rules);
            case BOOLEAN -> Arrays.asList(null, Boolean.TRUE, Boolean.FALSE);
            case OPTION -> optionCandidates(rules);
            case MULTI_OPTION -> multiOptionCandidates(rules);
            case DEPT, USER -> membershipCandidates(rules);
            case TEXT -> textCandidates(rules);
        };
    }

    private static List<Object> numericCandidates(List<Condition> rules) {
        TreeSet<BigDecimal> thresholds = new TreeSet<>();
        for (Condition rule : rules) {
            thresholds.add(new BigDecimal(rule.value().trim()));
            if (ConditionOperator.BETWEEN == ConditionOperator.of(rule.operator())) {
                thresholds.add(new BigDecimal(rule.valueTo().trim()));
            }
        }
        List<Object> values = new ArrayList<>();
        values.add(null);
        if (thresholds.isEmpty()) {
            values.add(BigDecimal.ZERO);
            return values;
        }
        List<BigDecimal> ordered = new ArrayList<>(thresholds);
        for (int i = 0; i < ordered.size(); i++) {
            BigDecimal point = ordered.get(i);
            values.add(point);
            if (i + 1 < ordered.size()) {
                BigDecimal next = ordered.get(i + 1);
                values.add(point.add(next).divide(BigDecimal.valueOf(2)));
            }
        }
        values.add(ordered.get(0).subtract(BigDecimal.ONE));
        values.add(ordered.get(ordered.size() - 1).add(BigDecimal.ONE));
        return values;
    }

    private static List<Object> dateCandidates(List<Condition> rules) {
        TreeSet<LocalDate> thresholds = new TreeSet<>();
        for (Condition rule : rules) {
            thresholds.add(parseDate(rule.value()));
            if (ConditionOperator.BETWEEN == ConditionOperator.of(rule.operator())) {
                thresholds.add(parseDate(rule.valueTo()));
            }
        }
        List<Object> values = new ArrayList<>();
        values.add(null);
        if (thresholds.isEmpty()) {
            values.add(LocalDate.of(2000, 1, 1));
            return values;
        }
        List<LocalDate> ordered = new ArrayList<>(thresholds);
        for (int i = 0; i < ordered.size(); i++) {
            LocalDate point = ordered.get(i);
            values.add(point);
            if (i + 1 < ordered.size()) {
                LocalDate next = ordered.get(i + 1);
                if (ChronoUnit.DAYS.between(point, next) > 1) {
                    values.add(point.plusDays(1));
                }
            }
        }
        values.add(ordered.get(0).minusDays(1));
        values.add(ordered.get(ordered.size() - 1).plusDays(1));
        return values;
    }

    private static List<Object> optionCandidates(List<Condition> rules) {
        Set<String> literals = new LinkedHashSet<>();
        for (Condition rule : rules) {
            if (ConditionOperator.ONE_OF == ConditionOperator.of(rule.operator())) {
                literals.addAll(splitTokens(rule.value()));
            } else {
                String value = rule.value().trim();
                if (StringUtils.hasText(value)) {
                    literals.add(value);
                }
            }
        }
        List<Object> values = new ArrayList<>();
        values.add(null);
        values.addAll(literals);
        String sentinel = "__cond_other__";
        while (literals.contains(sentinel)) {
            sentinel = sentinel + "_";
        }
        values.add(sentinel);
        return values;
    }

    private static List<Object> membershipCandidates(List<Condition> rules) {
        Set<String> ids = new LinkedHashSet<>();
        for (Condition rule : rules) {
            ids.addAll(splitTokens(rule.value()));
        }
        List<Object> values = new ArrayList<>();
        values.add(null);
        values.addAll(ids);
        long sentinelId = 999_999_999L;
        while (ids.contains(String.valueOf(sentinelId))) {
            sentinelId++;
        }
        values.add(String.valueOf(sentinelId));
        return values;
    }

    private static List<Object> multiOptionCandidates(List<Condition> rules) {
        Set<String> tokens = new LinkedHashSet<>();
        for (Condition rule : rules) {
            tokens.addAll(splitTokens(rule.value()));
        }
        if (tokens.size() > MAX_MULTI_OPTION_TOKENS) {
            return null;
        }
        List<String> ordered = new ArrayList<>(tokens);
        List<Object> values = new ArrayList<>();
        values.add(null);
        int total = 1 << ordered.size();
        for (int mask = 1; mask < total; mask++) {
            Set<String> subset = new LinkedHashSet<>();
            for (int bit = 0; bit < ordered.size(); bit++) {
                if ((mask & (1 << bit)) != 0) {
                    subset.add(ordered.get(bit));
                }
            }
            values.add(Set.copyOf(subset));
        }
        return values;
    }

    private static List<Object> textCandidates(List<Condition> rules) {
        Set<String> literals = new LinkedHashSet<>();
        for (Condition rule : rules) {
            if (ConditionOperator.IS_EMPTY == ConditionOperator.of(rule.operator())) {
                continue;
            }
            String value = rule.value().trim();
            if (StringUtils.hasText(value)) {
                literals.add(value);
            }
        }
        List<String> ordered = new ArrayList<>(literals);
        List<Object> values = new ArrayList<>();
        values.add(null);
        values.add("");
        if (ordered.isEmpty()) {
            values.add("x");
            return values;
        }
        if (ordered.size() > MAX_TEXT_LITERALS) {
            return null;
        }
        values.add(TEXT_SEPARATOR);
        for (String literal : ordered) {
            values.add(literal);
            values.add(literal + TEXT_SEPARATOR);
        }
        int total = 1 << ordered.size();
        for (int mask = 1; mask < total; mask++) {
            StringBuilder joined = new StringBuilder();
            for (int bit = 0; bit < ordered.size(); bit++) {
                if ((mask & (1 << bit)) != 0) {
                    if (!joined.isEmpty()) {
                        joined.append(TEXT_SEPARATOR);
                    }
                    joined.append(ordered.get(bit));
                }
            }
            values.add(joined.toString());
        }
        return values;
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("invalid date threshold", invalid);
        }
    }

    private static Set<String> splitTokens(String raw) {
        Set<String> tokens = new LinkedHashSet<>();
        if (!StringUtils.hasText(raw)) {
            return tokens;
        }
        for (String token : raw.trim().split("[\\s,，;；]+")) {
            if (StringUtils.hasText(token)) {
                tokens.add(token.trim());
            }
        }
        return tokens;
    }

    private static String label(String name, String id) {
        return StringUtils.hasText(name) ? name : id;
    }

    /** 供 {@link ProcessDesignDefinition#requirePublishable} 使用的阻断结论列表。 */
    public static List<Finding> blockingFindings(
            ProcessDesignDefinition.Definition definition, List<ConditionFieldDefinition> catalog) {
        return analyze(definition, catalog).stream()
                .filter(finding -> LEVEL_BLOCKING.equals(finding.level()))
                .toList();
    }

}
