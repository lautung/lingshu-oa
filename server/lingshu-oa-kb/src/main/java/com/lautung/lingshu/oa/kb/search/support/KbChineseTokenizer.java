package com.lautung.lingshu.oa.kb.search.support;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 知识库中文分词与检索词规范化（#651，ADR 0112）：不引入外部分词库，确定性可复现。
 *
 * <ul>
 *   <li>CJK 汉字连续串切成相邻二元组（bigram），单字成串时保留单字；</li>
 *   <li>ASCII / 拉丁字母与数字连续串整体小写成一个词；</li>
 *   <li>标点与空白只作分隔；先做 NFKC 归一（全角字母数字转半角）；</li>
 *   <li>检索文本按单空格拼接 token，供 PostgreSQL {@code simple} 配置建 {@code tsvector}。</li>
 * </ul>
 */
public final class KbChineseTokenizer {

    /** 查询 token 上限：关键词再长也不会构造超大 tsquery；截断后仍由 ILIKE 兜底。 */
    public static final int MAX_QUERY_TOKENS = 32;

    private KbChineseTokenizer() {
    }

    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        StringBuilder hanRun = new StringBuilder();
        StringBuilder wordRun = new StringBuilder();
        int index = 0;
        while (index < normalized.length()) {
            int codePoint = normalized.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                flushWord(wordRun, tokens);
                hanRun.appendCodePoint(codePoint);
            } else if (Character.isLetterOrDigit(codePoint)) {
                flushHan(hanRun, tokens);
                wordRun.appendCodePoint(codePoint);
            } else {
                flushHan(hanRun, tokens);
                flushWord(wordRun, tokens);
            }
        }
        flushHan(hanRun, tokens);
        flushWord(wordRun, tokens);
        return tokens;
    }

    public static String searchText(String text) {
        return String.join(" ", tokenize(text));
    }

    /** 查询分词：与建索引同一分词器，最多取 {@link #MAX_QUERY_TOKENS} 个 token。 */
    public static List<String> queryTokens(String keyword) {
        List<String> tokens = tokenize(keyword);
        if (tokens.size() <= MAX_QUERY_TOKENS) {
            return tokens;
        }
        return List.copyOf(tokens.subList(0, MAX_QUERY_TOKENS));
    }

    private static void flushHan(StringBuilder run, List<String> tokens) {
        if (run.length() == 0) {
            return;
        }
        int[] codePoints = run.codePoints().toArray();
        if (codePoints.length == 1) {
            tokens.add(new String(codePoints, 0, 1));
        } else {
            for (int i = 0; i < codePoints.length - 1; i++) {
                tokens.add(new String(codePoints, i, 2));
            }
        }
        run.setLength(0);
    }

    private static void flushWord(StringBuilder run, List<String> tokens) {
        if (run.length() == 0) {
            return;
        }
        tokens.add(run.toString().toLowerCase(Locale.ROOT));
        run.setLength(0);
    }
}
