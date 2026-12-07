import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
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

const hrApi = vi.hoisted(() => ({
  fetchEmployees: vi.fn(),
  getEmployee: vi.fn(),
  fetchEmployeeStats: vi.fn(),
  fetchBindableAccounts: vi.fn(),
  fetchEmployeeDepts: vi.fn(),
  fetchEmployeePosts: vi.fn(),
  fetchLeaderOptions: vi.fn(),
  saveOrUpdateEmployee: vi.fn(),
  removeEmployee: vi.fn(),
  rehireEmployee: vi.fn(),
}))

vi.mock('@/api/hr', () => hrApi)

import ElementPlus from 'element-plus'
import HrEmployeePage from '@/views/business/hr/employee/index.vue'
import { hasPermi } from '@/permission'
import { ensureDomApis, installHttp, ok, paged, setupSession } from '../support/harness'

ensureDomApis()

const employee = {
  id: 5,
  employeeNo: 'EMP0005',
  userId: 11,
  username: 'zhang',
  name: '张三',
  phone: '13800000005',
  deptId: 11,
  deptName: '研发部',
  postId: 301,
  postName: '工程师',
  leaderId: 9,
  leaderName: '李四',
  hireDate: '2026-01-01',
  status: 1,
  gender: 1,
  idCard: '110101199003071234',
}

const resignedEmployee = {
  id: 6,
  employeeNo: 'EMP0006',
  name: '王五',
  phone: '13800000006',
  deptId: 11,
  deptName: '研发部',
  postId: 301,
  postName: '工程师',
  hireDate: '2020-01-01',
  status: 0,
  gender: 0,
}

const stats = { onboard: 8, pendingOnboard: 2, contractExpiring: 0 }

function responder(config) {
  const url = config.url || ''
  if (/\/hr\/employee\/\d+\/\d+$/.test(url)) return paged([employee, resignedEmployee])
  if (/\/hr\/employee\/get\/\d+$/.test(url)) return ok(employee)
  if (/\/hr\/employee\/stats$/.test(url)) return ok(stats)
  if (/\/hr\/employee\/accounts$/.test(url)) {
    return ok([{ id: 11, username: 'zhang', name: '张三', label: '张三（zhang）' }])
  }
  if (/\/hr\/employee\/depts$/.test(url)) {
    return ok([
      { id: 10, name: '研发部', status: 1, children: [{ id: 11, name: '前端组', status: 1 }] },
    ])
  }
  if (/\/hr\/employee\/posts$/.test(url)) return ok([{ id: 301, name: '工程师', status: 1 }])
  if (/\/hr\/employee\/leaders$/.test(url)) {
    return ok([{ id: 9, employeeNo: 'EMP0001', name: '李四' }])
  }
  return ok(null)
}

function realOptions(pinia) {
  return {
    global: {
      plugins: [pinia, ElementPlus],
      directives: { hasPermi },
    },
  }
}

let http
beforeEach(() => {
  vi.clearAllMocks()
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  hrApi.fetchEmployees.mockReset()
  hrApi.getEmployee.mockReset().mockResolvedValue(ok(employee))
  hrApi.fetchEmployeeStats.mockReset().mockResolvedValue(ok(stats))
  hrApi.fetchBindableAccounts.mockReset().mockResolvedValue(ok([]))
  hrApi.fetchEmployeeDepts
    .mockReset()
    .mockResolvedValue(
      ok([
        { id: 10, name: '研发部', status: 1, children: [{ id: 11, name: '前端组', status: 1 }] },
      ]),
    )
  hrApi.fetchEmployeePosts
    .mockReset()
    .mockResolvedValue(ok([{ id: 301, name: '工程师', status: 1 }]))
  hrApi.fetchLeaderOptions.mockReset().mockResolvedValue(ok([]))
  hrApi.saveOrUpdateEmployee.mockReset().mockResolvedValue(ok(null))
  hrApi.removeEmployee.mockReset().mockResolvedValue(ok(null))
  hrApi.rehireEmployee.mockReset().mockResolvedValue(ok(null))
  http = installHttp(responder)
})

afterEach(() => http.restore())

describe('HrEmployeePage', () => {
  it('loads rows, stats cards and the read-only option endpoints', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.rows).toEqual([
      expect.objectContaining({ employeeNo: 'EMP0005', statusLabel: '在职' }),
      expect.objectContaining({ employeeNo: 'EMP0006', statusLabel: '离职' }),
    ])
    expect(wrapper.vm.stats).toEqual(stats)
    expect(wrapper.vm.statsTiles).toEqual([
      { label: '在职', value: 8 },
      { label: '待入职', value: 2 },
      { label: '合同 30 天内到期', value: 0 },
    ])

    const urls = http.calls.map((call) => call.url)
    expect(urls).toContain('/admin/hr/employee/1/10')
    // 统计卡与只读下拉走 API 薄包装（列表读走列表页自己的 scope）。
    expect(hrApi.fetchEmployeeStats).toHaveBeenCalled()
    expect(hrApi.fetchEmployeeDepts).toHaveBeenCalled()
    expect(hrApi.fetchEmployeePosts).toHaveBeenCalled()
    expect(wrapper.vm.postOptions).toEqual([{ id: 301, name: '工程师' }])
  })

  it('searches with the non-empty filters and resets them', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.keyword = ' 张三 '
    wrapper.vm.statusFilter = 0
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ keyword: '张三', status: 0 })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.keyword).toBe('')
    expect(wrapper.vm.statusFilter).toBe('')
    expect(http.calls.at(-1).params).toEqual({})
  })

  it('opens the create dialog with an empty form and blocks save on required fields', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openCreate()
    await flushPromises()
    expect(wrapper.vm.dialogTitle).toBe('新建员工档案')
    expect(wrapper.vm.form).toEqual({
      id: '',
      userId: '',
      name: '',
      phone: '',
      gender: 0,
      birthday: '',
      idCard: '',
      emergencyContactName: '',
      emergencyContactPhone: '',
      deptId: '',
      postId: '',
      leaderId: '',
      hireDate: '',
      remark: '',
    })

    await wrapper.vm.save()
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()
    expect(hrApi.saveOrUpdateEmployee).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
  })

  it('opens edit with the record projected into the form and writes it', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openEdit(wrapper.vm.rows[0])
    await flushPromises()
    expect(wrapper.vm.dialogTitle).toBe('编辑员工档案')
    expect(wrapper.vm.form).toMatchObject({
      id: 5,
      userId: 11,
      name: '张三',
      deptId: 11,
      postId: 301,
      leaderId: 9,
      hireDate: '2026-01-01',
    })

    await wrapper.vm.save()
    await flushPromises()
    expect(hrApi.saveOrUpdateEmployee).toHaveBeenCalledWith(
      expect.objectContaining({ id: 5, name: '张三', deptId: 11, postId: 301 }),
    )
    // 工号只读：表单里没有该键，写载荷自然不带（服务端也不接受手填）。
    expect(hrApi.saveOrUpdateEmployee.mock.calls.at(-1)[0]).not.toHaveProperty('employeeNo')
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('opens the detail drawer and closes it', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openDetail(5)
    await flushPromises()
    expect(wrapper.vm.selected).toMatchObject({ employeeNo: 'EMP0005', username: 'zhang' })
    expect(wrapper.vm.drawerVisible).toBe(true)

    wrapper.vm.closeDetail()
    expect(wrapper.vm.selected).toBeNull()
  })

  it('submits a rehire only for a resigned archive and does not touch the account', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openRehire(wrapper.vm.rows[1])
    await flushPromises()
    expect(wrapper.vm.rehireVisible).toBe(true)
    expect(wrapper.vm.rehireForm).toMatchObject({ deptId: 11, postId: 301, leaderId: 9 })

    await wrapper.vm.submitRehire()
    await flushPromises()
    expect(hrApi.rehireEmployee).toHaveBeenCalledWith(
      6,
      expect.objectContaining({ deptId: 11, postId: 301 }),
    )
    expect(wrapper.vm.rehireVisible).toBe(false)
  })

  it('confirms before removing a mistakenly entered archive', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.remove(5)
    expect(confirmMock).toHaveBeenCalled()
    expect(hrApi.removeEmployee).toHaveBeenCalledWith(5)
  })
})
