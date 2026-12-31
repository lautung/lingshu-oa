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

describe('ProcessException page', () => {
  it('renders 改派 only for reassignable rows with the independent button point', async () => {
    const denied = mountPage([])
    await flushPromises()
    expect(denied.text()).toContain('请假申请')
    expect(denied.text()).toContain('无人可审阻断')
    expect(denied.findAll('button').map((node) => node.text().trim())).not.toContain('改派')
    denied.unmount()

    const granted = mountPage(['process:exception:reassign'])
    await flushPromises()
    expect(granted.findAll('button').map((node) => node.text().trim())).toContain('改派')
    expect(granted.vm.rows).toEqual([
      expect.objectContaining({ reassignable: true, handlerLabel: '张三' }),
      expect.objectContaining({ reassignable: false, exceptionTypeLabel: '无人可审阻断' }),
    ])
    expect(granted.text()).toContain('李四')
    expect(granted.vm.trailRows).toEqual([expect.objectContaining({ operateUser: '管理员' })])
    granted.unmount()
  })

  it('reassigns with required reason and refreshes the trail', async () => {
    const wrapper = mountPage(['process:exception:reassign'])
    await flushPromises()
    const row = wrapper.vm.rows.find((item) => item.reassignable)
    await wrapper.vm.openReassign(row)
    await flushPromises()

    expect(wrapper.vm.reassignVisible).toBe(true)
    expect(wrapper.vm.targets).toEqual([{ id: 5, name: '小叶' }])
    expect(http.calls.some((call) => (call.url || '').includes('/targets/12'))).toBe(true)

    // 缺少目标与原因时本地校验拦截，不发写请求。
    await wrapper.vm.confirmReassign()
    await flushPromises()
    expect(http.calls.some((call) => call.method === 'post')).toBe(false)

    wrapper.vm.form.targetUserId = 5
    wrapper.vm.form.reason = '  账号停用，改派小叶  '
    await flushPromises()
    await wrapper.vm.confirmReassign()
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
    expect(wrapper.vm.reassignVisible).toBe(false)
    const trailCalls = http.calls.filter((call) => (call.url || '').includes('/reassignments/'))
    expect(trailCalls.length).toBeGreaterThanOrEqual(2)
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
    const row = wrapper.vm.rows.find((item) => item.reassignable)
    await wrapper.vm.openReassign(row)
    await flushPromises()
    expect(wrapper.vm.reassignVisible).toBe(true)
    expect(wrapper.vm.targetError).toBe('改派目标加载失败，请重试')
  })
})
