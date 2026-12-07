package com.lautung.lingshu.oa.hr.application;

/**
 * 人事单据写请求的文本规范化（#379）：与考勤的 {@code ApplyTexts} 同一口径，
 * hr 不依赖 attendance 所以各自持有。
 */
public final class HrApplyTexts {

    private HrApplyTexts() {
    }

    /** 去首尾空白；空白串折叠为 {@code null}（原因/交接说明等可空字段的统一口径）。 */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
