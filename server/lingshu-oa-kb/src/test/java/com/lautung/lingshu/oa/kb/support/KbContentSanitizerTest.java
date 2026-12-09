package com.lautung.lingshu.oa.kb.support;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KbContentSanitizerTest {

    private final KbContentSanitizer sanitizer = new KbContentSanitizer();

    @Test
    void allowsKbLocalImagesAndStripsNoticeOrExternalImages() {
        String cleaned = sanitizer.sanitize(
                "<p>知识库</p>"
                        + "<img src=\"/admin/kb/images/15\">"
                        + "<img src=\"/admin/notices/images/7\">"
                        + "<img src=\"https://evil.test/a.png\">");

        assertTrue(cleaned.contains("src=\"/admin/kb/images/15\""), cleaned);
        assertFalse(cleaned.contains("/admin/notices/images/7"), cleaned);
        assertFalse(cleaned.contains("evil.test"), cleaned);
        assertEquals(Set.of(15L), sanitizer.imageIds(cleaned));
    }
}
