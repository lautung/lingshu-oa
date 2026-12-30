package com.lautung.lingshu.oa.process.design.condition;

import org.springframework.util.StringUtils;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 条件算子匹配的唯一实现（ADR 0092/0094，review #587）：真实路由/模拟与可达性分析共用
 * 同一套比较语义。调用方负责解析取值与阈值；本类只做已解析值的比较与空值判定。
 *
 * <p>边界约定：算子不受支持或缺少区间上限时抛 {@link IllegalArgumentException}——
 * 引擎转换为 201 业务拒绝，可达性分析保守跳过该节点，绝不静默当作「未命中」。
 */
public final class ConditionOperatorMatcher {

    /** 展开后的十进制文本上限（与 formValues 字节/字符上限同口径）：防止指数字符串展开打爆堆。 */
    public static final int MAX_PLAIN_NUMBER_LENGTH = 65_535;

    private ConditionOperatorMatcher() {
    }

    /** 估算 {@link BigDecimal#toPlainString()} 的字符长度，不实际展开。 */
    public static long plainTextLength(BigDecimal decimal) {
        int precision = decimal.precision();
        int scale = decimal.scale();
        long digits;
        if (scale == 0) {
            digits = precision;
        } else if (scale > 0) {
            digits = precision > scale ? (long) precision + 1 : (long) scale + 2;
        } else {
            digits = (long) precision - scale;
        }
        return decimal.signum() < 0 ? digits + 1 : digits;
    }

    /** 展开后的普通十进制文本能否安全保存/比较（拒绝超大指数）。 */
    public static boolean fitsPlainNumber(BigDecimal decimal) {
        return plainTextLength(decimal) <= MAX_PLAIN_NUMBER_LENGTH;
    }

    /** 可选字段空值：null、空白字符串、空集合或空数组。 */
    public static boolean isEmptyValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String text) {
            return text.trim().isEmpty();
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        if (value.getClass().isArray()) {
            return Array.getLength(value) == 0;
        }
        return false;
    }

    /** 正整数组织标识的规范文本：前导零（如 "01"）与运行时比较口径一致归一为 "1"。 */
    public static String canonicalId(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        long id = Long.parseLong(trimmed);
        if (id <= 0) {
            throw new NumberFormatException("non-positive id");
        }
        return Long.toString(id);
    }

    /** 阈值 token 切分：空白、英文/中文逗号与分号分隔，去空白与空 token（保持出现顺序）。 */
    public static Set<String> splitTokens(String raw) {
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

    public static boolean numeric(
            ConditionOperator operator, BigDecimal actual, BigDecimal expected, BigDecimal upper) {
        return switch (operator) {
            case GT -> actual.compareTo(expected) > 0;
            case GTE -> actual.compareTo(expected) >= 0;
            case EQ -> actual.compareTo(expected) == 0;
            case NE -> actual.compareTo(expected) != 0;
            case LT -> actual.compareTo(expected) < 0;
            case LTE -> actual.compareTo(expected) <= 0;
            case BETWEEN -> actual.compareTo(expected) >= 0
                    && actual.compareTo(requireUpper(upper)) <= 0;
            default -> throw unsupported(operator);
        };
    }

    public static boolean date(
            ConditionOperator operator, LocalDate actual, LocalDate expected, LocalDate upper) {
        return switch (operator) {
            case BEFORE -> actual.isBefore(expected);
            case AFTER -> actual.isAfter(expected);
            case BETWEEN -> !actual.isBefore(expected) && !actual.isAfter(requireUpper(upper));
            default -> throw unsupported(operator);
        };
    }

    public static boolean bool(ConditionOperator operator, boolean actual) {
        return switch (operator) {
            case IS_TRUE -> actual;
            case IS_FALSE -> !actual;
            default -> throw unsupported(operator);
        };
    }

    public static boolean option(
            ConditionOperator operator, String actual, String expectedValue, Set<String> oneOfTokens) {
        return switch (operator) {
            case EQ -> actual.equals(expectedValue);
            case NE -> !actual.equals(expectedValue);
            case ONE_OF -> oneOfTokens != null && oneOfTokens.contains(actual);
            default -> throw unsupported(operator);
        };
    }

    public static boolean multiOption(
            ConditionOperator operator, Set<String> actual, Set<String> expected) {
        return switch (operator) {
            case CONTAINS_ANY -> expected.stream().anyMatch(actual::contains);
            case CONTAINS_ALL -> !expected.isEmpty() && actual.containsAll(expected);
            default -> throw unsupported(operator);
        };
    }

    public static boolean membership(
            ConditionOperator operator, String actual, Set<String> expected) {
        boolean contained = expected != null && expected.contains(actual);
        return switch (operator) {
            case IN -> contained;
            case NOT_IN -> !contained;
            default -> throw unsupported(operator);
        };
    }

    public static boolean text(ConditionOperator operator, String actual, String expected) {
        return switch (operator) {
            case EQ -> actual.equals(expected);
            case CONTAINS -> actual.contains(expected);
            default -> throw unsupported(operator);
        };
    }

    private static <T> T requireUpper(T upper) {
        if (upper == null) {
            throw new IllegalArgumentException("missing upper threshold");
        }
        return upper;
    }

    private static IllegalArgumentException unsupported(ConditionOperator operator) {
        return new IllegalArgumentException("unsupported operator: " + operator);
    }
}
