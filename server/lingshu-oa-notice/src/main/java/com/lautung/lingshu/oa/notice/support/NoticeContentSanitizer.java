package com.lautung.lingshu.oa.notice.support;

import com.lautung.lingshu.oa.framework.richtext.HtmlSanitizer;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 公告正文的唯一消毒点（ADR 0055）：委托 {@link HtmlSanitizer} 执行同源白名单清洗，
 * 仅允许同源 {@code /admin/notices/images/{id}} 图片路径。
 */
@Component
public class NoticeContentSanitizer {

    /** 正文里允许出现的唯一图片地址形状（无前导零正整数，与 {@code GET /admin/notices/images/{id}} 对应）。 */
    private static final Pattern LOCAL_IMAGE_PATH = Pattern.compile("^/admin/notices/images/([1-9]\\d*)$");

    private final HtmlSanitizer delegate = new HtmlSanitizer(LOCAL_IMAGE_PATH);

    /**
     * 消毒并返回可落库的正文片段；{@code null}/空白正文归一成空串（草稿允许空正文）。
     */
    public String sanitize(String html) {
        return delegate.sanitize(html);
    }

    /**
     * 从正文里取出合法的图片 id：保存/更新时按它重算绑定（新出现的绑定、消失的解除绑定）。
     */
    public Set<Long> imageIds(String html) {
        return delegate.imageIds(html);
    }
}
