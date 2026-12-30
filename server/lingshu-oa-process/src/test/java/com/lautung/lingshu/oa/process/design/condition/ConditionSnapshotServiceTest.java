package com.lautung.lingshu.oa.process.design.condition;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.repository.ProcessOrgReadRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 条件字段快照构建与往返（#576，ADR 0094）：字段原值精确保存、不随客户端结果漂移。 */
class ConditionSnapshotServiceTest {

    private static final String FORM_PROPS = """
            [
              {"type":"inputNumber","field":"amount","title":"报销金额","props":{"precision":2}},
              {"type":"inputNumber","field":"count","title":"件数"}
            ]
            """;

    @Test
    void freezesFormValuesAndApplicantDepartmentFromTrustedData() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        SysUser stored = new SysUser();
        stored.setId(4L);
        stored.setDeptId(801L);
        when(org.findAliveUserById(4L)).thenReturn(Optional.of(stored));
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of()));

        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps(FORM_PROPS);
        SysUser applicant = new SysUser();
        applicant.setId(4L);
        applicant.setUsername("lisi");
        String json = service.snapshotJson(
                applicant, template, "{\"formData\":{\"amount\":5000.01,\"count\":\"2\"}}", null, null);

        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        assertEquals("5000.01", snapshot.field("amount").orElseThrow().value());
        assertEquals(ConditionFieldType.AMOUNT, snapshot.field("amount").orElseThrow().type());
        assertEquals("报销金额", snapshot.field("amount").orElseThrow().label());
        assertEquals("2", snapshot.field("count").orElseThrow().value());
        assertEquals("4", snapshot.field("applicantId").orElseThrow().value());
        assertEquals("801", snapshot.field("applicantDeptId").orElseThrow().value());
    }

    @Test
    void forgedSystemFieldFormValuesAreOverriddenByTrustedApplicantData() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        SysUser stored = new SysUser();
        stored.setId(4L);
        stored.setDeptId(801L);
        when(org.findAliveUserById(4L)).thenReturn(Optional.of(stored));
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of()));
        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps("""
                [
                  {"type":"input","field":"applicantId","title":"伪造申请人"},
                  {"type":"input","field":"applicantDeptId","title":"伪造部门"}
                ]
                """);
        SysUser applicant = new SysUser();
        applicant.setId(4L);
        applicant.setDeptId(801L);

        String json = service.snapshotJson(applicant, template,
                "{\"formData\":{\"applicantId\":\"5\",\"applicantDeptId\":\"999\"}}", null, null);

        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        ConditionSnapshot.Field applicantId = snapshot.field("applicantId").orElseThrow();
        ConditionSnapshot.Field applicantDeptId = snapshot.field("applicantDeptId").orElseThrow();
        assertEquals("4", applicantId.value());
        assertEquals("申请人", applicantId.label());
        assertEquals(ConditionFieldType.USER, applicantId.type());
        assertEquals("801", applicantDeptId.value());
        assertEquals("申请部门", applicantDeptId.label());
        assertEquals(ConditionFieldType.DEPT, applicantDeptId.type());
    }

    @Test
    void usesBusinessFieldProviderValuesServerSide() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        when(org.findAliveUserById(4L)).thenReturn(Optional.empty());
        ConditionFieldProvider provider = new ConditionFieldProvider() {
            @Override
            public String businessType() {
                return "expense.claim";
            }

            @Override
            public List<ConditionFieldDefinition> fields() {
                return List.of(ConditionFieldDefinition.of(
                        "totalAmount", "报销合计", ConditionFieldType.AMOUNT));
            }

            @Override
            public Map<String, Object> values(BusinessConditionContext context) {
                return Map.of("totalAmount", new java.math.BigDecimal("5000.01"));
            }
        };
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of(provider)));

        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps("[]");
        SysUser applicant = new SysUser();
        applicant.setId(4L);
        String json = service.snapshotJson(
                applicant, template, "{\"formData\":{}}", "expense.claim", 88L);

        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        assertEquals("5000.01", snapshot.field("totalAmount").orElseThrow().value());
        assertEquals("报销合计", snapshot.field("totalAmount").orElseThrow().label());
        assertNull(snapshot.field("applicantDeptId").orElseThrow().value());
    }

    @Test
    void missingOptionalFormFieldStaysPresentAsNullAndInvalidSnapshotFailsExplicitly() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        when(org.findAliveUserById(4L)).thenReturn(Optional.empty());
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of()));
        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps(FORM_PROPS);
        SysUser applicant = new SysUser();
        applicant.setId(4L);

        ConditionSnapshot snapshot = ConditionSnapshot.parse(
                service.snapshotJson(applicant, template, "{\"formData\":{}}", null, null));
        assertTrue(snapshot.field("amount").isPresent());
        assertNull(snapshot.field("amount").orElseThrow().value());
        assertThrows(IllegalArgumentException.class, () -> ConditionSnapshot.parse("{broken"));
        assertThrows(IllegalArgumentException.class,
                () -> ConditionSnapshot.parse("{\"version\":2,\"fields\":{}}"));
    }

    @Test
    void freezesNewFieldTypesWithCanonicalShapesAndRejectsMalformedValues() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        when(org.findAliveUserById(4L)).thenReturn(Optional.empty());
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of()));
        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps("""
                [
                  {"type":"radio","field":"level","title":"级别","options":[{"label":"VIP","value":"vip"}]},
                  {"type":"checkbox","field":"tags","title":"标签","options":[{"label":"A","value":"a"},{"label":"B","value":"b"}]},
                  {"type":"switch","field":"urgent","title":"加急"},
                  {"type":"datePicker","field":"needDate","title":"需要日期"},
                  {"type":"input","field":"reason","title":"事由"},
                  {"type":"dept","field":"deptId","title":"部门"},
                  {"type":"user","field":"ownerId","title":"负责人"}
                ]
                """);
        SysUser applicant = new SysUser();
        applicant.setId(4L);

        String formValues = "{\"formData\":{\"level\":\"vip\",\"tags\":[\"a\",\"b\"],"
                + "\"urgent\":true,\"needDate\":\"2026-03-15\",\"reason\":\"出差\","
                + "\"deptId\":801,\"ownerId\":\"5\"}}";
        ConditionSnapshot snapshot = ConditionSnapshot.parse(
                service.snapshotJson(applicant, template, formValues, null, null));

        assertEquals("vip", snapshot.field("level").orElseThrow().value());
        assertEquals(List.of("a", "b"), snapshot.field("tags").orElseThrow().value());
        assertEquals(true, snapshot.field("urgent").orElseThrow().value());
        assertEquals("2026-03-15", snapshot.field("needDate").orElseThrow().value());
        assertEquals("出差", snapshot.field("reason").orElseThrow().value());
        assertEquals("801", snapshot.field("deptId").orElseThrow().value());
        assertEquals("5", snapshot.field("ownerId").orElseThrow().value());
        assertEquals(ConditionFieldType.MULTI_OPTION, snapshot.field("tags").orElseThrow().type());
        assertEquals(ConditionFieldType.DATE, snapshot.field("needDate").orElseThrow().type());

        for (String invalid : List.of(
                "{\"formData\":{\"needDate\":\"2026-02-30\"}}",
                "{\"formData\":{\"needDate\":\"not-a-date\"}}",
                "{\"formData\":{\"urgent\":\"也许\"}}",
                "{\"formData\":{\"tags\":{\"a\":1}}}")) {
            com.lautung.lingshu.oa.framework.config.exception.BusinessException failure =
                    assertThrows(com.lautung.lingshu.oa.framework.config.exception.BusinessException.class,
                            () -> service.snapshotJson(applicant, template, invalid, null, null), invalid);
            assertEquals(201, failure.getCode(), invalid);
        }
    }

    @Test
    void businessCatalogExcludesGenericFormFieldsWhileGeneralCatalogKeepsThem() {
        ProcessOrgReadRepository org = mock(ProcessOrgReadRepository.class);
        ConditionFieldProvider provider = new ConditionFieldProvider() {
            @Override
            public String businessType() {
                return "expense.claim";
            }

            @Override
            public List<ConditionFieldDefinition> fields() {
                return List.of(ConditionFieldDefinition.of(
                        "totalAmount", "报销合计", ConditionFieldType.AMOUNT));
            }

            @Override
            public Map<String, Object> values(BusinessConditionContext context) {
                return Map.of("totalAmount", new java.math.BigDecimal("5000.01"));
            }
        };
        ConditionSnapshotService service = new ConditionSnapshotService(
                org, new ConditionFieldProviderRegistry(List.of(provider)));
        ProcessTemplate template = new ProcessTemplate();
        template.setFormProps(FORM_PROPS);
        SysUser applicant = new SysUser();
        applicant.setId(4L);

        assertEquals(List.of("totalAmount"), service.catalogFor(template, "expense.claim").stream()
                .map(ConditionFieldDefinition::field).toList());
        assertEquals(List.of("amount", "count"), service.catalogFor(template, null).stream()
                .map(ConditionFieldDefinition::field).toList());

        String json = service.snapshotJson(applicant, template,
                "{\"formData\":{\"amount\":\"999\"}}", "expense.claim", 88L);
        ConditionSnapshot snapshot = ConditionSnapshot.parse(json);
        assertEquals("5000.01", snapshot.field("totalAmount").orElseThrow().value());
        assertTrue(snapshot.field("amount").isEmpty(), "业务快照不应混入通用表单字段");
    }

    @Test
    void rejectsExponentNumbersWhosePlainTextWouldExceedLimit() {
        ConditionFieldDefinition amount = ConditionFieldDefinition.of(
                "amount", "报销金额", ConditionFieldType.AMOUNT);
        ConditionFieldDefinition count = ConditionFieldDefinition.of(
                "count", "件数", ConditionFieldType.NUMBER);

        for (String raw : List.of("1e100000", "1e-100000", "1e1000000000", "1e-1000000000")) {
            BusinessException amountFailure = assertThrows(BusinessException.class,
                    () -> ConditionSnapshotService.normalizeValue(amount, raw), raw);
            assertEquals(201, amountFailure.getCode(), raw);
            assertEquals("金额格式异常：字段[报销金额]", amountFailure.getMsg(), raw);
            BusinessException countFailure = assertThrows(BusinessException.class,
                    () -> ConditionSnapshotService.normalizeValue(count, raw), raw);
            assertEquals(201, countFailure.getCode(), raw);
            assertEquals("数字格式异常：字段[件数]", countFailure.getMsg(), raw);
        }
        assertEquals("10000", ConditionSnapshotService.normalizeValue(amount, "1e4"));
        assertEquals("0.0001", ConditionSnapshotService.normalizeValue(amount, "1e-4"));
    }
}
