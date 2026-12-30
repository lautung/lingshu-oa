package com.lautung.lingshu.oa.process.design.condition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通用表单条件字段目录（#576）：稳定字段标识绑定、业务名称展示、金额/数字控件识别。 */
class ConditionFieldCatalogTest {

    @Test
    void excludesSwitchWithCustomValuesFromBooleanRouting() {
        assertTrue(ConditionFieldCatalog.fromFormProps("""
                [{"type":"switch","field":"flag","props":{"activeValue":"1","inactiveValue":"0"}}]
                """).isEmpty());
    }

    @Test
    void extractsAmountAndNumberFieldsWithStableIdsAndTitles() {
        String formProps = """
                [
                  {"type":"input","field":"reason","title":"报销事由"},
                  {"type":"inputNumber","field":"amount","title":"报销金额","props":{"precision":2}},
                  {"type":"inputNumber","field":"count","title":"件数"},
                  {"type":"input","field":"days","title":"天数","props":{"type":"number"}},
                  {"type":"radio","field":"kind","title":"类型"},
                  {"type":"row","children":[
                    {"type":"inputNumber","field":"nested","title":"嵌套金额","props":{"precision":2}}
                  ]}
                ]
                """;

        List<ConditionFieldDefinition> fields = ConditionFieldCatalog.fromFormProps(formProps);

        assertEquals(List.of("reason", "amount", "count", "days", "kind", "nested"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        ConditionFieldDefinition reason = fields.get(0);
        assertEquals("报销事由", reason.label());
        assertEquals(ConditionFieldType.TEXT, reason.type());
        assertEquals(List.of(ConditionOperator.EQ, ConditionOperator.CONTAINS, ConditionOperator.IS_EMPTY),
                reason.operators());
        ConditionFieldDefinition amount = fields.get(1);
        assertEquals("报销金额", amount.label());
        assertEquals(ConditionFieldType.AMOUNT, amount.type());
        assertTrue(amount.operators().contains(ConditionOperator.GT));
        assertTrue(amount.operators().contains(ConditionOperator.BETWEEN));
        assertEquals(ConditionFieldType.NUMBER, fields.get(2).type());
        assertEquals(ConditionFieldType.NUMBER, fields.get(3).type());
        assertEquals(ConditionFieldType.OPTION, fields.get(4).type());
        assertEquals(ConditionFieldType.AMOUNT, fields.get(5).type());
        assertNotNull(ConditionFieldCatalog.find(fields, "amount"));
        assertNull(ConditionFieldCatalog.find(fields, "missing"));
    }

    @Test
    void extractsTextOptionMultiBooleanDateDeptAndUserControls() {
        String formProps = """
                [
                  {"type":"input","field":"reason","title":"事由"},
                  {"type":"input","field":"remark","title":"备注","props":{"type":"textarea"}},
                  {"type":"textarea","field":"detail","title":"详细说明"},
                  {"type":"radio","field":"level","title":"级别",
                    "options":[{"label":"普通","value":"normal"},{"label":"VIP","value":"vip"}]},
                  {"type":"select","field":"color","title":"颜色",
                    "options":[{"label":"红","value":"red"}]},
                  {"type":"select","field":"tags","title":"标签","props":{"multiple":true},
                    "options":[{"label":"加班","value":"ot"},{"label":"外派","value":"trip"}]},
                  {"type":"checkbox","field":"channels","title":"渠道",
                    "options":[{"label":"邮件","value":"mail"},{"label":"短信","value":"sms"}]},
                  {"type":"checkbox","field":"agree","title":"同意"},
                  {"type":"switch","field":"urgent","title":"加急"},
                  {"type":"datePicker","field":"needDate","title":"需要日期"},
                  {"type":"datePicker","field":"range","title":"日期区间","props":{"type":"daterange"}},
                  {"type":"dept","field":"deptId","title":"部门"},
                  {"type":"userSelect","field":"ownerId","title":"负责人"}
                ]
                """;

        List<ConditionFieldDefinition> fields = ConditionFieldCatalog.fromFormProps(formProps);

        assertEquals(
                List.of("reason", "remark", "detail", "level", "color", "tags", "channels",
                        "agree", "urgent", "needDate", "deptId", "ownerId"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        assertEquals(ConditionFieldType.TEXT, fields.get(0).type());
        assertEquals(ConditionFieldType.TEXT, fields.get(1).type());
        assertEquals(ConditionFieldType.TEXT, fields.get(2).type());
        assertEquals(ConditionFieldType.OPTION, fields.get(3).type());
        assertEquals(ConditionFieldType.OPTION, fields.get(4).type());
        assertEquals(ConditionFieldType.MULTI_OPTION, fields.get(5).type());
        assertEquals(ConditionFieldType.MULTI_OPTION, fields.get(6).type());
        assertEquals(ConditionFieldType.BOOLEAN, fields.get(7).type());
        assertEquals(ConditionFieldType.BOOLEAN, fields.get(8).type());
        assertEquals(ConditionFieldType.DATE, fields.get(9).type());
        assertEquals(ConditionFieldType.DEPT, fields.get(10).type());
        assertEquals(ConditionFieldType.USER, fields.get(11).type());

        ConditionFieldDefinition level = fields.get(3);
        assertEquals(List.of(new ConditionFieldDefinition.Option("普通", "normal"),
                new ConditionFieldDefinition.Option("VIP", "vip")), level.options());
        assertEquals(List.of(ConditionOperator.EQ, ConditionOperator.NE, ConditionOperator.ONE_OF),
                level.operators());
        assertEquals(List.of(ConditionOperator.CONTAINS_ANY, ConditionOperator.CONTAINS_ALL),
                fields.get(5).operators());
        assertEquals(List.of(ConditionOperator.IS_TRUE, ConditionOperator.IS_FALSE),
                fields.get(8).operators());
        assertEquals(List.of(ConditionOperator.BEFORE, ConditionOperator.AFTER,
                ConditionOperator.BETWEEN), fields.get(9).operators());
        assertEquals(List.of(ConditionOperator.IN, ConditionOperator.NOT_IN),
                fields.get(10).operators());
    }

    @Test
    void titleChangeKeepsSameFieldBinding() {
        List<ConditionFieldDefinition> before = ConditionFieldCatalog.fromFormProps(
                "[{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"旧标题\",\"props\":{\"precision\":2}}]");
        List<ConditionFieldDefinition> after = ConditionFieldCatalog.fromFormProps(
                "[{\"type\":\"inputNumber\",\"field\":\"amount\",\"title\":\"新业务名称\",\"props\":{\"precision\":2}}]");

        assertEquals(before.get(0).field(), after.get(0).field());
        assertEquals("新业务名称", after.get(0).label());
    }

    @Test
    void reservedSystemFieldIdentifiersUseTrustedDefinitionsRegardlessOfFormControl() {
        List<ConditionFieldDefinition> fields = ConditionFieldCatalog.fromFormProps("""
                [
                  {"type":"input","field":"applicantId","title":"伪造申请人"},
                  {"type":"input","field":"applicantDeptId","title":"伪造部门"}
                ]
                """);

        assertEquals(2, fields.size());
        ConditionFieldDefinition applicantId = fields.get(0);
        assertEquals("applicantId", applicantId.field());
        assertEquals("申请人", applicantId.label());
        assertEquals(ConditionFieldType.USER, applicantId.type());
        ConditionFieldDefinition applicantDeptId = fields.get(1);
        assertEquals("applicantDeptId", applicantDeptId.field());
        assertEquals("申请部门", applicantDeptId.label());
        assertEquals(ConditionFieldType.DEPT, applicantDeptId.type());
    }

    @Test
    void ignoresHiddenFieldsAndUnparsableFormProps() {
        assertTrue(ConditionFieldCatalog.fromFormProps("""
                [{"type":"hidden","field":"secret","title":"隐藏"},
                 {"type":"inputNumber","field":"hiddenAmount","hidden":true,"title":"隐藏金额"}]
                """).isEmpty());
        assertTrue(ConditionFieldCatalog.fromFormProps("{broken").isEmpty());
        assertTrue(ConditionFieldCatalog.fromFormProps(null).isEmpty());
    }
}
