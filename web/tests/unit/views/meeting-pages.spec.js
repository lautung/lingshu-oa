import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError } from 'axios'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock, confirmMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), {
    error: vi.fn(),
    success: vi.fn(),
    warning: vi.fn(),
    close: vi.fn(),
  }),
  confirmMock: vi.fn(),
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return {
    ...actual,
    ElMessage: messageMock,
    ElMessageBox: { confirm: confirmMock, close: vi.fn() },
  }
})

import ElementPlus from 'element-plus'
import MeetingRoomPage from '@/views/business/meeting/room/index.vue'
import MeetingBookingLedgerPage from '@/views/business/meeting/booking/index.vue'
import WorkMeetingBookingPage from '@/views/work/meeting-booking/index.vue'
import { hasPermi } from '@/permission'
import { ensureDomApis, installHttp, ok, paged, setupSession } from '../support/harness'

ensureDomApis()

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
  remark: '',
  hasBookings: true,
}

const freeRoom = {
  id: 8,
  name: '洽谈室',
  location: '2 层',
  capacity: 4,
  equipment: null,
  openStart: null,
  openEnd: null,
  needApproval: 0,
  status: 0,
  sortOrder: 1,
  remark: '',
  hasBookings: false,
}

const activeBooking = {
  id: 31,
  roomId: 7,
  roomName: '第一会议室',
  applicantUserId: 5,
  applicantName: '张三',
  deptId: 2,
  deptName: '研发部',
  subject: '季度评审',
  startTime: '2099-03-05T14:00:00',
  endTime: '2099-03-05T15:00:00',
  status: 2,
  finished: false,
  submitTime: '2099-03-01T09:00:00',
  remark: '',
}

const pendingBooking = {
  ...activeBooking,
  id: 32,
  subject: '待审评审',
  status: 1,
}

function responder(config) {
  const url = config.url || ''
  if (url === '/admin/schedule/rooms') return ok([room, freeRoom])
  if (url === '/admin/schedule/my/rooms') return ok([room])
  if (url === '/admin/schedule/rooms/save') return ok(room)
  if (url === '/admin/schedule/rooms/update') return ok(room)
  if (/\/admin\/schedule\/rooms\/\d+\/status\/\d+$/.test(url)) return ok(room)
  if (/\/admin\/schedule\/rooms\/remove\/\d+$/.test(url)) return ok(null)
  if (url === '/admin/schedule/my/timeline') {
    return ok({
      date: config.params?.date || '2099-03-05',
      rooms: [
        {
          roomId: 7,
          roomName: '第一会议室',
          status: 1,
          capacity: 12,
          openStart: '09:00:00',
          openEnd: '18:00:00',
          needApproval: 1,
          slots: [
            {
              id: 31,
              applicantUserId: 5,
              applicantName: '张三',
              startTime: '2099-03-05T14:00:00',
              endTime: '2099-03-05T15:00:00',
              status: 2,
              subject: '已占用',
              mine: true,
            },
          ],
        },
      ],
    })
  }
  if (url === '/admin/schedule/my/bookings' && config.method === 'get') {
    return ok([activeBooking, pendingBooking])
  }
  if (url === '/admin/schedule/my/bookings' && config.method === 'post') {
    return ok({ ...activeBooking, id: 33 })
  }
  if (url === '/admin/schedule/my/bookings/resubmit') return ok(activeBooking)
  if (/\/admin\/schedule\/my\/bookings\/\d+$/.test(url)) return ok(activeBooking)
  if (/\/admin\/schedule\/bookings\/\d+\/\d+$/.test(url)) {
    return paged([activeBooking, pendingBooking])
  }
  if (/\/admin\/schedule\/bookings\/\d+\/cancel$/.test(url)) return ok(activeBooking)
  if (url === '/admin/schedule/bookings/get/31') return ok(activeBooking)
  return ok(null)
}

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

function realOptions(pinia) {
  return {
    global: {
      plugins: [pinia, ElementPlus],
      directives: { hasPermi },
    },
  }
}

/**
 * 这里先装 HTTP 适配器、再在用例里 setupSession()：`configureRequest` 会新建 axios 实例，
 * 适配器必须在那一刻已经打上（顺序反了就静默走真实网络）。
 */
let http
beforeEach(() => {
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  http = installHttp(responder)
})

afterEach(() => http.restore())

describe('MeetingRoomPage', () => {
  it('loads every room and projects status, approval and open window text', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.rows).toEqual([
      expect.objectContaining({
        name: '第一会议室',
        statusLabel: '启用',
        statusTagType: 'success',
        approvalLabel: '需审批',
        openText: '09:00 - 18:00',
      }),
      expect.objectContaining({
        name: '洽谈室',
        statusLabel: '停用',
        statusTagType: 'info',
        approvalLabel: '免审',
        openText: '全天开放',
      }),
    ])
    expect(http.calls.map((call) => call.url)).toContain('/admin/schedule/rooms')
    wrapper.unmount()
  })

  it('opens an empty create form and posts the trimmed payload', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    expect(wrapper.vm.form).toMatchObject({ name: '', capacity: null, needApproval: 0 })

    wrapper.vm.form = {
      ...wrapper.vm.form,
      name: '  第二会议室 ',
      location: ' 5 层 ',
      capacity: 8,
      openStart: '09:00',
      openEnd: '18:00',
      needApproval: 1,
    }
    await flushPromises()
    await wrapper.vm.submit()
    await flushPromises()

    const saved = http.calls.find((call) => call.url === '/admin/schedule/rooms/save')
    expect(saved.method).toBe('post')
    expect(JSON.parse(saved.data)).toEqual({
      name: '第二会议室',
      location: '5 层',
      capacity: 8,
      equipment: null,
      openStart: '09:00',
      openEnd: '18:00',
      needApproval: 1,
      sortOrder: 0,
      remark: null,
    })
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '会议室已保存', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('blocks a locally invalid form before it reaches the server', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = { ...wrapper.vm.form, name: '第二会议室', capacity: 0 }
    await wrapper.vm.submit()
    await flushPromises()

    expect(http.calls.some((call) => call.url === '/admin/schedule/rooms/save')).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '容纳人数必须为正整数', type: 'error' }),
    )
    wrapper.unmount()
  })

  it('prefills the edit form from the row and sends the id on update', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openEdit(wrapper.vm.rows[0])
    await flushPromises()
    expect(wrapper.vm.form).toMatchObject({
      id: 7,
      name: '第一会议室',
      capacity: 12,
      openStart: '09:00',
      openEnd: '18:00',
      needApproval: 1,
    })

    await wrapper.vm.submit()
    await flushPromises()

    const updated = http.calls.find((call) => call.url === '/admin/schedule/rooms/update')
    expect(updated.method).toBe('put')
    expect(JSON.parse(updated.data)).toMatchObject({ id: 7, name: '第一会议室' })
    wrapper.unmount()
  })

  it('toggles the enable flag through the status endpoint', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.toggleStatus(wrapper.vm.rows[0])
    await flushPromises()

    const toggled = http.calls.find((call) => call.url === '/admin/schedule/rooms/7/status/0')
    expect(toggled.method).toBe('post')
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '会议室已停用', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('asks for confirmation before removing and skips the call when declined', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingRoomPage, realOptions(pinia))
    await flushPromises()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.remove(wrapper.vm.rows[1])
    expect(http.calls.some((call) => call.url === '/admin/schedule/rooms/remove/8')).toBe(false)

    await wrapper.vm.remove(wrapper.vm.rows[1])
    await flushPromises()
    expect(http.calls.some((call) => call.url === '/admin/schedule/rooms/remove/8')).toBe(true)
    wrapper.unmount()
  })
})

describe('MeetingBookingLedgerPage', () => {
  it('loads the scoped ledger and keeps 审批中 out of force cancel', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingBookingLedgerPage, realOptions(pinia))
    await flushPromises()

    expect(http.calls.map((call) => call.url)).toContain('/admin/schedule/bookings/1/10')
    expect(wrapper.vm.rows).toEqual([
      expect.objectContaining({ id: 31, statusLabel: '已生效', timeText: expect.any(String) }),
      expect.objectContaining({ id: 32, statusLabel: '审批中' }),
    ])
    expect(wrapper.vm.isBookingForceCancelable(wrapper.vm.rows[0])).toBe(true)
    expect(wrapper.vm.isBookingForceCancelable(wrapper.vm.rows[1])).toBe(false)
    wrapper.unmount()
  })

  it('searches with the non-empty filters and resets them', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingBookingLedgerPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.roomFilter = 7
    wrapper.vm.statusFilter = 2
    wrapper.vm.dateRange = ['2099-03-01', '2099-03-31']
    wrapper.vm.search()
    await flushPromises()

    expect(http.calls.at(-1).params).toEqual({
      roomId: 7,
      status: 2,
      // LocalDateTime 绑定只认 ISO 的 `T` 分隔；空格形态会让 Spring MVC 参数转换失败。
      beginTime: '2099-03-01T00:00:00',
      endTime: '2099-03-31T23:59:59',
    })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.roomFilter).toBe('')
    expect(wrapper.vm.statusFilter).toBe('')
    expect(wrapper.vm.dateRange).toEqual([])
    expect(http.calls.at(-1).params).toEqual({})
    wrapper.unmount()
  })

  it('forces a cancel only after confirmation', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(MeetingBookingLedgerPage, realOptions(pinia))
    await flushPromises()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.forceCancel(wrapper.vm.rows[0])
    expect(http.calls.some((call) => call.url === '/admin/schedule/bookings/31/cancel')).toBe(false)

    await wrapper.vm.forceCancel(wrapper.vm.rows[0])
    await flushPromises()
    const cancelCall = http.calls.find((call) => call.url === '/admin/schedule/bookings/31/cancel')
    expect(cancelCall.method).toBe('post')
    expect(JSON.parse(cancelCall.data)).toEqual({ reason: '管理员强制取消' })
    wrapper.unmount()
  })
})

describe('WorkMeetingBookingPage', () => {
  it('loads the daily timeline, enabled rooms and my bookings', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.roomLines).toEqual([
      expect.objectContaining({
        roomId: 7,
        roomName: '第一会议室',
        slots: [expect.objectContaining({ id: 31, mine: true })],
      }),
    ])
    expect(wrapper.vm.roomOptions).toEqual([expect.objectContaining({ id: 7 })])
    expect(wrapper.vm.myRows).toEqual([
      expect.objectContaining({ id: 31, statusLabel: '已生效' }),
      expect.objectContaining({ id: 32, statusLabel: '审批中' }),
    ])
    const urls = http.calls.map((call) => call.url)
    expect(urls).toContain('/admin/schedule/my/timeline')
    expect(urls).toContain('/admin/schedule/my/bookings')
    expect(urls).toContain('/admin/schedule/my/rooms')
    wrapper.unmount()
  })

  it('creates a booking with a client generated idempotency key', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate(7)
    await flushPromises()
    wrapper.vm.form = {
      ...wrapper.vm.form,
      subject: '  季度评审 ',
      startTime: '2099-03-05T14:00',
      endTime: '2099-03-05T15:00',
      remark: '  带材料 ',
    }
    await flushPromises()
    await wrapper.vm.submit()
    await flushPromises()

    const created = http.calls.find(
      (call) => call.url === '/admin/schedule/my/bookings' && call.method === 'post',
    )
    const payload = JSON.parse(created.data)
    expect(payload).toMatchObject({
      roomId: 7,
      subject: '季度评审',
      startTime: '2099-03-05T14:00:00',
      endTime: '2099-03-05T15:00:00',
      remark: '带材料',
    })
    expect(payload.idempotencyKey).toEqual(expect.any(String))
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '预约已提交', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('rejects a booking outside the selected room open window before posting', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate(7)
    await flushPromises()
    wrapper.vm.form = {
      ...wrapper.vm.form,
      subject: '早会',
      startTime: '2099-03-05T08:00',
      endTime: '2099-03-05T09:00',
    }
    await wrapper.vm.submit()
    await flushPromises()
    expect(
      http.calls.some(
        (call) => call.url === '/admin/schedule/my/bookings' && call.method === 'post',
      ),
    ).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '预约时段必须落在会议室开放时段内', type: 'error' }),
    )
    wrapper.unmount()
  })

  it('rejects a locally invalid booking before it reaches the server', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate(7)
    await flushPromises()
    wrapper.vm.form = {
      ...wrapper.vm.form,
      subject: '季度评审',
      startTime: '2099-03-05T15:00',
      endTime: '2099-03-05T14:00',
    }
    await wrapper.vm.submit()
    await flushPromises()

    expect(
      http.calls.some(
        (call) => call.url === '/admin/schedule/my/bookings' && call.method === 'post',
      ),
    ).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '结束时间必须晚于开始时间', type: 'error' }),
    )
    wrapper.unmount()
  })

  it('resubmits a rejected booking on the same id', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openResubmit({
      ...activeBooking,
      status: -1,
      startTime: '2099-03-05T16:00:00',
      endTime: '2099-03-05T17:00:00',
    })
    await flushPromises()
    expect(wrapper.vm.form).toMatchObject({
      id: 31,
      roomId: 7,
      startTime: '2099-03-05T16:00',
      endTime: '2099-03-05T17:00',
    })

    await wrapper.vm.submit()
    await flushPromises()

    const resubmitted = http.calls.find(
      (call) => call.url === '/admin/schedule/my/bookings/resubmit',
    )
    expect(resubmitted.method).toBe('post')
    expect(JSON.parse(resubmitted.data)).toMatchObject({
      id: 31,
      roomId: 7,
      startTime: '2099-03-05T16:00:00',
    })
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '预约已重提', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('cancels my own booking through the delete endpoint after confirmation', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.cancel(wrapper.vm.myRows[0])
    expect(http.calls.some((call) => call.url === '/admin/schedule/my/bookings/31')).toBe(false)
    expect(wrapper.vm.cancelingId).toBeNull()

    await wrapper.vm.cancel(wrapper.vm.myRows[0])
    await flushPromises()

    const canceled = http.calls.find((call) => call.url === '/admin/schedule/my/bookings/31')
    expect(canceled.method).toBe('delete')
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '预约已撤销', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('locks an in-flight booking cancel and shows the failure once', async () => {
    const gate = deferred()
    let cancelGate = gate
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/bookings/31') return cancelGate.promise
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()
    const row = wrapper.vm.myRows[0]
    const cancelCalls = () =>
      http.calls.filter((call) => call.url === '/admin/schedule/my/bookings/31')

    const first = wrapper.vm.cancel(row)
    await flushPromises()
    expect(cancelCalls()).toHaveLength(1)
    await wrapper.vm.cancel(row)
    expect(cancelCalls()).toHaveLength(1)

    cancelGate.reject(new AxiosError('撤销失败'))
    await first
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '撤销失败', type: 'error' }),
    )
    expect(wrapper.vm.cancelingId).toBeNull()
    wrapper.unmount()
  })

  it('shows a rooms load error with retry instead of treating it as empty', async () => {
    let failing = true
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/rooms' && failing) {
        throw new AxiosError('会议室列表加载失败')
      }
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMeetingBookingPage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.text()).toContain('会议室列表加载失败')
    const error = wrapper
      .findAll('.list-load-error')
      .find((node) => node.text().includes('会议室列表加载失败'))
    expect(error).toBeTruthy()

    failing = false
    await error.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('会议室列表加载失败')
    expect(wrapper.vm.roomOptions).toHaveLength(1)
    wrapper.unmount()
  })
})
