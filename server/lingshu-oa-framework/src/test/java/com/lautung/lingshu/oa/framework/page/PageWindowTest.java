package com.lautung.lingshu.oa.framework.page;

import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PageWindowTest {

    @Test
    void rejectsAPageNumberBelowOne() {
        assertEquals("页码必须大于等于 1",
                assertThrows(BusinessException.class, () -> PageWindow.of(0L, 10L)).getMsg());
        assertEquals("页码必须大于等于 1",
                assertThrows(BusinessException.class, () -> PageWindow.of(-1L, 10L)).getMsg());
        assertEquals("页码必须大于等于 1",
                assertThrows(BusinessException.class, () -> PageWindow.of(null, 10L)).getMsg());
    }

    @Test
    void rejectsAPageNumberAboveTheMaximum() {
        for (long oversized : new long[]{100_001L, Integer.MAX_VALUE, Long.MAX_VALUE}) {
            BusinessException rejected = assertThrows(
                    BusinessException.class, () -> PageWindow.of(oversized, 10L));
            assertEquals(201, rejected.getCode());
            assertEquals("页码必须在 1 到 100000 之间", rejected.getMsg());
        }
    }

    @Test
    void acceptsTheMaximumPageAndLimitWithoutOverflowOrTruncation() {
        Page<Object> page = PageWindow.of(100_000L, 500L);

        assertEquals(100_000L, page.getCurrent());
        assertEquals(500L, page.getSize());
        assertEquals(49_999_500L, PageWindow.offset(page));
        assertEquals(49_999_500, PageWindow.firstResult(page));
    }

    @Test
    void rejectsAPageSizeOutsideOneToTheMaximum() {
        assertThrows(BusinessException.class, () -> PageWindow.of(1L, 0L));
        assertThrows(BusinessException.class, () -> PageWindow.of(1L, -1L));
        assertThrows(BusinessException.class, () -> PageWindow.of(1L, 501L));
        assertThrows(BusinessException.class, () -> PageWindow.of(1L, null));
    }

    @Test
    void keepsTheAcceptedWindowOnThePage() {
        Page<Object> page = PageWindow.of(2L, PageWindow.MAX_LIMIT);

        assertEquals(2, page.getCurrent());
        assertEquals(PageWindow.MAX_LIMIT, page.getSize());
    }

    @Test
    void derivesTheFirstResultOfTheWindow() {
        assertEquals(0, PageWindow.firstResult(PageWindow.of(1L, 10L)));
        assertEquals(10, PageWindow.firstResult(PageWindow.of(2L, 10L)));
        assertEquals(500, PageWindow.firstResult(PageWindow.of(6L, 100L)));
    }

    @Test
    void derivesTheOffsetOfTheWindow() {
        assertEquals(0L, PageWindow.offset(PageWindow.of(1L, 500L)));
        assertEquals(500L, PageWindow.offset(PageWindow.of(6L, 100L)));
    }

    @Test
    void neverDerivesANegativeOffsetEvenForADegenerateWindow() {
        Page<Object> degenerate = new Page<>(0L, 10L);

        assertEquals(0L, PageWindow.offset(degenerate));
        assertEquals(0, PageWindow.firstResult(degenerate));
    }

    @Test
    void rejectsOverflowingOrTruncatedPagesPassedDirectlyToOffsetAndFirstResult() {
        BusinessException nullPageRejected = assertThrows(
                BusinessException.class, () -> PageWindow.offset(null));
        assertEquals(201, nullPageRejected.getCode());
        assertEquals("页码必须大于等于 1", nullPageRejected.getMsg());

        for (Page<Object> oversizedPage : new Page[]{
                new Page<>(100_001L, 10L),
                new Page<>(5_000_000L, 500L),
                new Page<>(Long.MAX_VALUE, 10L)
        }) {
            BusinessException offsetRejected = assertThrows(
                    BusinessException.class, () -> PageWindow.offset(oversizedPage));
            assertEquals(201, offsetRejected.getCode());
            assertEquals("页码必须在 1 到 100000 之间", offsetRejected.getMsg());

            BusinessException firstResultRejected = assertThrows(
                    BusinessException.class, () -> PageWindow.firstResult(oversizedPage));
            assertEquals(201, firstResultRejected.getCode());
            assertEquals("页码必须在 1 到 100000 之间", firstResultRejected.getMsg());
        }

        for (Page<Object> oversizedLimit : new Page[]{
                new Page<>(1L, 501L),
                new Page<>(2L, Long.MAX_VALUE)
        }) {
            BusinessException offsetRejected = assertThrows(
                    BusinessException.class, () -> PageWindow.offset(oversizedLimit));
            assertEquals(201, offsetRejected.getCode());
            assertEquals("每页记录数必须在 1 到 500 之间", offsetRejected.getMsg());

            BusinessException firstResultRejected = assertThrows(
                    BusinessException.class, () -> PageWindow.firstResult(oversizedLimit));
            assertEquals(201, firstResultRejected.getCode());
            assertEquals("每页记录数必须在 1 到 500 之间", firstResultRejected.getMsg());
        }
    }
}
