import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { emptyMessageOf } from '../support/form-rules'
import {
  BOOKING_STATUS_OPTIONS,
  BOOKING_LEDGER_API,
  MEETING_PERMISSIONS,
  MY_BOOKING_API,
  ROOM_API,
  bookingCancelRequest,
  bookingCreateRequest,
  bookingFormError,
  bookingFormRules,
  bookingForceCancelRequest,
  bookingLedgerGetRequest,
  bookingLedgerRequest,
  bookingPayload,
  bookingResubmitRequest,
  bookingStatusOf,
  emptyBookingForm,
  emptyRoomForm,
  isBookingCancelable,
  isBookingForceCancelable,
  isBookingResubmittable,
  myBookingsRequest,
  newBookingKey,
  nowLocal,
  presentBookingRow,
  presentRoomRow,
  roomEnabledRequest,
  roomFormError,
  roomFormRules,
  roomListRequest,
  roomPayload,
  roomRemoveRequest,
  roomSaveRequest,
  roomStatusRequest,
  roomToForm,
  roomUpdateRequest,
  slotTimeText,
  timelineRequest,
  todayText,
} from '@/config/schedule'

/** 固定本地时间：预约可取消/可重提判定都依赖 `nowLocal()`。 */
const NOW = '2026-03-05T10:00'

/** 长度规则走同一个 validator 口径（镜像服务端 @Size，见 ADR 0038）。 */
function messageOf(rule, value) {
  let error
  rule.validator({}, value, (result) => {
    error = result
  })
  return error && error.message
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 2, 5, 10, 0, 0))
})

afterEach(() => {
  vi.useRealTimers()
})

const room = {
  id: 7,
  name: '第一会议室',
  location: '3 层',
  capacity: 12,
  equipment: '投影',
  openStart: '09:00:00',
  openEnd: '18:00:00',
  needApproval: 1,
  status: 1,
  sortOrder: 2,
  remark: '靠窗',
}

const booking = {
  id: 31,
  roomId: 7,
  roomName: '第一会议室',
  applicantUserId: 5,
  applicantName: '张三',
  subject: '季度评审',
  startTime: '2026-03-05T14:00:00',
  endTime: '2026-03-05T15:00:00',
  status: 2,
}

describe('schedule 配置：状态与可见性判定', () => {
  it('covers all five booking statuses with a label and tag type', () => {
    expect(BOOKING_STATUS_OPTIONS.map((option) => option.value)).toEqual([1, 2, -1, -2, -3])
    BOOKING_STATUS_OPTIONS.forEach((option) => {
      expect(option.label).not.toBe('')
      expect(option.tagType).not.toBe('')
    })
  })

  it('maps known statuses and falls back to 未知 for unknown ones', () => {
    expect(bookingStatusOf(1)).toEqual({ label: '审批中', tagType: 'warning' })
    expect(bookingStatusOf(2)).toEqual({ label: '已生效', tagType: 'success' })
    expect(bookingStatusOf(-3)).toEqual({ label: '已取消', tagType: 'info' })
    expect(bookingStatusOf(99)).toEqual({ label: '未知', tagType: 'info' })
    expect(bookingStatusOf(undefined)).toEqual({ label: '未知', tagType: 'info' })
  })

  it('only lets rejected or withdrawn bookings be resubmitted', () => {
    expect(isBookingResubmittable(-1)).toBe(true)
    expect(isBookingResubmittable(-2)).toBe(true)
    expect(isBookingResubmittable(1)).toBe(false)
    expect(isBookingResubmittable(2)).toBe(false)
    expect(isBookingResubmittable(-3)).toBe(false)
  })

  it('cancels only active bookings that have not started', () => {
    expect(nowLocal()).toBe(NOW)
    expect(isBookingCancelable({ status: 2, startTime: '2026-03-05T14:00:00' })).toBe(true)
    expect(isBookingCancelable({ status: 2, startTime: '2026-03-05T09:00:00' })).toBe(false)
    expect(
      isBookingCancelable({ status: 2, startTime: '2026-03-05T14:00:00', finished: true }),
    ).toBe(false)
    expect(isBookingCancelable({ status: 1, startTime: '2026-03-05T14:00:00' })).toBe(false)
    expect(isBookingCancelable({ status: -3, startTime: '2026-03-05T14:00:00' })).toBe(false)
    expect(isBookingCancelable({ status: 2 })).toBe(false)
  })

  it('keeps force cancel on the same window as applicant cancel', () => {
    const started = { status: 2, startTime: '2026-03-05T09:00:00' }
    const upcoming = { status: 2, startTime: '2026-03-05T14:00:00' }
    expect(isBookingForceCancelable(upcoming)).toBe(isBookingCancelable(upcoming))
    expect(isBookingForceCancelable(started)).toBe(false)
    expect(isBookingForceCancelable({ status: 1, startTime: '2026-03-05T14:00:00' })).toBe(false)
  })

  it('exposes today as a local date string', () => {
    expect(todayText()).toBe('2026-03-05')
  })
})

describe('schedule 配置：会议室投影与载荷', () => {
  it('projects status, approval and open window text', () => {
    expect(presentRoomRow(room)).toMatchObject({
      id: 7,
      name: '第一会议室',
      statusLabel: '启用',
      statusTagType: 'success',
      approvalLabel: '需审批',
      openText: '09:00 - 18:00',
    })
    expect(
      presentRoomRow({ id: 8, name: '小间', capacity: 4, needApproval: 0, status: 0 }),
    ).toMatchObject({
      statusLabel: '停用',
      statusTagType: 'info',
      approvalLabel: '免审',
      openText: '全天开放',
    })
  })

  it('round-trips a record into the edit form and back into the payload', () => {
    const form = roomToForm(room)
    expect(form).toEqual({
      id: 7,
      name: '第一会议室',
      location: '3 层',
      capacity: 12,
      equipment: '投影',
      openStart: '09:00',
      openEnd: '18:00',
      needApproval: 1,
      sortOrder: 2,
      remark: '靠窗',
    })
    expect(roomPayload(form)).toEqual({
      name: '第一会议室',
      location: '3 层',
      capacity: 12,
      equipment: '投影',
      openStart: '09:00',
      openEnd: '18:00',
      needApproval: 1,
      sortOrder: 2,
      remark: '靠窗',
    })
  })

  it('turns blank optional fields into null instead of empty strings', () => {
    expect(emptyRoomForm().capacity).toBeNull()
    const form = { ...emptyRoomForm(), name: '  小间  ', capacity: 4 }
    expect(roomPayload(form)).toEqual({
      name: '小间',
      location: null,
      capacity: 4,
      equipment: null,
      openStart: null,
      openEnd: null,
      needApproval: 0,
      sortOrder: 0,
      remark: null,
    })
  })

  it('names the first local validation failure', () => {
    expect(roomFormError(emptyRoomForm())).toBe('会议室名称不能为空')
    expect(roomFormError({ ...emptyRoomForm(), name: '间', capacity: 0 })).toBe(
      '容纳人数必须为正整数',
    )
    expect(roomFormError({ ...emptyRoomForm(), name: '间', capacity: 2.5 })).toBe(
      '容纳人数必须为正整数',
    )
    expect(roomFormError({ ...emptyRoomForm(), name: '间', capacity: 4, openStart: '09:00' })).toBe(
      '开放时段必须成对填写或都留空',
    )
    expect(
      roomFormError({
        ...emptyRoomForm(),
        name: '间',
        capacity: 4,
        openStart: '18:00',
        openEnd: '09:00',
      }),
    ).toBe('开放结束时刻必须晚于开始时刻')
    expect(
      roomFormError({
        ...emptyRoomForm(),
        name: '间',
        capacity: 4,
        openStart: '09:00',
        openEnd: '18:00',
      }),
    ).toBe('')
  })

  it('mirrors server annotations in the room form rules', () => {
    const rules = roomFormRules()
    expect(Object.keys(rules).sort()).toEqual([
      'capacity',
      'equipment',
      'location',
      'name',
      'remark',
    ])
    const nameRequired = rules.name.find((rule) => rule.required)
    expect(emptyMessageOf(nameRequired)).toBe('会议室名称不能为空')
    expect(messageOf(rules.name[1], 'x'.repeat(61))).toBe('会议室名称不能超过 60 个字符')
    expect(messageOf(rules.name[1], 'x'.repeat(60))).toBeUndefined()
    expect(messageOf(rules.location[0], 'x'.repeat(101))).toBe('位置不能超过 100 个字符')
    expect(messageOf(rules.equipment[0], 'x'.repeat(256))).toBe('设备说明不能超过 255 个字符')
    expect(messageOf(rules.remark[0], 'x'.repeat(256))).toBe('备注不能超过 255 个字符')
    expect(messageOf(rules.remark[0], '')).toBeUndefined()
  })

  it('builds room requests with the documented verbs and paths', () => {
    expect(roomListRequest()).toEqual({ method: 'get', url: ROOM_API })
    expect(roomEnabledRequest()).toEqual({ method: 'get', url: `${ROOM_API}/enabled` })
    const form = roomToForm(room)
    expect(roomSaveRequest(form)).toEqual({
      method: 'post',
      url: `${ROOM_API}/save`,
      data: roomPayload(form),
    })
    expect(roomUpdateRequest(form)).toEqual({
      method: 'put',
      url: `${ROOM_API}/update`,
      data: { ...roomPayload(form), id: 7 },
    })
    expect(roomStatusRequest(7, 0)).toEqual({ method: 'post', url: `${ROOM_API}/7/status/0` })
    expect(roomRemoveRequest(7)).toEqual({ method: 'delete', url: `${ROOM_API}/remove/7` })
  })
})

describe('schedule 配置：预约投影、载荷与请求', () => {
  it('projects status, time text and the masked display subject', () => {
    expect(presentBookingRow(booking)).toMatchObject({
      id: 31,
      status: 2,
      statusLabel: '已生效',
      statusTagType: 'success',
      timeText: '2026-03-05 14:00 - 2026-03-05 15:00',
      subjectText: '季度评审',
    })
    expect(
      presentBookingRow({ ...booking, displaySubject: '已占用', subject: '季度评审' }).subjectText,
    ).toBe('已占用')
    expect(presentBookingRow({ ...booking, subject: undefined }).subjectText).toBe('已占用')
  })

  it('slices a LocalDateTime to seconds and appends them when missing', () => {
    const form = {
      roomId: 7,
      subject: '  评审  ',
      startTime: '2026-03-05T14:00',
      endTime: '2026-03-05T15:00',
      remark: '  带上材料  ',
    }
    expect(bookingPayload(form, 'key-1')).toEqual({
      roomId: 7,
      eventId: undefined,
      subject: '评审',
      startTime: '2026-03-05T14:00:00',
      endTime: '2026-03-05T15:00:00',
      remark: '带上材料',
      idempotencyKey: 'key-1',
    })
    expect(
      bookingPayload({ ...form, startTime: '2026-03-05T14:00:30', remark: '' }, 'key-2'),
    ).toMatchObject({ startTime: '2026-03-05T14:00:30', remark: undefined })
  })

  it('names the first local booking validation failure', () => {
    expect(bookingFormError(emptyBookingForm())).toBe('请选择会议室')
    expect(bookingFormError({ ...emptyBookingForm(7) })).toBe('预约主题不能为空')
    const valid = {
      roomId: 7,
      subject: '评审',
      startTime: '2026-03-05T14:00',
      endTime: '2026-03-05T15:00',
      remark: '',
    }
    expect(bookingFormError(valid)).toBe('')
    expect(bookingFormError({ ...valid, endTime: '2026-03-05T14:00' })).toBe(
      '结束时间必须晚于开始时间',
    )
    expect(bookingFormError({ ...valid, endTime: '2026-03-06T09:00' })).toBe(
      '单次预约必须在同一自然日内',
    )
    expect(bookingFormError({ ...valid, startTime: '2026-03-05T09:00' })).toBe(
      '开始时间不能早于当前时间',
    )
  })

  it('mirrors server annotations in the booking form rules', () => {
    const rules = bookingFormRules()
    expect(Object.keys(rules).sort()).toEqual([
      'endTime',
      'remark',
      'roomId',
      'startTime',
      'subject',
    ])
    const subjectRequired = rules.subject.find((rule) => rule.required)
    expect(emptyMessageOf(subjectRequired)).toBe('预约主题不能为空')
    expect(messageOf(rules.subject[1], 'x'.repeat(101))).toBe('预约主题不能超过 100 个字符')
    expect(messageOf(rules.remark[0], 'x'.repeat(256))).toBe('备注不能超过 255 个字符')
  })

  it('issues a fresh idempotency key per attempt', () => {
    const first = newBookingKey()
    const second = newBookingKey()
    expect(first).not.toBe('')
    expect(first).not.toBe(second)
  })

  it('builds booking requests with the documented verbs and paths', () => {
    expect(timelineRequest('2026-03-05')).toEqual({
      method: 'get',
      url: `${MY_BOOKING_API}/timeline`,
      params: { date: '2026-03-05' },
    })
    expect(myBookingsRequest()).toEqual({ method: 'get', url: `${MY_BOOKING_API}/bookings` })
    const form = {
      roomId: 7,
      subject: '评审',
      startTime: '2026-03-05T14:00',
      endTime: '2026-03-05T15:00',
      remark: '',
    }
    const created = bookingCreateRequest(form)
    expect(created.method).toBe('post')
    expect(created.url).toBe(`${MY_BOOKING_API}/bookings`)
    expect(created.data.idempotencyKey).toEqual(expect.any(String))
    expect(bookingResubmitRequest(31, form, 'key-3')).toEqual({
      method: 'post',
      url: `${MY_BOOKING_API}/bookings/resubmit`,
      data: { ...bookingPayload(form, 'key-3'), id: 31 },
    })
    expect(bookingCancelRequest(31)).toEqual({
      method: 'delete',
      url: `${MY_BOOKING_API}/bookings/31`,
    })
    expect(bookingLedgerRequest(2, 20, { status: 2 })).toEqual({
      method: 'get',
      url: `${BOOKING_LEDGER_API}/2/20`,
      params: { status: 2 },
    })
    expect(bookingLedgerGetRequest(31)).toEqual({
      method: 'get',
      url: `${BOOKING_LEDGER_API}/get/31`,
    })
    expect(bookingForceCancelRequest(31, '冲突')).toEqual({
      method: 'post',
      url: `${BOOKING_LEDGER_API}/31/cancel`,
      data: { reason: '冲突' },
    })
  })

  it('renders timeline slot text as HH:mm - HH:mm and keeps the permission points', () => {
    expect(
      slotTimeText({
        id: 1,
        status: 2,
        applicantUserId: 5,
        startTime: '2026-03-05T10:00:00',
        endTime: '2026-03-05T11:00:00',
      }),
    ).toBe('10:00 - 11:00')
    expect(Object.values(MEETING_PERMISSIONS).sort()).toEqual([
      'meeting:booking:cancel',
      'meeting:room:add',
      'meeting:room:edit',
      'meeting:room:remove',
      'meeting:room:status',
    ])
  })
})
