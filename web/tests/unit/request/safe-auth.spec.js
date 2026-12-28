import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { mount } from '@vue/test-utils'

vi.mock('@/api/user', () => ({ openSafe: vi.fn() }))

import { openSafe } from '@/api/user'
import SafeAuthDialog from '@/request/SafeAuthDialog.vue'
import { clearSafeAuth, useSafeAuthStore } from '@/request/safe-auth'

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

beforeEach(() => {
  clearSafeAuth()
  setActivePinia(createPinia())
  vi.mocked(openSafe).mockReset()
})

it('并发两个 210 共用同一次弹窗：只验一次密码，两边都放行', async () => {
  const store = useSafeAuthStore()

  const first = store.request('resetPwd')
  const second = store.request('resetPwd')

  // 关键行为：只有一次弹窗（后到的 210 不会各自失败或叠出第二个输入框）
  expect(store.visible).toBe(true)

  store.password = '111111'
  vi.mocked(openSafe).mockResolvedValue({ code: 200, data: { safe: true, service: 'resetPwd' } })
  await store.submit()

  await expect(first).resolves.toBe(true)
  await expect(second).resolves.toBe(true)
  expect(openSafe).toHaveBeenCalledTimes(1)
  expect(store.visible).toBe(false)
})

it('用户取消：当前弹窗 resolve(false)，且之后的 210 能重新弹窗', async () => {
  const store = useSafeAuthStore()

  const first = store.request('resetPwd')
  store.cancel()
  await expect(first).resolves.toBe(false)
  expect(store.visible).toBe(false)

  // pending 已清空，新的 210 不该复用上一轮的 false
  const second = store.request('resetPwd')
  expect(store.visible).toBe(true)
  store.finish(true)
  await expect(second).resolves.toBe(true)
})

it('密码为空不提交，停在弹窗且不发请求', async () => {
  const store = useSafeAuthStore()
  const pending = store.request('resetPwd')

  store.password = ''
  await store.submit()

  expect(openSafe).not.toHaveBeenCalled()
  expect(store.error).toBe('请输入密码')
  expect(store.visible).toBe(true)

  store.cancel()
  await expect(pending).resolves.toBe(false)
})

it('openSafe 失败停在弹窗提示密码错误，不结算', async () => {
  const store = useSafeAuthStore()
  const pending = store.request('resetPwd')

  store.password = 'wrong'
  vi.mocked(openSafe).mockRejectedValue(new Error('201'))
  await store.submit()

  expect(store.error).toBe('密码错误')
  expect(store.visible).toBe(true)

  store.cancel()
  await expect(pending).resolves.toBe(false)
})

it('不同 service 并发：旧 pending 结算失败，新 service 重新弹窗校验', async () => {
  const store = useSafeAuthStore()
  const first = store.request('resetPwd')
  const second = store.request('sensitive-export')

  expect(store.visible).toBe(true)
  expect(store.service).toBe('sensitive-export')
  await expect(first).resolves.toBe(false)

  store.password = '222222'
  vi.mocked(openSafe).mockResolvedValue({
    code: 200,
    data: { safe: true, service: 'sensitive-export' },
  })
  await store.submit()
  await expect(second).resolves.toBe(true)
  expect(openSafe).toHaveBeenCalledTimes(1)
  expect(openSafe).toHaveBeenCalledWith('222222', 'sensitive-export')
})

it('清理 pending 会结算旧请求并复位弹窗状态', async () => {
  const store = useSafeAuthStore()
  const pending = store.request('resetPwd')
  store.password = '111111'

  clearSafeAuth()
  await expect(pending).resolves.toBe(false)
  expect(store.visible).toBe(false)
  expect(store.password).toBe('')
  expect(store.error).toBe('')

  const next = store.request('sensitive-export')
  expect(store.visible).toBe(true)
  store.finish(true)
  await expect(next).resolves.toBe(true)
})

it('弹窗卸载时结算未完成的二次认证请求', async () => {
  const store = useSafeAuthStore()
  const pending = store.request('resetPwd')
  const wrapper = mount(SafeAuthDialog, {
    global: { stubs: { 'el-dialog': true, 'el-button': true } },
  })

  wrapper.unmount()
  await expect(pending).resolves.toBe(false)
  expect(store.visible).toBe(false)
})

it('旧 openSafe 迟到成功不会结算新 service 的弹窗', async () => {
  const firstFlight = deferred()
  const secondFlight = deferred()
  vi.mocked(openSafe)
    .mockImplementationOnce(() => firstFlight.promise)
    .mockImplementationOnce(() => secondFlight.promise)
  const store = useSafeAuthStore()
  const first = store.request('resetPwd')
  store.password = '111111'
  const firstSubmit = store.submit()

  const second = store.request('sensitive-export')
  await expect(first).resolves.toBe(false)
  store.password = '222222'
  const secondSubmit = store.submit()

  firstFlight.resolve({ code: 200, data: { safe: true, service: 'resetPwd' } })
  await firstSubmit
  expect(store.visible).toBe(true)
  expect(store.service).toBe('sensitive-export')

  secondFlight.resolve({ code: 200, data: { safe: true, service: 'sensitive-export' } })
  await secondSubmit
  await expect(second).resolves.toBe(true)
  expect(store.visible).toBe(false)
})
