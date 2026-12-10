import { describe, expect, it } from 'vitest'

import {
  BUSINESS_TIME_ZONE,
  businessClock,
  businessMonth,
  businessNowLocal,
  businessToday,
} from '@/config/business-date'

/**
 * 产品侧业务日期模块（#409）的边界测试。
 *
 * 断言全部用固定瞬间，不依赖运行时刻，也不按进程时区分支：同一批瞬间在 `TZ=UTC`、
 * `TZ=Asia/Shanghai` 与 `TZ=Etc/GMT+12` 下都必须得到同一条业务日。原缺陷正是客户端
 * 「今天」跟着浏览器时区走，与服务端 +08:00 的业务日在业务日 00:00–08:00 两侧分叉。
 */

/**
 * 独立于模块实现的参考值：`en-CA` 的格式恰好是 `yyyy-MM-dd`，与模块用的
 * `formatToParts` 是两条不同的格式化路径，可以互相印证。
 */
function referenceBusinessDay(now: Date): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: BUSINESS_TIME_ZONE }).format(now)
}

describe('业务日期（产品侧）', () => {
  it('固定瞬间在任何进程时区下都是同一个业务日', () => {
    // 2026-12-09T16:24Z = Asia/Shanghai 2026-12-10 00:24，UTC 与业务时区跨日的窗口。
    const fixed = new Date('2026-12-09T16:24:00Z')

    expect(businessToday(fixed)).toBe('2026-12-10')
    expect(businessToday(fixed)).toBe(referenceBusinessDay(fixed))
  })

  it('业务月按业务日取，跨年边界落在业务月上', () => {
    // 2026-12-31T16:05Z 在 UTC 下仍是 12 月，业务日已跨到 2027-01。
    expect(businessMonth(new Date('2026-12-31T16:05:00Z'))).toBe('2027-01')
    expect(businessToday(new Date('2026-12-31T16:05:00Z'))).toBe('2027-01-01')
    expect(businessMonth(new Date('2026-12-09T16:24:00Z'))).toBe('2026-12')
  })

  it('业务时刻是业务时区的墙钟，与进程时区无关', () => {
    // 2026-12-09T16:05Z = Asia/Shanghai 2026-12-10 00:05（不是 24:05，也不是 UTC 16:05）。
    expect(businessNowLocal(new Date('2026-12-09T16:05:00Z'))).toBe('2026-12-10T00:05')
    expect(businessNowLocal(new Date('2026-12-10T15:59:00Z'))).toBe('2026-12-10T23:59')
    // 同一瞬间的 UTC 日期是「昨天」，与业务日不同——报销预填即 201 的根源。
    // 参考值走 `en-CA` + UTC 时区的独立格式化路径，不用 toISOString 切片。
    const fixed = new Date('2026-12-09T16:05:00Z')
    const utcDay = new Intl.DateTimeFormat('en-CA', { timeZone: 'UTC' }).format(fixed)
    expect(utcDay).toBe('2026-12-09')
    expect(businessToday(fixed)).toBe('2026-12-10')
  })

  it('秒级时钟是业务时区的墙钟，午夜是 00 不是 24', () => {
    // 打卡页钟面：#409 之前按浏览器墙钟显示，异地用户看到「现在」与打卡结果对不上。
    expect(businessClock(new Date('2026-12-09T16:05:07Z'))).toBe('00:05:07')
    expect(businessClock(new Date('2026-12-10T15:59:59Z'))).toBe('23:59:59')
    // 同一瞬间在 UTC−12 是 00:00:00、在东京是 21:00:00，都不是业务时刻 20:00:00。
    expect(businessClock(new Date('2026-12-09T12:00:00Z'))).toBe('20:00:00')
  })

  it('缺省 now 取当前时刻', () => {
    expect(businessToday()).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(businessNowLocal()).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/)
    expect(businessClock()).toMatch(/^\d{2}:\d{2}:\d{2}$/)
    expect(businessMonth()).toBe(businessToday().slice(0, 7))
  })
})
