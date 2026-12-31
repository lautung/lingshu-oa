import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock, confirmMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), { error: vi.fn(), success: vi.fn(), close: vi.fn() }),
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

const sysRoleApi = vi.hoisted(() => ({
  findDeptOptions: vi.fn(),
  getById: vi.fn(),
  removeById: vi.fn(),
  saveOrUpdate: vi.fn(),
}))
const processTypeApi = vi.hoisted(() => ({
  getById: vi.fn(),
  removeById: vi.fn(),
  saveOrUpdate: vi.fn(),
}))
const sysMenuApi = vi.hoisted(() => ({
  findNodes: vi.fn(),
  removeById: vi.fn(),
  saveOrUpdate: vi.fn(),
}))

vi.mock('@/api/sysRole', () => sysRoleApi)
vi.mock('@/api/processType', () => processTypeApi)
vi.mock('@/api/sysMenu', () => ({
  ...sysMenuApi,
  doAssign: vi.fn(),
  getByIdForAssign: vi.fn(),
}))

import ElementPlus from 'element-plus'
import { hasPermi } from '@/permission'
import ProcessInstance from '@/views/config/processInstance/index.vue'
import ProcessTemplate from '@/views/config/processTemplate/index.vue'
import ProcessType from '@/views/config/processType/index.vue'
import SysMenu from '@/views/config/sysMenu/index.vue'
import SysRole from '@/views/config/sysRole/index.vue'
import { PATHS } from '@/router/paths'
import {
  createTestRouter,
  ensureDomApis,
  installHttp,
  ok,
  paged,
  setupSession,
} from '../support/harness'

const roleRecord = {
  id: 3,
  roleName: '审批人',
  roleCode: 'approver',
  createTime: '2026-01-01 10:00:00',
}
const typeRecord = { id: 2, name: '请假', description: '请假审批' }
const instanceRecord = {
  id: 'p-1',
  processDefinitionName: '请假审批',
  title: '张三的请假',
  status: 'RUNNING',
  createTime: '2026-01-02 10:00:00',
}
const templateRecord = {
  id: 5,
  name: '请假模板',
  processTypeId: 2,
  status: 1,
  revision: 2,
  createTime: '2026-01-03 10:00:00',
}

function listResponder(config) {
  const url = config.url || ''
  if (/\/sysRole\/\d+\/\d+$/.test(url)) return paged([roleRecord])
  if (/\/processType\/\d+\/\d+$/.test(url)) return paged([typeRecord])
  if (/\/processTemplate\/\d+\/\d+$/.test(url)) return paged([templateRecord])
  if (/^\/admin\/process\/\d+\/\d+$/.test(url)) return paged([instanceRecord])
  return ok(null)
}

ensureDomApis()

function observeMount(pinia, router) {
  return {
    global: {
      plugins: [pinia, router, ElementPlus],
      directives: { hasPermi },
      stubs: { 'form-create': true, 'fc-designer': true },
    },
  }
}

function testRouter() {
  return createTestRouter([
    { path: '/', component: { template: '<div />' } },
    { path: PATHS.SYSTEM_ASSIGN_AUTH, component: { template: '<div />' } },
    { path: PATHS.PROCESS_SET_TEMPLATE_SET, component: { template: '<div />' } },
    { path: PATHS.PROCESS_MGR_PROCESS_DETAIL, component: { template: '<div />' } },
  ])
}

let http
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.clearAllMocks()
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  sysRoleApi.getById.mockResolvedValue(ok(roleRecord))
  sysRoleApi.findDeptOptions.mockResolvedValue(
    ok([
      { id: 7, name: '研发部', parentId: 0 },
      { id: 8, name: '测试部', parentId: 0 },
    ]),
  )
  sysRoleApi.removeById.mockResolvedValue(ok(null))
  sysRoleApi.saveOrUpdate.mockResolvedValue(ok(null))
  processTypeApi.getById.mockResolvedValue(ok(typeRecord))
  processTypeApi.removeById.mockResolvedValue(ok(null))
  processTypeApi.saveOrUpdate.mockResolvedValue(ok(null))
  sysMenuApi.findNodes.mockResolvedValue(
    ok([{ id: 1, name: '系统管理', type: 0, path: '/system', children: [] }]),
  )
  sysMenuApi.removeById.mockResolvedValue(ok(null))
  sysMenuApi.saveOrUpdate.mockResolvedValue(ok(null))
  http = installHttp(listResponder)
})

afterEach(() => {
  vi.useRealTimers()
  http.restore()
})

describe('SysRole list page', () => {
  it('renders role actions only when their permission codes are granted', async () => {
    const denied = mount(SysRole, observeMount(setupSession().pinia, testRouter()))
    await flushPromises()
    const deniedLabels = denied.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '编辑', '菜单授权', '删除']) {
      expect(deniedLabels).not.toContain(label)
    }
    denied.unmount()

    const granted = setupSession({
      permissions: [
        'system:role:add',
        'system:role:edit',
        'system:role:remove',
        'system:role:assignAuth',
      ],
    })
    const wrapper = mount(SysRole, observeMount(granted.pinia, testRouter()))
    await flushPromises()
    const labels = wrapper.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '编辑', '菜单授权', '删除']) {
      expect(labels).toContain(label)
    }
    wrapper.unmount()
  })

  it('loads rows, searches, and opens the create dialog', async () => {
    const { pinia } = setupSession()
    const router = testRouter()
    const wrapper = mount(SysRole, observeMount(pinia, router))
    await flushPromises()

    expect(wrapper.vm.rows).toEqual([expect.objectContaining({ roleName: '审批人' })])

    wrapper.vm.roleName = '审'
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toEqual({ roleName: '审' })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.roleName).toBe('')

    wrapper.vm.openCreate()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.form.id).toBe('')
  })

  it('edits, saves, deletes, and navigates to menu authorization', async () => {
    const { pinia } = setupSession()
    const router = testRouter()
    const wrapper = mount(SysRole, observeMount(pinia, router))
    await flushPromises()

    await wrapper.vm.openEdit(3)
    expect(wrapper.vm.form.roleName).toBe('审批人')
    expect(wrapper.vm.dialogVisible).toBe(true)

    wrapper.vm.form = { ...wrapper.vm.form, roleName: '新角色' }
    await wrapper.vm.save()
    expect(sysRoleApi.saveOrUpdate).toHaveBeenCalledWith(
      expect.objectContaining({ roleName: '新角色' }),
    )
    expect(wrapper.vm.dialogVisible).toBe(false)

    await wrapper.vm.remove(3)
    expect(confirmMock).toHaveBeenCalled()
    expect(sysRoleApi.removeById).toHaveBeenCalledWith(3)

    wrapper.vm.openAssign(3, '审批人')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe(PATHS.SYSTEM_ASSIGN_AUTH)
  })

  it('keeps the dialog open when a refused edit is not loaded', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysRole, observeMount(pinia, testRouter()))
    await flushPromises()

    const reject = vi.fn()
    sysRoleApi.getById.mockImplementation(async () => {
      reject()
      throw new Error('已拒绝')
    })
    await wrapper.vm.openEdit(3)
    expect(reject).toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('blocks the save with local required messages before the request', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysRole, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    await wrapper.vm.save()
    // Element Plus 用 100ms debounce 决定错误是否上屏：推进假时钟过 debounce 再断言。
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysRoleApi.saveOrUpdate).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toEqual([
      '角色名称不能为空',
      '角色编码不能为空',
    ])
  })

  it('requires departments for the custom scope and writes them with the role', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysRole, observeMount(pinia, testRouter()))
    await flushPromises()

    sysRoleApi.getById.mockResolvedValueOnce(ok({ ...roleRecord, dataScope: 2, deptIds: [] }))
    await wrapper.vm.openEdit(3)
    await flushPromises()
    expect(sysRoleApi.findDeptOptions).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.deptOptions).toEqual([
      { id: 7, name: '研发部', parentId: 0 },
      { id: 8, name: '测试部', parentId: 0 },
    ])
    expect(wrapper.vm.form.dataScope).toBe(2)

    await wrapper.vm.save()
    // Element Plus 用 100ms debounce 决定错误是否上屏：推进假时钟过 debounce 再断言。
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysRoleApi.saveOrUpdate).not.toHaveBeenCalled()
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toEqual([
      '自定部门不能为空',
    ])

    wrapper.vm.form.deptIds.push(7, 8)
    await flushPromises()
    await wrapper.vm.save()
    expect(sysRoleApi.saveOrUpdate).toHaveBeenCalledWith(
      expect.objectContaining({ dataScope: 2, deptIds: [7, 8] }),
    )
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('loads the data scope and departments when editing a role', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysRole, observeMount(pinia, testRouter()))
    await flushPromises()

    sysRoleApi.getById.mockResolvedValueOnce(ok({ ...roleRecord, dataScope: 2, deptIds: [8] }))
    await wrapper.vm.openEdit(3)
    await flushPromises()

    expect(wrapper.vm.form.dataScope).toBe(2)
    expect(wrapper.vm.form.deptIds).toEqual([8])
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(sysRoleApi.findDeptOptions).toHaveBeenCalledTimes(1)
  })
})

describe('ProcessType list page', () => {
  it('renders 审批类型 actions only with their permission codes', async () => {
    const denied = mount(ProcessType, observeMount(setupSession().pinia, testRouter()))
    await flushPromises()
    const deniedLabels = denied.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '编辑', '删除']) {
      expect(deniedLabels).not.toContain(label)
    }
    denied.unmount()

    const granted = setupSession({
      permissions: ['process:type:add', 'process:type:edit', 'process:type:remove'],
    })
    const wrapper = mount(ProcessType, observeMount(granted.pinia, testRouter()))
    await flushPromises()
    const labels = wrapper.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '编辑', '删除']) {
      expect(labels).toContain(label)
    }
    wrapper.unmount()
  })

  it('loads, edits, saves, and removes a 审批类型', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessType, observeMount(pinia, testRouter()))
    await flushPromises()

    expect(wrapper.vm.rows[0]).toMatchObject({ name: '请假' })

    wrapper.vm.openCreate()
    expect(wrapper.vm.dialogVisible).toBe(true)

    await wrapper.vm.openEdit(2)
    expect(wrapper.vm.form.name).toBe('请假')

    await wrapper.vm.save()
    expect(processTypeApi.saveOrUpdate).toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(false)

    await wrapper.vm.remove(2)
    expect(processTypeApi.removeById).toHaveBeenCalledWith(2)
  })

  it('does not delete when the confirmation is dismissed', async () => {
    confirmMock.mockRejectedValue(new Error('cancel'))
    const { pinia } = setupSession()
    const wrapper = mount(ProcessType, observeMount(pinia, testRouter()))
    await flushPromises()

    await wrapper.vm.remove(2)
    expect(processTypeApi.removeById).not.toHaveBeenCalled()
  })

  it('keeps the dialog closed with an error when the detail payload is empty', async () => {
    processTypeApi.getById.mockResolvedValueOnce(ok(null))
    const { pinia } = setupSession()
    const wrapper = mount(ProcessType, observeMount(pinia, testRouter()))
    await flushPromises()

    await wrapper.vm.openEdit(2)
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ type: 'error', message: expect.stringContaining('不存在') }),
    )
  })

  it('blocks the save with the local required message before the request', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessType, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(processTypeApi.saveOrUpdate).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toEqual([
      '审批类型名称不能为空',
    ])
  })
})

describe('ProcessInstance list page', () => {
  it('builds the query with and without a create-time range', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessInstance, observeMount(pinia, testRouter()))
    await flushPromises()

    expect(wrapper.vm.rows).toHaveLength(1)
    expect(wrapper.vm.currentQuery()).toMatchObject({ createTimeBegin: '', createTimeEnd: '' })

    wrapper.vm.createTimes = ['2026-01-01', '2026-01-31']
    wrapper.vm.query.keyword = '请假'
    wrapper.vm.search()
    await flushPromises()
    expect(http.calls.at(-1).params).toMatchObject({
      keyword: '请假',
      createTimeBegin: '2026-01-01',
      createTimeEnd: '2026-01-31',
    })

    wrapper.vm.reset()
    await flushPromises()
    expect(wrapper.vm.createTimes).toEqual([])
  })

  it('opens the detail route', async () => {
    const { pinia } = setupSession()
    const router = testRouter()
    const wrapper = mount(ProcessInstance, observeMount(pinia, router))
    await flushPromises()

    wrapper.vm.openDetail('/system/processMgr/process/p-1')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/system/processMgr/process/p-1')

    await router.push('/')
    await flushPromises()
    wrapper.vm.openDetail('')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/')
  })
})

describe('ProcessTemplate list page', () => {
  it('renders 审批模板 actions only with their permission codes', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/\/processTemplate\/\d+\/\d+$/.test(url)) {
        return paged([{ ...templateRecord, status: 0 }])
      }
      return ok(null)
    })

    const denied = mount(ProcessTemplate, observeMount(setupSession().pinia, testRouter()))
    await flushPromises()
    const deniedLabels = denied.findAll('button').map((node) => node.text().trim())
    expect(deniedLabels).toContain('查看')
    for (const label of ['新建', '编辑', '删除', '发布']) {
      expect(deniedLabels).not.toContain(label)
    }
    denied.unmount()

    const granted = setupSession({
      permissions: [
        'process:template:add',
        'process:template:edit',
        'process:template:remove',
        'process:template:publish',
      ],
    })
    const wrapper = mount(ProcessTemplate, observeMount(granted.pinia, testRouter()))
    await flushPromises()
    const labels = wrapper.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '编辑', '删除', '发布']) {
      expect(labels).toContain(label)
    }
    wrapper.unmount()
  })

  it('shows 模拟运行 entry for simulate-only users on unpublished visual rows and opens step 3', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/\/processTemplate\/\d+\/\d+$/.test(url)) {
        return paged([
          { ...templateRecord, id: 5, status: 0, processSource: 'VISUAL' },
          { ...templateRecord, id: 6, status: 0, processSource: 'UPLOAD' },
          { ...templateRecord, id: 7, status: 1, processSource: 'VISUAL' },
        ])
      }
      return ok(null)
    })

    const denied = mount(
      ProcessTemplate,
      observeMount(setupSession({ permissions: [] }).pinia, testRouter()),
    )
    await flushPromises()
    expect(denied.findAll('button').some((node) => node.text().trim() === '模拟运行')).toBe(false)
    denied.unmount()

    const { pinia } = setupSession({ permissions: ['process:template:simulate'] })
    const router = testRouter()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, router))
    await flushPromises()
    const simulationButtons = wrapper
      .findAll('button')
      .filter((node) => node.text().trim() === '模拟运行')
    expect(simulationButtons).toHaveLength(1)
    await simulationButtons[0].trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe(PATHS.PROCESS_SET_TEMPLATE_SET)
    expect(router.currentRoute.value.query).toEqual({ id: '5', step: '3' })

    await router.push('/')
    await flushPromises()
    wrapper.vm.openSimulation(wrapper.vm.rows[1])
    wrapper.vm.openSimulation(wrapper.vm.rows[2])
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/')
    wrapper.unmount()
  })

  it('navigates to the editor, previews a template, and publishes', async () => {
    const { pinia } = setupSession()
    const router = testRouter()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, router))
    await flushPromises()

    expect(wrapper.vm.rows[0]).toMatchObject({ name: '请假模板', canPublish: false })

    wrapper.vm.openCreate()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe(PATHS.PROCESS_SET_TEMPLATE_SET)

    wrapper.vm.openEdit(undefined)
    expect(router.currentRoute.value.path).toBe(PATHS.PROCESS_SET_TEMPLATE_SET)

    wrapper.vm.show({ ...templateRecord, status: 0, formOptions: '{}' })
    expect(wrapper.vm.previewVisible).toBe(true)
    expect(wrapper.vm.preview.id).toBe(5)
    wrapper.vm.show({
      ...templateRecord,
      status: 0,
      formOptions: JSON.stringify({ submitBtn: true, form: { labelWidth: 100 } }),
    })
    expect(wrapper.vm.previewOption).toMatchObject({
      submitBtn: false,
      form: { labelWidth: 100 },
    })

    wrapper.vm.openPublish({ ...templateRecord, status: 0 })
    wrapper.vm.publishNote = '调整报销制度'
    await wrapper.vm.submitPublish()
    await flushPromises()
    const publishCall = http.calls.find((call) => String(call.url).includes('/publish/5'))
    expect(publishCall).toBeTruthy()
    expect(JSON.parse(String(publishCall.data))).toEqual({
      revision: 2,
      releaseNote: '调整报销制度',
    })
  })

  it('does not publish from the dialog while the release note is blank', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openPublish({ ...templateRecord, status: 0 })
    expect(wrapper.vm.publishNoteError).toBe('发布说明不能为空')
    await wrapper.vm.submitPublish()
    await flushPromises()
    expect(
      http.calls.some((call) => call.method === 'post' && String(call.url).includes('/publish/5')),
    ).toBe(false)
  })

  it('does not report success when publishing fails', async () => {
    http.restore()
    http = installHttp((config) => {
      if (String(config.url).includes('/publish/5')) throw new Error('发布失败')
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) {
        return paged([templateRecord])
      }
      return ok(null)
    })
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()
    wrapper.vm.openPublish({ ...templateRecord, status: 0 })
    wrapper.vm.publishNote = '调整报销制度'
    await wrapper.vm.submitPublish()
    expect(http.calls.some((call) => String(call.url).includes('/publish/5'))).toBe(true)
    expect(
      messageMock.mock.calls.some(
        (call) => call[0] && call[0].type === 'success' && call[0].message === '发布成功',
      ),
    ).toBe(false)
    expect(messageMock.error.mock.calls.some((call) => call[0] === '发布失败')).toBe(true)
    expect(wrapper.vm.publishError).toBe('发布失败')
    expect(wrapper.vm.publishVisible).toBe(true)
  })

  it('reports a publish revision conflict and refreshes the list for latest content', async () => {
    http.restore()
    let listReads = 0
    http = installHttp((config) => {
      if (String(config.url).includes('/publish/5')) {
        return { code: 201, message: '审批模板已被其他管理员更新，请查看最新版后重试' }
      }
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) {
        listReads += 1
        return paged([templateRecord])
      }
      return ok(null)
    })
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()
    const before = listReads
    wrapper.vm.openPublish({ ...templateRecord, status: 0 })
    wrapper.vm.publishNote = '调整报销制度'
    await wrapper.vm.submitPublish()
    await flushPromises()
    expect(
      messageMock.error.mock.calls.some(
        (call) => call[0] === '审批模板已被其他管理员更新，请查看最新版后重试',
      ),
    ).toBe(true)
    expect(listReads).toBeGreaterThan(before)
  })

  it('removes an unpublished template after confirmation', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()

    await wrapper.vm.remove({ ...templateRecord, status: 0 })
    expect(http.calls.some((call) => String(call.url).includes('/remove/5'))).toBe(true)
  })

  it('toggles 启停 after confirmation and keeps the disabled state visible in the list', async () => {
    http.restore()
    const disabledRow = {
      ...templateRecord,
      status: 1,
      templateId: 7,
      templateEnabled: false,
      availableForInitiation: false,
      availabilityMessage: '审批模板已停用，暂不可发起',
    }
    http = installHttp((config) => {
      if (String(config.url).includes('/enabled/7')) return ok(null)
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) {
        return paged([disabledRow])
      }
      return ok(null)
    })
    const { pinia } = setupSession({
      permissions: ['process:template:edit'],
    })
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()

    expect(wrapper.vm.rows[0]).toMatchObject({
      templateEnabled: false,
      templateEnabledLabel: '停用',
      canToggleEnabled: true,
      availabilityMessage: '审批模板已停用，暂不可发起',
    })
    expect(wrapper.vm.enabledToggleLabel(wrapper.vm.rows[0])).toBe('启用')

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    expect(await wrapper.vm.toggleEnabled(wrapper.vm.rows[0])).toBe(false)
    expect(http.calls.some((call) => String(call.url).includes('/enabled/7'))).toBe(false)

    confirmMock.mockResolvedValueOnce('confirm')
    expect(await wrapper.vm.toggleEnabled(wrapper.vm.rows[0])).toBe(true)
    expect(confirmMock.mock.calls.at(-1)[0]).toContain('确认启用')
    const toggleCall = http.calls.find(
      (call) => call.method === 'put' && String(call.url).includes('/enabled/7'),
    )
    expect(toggleCall).toBeTruthy()
    expect(
      typeof toggleCall.data === 'string' ? JSON.parse(toggleCall.data) : toggleCall.data,
    ).toEqual({ enabled: true })
    expect(
      messageMock.mock.calls.some(
        (call) => call[0] && call[0].type === 'success' && call[0].message === '模板已启用',
      ),
    ).toBe(true)
  })

  it('does not report success when toggling 启停 fails', async () => {
    http.restore()
    http = installHttp((config) => {
      if (String(config.url).includes('/enabled/5')) throw new Error('暂不可发起，需核实原审批内容')
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) {
        return paged([{ ...templateRecord, status: 1, templateId: 5, templateEnabled: false }])
      }
      return ok(null)
    })
    const { pinia } = setupSession({ permissions: ['process:template:edit'] })
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()
    confirmMock.mockResolvedValueOnce('confirm')

    expect(await wrapper.vm.toggleEnabled(wrapper.vm.rows[0])).toBe(false)
    expect(
      messageMock.mock.calls.some(
        (call) => call[0] && call[0].type === 'success' && call[0].message === '模板已启用',
      ),
    ).toBe(false)
  })

  it('shows historical version form, steps and approver rules and restores a historical version into a new draft', async () => {
    http.restore()
    const designV1 = JSON.stringify({
      version: 1,
      nodes: [
        {
          id: 'node_1',
          type: 'APPROVAL',
          name: '部门负责人审批',
          approver: { sourceType: 'DEPT_LEADER' },
          position: { x: 0, y: 0 },
        },
      ],
    })
    const designV2 = JSON.stringify({
      version: 1,
      nodes: [
        {
          id: 'node_2',
          type: 'APPROVAL',
          name: '财务审批',
          approver: { sourceType: 'ROLE', targetId: 821 },
          position: { x: 0, y: 0 },
        },
      ],
    })
    const historyRow = {
      id: 13,
      templateId: 7,
      name: '历史恢复模板',
      processTypeId: 2,
      status: 1,
      currentVersion: true,
      templateEnabled: true,
      versionNo: 3,
      processSource: 'VISUAL',
      formProps: '[]',
      formOptions: '{}',
      versions: [
        {
          id: 11,
          versionNo: 1,
          status: 1,
          currentVersion: false,
          processSource: 'VISUAL',
          formProps: '[{"field":"reason","title":"事由"}]',
          formOptions: '{}',
          designDefinition: designV1,
          approverRules: [],
        },
        {
          id: 12,
          versionNo: 2,
          status: 1,
          currentVersion: false,
          processSource: 'VISUAL',
          formProps: '[{"field":"amount","title":"金额"}]',
          formOptions: '{"form":{"labelWidth":"120px"}}',
          designDefinition: designV2,
          approverRules: [{ taskDefinitionKey: 'node_2', sourceType: 'ROLE', targetId: 821 }],
        },
        {
          id: 13,
          versionNo: 3,
          status: 1,
          currentVersion: true,
          processSource: 'VISUAL',
          formProps: '[]',
          formOptions: '{}',
          designDefinition: designV1,
          approverRules: [],
        },
      ],
    }
    http = installHttp((config) => {
      if (String(config.url).includes('/template/7/restore/12')) {
        return ok({ id: 14, versionNo: 4, status: 0 })
      }
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) return paged([historyRow])
      return ok(null)
    })
    const { pinia } = setupSession({ permissions: ['process:template:edit'] })
    const router = testRouter()
    await router.push('/')
    await router.isReady()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, router))
    await flushPromises()

    wrapper.vm.show(wrapper.vm.rows[0])
    expect(wrapper.vm.previewVersions.map((version) => version.versionStateLabel)).toEqual([
      '历史已发布',
      '历史已发布',
      '当前生效',
    ])
    wrapper.vm.selectVersion(wrapper.vm.previewVersions[1])
    expect(wrapper.vm.previewVersionDetail).toMatchObject({
      versionLabel: 'V2',
      versionStateLabel: '历史已发布',
      processSourceLabel: '可视化设计',
    })
    expect(wrapper.vm.previewVersionDetail.steps).toEqual([
      {
        key: 'node_2',
        name: '财务审批',
        kindLabel: '审批节点',
        approverLabel: '角色（#821）',
      },
    ])
    expect(wrapper.vm.previewVersionDetail.approverRules).toEqual([
      { nodeKey: 'node_2', nodeName: '财务审批', sourceLabel: '角色', targetLabel: '#821' },
    ])
    expect(wrapper.vm.previewRule).toEqual([{ field: 'amount', title: '金额' }])
    expect(wrapper.vm.canRestoreFromVersion(wrapper.vm.previewVersions[1])).toBe(true)
    expect(wrapper.vm.canRestoreFromVersion(wrapper.vm.previewVersions[2])).toBe(false)

    confirmMock.mockResolvedValueOnce('confirm')
    const restored = await wrapper.vm.restoreFromVersion(wrapper.vm.previewVersions[1])
    await flushPromises()
    expect(restored).toBe(true)
    expect(
      http.calls.some(
        (call) => call.method === 'post' && String(call.url).includes('/template/7/restore/12'),
      ),
    ).toBe(true)
    expect(confirmMock.mock.calls.at(-1)[0]).toContain('V2')
    expect(router.currentRoute.value.path).toBe(PATHS.PROCESS_SET_TEMPLATE_SET)
    expect(router.currentRoute.value.query.id).toBe('14')
    wrapper.unmount()
  })

  it('compares any two visual versions and shows a text summary with a before/after table', async () => {
    http.restore()
    const compareRow = {
      id: 12,
      templateId: 7,
      name: '版本对比模板',
      processTypeId: 2,
      status: 1,
      currentVersion: true,
      templateEnabled: true,
      versionNo: 2,
      processSource: 'VISUAL',
      formProps: '[]',
      formOptions: '{}',
      versions: [
        {
          id: 11,
          versionNo: 1,
          status: 1,
          currentVersion: false,
          processSource: 'VISUAL',
          formProps: '[]',
          formOptions: '{}',
        },
        {
          id: 12,
          versionNo: 2,
          status: 1,
          currentVersion: true,
          processSource: 'VISUAL',
          formProps: '[]',
          formOptions: '{}',
        },
        {
          id: 13,
          versionNo: 3,
          status: 1,
          currentVersion: false,
          processSource: 'UPLOAD',
          formProps: '[]',
          formOptions: '{}',
        },
      ],
    }
    http = installHttp((config) => {
      if (String(config.url).includes('/versionDiff/7/11/12')) {
        return ok({
          templateId: 7,
          baselineVersionId: 11,
          baselineVersionNo: 1,
          candidateVersionId: 12,
          candidateVersionNo: 2,
          firstPublish: false,
          hasChanges: true,
          summary:
            '与 V1 相比：条件 1 项、审批方式 1 项、办理时限 1 项、备用审批人 1 项、表单 1 项',
          items: [
            {
              category: 'CONDITION',
              changeType: 'CHANGED',
              message: '条件阈值变化：条件分支节点[金额分流]分支[大额]',
              nodeId: 'cond_1',
              branchId: 'branch_1',
              before: '报销金额(amount) 大于 5000',
              after: '报销金额(amount) 大于 10000',
            },
            {
              category: 'APPROVAL_MODE',
              changeType: 'CHANGED',
              message: '审批方式变化：审批节点[财务审批]从「或签」改为「会签」',
              before: '或签',
              after: '会签',
            },
            {
              category: 'TIME_LIMIT',
              changeType: 'CHANGED',
              message: '办理时限变化：审批节点[财务审批]从「不限时」改为「24 小时」',
              before: '不限时',
              after: '24 小时',
            },
            {
              category: 'BACKUP_APPROVER',
              changeType: 'CHANGED',
              message: '备用审批人变化：审批节点[财务审批]从「未配置」改为「指定人员（小叶）」',
              before: '未配置',
              after: '指定人员（小叶）',
            },
            {
              category: 'FORM',
              changeType: 'CHANGED',
              message: '表单字段[报销金额(amount)]由必填改为选填',
              before: 'true',
              after: 'false',
            },
          ],
        })
      }
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) return paged([compareRow])
      return ok(null)
    })
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.show(wrapper.vm.rows[0])
    expect(wrapper.vm.versionCompareChoices.map((version) => String(version.id))).toEqual([
      '11',
      '12',
    ])
    expect(wrapper.vm.versionCompareBaselineId).toBe('12')
    expect(wrapper.vm.versionCompareCandidateId).toBe('11')
    expect(wrapper.vm.canCompareVersions).toBe(true)

    wrapper.vm.versionCompareBaselineId = '11'
    wrapper.vm.versionCompareCandidateId = '12'
    await wrapper.vm.compareSelectedVersions()
    await flushPromises()

    const compareCall = http.calls.find((call) => String(call.url).includes('/versionDiff/7/11/12'))
    expect(compareCall).toBeTruthy()
    expect(compareCall.method).toBe('get')
    expect(wrapper.vm.versionCompareDiff.summary).toContain('与 V1 相比')
    expect(wrapper.vm.versionCompareRows[0]).toMatchObject({
      categoryLabel: '条件',
      changeTypeLabel: '修改',
      before: '报销金额(amount) 大于 5000',
      after: '报销金额(amount) 大于 10000',
    })
    const text = wrapper.text()
    expect(text).toContain('版本比较')
    expect(text).toContain('与 V1 相比：条件 1 项、审批方式 1 项')
    expect(text).toContain('变更前')
    expect(text).toContain('变更后')
    expect(text).toContain('报销金额(amount) 大于 5000')
    expect(text).toContain('报销金额(amount) 大于 10000')
    expect(text).toContain('审批方式')
    expect(text).toContain('会签')
    expect(text).toContain('办理时限')
    expect(text).toContain('24 小时')
    expect(text).toContain('备用审批人')
    expect(text).toContain('指定人员（小叶）')
    expect(text).toContain('表单字段[报销金额(amount)]由必填改为选填')
    expect(http.calls.some((call) => ['post', 'put', 'delete'].includes(call.method))).toBe(false)
    wrapper.unmount()
  })

  it('shows the server refusal reason when a historical version cannot be restored', async () => {
    http.restore()
    const historyRow = {
      id: 12,
      templateId: 7,
      name: '历史拒绝模板',
      processTypeId: 2,
      status: 1,
      currentVersion: true,
      templateEnabled: true,
      versionNo: 2,
      processSource: 'VISUAL',
      formProps: '[]',
      formOptions: '{}',
      versions: [
        {
          id: 11,
          versionNo: 1,
          status: 1,
          currentVersion: false,
          processSource: 'VISUAL',
          formProps: '[]',
          formOptions: '{}',
        },
        {
          id: 12,
          versionNo: 2,
          status: 1,
          currentVersion: true,
          processSource: 'VISUAL',
          formProps: '[]',
          formOptions: '{}',
        },
      ],
    }
    http = installHttp((config) => {
      if (String(config.url).includes('/template/7/restore/11')) {
        throw new Error('已有未发布版本，请先编辑或删除')
      }
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) return paged([historyRow])
      return ok(null)
    })
    const { pinia } = setupSession({ permissions: ['process:template:edit'] })
    const router = testRouter()
    await router.push('/')
    await router.isReady()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, router))
    await flushPromises()

    wrapper.vm.show(wrapper.vm.rows[0])
    confirmMock.mockResolvedValueOnce('confirm')
    const restored = await wrapper.vm.restoreFromVersion(wrapper.vm.previewVersions[0])
    await flushPromises()
    expect(restored).toBe(false)
    expect(
      messageMock.error.mock.calls.some((call) => call[0] === '已有未发布版本，请先编辑或删除'),
    ).toBe(true)
    expect(router.currentRoute.value.path).toBe('/')
    wrapper.unmount()
  })

  it('warns that publishing a disabled template stays disabled', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()
    wrapper.vm.openPublish({
      ...templateRecord,
      status: 0,
      templateEnabled: false,
    })
    expect(wrapper.vm.publishDisabledHint).toContain('仍保持停用')
    wrapper.vm.publishNote = '调整报销制度'
    await wrapper.vm.submitPublish()
    await flushPromises()

    expect(
      messageMock.success.mock.calls.some((call) => call[0] === '发布成功，模板仍为停用状态'),
    ).toBe(true)
  })

  it('opens a publish dialog requiring a release note and submits it', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()
    wrapper.vm.openPublish({ ...templateRecord, status: 0 })
    expect(wrapper.vm.publishVisible).toBe(true)
    expect(wrapper.vm.publishNoteError).toBe('发布说明不能为空')
    wrapper.vm.publishNote = '调整报销制度'
    await flushPromises()
    expect(wrapper.vm.publishNoteError).toBe('')
    await wrapper.vm.submitPublish()
    await flushPromises()
    const publishCall = http.calls.find((call) => String(call.url).includes('/publish/5'))
    expect(publishCall).toBeTruthy()
    expect(JSON.parse(String(publishCall.data))).toEqual({
      revision: 2,
      releaseNote: '调整报销制度',
    })
    expect(wrapper.vm.publishVisible).toBe(false)
    expect(messageMock.success.mock.calls.some((call) => call[0] === '发布成功')).toBe(true)
  })

  it('loads the uploaded package structure report in the version detail dialog', async () => {
    http.restore()
    const report = {
      analysisScope: 'STRUCTURAL',
      execution: {
        analysisScope: 'STRUCTURAL',
        structuralAnalysisOnly: true,
        executabilityUnaffected: true,
        executabilityBasis: 'ORIGINAL_UPLOAD_AND_PUBLISH_RULES',
        note: '本报告仅分析流程包结构与可视化设计器表达限制，不改变实际可执行性。',
      },
      processDefinitionKey: 'parallelTimer',
      processName: '并行与定时器样例',
      approvalNodes: [],
      conditionBranches: [],
      parallelStructures: [],
      unsupportedNodes: [
        {
          nodeId: 'timerWait',
          nodeName: '等待一小时',
          nodeType: 'intermediateCatchEvent',
          category: 'TIMER',
          reason: '可视化设计器不支持定时器事件（timer），不能自动转换。',
        },
      ],
      limitations: [],
      summary: {
        approvalNodeCount: 0,
        conditionBranchCount: 0,
        parallelStructureCount: 0,
        unsupportedNodeCount: 1,
        designerExpressible: false,
      },
    }
    const uploadRow = {
      id: 21,
      templateId: 7,
      name: '上传流程模板',
      processTypeId: 2,
      status: 1,
      currentVersion: true,
      templateEnabled: true,
      versionNo: 1,
      processSource: 'UPLOAD',
      formProps: '[]',
      formOptions: '{}',
      versions: [
        {
          id: 21,
          versionNo: 1,
          status: 1,
          currentVersion: true,
          processSource: 'UPLOAD',
          formProps: '[]',
          formOptions: '{}',
        },
      ],
    }
    http = installHttp((config) => {
      if (String(config.url).includes('/packageReport/21')) return ok(report)
      if (/\/processTemplate\/\d+\/\d+$/.test(String(config.url))) return paged([uploadRow])
      return ok(null)
    })
    const { pinia } = setupSession()
    const wrapper = mount(ProcessTemplate, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.show(wrapper.vm.rows[0])
    await flushPromises()
    expect(
      http.calls.some(
        (call) =>
          call.method === 'get' && call.url === '/admin/process/processTemplate/packageReport/21',
      ),
    ).toBe(true)
    expect(wrapper.vm.packageReportStatus).toBe('ready')
    expect(wrapper.vm.packageReport.processDefinitionKey).toBe('parallelTimer')
    expect(wrapper.text()).toContain('流程包结构分析')
    expect(wrapper.text()).toContain('实际可执行性')
    expect(wrapper.text()).toContain('等待一小时')
    expect(wrapper.text()).toContain('可视化设计器不支持定时器事件（timer），不能自动转换。')
    wrapper.unmount()
  })
})

describe('SysMenu list page', () => {
  it('renders menu actions only with their permission codes', async () => {
    const denied = mount(SysMenu, observeMount(setupSession().pinia, testRouter()))
    await flushPromises()
    const deniedLabels = denied.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '添加下级', '编辑', '删除']) {
      expect(deniedLabels).not.toContain(label)
    }
    denied.unmount()

    const granted = setupSession({
      permissions: ['system:menu:add', 'system:menu:edit', 'system:menu:remove'],
    })
    const wrapper = mount(SysMenu, observeMount(granted.pinia, testRouter()))
    await flushPromises()
    const labels = wrapper.findAll('button').map((node) => node.text().trim())
    for (const label of ['新建', '添加下级', '编辑', '删除']) {
      expect(labels).toContain(label)
    }
    wrapper.unmount()
  })

  it('loads the menu tree and creates child nodes', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    expect(sysMenuApi.findNodes).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.treeStatus).toBe('ready')
    expect(wrapper.vm.menuTree).toHaveLength(1)

    wrapper.vm.openCreate()
    expect(wrapper.vm.typeLocked).toBe(false)

    wrapper.vm.openCreate({ id: 1, name: '系统管理', type: 0 })
    expect(wrapper.vm.typeLocked).toBe(true)
    expect(wrapper.vm.form.parentId).toBe(1)

    wrapper.vm.openEdit({ id: 1, name: '系统管理', type: 0, path: '/system' })
    expect(wrapper.vm.typeLocked).toBe(true)
    expect(wrapper.vm.form.id).toBe(1)
  })

  it('saves, deletes, and reloads the tree', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openEdit({ id: 1, name: '系统管理', type: 0, path: '/system' })
    await wrapper.vm.save()
    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalled()
    expect(messageMock).toHaveBeenCalledWith({
      message: '操作成功',
      type: 'success',
      duration: 3000,
    })
    expect(wrapper.vm.dialogVisible).toBe(false)

    await wrapper.vm.remove(1)
    expect(sysMenuApi.removeById).toHaveBeenCalledWith(1)
    expect(sysMenuApi.findNodes).toHaveBeenCalledTimes(3)
  })

  it('clears hidden path/component when switching the dialog to a button and saves cleanly', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form.name = '新增用户'
    wrapper.vm.form.path = '/system/x'
    wrapper.vm.form.component = 'system/x'

    const typeGroup = wrapper
      .findAllComponents({ name: 'ElRadioGroup' })
      .find((group) => group.props('modelValue') === 0)
    typeGroup.vm.$emit('change', 2)
    await flushPromises()

    expect(wrapper.vm.form).toMatchObject({ type: 2, path: '', component: '' })

    wrapper.vm.parentType = 1
    wrapper.vm.form.parentId = 11
    wrapper.vm.form.perms = 'system:user:add'
    await wrapper.vm.save()
    await flushPromises()

    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalledWith(
      expect.objectContaining({
        type: 2,
        name: '新增用户',
        path: '',
        component: '',
        perms: 'system:user:add',
      }),
    )
  })

  it('requires a name and perms before saving a button row', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openCreate({ id: 2, name: '用户管理', type: 1, path: '/system/sysUser' })
    await flushPromises()
    expect(wrapper.vm.form.type).toBe(2)
    expect(wrapper.vm.typeLabel(2)).toBe('按钮')
    await wrapper.vm.save()
    // Element Plus 用 100ms debounce 决定错误是否上屏：推进假时钟过 debounce 再断言。
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysMenuApi.saveOrUpdate).not.toHaveBeenCalled()
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toEqual([
      '菜单名称不能为空',
      '按钮权限标识不能为空',
    ])

    wrapper.vm.form.name = '新增用户'
    wrapper.vm.form.perms = 'system:user:add'
    await wrapper.vm.save()
    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalledWith(
      expect.objectContaining({ type: 2, name: '新增用户', perms: 'system:user:add' }),
    )
    expect(wrapper.vm.dialogVisible).toBe(false)
  })

  it('mirrors server menu validation: path/component required and buttons need a page parent', async () => {
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form.name = '系统管理'
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysMenuApi.saveOrUpdate).not.toHaveBeenCalled()
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toContain(
      '路由地址不能为空',
    )

    wrapper.vm.form.type = 0
    wrapper.vm.form.path = '/system'
    await wrapper.vm.save()
    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalledTimes(1)

    wrapper.vm.openCreate({ id: 1, name: '系统管理', type: 0, path: '/system' })
    await flushPromises()
    expect(wrapper.vm.form).toMatchObject({ type: 1, path: '', component: '' })
    wrapper.vm.form.name = '用户管理'
    wrapper.vm.form.path = 'sysUser'
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toContain(
      '类型为菜单时组件路径不能为空',
    )

    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form.type = 2
    wrapper.vm.form.name = '根按钮'
    wrapper.vm.form.perms = 'system:root:add'
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(sysMenuApi.saveOrUpdate).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('.el-form-item__error').map((node) => node.text())).toContain(
      '按钮必须挂在页面下',
    )
  })

  it('reports a failed tree read and recovers on retry', async () => {
    sysMenuApi.findNodes.mockRejectedValueOnce(new Error('服务不可用'))
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    expect(wrapper.vm.treeStatus).toBe('failed')
    expect(wrapper.vm.treeError).toBe('服务不可用')

    wrapper.vm.fetchTree()
    await flushPromises()
    expect(wrapper.vm.treeStatus).toBe('ready')
  })

  it('ignores a late tree read that a newer reload superseded', async () => {
    let resolveFirst
    const first = new Promise((resolve) => {
      resolveFirst = resolve
    })
    sysMenuApi.findNodes
      .mockReturnValueOnce(first)
      .mockResolvedValueOnce(ok([{ id: 2, name: '新菜单', type: 0, path: '/new', children: [] }]))
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.fetchTree()
    await flushPromises()
    expect(wrapper.vm.menuTree[0].name).toBe('新菜单')

    resolveFirst(ok([{ id: 1, name: '旧菜单', type: 0, path: '/old', children: [] }]))
    await flushPromises()
    expect(wrapper.vm.menuTree[0].name).toBe('新菜单')
    expect(wrapper.vm.treeStatus).toBe('ready')
  })

  it('keeps the dialog open and stops saving when the write fails', async () => {
    sysMenuApi.saveOrUpdate.mockRejectedValueOnce(new Error('拒绝'))
    const { pinia } = setupSession()
    const wrapper = mount(SysMenu, observeMount(pinia, testRouter()))
    await flushPromises()

    wrapper.vm.openEdit({ id: 1, name: '系统管理', type: 0, path: '/system' })
    await wrapper.vm.save()
    expect(wrapper.vm.saving).toBe(false)
    expect(wrapper.vm.dialogVisible).toBe(true)

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await wrapper.vm.remove(1)
    expect(sysMenuApi.removeById).not.toHaveBeenCalled()
  })
})
