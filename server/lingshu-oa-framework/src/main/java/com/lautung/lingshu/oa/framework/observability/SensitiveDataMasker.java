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
        int length = text.length();
        int searchFrom = 0;
        int copyFrom = 0;
        StringBuilder sb = null;
        while (searchFrom < length) {
            KeyValueMatch match = findKeyValueMatch(text, searchFrom);
            if (match == null) {
                break;
            }
            String rawValue = match.rawValue();
            String replacementValue = null;
            if (!rawValue.isBlank() && !"null".equals(rawValue.trim())) {
                if (isSensitiveField(match.key())) {
                    replacementValue = MASKED;
                } else if (isPhoneField(match.key())) {
                    replacementValue = maskPhoneValue(rawValue);
                }
            }

            if (replacementValue == null) {
                // 非敏感键只前进到分隔符之后，防止异常前缀（如 "IllegalStateException: ..."）把后续键值一并吞掉。
                searchFrom = match.separatorEnd();
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(length);
            }
            sb.append(text, copyFrom, match.start());
            if (match.quotedKey()) {
                sb.append('"').append(match.key()).append('"');
            } else {
                sb.append(match.key());
            }
            sb.append(match.separator());
            if (match.quotedValue()) {
                sb.append('"').append(replacementValue).append('"');
            } else {
                sb.append(replacementValue);
            }
            copyFrom = match.end();
            searchFrom = match.end();
        }
        if (sb == null) {
            return text;
        }
        sb.append(text, copyFrom, length);
        return sb.toString();
    }

    /**
     * 线性扫描下一个 {@code key=value} / {@code "key":"value"} 候选。
     *
     * <p>不使用回溯正则：旧正则的 key 段在大段无分隔符文本上会从每个起点贪婪匹配到末尾再逐字符回溯，
     * 形成 O(n²)。这里只检查每个连续 key 字符段的首字母，分隔符与值按位置直接前进。
     */
    private static KeyValueMatch findKeyValueMatch(String text, int from) {
        int length = text.length();
        int index = from;
        while (index < length) {
            char c = text.charAt(index);
            if (c == '"') {
                KeyValueMatch quoted = quotedKeyMatch(text, index);
                if (quoted != null) {
                    return quoted;
                }
                index++;
                continue;
            }
            if (isKeyChar(c)) {
                int runEnd = index + 1;
                while (runEnd < length && isKeyChar(text.charAt(runEnd))) {
                    runEnd++;
                }
                int firstLetter = index;
                while (firstLetter < runEnd && !isAsciiLetter(text.charAt(firstLetter))) {
                    firstLetter++;
                }
                if (firstLetter < runEnd) {
                    KeyValueMatch unquoted = unquotedKeyMatch(text, firstLetter, runEnd);
                    if (unquoted != null) {
                        return unquoted;
                    }
                }
                index = runEnd;
                continue;
            }
            index++;
        }
        return null;
    }

    private static KeyValueMatch quotedKeyMatch(String text, int quoteIndex) {
        int keyStart = quoteIndex + 1;
        if (keyStart >= text.length() || !isAsciiLetter(text.charAt(keyStart))) {
            return null;
        }
        int keyEnd = keyStart + 1;
        while (keyEnd < text.length() && isKeyChar(text.charAt(keyEnd))) {
            keyEnd++;
        }
        if (keyEnd >= text.length() || text.charAt(keyEnd) != '"') {
            return null;
        }
        int separatorStart = keyEnd + 1;
        int separatorEnd = separatorEnd(text, separatorStart);
        if (separatorEnd < 0) {
            return null;
        }
        return buildKeyValueMatch(text, quoteIndex, separatorStart, separatorEnd,
                text.substring(keyStart, keyEnd), true);
    }

    private static KeyValueMatch unquotedKeyMatch(String text, int keyStart, int keyEnd) {
        int separatorEnd = separatorEnd(text, keyEnd);
        if (separatorEnd < 0) {
            return null;
        }
        return buildKeyValueMatch(text, keyStart, keyEnd, separatorEnd,
                text.substring(keyStart, keyEnd), false);
    }

    /** 匹配 {@code \s*[=:]\s*}，返回分隔符段结束位置；不匹配返回 -1。 */
    private static int separatorEnd(String text, int from) {
        int index = skipRegexWhitespace(text, from);
        if (index >= text.length()) {
            return -1;
        }
        char separator = text.charAt(index);
        if (separator != '=' && separator != ':') {
            return -1;
        }
        return skipRegexWhitespace(text, index + 1);
    }

    private static int skipRegexWhitespace(String text, int from) {
        int length = text.length();
        int index = from;
        while (index < length && isRegexWhitespace(text.charAt(index))) {
            index++;
        }
        return index;
    }

    private static KeyValueMatch buildKeyValueMatch(String text, int start, int separatorStart, int separatorEnd,
            String key, boolean quotedKey) {
        int length = text.length();
        int valueStart = separatorEnd;
        boolean quotedValue = false;
        String rawValue;
        int end;
        if (valueStart < length && text.charAt(valueStart) == '"') {
            int closingQuote = text.indexOf('"', valueStart + 1);
            if (closingQuote >= 0) {
                quotedValue = true;
                rawValue = text.substring(valueStart + 1, closingQuote);
                end = closingQuote + 1;
            } else {
                end = unquotedValueEnd(text, valueStart);
                rawValue = text.substring(valueStart, end);
            }
        } else {
            end = unquotedValueEnd(text, valueStart);
            rawValue = text.substring(valueStart, end);
        }
        return new KeyValueMatch(start, end, separatorEnd, key, quotedKey,
                text.substring(separatorStart, separatorEnd), quotedValue, rawValue);
    }

    private static int unquotedValueEnd(String text, int from) {
        int length = text.length();
        int index = from;
        while (index < length && !isUnquotedValueStop(text.charAt(index))) {
            index++;
        }
        return index;
    }

    private static boolean isKeyChar(char c) {
        return isAsciiLetter(c) || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isRegexWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    private static boolean isUnquotedValueStop(char c) {
        return c == ',' || c == ')' || c == ']' || c == '}' || c == '\r' || c == '\n';
    }

    private record KeyValueMatch(
            int start,
            int end,
            int separatorEnd,
            String key,
            boolean quotedKey,
            String separator,
            boolean quotedValue,
            String rawValue) {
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
