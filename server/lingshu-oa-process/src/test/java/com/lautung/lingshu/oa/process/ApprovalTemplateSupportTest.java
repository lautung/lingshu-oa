package com.lautung.lingshu.oa.process;

import com.lautung.lingshu.oa.model.process.OaBusinessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.process.ProcessTemplateDef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 模板业务类型解析唯一 owner（review #587）：发布检查、模拟、产物导出与目录共用同一口径。 */
class ApprovalTemplateSupportTest {

    private static ProcessTemplate version(Long id, Long templateId) {
        ProcessTemplate version = new ProcessTemplate();
        version.setId(id);
        version.setTemplateId(templateId);
        return version;
    }

    private static ProcessTemplateDef def(String purpose, String businessType) {
        ProcessTemplateDef def = new ProcessTemplateDef();
        def.setPurpose(purpose);
        def.setBusinessType(businessType);
        return def;
    }

    private static OaBusinessTemplate binding(String businessType, Long templateId) {
        OaBusinessTemplate binding = new OaBusinessTemplate();
        binding.setBusinessType(businessType);
        binding.setProcessTemplateId(templateId);
        return binding;
    }

    @Test
    void businessPurposeWithTypeWinsOverBindings() {
        assertEquals("expense.claim", ApprovalTemplateSupport.resolveBusinessType(
                version(11L, 7L),
                def(ApprovalTemplateSupport.用途_业务, "expense.claim"),
                List.of(binding("attendance.leave", 7L))));
    }

    @Test
    void fallsBackToBindingByTemplateIdWhenPurposeIsGenericOrBusinessTypeMissing() {
        assertEquals("expense.claim", ApprovalTemplateSupport.resolveBusinessType(
                version(11L, 7L),
                def(ApprovalTemplateSupport.用途_通用, null),
                List.of(binding("attendance.leave", 9L), binding("expense.claim", 7L))));
        assertEquals("attendance.leave", ApprovalTemplateSupport.resolveBusinessType(
                version(11L, 7L),
                def(ApprovalTemplateSupport.用途_业务, "   "),
                List.of(binding("attendance.leave", 7L))));
    }

    @Test
    void fallsBackToLegacyVersionIdBindingAndToleratesMissingIds() {
        assertEquals("expense.claim", ApprovalTemplateSupport.resolveBusinessType(
                version(5L, null),
                null,
                List.of(binding("expense.claim", 5L))));
        assertNull(ApprovalTemplateSupport.resolveBusinessType(
                version(null, null), null, List.of(binding("expense.claim", 5L))));
        assertNull(ApprovalTemplateSupport.resolveBusinessType(
                version(5L, 7L), null, List.of(binding("   ", 7L))));
        assertNull(ApprovalTemplateSupport.resolveBusinessType(null, null, List.of()));
    }

    @Test
    void templateLayerIdDoesNotFallBackToVersionIdWhenBothPresent() {
        assertNull(ApprovalTemplateSupport.resolveBusinessType(
                version(42L, 7L),
                def(ApprovalTemplateSupport.用途_通用, null),
                List.of(binding("expense.claim", 42L))));
    }
}
