import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'

const { messageMock, confirmMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), { error: vi.fn(), success: vi.fn(), close: vi.fn() }),
  confirmMock: vi.fn(),
}))

vi.mock('element-plus', () => ({
  ElMessage: messageMock,
  ElMessageBox: { confirm: confirmMock, close: vi.fn() },
}))

import { RecognitionFailure } from '@/recognition'
import { PATHS } from '@/router/paths'
import { WORK_LIST_KINDS } from '@/router/paths'
import { getDefaultPostLoginRoute } from '@/navigation/constants'
import Login from '@/views/login/index.vue'
import WorkListPage from '@/views/work/WorkListPage.vue'
import WorkStart from '@/views/work/start/index.vue'
import {
  XSS_PAYLOAD,
  createTestRouter,
  fakeRecognition,
  installHttp,
  mountOptions,
  ok,
  paged,
  setupSession,
} from '../support/harness'

const workRecord = {
  id: 'p-1',
  taskId: 't-1',
  title: '张三的请假',
  name: '张三',
  processTypeName: '请假审批',
  createTime: '2026-01-02 10:00:00',
  status: 1,
  formValues: JSON.stringify({ formShowData: { days: 2, reason: '家中有事' } }),
}

function workRouter() {
  return createTestRouter([
    {
      path: PATHS.WORK_PENDING,
      component: WorkListPage,
      meta: { workListKind: WORK_LIST_KINDS.PENDING },
    },
    {
      path: PATHS.WORK_PROCESSED,
      component: WorkListPage,
      meta: { workListKind: WORK_LIST_KINDS.PROCESSED },
    },
    { path: PATHS.WORK_STARTED, component: { template: '<div />' } },
    { path: PATHS.WORKBENCH, component: { template: '<div />' } },
    { path: '/login', component: { template: '<div />' } },
    { path: '/work/start/:processTemplateId', component: { template: '<div />' } },
  ])
}

let http
beforeEach(() => {
  vi.clearAllMocks()
  messageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  http = installHttp((config) => {
    const url = config.url || ''
    if (/findPending|findProcessed/.test(url)) return paged([workRecord])
    if (url.includes('/admin/process/findStartable')) {
      return ok([
        {
          id: 2,
          name: '请假',
          processTemplateList: [
            { id: 5, name: '请假模板', status: 1, iconUrl: '/icon.png' },
            { id: 6, name: '未发布模板', status: 0 },
          ],
        },
      ])
    }
    if (url.includes('/admin/system/index/login')) {
      return ok({ token: 'token', refreshToken: 'refresh' })
    }
    return ok(null)
  })
})

afterEach(() => http.restore())

describe('WorkListPage', () => {
  it('presents the list for the route kind and opens a detail', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_PENDING)
    await router.isReady()
    const wrapper = mount(WorkListPage, mountOptions(pinia, router))
    await flushPromises()

    expect(wrapper.vm.definition.title).toBeTruthy()
    expect(wrapper.vm.rows[0]).toMatchObject({
      title: '张三的请假',
      statusLabel: '审批中',
      relationLabel: expect.any(String),
    })

    const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
    wrapper.vm.openDetail(wrapper.vm.rows[0])
    await flushPromises()
    expect(push).toHaveBeenCalledWith('/work/pending/p-1/t-1')
  })

  it('待办行展示多个任务选择项并可分别进入对应任务详情（#597）', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/findPending/.test(url)) {
        return paged([
          {
            ...workRecord,
            pendingTasks: [
              { taskId: 't-1', taskName: '一审', actionKind: 'APPROVE', suspended: false },
              { taskId: 't-2', taskName: '二审', actionKind: 'APPROVE', suspended: true },
            ],
          },
        ])
      }
      return ok(null)
    })
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_PENDING)
    await router.isReady()
    const wrapper = mount(WorkListPage, mountOptions(pinia, router))
    await flushPromises()

    expect(wrapper.text()).toContain('一审')
    expect(wrapper.text()).toContain('二审')
    const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
    wrapper.vm.openTask(wrapper.vm.rows[0].pendingTasks[1])
    expect(push).toHaveBeenCalledWith('/work/pending/p-1/t-2')
  })

  it('任务选择按钮按 Enter 不冒泡打开主任务，行本身 Enter 仍打开主详情', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/findPending/.test(url)) {
        return paged([
          {
            ...workRecord,
            pendingTasks: [
              { taskId: 't-1', taskName: '一审', actionKind: 'APPROVE', suspended: false },
              { taskId: 't-2', taskName: '二审', actionKind: 'APPROVE', suspended: true },
            ],
          },
        ])
      }
      return ok(null)
    })
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_PENDING)
    await router.isReady()
    const wrapper = mount(WorkListPage, mountOptions(pinia, router))
    await flushPromises()

    const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
    const taskButton = wrapper.find('[aria-label="处理任务：二审"]')
    expect(taskButton.exists()).toBe(true)
    const taskEnter = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
    })
    taskButton.element.dispatchEvent(taskEnter)
    await flushPromises()
    expect(taskEnter.defaultPrevented).toBe(false)
    expect(push).not.toHaveBeenCalled()
    await taskButton.trigger('click')
    expect(push).toHaveBeenCalledWith('/work/pending/p-1/t-2')

    push.mockClear()
    const row = wrapper.find('article.work-list-item')
    const rowEnter = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
    })
    row.element.dispatchEvent(rowEnter)
    await flushPromises()
    expect(rowEnter.defaultPrevented).toBe(true)
    expect(push).toHaveBeenCalledWith('/work/pending/p-1/t-1')
  })

  it('shows a summary field that looks like HTML as text, never as markup', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/findPending/.test(url)) {
        return paged([
          {
            ...workRecord,
            formValues: JSON.stringify({ formShowData: { 请假原因: XSS_PAYLOAD } }),
          },
        ])
      }
      return ok(null)
    })
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_PENDING)
    await router.isReady()
    const wrapper = mount(WorkListPage, mountOptions(pinia, router))
    await flushPromises()

    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.text()).toContain(XSS_PAYLOAD)
  })

  it('reopens the list when the route kind changes', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_PENDING)
    await router.isReady()
    const wrapper = mount(WorkListPage, mountOptions(pinia, router))
    await flushPromises()
    const pendingTitle = wrapper.vm.definition.title

    await router.push(PATHS.WORK_PROCESSED)
    await flushPromises()

    expect(wrapper.vm.definition.title).not.toBe(pendingTitle)
    expect(http.calls.some((call) => String(call.url).includes('findProcessed'))).toBe(true)
  })
})

describe('WorkStart page', () => {
  it('renders startable groups and opens the apply page', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(PATHS.WORK_STARTED)
    await router.isReady()
    const wrapper = mount(WorkStart, mountOptions(pinia, router))
    await flushPromises()

    expect(wrapper.vm.loading).toBe(false)
    expect(wrapper.vm.groups).toHaveLength(1)
    expect(wrapper.vm.groups[0].templates).toHaveLength(1)

    wrapper.vm.openApply(undefined)
    await flushPromises()
    expect(router.currentRoute.value.path).toBe(PATHS.WORK_STARTED)

    wrapper.vm.openApply(5)
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/work/start/5')
  })
})

describe('Login page', () => {
  function formStub(valid = true) {
    return defineComponent({
      name: 'ElForm',
      setup(_, { slots, expose }) {
        expose({
          validate(callback) {
            callback(valid)
          },
        })
        return () => h('form', slots.default ? slots.default() : [])
      },
    })
  }

  function mountLogin(pinia, router, valid = true) {
    const options = mountOptions(pinia, router)
    options.global.stubs['el-form'] = formStub(valid)
    return mount(Login, options)
  }

  it('reads the redirect, validates, logs in, and navigates', async () => {
    const { pinia, recognition } = setupSession({
      recognition: fakeRecognition({ establish: vi.fn() }),
    })
    const router = workRouter()
    await router.push('/login?redirect=/work/start')
    await router.isReady()
    const wrapper = mountLogin(pinia, router)
    await flushPromises()

    expect(wrapper.vm.redirect).toBe('/work/start')

    wrapper.vm.loginForm.username = 'alice'
    wrapper.vm.loginForm.password = '111111'
    await wrapper.vm.handleLogin()
    await flushPromises()

    expect(http.calls.some((call) => String(call.url).includes('/index/login'))).toBe(true)
    expect(recognition.establish).toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/work/start')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('falls back to the default route when no redirect is present', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push('/login')
    await router.isReady()
    const wrapper = mountLogin(pinia, router)
    await flushPromises()

    expect(wrapper.vm.redirect).toBeUndefined()

    await wrapper.vm.handleLogin()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe(getDefaultPostLoginRoute())
  })

  it('keeps query and hash from the login redirect target', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(`/login?redirect=${encodeURIComponent('/work/pending?page=2#row-3')}`)
    await router.isReady()
    const wrapper = mountLogin(pinia, router)
    await flushPromises()

    expect(wrapper.vm.redirect).toBe('/work/pending?page=2#row-3')

    await wrapper.vm.handleLogin()
    await flushPromises()

    expect(router.currentRoute.value.path).toBe(PATHS.WORK_PENDING)
    expect(router.currentRoute.value.query).toEqual({ page: '2' })
    expect(router.currentRoute.value.hash).toBe('#row-3')
  })

  it('falls back to 工作台 for an open redirect target', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push(`/login?redirect=${encodeURIComponent('//evil.example/steal')}`)
    await router.isReady()
    const wrapper = mountLogin(pinia, router)
    await flushPromises()

    await wrapper.vm.handleLogin()
    await flushPromises()

    expect(router.currentRoute.value.path).toBe(getDefaultPostLoginRoute())
  })

  it('does not call the API when validation fails', async () => {
    const { pinia } = setupSession()
    const router = workRouter()
    await router.push('/login')
    await router.isReady()
    const wrapper = mountLogin(pinia, router, false)
    await flushPromises()

    await wrapper.vm.handleLogin()
    expect(http.calls.some((call) => String(call.url).includes('/admin/system/index/login'))).toBe(
      false,
    )
    expect(wrapper.vm.loading).toBe(false)
  })

  it('reports login failures except a superseded recognition', async () => {
    const failing = vi.fn(() => {
      throw new Error('密码错误')
    })
    const { pinia, recognition } = setupSession({
      recognition: fakeRecognition({ establish: failing }),
    })
    const router = workRouter()
    await router.push('/login')
    await router.isReady()
    const wrapper = mountLogin(pinia, router)
    await flushPromises()

    await wrapper.vm.handleLogin()
    await flushPromises()
    expect(wrapper.find('.login-error').text()).toContain('密码错误')
    expect(messageMock.error).not.toHaveBeenCalled()
    expect(wrapper.vm.loading).toBe(false)

    recognition.establish = vi.fn(() => {
      throw new RecognitionFailure('superseded', '已被新的登录取代')
    })
    await wrapper.vm.handleLogin()
    await flushPromises()
    expect(wrapper.find('.login-error').exists()).toBe(false)
    expect(messageMock.error).not.toHaveBeenCalled()
  })
})
