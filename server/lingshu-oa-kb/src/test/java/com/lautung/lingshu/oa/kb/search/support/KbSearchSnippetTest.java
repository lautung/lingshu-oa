package com.lautung.lingshu.oa.kb.search.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命中片段摘录（#651，ADR 0112）：围绕关键词取上下文窗口，草稿 HTML 先转纯文本。
 */
class KbSearchSnippetTest {

    @Test
    void centersSnippetAroundKeywordAndAddsEllipsisWhenTruncated() {
        String text = "前言".repeat(100) + "员工入职满一年后享有年假" + "补充".repeat(100);
        String snippet = KbSearchSnippet.excerpt(text, "年假", false);
        assertTrue(snippet.contains("年假"));
        assertTrue(snippet.startsWith("…"));
        assertTrue(snippet.endsWith("…"));
        assertTrue(snippet.length() <= 242);
    }

    @Test
    void stripsHtmlForDraftHitsAndHandlesMissingKeyword() {
        String snippet = KbSearchSnippet.excerpt("<p>草稿里的<strong>调休规则</strong></p>", "调休", true);
        assertEquals("草稿里的调休规则", snippet);
        assertFalse(snippet.contains("<"));
        assertEquals("", KbSearchSnippet.excerpt(null, "x", false));
        assertEquals("", KbSearchSnippet.excerpt("<p><br></p>", "x", true));
    }
}
