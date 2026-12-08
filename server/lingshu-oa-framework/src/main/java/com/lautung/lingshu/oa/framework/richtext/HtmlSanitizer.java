package com.lautung.lingshu.oa.framework.richtext;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 富文本写入时白名单消毒器（ADR 0055/0081），供公告与知识库共享：
 *
 * <ul>
 *   <li>标签只留 {@code p br h1 h2 h3 h4 strong em u s blockquote ol ul li pre code a img}；</li>
 *   <li>属性只留 {@code a[href,title,target,rel]} 与 {@code img[src,alt,title]}，
 *       {@code style/class/id/on*} 一律剥掉；</li>
 *   <li>链接协议只收 {@code http/https/mailto}，落库前强制 {@code target="_blank"} 与
 *       {@code rel="noopener noreferrer"}；</li>
 *   <li>图片 {@code src} 按调用方注入的同源正则（第 1 捕获组为无前导零正整数 id）校验，
 *       外链图、{@code data:} 与 SVG 直接连元素一起剥掉。</li>
 * </ul>
 */
public class HtmlSanitizer {

    private static final Safelist SAFELIST = Safelist.none()
            .addTags("p", "br", "h1", "h2", "h3", "h4", "strong", "em", "u", "s",
                    "blockquote", "ol", "ul", "li", "pre", "code", "a", "img")
            .addAttributes("a", "href", "title", "target", "rel")
            .addAttributes("img", "src", "alt", "title")
            .addProtocols("a", "href", "http", "https", "mailto");

    private final Pattern localImagePath;

    public HtmlSanitizer(Pattern localImagePath) {
        this.localImagePath = Objects.requireNonNull(localImagePath, "localImagePath must not be null");
    }

    /**
     * 消毒并返回可落库的正文片段；{@code null}/空白正文归一成空串。
     */
    public String sanitize(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String cleaned = Jsoup.clean(html, "", SAFELIST, compactOutput());
        Document document = Jsoup.parseBodyFragment(cleaned);
        document.outputSettings(compactOutput());

        for (Element image : document.select("img")) {
            if (parseLocalImageId(image.attr("src")) == null) {
                image.remove();
            }
        }
        for (Element link : document.select("a[href]")) {
            link.attr("target", "_blank");
            link.attr("rel", "noopener noreferrer");
        }
        return document.body().html();
    }

    /**
     * 从正文里取出合法的图片 id：保存/更新时按它重算绑定（新出现的绑定、消失的解除绑定）。
     * 防御性地复用与 {@link #sanitize(String)} 同一套无前导零正 {@code Long} 判据，
     * 即便直接传入未消毒 HTML 也会静默跳过非法图片 id，绝不抛 {@link NumberFormatException}。
     */
    public Set<Long> imageIds(String html) {
        Set<Long> ids = new LinkedHashSet<>();
        if (html == null || html.isBlank()) {
            return ids;
        }
        for (Element image : Jsoup.parseBodyFragment(html).select("img[src]")) {
            Long id = parseLocalImageId(image.attr("src"));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    private Long parseLocalImageId(String src) {
        if (src == null) {
            return null;
        }
        Matcher matcher = localImagePath.matcher(src);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 消毒输出保持紧凑：jsoup 默认的 pretty print 会往文本里塞换行与缩进，正文落库前不该
     * 被重排。每次新建，避免共享可变对象。
     */
    private Document.OutputSettings compactOutput() {
        return new Document.OutputSettings().prettyPrint(false);
    }
}
