package com.lautung.lingshu.oa.process.design.condition;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 共享条件算子匹配器（review #587）：路由/模拟与可达性分析同一套比较语义与显式错误边界。 */
class ConditionOperatorMatcherTest {

    @Test
    void emptyValuesAndTokenSplittingAreShared() {
        assertTrue(ConditionOperatorMatcher.isEmptyValue(null));
        assertTrue(ConditionOperatorMatcher.isEmptyValue("  "));
        assertTrue(ConditionOperatorMatcher.isEmptyValue(List.of()));
        assertTrue(ConditionOperatorMatcher.isEmptyValue(new String[0]));
        assertFalse(ConditionOperatorMatcher.isEmptyValue(false));
        assertFalse(ConditionOperatorMatcher.isEmptyValue(0));
        assertEquals(new LinkedHashSet<>(List.of("a", "b", "c")),
                ConditionOperatorMatcher.splitTokens(" a，b; c "));
        assertTrue(ConditionOperatorMatcher.splitTokens("  ").isEmpty());
        assertEquals("1", ConditionOperatorMatcher.canonicalId("01"));
        assertEquals("1", ConditionOperatorMatcher.canonicalId(" 1 "));
        assertThrows(NumberFormatException.class, () -> ConditionOperatorMatcher.canonicalId("0"));
        assertThrows(NumberFormatException.class, () -> ConditionOperatorMatcher.canonicalId("dept-x"));
    }

    @Test
    void numericAndDateComparisonsCoverEverySupportedOperator() {
        BigDecimal ten = new BigDecimal("10");
        BigDecimal five = new BigDecimal("5");
        BigDecimal twenty = new BigDecimal("20");
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.GT, ten, five, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.GTE, ten, ten, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.EQ, ten, ten, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.NE, ten, five, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.LT, ten, twenty, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.LTE, ten, ten, null));
        assertTrue(ConditionOperatorMatcher.numeric(ConditionOperator.BETWEEN, ten, five, twenty));
        assertFalse(ConditionOperatorMatcher.numeric(ConditionOperator.BETWEEN, ten, ten, five));

        LocalDate day = LocalDate.of(2026, 3, 10);
        assertTrue(ConditionOperatorMatcher.date(ConditionOperator.BEFORE, day, LocalDate.of(2026, 3, 11), null));
        assertTrue(ConditionOperatorMatcher.date(ConditionOperator.AFTER, day, LocalDate.of(2026, 3, 9), null));
        assertTrue(ConditionOperatorMatcher.date(ConditionOperator.BETWEEN, day,
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)));
        assertFalse(ConditionOperatorMatcher.date(ConditionOperator.BETWEEN, day,
                LocalDate.of(2026, 3, 11), LocalDate.of(2026, 3, 31)));
    }

    @Test
    void booleanOptionMultiOptionMembershipAndTextComparisonsAreShared() {
        assertTrue(ConditionOperatorMatcher.bool(ConditionOperator.IS_TRUE, true));
        assertTrue(ConditionOperatorMatcher.bool(ConditionOperator.IS_FALSE, false));
        assertTrue(ConditionOperatorMatcher.option(ConditionOperator.EQ, "vip", "vip", Set.of()));
        assertTrue(ConditionOperatorMatcher.option(ConditionOperator.NE, "normal", "vip", Set.of()));
        assertTrue(ConditionOperatorMatcher.option(ConditionOperator.ONE_OF, "vip", "",
                ConditionOperatorMatcher.splitTokens("normal,vip")));
        assertTrue(ConditionOperatorMatcher.multiOption(ConditionOperator.CONTAINS_ANY,
                Set.of("ot", "trip"), Set.of("trip")));
        assertTrue(ConditionOperatorMatcher.multiOption(ConditionOperator.CONTAINS_ALL,
                Set.of("ot", "trip"), Set.of("ot", "trip")));
        assertFalse(ConditionOperatorMatcher.multiOption(ConditionOperator.CONTAINS_ALL,
                Set.of("ot"), Set.of("ot", "trip")));
        assertTrue(ConditionOperatorMatcher.membership(ConditionOperator.IN, "801", Set.of("801")));
        assertTrue(ConditionOperatorMatcher.membership(ConditionOperator.NOT_IN, "801", Set.of("802")));
        assertTrue(ConditionOperatorMatcher.text(ConditionOperator.EQ, "abc", "abc"));
        assertTrue(ConditionOperatorMatcher.text(ConditionOperator.CONTAINS, "abcdef", "bcd"));
    }

    @Test
    void unsupportedOperatorOrMissingUpperThresholdFailsExplicitly() {
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.numeric(ConditionOperator.CONTAINS, BigDecimal.ONE, BigDecimal.ONE, null));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.numeric(ConditionOperator.BETWEEN, BigDecimal.ONE, BigDecimal.ONE, null));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.date(ConditionOperator.BETWEEN,
                        LocalDate.now(), LocalDate.now(), null));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.bool(ConditionOperator.EQ, true));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.option(ConditionOperator.CONTAINS, "a", "a", Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.multiOption(ConditionOperator.EQ, Set.of(), Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.membership(ConditionOperator.EQ, "1", Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionOperatorMatcher.text(ConditionOperator.GT, "a", "a"));
    }
}
