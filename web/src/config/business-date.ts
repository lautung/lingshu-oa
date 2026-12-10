/**
 * 产品侧的「业务日期 / 业务时刻」唯一 owner（#409）。
 *
 * 业务日 = Asia/Shanghai（+08:00）的日历日，与服务端同源：服务端 JVM 钉 `TZ=Asia/Shanghai`
 * （`compose.yaml`）、数据库会话时区钉 `+08:00`（ADR 0031），`LocalDate.now()` /
 * `LocalDateTime.now()` 读的都是这套时间。客户端不能用浏览器本地时区推「今天」——
 * 用户浏览器在 UTC 时，业务日 00:00–08:00（UTC 16:00–24:00）两侧会与服务端差一天：
 * 人事「待入职」标签与统计卡数字互相打架，报销预填的发生日期直接撞服务端 201。
 *
 * 偏移运算在 UTC 上做（`Date.UTC`），取日/取时刻时才把瞬间投影到 `Intl` 的业务时区，
 * 因此本模块的输出与浏览器时区无关。业务时刻用 `YYYY-MM-DDTHH:mm`（<input type=
 * "datetime-local"> 的同形值）而不是 `Date`，让「与预约开始时间比大小」这类判定只剩
 * 字符串比较，不经过任何时区换算。
 *
 * 刻意保留本地墙钟的「显示契约」（`work/workbench.ts` 的今日日期、`config/monitor-data.ts`
 * 的慢 SQL 时间戳、`config/user-export.ts` 的导出文件名）不走本模块：它们展示的是用户
 * 本机时间，不是业务日推导；`scripts/check-test-tooling.mjs` 的白名单列明这一点。
 */

export const BUSINESS_TIME_ZONE = 'Asia/Shanghai'

const BUSINESS_DATE_FORMAT = new Intl.DateTimeFormat('en-US', {
  timeZone: BUSINESS_TIME_ZONE,
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
})

/** `hourCycle: 'h23'` 让午夜是 `00` 而不是 `24`，业务时刻才能直接拼成 `T00:mm`。 */
const BUSINESS_TIME_FORMAT = new Intl.DateTimeFormat('en-US', {
  timeZone: BUSINESS_TIME_ZONE,
  hourCycle: 'h23',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
})

/** 秒级时钟只取时刻分量，日期部分不参与。 */
const BUSINESS_CLOCK_FORMAT = new Intl.DateTimeFormat('en-US', {
  timeZone: BUSINESS_TIME_ZONE,
  hourCycle: 'h23',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
})

const pad = (value: number): string => String(value).padStart(2, '0')

function readPart(parts: Intl.DateTimeFormatPart[], type: string, now: Date): string {
  const value = parts.find((part) => part.type === type)?.value
  if (value === undefined) throw new Error(`业务日期缺少 ${type} 部分：${now.toISOString()}`)
  return value
}

/** 把某个瞬间投影到业务时区，取日历三要素。 */
function businessParts(now: Date): { year: number; month: number; day: number } {
  const parts = BUSINESS_DATE_FORMAT.formatToParts(now)
  return {
    year: Number(readPart(parts, 'year', now)),
    month: Number(readPart(parts, 'month', now)),
    day: Number(readPart(parts, 'day', now)),
  }
}

/** 业务上的今天（`yyyy-MM-dd`），与服务端 `LocalDate.now()` 同源。 */
export function businessToday(now: Date = new Date()): string {
  const { year, month, day } = businessParts(now)
  return `${year}-${pad(month)}-${pad(day)}`
}

/** 业务上的当月（`yyyy-MM`），按月取行的统计默认值用。 */
export function businessMonth(now: Date = new Date()): string {
  return businessToday(now).slice(0, 7)
}

/** 业务上的当前时刻（`yyyy-MM-ddTHH:mm`），与服务端 `LocalDateTime.now()` 同源。 */
export function businessNowLocal(now: Date = new Date()): string {
  const parts = BUSINESS_TIME_FORMAT.formatToParts(now)
  const date = `${readPart(parts, 'year', now)}-${readPart(parts, 'month', now)}-${readPart(parts, 'day', now)}`
  return `${date}T${readPart(parts, 'hour', now)}:${readPart(parts, 'minute', now)}`
}

/**
 * 业务上的秒级时钟（`HH:mm:ss`），页面上的「现在」钟面用。
 *
 * 与服务端 `LocalDateTime.now()` 同源（#409）：打卡时刻一律以服务端为准（ADR 0073），
 * 钟面跟着服务端的业务时刻走，用户看到的「现在」才与打卡结果对得上。
 */
export function businessClock(now: Date = new Date()): string {
  const parts = BUSINESS_CLOCK_FORMAT.formatToParts(now)
  const read = (type: 'hour' | 'minute' | 'second'): string => readPart(parts, type, now)
  return `${read('hour')}:${read('minute')}:${read('second')}`
}
