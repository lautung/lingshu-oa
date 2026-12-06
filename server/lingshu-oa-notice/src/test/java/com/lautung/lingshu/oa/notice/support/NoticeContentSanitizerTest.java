package com.lautung.lingshu.oa.notice.support;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写入时消毒的白名单逐条（ADR 0055）：库里的正文是唯一事实，读侧不再二次消毒，
 * 所以每种绕过面都必须在本类里有名称、有断言。
 */
class NoticeContentSanitizerTest {

    private final NoticeContentSanitizer sanitizer = new NoticeContentSanitizer();

    @Test
    void stripsScriptsAndKeepsAllowedMarkup() {
        String result = sanitizer.sanitize(
                "<script>alert(1)</script><p>正文</p><h1>标题</h1><strong>粗</strong><em>斜</em>"
                        + "<ul><li>一</li></ul><blockquote>引</blockquote><pre><code>x</code></pre>");

        assertFalse(result.contains("<script"), result);
        assertFalse(result.toLowerCase().contains("alert(1)"), result);
        assertTrue(result.contains("<p>正文</p>"), result);
        assertTrue(result.contains("<h1>标题</h1>"), result);
        assertTrue(result.contains("<strong>粗</strong>"), result);
        assertTrue(result.contains("<blockquote>引</blockquote>"), result);
        assertTrue(result.contains("<pre><code>x</code></pre>"), result);
    }

    /**
     * 钉住「消毒输出紧凑且逐字保留」：全标签集原样输出、不插换行。
     *
     * 这一条是**升级护栏**：jsoup 1.17.2 与 1.23.2 的输出逐字节相同，所以在两个版本上
     * 都会绿——它证明的是升级没有把格式改坏，不是「1.23 才有的行为」。真正只在 1.23
     * 变红/变绿的样本见 {@link #dropsHttpHttpsHrefsWithoutHost()} 与
     * {@link #dropsCustomRawTextElementContentInsteadOfLeakingItAsText()}。
     * 与 {@link #stripsScriptsAndKeepsAllowedMarkup()} 的分工：那条管「恶意输入被清掉」，
     * 这条管「合法输入的每个标签都留下了、且没有被 pretty print 重排」。
     */
    @Test
    void keepsTheWholeAllowedTagSetCompactAndVerbatim() {
        String result = sanitizer.sanitize(
                "<p>正文</p><h1>标题</h1><h2>二级</h2><h3>三级</h3><h4>四级</h4>"
                        + "<strong>粗</strong><em>斜</em><u>下</u><s>删</s><blockquote>引</blockquote>"
                        + "<ol><li>一</li></ol><ul><li>二</li></ul><pre><code>x &lt; y</code></pre>");

        assertEquals("<p>正文</p><h1>标题</h1><h2>二级</h2><h3>三级</h3><h4>四级</h4>"
                + "<strong>粗</strong><em>斜</em><u>下</u><s>删</s><blockquote>引</blockquote>"
                + "<ol><li>一</li></ol><ul><li>二</li></ul><pre><code>x &lt; y</code></pre>", result);
        assertFalse(result.contains("\n"), "紧凑输出不该插入换行：" + result);
    }

    @Test
    void stripsEveryEventHandlerAttribute() {
        String result = sanitizer.sanitize(
                "<p onclick=\"alert(1)\">a</p>"
                        + "<img src=\"/admin/notices/images/7\" onerror=\"alert(2)\">"
                        + "<a href=\"https://example.com\" onmouseover=\"alert(3)\">b</a>");

        assertFalse(result.toLowerCase().contains("onclick"), result);
        assertFalse(result.toLowerCase().contains("onerror"), result);
        assertFalse(result.toLowerCase().contains("onmouseover"), result);
        assertTrue(result.contains("src=\"/admin/notices/images/7\""), result);
        assertTrue(result.contains("href=\"https://example.com\""), result);
    }

    @Test
    void stripsJavascriptAndRelativeHrefsButAllowsHttpHttpsMailto() {
        assertFalse(sanitizer.sanitize("<a href=\"javascript:alert(1)\">x</a>")
                .toLowerCase().contains("javascript:"));

        String relative = sanitizer.sanitize("<a href=\"/admin/system/notices\">x</a>");
        assertFalse(relative.contains("href"), relative);

        assertTrue(sanitizer.sanitize("<a href=\"http://example.com\">x</a>")
                .contains("href=\"http://example.com\""));
        assertTrue(sanitizer.sanitize("<a href=\"https://example.com\">x</a>")
                .contains("href=\"https://example.com\""));
        assertTrue(sanitizer.sanitize("<a href=\"mailto:oa@example.com\">x</a>")
                .contains("href=\"mailto:oa@example.com\""));
    }

    /**
     * jsoup 1.23.2 起按 RFC 9110 在清洗阶段拒绝「有协议但无主机」的地址（1.17.2 会留下
     * 形如 {@code href="http:"} 的残值）。锁住该收紧结果，避免将来回退。
     */
    @Test
    void dropsHttpHttpsHrefsWithoutHost() {
        for (String href : new String[]{"http://", "https://", "http:///path", "https://?q=1"}) {
            String result = sanitizer.sanitize("<a href=\"" + href + "\">x</a>");
            assertFalse(result.contains("href"), href + " 的 href 应被丢弃：" + result);
            assertTrue(result.contains("<a>x</a>"), result);
        }
    }

    /**
     * jsoup 1.23.1 修了 Cleaner 对自定义原始文本元素（如 {@code xmp}）的清理漏洞：这些元素里的
     * 内容不再以转义文本残留到正文里。锁住「被丢弃」这一结果，而不是残留形式。
     */
    @Test
    void dropsCustomRawTextElementContentInsteadOfLeakingItAsText() {
        String result = sanitizer.sanitize(
                "<xmp><img src=x onerror=alert(1)></xmp><p>正文</p>");

        assertFalse(result.contains("onerror"), result);
        assertFalse(result.toLowerCase().contains("img src=x"), result);
        assertTrue(result.contains("<p>正文</p>"), result);
    }

    /** 外链图即便带着合法路径片段，也只能按整串匹配，不能被前缀骗过。 */
    @Test
    void rejectsImageSrcThatOnlyLooksLikeTheWhitelistedPath() {
        for (String src : new String[]{
                "/admin/notices/images/12?x=1",
                "/admin/notices/images/12/../13",
                "/admin/notices/images/%313",
                "/ADMIN/notices/images/12",
                "http://localhost/admin/notices/images/12"}) {
            String result = sanitizer.sanitize("<img src=\"" + src + "\">");
            assertFalse(result.contains("<img"), src + " 应被丢弃：" + result);
        }
    }

    @Test
    void stripsZeroLeadingZeroAndOverflowImageIdsWhileKeepingValidPositiveLongIds() {
        for (String invalidSrc : new String[]{
                "/admin/notices/images/0",
                "/admin/notices/images/00",
                "/admin/notices/images/01",
                "/admin/notices/images/000000000000000000001",
                "/admin/notices/images/9223372036854775808",
                "/admin/notices/images/9999999999999999999999"}) {
            String result = sanitizer.sanitize("<p>正文</p><img src=\"" + invalidSrc + "\">");
            assertFalse(result.contains("<img"), invalidSrc + " 应连元素一起剥离：" + result);
            assertTrue(result.contains("<p>正文</p>"), result);
        }

        for (String validSrc : new String[]{
                "/admin/notices/images/1",
                "/admin/notices/images/12",
                "/admin/notices/images/" + Long.MAX_VALUE}) {
            String result = sanitizer.sanitize("<img src=\"" + validSrc + "\">");
            assertTrue(result.contains("src=\"" + validSrc + "\""), validSrc + " 应保留：" + result);
        }
    }

    @Test
    void stripsExternalDataAndSvgImagesButKeepsLocalImagePaths() {
        assertFalse(sanitizer.sanitize("<img src=\"https://evil.test/a.png\">").contains("<img"),
                "外部图必须连元素一起剥掉");
        assertFalse(sanitizer.sanitize("<img src=\"//evil.test/a.png\">").contains("<img"));
        assertFalse(sanitizer.sanitize("<img src=\"data:image/png;base64,AAAA\">").contains("<img"));
        assertFalse(sanitizer.sanitize(
                "<img src=\"/admin/notices/images/1.svg\">").contains("<img"));
        assertFalse(sanitizer.sanitize(
                "<svg onload=\"alert(1)\"><circle/></svg>").contains("<svg"));

        String local = sanitizer.sanitize(
                "<img src=\"/admin/notices/images/12\" alt=\"截图\" title=\"图\">");
        assertTrue(local.contains("<img"), local);
        assertTrue(local.contains("src=\"/admin/notices/images/12\""), local);
        assertTrue(local.contains("alt=\"截图\""), local);
    }

    @Test
    void stripsStyleClassAndIdAndIframe() {
        String result = sanitizer.sanitize(
                "<p style=\"color:red\" class=\"lead\" id=\"top\">t</p>"
                        + "<iframe src=\"https://evil.test\"></iframe>");

        assertFalse(result.contains("style="), result);
        assertFalse(result.contains("class="), result);
        assertFalse(result.contains("id="), result);
        assertFalse(result.contains("iframe"), result);
        assertTrue(result.contains("<p>t</p>"), result);
    }

    @Test
    void forcesBlankTargetAndNoopenerOnLinks() {
        String result = sanitizer.sanitize(
                "<a href=\"https://example.com\" target=\"_self\" rel=\"nofollow\">x</a>");

        assertTrue(result.contains("target=\"_blank\""), result);
        assertTrue(result.contains("rel=\"noopener noreferrer\""), result);
        assertFalse(result.contains("_self"), result);
        assertFalse(result.contains("nofollow"), result);
    }

    @Test
    void extractsImageIdsFromSanitizedContent() {
        String content = sanitizer.sanitize(
                "<p><img src=\"/admin/notices/images/3\"><img src=\"/admin/notices/images/9\">"
                        + "<img src=\"https://evil.test/x.png\"></p>");

        assertEquals(Set.of(3L, 9L), sanitizer.imageIds(content));
    }

    @Test
    void imageIdsSkipsInvalidIdsWithoutThrowingEvenOnUnsanitizedHtml() {
        String invalidOnly = "<p>"
                + "<img src=\"/admin/notices/images/0\">"
                + "<img src=\"/admin/notices/images/00\">"
                + "<img src=\"/admin/notices/images/01\">"
                + "<img src=\"/admin/notices/images/000000000000000000001\">"
                + "<img src=\"/admin/notices/images/9223372036854775808\">"
                + "<img src=\"/admin/notices/images/9999999999999999999999\">"
                + "</p>";

        assertEquals(Set.of(), sanitizer.imageIds(invalidOnly));

        String mixed = "<p>"
                + "<img src=\"/admin/notices/images/1\">"
                + "<img src=\"/admin/notices/images/0\">"
                + "<img src=\"/admin/notices/images/01\">"
                + "<img src=\"/admin/notices/images/9223372036854775808\">"
                + "<img src=\"/admin/notices/images/" + Long.MAX_VALUE + "\">"
                + "<img src=\"/admin/notices/images/9999999999999999999999\">"
                + "<img src=\"/admin/notices/images/42\">"
                + "</p>";

        assertEquals(Set.of(1L, Long.MAX_VALUE, 42L), sanitizer.imageIds(mixed));
    }

    @Test
    void blankContentBecomesEmptyString() {
        assertEquals("", sanitizer.sanitize(null));
        assertEquals("", sanitizer.sanitize(""));
        assertEquals("", sanitizer.sanitize("   "));
        assertEquals(Set.of(), sanitizer.imageIds(""));
    }
}
