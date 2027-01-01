package com.lautung.lingshu.oa.kb.version.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 版本内容摘要（#648，ADR 0110）：规范形与迁移回填 SQL 逐字一致，是「内容未变不增版」的唯一判定输入。
 */
class KbDocVersionDigestTest {

    @Test
    void jsonIdsIsSortedDistinctCompactArray() {
        assertEquals("[]", KbDocVersionDigest.jsonIds(List.of()));
        assertEquals("[]", KbDocVersionDigest.jsonIds(null));
        assertEquals("[3,11,12]", KbDocVersionDigest.jsonIds(Set.of(12L, 3L, 11L)));
        assertEquals("[7]", KbDocVersionDigest.jsonIds(List.of(7L, 7L)));
    }

    @Test
    void parseIdsRoundTripsAndToleratesBlankShapes() {
        assertEquals(List.of(3L, 11L, 12L), KbDocVersionDigest.parseIds("[3,11,12]"));
        assertEquals(List.of(), KbDocVersionDigest.parseIds("[]"));
        assertEquals(List.of(), KbDocVersionDigest.parseIds(null));
        assertEquals(List.of(), KbDocVersionDigest.parseIds(""));
        assertEquals(List.of(5L), KbDocVersionDigest.parseIds("[ 5 ]"));
    }

    @Test
    void digestIsLowercaseSha256HexOfTheCanonicalFormAndNullContentEqualsEmpty() {
        String base = KbDocVersionDigest.of("标题", "<p>正文</p>", Set.of(2L, 1L), List.of(9L));
        assertEquals(64, base.length());
        assertEquals(base, base.toLowerCase());

        // 规范形：title \n content \n imageIdsJson \n attachmentIdsJson
        String expected = sha256Hex("标题\n<p>正文</p>\n[1,2]\n[9]");
        assertEquals(expected, base);

        // 顺序无关（集合语义）、null 正文与空串同摘要
        assertEquals(base, KbDocVersionDigest.of("标题", "<p>正文</p>", List.of(1L, 2L), List.of(9L)));
        assertEquals(KbDocVersionDigest.of("t", null, Set.of(), List.of()),
                KbDocVersionDigest.of("t", "", Set.of(), List.of()));
    }

    @Test
    void digestChangesOnTitleContentImageOrAttachmentChange() {
        String base = KbDocVersionDigest.of("标题", "<p>正文</p>", Set.of(1L), List.of(9L));
        assertNotEquals(base, KbDocVersionDigest.of("标题二", "<p>正文</p>", Set.of(1L), List.of(9L)));
        assertNotEquals(base, KbDocVersionDigest.of("标题", "<p>正文二</p>", Set.of(1L), List.of(9L)));
        assertNotEquals(base, KbDocVersionDigest.of("标题", "<p>正文</p>", Set.of(1L, 2L), List.of(9L)));
        assertNotEquals(base, KbDocVersionDigest.of("标题", "<p>正文</p>", Set.of(1L), List.of()));
    }

    @Test
    void digestMatchesAPinnedKnownAnswerForTheCanonicalBytes() {
        // 已知答案：与 V4 迁移 SQL 的 encode(sha256(convert_to(..., 'UTF8')), 'hex') 同一输入。
        // 字面量由独立工具（printf ... | shasum -a 256，44 字节无尾换行）对规范形字节算出，
        // 防止实现与测试同源；合同测试 KbDocVersionContractTest 的 V1 行摘要也钉这一个值。
        String canonical = "发布快照初稿\n<p>初稿正文</p>\n[]\n[]";
        assertEquals("6fd140455151c095ccd528960eaf3a1e666f4b36c3cb312b600ca791ab61f0ed",
                KbDocVersionDigest.of("发布快照初稿", "<p>初稿正文</p>", Set.of(), List.of()));
        assertEquals("6fd140455151c095ccd528960eaf3a1e666f4b36c3cb312b600ca791ab61f0ed",
                sha256Hex(canonical));
    }

    private static String sha256Hex(String text) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
