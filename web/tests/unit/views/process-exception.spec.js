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

import ElementPlus from 'element-plus'
import { hasPermi } from '@/permission'
import ProcessException from '@/views/config/processException/index.vue'
import { REASSIGN_TARGET_SEARCH_DEBOUNCE_MS } from '@/config/process-exception'
import { PATHS } from '@/router/paths'
import {
  createTestRouter,
  ensureDomApis,
  installHttp,
  ok,
  paged,
  setupSession,
} from '../support/harness'

ensureDomApis()

const exceptionRows = [
  {
    id: null,
    processId: 12,
    processCode: 'PC-12',
    title: '请假申请',
    applicantName: '小艾',
    processTemplateName: '请假模板',
    exceptionType: 'HANDLER_DISABLED',
    phase: 'TASK',
    taskId: 'task-1',
    taskKind: 'ENGINE',
    handlerUserId: 3,
    handlerUsername: 'zhangsan',
    handlerName: '张三',
    reason: '处理人账号已停用',
    reassignable: true,
    occurredAt: '2026-12-31 10:00:00',
  },
  {
    id: 8,
    processId: null,
    title: null,
    applicantName: '小艾',
    exceptionType: 'NO_APPROVER_BLOCKED',
    phase: 'START',
    nodeId: 'node_1',
    nodeName: '财务审批',
    reason: '第 1 步审批人无法解析（备用审批人：指定人员）',
    reassignable: false,
    occurredAt: '2026-12-31 09:00:00',
  },
]

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

const trailRows = [
  {
    id: 31,
    processId: 11,
    processCode: 'PC-11',
    title: '报销申请',
    applicantName: '小叶',
    previousUserName: '李四',
    targetUserName: '小叶',
    operateUser: '管理员',
    reason: '账号停用',
    createTime: '2026-12-30 10:00:00',
  },
]

function responder(config) {
  const url = config.url || ''
  if (url.includes('/reassignments/')) return paged(trailRows)
  if (url.includes('/targets/')) return ok([{ id: 5, name: '小叶' }])
  if (url.endsWith('/reassign')) return ok(null)
  if (+/\/admin\/process\/exception\/1\/10/.test(url)) return paged(exceptionRows)
  return ok(null)
}

let http

beforeEach(() => {
  vi.clearAllMocks()
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  http = installHttp(responder)
})

afterEach(() => {
  http.restore()
  document.body.innerHTML = ''
})

function mountPage(permissions = []) {
  const { pinia } = setupSession({ permissions })
  const router = createTestRouter([
    { path: PATHS.PROCESS_MGR_EXCEPTION, component: { template: '<div />' } },
  ])
  return mount(ProcessException, {
    global: { plugins: [pinia, router, ElementPlus], directives: { hasPermi } },
  })
}

function buttons(wrapper, text) {
  return wrapper.findAll('button').filter((button) => button.text().trim() === text)
}

async function openReassignDialog(wrapper) {
  const trigger = buttons(wrapper, '改派')[0]
  expect(trigger).toBeTruthy()
  await trigger.trigger('click')
  await flushPromises()
}

async function chooseTarget(wrapper, targetName) {
  const select = wrapper.findComponent({ name: 'ElSelect' })
  expect(select.exists()).toBe(true)
  await select.find('.el-select__wrapper').trigger('click')
  await flushPromises()
  const options = [...document.body.querySelectorAll('.el-select-dropdown__item')]
  const option = options.find((node) => node.textContent.includes(targetName))
  expect(option).toBeTruthy()
  option.click()
  await flushPromises()
}

describe('ProcessException page', () => {
  it('renders 改派 only for reassignable rows with the independent button point', async () => {
    const denied = mountPage([])
    await flushPromises()
    expect(denied.text()).toContain('请假申请')
    expect(denied.text()).toContain('无人可审阻断')
    expect(buttons(denied, '改派')).toHaveLength(0)
    denied.unmount()

    const granted = mountPage(['process:exception:reassign'])
    await flushPromises()
    expect(buttons(granted, '改派')).toHaveLength(1)
    const exceptionRowsDom = granted
      .findAll('.el-table__row')
      .filter((row) => row.text().includes('请假申请') || row.text().includes('无人可审阻断'))
    const reassignableRow = exceptionRowsDom.find((row) => row.text().includes('请假申请'))
    const blockedRow = exceptionRowsDom.find((row) => row.text().includes('无人可审阻断'))
    expect(reassignableRow.text()).toContain('张三')
    expect(reassignableRow.text()).toContain('改派')
    expect(blockedRow.text()).toContain('无人可审阻断')
    expect(blockedRow.text()).not.toContain('改派')
    expect(granted.text()).toContain('李四')
    expect(granted.text()).toContain('管理员')
    granted.unmount()
  })

  it('reassigns with required reason and refreshes the trail', async () => {
    const wrapper = mountPage(['process:exception:reassign'])
    await flushPromises()
    await openReassignDialog(wrapper)

    expect(http.calls.some((call) => (call.url || '').includes('/targets/12'))).toBe(true)

    // 缺少目标与原因时本地校验拦截，不发写请求。
    const confirm = buttons(wrapper, '确认改派')[0]
    expect(confirm).toBeTruthy()
    await confirm.trigger('click')
    await flushPromises()
    expect(http.calls.some((call) => call.method === 'post')).toBe(false)
    expect(wrapper.findAll('.el-form-item.is-error')).toHaveLength(2)

    await chooseTarget(wrapper, '小叶')
    await wrapper.find('textarea').setValue('  账号停用，改派小叶  ')
    await flushPromises()
    await confirm.trigger('click')
    await flushPromises()

    const post = http.calls.find((call) => call.method === 'post')
    expect(post.url).toBe('/admin/process/exception/reassign')
    expect(JSON.parse(post.data)).toEqual({
      processId: 12,
      taskId: 'task-1',
      targetUserId: 5,
      reason: '账号停用，改派小叶',
    })
    expect(confirmMock).toHaveBeenCalledWith(
      expect.stringContaining('已完成决定不会重置'),
      '提示',
      expect.any(Object),
    )
    const trailCalls = http.calls.filter((call) => (call.url || '').includes('/reassignments/'))
    expect(trailCalls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('keeps the dialog open when target loading fails', async () => {
    http.restore()
    http = installHttp((config) => {
      if ((config.url || '').includes('/targets/'))
        return { code: 201, message: '无权查看该审批异常', data: null }
      return responder(config)
    })
    const wrapper = mountPage(['process:exception:reassign'])
    await flushPromises()
    await openReassignDialog(wrapper)
    expect(wrapper.find('[role="alert"]').text()).toContain('改派目标加载失败，请重试')
    expect(buttons(wrapper, '确认改派')).toHaveLength(1)
    wrapper.unmount()
  })

  it('慢响应不覆盖后打开改派弹窗的候选与加载状态', async () => {
    const twoRows = [
      exceptionRows[0],
      {
        ...exceptionRows[0],
        id: 2,
        processId: 13,
        processCode: 'PC-13',
        title: '报销申请',
        taskId: 'task-2',
        handlerName: '王五',
        reason: '处理人不存在',
      },
    ]
    const pending = []
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/process/exception/1/10') return paged(twoRows)
      if (url.includes('/reassignments/')) return paged(trailRows)
      if (url.includes('/targets/')) {
        const request = deferred()
        pending.push({ url, ...request })
        return request.promise
      }
      return ok(null)
    })
    const wrapper = mountPage(['process:exception:reassign'])
    await flushPromises()
    expect(buttons(wrapper, '改派')).toHaveLength(2)
    await buttons(wrapper, '改派')[0].trigger('click')
    await flushPromises()
    expect(pending).toHaveLength(1)
    expect(pending[0].url).toContain('/targets/12')
    expect(wrapper.vm.targetLoading).toBe(true)

    // 取消关闭弹窗作废在途请求；随后打开另一行。
    await buttons(wrapper, '取消')[0].trigger('click')
    await flushPromises()
    expect(wrapper.vm.reassignVisible).toBe(false)
    expect(wrapper.vm.targetLoading).toBe(false)
    await buttons(wrapper, '改派')[1].trigger('click')
    await flushPromises()
    expect(pending).toHaveLength(2)
    expect(pending[1].url).toContain('/targets/13')

    pending[1].resolve(ok([{ id: 7, name: '王五目标' }]))
    await flushPromises()
    expect(wrapper.vm.targets).toEqual([{ id: 7, name: '王五目标' }])
    expect(wrapper.vm.targetLoading).toBe(false)

    pending[0].resolve(ok([{ id: 5, name: '小叶' }]))
    await flushPromises()
    expect(wrapper.vm.targets).toEqual([{ id: 7, name: '王五目标' }])
    expect(wrapper.vm.targetLoading).toBe(false)
    expect(wrapper.vm.targetError).toBe('')
    wrapper.unmount()
  })

  it('改派提交在途禁用取消，成功后不关闭随后打开的另一行弹窗', async () => {
    let reassignRequest
    const twoRows = [
      exceptionRows[0],
      {
        ...exceptionRows[0],
        id: 2,
        processId: 13,
        processCode: 'PC-13',
        title: '报销申请',
        taskId: 'task-2',
        handlerName: '王五',
        reason: '处理人不存在',
      },
    ]
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/process/exception/1/10') return paged(twoRows)
      if (url.includes('/reassignments/')) return paged(trailRows)
      if (url.includes('/targets/')) return ok([{ id: 5, name: '小叶' }])
      if (url.endsWith('/reassign')) {
        reassignRequest = deferred()
        return reassignRequest.promise
      }
      return ok(null)
    })
    const wrapper = mountPage(['process:exception:reassign'])
    await flushPromises()
    await openReassignDialog(wrapper)
    await chooseTarget(wrapper, '小叶')
    await wrapper.find('textarea').setValue('账号停用，改派小叶')
    await flushPromises()
    await buttons(wrapper, '确认改派')[0].trigger('click')
    await flushPromises()
    expect(reassignRequest).toBeTruthy()
    expect(wrapper.vm.reassigning).toBe(true)
    expect(buttons(wrapper, '取消')[0].attributes('disabled')).toBeDefined()

    // 模拟提交在途时弹窗被替换为另一行：成功响应不得把新弹窗关掉。
    wrapper.vm.reassignVisible = false
    await flushPromises()
    await wrapper.vm.openReassign(wrapper.vm.rows[1])
    await flushPromises()
    expect(wrapper.vm.reassignVisible).toBe(true)
    expect(wrapper.vm.currentRow.processId).toBe(13)
    reassignRequest.resolve(ok(null))
    await flushPromises()
    expect(wrapper.vm.reassignVisible).toBe(true)
    expect(wrapper.vm.currentRow.processId).toBe(13)
    wrapper.unmount()
  })

  it('改派目标远程搜索去抖并按请求序号忽略迟到响应', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      const targetRequests = []
      http.restore()
      http = installHttp((config) => {
        const url = config.url || ''
        if (url === '/admin/process/exception/1/10') return paged(exceptionRows)
        if (url.includes('/reassignments/')) return paged(trailRows)
        if (url.includes('/targets/')) {
          const request = deferred()
          targetRequests.push({ config, ...request })
          return request.promise
        }
        return ok(null)
      })
      const wrapper = mountPage(['process:exception:reassign'])
      await flushPromises()
      await openReassignDialog(wrapper)
      expect(targetRequests).toHaveLength(1)
      expect(targetRequests[0].config.params).toBeUndefined()
      targetRequests[0].resolve(ok([{ id: 5, name: '小叶' }]))
      await flushPromises()
      expect(wrapper.vm.targets).toEqual([{ id: 5, name: '小叶' }])

      const select = wrapper
        .findAllComponents({ name: 'ElSelect' })
        .find((item) => item.props('remote') === true)
      expect(select).toBeTruthy()
      expect(select.props('remoteMethod')).toBeTruthy()
      expect(select.props('debounce')).toBe(0)

      wrapper.vm.searchReassignTargets(' 叶 ')
      await flushPromises()
      expect(targetRequests).toHaveLength(1)
      await vi.advanceTimersByTimeAsync(REASSIGN_TARGET_SEARCH_DEBOUNCE_MS - 20)
      await flushPromises()
      expect(targetRequests).toHaveLength(1)
      await vi.advanceTimersByTimeAsync(20)
      await flushPromises()
      expect(targetRequests).toHaveLength(2)
      expect(targetRequests[1].config.params).toEqual({ keyword: '叶' })

      wrapper.vm.searchReassignTargets('王')
      await vi.advanceTimersByTimeAsync(REASSIGN_TARGET_SEARCH_DEBOUNCE_MS)
      await flushPromises()
      expect(targetRequests).toHaveLength(3)
      expect(targetRequests[2].config.params).toEqual({ keyword: '王' })
      targetRequests[2].resolve(ok([{ id: 8, name: '王五' }]))
      await flushPromises()
      expect(wrapper.vm.targets).toEqual([{ id: 8, name: '王五' }])
      expect(wrapper.vm.targetLoading).toBe(false)

      // 较早关键字的迟到响应不覆盖最新搜索结果。
      targetRequests[1].resolve(ok([{ id: 9, name: '叶新' }]))
      await flushPromises()
      expect(wrapper.vm.targets).toEqual([{ id: 8, name: '王五' }])
      expect(wrapper.vm.targetLoading).toBe(false)

      // 清空关键字立即恢复默认候选（不带 keyword，兼容既有行为）。
      wrapper.vm.searchReassignTargets('')
      await flushPromises()
      expect(targetRequests).toHaveLength(4)
      expect(targetRequests[3].config.params).toBeUndefined()
      targetRequests[3].resolve(
        ok([
          { id: 5, name: '小叶' },
          { id: 8, name: '王五' },
        ]),
      )
      await flushPromises()
      expect(wrapper.vm.targets).toHaveLength(2)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })
})
