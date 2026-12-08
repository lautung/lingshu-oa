package com.lautung.lingshu.oa.kb.support;

import com.lautung.lingshu.oa.framework.richtext.HtmlSanitizer;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 知识库文档正文的唯一消毒点（ADR 0081）：委托 {@link HtmlSanitizer} 执行同源白名单清洗，
 * 仅允许同源 {@code /admin/kb/images/{id}} 图片路径。
 */
@Component
public class KbContentSanitizer {

    private static final Pattern LOCAL_IMAGE_PATH = Pattern.compile("^/admin/kb/images/([1-9]\\d*)$");

    private final HtmlSanitizer delegate = new HtmlSanitizer(LOCAL_IMAGE_PATH);

    public String sanitize(String html) {
        return delegate.sanitize(html);
    }

    public Set<Long> imageIds(String html) {
        return delegate.imageIds(html);
    }
}
