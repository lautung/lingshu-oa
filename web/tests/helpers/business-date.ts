/**
 * 测试侧的「业务日期」唯一 owner（#406）。
 *
 * 业务日 = Asia/Shanghai（+08:00）的日历日。这个口径必须与服务端容器 `TZ`
 * （`compose.yaml` 的 `TZ: Asia/Shanghai`）、数据库会话时区（`time_zone='+08:00'`）
 * 与 ADR 0031 同源：服务端 `LocalDate.now()` 读的是 JVM 默认时区，三者钉成一套。
 *
 * 不能用进程本地时区（`new Date()` 配 `getFullYear/getMonth/getDate`）：CI runner 是
 * UTC，业务日 00:00–08:00（UTC 16:00–24:00）两侧会差一天，#406 的 K12 就在这个窗口
 * 必红。也不能用 `toISOString().slice(0, 10)`：那是 UTC 日期，同一窗口里是业务日的
 * 「昨天」，报销「发生日期不晚于今天」的断言只是侥幸未炸。
 *
 * 偏移运算在 UTC 上做（`Date.UTC`），只在取「业务日」时把瞬间投影到业务时区，
 * 因此本模块的输出与进程时区无关。`scripts/check-test-tooling.mjs` 会拒绝
 * `tests/**` 重新出现进程本地时区推日期的写法。
 */

export const BUSINESS_TIME_ZONE = 'Asia/Shanghai'

const BUSINESS_DATE_FORMAT = new Intl.DateTimeFormat('en-US', {
  timeZone: BUSINESS_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
})

const pad = (value: number): string => String(value).padStart(2, '0')

/** 把某个瞬间投影到业务时区，取日历三要素。 */
function businessParts(now: Date): { year: number; month: number; day: number } {
  const parts = BUSINESS_DATE_FORMAT.formatToParts(now)
  const read = (type: 'year' | 'month' | 'day'): number => {
    const value = parts.find((part) => part.type === type)?.value
    if (value === undefined) throw new Error(`业务日期缺少 ${type} 部分：${now.toISOString()}`)
    return Number(value)
  }
  return { year: read('year'), month: read('month'), day: read('day') }
}

/**
 * 相对业务日偏移 `offset` 天的日期（`yyyy-MM-dd`）。
 *
 * `now` 缺省取当前时刻；测试可以用固定瞬间断言，不必等某个小时窗口。
 * 偏移走 `Date.UTC` 的日历加减，不经过进程本地时区。
 */
export function businessDayText(offset = 0, now: Date = new Date()): string {
  const { year, month, day } = businessParts(now)
  const shifted = new Date(Date.UTC(year, month - 1, day + offset))
  return `${shifted.getUTCFullYear()}-${pad(shifted.getUTCMonth() + 1)}-${pad(shifted.getUTCDate())}`
}

/** 业务上的今天（`yyyy-MM-dd`）。 */
export function businessToday(now: Date = new Date()): string {
  return businessDayText(0, now)
}

/** 业务上的当月（`yyyy-MM`），按月取行的统计调用点用。 */
export function businessMonth(now: Date = new Date()): string {
  return businessToday(now).slice(0, 7)
}
