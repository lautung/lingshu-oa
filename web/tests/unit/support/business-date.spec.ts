import { describe, expect, it } from 'vitest'

import { businessDayText, businessMonth, businessToday } from '../../helpers/business-date'

/**
 * 业务日期模块（#406）的边界测试。
 *
 * 断言都用固定瞬间，不依赖运行时刻；同一条用例在 `TZ=UTC` 与 `TZ=Asia/Shanghai`
 * 两种进程时区下都必须通过——原缺陷正是「业务日」跟着进程时区走。
 */

/** 进程本地时区下的同名日期，只为证明模块输出与它无关（不参与业务计算）。 */
function processLocalDay(now: Date): string {
  const parts = new Intl.DateTimeFormat('en-US', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(now)
  const read = (type: string): string => parts.find((part) => part.type === type)?.value ?? ''
  return `${read('year')}-${read('month')}-${read('day')}`
}

describe('业务日期', () => {
  it('固定瞬间在两种进程时区下都是同一个业务日', () => {
    // 2026-12-09T16:24Z = Asia/Shanghai 2026-12-10 00:24，K12 打红的窗口。
    const fixed = new Date('2026-12-09T16:24:00Z')

    expect(businessToday(fixed)).toBe('2026-12-10')

    // 进程时区只影响这份参考值，不影响上面的断言：UTC 下它是 12-09。
    const processTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone
    if (processTimezone === 'UTC') expect(processLocalDay(fixed)).toBe('2026-12-09')
    if (processTimezone === 'Asia/Shanghai') expect(processLocalDay(fixed)).toBe('2026-12-10')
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

  it('缺省 now 取当前时刻', () => {
    expect(businessToday()).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(businessMonth()).toBe(businessToday().slice(0, 7))
  })
})
