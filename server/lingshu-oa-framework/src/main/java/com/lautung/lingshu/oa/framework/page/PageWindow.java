package com.lautung.lingshu.oa.framework.page;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 服务端分页窗口：页码在 1 到 {@value #MAX_PAGE} 之间，每页最多 {@value #MAX_LIMIT} 条。
 * 越界直接拒绝，不静默截断，避免一次请求把整表拉出来或触发窗口算术溢出。
 */
public final class PageWindow {

    public static final long MAX_PAGE = 100_000;
    public static final long MAX_LIMIT = 500;

    private static final String PAGE_MIN_MESSAGE = "页码必须大于等于 1";
    private static final String PAGE_RANGE_MESSAGE = "页码必须在 1 到 " + MAX_PAGE + " 之间";
    private static final String LIMIT_RANGE_MESSAGE = "每页记录数必须在 1 到 " + MAX_LIMIT + " 之间";
    private static final String OFFSET_OVERFLOW_MESSAGE = "分页窗口超出允许范围";

    private PageWindow() {
    }

    public static <T> Page<T> of(Long page, Long limit) {
        if (page == null || page < 1) {
            throw new BusinessException(201, PAGE_MIN_MESSAGE);
        }
        if (page > MAX_PAGE) {
            throw new BusinessException(201, PAGE_RANGE_MESSAGE);
        }
        if (limit == null || limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException(201, LIMIT_RANGE_MESSAGE);
        }
        return new Page<>(page, limit);
    }

    /**
     * 窗口派生的行起点，供 Flowable {@code listPage(firstResult, maxResults)} 等 int 入口使用。
     */
    public static int firstResult(Page<?> page) {
        long offset = offset(page);
        try {
            return Math.toIntExact(offset);
        } catch (ArithmeticException ex) {
            throw new BusinessException(201, OFFSET_OVERFLOW_MESSAGE);
        }
    }

    /**
     * 窗口派生的 SQL OFFSET：第 {@code current} 页从 {@code (current - 1) * size} 行开始，永不小于 0，
     * 不在乘法时溢出 {@code long}，也不对超出分页上限的窗口静默归零或截断。
     */
    public static long offset(Page<?> page) {
        if (page == null) {
            throw new BusinessException(201, PAGE_MIN_MESSAGE);
        }
        long current = page.getCurrent();
        long size = page.getSize();
        if (current > MAX_PAGE) {
            throw new BusinessException(201, PAGE_RANGE_MESSAGE);
        }
        if (size > MAX_LIMIT) {
            throw new BusinessException(201, LIMIT_RANGE_MESSAGE);
        }
        if (current <= 1 || size <= 0) {
            return 0L;
        }
        try {
            return Math.multiplyExact(current - 1, size);
        } catch (ArithmeticException ex) {
            throw new BusinessException(201, OFFSET_OVERFLOW_MESSAGE);
        }
    }
}
