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
import WorkMySchedule from '@/views/work/my-schedule/index.vue'
import { shiftDays, todayText } from '@/config/schedule'
import { ensureDomApis, installHttp, ok, setupSession } from '../support/harness'

ensureDomApis()

const today = todayText()

function event(overrides = {}) {
  return {
    id: 31,
    title: '季度评审',
    organizerUserId: 5,
    organizerName: '张三',
    startTime: `${today}T09:00:00`,
    endTime: `${today}T10:00:00`,
    allDay: 0,
    visibility: 1,
    status: 1,
    attendees: [{ userId: 11, displayName: '李四', responseStatus: 0 }],
    myResponse: null,
    canEdit: true,
    canEditMinutes: true,
    linkedBooking: null,
    ...overrides,
  }
}

function responder(config) {
  const url = config.url || ''
  if (url === '/admin/schedule/my/today') {
    return ok({
      date: today,
      events: [event()],
      pendingInvites: [
        event({
          id: 41,
          title: '外部评审',
          organizerUserId: 6,
          organizerName: '李四',
          canEdit: false,
          canEditMinutes: false,
          myResponse: 0,
        }),
      ],
    })
  }
  if (url === '/admin/schedule/my/events') {
    return ok([
      event(),
      event({ id: 32, title: '受邀周会', myResponse: 1, canEdit: false }),
      event({
        id: 33,
        title: '私有安排',
        visibility: 0,
        linkedBooking: { status: -1, roomName: '第一会议室' },
      }),
    ])
  }
  if (url === '/admin/schedule/my/rooms') {
    return ok([
      { id: 7, name: '第一会议室', location: '3 层', capacity: 12, needApproval: 1, status: 1 },
    ])
  }
  if (url === '/admin/schedule/my/colleagues') {
    return ok([
      { id: 5, displayName: '张三' },
      { id: 11, displayName: '李四' },
    ])
  }
  if (url === '/admin/schedule/my/free-busy') {
    return ok({
      userId: 11,
      displayName: '李四',
      busy: [
        {
          eventId: 51,
          startTime: `${today}T14:00:00`,
          endTime: `${today}T15:00:00`,
          allDay: 0,
          title: null,
        },
      ],
    })
  }
  if (url === '/admin/schedule/my/events/41/response') return ok(event({ id: 41 }))
  if (url === '/admin/schedule/my/events/31' && config.method === 'delete') return ok(null)
  if (url === '/admin/schedule/my/events/31/minutes') return ok(event())
  if (url === '/admin/schedule/my/events' && config.method === 'post') return ok(event())
  if (url === '/admin/schedule/my/events/update') return ok(event())
  return ok(null)
}

function realOptions(pinia) {
  return { global: { plugins: [pinia, ElementPlus] } }
}

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

let http
beforeEach(() => {
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  http = installHttp(responder)
})

afterEach(() => http.restore())

describe('WorkMySchedule', () => {
  it('loads the today invites, the range list and the colleague options', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.pendingInvites).toHaveLength(1)
    expect(wrapper.vm.pendingInvites[0]).toMatchObject({
      id: 41,
      title: '外部评审',
      isPendingInvite: true,
      responseLabel: '待确认',
    })
    expect(wrapper.vm.rows).toHaveLength(3)
    expect(wrapper.vm.rows[0]).toMatchObject({
      title: '季度评审',
      timeText: `${today} 09:00 - 10:00`,
      visibilityText: '仅参与者',
    })
    expect(wrapper.vm.rows[2]).toMatchObject({
      title: '私有安排',
      visibilityText: '私有',
      linkedBookingText: '第一会议室 · 会议室未通过',
    })
    expect(wrapper.vm.colleagueOptions).toEqual([
      { id: 5, label: '张三' },
      { id: 11, label: '李四' },
    ])
    const urls = http.calls.map((call) => call.url)
    expect(urls).toContain('/admin/schedule/my/today')
    expect(urls).toContain('/admin/schedule/my/events')
    expect(urls).toContain('/admin/schedule/my/rooms')
    wrapper.unmount()
  })

  it('narrows the read window when the view mode changes', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.viewMode = 'today'
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ beginDate: today, endDate: today })

    wrapper.vm.viewMode = 'month'
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({
      beginDate: `${today.slice(0, 7)}-01`,
      endDate: expect.any(String),
    })
    wrapper.unmount()
  })

  it('uses the real calendar month end for the month window in leap and common years', async () => {
    vi.useFakeTimers()
    try {
      for (const [instant, beginDate, endDate] of [
        [new Date('2026-02-15T02:00:00Z'), '2026-02-01', '2026-02-28'],
        [new Date('2024-02-15T02:00:00Z'), '2024-02-01', '2024-02-29'],
        [new Date('2026-03-15T02:00:00Z'), '2026-03-01', '2026-03-31'],
      ]) {
        vi.setSystemTime(instant)
        http.restore()
        http = installHttp(responder)
        const { pinia } = setupSession()
        const wrapper = mount(WorkMySchedule, realOptions(pinia))
        await flushPromises()
        wrapper.vm.viewMode = 'month'
        await flushPromises()
        const lastCall = http.calls.at(-1)
        expect(lastCall.url).toBe('/admin/schedule/my/events')
        expect(lastCall.params).toEqual({ beginDate, endDate })
        wrapper.unmount()
      }
    } finally {
      vi.useRealTimers()
    }
  })

  it('loads the colleague free/busy and renders the masked slot', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.busyUserId = 11
    await wrapper.vm.loadBusy()
    await flushPromises()

    const call = http.calls.find((item) => item.url === '/admin/schedule/my/free-busy')
    expect(call.params).toEqual({ userId: 11, date: today })
    expect(wrapper.vm.busy).toMatchObject({ displayName: '李四' })
    expect(wrapper.vm.busySlotText(wrapper.vm.busy.busy[0])).toBe(`${today} 14:00 - 15:00`)
    wrapper.unmount()
  })

  it('clears the free/busy read when the colleague is cleared', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.busyUserId = 11
    await wrapper.vm.loadBusy()
    await flushPromises()
    expect(wrapper.vm.busy).not.toBeNull()

    wrapper.vm.busyUserId = ''
    await wrapper.vm.loadBusy()
    expect(wrapper.vm.busy).toBeNull()
    wrapper.unmount()
  })

  it('treats nullish and zero colleague ids as no selection when loading busy', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    const freeBusyCalls = () =>
      http.calls.filter((call) => call.url === '/admin/schedule/my/free-busy').length
    wrapper.vm.busyUserId = 11
    await wrapper.vm.loadBusy()
    await flushPromises()
    expect(wrapper.vm.busy).not.toBeNull()
    const loadedCalls = freeBusyCalls()

    wrapper.vm.busyUserId = undefined
    await wrapper.vm.loadBusy()
    expect(wrapper.vm.busy).toBeNull()
    expect(freeBusyCalls()).toBe(loadedCalls)

    wrapper.vm.busyUserId = 11
    await wrapper.vm.loadBusy()
    await flushPromises()
    expect(wrapper.vm.busy).not.toBeNull()
    const loadedCallsAgain = freeBusyCalls()
    wrapper.vm.busyUserId = 0
    await wrapper.vm.loadBusy()
    expect(wrapper.vm.busy).toBeNull()
    expect(freeBusyCalls()).toBe(loadedCallsAgain)
    wrapper.unmount()
  })

  it('shows a rooms load error with retry and recovers', async () => {
    let failing = true
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/rooms' && failing) {
        throw new AxiosError('会议室加载失败')
      }
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    expect(wrapper.text()).toContain('会议室加载失败')
    const error = wrapper
      .findAll('.list-load-error')
      .find((node) => node.text().includes('会议室加载失败'))
    expect(error).toBeTruthy()

    failing = false
    await error.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('会议室加载失败')
    expect(wrapper.vm.roomOptions).toHaveLength(1)
    wrapper.unmount()
  })

  it('locks an in-flight invite response, shows the error and then recovers', async () => {
    const gate = deferred()
    let responseGate = gate
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/events/41/response') return responseGate.promise
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()
    const invite = wrapper.vm.pendingInvites[0]
    const responseCalls = () =>
      http.calls.filter((call) => call.url === '/admin/schedule/my/events/41/response')

    const first = wrapper.vm.respond(invite, 1)
    await flushPromises()
    expect(responseCalls()).toHaveLength(1)
    await wrapper.vm.respond(invite, 2)
    expect(responseCalls()).toHaveLength(1)

    gate.reject(new AxiosError('邀请响应失败'))
    await first
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '邀请响应失败', type: 'error' }),
    )

    responseGate = deferred()
    const second = wrapper.vm.respond(invite, 1)
    await flushPromises()
    responseGate.resolve(ok(event({ id: 41 })))
    await second
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '已接受邀请', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('locks an in-flight cancel request and shows the failure', async () => {
    const gate = deferred()
    let cancelGate = gate
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/events/31' && config.method === 'delete') {
        return cancelGate.promise
      }
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()
    const row = wrapper.vm.rows[0]
    const cancelCalls = () =>
      http.calls.filter(
        (call) => call.url === '/admin/schedule/my/events/31' && call.method === 'delete',
      )

    const first = wrapper.vm.cancel(row)
    await flushPromises()
    expect(cancelCalls()).toHaveLength(1)
    await wrapper.vm.cancel(row)
    expect(cancelCalls()).toHaveLength(1)

    cancelGate.reject(new AxiosError('取消日程失败'))
    await first
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '取消日程失败', type: 'error' }),
    )
    wrapper.unmount()
  })

  it('creates an event with the trimmed payload and an all-day window', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = {
      ...wrapper.vm.form,
      title: '  季度评审 ',
      allDay: 1,
      startTime: `${today}T00:00`,
      endTime: `${today}T00:00`,
      visibility: 2,
      location: ' 3 层 ',
      attendeeUserIds: [11],
      roomId: 7,
    }
    await flushPromises()
    await wrapper.vm.submit()
    await flushPromises()

    const created = http.calls.find(
      (call) => call.url === '/admin/schedule/my/events' && call.method === 'post',
    )
    expect(JSON.parse(created.data)).toEqual({
      title: '季度评审',
      startTime: `${today}T00:00:00`,
      // 全天「止日」在载荷里翻成次日 00:00：服务端见 00:00 不再 +1 天，
      // 因此单天全天是 [今天 00:00, 明天 00:00) 而不是零时长。
      endTime: `${shiftDays(today, 1)}T00:00:00`,
      allDay: 1,
      visibility: 2,
      location: '3 层',
      description: null,
      attendeeUserIds: [11],
      roomId: 7,
      clientRequestId: expect.any(String),
    })
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '日程已创建', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('blocks a locally invalid form before it reaches the server', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = { ...wrapper.vm.form, title: '  ' }
    await wrapper.vm.submit()
    await flushPromises()

    expect(
      http.calls.some((call) => call.url === '/admin/schedule/my/events' && call.method === 'post'),
    ).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '日程主题不能为空', type: 'error' }),
    )
    wrapper.unmount()
  })

  it('prefills the edit form from the row and sends the id on update', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openEdit(wrapper.vm.rows[0])
    await flushPromises()
    expect(wrapper.vm.form).toMatchObject({
      id: 31,
      title: '季度评审',
      startTime: `${today}T09:00`,
      attendeeUserIds: [11],
    })

    await wrapper.vm.submit()
    await flushPromises()
    const updated = http.calls.find((call) => call.url === '/admin/schedule/my/events/update')
    expect(updated.method).toBe('put')
    expect(JSON.parse(updated.data)).toMatchObject({ id: 31, title: '季度评审' })
    wrapper.unmount()
  })

  it('cancels my own event and answers an invite', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.cancel(wrapper.vm.rows[0])
    await flushPromises()
    const canceled = http.calls.find(
      (call) => call.url === '/admin/schedule/my/events/31' && call.method === 'delete',
    )
    expect(canceled).toBeDefined()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '日程已取消', type: 'success' }),
    )

    await wrapper.vm.respond(wrapper.vm.pendingInvites[0], 1)
    await flushPromises()
    expect(http.calls.some((call) => call.url === '/admin/schedule/my/events/41/response')).toBe(
      true,
    )
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '已接受邀请', type: 'success' }),
    )
    wrapper.unmount()
  })

  it('saves the minutes for an accepted invitee', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openMinutes(wrapper.vm.rows[0])
    await flushPromises()
    expect(wrapper.vm.minutesVisible).toBe(true)
    wrapper.vm.minutesText = '决议：按期发布'
    await wrapper.vm.submitMinutes()
    await flushPromises()

    const saved = http.calls.find((call) => call.url === '/admin/schedule/my/events/31/minutes')
    expect(saved.method).toBe('put')
    expect(JSON.parse(saved.data)).toEqual({ summary: '决议：按期发布' })
    expect(wrapper.vm.minutesVisible).toBe(false)
    wrapper.unmount()
  })

  it('links minutesDocId to /work/kb?docId=... and persists optional minutesDocId', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openMinutes(wrapper.vm.rows[0])
    await flushPromises()
    wrapper.vm.minutesText = '关联知识库纪要'
    wrapper.vm.minutesDocId = 108
    await wrapper.vm.submitMinutes()
    await flushPromises()

    const saved = http.calls.find((call) => call.url === '/admin/schedule/my/events/31/minutes')
    expect(JSON.parse(saved.data)).toEqual({ summary: '关联知识库纪要', minutesDocId: 108 })
    wrapper.unmount()
  })

  it('asks before cancelling an event and skips the request when declined', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.cancel(wrapper.vm.rows[0])
    expect(confirmMock).toHaveBeenCalledWith(
      expect.stringContaining('取消日程'),
      '取消日程',
      expect.objectContaining({ type: 'warning' }),
    )
    expect(
      http.calls.some(
        (call) => call.url === '/admin/schedule/my/events/31' && call.method === 'delete',
      ),
    ).toBe(false)
    expect(wrapper.vm.cancelingId).toBeNull()
    wrapper.unmount()
  })

  it('asks before answering an invite and locks the confirm plus request in flight', async () => {
    let resolveConfirm
    const confirmGate = new Promise((resolve) => {
      resolveConfirm = resolve
    })
    confirmMock.mockReturnValueOnce(confirmGate)
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()
    const invite = wrapper.vm.pendingInvites[0]
    const responseCalls = () =>
      http.calls.filter((call) => call.url === '/admin/schedule/my/events/41/response')

    const first = wrapper.vm.respond(invite, 1)
    await flushPromises()
    await wrapper.vm.respond(invite, 2)
    expect(confirmMock).toHaveBeenCalledTimes(1)
    expect(responseCalls()).toHaveLength(0)
    resolveConfirm('confirm')
    await first
    await flushPromises()
    expect(responseCalls()).toHaveLength(1)
    expect(JSON.parse(responseCalls()[0].data)).toEqual({ responseStatus: 1 })
    expect(wrapper.vm.respondingId).toBeNull()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.respond(invite, 2)
    expect(responseCalls()).toHaveLength(1)
    expect(wrapper.vm.respondingId).toBeNull()
    wrapper.unmount()
  })

  it('confirms minutes, blocks re-entry in flight, and shows the failure once', async () => {
    const gate = deferred()
    let minutesGate = gate
    http.restore()
    http = installHttp((config) => {
      if (config.url === '/admin/schedule/my/events/31/minutes') return minutesGate.promise
      return responder(config)
    })
    const { pinia } = setupSession()
    const wrapper = mount(WorkMySchedule, realOptions(pinia))
    await flushPromises()
    wrapper.vm.openMinutes(wrapper.vm.rows[0])
    wrapper.vm.minutesText = '决议：延期'
    const minutesCalls = () =>
      http.calls.filter((call) => call.url === '/admin/schedule/my/events/31/minutes')

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.submitMinutes()
    expect(minutesCalls()).toHaveLength(0)
    expect(wrapper.vm.saving).toBe(false)

    const first = wrapper.vm.submitMinutes()
    await flushPromises()
    expect(minutesCalls()).toHaveLength(1)
    await wrapper.vm.submitMinutes()
    expect(confirmMock).toHaveBeenCalledTimes(2)
    expect(minutesCalls()).toHaveLength(1)

    minutesGate.reject(new AxiosError('纪要保存失败'))
    await first
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '纪要保存失败', type: 'error' }),
    )
    expect(wrapper.vm.saving).toBe(false)
    expect(wrapper.vm.minutesVisible).toBe(true)

    minutesGate = deferred()
    const second = wrapper.vm.submitMinutes()
    await flushPromises()
    minutesGate.resolve(ok(event()))
    await second
    await flushPromises()
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '纪要已保存', type: 'success' }),
    )
    expect(wrapper.vm.minutesVisible).toBe(false)
    wrapper.unmount()
  })
})
