package com.lautung.lingshu.oa.process.design.condition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** form-create 必填语义（ADR 0035，review #587）：与发起动态必填共用同一 owner。 */
class FormFieldExtractorTest {

    @Test
    void nonEmptyStringRequiredIsRequiredWithCustomMessage() {
        List<FormFieldExtractor.RawField> fields = FormFieldExtractor.extract("""
                [{"type":"input","field":"reason","title":"原因","$required":"请填写原因"}]
                """);
        assertEquals(1, fields.size());
        assertTrue(fields.get(0).required());
        assertTrue(FormFieldExtractor.isRequired(fields.get(0).rule()));
        assertEquals("请填写原因",
                FormFieldExtractor.requiredMessage(fields.get(0).rule(), "reason"));
    }

    @Test
    void requiredSemanticsMatchProcessStartSupport() {
        assertTrue(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":true}"));
        assertTrue(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":\"请填写原因\"}"));
        assertTrue(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":\"true\"}"));
        assertFalse(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":false}"));
        assertFalse(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":\"\"}"));
        assertFalse(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"$required\":false,"
                + "\"effect\":{\"required\":true}}"));
        assertTrue(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"effect\":{\"required\":true}}"));
        assertFalse(requiredOf("{\"type\":\"input\",\"field\":\"a\",\"effect\":{\"required\":false}}"));
        assertFalse(requiredOf("{\"type\":\"input\",\"field\":\"a\"}"));
    }

    @Test
    void trueAndCustomMessageAreBothRequiredAndProduceSameDiffRequirement() {
        List<FormFieldExtractor.RawField> boolRequired = FormFieldExtractor.extract(
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\",\"$required\":true}]");
        List<FormFieldExtractor.RawField> customRequired = FormFieldExtractor.extract(
                "[{\"type\":\"input\",\"field\":\"reason\",\"title\":\"原因\",\"$required\":\"请填写原因\"}]");
        assertTrue(boolRequired.get(0).required());
        assertTrue(customRequired.get(0).required());
    }

    private static boolean requiredOf(String ruleJson) {
        List<FormFieldExtractor.RawField> fields =
                FormFieldExtractor.extract("[" + ruleJson + "]");
        assertEquals(1, fields.size(), ruleJson);
        return fields.get(0).required();
    }
}
