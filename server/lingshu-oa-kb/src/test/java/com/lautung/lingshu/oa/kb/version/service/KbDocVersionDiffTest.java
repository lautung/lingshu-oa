package com.lautung.lingshu.oa.kb.version.service;

import com.lautung.lingshu.oa.vo.kb.KbDocDiffOpVo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 版本文本级差异（#648，ADR 0110）：HTML 先按块（段落/标题/列表项）切成纯文本再 diff，
 * 不比较排版细节；输出结构化 ops（equal / insert / delete），供 T09 并排/行内视图与冲突对比共用。
 */
class KbDocVersionDiffTest {

    @Test
    void blocksSplitsQuillHtmlIntoPlainTextBlocksInDocumentOrder() {
        assertEquals(List.of(), KbDocVersionDiff.blocks(null));
        assertEquals(List.of(), KbDocVersionDiff.blocks(""));
        assertEquals(List.of("欢迎加入", "第一步", "第二步", "引用", "代码"),
                KbDocVersionDiff.blocks("<h2>欢迎加入</h2><ol><li>第一步</li><li>第二步</li></ol>"
                        + "<blockquote><p>引用</p></blockquote><pre>代码</pre>"));
        // 行内格式不算排版差异：粗体/斜体/链接只留文字
        assertEquals(List.of("含粗体与链接"),
                KbDocVersionDiff.blocks("<p>含<strong>粗体</strong>与<a href=\"/x\">链接</a></p>"));
        // 没有任何块元素的纯文本按换行切块
        assertEquals(List.of("甲", "乙"), KbDocVersionDiff.blocks("甲\n乙"));
    }

    @Test
    void diffOfEmptyAndIdenticalInputs() {
        assertEquals(List.of(), KbDocVersionDiff.diffHtml(null, null));
        assertEquals(List.of(op("equal", "a", "b")),
                KbDocVersionDiff.diffHtml("<p>a</p><p>b</p>", "<p>a</p><p class='x'>b</p>"));
        assertEquals(List.of(op("insert", "a")), KbDocVersionDiff.diffHtml(null, "<p>a</p>"));
        assertEquals(List.of(op("delete", "a")), KbDocVersionDiff.diffHtml("<p>a</p>", null));
    }

    @Test
    void diffReportsDeletesInsertsAndKeepsCommonRunsMerged() {
        List<KbDocDiffOpVo> ops = KbDocVersionDiff.diffHtml(
                "<p>第一段</p><p>旧二</p><p>旧三</p><p>第四段</p>",
                "<p>第一段</p><p>新二</p><p>第四段</p>");
        assertEquals(List.of(op("equal", "第一段"), op("delete", "旧二", "旧三"),
                op("insert", "新二"), op("equal", "第四段")), ops);

        // 反向：增删互换；同一对公共锚点之间固定「先删后插」（与 unified diff 的 - / + 顺序一致）
        assertEquals(List.of(op("equal", "第一段"), op("delete", "新二"),
                op("insert", "旧二", "旧三"), op("equal", "第四段")),
                KbDocVersionDiff.diffHtml(
                        "<p>第一段</p><p>新二</p><p>第四段</p>",
                        "<p>第一段</p><p>旧二</p><p>旧三</p><p>第四段</p>"));
    }

    @Test
    void diffIgnoresPureFormattingChangesAndTitleDiffIsDecidedByCaller() {
        assertEquals(List.of(op("equal", "同一段")),
                KbDocVersionDiff.diffHtml("<p>同一段</p>", "<h1>同一段</h1>"));
        assertTrue(KbDocVersionDiff.diffHtml("<p>a</p>", "<p>a</p>").get(0).getType().equals("equal"));
    }

    @Test
    void diffFallsBackToCoarseOpsWhenInputsAreTooLargeForTheTable() {
        List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            many.add("<p>" + i + "</p>");
        }
        String from = String.join("", many);
        String to = String.join("", many.subList(0, 2999)) + "<p>尾</p>";
        List<KbDocDiffOpVo> ops = KbDocVersionDiff.diffHtml(from, to);
        // 9_000_000 格超过上限：退化为整删整插，仍是合法 ops（只含 delete 与 insert，不含 equal）
        assertEquals(2, ops.size());
        assertEquals("delete", ops.get(0).getType());
        assertEquals(3000, ops.get(0).getBlocks().size());
        assertEquals("insert", ops.get(1).getType());
        assertEquals(3000, ops.get(1).getBlocks().size());
    }

    private static KbDocDiffOpVo op(String type, String... blocks) {
        return new KbDocDiffOpVo(type, List.of(blocks));
    }
}
