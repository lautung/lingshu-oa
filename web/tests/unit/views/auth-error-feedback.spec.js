import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import ElementPlus from 'element-plus'

import { PATHS } from '@/router/paths'
import LoginPage from '@/views/login/index.vue'
import ProfilePage from '@/views/profile/index.vue'
import RegisterPage from '@/views/register/index.vue'
import {
  createTestRouter,
  fakeRecognition,
  installHttp,
  ok,
  setupSession,
} from '../support/harness'

const routes = [
  { path: PATHS.LOGIN, component: { template: '<div />' } },
  { path: PATHS.REGISTER, component: { template: '<div />' } },
  { path: PATHS.WORKBENCH, component: { template: '<div />' } },
  { path: PATHS.PROFILE, component: { template: '<div />' } },
]

let http

afterEach(() => {
  http?.restore()
  http = undefined
})

/** 记录请求层会弹的全局错误，用来证明页面只保留自己的行内提示。 */
function recordingRecognition(notifications) {
  return fakeRecognition({
    reject: (context, error, notifyNormal) => {
      if (!context.silent && notifyNormal) notifications.push(error.message)
      throw error
    },
  })
}

async function mountAt(component, path, responder) {
  const notifications = []
  const recognition = recordingRecognition(notifications)
  http = installHttp(responder)
  const { pinia } = setupSession({ token: '', recognition })
  const router = createTestRouter(routes)
  await router.push(path)
  await router.isReady()
  const wrapper = mount(component, { global: { plugins: [pinia, router, ElementPlus] } })
  await flushPromises()
  return { wrapper, router, notifications }
}

function requestOf(url, method) {
  return http.calls.find(
    (call) => call.url === url && (method === undefined || call.method === method),
  )
}

describe('登录页错误反馈与短密码提交', () => {
  it('submits a short legacy password and shows the server failure inline once', async () => {
    const { wrapper, notifications } = await mountAt(LoginPage, PATHS.LOGIN, (config) => {
      if (config.url === '/admin/system/index/register/switch') return ok({ enabled: false })
      if (config.url === '/admin/system/index/login') {
        return { code: 201, message: '用户名或密码错误' }
      }
      throw new Error(`Unexpected request ${config.url}`)
    })

    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('alice')
    await inputs[1].setValue('123')
    await wrapper.find('.login-btn').trigger('click')
    await flushPromises()

    const loginCall = requestOf('/admin/system/index/login')
    expect(loginCall).toBeDefined()
    expect(JSON.parse(loginCall.data)).toEqual({ username: 'alice', password: '123' })
    expect(loginCall._notifyNormalErrors).toBe(false)
    expect(notifications).toEqual([])
    const error = wrapper.find('.login-error')
    expect(error.attributes('role')).toBe('alert')
    expect(error.text()).toBe('用户名或密码错误')
  })

  it('still blocks an empty password before calling the server', async () => {
    const { wrapper, notifications } = await mountAt(LoginPage, PATHS.LOGIN, (config) => {
      if (config.url === '/admin/system/index/register/switch') return ok({ enabled: false })
      throw new Error(`Unexpected request ${config.url}`)
    })

    await wrapper.findAll('input')[0].setValue('alice')
    await wrapper.find('.login-btn').trigger('click')
    await flushPromises()

    expect(requestOf('/admin/system/index/login')).toBeUndefined()
    expect(notifications).toEqual([])
  })

  it('keeps the register entry hidden quietly when the switch probe fails', async () => {
    const { wrapper, notifications } = await mountAt(LoginPage, PATHS.LOGIN, (config) => {
      if (config.url === '/admin/system/index/register/switch') throw new Error('network')
      throw new Error(`Unexpected request ${config.url}`)
    })

    expect(wrapper.find('.register-entry').exists()).toBe(false)
    expect(notifications).toEqual([])
    expect(requestOf('/admin/system/index/register/switch')._notifyNormalErrors).toBe(false)
  })
})

describe('注册页错误反馈', () => {
  it('keeps the server rejection inline with role=alert and suppresses the global toast', async () => {
    const { wrapper, notifications } = await mountAt(RegisterPage, PATHS.REGISTER, (config) => {
      if (config.url === '/admin/system/index/register/switch') return ok({ enabled: true })
      if (config.url === '/admin/system/index/register') {
        return { code: 201, message: '用户名已存在' }
      }
      throw new Error(`Unexpected request ${config.url}`)
    })

    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('reg-alice')
    await inputs[1].setValue('secret1')
    await inputs[2].setValue('secret1')
    await inputs[3].setValue('爱丽丝')
    await wrapper.find('.register-btn').trigger('click')
    await flushPromises()

    const submitCall = requestOf('/admin/system/index/register')
    expect(submitCall).toBeDefined()
    expect(submitCall._notifyNormalErrors).toBe(false)
    expect(notifications).toEqual([])
    const error = wrapper.find('.error-row')
    expect(error.attributes('role')).toBe('alert')
    expect(error.text()).toBe('用户名已存在')
    expect(requestOf('/admin/system/index/register/switch')._notifyNormalErrors).toBe(false)
  })
})

describe('个人中心错误反馈', () => {
  it('shows profile failures inline only and never triggers a duplicate global toast', async () => {
    const { wrapper, notifications } = await mountAt(ProfilePage, PATHS.PROFILE, (config) => {
      if (config.url === '/admin/system/profile' && config.method === 'get') {
        return ok({ username: 'alice', name: '爱丽丝', phone: '', avatar: '' })
      }
      if (config.url === '/admin/system/profile' && config.method === 'put') {
        return { code: 201, message: '用户不存在' }
      }
      throw new Error(`Unexpected request ${config.url}`)
    })

    expect(notifications).toEqual([])
    expect(requestOf('/admin/system/profile', 'get')._notifyNormalErrors).toBe(false)

    const nameInput = wrapper.findAll('input').find((input) => input.element.value === '爱丽丝')
    await nameInput.setValue('爱丽丝2')
    const saveButton = wrapper.findAll('button').find((button) => button.text() === '保存资料')
    await saveButton.trigger('click')
    await flushPromises()

    const putCall = requestOf('/admin/system/profile', 'put')
    expect(putCall).toBeDefined()
    expect(putCall._notifyNormalErrors).toBe(false)
    expect(JSON.parse(putCall.data)).toEqual({ name: '爱丽丝2', phone: '' })
    expect(notifications).toEqual([])
    const error = wrapper.findAll('.error-row').find((node) => node.text() === '用户不存在')
    expect(error).toBeDefined()
    expect(error.attributes('role')).toBe('alert')
  })
})
