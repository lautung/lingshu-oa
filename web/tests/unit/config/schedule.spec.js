import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { emptyMessageOf } from '../support/form-rules'
import {
  BOOKING_STATUS_OPTIONS,
  EVENT_API,
  FREE_BUSY_API,
  MAX_EVENT_ATTENDEES,
  MAX_EVENT_SPAN_DAYS,
  MAX_MINUTES_LENGTH,
  minutesFormError,
  RESPONSE_OPTIONS,
  TODAY_SCHEDULE_API,
  VISIBILITY_OPTIONS,
  emptyEventForm,
  eventCancelRequest,
  eventCreateRequest,
  eventFormError,
  eventFormRules,
  eventGetRequest,
  eventMinutesRequest,
  eventPayload,
  eventRespondRequest,
  eventTimeText,
  eventToForm,
  eventWindow,
  eventUpdateRequest,
  freeBusyRequest,
  linkedBookingText,
  myEventsRequest,
  newEventKey,
  presentEventRow,
  responseOf,
  shiftDays,
  todayScheduleRequest,
  visibilityLabel,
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
  nowLocalSeconds,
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

/** 固定业务时刻：预约可取消/可重提判定都依赖 `nowLocal()`（业务时区 +08:00）。 */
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
  // 固定**瞬间**而不是本地年月日：业务时刻必须与进程时区无关（#409），
  // 2026-03-05T02:00Z = Asia/Shanghai 10:00，在 UTC / Asia/Shanghai / Etc/GMT+12 下同解。
  vi.setSystemTime(new Date('2026-03-05T02:00:00Z'))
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

  it('judges the cancel window against the business clock, not the browser clock', () => {
    // 业务时刻 2026-03-05 10:00（+08:00）。浏览器在 UTC−12 时本地墙钟是 03-04 14:00，
    // 在东京（+09:00）时是 11:00。两种浏览器墙钟都会把「09:00 已开始」的判定搅反
    // （UTC−12 判成未开始，东京判成 12:00 之前都还早）；业务时刻两个方向都给同一个答案。
    const started = { status: 2, startTime: '2026-03-05T09:00:00' }
    const upcoming = { status: 2, startTime: '2026-03-05T14:00:00' }
    expect(isBookingCancelable(started, '2026-03-05T10:00')).toBe(false)
    expect(isBookingCancelable(upcoming, '2026-03-05T10:00')).toBe(true)
    // 反向对照：若按 UTC−12 的本地墙钟（03-04 14:00）判，已开始的预约会被判成可取消。
    expect(isBookingCancelable(started, '2026-03-04T14:00')).toBe(true)
  })

  it('judges cancel and booking windows at the server second precision', () => {
    vi.setSystemTime(new Date('2026-03-05T02:00:30Z'))
    expect(nowLocalSeconds()).toBe('2026-03-05T10:00:30')
    expect(isBookingCancelable({ status: 2, startTime: '2026-03-05T10:00:00' })).toBe(false)
    expect(isBookingCancelable({ status: 2, startTime: '2026-03-05T10:00:31' })).toBe(true)
    expect(
      bookingFormError(
        {
          roomId: 7,
          subject: '评审',
          startTime: '2026-03-05T10:00',
          endTime: '2026-03-05T11:00',
          remark: '',
        },
        '2026-03-05T10:00:30',
      ),
    ).toBe('开始时间不能早于当前时间')
  })

  it('lets a start time slightly in the future through east of +08 as well', () => {
    // 浏览器在东京（+09:00）时本地墙钟是 11:00：按本地墙钟会把 10:30 的合法开始时间
    // 误拦成「不能早于当前时间」（+08 以东方向反了）。业务时刻 10:00 应当放行。
    const form = {
      roomId: 7,
      subject: '评审',
      startTime: '2026-03-05T10:30',
      endTime: '2026-03-05T11:30',
      remark: '',
    }
    expect(bookingFormError(form, '2026-03-05T10:00')).toBe('')
    // 业务时刻更早时同一表单仍然合法（10:30 晚于 09:30），说明判定用的是「现在」而不是固定偏移。
    expect(bookingFormError(form, '2026-03-05T09:30')).toBe('')
    // 反向对照：按东京墙钟（11:00）判，10:30 的合法开始时间会被误拦。
    expect(bookingFormError(form, '2026-03-05T11:00')).toBe('开始时间不能早于当前时间')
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
      'needApproval',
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
    expect(messageOf(rules.needApproval[0], 2)).toBe('是否需要审批不合法')
    expect(messageOf(rules.needApproval[0], 1)).toBeUndefined()
    expect(roomFormError({ ...emptyRoomForm(), name: '间', capacity: 4, needApproval: 2 })).toBe(
      '是否需要审批不合法',
    )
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

  it('aligns booking cross-day, next-midnight and open-window boundaries with the server', () => {
    const valid = {
      roomId: 7,
      subject: '评审',
      startTime: '2026-03-05T22:00',
      endTime: '2026-03-06T00:00',
      remark: '',
    }
    expect(bookingFormError(valid, '2026-03-05T10:00')).toBe('')
    expect(bookingFormError({ ...valid, endTime: '2026-03-06T00:30' }, '2026-03-05T10:00')).toBe(
      '单次预约必须在同一自然日内',
    )
    expect(bookingFormError({ ...valid, endTime: '2026-03-07T00:00' }, '2026-03-05T10:00')).toBe(
      '单次预约必须在同一自然日内',
    )

    const room = { openStart: '09:00:00', openEnd: '18:00:00' }
    const daytime = {
      roomId: 7,
      subject: '评审',
      startTime: '2026-03-05T09:00',
      endTime: '2026-03-05T18:00',
      remark: '',
    }
    expect(bookingFormError(daytime, '2026-03-05T08:00', room)).toBe('')
    expect(
      bookingFormError({ ...daytime, startTime: '2026-03-05T08:59' }, '2026-03-05T08:00', room),
    ).toBe('预约时段必须落在会议室开放时段内')
    expect(
      bookingFormError({ ...daytime, endTime: '2026-03-05T18:01' }, '2026-03-05T08:00', room),
    ).toBe('预约时段必须落在会议室开放时段内')
    expect(
      bookingFormError(daytime, '2026-03-05T08:00', { openStart: '09:00', openEnd: '18:00' }),
    ).toBe('')
    expect(bookingFormError(daytime, '2026-03-05T08:00', null)).toBe('')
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

describe('schedule 配置：日程投影与载荷', () => {
  const event = {
    id: 31,
    title: '季度评审',
    organizerUserId: 5,
    organizerName: '张三',
    startTime: `${NOW.slice(0, 10)}T09:00:00`,
    endTime: `${NOW.slice(0, 10)}T10:00:00`,
    allDay: 0,
    visibility: 1,
    status: 1,
    myResponse: 0,
    attendees: [{ userId: 11, displayName: '李四', responseStatus: 0 }],
    linkedBooking: null,
  }

  it('exposes the three visibility and response levels', () => {
    expect(VISIBILITY_OPTIONS.map((option) => option.value)).toEqual([0, 1, 2])
    expect(RESPONSE_OPTIONS.map((option) => option.value)).toEqual([0, 1, 2])
    expect(visibilityLabel(0)).toBe('私有')
    expect(visibilityLabel(2)).toBe('全员公开')
    expect(visibilityLabel(undefined)).toBe('仅参与者')
    expect(visibilityLabel(9)).toBe('仅参与者')
    expect(responseOf(1)).toEqual({ label: '已接受', tagType: 'success' })
    expect(responseOf(undefined)).toEqual({ label: '待确认', tagType: 'info' })
  })

  it('renders the timed, all-day and cross-day time text', () => {
    expect(eventTimeText(`${NOW.slice(0, 10)}T09:00:00`, `${NOW.slice(0, 10)}T10:00:00`, 0)).toBe(
      `${NOW.slice(0, 10)} 09:00 - 10:00`,
    )
    expect(eventTimeText('2026-03-05T23:00:00', '2026-03-06T01:00:00', 0)).toBe(
      '2026-03-05 23:00 - 2026-03-06 01:00',
    )
    expect(eventTimeText('2026-03-05T23:00:00', '2026-03-06T00:00:00', 0)).toBe(
      '2026-03-05 23:00 - 2026-03-06 00:00',
    )
    expect(eventTimeText('2026-03-05T00:00:00', '2026-03-06T00:00:00', 1)).toBe('2026-03-05 全天')
    expect(eventTimeText('2026-03-05T00:00:00', '2026-03-08T00:00:00', 1)).toBe(
      '2026-03-05 至 2026-03-07 全天',
    )
    expect(eventTimeText(undefined, undefined, 0)).toBe('—')
  })

  it('derives the month window from the real calendar month including leap years', () => {
    expect(eventWindow('month', '2026-02-15')).toEqual({
      beginDate: '2026-02-01',
      endDate: '2026-02-28',
    })
    expect(eventWindow('month', '2024-02-15')).toEqual({
      beginDate: '2024-02-01',
      endDate: '2024-02-29',
    })
    expect(eventWindow('month', '2026-03-05')).toEqual({
      beginDate: '2026-03-01',
      endDate: '2026-03-31',
    })
    expect(eventWindow('month', '2026-12-31')).toEqual({
      beginDate: '2026-12-01',
      endDate: '2026-12-31',
    })
    expect(eventWindow('today', '2026-03-05')).toEqual({
      beginDate: '2026-03-05',
      endDate: '2026-03-05',
    })
    expect(eventWindow('week', '2026-03-05')).toEqual({
      beginDate: '2026-03-05',
      endDate: '2026-03-11',
    })
  })

  it('keeps the default event end after the start even near midnight', () => {
    expect(emptyEventForm('2026-03-05T09:00')).toMatchObject({
      startTime: '2026-03-05T09:00',
      endTime: '2026-03-05T10:00',
    })
    const late = emptyEventForm('2026-03-05T23:30')
    expect(late).toMatchObject({
      startTime: '2026-03-05T23:30',
      endTime: '2026-03-06T00:30',
    })
    expect(eventFormError({ ...late, title: '夜间评审' })).toBe('')
  })

  it('shifts pure date strings without timezone drift', () => {
    expect(shiftDays('2026-03-01', -1)).toBe('2026-02-28')
    expect(shiftDays('2026-12-31', 1)).toBe('2027-01-01')
    expect(shiftDays('2026-03-05', 6)).toBe('2026-03-11')
  })

  it('projects the linked booking into the five status texts', () => {
    expect(linkedBookingText(null)).toBe('')
    expect(linkedBookingText(undefined)).toBe('')
    expect(linkedBookingText({ status: 1, roomName: '甲' })).toBe('甲 · 审批中')
    expect(linkedBookingText({ status: 2, roomName: '甲' })).toBe('甲 · 已占用')
    expect(linkedBookingText({ status: -1, roomName: '甲' })).toBe('甲 · 会议室未通过')
    expect(linkedBookingText({ status: -2, roomName: '甲' })).toBe('甲 · 会议室已撤回')
    expect(linkedBookingText({ status: -3, roomName: '甲' })).toBe('甲 · 会议室已释放')
    expect(linkedBookingText({ status: -3 })).toBe('会议室 · 会议室已释放')
  })

  it('projects an event row with pending-invite and response tags', () => {
    expect(presentEventRow(event)).toMatchObject({
      id: 31,
      title: '季度评审',
      visibilityText: '仅参与者',
      responseLabel: '待确认',
      responseTagType: 'info',
      isPendingInvite: true,
      linkedBookingText: '',
    })
    expect(
      presentEventRow({ ...event, myResponse: 1, linkedBooking: { status: 2, roomName: '甲' } }),
    ).toMatchObject({
      responseLabel: '已接受',
      responseTagType: 'success',
      isPendingInvite: false,
      linkedBookingText: '甲 · 已占用',
    })
    expect(presentEventRow({ ...event, title: undefined }).title).toBe('（无主题）')
  })

  it('round-trips an all-day event into the form and back', () => {
    const allDay = {
      ...event,
      allDay: 1,
      startTime: '2026-03-05T00:00:00',
      endTime: '2026-03-08T00:00:00',
      linkedBooking: { id: 9, roomId: 7, roomName: '甲', status: 2 },
    }
    const form = eventToForm(allDay)
    expect(form).toMatchObject({
      id: 31,
      title: '季度评审',
      startTime: '2026-03-05T00:00',
      endTime: '2026-03-07T00:00',
      allDay: 1,
      visibility: 1,
      attendeeUserIds: [11],
      roomId: 7,
    })
    // 全天载荷送「止日次日 00:00:00」：服务端见 00:00 不再 +1 天，这样 03-05~03-07
    // 三天往返不缩水，单天全天也不会退化成零时长。
    expect(eventPayload(form)).toMatchObject({
      title: '季度评审',
      startTime: '2026-03-05T00:00:00',
      endTime: '2026-03-08T00:00:00',
      allDay: 1,
      roomId: 7,
    })
  })

  it('keeps a rejected linked booking out of the edit form room select', () => {
    const form = eventToForm({
      ...event,
      linkedBooking: { id: 9, roomId: 7, roomName: '甲', status: -1 },
    })
    expect(form.roomId).toBe('')
  })

  it('turns blank optional fields into null and keeps an empty attendee list', () => {
    const form = { ...emptyEventForm('2026-03-05T09:00'), title: '评审', attendeeUserIds: [] }
    expect(eventPayload(form)).toEqual({
      title: '评审',
      startTime: '2026-03-05T09:00:00',
      endTime: '2026-03-05T10:00:00',
      allDay: 0,
      visibility: 1,
      location: null,
      description: null,
      attendeeUserIds: [],
      roomId: null,
    })
  })

  it('names the first local validation failure', () => {
    expect(eventFormError(emptyEventForm())).toBe('日程主题不能为空')
    const valid = {
      ...emptyEventForm('2026-03-05T09:00'),
      title: '评审',
    }
    expect(eventFormError(valid)).toBe('')
    expect(eventFormError({ ...valid, endTime: '2026-03-05T09:00' })).toBe(
      '结束时间必须晚于开始时间',
    )
    expect(eventFormError({ ...valid, endTime: '' })).toBe('请选择结束时间')
    expect(
      eventFormError({
        ...valid,
        allDay: 1,
        startTime: '2026-03-05T00:00',
        endTime: '2026-03-04T00:00',
      }),
    ).toBe('全天日程至少覆盖一天，结束时间需为次日 00:00:00')
  })

  it('enforces the server event span, attendee cap, enum and open-window boundaries', () => {
    const valid = { ...emptyEventForm('2026-01-01T09:00'), title: '评审' }
    expect(MAX_EVENT_SPAN_DAYS).toBe(366)
    expect(MAX_EVENT_ATTENDEES).toBe(50)
    expect(
      eventFormError({
        ...valid,
        startTime: '2026-01-01T09:00',
        endTime: '2027-01-02T09:00',
      }),
    ).toBe('')
    expect(
      eventFormError({
        ...valid,
        startTime: '2026-01-01T09:00',
        endTime: '2027-01-03T09:00',
      }),
    ).toBe('单次日程跨度不能超过 366 天')

    const allDay = {
      ...valid,
      allDay: 1,
      startTime: '2026-01-01T00:00',
      endTime: '2027-01-01T00:00',
    }
    expect(eventFormError(allDay)).toBe('')
    expect(eventFormError({ ...allDay, endTime: '2027-01-02T00:00' })).toBe(
      '单次日程跨度不能超过 366 天',
    )

    expect(
      eventFormError({
        ...valid,
        attendeeUserIds: Array.from({ length: 51 }, (_, index) => index + 1),
      }),
    ).toBe('单次日程受邀人不能超过 50 人')
    expect(
      eventFormError({
        ...valid,
        attendeeUserIds: Array.from({ length: 50 }, (_, index) => index + 1),
      }),
    ).toBe('')
    expect(eventFormError({ ...valid, visibility: 3 })).toBe('日程可见性不合法')
    expect(eventFormError({ ...valid, allDay: 2 })).toBe('是否全天不合法')

    const room = { openStart: '09:00:00', openEnd: '18:00:00' }
    expect(eventFormError({ ...valid, title: '评审' }, room)).toBe('')
    expect(
      eventFormError(
        {
          ...valid,
          title: '评审',
          startTime: '2026-01-01T08:00',
          endTime: '2026-01-01T09:00',
        },
        room,
      ),
    ).toBe('预约时段必须落在会议室开放时段内')
  })

  it('mirrors the server minutes summary limit and doc id constraint', () => {
    expect(MAX_MINUTES_LENGTH).toBe(2000)
    expect(minutesFormError('x'.repeat(2000))).toBe('')
    expect(minutesFormError('x'.repeat(2001))).toBe('会议纪要不能超过 2000 个字符')
    expect(minutesFormError('', 0)).toBe('纪要文档 id 不合法')
    expect(minutesFormError('纪要', 12)).toBe('')
  })

  it('mirrors the server size, enum and attendee limits in the event form rules', () => {
    const rules = eventFormRules()
    expect(Object.keys(rules).sort()).toEqual([
      'allDay',
      'attendeeUserIds',
      'description',
      'endTime',
      'location',
      'startTime',
      'title',
      'visibility',
    ])
    expect(messageOf(rules.title[1], 'x'.repeat(101))).toBe('日程主题不能超过 100 个字符')
    expect(messageOf(rules.location[0], 'x'.repeat(101))).toBe('地点不能超过 100 个字符')
    expect(messageOf(rules.description[0], 'x'.repeat(1001))).toBe('日程说明不能超过 1000 个字符')
    expect(messageOf(rules.visibility[0], 3)).toBe('日程可见性不合法')
    expect(messageOf(rules.allDay[0], 2)).toBe('是否全天不合法')
    expect(
      messageOf(
        rules.attendeeUserIds[0],
        Array.from({ length: 51 }, (_, index) => index + 1),
      ),
    ).toBe('单次日程受邀人不能超过 50 人')
    expect(
      messageOf(
        rules.attendeeUserIds[0],
        Array.from({ length: 50 }, (_, index) => index + 1),
      ),
    ).toBeUndefined()
  })

  it('builds the event requests with the documented paths', () => {
    expect(myEventsRequest({ beginDate: '2026-03-05', endDate: '2026-03-11' })).toEqual({
      method: 'get',
      url: EVENT_API,
      params: { beginDate: '2026-03-05', endDate: '2026-03-11' },
    })
    expect(myEventsRequest()).toEqual({ method: 'get', url: EVENT_API, params: {} })
    expect(eventGetRequest(31)).toEqual({ method: 'get', url: `${EVENT_API}/31` })
    expect(eventCancelRequest(31)).toEqual({ method: 'delete', url: `${EVENT_API}/31` })
    expect(eventRespondRequest(31, 1)).toEqual({
      method: 'post',
      url: `${EVENT_API}/31/response`,
      data: { responseStatus: 1 },
    })
    expect(eventMinutesRequest(31, '决议')).toEqual({
      method: 'put',
      url: `${EVENT_API}/31/minutes`,
      data: { summary: '决议' },
    })
    expect(freeBusyRequest(11, '2026-03-05')).toEqual({
      method: 'get',
      url: FREE_BUSY_API,
      params: { userId: 11, date: '2026-03-05' },
    })
    expect(todayScheduleRequest()).toEqual({ method: 'get', url: TODAY_SCHEDULE_API })
  })

  it('only sends the client request id when a room is picked', () => {
    const form = { ...emptyEventForm('2026-03-05T09:00'), title: '评审' }
    const withoutRoom = eventCreateRequest(form, 'key-1')
    expect(withoutRoom.data.clientRequestId).toBeUndefined()
    const withRoom = eventCreateRequest({ ...form, roomId: 7 }, 'key-1')
    expect(withRoom.data.clientRequestId).toBe('key-1')
    expect(withRoom.data.roomId).toBe(7)
    const updated = eventUpdateRequest({ ...form, id: 31, roomId: 7 }, 'key-2')
    expect(updated.method).toBe('put')
    expect(updated.url).toBe(`${EVENT_API}/update`)
    expect(updated.data).toMatchObject({ id: 31, clientRequestId: 'key-2' })
  })

  it('issues a fresh event submission key', () => {
    expect(newEventKey()).not.toBe('')
    expect(newEventKey()).not.toBe(newEventKey())
  })

  it('encodes 会议室、预约与日程 path params', () => {
    expect(roomStatusRequest('7/1', 0).url).toBe(`${ROOM_API}/7%2F1/status/0`)
    expect(roomRemoveRequest('7 1').url).toBe(`${ROOM_API}/remove/7%201`)
    expect(bookingLedgerGetRequest('31/2').url).toBe(`${BOOKING_LEDGER_API}/get/31%2F2`)
    expect(eventGetRequest('31?2').url).toBe(`${EVENT_API}/31%3F2`)
  })
})
