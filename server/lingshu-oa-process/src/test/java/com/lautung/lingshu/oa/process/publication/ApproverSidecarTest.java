package com.lautung.lingshu.oa.process.publication;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 发布合成 sidecar 的纯函数合同（ADR 0069，#285）。 */
class ApproverSidecarTest {

    @Test
    void synthesizeKeepsOriginalEntriesAndAppendsTheFrozenSidecar() throws IOException {
        byte[] original = zip("flow.bpmn20.xml", "<definitions/>");
        List<ApproverSidecar.SidecarRule> rules = List.of(
                new ApproverSidecar.SidecarRule("first", "DEPT_LEADER", null, 1),
                new ApproverSidecar.SidecarRule("second", "ROLE", 821L, 2));

        byte[] synthesized = ApproverSidecar.synthesize(original, "someFlow", rules);

        assertEquals(2, entryNames(synthesized).size());
        assertTrue(entryNames(synthesized).contains("flow.bpmn20.xml"));
        assertTrue(entryNames(synthesized).contains("oa-approvers.json"));
        assertArrayEquals("<definitions/>".getBytes(StandardCharsets.UTF_8), entry(synthesized, "flow.bpmn20.xml"));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals("first", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].taskDefinitionKey"));
        assertEquals("DEPT_LEADER", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].sourceType"));
        assertEquals("second", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[1].taskDefinitionKey"));
        assertEquals(821, (int) com.jayway.jsonpath.JsonPath.<Integer>read(sidecar, "$.rules[1].targetId"));
        assertEquals("someFlow", com.jayway.jsonpath.JsonPath.read(sidecar, "$.processDefinitionKey"));
    }

    @Test
    void synthesizeIsDeterministicForTheSameInputs() throws IOException {
        byte[] original = zip("flow.bpmn20.xml", "<definitions/>");
        List<ApproverSidecar.SidecarRule> rules = List.of(
                new ApproverSidecar.SidecarRule("first", "POST", 811L, 1));

        byte[] first = ApproverSidecar.synthesize(original, "someFlow", rules);
        byte[] second = ApproverSidecar.synthesize(original, "someFlow", rules);

        assertArrayEquals(first, second, "同输入必须得到同内容摘要（content-addressed）");
    }

    @Test
    void synthesizeReplacesAStraySidecarEntryFromTheOriginal() throws IOException {
        byte[] original = zip("oa-approvers.json", "{\"stale\":true}");
        List<ApproverSidecar.SidecarRule> rules = List.of(
                new ApproverSidecar.SidecarRule("first", "DEPT_LEADER", null, 1));

        byte[] synthesized = ApproverSidecar.synthesize(original, "someFlow", rules);

        assertEquals(1, entryNames(synthesized).size());
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertTrue(sidecar.contains("DEPT_LEADER"));
    }

    @Test
    void parseRoundTripsAndRejectsBrokenSidecars() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1)));

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));

        assertEquals(1, parsed.size());
        assertEquals(new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1), parsed.get(0));

        assertThrows(IllegalArgumentException.class,
                () -> ApproverSidecar.parse(new ByteArrayInputStream("{\"noRules\":1}".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class,
                () -> ApproverSidecar.parse(new ByteArrayInputStream("不是 JSON".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void freezesSelfApprovalPolicyAndParsesLegacyRulesAsNull() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(
                        new ApproverSidecar.SidecarRule("first", "USER", 3L, 1, "TRANSFER", 4L),
                        new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2, "DENY", null)));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals("TRANSFER", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].selfApprovalMode"));
        assertEquals(4, (int) com.jayway.jsonpath.JsonPath.<Integer>read(sidecar, "$.rules[0].transferUser"));
        assertEquals("DENY", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[1].selfApprovalMode"));

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));
        assertEquals(new ApproverSidecar.SidecarRule("first", "USER", 3L, 1, "TRANSFER", 4L), parsed.get(0));
        assertEquals(new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2, "DENY", null), parsed.get(1));

        // 旧产物（没有自审字段）解析为 null：运行期沿用 ADR 0069。
        List<ApproverSidecar.SidecarRule> legacy = ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"version\":1,\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"targetId\":821,\"order\":1}]}"
                        .getBytes(StandardCharsets.UTF_8)));
        assertEquals(new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1), legacy.get(0));

        assertThrows(IllegalArgumentException.class, () -> ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"selfApprovalMode\":\"MAGIC\"}]}"
                        .getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void freezesOptionalNodeNameOnlyWhenPresentAndParsesLegacyRulesAsNull() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(
                        new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1,
                                "DENY", null, null, "财务审批"),
                        new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2)));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals("财务审批", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].nodeName"));
        assertTrue(!sidecar.contains("\"nodeName\":null"), "无节点名称时不写入 nodeName");

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));
        assertEquals("财务审批", parsed.get(0).nodeName());
        assertNull(parsed.get(1).nodeName());
        assertEquals(new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2), parsed.get(1));
    }

    @Test
    void freezesOptionalBackupApproverOnlyWhenPresentAndParsesLegacyRulesAsNull() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(
                        new ApproverSidecar.SidecarRule("first", "USER", 3L, 1,
                                "DENY", null, null, null, "ROLE", 821L),
                        new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2)));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals("ROLE", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].backupSourceType"));
        assertEquals(821, (int) com.jayway.jsonpath.JsonPath.<Integer>read(sidecar, "$.rules[0].backupTargetId"));
        assertTrue(!sidecar.contains("\"backupSourceType\":null"),
                "未配置备用审批人时不写入 backupSourceType");

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));
        assertEquals(new ApproverSidecar.SidecarRule("first", "USER", 3L, 1,
                "DENY", null, null, null, "ROLE", 821L), parsed.get(0));
        assertNull(parsed.get(1).backupSourceType());
        assertNull(parsed.get(1).backupTargetId());
        assertEquals(new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2), parsed.get(1));

        List<ApproverSidecar.SidecarRule> legacy = ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"version\":1,\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"targetId\":821,\"order\":1}]}"
                        .getBytes(StandardCharsets.UTF_8)));
        assertNull(legacy.get(0).backupSourceType());
        assertNull(legacy.get(0).backupTargetId());

        assertThrows(IllegalArgumentException.class, () -> ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"backupSourceType\":\"MAGIC\"}]}"
                        .getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"backupTargetId\":821}]}"
                        .getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void freezesCountersignApprovalModeAndParsesLegacyRulesAsNull() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(
                        new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1,
                                "DENY", null, "COUNTERSIGN"),
                        new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2)));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals("COUNTERSIGN", com.jayway.jsonpath.JsonPath.read(sidecar, "$.rules[0].approvalMode"));
        assertTrue(!sidecar.contains("\"approvalMode\":null"),
                "默认或签不写入 approvalMode，旧产物形状保持不变");

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));
        assertEquals(new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1,
                "DENY", null, "COUNTERSIGN"), parsed.get(0));
        assertEquals(new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2), parsed.get(1));
        assertNull(parsed.get(1).approvalMode());

        // 旧产物（没有审批方式字段）解析为 null：运行期沿用或签。
        List<ApproverSidecar.SidecarRule> legacy = ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"version\":1,\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"targetId\":821,\"order\":1}]}"
                        .getBytes(StandardCharsets.UTF_8)));
        assertNull(legacy.get(0).approvalMode());

        assertThrows(IllegalArgumentException.class, () -> ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"approvalMode\":\"MAJORITY\"}]}"
                        .getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void freezesOptionalTimeLimitHoursOnlyWhenPresentAndParsesLegacyRulesAsNull() throws IOException {
        byte[] synthesized = ApproverSidecar.synthesize(zip("flow.bpmn20.xml", "<definitions/>"), "someFlow",
                List.of(
                        new ApproverSidecar.SidecarRule("first", "ROLE", 821L, 1,
                                "DENY", null, "COUNTERSIGN", null, null, null, 24),
                        new ApproverSidecar.SidecarRule("second", "DEPT_LEADER", null, 2)));
        String sidecar = new String(entry(synthesized, "oa-approvers.json"), StandardCharsets.UTF_8);
        assertEquals(24, (int) com.jayway.jsonpath.JsonPath.<Integer>read(sidecar, "$.rules[0].timeLimitHours"));
        assertTrue(!sidecar.contains("\"timeLimitHours\":null"),
                "默认不限时不写入 timeLimitHours，旧产物形状保持不变");

        List<ApproverSidecar.SidecarRule> parsed = ApproverSidecar.parse(
                new ByteArrayInputStream(entry(synthesized, "oa-approvers.json")));
        assertEquals(24, parsed.get(0).timeLimitHours());
        assertNull(parsed.get(1).timeLimitHours());

        List<ApproverSidecar.SidecarRule> legacy = ApproverSidecar.parse(new ByteArrayInputStream(
                "{\"version\":1,\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"targetId\":821,\"order\":1}]}"
                        .getBytes(StandardCharsets.UTF_8)));
        assertNull(legacy.get(0).timeLimitHours());

        for (String bad : List.of("0", "-1", "\"24\"")) {
            assertThrows(IllegalArgumentException.class, () -> ApproverSidecar.parse(new ByteArrayInputStream(
                    ("{\"rules\":[{\"taskDefinitionKey\":\"first\",\"sourceType\":\"ROLE\",\"timeLimitHours\":"
                            + bad + "}]}").getBytes(StandardCharsets.UTF_8))), bad);
        }
    }

    private static byte[] zip(String entryName, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static List<String> entryNames(byte[] zipBytes) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            List<String> names = new java.util.ArrayList<>();
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
            }
            return names;
        }
    }

    private static byte[] entry(byte[] zipBytes, String entryName) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entryName.equals(entry.getName())) {
                    return zip.readAllBytes();
                }
            }
        }
        throw new IllegalStateException("缺少条目 " + entryName);
    }
}
