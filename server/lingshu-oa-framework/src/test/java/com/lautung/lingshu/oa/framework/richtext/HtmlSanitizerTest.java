package com.lautung.lingshu.oa.framework.richtext;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公共富文本白名单消毒器（ADR 0055/0081）：18 个安全标签、{@code a[href]} 协议与
 * {@code target="_blank"} / {@code rel="noopener noreferrer"}，以及按调用方注入正则校验的
 * 同源图片路径。
 */
class HtmlSanitizerTest {

    private static final Pattern KB_IMAGE_PATH = Pattern.compile("^/admin/kb/images/([1-9]\\d*)$");

    private final HtmlSanitizer sanitizer = new HtmlSanitizer(KB_IMAGE_PATH);

    @Test
    void normalizesBlankAndNullToEmptyString() {
        assertEquals("", sanitizer.sanitize(null));
        assertEquals("", sanitizer.sanitize("   "));
        assertTrue(sanitizer.imageIds(null).isEmpty());
        assertTrue(sanitizer.imageIds("   ").isEmpty());
    }

    @Test
    void keepsAllowedTagSetCompactAndStripsUnsafeElementsAndAttributes() {
        String result = sanitizer.sanitize(
                "<script>alert(1)</script><p onclick=\"alert(2)\">正文</p>"
                        + "<h1>标题</h1><h2>二级</h2><h3>三级</h3><h4>四级</h4>"
                        + "<strong>粗</strong><em>斜</em><u>下</u><s>删</s><blockquote>引</blockquote>"
                        + "<ol><li>一</li></ol><ul><li>二</li></ul><pre><code>x &lt; y</code></pre>");

        assertEquals("<p>正文</p><h1>标题</h1><h2>二级</h2><h3>三级</h3><h4>四级</h4>"
                + "<strong>粗</strong><em>斜</em><u>下</u><s>删</s><blockquote>引</blockquote>"
                + "<ol><li>一</li></ol><ul><li>二</li></ul><pre><code>x &lt; y</code></pre>", result);
        assertFalse(result.contains("\n"));
    }

    @Test
    void enforcesLinkProtocolsAndBlankTargetRel() {
        assertFalse(sanitizer.sanitize("<a href=\"javascript:alert(1)\">x</a>")
                .toLowerCase().contains("javascript:"));
        assertFalse(sanitizer.sanitize("<a href=\"/admin/kb/spaces\">x</a>")
                .contains("href"));

        String external = sanitizer.sanitize("<a href=\"https://example.com\" target=\"_self\">x</a>");
        assertTrue(external.contains("href=\"https://example.com\""), external);
        assertTrue(external.contains("target=\"_blank\""), external);
        assertTrue(external.contains("rel=\"noopener noreferrer\""), external);
        assertTrue(sanitizer.sanitize("<a href=\"mailto:oa@example.com\">x</a>")
                .contains("href=\"mailto:oa@example.com\""));
    }

    @Test
    void validatesImagesAgainstInjectedPatternAndExtractsPositiveLongIds() {
        String cleaned = sanitizer.sanitize(
                "<p>图</p>"
                        + "<img src=\"/admin/kb/images/12\" onerror=\"alert(1)\">"
                        + "<img src=\"/admin/notices/images/7\">"
                        + "<img src=\"/admin/kb/images/0\">"
                        + "<img src=\"/admin/kb/images/01\">"
                        + "<img src=\"/admin/kb/images/9223372036854775808\">"
                        + "<img src=\"https://evil.test/a.png\">"
                        + "<img src=\"data:image/png;base64,AAAA\">");

        assertTrue(cleaned.contains("src=\"/admin/kb/images/12\""), cleaned);
        assertFalse(cleaned.contains("onerror"), cleaned);
        assertFalse(cleaned.contains("/admin/notices/images/7"), cleaned);
        assertFalse(cleaned.contains("/admin/kb/images/0"), cleaned);
        assertFalse(cleaned.contains("/admin/kb/images/01"), cleaned);
        assertFalse(cleaned.contains("9223372036854775808"), cleaned);
        assertFalse(cleaned.contains("evil.test"), cleaned);
        assertFalse(cleaned.contains("data:image"), cleaned);

        Set<Long> ids = sanitizer.imageIds(
                "<img src=\"/admin/kb/images/5\">"
                        + "<img src=\"/admin/kb/images/0\">"
                        + "<img src=\"/admin/kb/images/99\">"
                        + "<img src=\"/admin/kb/images/5\">");
        assertEquals(Set.of(5L, 99L), ids);
    }
}
