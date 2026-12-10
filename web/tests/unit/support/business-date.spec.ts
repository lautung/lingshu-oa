import { describe, expect, it } from 'vitest'

import {
  BUSINESS_TIME_ZONE,
  businessDayText,
  businessMonth,
  businessToday,
} from '../../helpers/business-date'

/**
 * 业务日期模块（#406）的边界测试。
 *
 * 断言都用固定瞬间，不依赖运行时刻；同一条用例在 `TZ=UTC`、`TZ=Asia/Shanghai` 与
 * `TZ=Etc/GMT+12` 下都必须通过——原缺陷正是「业务日」跟着进程时区走，任何一条
 * 断言都不允许按时区跳过。
 */

/**
 * 独立于模块实现的参考值：`en-CA` 的格式恰好是 `yyyy-MM-dd`，与模块用的
 * `formatToParts` 是两条不同的格式化路径，可以互相印证。
 */
function referenceBusinessDay(now: Date): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: BUSINESS_TIME_ZONE }).format(now)
}

describe('业务日期', () => {
  it('固定瞬间在任何进程时区下都是同一个业务日', () => {
    // 2026-12-09T16:24Z = Asia/Shanghai 2026-12-10 00:24，K12 打红的窗口。
    const fixed = new Date('2026-12-09T16:24:00Z')

    expect(businessToday(fixed)).toBe('2026-12-10')
    expect(businessToday(fixed)).toBe(referenceBusinessDay(fixed))
  })

  it('偏移按业务日历加减', () => {
    const fixed = new Date('2026-12-09T16:24:00Z')

    expect(businessDayText(-1, fixed)).toBe('2026-12-09')
    expect(businessDayText(1, fixed)).toBe('2026-12-11')
    expect(businessDayText(0, fixed)).toBe(businessToday(fixed))
  })

  it('跨年边界落在业务日上', () => {
    // 2026-12-31T16:05Z = Asia/Shanghai 2027-01-01 00:05。
    const fixed = new Date('2026-12-31T16:05:00Z')

    expect(businessToday(fixed)).toBe('2027-01-01')
    expect(businessDayText(-1, fixed)).toBe('2026-12-31')
    expect(businessDayText(1, fixed)).toBe('2027-01-02')
  })

  it('跨月与月末回退', () => {
    // 2026-01-31T15:00Z = Asia/Shanghai 2026-01-31 23:00。
    const fixed = new Date('2026-01-31T15:00:00Z')

    expect(businessToday(fixed)).toBe('2026-01-31')
    expect(businessDayText(1, fixed)).toBe('2026-02-01')
    expect(businessDayText(-31, fixed)).toBe('2025-12-31')
  })

  it('业务月按业务日取前七位', () => {
    // 2026-12-31T16:05Z 在 UTC 下仍是 12 月，业务日已跨到 2027-01。
    expect(businessMonth(new Date('2026-12-31T16:05:00Z'))).toBe('2027-01')
    expect(businessMonth(new Date('2026-12-09T16:24:00Z'))).toBe('2026-12')
  })

  it('输出与进程时区无关', () => {
    // 同一批瞬间在两个独立格式化路径下逐日比对；进程时区换到哪一档，这条都成立。
    for (const instant of [
      '2026-12-09T15:59:00Z',
      '2026-12-09T16:00:00Z',
      '2026-06-30T23:30:00Z',
      '2027-01-01T00:00:00Z',
    ]) {
      const fixed = new Date(instant)
      expect(businessToday(fixed)).toBe(referenceBusinessDay(fixed))
    }
  })

  it('缺省 now 取当前时刻', () => {
    expect(businessToday()).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(businessMonth()).toBe(businessToday().slice(0, 7))
  })
})
