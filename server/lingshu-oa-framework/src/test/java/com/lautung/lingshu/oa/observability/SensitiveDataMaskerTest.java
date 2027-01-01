package com.lautung.lingshu.oa.observability;

import com.lautung.lingshu.oa.framework.observability.SensitiveDataMasker;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveDataMaskerTest {

    /** 线性扫描对 65KB 级文本只需毫秒；2s 给 CI 抖动留余量，修复前的回溯会明显超时。 */
    private static final Duration LARGE_TEXT_TIMEOUT = Duration.ofSeconds(2);

    @Test
    void recognizesSensitiveFieldsAcrossCaseAndUnderscores() {
        assertTrue(SensitiveDataMasker.isSensitiveField("password"));
        assertTrue(SensitiveDataMasker.isSensitiveField("OLD_PASSWORD"));
        assertTrue(SensitiveDataMasker.isSensitiveField("newPassword"));
        assertTrue(SensitiveDataMasker.isSensitiveField("confirm-password"));
        assertTrue(SensitiveDataMasker.isSensitiveField("initialPassword"));
        assertTrue(SensitiveDataMasker.isSensitiveField("token"));
        assertTrue(SensitiveDataMasker.isSensitiveField("access_token"));
        assertTrue(SensitiveDataMasker.isSensitiveField("refreshToken"));
        assertTrue(SensitiveDataMasker.isSensitiveField("secret"));
        assertTrue(SensitiveDataMasker.isSensitiveField("authorization"));
        assertTrue(SensitiveDataMasker.isSensitiveField("idCard"));
        assertTrue(SensitiveDataMasker.isSensitiveField("id_card"));
        assertTrue(SensitiveDataMasker.isSensitiveField("emergencyContactName"));
        assertTrue(SensitiveDataMasker.isSensitiveField("emergency_contact_name"));

        assertFalse(SensitiveDataMasker.isSensitiveField("username"));
        assertFalse(SensitiveDataMasker.isSensitiveField("tokenVersion"));
        assertFalse(SensitiveDataMasker.isSensitiveField(null));
    }

    @Test
    void masksIdCardsWithTrailingXWhilePreservingLongerNumericIds() {
        assertEquals("110101********123X", SensitiveDataMasker.maskText("11010119900307123X"));
        assertEquals("1234567890123456789", SensitiveDataMasker.maskText("1234567890123456789"));
        assertNull(SensitiveDataMasker.maskText(null));
    }

    @Test
    void handlesArraysAndCyclicStructuresSafely() {
        Map<String, Object> cyclic = new LinkedHashMap<>();
        cyclic.put("password", "secret");
        cyclic.put("self", cyclic);

        String formatted = SensitiveDataMasker.formatParameter(cyclic);
        assertTrue(formatted.contains("password=***"), formatted);
        assertTrue(formatted.contains("self={...}"), formatted);
        assertFalse(formatted.contains("secret"), formatted);

        List<Object> list = new ArrayList<>();
        list.add(new String[]{"13800131234", "110101199003071234"});
        list.add(new int[]{1, 2, 3});
        String arrayFormatted = SensitiveDataMasker.formatParameter(list);
        assertEquals("[[138****1234, 110101********1234], [1, 2, 3]]", arrayFormatted);
    }

    @Test
    void preservesNullValuesInTextKeyValuePairs() {
        String masked = SensitiveDataMasker.maskText("User(username=alice, password=null, phone=010-12345678)");
        assertEquals("User(username=alice, password=null, phone=***)", masked);
    }

    @Test
    void masksSensitiveKeyValuesInsideExceptionPrefixesAndNestedText() {
        assertEquals("IllegalStateException: 认证失败(token=***), 详情(password=***)",
                SensitiveDataMasker.maskText("IllegalStateException: 认证失败(token=tok-123), 详情(password=secret)"));
    }

    @Test
    void masksLargeTextWithoutSeparatorsInLinearTime() {
        String large = "needle" + "x".repeat(65_480 - "needle".length());

        String masked = assertTimeoutPreemptively(LARGE_TEXT_TIMEOUT,
                () -> SensitiveDataMasker.maskText(large));

        assertEquals(large, masked);
    }

    @Test
    void masksRepeatedNonSensitiveKeyValuesInLinearTime() {
        String repeated = "a=".repeat(131_072);

        String masked = assertTimeoutPreemptively(LARGE_TEXT_TIMEOUT,
                () -> SensitiveDataMasker.maskText(repeated));

        assertEquals(repeated, masked);
    }

    @Test
    void masksSensitiveKeyValuesEmbeddedInLargeText() {
        String filler = "x".repeat(65_536);
        String text = "payload=" + filler + "\npassword=top-secret, token=\"tok-123\"";

        String masked = assertTimeoutPreemptively(LARGE_TEXT_TIMEOUT,
                () -> SensitiveDataMasker.maskText(text));

        assertEquals("payload=" + filler + "\npassword=***, token=\"***\"", masked);
    }
}
