package com.lautung.lingshu.oa.framework.observability;

import java.lang.reflect.Array;
import java.time.temporal.Temporal;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一的日志与审计 PII / 凭据脱敏工具：供审计参数序列化（{@code OperParamSanitizer}）与慢 SQL 日志
 * （{@link SlowSqlLoggingInterceptor}）共用字段黑名单，避免维护两份清单。
 */
public final class SensitiveDataMasker {

    public static final String MASKED = "***";

    private static final int MAX_FORMAT_DEPTH = 8;

    private static final Set<String> NORMALIZED_SENSITIVE_FIELDS = Set.of(
            "password",
            "oldpassword",
            "newpassword",
            "confirmpassword",
            "initialpassword",
            "token",
            "accesstoken",
            "refreshtoken",
            "secret",
            "authorization",
            "idcard",
            "emergencycontactname");

    private static final Set<String> NORMALIZED_PHONE_FIELDS = Set.of(
            "phone",
            "mobile",
            "emergencycontactphone");

    /** 匹配常见 Java toString / Map / JSON 里的 key=value 或 "key":"value" 片段。 */
    private static final Pattern KEY_VALUE_FIELD = Pattern.compile(
            "(?i)(\"?)([a-z][a-z0-9_-]*)(\\1)(\\s*[=:]\\s*)(?:\"([^\"]*)\"|([^,)\\]}\\r\\n]*))");

    /** 匹配 18 位中国居民身份证号（含末位 X/x），保留前 6 位与后 4 位。 */
    private static final Pattern CN_ID_CARD = Pattern.compile(
            "(?<![0-9A-Za-z])([1-9]\\d{5})(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])(\\d{3}[\\dXx])(?![0-9A-Za-z])");

    private static final Pattern POSITIONAL_ALIAS_KEY = Pattern.compile("^(?:param|arg)\\d+$");

    private SensitiveDataMasker() {
    }

    /** 大小写不敏感，并忽略下划线/连字符（如 {@code id_card} 与 {@code idCard} 同义）。 */
    public static boolean isSensitiveField(String fieldName) {
        String normalized = normalizeFieldName(fieldName);
        return normalized != null && NORMALIZED_SENSITIVE_FIELDS.contains(normalized);
    }

    public static boolean isPhoneField(String fieldName) {
        String normalized = normalizeFieldName(fieldName);
        return normalized != null && NORMALIZED_PHONE_FIELDS.contains(normalized);
    }

    /** 对自由文本或对象 toString 串执行敏感字段键值替换、手机号打码与身份证号打码。 */
    public static String maskText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String maskedFields = maskKeyValueFields(text);
        String maskedPhones = PhoneNumberMasker.mask(maskedFields);
        return maskIdCards(maskedPhones);
    }

    /** 对 MyBatis 参数对象做结构化脱敏（Map/ParamMap/Collection/数组/实体/标量）。 */
    public static String formatParameter(Object parameter) {
        return formatParameter(parameter, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
    }

    private static String formatParameter(Object parameter, Set<Object> visited, int depth) {
        if (parameter == null) {
            return "null";
        }
        if (parameter instanceof CharSequence cs) {
            return maskText(cs.toString());
        }
        if (parameter instanceof Number
                || parameter instanceof Boolean
                || parameter instanceof Enum<?>
                || parameter instanceof Temporal
                || parameter instanceof Date
                || parameter instanceof UUID) {
            return String.valueOf(parameter);
        }
        if (depth >= MAX_FORMAT_DEPTH) {
            return maskText(String.valueOf(parameter));
        }
        if (parameter instanceof Map<?, ?> map) {
            if (!visited.add(map)) {
                return "{...}";
            }
            try {
                return formatMap(map, visited, depth);
            } finally {
                visited.remove(map);
            }
        }
        if (parameter instanceof Collection<?> collection) {
            if (!visited.add(collection)) {
                return "[...]";
            }
            try {
                return formatCollection(collection, visited, depth);
            } finally {
                visited.remove(collection);
            }
        }
        if (parameter.getClass().isArray()) {
            if (!visited.add(parameter)) {
                return "[...]";
            }
            try {
                return formatArray(parameter, visited, depth);
            } finally {
                visited.remove(parameter);
            }
        }
        return maskText(String.valueOf(parameter));
    }

    private static String formatMap(Map<?, ?> map, Set<Object> visited, int depth) {
        Set<Object> sensitiveValues = new HashSet<>();
        Set<Object> phoneValues = new HashSet<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getValue() == null || entry.getKey() == null) {
                continue;
            }
            String key = String.valueOf(entry.getKey());
            if (isSensitiveField(key)) {
                sensitiveValues.add(entry.getValue());
            } else if (isPhoneField(key)) {
                phoneValues.add(entry.getValue());
            }
        }

        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            String keyText = entry.getKey() == null ? "null" : String.valueOf(entry.getKey());
            Object value = entry.getValue();
            sb.append(keyText).append('=');
            if (value == null) {
                sb.append("null");
            } else if (isSensitiveField(keyText)
                    || (isPositionalAliasKey(keyText) && sensitiveValues.contains(value))) {
                sb.append(MASKED);
            } else if (isPhoneField(keyText)
                    || (isPositionalAliasKey(keyText) && phoneValues.contains(value))) {
                sb.append(maskPhoneValue(String.valueOf(value)));
            } else {
                sb.append(formatParameter(value, visited, depth + 1));
            }
        }
        return sb.append('}').toString();
    }

    private static String formatCollection(Collection<?> collection, Set<Object> visited, int depth) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Object item : collection) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(formatParameter(item, visited, depth + 1));
        }
        return sb.append(']').toString();
    }

    private static String formatArray(Object array, Set<Object> visited, int depth) {
        int length = Array.getLength(array);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(formatParameter(Array.get(array, i), visited, depth + 1));
        }
        return sb.append(']').toString();
    }

    private static String maskKeyValueFields(String text) {
        Matcher matcher = KEY_VALUE_FIELD.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int lastAppendPos = 0;
        boolean changed = false;
        do {
            String quote = matcher.group(1);
            String key = matcher.group(2);
            String separator = matcher.group(4);
            String quotedValue = matcher.group(5);
            String rawValue = quotedValue != null ? quotedValue : matcher.group(6);

            String replacementValue = null;
            if (rawValue != null && !rawValue.isBlank() && !"null".equals(rawValue.trim())) {
                if (isSensitiveField(key)) {
                    replacementValue = MASKED;
                } else if (isPhoneField(key)) {
                    replacementValue = maskPhoneValue(rawValue);
                }
            }

            if (replacementValue == null) {
                // 非敏感键只前进到分隔符之后，防止异常前缀（如 "IllegalStateException: ..."）把后续键值一并吞掉。
                int afterSeparator = matcher.end(4);
                sb.append(text, lastAppendPos, afterSeparator);
                lastAppendPos = afterSeparator;
            } else {
                changed = true;
                sb.append(text, lastAppendPos, matcher.start());
                String formattedValue = quotedValue != null ? '"' + replacementValue + '"' : replacementValue;
                sb.append(quote).append(key).append(quote).append(separator).append(formattedValue);
                lastAppendPos = matcher.end();
            }
        } while (matcher.find(lastAppendPos));
        if (!changed) {
            return text;
        }
        sb.append(text, lastAppendPos, text.length());
        return sb.toString();
    }

    private static String maskIdCards(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher matcher = CN_ID_CARD.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        do {
            matcher.appendReplacement(sb,
                    Matcher.quoteReplacement(matcher.group(1) + "********" + matcher.group(2)));
        } while (matcher.find());
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String maskPhoneValue(String rawValue) {
        if (rawValue == null || rawValue.isBlank() || "null".equals(rawValue.trim())) {
            return rawValue;
        }
        String masked = PhoneNumberMasker.mask(rawValue);
        return masked.equals(rawValue) ? MASKED : masked;
    }

    private static boolean isPositionalAliasKey(String key) {
        return POSITIONAL_ALIAS_KEY.matcher(key.toLowerCase(Locale.ROOT)).matches();
    }

    private static String normalizeFieldName(String fieldName) {
        if (fieldName == null || fieldName.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(fieldName.length());
        for (int i = 0; i < fieldName.length(); i++) {
            char c = fieldName.charAt(i);
            if (c != '_' && c != '-') {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }
}
