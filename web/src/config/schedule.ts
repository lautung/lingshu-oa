import { lengthRule, requiredRule, type LengthRule, type RequiredRule } from '@/config/form-rules'
import type { ApiRequestConfig, EntityId } from '@/types/domain'

/**
 * 会议室与预约域（#389，ADR 0080）的投影、请求与校验的唯一 owner。
 *
 * 状态、可见性与边界判定都放在这里：页面只渲染，不各自判一套状态文案。
 * 时间一律用 `YYYY-MM-DDTHH:mm` 本地字符串（服务器也按本地时间存）。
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

/** 是否可改时段重提（拒绝/撤回；与后端 `MeetingBookingStatus.isSubmittable` 同档）。 */
export function isBookingResubmittable(status: number | undefined): boolean {
  return status === -1 || status === -2
}

/** 是否可由预约人主动取消（未开始的已生效；开始时间与派生结束一起判）。 */
export function isBookingCancelable(booking: {
  status?: number
  startTime?: string
  finished?: boolean
}): boolean {
  if (booking.status !== 2 || booking.finished) return false
  if (!booking.startTime) return false
  return booking.startTime > nowLocal()
}

/** 是否可强制取消（后台：未开始的已生效；审批中一律不可，ADR 0066/0067）。 */
export function isBookingForceCancelable(booking: {
  status?: number
  startTime?: string
  finished?: boolean
}): boolean {
  return isBookingCancelable(booking)
}

/** 当前本地时间 `YYYY-MM-DDTHH:mm`（与 `<input type="datetime-local">` 的值同形）。 */
export function nowLocal(): string {
  const now = new Date()
  const pad = (value: number): string => String(value).padStart(2, '0')
  return (
    `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}` +
    `T${pad(now.getHours())}:${pad(now.getMinutes())}`
  )
}

/** 今天（`YYYY-MM-DD`）。 */
export function todayText(): string {
  return nowLocal().slice(0, 10)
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
  const hasStart = Boolean(form.openStart)
  const hasEnd = Boolean(form.openEnd)
  if (hasStart !== hasEnd) return '开放时段必须成对填写或都留空'
  if (hasStart && hasEnd && form.openEnd <= form.openStart) return '开放结束时刻必须晚于开始时刻'
  return ''
}

/** 会议室表单规则（镜像 `MeetingRoomSaveRequest` 的 @NotBlank/@NotNull/@Positive/@Size）。 */
export function roomFormRules(): Record<
  'name' | 'capacity' | 'location' | 'equipment' | 'remark',
  (RequiredRule | LengthRule)[]
> {
  return {
    name: [requiredRule('会议室名称不能为空'), lengthRule(1, 60, '会议室名称不能超过 60 个字符')],
    capacity: [requiredRule('容纳人数不能为空')],
    location: [lengthRule(1, 100, '位置不能超过 100 个字符')],
    equipment: [lengthRule(1, 255, '设备说明不能超过 255 个字符')],
    remark: [lengthRule(1, 255, '备注不能超过 255 个字符')],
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
  return { method: 'post', url: `${ROOM_API}/${id}/status/${status}` }
}

export function roomRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${ROOM_API}/remove/${id}` }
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

/** 表单本地校验（镜像服务端命名 201 的部分）。 */
export function bookingFormError(form: BookingSaveForm): string {
  if (!form.roomId) return '请选择会议室'
  if (!form.subject.trim()) return '预约主题不能为空'
  if (!form.startTime || !form.endTime) return '请选择起止时间'
  if (form.endTime <= form.startTime) return '结束时间必须晚于开始时间'
  if (form.startTime.slice(0, 10) !== form.endTime.slice(0, 10)) {
    return '单次预约必须在同一自然日内'
  }
  if (form.startTime < nowLocal()) return '开始时间不能早于当前时间'
  return ''
}

/** 新一轮提交标识：crypto.randomUUID 不可用时退回时间戳 + 随机串。 */
export function newBookingKey(): string {
  const cryptoRef = globalThis.crypto
  if (cryptoRef && typeof cryptoRef.randomUUID === 'function') return cryptoRef.randomUUID()
  return `mtg-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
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
  return { method: 'delete', url: `${MY_BOOKING_API}/bookings/${id}` }
}

export function bookingLedgerRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return { method: 'get', url: `${BOOKING_LEDGER_API}/${page}/${limit}`, params: searchObj }
}

export function bookingLedgerGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${BOOKING_LEDGER_API}/get/${id}` }
}

export function bookingForceCancelRequest(id: EntityId, reason: string): ApiRequestConfig {
  return { method: 'post', url: `${BOOKING_LEDGER_API}/${id}/cancel`, data: { reason } }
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
