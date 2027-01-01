package com.lautung.lingshu.oa.kb.search.support;

import com.lautung.lingshu.oa.kb.search.config.KbSearchProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按章节段落分块（#651，ADR 0112）：默认 512 Tokens 重叠 64，Token 口径为
 * 「CJK 单字 1 + ASCII 字母/数字连续串 1」，不依赖模型，结果确定可复现。
 */
class KbSearchChunkerTest {

    private final KbSearchChunker chunker = new KbSearchChunker();

    @Test
    void defaultsAre512TokensWith64Overlap() {
        KbSearchProperties properties = new KbSearchProperties();
        assertEquals(512, properties.getChunkTokens());
        assertEquals(64, properties.getChunkOverlapTokens());
    }

    @Test
    void extractsSectionAndParagraphBlocksAndIgnoresImagesAndAttachments() {
        String html = "<h2>第一章 年假</h2>"
                + "<p>员工入职满一年后享有年假。<img src=\"/admin/kb/images/12\"></p>"
                + "<ol><li>第一条</li><li>第二条</li></ol>"
                + "<blockquote>引用条款</blockquote>";

        List<KbSearchChunker.Chunk> chunks = chunker.chunk(html, 512, 64);

        assertEquals(1, chunks.size());
        assertEquals(1, chunks.get(0).chunkNo());
        String content = chunks.get(0).content();
        assertTrue(content.contains("第一章 年假"));
        assertTrue(content.contains("员工入职满一年后享有年假"));
        assertTrue(content.contains("第一条"));
        assertTrue(content.contains("引用条款"));
        assertFalse(content.contains("images"), "图片引用不参与检索文本");
        assertFalse(content.contains("<"), "分块正文为纯文本");
    }

    @Test
    void splitsLongParagraphIntoBoundedChunksWithConfiguredOverlapAndNoLostText() {
        StringBuilder paragraph = new StringBuilder();
        for (int i = 0; i < 90; i++) {
            paragraph.append("制度条款第").append(i + 1).append("条规定了员工休假申请与审批流程。");
        }
        String html = "<p>" + paragraph + "</p>";

        List<KbSearchChunker.Chunk> chunks = chunker.chunk(html, 80, 12);

        assertTrue(chunks.size() >= 4, "长段落应切成多块");
        for (int i = 0; i < chunks.size(); i++) {
            KbSearchChunker.Chunk chunk = chunks.get(i);
            assertEquals(i + 1, chunk.chunkNo(), "chunkNo 从 1 起连续递增");
            assertTrue(chunk.tokenCount() <= 80, "每块不超过上限: " + chunk.tokenCount());
            assertTrue(chunk.tokenCount() > 0);
        }
        // 相邻块之间携带上一块尾部（重叠），且至少有一块是满窗
        boolean hasFullWindow = chunks.stream().anyMatch(chunk -> chunk.tokenCount() >= 79);
        assertTrue(hasFullWindow, "应有接近窗口上限的块");
        for (int i = 1; i < chunks.size(); i++) {
            String previous = chunks.get(i - 1).content();
            String current = chunks.get(i).content();
            int overlapChars = 0;
            for (int length = Math.min(previous.length(), current.length()); length > 0; length--) {
                if (previous.endsWith(current.substring(0, length))) {
                    overlapChars = length;
                    break;
                }
            }
            assertTrue(overlapChars >= 8,
                    "后块开头应复现前块尾部重叠内容（至少 8 字，实测 " + overlapChars + "）");
        }
        // 不丢正文：拼接后应包含首尾条款
        String joined = String.join("\n", chunks.stream().map(KbSearchChunker.Chunk::content).toList());
        assertTrue(joined.contains("制度条款第1条规定"));
        assertTrue(joined.contains("制度条款第90条规定"));
    }

    @Test
    void headingStartsNewChunkAndOversizedBlockKeepsTokenBound() {
        String html = "<p>前置说明段落。</p><h2>第二章 调休</h2><p>" + "调休规则说明。".repeat(30) + "</p>";

        List<KbSearchChunker.Chunk> chunks = chunker.chunk(html, 60, 8);

        assertTrue(chunks.size() >= 2);
        assertTrue(chunks.get(0).content().contains("前置说明段落"));
        assertFalse(chunks.get(0).content().contains("第二章 调休"), "章节标题开始新块");
        assertTrue(chunks.get(1).content().contains("第二章 调休"));
        assertTrue(chunks.stream().allMatch(chunk -> chunk.tokenCount() <= 60));
    }

    @Test
    void emptyOrBlankContentStillProducesOneChunkSoTitleSearchWorks() {
        List<KbSearchChunker.Chunk> chunks = chunker.chunk("<p><br></p>", 512, 64);
        assertEquals(1, chunks.size());
        assertEquals(1, chunks.get(0).chunkNo());
        assertEquals("", chunks.get(0).content());
        assertEquals(0, chunks.get(0).tokenCount());
    }

    @Test
    void tokenEstimatorCountsHanCharactersAndLatinWords() {
        assertEquals(3, KbSearchChunker.estimateTokens("年假天"));
        assertEquals(4, KbSearchChunker.estimateTokens("OA 2024 接口"));
        assertEquals(0, KbSearchChunker.estimateTokens(" ，。 "));
    }
}
