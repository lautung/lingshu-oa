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
  getEmployee: vi.fn(),
  fetchEmployeeStats: vi.fn(),
  fetchBindableAccounts: vi.fn(),
  fetchEmployeeDepts: vi.fn(),
  fetchEmployeePosts: vi.fn(),
  fetchLeaderOptions: vi.fn(),
  saveOrUpdateEmployee: vi.fn(),
  removeEmployee: vi.fn(),
  rehireEmployee: vi.fn(),
  fetchContractsByEmployee: vi.fn(),
  fetchContractDepts: vi.fn(),
  fetchContractEmployeeOptions: vi.fn(),
  fetchChangeDepts: vi.fn(),
  saveContract: vi.fn(),
  renewContract: vi.fn(),
  terminateContract: vi.fn(),
  saveTransfer: vi.fn(),
  updateTransfer: vi.fn(),
  removeTransfer: vi.fn(),
  submitTransfer: vi.fn(),
  saveResign: vi.fn(),
  updateResign: vi.fn(),
  removeResign: vi.fn(),
  submitResign: vi.fn(),
}))

vi.mock('@/api/hr', () => hrApi)

import ElementPlus from 'element-plus'
import HrEmployeePage from '@/views/business/hr/employee/index.vue'
import HrContractPage from '@/views/business/hr/contract/index.vue'
import HrChangePage from '@/views/business/hr/change/index.vue'
import { hasPermi } from '@/permission'
import {
  createTestRouter,
  ensureDomApis,
  installHttp,
  ok,
  paged,
  setupSession,
} from '../support/harness'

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

const stats = { onboard: 8, pendingOnboard: 2, contractExpiring: 1, contractExpired: 2 }

const transfer = {
  id: 31,
  employeeId: 5,
  employeeNo: 'EMP0005',
  employeeName: '张三',
  deptId: 11,
  deptName: '研发部',
  postName: '工程师',
  newDeptId: 12,
  newDeptName: '销售部',
  newPostId: 302,
  newPostName: '主管',
  effectiveDate: '2026-12-20',
  reason: '组织调整',
  status: 0,
  approval: null,
}

const resign = {
  id: 32,
  employeeId: 5,
  employeeNo: 'EMP0005',
  employeeName: '张三',
  deptId: 11,
  deptName: '研发部',
  leaveDate: '2027-01-10',
  reasonCode: '1',
  reasonLabel: '个人原因',
  handoverNote: '',
  status: -1,
  approval: { processId: 88, status: -1 },
}

const change = {
  id: 41,
  employeeId: 5,
  employeeNo: 'EMP0005',
  employeeName: '张三',
  changeType: 2,
  oldDeptName: '研发部',
  oldPostName: '工程师',
  deptName: '销售部',
  postName: '主管',
  effectiveDate: '2026-12-20',
  businessType: 'hr.transfer',
  businessId: 31,
  operatorName: 'admin',
  reason: '组织调整',
}

const contract = {
  id: 21,
  employeeId: 5,
  employeeNo: 'EMP0005',
  employeeName: '张三',
  deptId: 11,
  deptName: '研发部',
  contractType: 1,
  startDate: '2026-01-01',
  endDate: '2026-12-31',
  signedDate: '2026-01-01',
  status: 1,
  remark: '',
}

function responder(config) {
  const url = config.url || ''
  if (/\/hr\/contract\/\d+\/\d+$/.test(url)) return paged([contract])
  if (/\/hr\/contract\/depts$/.test(url)) {
    return ok([
      { id: 10, name: '研发部', status: 1, children: [{ id: 11, name: '前端组', status: 1 }] },
    ])
  }
  if (/\/hr\/contract\/by-employee\/\d+$/.test(url)) return ok([contract])
  if (/\/hr\/contract\/employees$/.test(url)) {
    return ok([
      { id: 5, employeeNo: 'EMP0005', name: '张三' },
      { id: 6, employeeNo: 'EMP0006', name: '王五' },
    ])
  }
  if (/\/hr\/employee\/\d+\/\d+$/.test(url)) return paged([employee, resignedEmployee])
  if (/\/hr\/employee\/\d+\/contracts$/.test(url)) return ok([contract])
  if (/\/hr\/employee\/get\/\d+$/.test(url)) {
    return ok({
      ...employee,
      transfers: [transfer],
      resigns: [resign],
    })
  }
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
  if (/\/hr\/change\/depts$/.test(url)) {
    return ok([{ id: 10, name: '研发部', status: 1, children: [] }])
  }
  if (/\/hr\/change\/\d+\/\d+$/.test(url)) return paged([change])
  return ok(null)
}

function realOptions(pinia, router) {
  return {
    global: {
      plugins: router ? [pinia, router, ElementPlus] : [pinia, ElementPlus],
      directives: { hasPermi },
    },
  }
}

function fieldLimits(wrapper, prop) {
  return wrapper
    .findAllComponents({ name: 'ElFormItem' })
    .filter((item) => item.props('prop') === prop)
    .map((item) => {
      const control = item.find('input, textarea')
      return control.exists() ? control.attributes('maxlength') : null
    })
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
  vi.clearAllMocks()
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  hrApi.getEmployee
    .mockReset()
    .mockResolvedValue(ok({ ...employee, transfers: [transfer], resigns: [resign] }))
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
  hrApi.fetchContractsByEmployee.mockReset().mockResolvedValue(ok([contract]))
  hrApi.fetchContractDepts
    .mockReset()
    .mockResolvedValue(
      ok([
        { id: 10, name: '研发部', status: 1, children: [{ id: 11, name: '前端组', status: 1 }] },
      ]),
    )
  hrApi.fetchChangeDepts.mockReset().mockResolvedValue(ok([{ id: 10, name: '研发部', status: 1 }]))
  hrApi.fetchContractEmployeeOptions
    .mockReset()
    .mockResolvedValue(ok([{ id: 5, employeeNo: 'EMP0005', name: '张三' }]))
  hrApi.saveContract.mockReset().mockResolvedValue(ok(null))
  hrApi.renewContract.mockReset().mockResolvedValue(ok(null))
  hrApi.terminateContract.mockReset().mockResolvedValue(ok(null))
  hrApi.saveTransfer.mockReset().mockResolvedValue(ok(null))
  hrApi.updateTransfer.mockReset().mockResolvedValue(ok(null))
  hrApi.removeTransfer.mockReset().mockResolvedValue(ok(null))
  hrApi.submitTransfer.mockReset().mockResolvedValue(ok(null))
  hrApi.saveResign.mockReset().mockResolvedValue(ok(null))
  hrApi.updateResign.mockReset().mockResolvedValue(ok(null))
  hrApi.removeResign.mockReset().mockResolvedValue(ok(null))
  hrApi.submitResign.mockReset().mockResolvedValue(ok(null))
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
      { label: '合同 30 天内到期', value: 1 },
      { label: '合同已到期', value: 2 },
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

  it('searches with the contract reminder filters', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.contractFilter = 'expiring'
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ contractExpiring: 'true' })

    wrapper.vm.contractFilter = 'expired'
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ contractExpired: 'true' })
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

  it('allows creating an archive with a bound account to backfill blank name and phone', async () => {
    hrApi.fetchBindableAccounts.mockResolvedValueOnce(
      ok([{ id: 11, username: 'zhang', name: '张三', label: '张三（zhang）' }]),
    )
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = {
      ...wrapper.vm.form,
      userId: 11,
      hireDate: '2026-12-08',
      deptId: 11,
      postId: 301,
    }
    await flushPromises()
    await wrapper.vm.save()
    await flushPromises()
    expect(hrApi.saveOrUpdateEmployee).toHaveBeenCalledWith(
      expect.objectContaining({ userId: 11, name: '', phone: '' }),
    )
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('still requires name and phone when editing an archive with a bound account', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openEdit(wrapper.vm.rows[0])
    await flushPromises()
    wrapper.vm.form.name = ''
    wrapper.vm.form.phone = ''
    await flushPromises()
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
    // 详情同时读该员工的合同（同档数据范围）。
    expect(hrApi.fetchContractsByEmployee).toHaveBeenCalledWith(5)
    expect(wrapper.vm.employeeContracts).toEqual([
      expect.objectContaining({ id: 21, contractTypeLabel: '固定期限', status: 1 }),
    ])

    wrapper.vm.closeDetail()
    expect(wrapper.vm.selected).toBeNull()
    expect(wrapper.vm.employeeContracts).toEqual([])
  })

  it('ignores a late detail response after another employee was opened', async () => {
    const slow = deferred()
    const employeeFive = {
      ...employee,
      id: 5,
      transfers: [transfer],
      resigns: [resign],
    }
    const employeeSix = {
      ...employee,
      id: 6,
      employeeNo: 'EMP0006',
      name: '李四',
      transfers: [],
      resigns: [],
    }
    hrApi.getEmployee.mockImplementation((id) => {
      if (id === 5) return slow.promise
      return Promise.resolve(ok(employeeSix))
    })
    hrApi.fetchContractsByEmployee.mockImplementation((id) =>
      Promise.resolve(ok(id === 6 ? [{ ...contract, id: 22, employeeId: 6 }] : [contract])),
    )
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const first = wrapper.vm.openDetail(5)
    await flushPromises()
    expect(wrapper.vm.detailLoadingId).toBe(5)
    await wrapper.vm.openDetail(6)
    await flushPromises()
    expect(wrapper.vm.selected.id).toBe(6)
    expect(wrapper.vm.detailLoadingId).toBeNull()
    expect(wrapper.vm.employeeContracts.map((item) => item.id)).toEqual([22])

    slow.resolve(ok(employeeFive))
    await first
    expect(wrapper.vm.selected.id).toBe(6)
    expect(wrapper.vm.employeeContracts.map((item) => item.id)).toEqual([22])
  })

  it('ignores a late contracts response after switching to another employee', async () => {
    const slowContracts = deferred()
    hrApi.getEmployee.mockImplementation((id) =>
      Promise.resolve(
        ok({ ...employee, id, name: id === 6 ? '李四' : '张三', transfers: [], resigns: [] }),
      ),
    )
    hrApi.fetchContractsByEmployee.mockImplementation((id) => {
      if (id === 5) return slowContracts.promise
      return Promise.resolve(ok([{ ...contract, id: 22, employeeId: 6 }]))
    })
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const first = wrapper.vm.openDetail(5)
    await flushPromises()
    expect(wrapper.vm.contractsLoading).toBe(true)
    await wrapper.vm.openDetail(6)
    await flushPromises()
    expect(wrapper.vm.selected.id).toBe(6)
    expect(wrapper.vm.employeeContracts.map((item) => item.id)).toEqual([22])
    expect(wrapper.vm.contractsLoading).toBe(false)

    slowContracts.resolve(ok([{ ...contract, id: 21, employeeId: 5 }]))
    await first
    expect(wrapper.vm.employeeContracts.map((item) => item.id)).toEqual([22])
  })

  it('clears the contracts loading state and ignores late contracts after closing detail', async () => {
    const slowContracts = deferred()
    hrApi.fetchContractsByEmployee.mockReturnValueOnce(slowContracts.promise)
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const pending = wrapper.vm.openDetail(5)
    await flushPromises()
    expect(wrapper.vm.contractsLoading).toBe(true)
    wrapper.vm.closeDetail()
    expect(wrapper.vm.selected).toBeNull()
    expect(wrapper.vm.contractsLoading).toBe(false)

    slowContracts.resolve(ok([contract]))
    await pending
    await flushPromises()
    expect(wrapper.vm.selected).toBeNull()
    expect(wrapper.vm.employeeContracts).toEqual([])
  })

  it('does not apply a late document refresh after another employee is opened', async () => {
    let callsForFive = 0
    const refreshSlow = deferred()
    const employeeFive = {
      ...employee,
      id: 5,
      transfers: [transfer],
      resigns: [resign],
    }
    const employeeSix = {
      ...employee,
      id: 6,
      employeeNo: 'EMP0006',
      name: '李四',
      transfers: [],
      resigns: [],
    }
    hrApi.getEmployee.mockImplementation((id) => {
      if (id === 5) {
        callsForFive += 1
        return callsForFive === 1 ? Promise.resolve(ok(employeeFive)) : refreshSlow.promise
      }
      return Promise.resolve(ok(employeeSix))
    })
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openDetail(5)
    await flushPromises()
    expect(wrapper.vm.employeeTransfers).toHaveLength(1)
    const reloading = wrapper.vm.reloadDocuments()
    await flushPromises()
    await wrapper.vm.openDetail(6)
    await flushPromises()
    expect(wrapper.vm.selected.id).toBe(6)
    expect(wrapper.vm.employeeTransfers).toEqual([])

    refreshSlow.resolve(ok({ ...employeeFive, transfers: [transfer], resigns: [resign] }))
    await reloading
    expect(wrapper.vm.selected.id).toBe(6)
    expect(wrapper.vm.employeeTransfers).toEqual([])
  })

  it('locks duplicate edit loads and ignores a late edit after opening create', async () => {
    const slow = deferred()
    hrApi.getEmployee.mockImplementation((id) => {
      if (id === 5) return slow.promise
      return Promise.resolve(ok({ ...employee, id, transfers: [], resigns: [] }))
    })
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const first = wrapper.vm.openEdit({ id: 5 })
    await flushPromises()
    expect(wrapper.vm.editLoadingId).toBe(5)
    await wrapper.vm.openEdit({ id: 5 })
    expect(hrApi.getEmployee.mock.calls.filter(([id]) => id === 5)).toHaveLength(1)

    await wrapper.vm.openCreate()
    await flushPromises()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.form.id).toBe('')

    slow.resolve(ok({ ...employee, id: 5, transfers: [], resigns: [] }))
    await first
    expect(wrapper.vm.form.id).toBe('')
    expect(wrapper.vm.editLoadingId).toBeNull()
  })

  it('ignores a late edit response after another employee is opened for edit', async () => {
    const slow = deferred()
    const employeeSix = {
      ...employee,
      id: 6,
      employeeNo: 'EMP0006',
      name: '李四',
      deptId: 12,
      transfers: [],
      resigns: [],
    }
    hrApi.getEmployee.mockImplementation((id) => {
      if (id === 5) return slow.promise
      return Promise.resolve(ok(employeeSix))
    })
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const first = wrapper.vm.openEdit({ id: 5 })
    await flushPromises()
    await wrapper.vm.openEdit({ id: 6 })
    await flushPromises()
    expect(wrapper.vm.form.id).toBe(6)
    expect(wrapper.vm.form.deptId).toBe(12)

    slow.resolve(ok({ ...employee, id: 5, transfers: [], resigns: [] }))
    await first
    expect(wrapper.vm.form.id).toBe(6)
    expect(wrapper.vm.form.deptId).toBe(12)
  })

  it('locks duplicate rehire loads and ignores a late rehire response', async () => {
    const slow = deferred()
    hrApi.getEmployee.mockImplementation((id) => {
      if (id === 5) return slow.promise
      return Promise.resolve(
        ok({
          ...resignedEmployee,
          id,
          deptId: id === 6 ? 12 : 11,
          transfers: [],
          resigns: [],
        }),
      )
    })
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    const first = wrapper.vm.openRehire({ id: 5 })
    await flushPromises()
    expect(wrapper.vm.rehireLoadingId).toBe(5)
    await wrapper.vm.openRehire({ id: 5 })
    expect(hrApi.getEmployee.mock.calls.filter(([id]) => id === 5)).toHaveLength(1)

    await wrapper.vm.openRehire({ id: 6 })
    await flushPromises()
    expect(wrapper.vm.rehireTarget).toBe(6)
    expect(wrapper.vm.rehireForm.deptId).toBe(12)

    slow.resolve(ok({ ...resignedEmployee, id: 5, deptId: 11, transfers: [], resigns: [] }))
    await first
    expect(wrapper.vm.rehireTarget).toBe(6)
    expect(wrapper.vm.rehireForm.deptId).toBe(12)
    expect(wrapper.vm.rehireLoadingId).toBeNull()
  })

  it('opens the work-side started approval detail from employee documents', async () => {
    const { pinia } = setupSession()
    const router = createTestRouter([
      { path: '/business/hr/employee', component: { template: '<div />' } },
      { path: '/work/started/:id', component: { template: '<div />' } },
    ])
    await router.push('/business/hr/employee')
    await router.isReady()
    const wrapper = mount(HrEmployeePage, realOptions(pinia, router))
    await flushPromises()

    wrapper.vm.openApproval({ approval: { processId: 88 } })
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/work/started/88')

    await router.push('/business/hr/employee')
    wrapper.vm.openApproval({ approval: null })
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/business/hr/employee')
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

  it('mirrors the field length limits on the employee dialogs', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.dialogVisible = true
    wrapper.vm.transferVisible = true
    wrapper.vm.resignVisible = true
    wrapper.vm.rehireVisible = true
    await flushPromises()

    expect(fieldLimits(wrapper, 'name')).toEqual(['20'])
    expect(fieldLimits(wrapper, 'phone')).toEqual(['20'])
    expect(fieldLimits(wrapper, 'emergencyContactName')).toEqual(['20'])
    expect(fieldLimits(wrapper, 'emergencyContactPhone')).toEqual(['20'])
    expect(fieldLimits(wrapper, 'remark')).toEqual(['255', '255'])
    expect(fieldLimits(wrapper, 'reason')).toEqual(['255'])
    expect(fieldLimits(wrapper, 'handoverNote')).toEqual(['500'])
  })
})

describe('HrContractPage', () => {
  it('loads contract rows with derived status and the employee candidates', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.rows).toEqual([
      expect.objectContaining({
        employeeNo: 'EMP0005',
        contractTypeLabel: '固定期限',
        status: 1,
      }),
    ])
    const urls = http.calls.map((call) => call.url)
    expect(urls).toContain('/admin/hr/contract/1/10')
    expect(hrApi.fetchContractEmployeeOptions).toHaveBeenCalled()
    expect(wrapper.vm.employeeOptions).toEqual([
      { id: 5, employeeNo: 'EMP0005', name: '张三', label: '张三（EMP0005）' },
    ])
  })

  it('loads its own dept tree instead of borrowing the employee page endpoint', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    expect(hrApi.fetchContractDepts).toHaveBeenCalled()
    expect(hrApi.fetchEmployeeDepts).not.toHaveBeenCalled()
    expect(wrapper.vm.deptTree).toEqual([
      { id: 10, name: '研发部', status: 1, children: [{ id: 11, name: '前端组', status: 1 }] },
    ])
  })

  it('searches with keyword, dept, type and status including the derived filters', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.keyword = ' 张三 '
    wrapper.vm.contractTypeFilter = 1
    wrapper.vm.statusFilter = 5
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ keyword: '张三', contractType: 1, status: 5 })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.keyword).toBe('')
    expect(wrapper.vm.contractTypeFilter).toBe('')
    expect(wrapper.vm.statusFilter).toBe('')
    expect(http.calls.at(-1).params).toEqual({})
  })

  it('opens the create dialog empty and blocks save without an employee', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openCreate()
    await flushPromises()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.form).toMatchObject({ employeeId: '', contractType: 1, endDate: '' })

    await wrapper.vm.save()
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()
    expect(hrApi.saveContract).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
  })

  it('blocks a fixed-term contract without an end date before calling the api', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = {
      employeeId: 5,
      contractType: 1,
      startDate: '2026-01-01',
      endDate: '',
      signedDate: '2026-01-01',
      remark: '',
    }
    await wrapper.vm.save()
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()
    expect(hrApi.saveContract).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
  })

  it('saves a fixed-term contract once the end date is filled', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form = {
      employeeId: 5,
      contractType: 1,
      startDate: '2026-01-01',
      endDate: '2026-12-31',
      signedDate: '2026-01-01',
      remark: '',
    }
    await flushPromises()
    await wrapper.vm.save()
    await flushPromises()
    expect(hrApi.saveContract).toHaveBeenCalledWith(
      expect.objectContaining({ employeeId: 5, contractType: 1, endDate: '2026-12-31' }),
    )
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('opens renew with the old contract starting the day after it ends', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openRenew(wrapper.vm.rows[0])
    expect(wrapper.vm.renewVisible).toBe(true)
    expect(wrapper.vm.renewTargetLabel).toBe('张三（EMP0005）')
    expect(wrapper.vm.renewForm).toMatchObject({ contractType: 1, startDate: '2027-01-01' })
  })

  it('submits the renew term once the end date is filled', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openRenew(wrapper.vm.rows[0])
    wrapper.vm.renewForm = {
      contractType: 1,
      startDate: '2027-01-01',
      endDate: '2027-12-31',
      signedDate: '2027-01-01',
      remark: '',
    }
    await flushPromises()
    await wrapper.vm.submitRenew()
    await flushPromises()
    expect(hrApi.renewContract).toHaveBeenCalledWith(
      21,
      expect.objectContaining({ contractType: 1, endDate: '2027-12-31' }),
    )
    expect(wrapper.vm.renewVisible).toBe(false)
  })

  it('confirms before terminating an active contract', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.terminate(wrapper.vm.rows[0])
    expect(confirmMock).toHaveBeenCalled()
    expect(hrApi.terminateContract).toHaveBeenCalledWith(21)
  })

  it('mirrors the remark length limit on the create and renew dialogs', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrContractPage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.dialogVisible = true
    wrapper.vm.renewVisible = true
    await flushPromises()

    expect(fieldLimits(wrapper, 'remark')).toEqual(['255', '255'])
  })
})

describe('HrEmployeePage 人事单据（#379）', () => {
  it('renders the employee documents from the detail payload', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    await wrapper.vm.openDetail(5)
    await flushPromises()

    expect(wrapper.vm.employeeTransfers).toEqual([
      expect.objectContaining({
        id: 31,
        statusLabel: '草稿',
        detailText: '研发部 / 工程师 → 销售部 / 主管',
        editable: true,
      }),
    ])
    expect(wrapper.vm.employeeResigns).toEqual([
      expect.objectContaining({ id: 32, statusLabel: '拒绝', editable: true }),
    ])
    expect(hrApi.getEmployee).toHaveBeenCalledWith(5)
  })

  it('creates a transfer draft from the empty dialog and reloads the documents', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openTransfer({ id: 5 })
    expect(wrapper.vm.transferVisible).toBe(true)
    expect(wrapper.vm.transferDialogTitle).toBe('发起调岗')
    expect(wrapper.vm.transferForm).toMatchObject({ employeeId: 5, newDeptId: '', newPostId: '' })

    wrapper.vm.transferForm.newDeptId = 12
    wrapper.vm.transferForm.newPostId = 302
    await flushPromises()
    await wrapper.vm.saveTransferDraft()
    await flushPromises()

    expect(hrApi.saveTransfer).toHaveBeenCalledWith(
      expect.objectContaining({ employeeId: 5, newDeptId: 12, newPostId: 302 }),
    )
    expect(wrapper.vm.transferVisible).toBe(false)
  })

  it('blocks a transfer draft without a new dept before calling the api', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openTransfer({ id: 5 })
    await flushPromises()
    await wrapper.vm.saveTransferDraft()
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()

    expect(hrApi.saveTransfer).not.toHaveBeenCalled()
    expect(wrapper.vm.transferVisible).toBe(true)
  })

  it('edits an editable transfer document and submits rejected resigns', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.editTransfer(transfer)
    expect(wrapper.vm.transferDialogTitle).toBe('编辑调岗单')
    await flushPromises()
    await wrapper.vm.saveTransferDraft()
    await flushPromises()
    expect(hrApi.updateTransfer).toHaveBeenCalledWith(expect.objectContaining({ id: 31 }))

    await wrapper.vm.submitResignRow({ id: 32 })
    await flushPromises()
    expect(hrApi.submitResign).toHaveBeenCalledWith(32, expect.any(String))
  })

  it('creates a resign draft with a reason and deletes documents after confirming', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrEmployeePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.openResign({ id: 5 })
    wrapper.vm.resignForm.reasonCode = '1'
    await flushPromises()
    await wrapper.vm.saveResignDraft()
    await flushPromises()
    expect(hrApi.saveResign).toHaveBeenCalledWith(
      expect.objectContaining({ employeeId: 5, reasonCode: '1' }),
    )

    await wrapper.vm.removeTransferRow({ id: 31 })
    expect(confirmMock).toHaveBeenCalled()
    expect(hrApi.removeTransfer).toHaveBeenCalledWith(31)
  })
})

describe('HrChangePage（#379）', () => {
  it('loads the read-only ledger with derived from/to and source text', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrChangePage, realOptions(pinia))
    await flushPromises()

    expect(wrapper.vm.rows).toEqual([
      expect.objectContaining({
        employeeNo: 'EMP0005',
        changeTypeLabel: '调岗',
        fromText: '研发部 / 工程师',
        toText: '销售部 / 主管',
        sourceText: '调岗单 #31',
      }),
    ])
    expect(http.calls.map((call) => call.url)).toContain('/admin/hr/change/1/10')
  })

  it('loads its own dept tree instead of borrowing the employee page endpoint', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrChangePage, realOptions(pinia))
    await flushPromises()

    expect(hrApi.fetchChangeDepts).toHaveBeenCalled()
    expect(hrApi.fetchEmployeeDepts).not.toHaveBeenCalled()
    expect(wrapper.vm.deptTree).toEqual([{ id: 10, name: '研发部', status: 1 }])
  })

  it('searches with the non-empty filters including the date range and resets', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(HrChangePage, realOptions(pinia))
    await flushPromises()

    wrapper.vm.keyword = ' 张三 '
    wrapper.vm.changeTypeFilter = 2
    wrapper.vm.dateRange = ['2026-12-01', '2026-12-31']
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({
      keyword: '张三',
      changeType: 2,
      beginDate: '2026-12-01',
      endDate: '2026-12-31',
    })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.keyword).toBe('')
    expect(wrapper.vm.changeTypeFilter).toBe('')
    expect(wrapper.vm.dateRange).toEqual([])
    expect(http.calls.at(-1).params).toEqual({})
  })
})
