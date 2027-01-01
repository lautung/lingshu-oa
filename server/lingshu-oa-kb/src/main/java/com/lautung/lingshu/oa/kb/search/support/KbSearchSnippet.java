package com.lautung.lingshu.oa.kb.search.support;

import org.jsoup.Jsoup;

import java.util.Locale;

/**
 * 命中片段摘录（#651，ADR 0112）：按关键词首次出现位置取上下文窗口；草稿命中先把 HTML
 * 转成纯文本。片段为纯文本，客户端用纯文本/高亮渲染，绝不直接 v-html。
 */
public final class KbSearchSnippet {

    private static final int MAX_LENGTH = 240;
    private static final int CONTEXT_BEFORE = 60;

    private KbSearchSnippet() {
    }

    public static String excerpt(String text, String keyword, boolean html) {
        String plain = text == null ? "" : text;
        if (html) {
            plain = Jsoup.parse(plain).text();
        }
        plain = plain.replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) {
            return "";
        }
        String needle = keyword == null ? "" : keyword.trim();
        int index = needle.isEmpty() ? -1 : plain.toLowerCase(Locale.ROOT)
                .indexOf(needle.toLowerCase(Locale.ROOT));
        int start;
        int end;
        if (index < 0) {
            start = 0;
            end = Math.min(plain.length(), MAX_LENGTH);
        } else {
            start = Math.max(0, index - CONTEXT_BEFORE);
            end = Math.min(plain.length(), Math.max(start + MAX_LENGTH, index + needle.length()));
            if (end - start > MAX_LENGTH * 2) {
                start = Math.max(0, Math.min(index, end - MAX_LENGTH * 2));
            }
        }
        StringBuilder snippet = new StringBuilder();
        if (start > 0) {
            snippet.append('…');
        }
        snippet.append(plain, start, end);
        if (end < plain.length()) {
            snippet.append('…');
        }
        return snippet.toString();
    }
}
