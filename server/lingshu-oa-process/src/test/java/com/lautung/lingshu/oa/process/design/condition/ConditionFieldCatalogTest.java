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

        assertEquals(List.of("amount", "count", "days", "nested"),
                fields.stream().map(ConditionFieldDefinition::field).toList());
        ConditionFieldDefinition amount = fields.get(0);
        assertEquals("报销金额", amount.label());
        assertEquals(ConditionFieldType.AMOUNT, amount.type());
        assertTrue(amount.operators().contains(ConditionOperator.GT));
        assertTrue(amount.operators().contains(ConditionOperator.BETWEEN));
        assertEquals(ConditionFieldType.NUMBER, fields.get(1).type());
        assertEquals(ConditionFieldType.NUMBER, fields.get(2).type());
        assertEquals(ConditionFieldType.AMOUNT, fields.get(3).type());
        assertNotNull(ConditionFieldCatalog.find(fields, "amount"));
        assertNull(ConditionFieldCatalog.find(fields, "missing"));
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
    void ignoresHiddenFieldsAndUnparsableFormProps() {
        assertTrue(ConditionFieldCatalog.fromFormProps("""
                [{"type":"hidden","field":"secret","title":"隐藏"},
                 {"type":"inputNumber","field":"hiddenAmount","hidden":true,"title":"隐藏金额"}]
                """).isEmpty());
        assertTrue(ConditionFieldCatalog.fromFormProps("{broken").isEmpty());
        assertTrue(ConditionFieldCatalog.fromFormProps(null).isEmpty());
    }
}
