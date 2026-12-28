import { businessClock, businessNowLocal, businessToday } from './business-date'
import { randomKey } from '@/utils/random-key'
import {
  enumRule,
  lengthRule,
  listMaxLengthRule,
  requiredRule,
  type LengthRule,
  type RequiredRule,
  type ValidatorRule,
} from '@/config/form-rules'
import type { ApiRequestConfig, EntityId } from '@/types/domain'

/**
 * 会议室与预约域（#389，ADR 0080）的投影、请求与校验的唯一 owner。
 *
 * 状态、可见性与边界判定都放在这里：页面只渲染，不各自判一套状态文案。
 * 时间一律用 `YYYY-MM-DDTHH:mm` 字符串（服务器按本地时间存），「现在」取业务时区的
 * 墙钟（`nowLocal()` → `businessNowLocal()`，#409），不取浏览器本地时区。
 */

/** 预约状态五档（ADR 0080 §4）：1 审批中 / 2 已生效 / -1 已拒绝 / -2 已撤回 / -3 已取消。 */
export const BOOKING_STATUS_OPTIONS = [
  { value: 1, label: '审批中', tagType: 'warning' as const },
  { value: 2, label: '已生效', tagType: 'success' as const },
  { value: -1, label: '已拒绝', tagType: 'danger' as const },
  { value: -2, label: '已撤回', tagType: 'danger' as const },
  { value: -3, label: '已取消', tagType: 'info' as const },
] as const

/** 会议室主数据按钮点（ADR 0080 §6）。 */
export const MEETING_PERMISSIONS = {
  roomAdd: 'meeting:room:add',
  roomEdit: 'meeting:room:edit',
  roomRemove: 'meeting:room:remove',
  roomStatus: 'meeting:room:status',
  bookingCancel: 'meeting:booking:cancel',
} as const

export const SCHEDULE_API = '/admin/schedule'
export const MY_BOOKING_API = `${SCHEDULE_API}/my`
export const ROOM_API = `${SCHEDULE_API}/rooms`
export const BOOKING_LEDGER_API = `${SCHEDULE_API}/bookings`

/** 状态 → 文案与标签色（未知档回退「未知」，不抛）。 */
export function bookingStatusOf(status: number | undefined): {
  label: string
  tagType: 'success' | 'warning' | 'info' | 'primary' | 'danger'
} {
  const match = BOOKING_STATUS_OPTIONS.find((option) => option.value === status)
  return match ? { label: match.label, tagType: match.tagType } : { label: '未知', tagType: 'info' }
}

/** 只要文案（时间轴与列表的标签文本用）。 */
export function bookingStatusLabel(status: number | undefined): string {
  return bookingStatusOf(status).label
}

/** 日程跨度上限与单次受邀上限：镜像服务端 `ScheduleEventServiceImpl` 命名 201。 */
export const MAX_EVENT_SPAN_DAYS = 366
export const MAX_EVENT_ATTENDEES = 50
export const MAX_MINUTES_LENGTH = 2000

/** 是否可改时段重提（拒绝/撤回；与后端 `MeetingBookingStatus.isSubmittable` 同档）。 */
export function isBookingResubmittable(status: number | undefined): boolean {
  return status === -1 || status === -2
}

/**
 * 是否可由预约人主动取消（未开始的已生效；开始时间与派生结束一起判）。
 *
 * `now` 缺省取业务时刻（`nowLocal()`，与服务端同源）；窗口判定的单测可传固定时刻。
 */
export function isBookingCancelable(
  booking: {
    status?: number
    startTime?: string
    finished?: boolean
  },
  now: string = nowLocalSeconds(),
): boolean {
  if (booking.status !== 2 || booking.finished) return false
  if (!booking.startTime) return false
  return toSecondTimestamp(booking.startTime) > toSecondTimestamp(now)
}

/** 是否可强制取消（后台：未开始的已生效；审批中一律不可，ADR 0066/0067）。 */
export function isBookingForceCancelable(
  booking: {
    status?: number
    startTime?: string
    finished?: boolean
  },
  now: string = nowLocalSeconds(),
): boolean {
  return isBookingCancelable(booking, now)
}

/**
 * 业务上的当前时刻 `YYYY-MM-DDTHH:mm`（与 `<input type="datetime-local">` 的值同形）。
 *
 * 按业务时区（Asia/Shanghai）取值，与服务端 `LocalDateTime.now()` 同源（#409）：
 * 浏览器墙钟在 +08 以西会比业务时刻早、以东会晚，取消按钮与「开始时间不能早于当前
 * 时间」的判定会与服务端相反。
 */
export function nowLocal(now: Date = new Date()): string {
  return businessNowLocal(now)
}

/** 秒级业务时刻（`YYYY-MM-DDTHH:mm:ss`），与服务端 `LocalDateTime.now()` 的秒级边界对齐（#524）。 */
export function nowLocalSeconds(now: Date = new Date()): string {
  return `${businessToday(now)}T${businessClock(now)}`
}

/** 补齐/截到秒级，字典序比较等价于时间先后。 */
function toSecondTimestamp(value: string | undefined): string {
  const text = value == null ? '' : String(value).trim()
  if (!text) return ''
  if (text.length === 16) return `${text}:00`
  return text.slice(0, 19)
}

/** 时刻 `HH:mm` 补成 `HH:mm:ss`，与服务端 `LocalTime` 比较同口径。 */
function normalizeClock(value: string | undefined): string {
  const text = value == null ? '' : String(value).trim()
  if (!text) return ''
  if (text.length === 5) return `${text}:00`
  return text.slice(0, 8)
}

function daysBetweenDates(from: string, to: string): number {
  const parse = (text: string) => {
    const [year, month, day] = text.split('-').map((part) => Number(part))
    return Date.UTC(year, month - 1, day)
  }
  return Math.round((parse(to) - parse(from)) / 86400000)
}

/** 业务上的今天（`YYYY-MM-DD`）。 */
export function todayText(now: Date = new Date()): string {
  return businessToday(now)
}

// ---------------------------------------------------------------------------
// 会议室
// ---------------------------------------------------------------------------

export interface MeetingRoomForm {
  id?: EntityId | ''
  name: string
  location: string
  capacity: number | null
  equipment: string
  openStart: string
  openEnd: string
  needApproval: number
  sortOrder: number | null
  remark: string
}

/** 会议室服务端记录：字段全可选（表格行是 DefaultRow，仅列表投影后才有必填 id）。 */
export interface MeetingRoomRecord {
  id?: EntityId
  name?: string
  location?: string | null
  capacity?: number
  equipment?: string | null
  openStart?: string | null
  openEnd?: string | null
  needApproval?: number
  status?: number
  sortOrder?: number | null
  remark?: string | null
  hasBookings?: boolean
}

/** 会议室行投影：启停文案、审批文案与开放时段文案。 */
export interface MeetingRoomRow extends MeetingRoomRecord {
  id: EntityId
  name: string
  statusLabel: string
  statusTagType: 'success' | 'info'
  approvalLabel: string
  openText: string
}

export function presentRoomRow(record: MeetingRoomRecord): MeetingRoomRow {
  return {
    ...record,
    id: record.id as EntityId,
    name: record.name || '',
    statusLabel: record.status === 1 ? '启用' : '停用',
    statusTagType: record.status === 1 ? 'success' : 'info',
    approvalLabel: record.needApproval === 1 ? '需审批' : '免审',
    openText:
      record.openStart && record.openEnd
        ? `${record.openStart.slice(0, 5)} - ${record.openEnd.slice(0, 5)}`
        : '全天开放',
  }
}

/** 新建表单：容纳人数留空（让 null 走到 `roomFormError` 的必填分支，而不是被控件夹到 1）。 */
export function emptyRoomForm(): MeetingRoomForm {
  return {
    name: '',
    location: '',
    capacity: null,
    equipment: '',
    openStart: '',
    openEnd: '',
    needApproval: 0,
    sortOrder: 0,
    remark: '',
  }
}

/** 详情/行 → 编辑表单（时刻裁到 HH:mm）。 */
export function roomToForm(record: MeetingRoomRecord): MeetingRoomForm {
  return {
    id: record.id ?? '',
    name: record.name || '',
    location: record.location ?? '',
    capacity: record.capacity ?? null,
    equipment: record.equipment ?? '',
    openStart: record.openStart ? record.openStart.slice(0, 5) : '',
    openEnd: record.openEnd ? record.openEnd.slice(0, 5) : '',
    needApproval: record.needApproval ?? 0,
    sortOrder: record.sortOrder ?? 0,
    remark: record.remark ?? '',
  }
}

/** 表单 → 写载荷：空白落 null；开放时段成对（只填一个时服务端 201，前端先拦）。 */
export function roomPayload(form: MeetingRoomForm): Record<string, unknown> {
  return {
    name: form.name.trim(),
    location: form.location.trim() || null,
    capacity: form.capacity,
    equipment: form.equipment.trim() || null,
    openStart: form.openStart || null,
    openEnd: form.openEnd || null,
    needApproval: form.needApproval,
    sortOrder: form.sortOrder ?? 0,
    remark: form.remark.trim() || null,
  }
}

/** 表单本地校验（镜像服务端命名 201 的前两条）。 */
export function roomFormError(form: MeetingRoomForm): string {
  if (!form.name.trim()) return '会议室名称不能为空'
  if (form.capacity === null || !Number.isInteger(form.capacity) || form.capacity <= 0) {
    return '容纳人数必须为正整数'
  }
  if (form.needApproval !== 0 && form.needApproval !== 1) return '是否需要审批不合法'
  const hasStart = Boolean(form.openStart)
  const hasEnd = Boolean(form.openEnd)
  if (hasStart !== hasEnd) return '开放时段必须成对填写或都留空'
  if (hasStart && hasEnd && form.openEnd <= form.openStart) return '开放结束时刻必须晚于开始时刻'
  return ''
}

/** 会议室表单规则（镜像 `MeetingRoomSaveRequest` 的 @NotBlank/@NotNull/@Positive/@Size）。 */
export function roomFormRules(): Record<
  'name' | 'capacity' | 'location' | 'equipment' | 'remark' | 'needApproval',
  (RequiredRule | LengthRule | ValidatorRule)[]
> {
  return {
    name: [requiredRule('会议室名称不能为空'), lengthRule(1, 60, '会议室名称不能超过 60 个字符')],
    capacity: [requiredRule('容纳人数不能为空')],
    location: [lengthRule(1, 100, '位置不能超过 100 个字符')],
    equipment: [lengthRule(1, 255, '设备说明不能超过 255 个字符')],
    remark: [lengthRule(1, 255, '备注不能超过 255 个字符')],
    needApproval: [enumRule([0, 1], '是否需要审批不合法')],
  }
}

/** 预约表单规则（镜像 `MeetingBookingSaveRequest`；起止与自然日口径见 `bookingFormError`）。 */
export function bookingFormRules(): Record<
  'roomId' | 'subject' | 'startTime' | 'endTime' | 'remark',
  (RequiredRule | LengthRule)[]
> {
  return {
    roomId: [requiredRule('请选择会议室')],
    subject: [requiredRule('预约主题不能为空'), lengthRule(1, 100, '预约主题不能超过 100 个字符')],
    startTime: [requiredRule('请选择开始时间')],
    endTime: [requiredRule('请选择结束时间')],
    remark: [lengthRule(1, 255, '备注不能超过 255 个字符')],
  }
}

export function roomListRequest(): ApiRequestConfig {
  return { method: 'get', url: ROOM_API }
}

export function roomEnabledRequest(): ApiRequestConfig {
  return { method: 'get', url: `${ROOM_API}/enabled` }
}

export function roomSaveRequest(form: MeetingRoomForm): ApiRequestConfig {
  return { method: 'post', url: `${ROOM_API}/save`, data: roomPayload(form) }
}

export function roomUpdateRequest(form: MeetingRoomForm): ApiRequestConfig {
  return {
    method: 'put',
    url: `${ROOM_API}/update`,
    data: { ...roomPayload(form), id: form.id },
  }
}

export function roomStatusRequest(id: EntityId, status: number): ApiRequestConfig {
  return {
    method: 'post',
    url: `${ROOM_API}/${encodeURIComponent(String(id))}/status/${encodeURIComponent(String(status))}`,
  }
}

export function roomRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${ROOM_API}/remove/${encodeURIComponent(String(id))}` }
}

// ---------------------------------------------------------------------------
// 预约
// ---------------------------------------------------------------------------

export interface BookingSaveForm {
  id?: EntityId | ''
  roomId: EntityId | '' | null
  eventId?: EntityId | '' | null
  subject: string
  startTime: string
  endTime: string
  remark: string
}

/** 预约服务端记录：字段全可选（表格行是 DefaultRow，仅投影后才有必填字段）。 */
export interface BookingRecord {
  id?: EntityId
  roomId?: EntityId
  roomName?: string | null
  eventId?: EntityId | null
  applicantUserId?: EntityId
  applicantName?: string | null
  deptId?: EntityId
  deptName?: string | null
  subject?: string
  displaySubject?: string
  startTime?: string
  endTime?: string
  status?: number
  finished?: boolean
  remark?: string | null
  cancelReason?: string | null
  canceledBy?: EntityId | null
  submitTime?: string | null
  finishTime?: string | null
  latestApproval?: {
    processId: EntityId
    status: number
    currentApprover?: string | null
    description?: string
  } | null
}

export interface BookingRow extends BookingRecord {
  id: EntityId
  roomId: EntityId
  startTime: string
  endTime: string
  status: number
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'info' | 'primary' | 'danger'
  timeText: string
  subjectText: string
}

export function presentBookingRow(record: BookingRecord): BookingRow {
  const status = bookingStatusOf(record.status)
  const startTime = record.startTime || ''
  const endTime = record.endTime || ''
  return {
    ...record,
    id: record.id as EntityId,
    roomId: record.roomId as EntityId,
    startTime,
    endTime,
    status: record.status ?? 0,
    statusLabel: status.label,
    statusTagType: status.tagType,
    timeText: `${formatMinute(startTime)} - ${formatMinute(endTime)}`,
    subjectText: record.displaySubject || record.subject || '已占用',
  }
}

function formatMinute(value: string | undefined): string {
  if (!value) return ''
  return value.replace('T', ' ').slice(0, 16)
}

export function emptyBookingForm(roomId?: EntityId): BookingSaveForm {
  const start = nowLocal()
  return {
    roomId: roomId ?? null,
    subject: '',
    startTime: start,
    endTime: start,
    remark: '',
  }
}

/** 表单 → 写载荷：提交标识客户端每次生成（需审批时同键重放返回原审批）。 */
export function bookingPayload(
  form: BookingSaveForm,
  idempotencyKey: string,
): Record<string, unknown> {
  return {
    roomId: form.roomId,
    eventId: form.eventId || undefined,
    subject: form.subject.trim(),
    startTime: `${form.startTime}:00`.slice(0, 19),
    endTime: `${form.endTime}:00`.slice(0, 19),
    remark: form.remark.trim() || undefined,
    idempotencyKey,
  }
}

/**
 * 表单本地校验（镜像服务端命名 201 的部分）。
 *
 * `now` 缺省取业务时刻；判「开始时间不能早于当前时间」与服务端
 * `MeetingBookingServiceImpl` 的 `LocalDateTime.now()` 同一口径。
 */
export function bookingFormError(
  form: BookingSaveForm,
  now: string = nowLocalSeconds(),
  room?: Pick<MeetingRoomRecord, 'openStart' | 'openEnd'> | null,
): string {
  if (!form.roomId) return '请选择会议室'
  if (!form.subject.trim()) return '预约主题不能为空'
  if (!form.startTime || !form.endTime) return '请选择起止时间'
  const start = toSecondTimestamp(form.startTime)
  const end = toSecondTimestamp(form.endTime)
  if (end <= start) return '结束时间必须晚于开始时间'
  const startDate = start.slice(0, 10)
  const endDate = end.slice(0, 10)
  const endsNextMidnight = endDate === shiftDays(startDate, 1) && end.slice(11, 19) === '00:00:00'
  if (startDate !== endDate && !endsNextMidnight) return '单次预约必须在同一自然日内'
  if (start < toSecondTimestamp(now)) return '开始时间不能早于当前时间'
  if (room && room.openStart && room.openEnd) {
    const openStart = `${startDate}T${normalizeClock(room.openStart)}`
    const openEnd = `${startDate}T${normalizeClock(room.openEnd)}`
    if (start < openStart || end > openEnd) return '预约时段必须落在会议室开放时段内'
  }
  return ''
}

/** 新一轮提交标识：带 `mtg-` 前缀的密码学随机源，优先 randomUUID，其次 getRandomValues（长度 ≤ 64）。 */
export function newBookingKey(): string {
  return randomKey('mtg')
}

export function timelineRequest(date: string): ApiRequestConfig {
  return { method: 'get', url: `${MY_BOOKING_API}/timeline`, params: { date } }
}

export function myBookingsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${MY_BOOKING_API}/bookings` }
}

export function bookingCreateRequest(form: BookingSaveForm): ApiRequestConfig {
  return {
    method: 'post',
    url: `${MY_BOOKING_API}/bookings`,
    data: bookingPayload(form, newBookingKey()),
  }
}

export function bookingResubmitRequest(
  id: EntityId,
  form: BookingSaveForm,
  idempotencyKey: string,
): ApiRequestConfig {
  return {
    method: 'post',
    url: `${MY_BOOKING_API}/bookings/resubmit`,
    data: { ...bookingPayload(form, idempotencyKey), id },
  }
}

export function bookingCancelRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${MY_BOOKING_API}/bookings/${encodeURIComponent(String(id))}` }
}

export function bookingLedgerRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${BOOKING_LEDGER_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function bookingLedgerGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${BOOKING_LEDGER_API}/get/${encodeURIComponent(String(id))}` }
}

export function bookingForceCancelRequest(id: EntityId, reason: string): ApiRequestConfig {
  return {
    method: 'post',
    url: `${BOOKING_LEDGER_API}/${encodeURIComponent(String(id))}/cancel`,
    data: { reason },
  }
}

/** 台账查询 → 请求参数（空值剔除）。 */
export function bookingQueryParams(
  query: Record<string, string | number | undefined>,
): Record<string, string | number> {
  const params: Record<string, string | number> = {}
  for (const [key, value] of Object.entries(query || {})) {
    if (value === '' || value === undefined || value === null) continue
    params[key] = value
  }
  return params
}

/** 时间轴一行的占用段（服务端已脱敏）。 */
export interface BookingSlotRecord {
  id: EntityId
  applicantUserId: EntityId
  applicantName?: string | null
  startTime: string
  endTime: string
  status: number
  subject?: string
  mine?: boolean
}

export interface TimelineRoomLine {
  roomId: EntityId
  roomName: string
  status: number
  capacity: number
  openStart?: string | null
  openEnd?: string | null
  needApproval: number
  slots: BookingSlotRecord[]
}

export interface DayTimelineRecord {
  date: string
  rooms: TimelineRoomLine[]
}

/** 时间轴的时段文案（`HH:mm - HH:mm`）。 */
export function slotTimeText(slot: BookingSlotRecord): string {
  return `${slot.startTime.slice(11, 16)} - ${slot.endTime.slice(11, 16)}`
}

// ---------------------------------------------------------------------------
// 日程（#390，ADR 0080 §2/§5/§6）
// ---------------------------------------------------------------------------

/** 可见性三档（ADR 0080 §2）：0 私有 / 1 仅参与者 / 2 全员公开。 */
export const VISIBILITY_OPTIONS = [
  { value: 0, label: '私有', hint: '只有自己可见，他人忙闲里完全隐身' },
  { value: 1, label: '仅参与者', hint: '受邀人看全貌，其他人只看到「忙碌」' },
  { value: 2, label: '全员公开', hint: '全员可看标题、时间与参与者' },
] as const

/** 受邀响应三档（ADR 0080 §2）。 */
export const RESPONSE_OPTIONS = [
  { value: 0, label: '待确认', tagType: 'info' as const },
  { value: 1, label: '已接受', tagType: 'success' as const },
  { value: 2, label: '已拒绝', tagType: 'danger' as const },
] as const

export const EVENT_API = `${SCHEDULE_API}/my/events`
export const FREE_BUSY_API = `${SCHEDULE_API}/my/free-busy`
export const TODAY_SCHEDULE_API = `${SCHEDULE_API}/my/today`

/** 可见性 → 文案（未知回退「仅参与者」，与服务端缺省一致）。 */
export function visibilityLabel(visibility: number | undefined): string {
  const match = VISIBILITY_OPTIONS.find((option) => option.value === visibility)
  return match ? match.label : '仅参与者'
}

/** 受邀响应 → 文案与标签色（未知回退「待确认」）。 */
export function responseOf(status: number | undefined): {
  label: string
  tagType: 'success' | 'info' | 'danger'
} {
  const match = RESPONSE_OPTIONS.find((option) => option.value === status)
  return match
    ? { label: match.label, tagType: match.tagType }
    : { label: '待确认', tagType: 'info' }
}

export interface AttendeeRecord {
  userId?: EntityId
  displayName?: string
  responseStatus?: number
  respondedAt?: string | null
}

/** 关联会议室预约：终态时页面提示「会议室未通过/已释放」。 */
export interface LinkedBookingRecord {
  id?: EntityId
  roomId?: EntityId
  roomName?: string | null
  status?: number
}

export interface EventRecord {
  id?: EntityId
  title?: string
  organizerUserId?: EntityId
  organizerName?: string | null
  startTime?: string
  endTime?: string
  allDay?: number
  visibility?: number
  location?: string | null
  description?: string | null
  summary?: string | null
  minutesDocId?: EntityId | null
  status?: number
  attendees?: AttendeeRecord[]
  myResponse?: number | null
  canEdit?: boolean
  canEditMinutes?: boolean
  linkedBooking?: LinkedBookingRecord | null
}

export interface EventRow extends EventRecord {
  id: EntityId
  title: string
  startTime: string
  endTime: string
  timeText: string
  visibilityText: string
  responseLabel: string
  responseTagType: 'success' | 'info' | 'danger' | 'primary'
  isPendingInvite: boolean
  linkedBookingText: string
}

/** 「日 09:00 - 10:00」；全天给「全天」，跨天日程带出结束日期。 */
export function eventTimeText(start: string | undefined, end: string | undefined, allDay?: number) {
  if (!start) return '—'
  const dayText = start.slice(0, 10)
  if (allDay === 1) {
    // 全天结束时间是止日次日 00:00，展示要回退一天才是「用到哪天」。
    const inclusiveEnd = end ? shiftDays(end.slice(0, 10), -1) : dayText
    return inclusiveEnd === dayText ? `${dayText} 全天` : `${dayText} 至 ${inclusiveEnd} 全天`
  }
  const startClock = start.slice(11, 16)
  if (!end) return `${dayText} ${startClock} - —`
  const endDay = end.slice(0, 10)
  const endClock = end.slice(11, 16)
  if (endDay && endDay !== dayText) {
    return `${dayText} ${startClock} - ${endDay} ${endClock}`
  }
  return `${dayText} ${startClock} - ${endClock}`
}

/** 纯日期字符串加减天数（不经过时区，避免 UTC 偏移把日期挪一天）。 */
export function shiftDays(date: string, delta: number): string {
  const [year, month, day] = date.split('-').map((part) => Number(part))
  const shifted = new Date(Date.UTC(year, month - 1, day + delta))
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${shifted.getUTCFullYear()}-${pad(shifted.getUTCMonth() + 1)}-${pad(shifted.getUTCDate())}`
}

/** 某天所在月份的真实最后一天（大小月与闰年由 UTC 日历归零日给出，不依赖浏览器时区）。 */
export function lastDayOfMonth(date: string): string {
  const [year, month] = date.split('-').map((part) => Number(part))
  const last = new Date(Date.UTC(year, month, 0)).getUTCDate()
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${year}-${pad(month)}-${pad(last)}`
}

/** 本周 / 今天 / 本月 三档读窗口：起始都是基准日（默认业务今日），截止按档位推导。 */
export function eventWindow(
  mode: 'week' | 'today' | 'month',
  today: string = todayText(),
): { beginDate: string; endDate: string } {
  if (mode === 'today') return { beginDate: today, endDate: today }
  if (mode === 'month') {
    const beginDate = `${today.slice(0, 7)}-01`
    return { beginDate, endDate: lastDayOfMonth(beginDate) }
  }
  return { beginDate: today, endDate: shiftDays(today, 6) }
}

/** 关联预约的终态提示：审批中/已生效给「会议室已占用」，其余给未通过/已释放。 */
export function linkedBookingText(linked: LinkedBookingRecord | null | undefined): string {
  if (!linked || linked.status === undefined) return ''
  const room = linked.roomName || '会议室'
  if (linked.status === 1) return `${room} · 审批中`
  if (linked.status === 2) return `${room} · 已占用`
  if (linked.status === -1) return `${room} · 会议室未通过`
  if (linked.status === -2) return `${room} · 会议室已撤回`
  return `${room} · 会议室已释放`
}

export function presentEventRow(record: EventRecord): EventRow {
  const response = responseOf(record.myResponse ?? undefined)
  return {
    ...record,
    id: record.id as EntityId,
    title: record.title || '（无主题）',
    startTime: record.startTime || '',
    endTime: record.endTime || '',
    timeText: eventTimeText(record.startTime, record.endTime, record.allDay),
    visibilityText: visibilityLabel(record.visibility),
    responseLabel: response.label,
    responseTagType: response.tagType,
    isPendingInvite: record.myResponse === 0,
    linkedBookingText: linkedBookingText(record.linkedBooking),
  }
}

export interface EventForm {
  id?: EntityId | ''
  title: string
  startTime: string
  endTime: string
  allDay: number
  visibility: number
  location: string
  description: string
  attendeeUserIds: EntityId[]
  /** 表单里的会议室下拉；空串表示不约会议室。 */
  roomId: EntityId | ''
}

/** `YYYY-MM-DDTHH:mm` 加分钟：纯 UTC 日历运算，跨午夜自然进到次日，不经浏览器时区。 */
function shiftMinutes(dateTime: string, minutes: number): string {
  const [year, month, day] = dateTime
    .slice(0, 10)
    .split('-')
    .map((part) => Number(part))
  const [hour, minute] = dateTime
    .slice(11, 16)
    .split(':')
    .map((part) => Number(part))
  const shifted = new Date(Date.UTC(year, month - 1, day, hour || 0, (minute || 0) + minutes))
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${shifted.getUTCFullYear()}-${pad(shifted.getUTCMonth() + 1)}-${pad(shifted.getUTCDate())}T${pad(shifted.getUTCHours())}:${pad(shifted.getUTCMinutes())}`
}

export function emptyEventForm(startTime?: string): EventForm {
  const start = startTime ? startTime.slice(0, 16) : `${todayText()}T09:00`
  return {
    title: '',
    startTime: start,
    // 默认一小时时长；靠近午夜时顺延到次日，保证结束时刻严格晚于开始（服务端秒级边界）。
    endTime: shiftMinutes(start, 60),
    allDay: 0,
    visibility: 1,
    location: '',
    description: '',
    attendeeUserIds: [],
    roomId: '',
  }
}

/** 行 → 编辑表单（全天日程的 end 是止日次日 00:00，回退一天给「止日」）。 */
export function eventToForm(record: EventRecord): EventForm {
  const allDay = record.allDay === 1 ? 1 : 0
  const end = record.endTime || ''
  return {
    id: record.id ?? '',
    title: record.title || '',
    startTime: (record.startTime || '').slice(0, 16),
    endTime: allDay && end ? `${shiftDays(end.slice(0, 10), -1)}T00:00` : end.slice(0, 16),
    allDay,
    visibility: record.visibility ?? 1,
    location: record.location || '',
    description: record.description || '',
    attendeeUserIds: (record.attendees || [])
      .map((attendee) => attendee.userId)
      .filter((id): id is EntityId => id !== undefined),
    roomId:
      record.linkedBooking?.status === 1 || record.linkedBooking?.status === 2
        ? (record.linkedBooking.roomId ?? '')
        : '',
  }
}

/**
 * 表单 → 写载荷。
 *
 * <p>全天识别口径必须与服务端一致（ADR 0080 §2）：表单里的 `endTime` 是**止日**，
 * 载荷要送「止日次日 00:00:00」。服务端见 `00:00` 就不再 +1 天，所以：
 * <ul>
 *   <li>送止日 00:00（旧写法）→ 单天全天 `end == start` 直接被 201 拒；</li>
 *   <li>送止日次日 00:00 → 单天=1 天、跨天=真实天数，且来回编辑不会每次缩水一天。</li>
 * </ul>
 */
export function eventPayload(form: EventForm): Record<string, unknown> {
  const allDay = form.allDay === 1
  return {
    title: form.title.trim(),
    startTime: allDay
      ? `${form.startTime.slice(0, 10)}T00:00:00`
      : `${form.startTime}:00`.slice(0, 19),
    endTime: allDay
      ? `${shiftDays(form.endTime.slice(0, 10), 1)}T00:00:00`
      : `${form.endTime}:00`.slice(0, 19),
    allDay: form.allDay,
    visibility: form.visibility,
    location: form.location.trim() || null,
    description: form.description.trim() || null,
    attendeeUserIds: form.attendeeUserIds,
    roomId: form.roomId === '' ? null : form.roomId,
  }
}

/** 表单本地校验（镜像服务端命名 201 与日期跨度/受邀上限/开放时段边界，#524/#510）。 */
export function eventFormError(
  form: EventForm,
  room?: Pick<MeetingRoomRecord, 'openStart' | 'openEnd'> | null,
): string {
  if (!form.title.trim()) return '日程主题不能为空'
  if (!form.startTime) return '请选择开始时间'
  if (!form.endTime) return '请选择结束时间'
  if (form.allDay !== 0 && form.allDay !== 1) return '是否全天不合法'
  if (form.visibility !== 0 && form.visibility !== 1 && form.visibility !== 2) {
    return '日程可见性不合法'
  }
  const startDate = form.startTime.slice(0, 10)
  const endDate = form.endTime.slice(0, 10)
  let startWindow: string
  let endWindow: string
  if (form.allDay === 1) {
    if (endDate < startDate) return '全天日程至少覆盖一天，结束时间需为次日 00:00:00'
    startWindow = `${startDate}T00:00:00`
    endWindow = `${shiftDays(endDate, 1)}T00:00:00`
    if (daysBetweenDates(startDate, endWindow.slice(0, 10)) > MAX_EVENT_SPAN_DAYS) {
      return '单次日程跨度不能超过 366 天'
    }
  } else {
    const start = toSecondTimestamp(form.startTime)
    const end = toSecondTimestamp(form.endTime)
    if (end <= start) return '结束时间必须晚于开始时间'
    startWindow = start
    endWindow = end
    if (daysBetweenDates(startDate, endDate) > MAX_EVENT_SPAN_DAYS) {
      return '单次日程跨度不能超过 366 天'
    }
  }
  const uniqueAttendees = new Set((form.attendeeUserIds || []).map((id) => String(id)))
  if (uniqueAttendees.size > MAX_EVENT_ATTENDEES) return '单次日程受邀人不能超过 50 人'
  if (room && room.openStart && room.openEnd) {
    const openStart = `${startDate}T${normalizeClock(room.openStart)}`
    const openEnd = `${startDate}T${normalizeClock(room.openEnd)}`
    if (startWindow < openStart || endWindow > openEnd) {
      return '预约时段必须落在会议室开放时段内'
    }
  }
  return ''
}

/** 日程表单规则（镜像 `ScheduleEventSaveRequest` 的 @Size、枚举、受邀上限与必填）。 */
export function eventFormRules(): Record<
  | 'title'
  | 'startTime'
  | 'endTime'
  | 'location'
  | 'description'
  | 'attendeeUserIds'
  | 'visibility'
  | 'allDay',
  (RequiredRule | LengthRule | ValidatorRule)[]
> {
  return {
    title: [requiredRule('日程主题不能为空'), lengthRule(1, 100, '日程主题不能超过 100 个字符')],
    startTime: [requiredRule('请选择开始时间')],
    endTime: [requiredRule('请选择结束时间')],
    location: [lengthRule(1, 100, '地点不能超过 100 个字符')],
    description: [lengthRule(1, 1000, '日程说明不能超过 1000 个字符')],
    attendeeUserIds: [listMaxLengthRule(MAX_EVENT_ATTENDEES, '单次日程受邀人不能超过 50 人')],
    visibility: [enumRule([0, 1, 2], '日程可见性不合法')],
    allDay: [enumRule([0, 1], '是否全天不合法')],
  }
}

export interface EventQuery {
  beginDate?: string
  endDate?: string
}

export function myEventsRequest(query: EventQuery = {}): ApiRequestConfig {
  const params: Record<string, string> = {}
  if (query.beginDate) params.beginDate = query.beginDate
  if (query.endDate) params.endDate = query.endDate
  return { method: 'get', url: EVENT_API, params }
}

export function eventGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${EVENT_API}/${encodeURIComponent(String(id))}` }
}

export function eventCreateRequest(form: EventForm, clientRequestId: string): ApiRequestConfig {
  const data: Record<string, unknown> = { ...eventPayload(form) }
  if (form.roomId !== '') data.clientRequestId = clientRequestId
  return { method: 'post', url: EVENT_API, data }
}

export function eventUpdateRequest(form: EventForm, clientRequestId: string): ApiRequestConfig {
  const data: Record<string, unknown> = { ...eventPayload(form), id: form.id }
  if (form.roomId !== '') data.clientRequestId = clientRequestId
  return { method: 'put', url: `${EVENT_API}/update`, data }
}

export function eventCancelRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${EVENT_API}/${encodeURIComponent(String(id))}` }
}

export function eventRespondRequest(id: EntityId, responseStatus: number): ApiRequestConfig {
  return {
    method: 'post',
    url: `${EVENT_API}/${encodeURIComponent(String(id))}/response`,
    data: { responseStatus },
  }
}

/** 会议纪要本地校验：镜像 ScheduleMinutesRequest 的长度与 positive 约束。 */
export function minutesFormError(summary: string, minutesDocId?: EntityId | null): string {
  if ((summary || '').length > MAX_MINUTES_LENGTH) {
    return `会议纪要不能超过 ${MAX_MINUTES_LENGTH} 个字符`
  }
  if (minutesDocId !== undefined && minutesDocId !== null && minutesDocId !== '') {
    const id = Number(minutesDocId)
    if (!Number.isInteger(id) || id <= 0) return '纪要文档 id 不合法'
  }
  return ''
}

export function eventMinutesRequest(
  id: EntityId,
  summary: string,
  minutesDocId?: EntityId | null,
): ApiRequestConfig {
  const data =
    minutesDocId !== undefined && minutesDocId !== null && minutesDocId !== ''
      ? { summary, minutesDocId: Number(minutesDocId) }
      : { summary }
  return { method: 'put', url: `${EVENT_API}/${encodeURIComponent(String(id))}/minutes`, data }
}

export function freeBusyRequest(userId: EntityId, date: string): ApiRequestConfig {
  return { method: 'get', url: FREE_BUSY_API, params: { userId, date } }
}

/**
 * 办事面的启用会议室下拉（#389/#390）：`/admin/schedule/my/rooms`，登录即有。
 * 后台 `/admin/schedule/rooms/enabled` 挂页面授予，办事用户取不到。
 */
export function workRoomOptionsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${MY_BOOKING_API}/rooms` }
}

/** 同事下拉（#390）：日程域自己的只读端点，登录即有。 */
export function colleaguesRequest(): ApiRequestConfig {
  return { method: 'get', url: `${SCHEDULE_API}/my/colleagues` }
}

export function todayScheduleRequest(): ApiRequestConfig {
  return { method: 'get', url: TODAY_SCHEDULE_API }
}

export interface BusySlotRecord {
  eventId?: EntityId
  startTime?: string
  endTime?: string
  allDay?: number
  title?: string | null
}

export interface FreeBusyRecord {
  userId?: EntityId
  displayName?: string
  busy?: BusySlotRecord[]
}

/** 同事下拉的一行（服务端 `ScheduleUserRefVo`）。 */
export interface ScheduleUserRefRecord {
  id?: EntityId
  displayName?: string
  deptId?: EntityId | null
}

export interface TodayScheduleRecord {
  date?: string
  events?: EventRecord[]
  pendingInvites?: EventRecord[]
}

/** 企业微信之外的简单「新提交标识」：与会议室预约同口径。 */
export function newEventKey(): string {
  return newBookingKey()
}
