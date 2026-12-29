package com.lautung.lingshu.oa.process.design.condition;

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
}
