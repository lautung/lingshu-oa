package com.lautung.lingshu.oa.process.publication;

import com.lautung.lingshu.oa.process.design.condition.ConditionNodeRules;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 冻结条件规则 sidecar（#576）：确定性、往返读取、无条件下保持原产物不变。 */
class ConditionSidecarTest {

    private static final List<ConditionNodeRules> RULES = List.of(
            new ConditionNodeRules(
                    "cond_1",
                    "金额分流",
                    List.of(new ConditionNodeRules.ConditionBranch(
                            "branch_1",
                            "超过 5000",
                            List.of(new ConditionNodeRules.ConditionGroup(List.of(
                                    new ConditionNodeRules.ConditionRule("amount", "GT", "5000", "")))))),
                    "cond_1_default"));

    @Test
    void synthesizeIsDeterministicAndRoundTrips() throws IOException {
        byte[] original = zip("flow.bpmn20.xml", "<definitions/>");

        byte[] first = ConditionSidecar.synthesize(original, "visual_1_v1", RULES);
        byte[] second = ConditionSidecar.synthesize(original, "visual_1_v1", RULES);

        assertArrayEquals(first, second);
        assertTrue(entryNames(first).contains("oa-conditions.json"));
        List<ConditionNodeRules> parsed = ConditionSidecar.parse(
                new ByteArrayInputStream(entry(first, "oa-conditions.json")));
        assertEquals(RULES, parsed);
    }

    @Test
    void noConditionsLeavesArtifactBytesUntouched() throws IOException {
        byte[] original = zip("flow.bpmn20.xml", "<definitions/>");
        byte[] synthesized = ConditionSidecar.synthesize(original, "visual_1_v1", List.of());
        assertArrayEquals(original, synthesized);
        assertFalse(entryNames(synthesized).contains("oa-conditions.json"));
    }

    @Test
    void rejectsBrokenSidecar() {
        assertThrows(IllegalArgumentException.class, () -> ConditionSidecar.parse(
                new ByteArrayInputStream("{\"noConditions\":1}".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> ConditionSidecar.parse(
                new ByteArrayInputStream("不是 JSON".getBytes(StandardCharsets.UTF_8))));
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
        List<String> names = new java.util.ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
            }
        }
        return names;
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
