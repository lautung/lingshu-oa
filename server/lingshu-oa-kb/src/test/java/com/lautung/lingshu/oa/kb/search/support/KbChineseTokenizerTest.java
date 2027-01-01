package com.lautung.lingshu.oa.kb.search.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 中文分词与检索文本规范化（#651，ADR 0112）：无外部分词扩展、确定性可复现。
 *
 * <p>分词口径：CJK 连续串切成相邻二元组（单字成组时保留单字），ASCII 字母/数字连续串小写成一个词；
 * 标点与空白只作分隔。二元组让 PostgreSQL {@code simple} 配置下的 lexeme 与中文词边界无关，
 * 单字/子串查询由 pg_trgm ILIKE 兜底。
 */
class KbChineseTokenizerTest {

    @Test
    void splitsChineseRunsIntoOverlappingBigramsWithSingleCharacterFallback() {
        assertEquals(List.of("员工", "工年", "年假", "假天", "天数", "数为", "5", "天"),
                KbChineseTokenizer.tokenize("员工年假天数为5天"));
        assertEquals(List.of("假"), KbChineseTokenizer.tokenize("假"));
        assertEquals(List.of("年假", "假天"), KbChineseTokenizer.tokenize("年假天"));
    }

    @Test
    void lowercasesAsciiAndDigitRunsAndNormalizesFullWidth() {
        assertEquals(List.of("oa", "2024", "接口", "v2"),
                KbChineseTokenizer.tokenize("ＯＡ-２０２４ / 接口 v2"));
        assertEquals(List.of(), KbChineseTokenizer.tokenize("   ，。！？--__  "));
        assertEquals(List.of(), KbChineseTokenizer.tokenize(null));
    }

    @Test
    void searchTextJoinsTokensWithSingleSpaces() {
        assertEquals("年假 假天 天数", KbChineseTokenizer.searchText("年假天数"));
        assertEquals("", KbChineseTokenizer.searchText(""));
        assertEquals(32, KbChineseTokenizer.queryTokens("一二三四五六七八九十".repeat(10)).size(),
                "查询 token 数应有上限，避免超长 tsquery");
        assertTrue(KbChineseTokenizer.queryTokens("年假").contains("年假"));
    }
}
