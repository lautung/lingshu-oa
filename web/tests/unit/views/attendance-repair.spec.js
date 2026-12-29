import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), {
    error: vi.fn(),
    success: vi.fn(),
    warning: vi.fn(),
    close: vi.fn(),
  }),
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return { ...actual, ElMessage: messageMock }
})

const attendanceApi = vi.hoisted(() => ({
  fetchRepairUsers: vi.fn(),
  fetchRepairDay: vi.fn(),
  saveAttendanceRepair: vi.fn(),
}))

vi.mock('@/api/attendance', () => attendanceApi)

import {
  ensureDomApis,
  installHttp,
  mountOptions,
  ok,
  paged,
  setupSession,
} from '../support/harness'
import { businessDayText, businessToday } from '../../helpers/business-date'
import AttendanceRepairPage from '@/views/business/attendance/repair/index.vue'

ensureDomApis()

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

const users = [
  { id: 11, username: 't281-alice', name: '甲', deptId: 1, deptName: '研发部' },
  { id: 12, username: 't281-bob', name: '乙', deptId: 1, deptName: '研发部' },
]

const day = {
  date: '2026-03-09',
  weekday: 1,
  dayType: 1,
  workday: true,
  hasGroup: true,
  status: 1,
  clockInTime: '09:00:00',
  clockOutTime: '18:05:00',
}

const punch = {
  id: 9,
  userId: 11,
  username: 't281-alice',
  name: '甲',
  deptId: 1,
  deptName: '研发部',
  punchDate: '2026-03-09',
  slot: 1,
  punchTime: '2026-03-09 09:00:00',
  source: 1,
  operatorName: '',
}

let pinia
let http
beforeEach(() => {
  vi.clearAllMocks()
  messageMock.mockReset()
  messageMock.success.mockReset()
  messageMock.warning.mockReset()
  attendanceApi.fetchRepairUsers.mockResolvedValue(ok(users))
  attendanceApi.fetchRepairDay.mockResolvedValue(ok(day))
  attendanceApi.saveAttendanceRepair.mockResolvedValue(ok({ ...day, clockOutTime: '18:30:00' }))
  http = installHttp((config) => {
    if (config.url === '/admin/attendance/repair/1/10') return paged([punch])
    return ok(null)
  })
  ;({ pinia } = setupSession({ permissions: ['attendance:record:repair'] }))
})

afterEach(() => {
  http.restore()
  vi.clearAllMocks()
})

describe('补卡处理页', () => {
  it('loads scoped members and the paged punch list on mount', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    expect(attendanceApi.fetchRepairUsers).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('补卡处理')
    expect(wrapper.vm.users).toHaveLength(2)
    expect(wrapper.vm.users[0].label).toBe('研发部 / 甲（t281-alice）')
    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.rows[0].slotLabel).toBe('上班卡')
  })

  it('queries the day, pre-fills both slots and saves a repair', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()

    expect(attendanceApi.fetchRepairDay).toHaveBeenCalledWith(11, '2026-03-09')
    expect(wrapper.vm.clockIn).toBe('09:00:00')
    expect(wrapper.vm.clockOut).toBe('18:05:00')
    expect(wrapper.vm.dayView.statusLabel).toBe('正常')

    await wrapper.vm.save()
    await flushPromises()

    expect(attendanceApi.saveAttendanceRepair).toHaveBeenCalledWith({
      userId: 11,
      repairDate: '2026-03-09',
      clockInTime: '09:00:00',
      clockOutTime: '18:05:00',
    })
    expect(messageMock.success).toHaveBeenCalledWith('补卡成功')
    expect(wrapper.vm.clockOut).toBe('18:30:00')
  })

  it('warns instead of saving when both slots are empty', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    wrapper.vm.clockIn = ''
    wrapper.vm.clockOut = ''
    await wrapper.vm.save()

    expect(messageMock.warning).toHaveBeenCalledWith('至少补一个槽位')
    expect(attendanceApi.saveAttendanceRepair).not.toHaveBeenCalled()
  })

  it('warns instead of silently ignoring a blocked save without a member or date', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()
    wrapper.vm.clockIn = '09:00:00'
    wrapper.vm.clockOut = '18:00:00'

    await wrapper.vm.save()

    expect(attendanceApi.saveAttendanceRepair).not.toHaveBeenCalled()
    expect(messageMock.warning).toHaveBeenCalledWith(
      '当前无法保存，请确认已选择成员和日期并等待上一次保存完成',
    )
  })

  it('removes the save button without attendance:record:repair', async () => {
    ;({ pinia } = setupSession({ permissions: [] }))
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()
    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()

    expect(wrapper.find('.repair-save').exists()).toBe(false)
  })

  it('clears the loaded day and slots when the member or date changes', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()
    expect(wrapper.vm.clockIn).toBe('09:00:00')
    expect(wrapper.vm.clockOut).toBe('18:05:00')
    expect(wrapper.vm.dayView).not.toBeNull()

    wrapper.vm.selectedUserId = 12
    await flushPromises()
    expect(wrapper.vm.dayRecord).toBeNull()
    expect(wrapper.vm.dayView).toBeNull()
    expect(wrapper.vm.clockIn).toBe('')
    expect(wrapper.vm.clockOut).toBe('')

    attendanceApi.fetchRepairDay.mockResolvedValueOnce(
      ok({ ...day, clockInTime: '08:00:00', clockOutTime: '17:00:00' }),
    )
    await wrapper.vm.loadDay()
    await flushPromises()
    expect(wrapper.vm.clockIn).toBe('08:00:00')

    wrapper.vm.repairDate = '2026-03-10'
    await flushPromises()
    expect(wrapper.vm.dayRecord).toBeNull()
    expect(wrapper.vm.dayView).toBeNull()
    expect(wrapper.vm.clockIn).toBe('')
    expect(wrapper.vm.clockOut).toBe('')
  })

  it('ignores a late day response after switching to another member', async () => {
    const slow = deferred()
    attendanceApi.fetchRepairDay.mockReturnValueOnce(slow.promise)
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    const pending = wrapper.vm.loadDay()
    expect(wrapper.vm.loadingDay).toBe(true)
    expect(attendanceApi.fetchRepairDay).toHaveBeenCalledWith(11, '2026-03-09')

    wrapper.vm.selectedUserId = 12
    await flushPromises()
    expect(wrapper.vm.loadingDay).toBe(false)

    slow.resolve(ok(day))
    await pending
    await flushPromises()

    expect(wrapper.vm.dayRecord).toBeNull()
    expect(wrapper.vm.dayView).toBeNull()
    expect(wrapper.vm.clockIn).toBe('')
    expect(wrapper.vm.clockOut).toBe('')
  })

  it('keeps the latest day response when an older request resolves late', async () => {
    const older = deferred()
    const latest = deferred()
    attendanceApi.fetchRepairDay
      .mockReturnValueOnce(older.promise)
      .mockReturnValueOnce(latest.promise)
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    const olderLoad = wrapper.vm.loadDay()
    wrapper.vm.selectedUserId = 12
    const latestLoad = wrapper.vm.loadDay()

    latest.resolve(
      ok({ ...day, date: '2026-03-09', clockInTime: '08:00:00', clockOutTime: '17:00:00' }),
    )
    await latestLoad
    await flushPromises()
    expect(wrapper.vm.clockIn).toBe('08:00:00')
    expect(wrapper.vm.clockOut).toBe('17:00:00')

    older.resolve(ok(day))
    await olderLoad
    await flushPromises()

    expect(wrapper.vm.clockIn).toBe('08:00:00')
    expect(wrapper.vm.clockOut).toBe('17:00:00')
    expect(wrapper.vm.dayView.date).toBe('2026-03-09')
  })

  it('refuses to save after the member or date changed until day data is reloaded', async () => {
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()

    wrapper.vm.selectedUserId = 12
    wrapper.vm.clockIn = '09:30:00'
    wrapper.vm.clockOut = '19:30:00'
    await wrapper.vm.save()
    expect(attendanceApi.saveAttendanceRepair).not.toHaveBeenCalled()
    expect(messageMock.warning).toHaveBeenCalledWith('当日数据已变化，请重新查询后再保存')

    await wrapper.vm.loadDay()
    await flushPromises()
    wrapper.vm.repairDate = '2026-03-10'
    wrapper.vm.clockOut = '19:45:00'
    await wrapper.vm.save()
    expect(attendanceApi.saveAttendanceRepair).not.toHaveBeenCalled()

    attendanceApi.fetchRepairDay.mockResolvedValueOnce(
      ok({ ...day, clockInTime: '08:10:00', clockOutTime: '17:20:00' }),
    )
    await wrapper.vm.loadDay()
    await flushPromises()
    await wrapper.vm.save()
    expect(attendanceApi.saveAttendanceRepair).toHaveBeenCalledWith({
      userId: 12,
      repairDate: '2026-03-10',
      clockInTime: '08:10:00',
      clockOutTime: '17:20:00',
    })
  })

  it('does not apply a late save response to a newly selected member', async () => {
    const saveFlight = deferred()
    const nextSaveFlight = deferred()
    attendanceApi.saveAttendanceRepair
      .mockReturnValueOnce(saveFlight.promise)
      .mockReturnValueOnce(nextSaveFlight.promise)
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()

    const saving = wrapper.vm.save()
    wrapper.vm.selectedUserId = 12
    await flushPromises()
    expect(wrapper.vm.saving).toBe(false)

    attendanceApi.fetchRepairDay.mockResolvedValueOnce(
      ok({ ...day, clockInTime: '08:00:00', clockOutTime: '17:00:00' }),
    )
    await wrapper.vm.loadDay()
    await flushPromises()
    expect(wrapper.vm.clockIn).toBe('08:00:00')
    expect(wrapper.vm.clockOut).toBe('17:00:00')

    wrapper.vm.clockOut = '17:30:00'
    const nextSaving = wrapper.vm.save()
    expect(attendanceApi.saveAttendanceRepair).toHaveBeenLastCalledWith({
      userId: 12,
      repairDate: '2026-03-09',
      clockInTime: '08:00:00',
      clockOutTime: '17:30:00',
    })

    saveFlight.resolve(ok({ ...day, clockOutTime: '18:30:00' }))
    await saving
    await flushPromises()
    expect(wrapper.vm.clockIn).toBe('08:00:00')
    expect(wrapper.vm.clockOut).toBe('17:30:00')

    nextSaveFlight.resolve(ok({ ...day, clockOutTime: '17:30:00' }))
    await nextSaving
    await flushPromises()
    expect(wrapper.vm.clockOut).toBe('17:30:00')
  })

  it('clears the day and slots when day loading fails', async () => {
    attendanceApi.fetchRepairDay.mockRejectedValueOnce(new Error('day failed'))
    const wrapper = mount(AttendanceRepairPage, mountOptions(pinia))
    await flushPromises()

    wrapper.vm.selectedUserId = 11
    wrapper.vm.repairDate = '2026-03-09'
    await wrapper.vm.loadDay()
    await flushPromises()

    expect(wrapper.vm.dayRecord).toBeNull()
    expect(wrapper.vm.dayView).toBeNull()
    expect(wrapper.vm.clockIn).toBe('')
    expect(wrapper.vm.clockOut).toBe('')
    expect(wrapper.vm.loadingDay).toBe(false)
  })

  it('renders a date boundary hint and disables future dates on the repair date picker', async () => {
    const baseOptions = mountOptions(pinia)
    const wrapper = mount(AttendanceRepairPage, {
      ...baseOptions,
      global: {
        ...baseOptions.global,
        stubs: {
          ...baseOptions.global.stubs,
          'el-form': { template: '<form><slot /></form>' },
          'el-form-item': { template: '<div><slot /></div>' },
          'el-date-picker': {
            props: ['modelValue', 'disabledDate', 'type'],
            template: '<div class="el-date-picker-stub" />',
          },
        },
      },
    })
    await flushPromises()

    expect(wrapper.find('.repair-date-hint').text()).toContain('仅支持补当日及之前日期')

    const picker = wrapper.findAllComponents('.el-date-picker-stub')[0]
    const disabledDate = picker.props('disabledDate')
    expect(typeof disabledDate).toBe('function')

    const [ty, tm, td] = businessToday().split('-').map(Number)
    const [ny, nm, nd] = businessDayText(1).split('-').map(Number)
    expect(disabledDate(new Date(ty, tm - 1, td))).toBe(false)
    expect(disabledDate(new Date(ny, nm - 1, nd))).toBe(true)
  })
})
