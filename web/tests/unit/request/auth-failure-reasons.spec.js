import { AxiosError } from 'axios'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createRecognition } from '@/recognition'
import { configureRequest, createRequestClient } from '@/request/request'
import { BusinessRequestFailure, SafeAuthRequestFailure } from '@/request/request-failure'
import { classifySubmissionFailure } from '@/request/submission-outcome'
import { openSafe, isSafe } from '@/api/user'
import { installHttp } from '../support/harness'

const httpHandles = []

function httpError(status, data, config) {
  return new AxiosError('http ' + status, 'ERR_BAD_REQUEST', config, null, {
    status,
    data,
    headers: { 'content-type': 'application/json' },
    config,
  })
}

function clientHarness(respond, options = {}) {
  const notifications = []
  const destinations = []
  const state = {
    tokens: { token: 'access-1', refreshToken: 'refresh-1' },
    entryId: 'entry-1',
  }
  let client
  const recognition = createRecognition({
    credentials: () => state.tokens,
    entryId: () => state.entryId,
    writeTokens: (next) => {
      state.tokens = next
    },
    clearUser: () => {
      state.tokens = { token: '' }
      state.entryId = ''
    },
    hasUser: () => true,
    writeUser: () => {},
    recovery: () => ({ status: 'idle', target: '' }),
    showRecovery: () => {},
    loadUser: async () => (await client({ method: 'get', url: '/admin/system/index/info' })).data,
    currentPath: () => '/system/sysUser',
    goTo: () => {},
    goToLogin: (target) => destinations.push(target),
    notify: (message) => notifications.push(message),
  })
  const http = installHttp(respond)
  httpHandles.push(http)
  client = createRequestClient(recognition, options)
  return { client, recognition, state, notifications, destinations, calls: http.calls }
}

afterEach(() => {
  while (httpHandles.length) httpHandles.pop().restore()
})

describe('统一响应拦截器：细分失效原因与二级认证（#354）', () => {
  it('BE_REPLACED（208）不触发 refresh，直接清会话提示顶号并跳登录', async () => {
    const h = clientHarness((config) =>
      Promise.reject(
        httpError(
          401,
          {
            code: 208,
            message: '账号已在其他设备登录，当前会话已被顶下线',
            data: { reason: 'BE_REPLACED' },
          },
          config,
        ),
      ),
    )

    const pending = h.client({ method: 'get', url: '/admin/system/sysUser/1/10' })
    await expect(pending).rejects.toBeInstanceOf(BusinessRequestFailure)
    await expect(pending).rejects.toMatchObject({
      kind: 'invalid',
      businessCode: 208,
      message: '账号已在其他设备登录，当前会话已被顶下线',
      detail: {
        source: 'business',
        operation: 'request',
        businessCode: 208,
        reason: 'BE_REPLACED',
      },
    })

    expect(h.calls).toHaveLength(1)
    expect(h.calls.some((call) => String(call.url).includes('/refresh'))).toBe(false)
    expect(h.state.tokens).toEqual({ token: '' })
    expect(h.notifications).toEqual(['账号已在其他设备登录，当前会话已被顶下线'])
    expect(h.destinations).toEqual(['/system/sysUser'])
  })

  it('KICK_OUT（208）在 recognize(/info) 下也不触发 refresh，提示强退并跳登录', async () => {
    const h = clientHarness((config) =>
      Promise.reject(
        httpError(
          401,
          {
            code: 208,
            message: '当前会话已被管理员强制下线',
            data: { reason: 'KICK_OUT' },
          },
          config,
        ),
      ),
    )

    const pending = h.recognition.recognize('/system/sysUser')
    await expect(pending).rejects.toBeInstanceOf(BusinessRequestFailure)
    await expect(pending).rejects.toMatchObject({
      kind: 'invalid',
      businessCode: 208,
      message: '当前会话已被管理员强制下线',
      detail: {
        source: 'business',
        operation: 'request',
        businessCode: 208,
        reason: 'KICK_OUT',
      },
    })

    expect(h.calls).toHaveLength(1)
    expect(h.calls.some((call) => String(call.url).includes('/refresh'))).toBe(false)
    expect(h.state.tokens).toEqual({ token: '' })
    expect(h.notifications).toEqual(['当前会话已被管理员强制下线'])
    expect(h.destinations).toEqual(['/system/sysUser'])
  })

  it('标准过期 208（TOKEN_TIMEOUT）仍触发单飞 refresh 并重放原请求', async () => {
    let businessCalls = 0
    const h = clientHarness((config) => {
      if (String(config.url).includes('/admin/system/index/refresh')) {
        return { code: 200, data: { token: 'access-2', refreshToken: 'refresh-1' } }
      }
      businessCalls += 1
      if (businessCalls === 1) {
        return Promise.reject(
          httpError(
            401,
            { code: 208, message: '认证失败', data: { reason: 'TOKEN_TIMEOUT' } },
            config,
          ),
        )
      }
      return { code: 200, data: { ok: true } }
    })

    await expect(h.client({ method: 'get', url: '/admin/system/sysUser/1/10' })).resolves.toEqual({
      code: 200,
      data: { ok: true },
    })

    expect(h.calls).toHaveLength(3)
    expect(h.state.tokens.token).toBe('access-2')
    expect(h.notifications).toEqual([])
    expect(h.destinations).toEqual([])
  })

  it('209 区分账号停用与临时封禁，均归为 disabled 并跳登录', async () => {
    const banned = clientHarness((config) =>
      Promise.reject(
        httpError(
          401,
          { code: 209, message: '账号已被临时封禁', data: { reason: 'ACCOUNT_BANNED' } },
          config,
        ),
      ),
    )

    await expect(
      banned.client({ method: 'get', url: '/admin/system/sysUser/1/10' }),
    ).rejects.toMatchObject({
      kind: 'disabled',
      businessCode: 209,
      message: '账号已被临时封禁',
      detail: { reason: 'ACCOUNT_BANNED' },
    })
    expect(banned.state.tokens).toEqual({ token: '' })
    expect(banned.notifications).toEqual(['账号已被临时封禁'])
    expect(banned.destinations).toEqual(['/system/sysUser'])

    const disabled = clientHarness((config) =>
      Promise.reject(
        httpError(
          401,
          { code: 209, message: '账号已停用', data: { reason: 'ACCOUNT_DISABLED' } },
          config,
        ),
      ),
    )
    await expect(
      disabled.client({ method: 'get', url: '/admin/system/sysUser/1/10' }),
    ).rejects.toMatchObject({
      kind: 'disabled',
      businessCode: 209,
      message: '账号已停用',
      detail: { reason: 'ACCOUNT_DISABLED' },
    })
    expect(disabled.notifications).toEqual(['账号已停用'])
  })

  it('210 二级认证失败抛出 SafeAuthRequestFailure，保持登录态并触发引导回调', async () => {
    const onSafeAuthRequired = vi.fn()
    const h = clientHarness(
      () => ({
        code: 210,
        message: '敏感操作需要二级认证',
        data: { reason: 'SAFE_AUTH_REQUIRED', service: 'sensitive-export' },
      }),
      { onSafeAuthRequired },
    )

    const pending = h.client({ method: 'post', url: '/admin/system/sysUser/1/resetPassword' })
    await expect(pending).rejects.toBeInstanceOf(SafeAuthRequestFailure)
    await expect(pending).rejects.toMatchObject({
      kind: 'retryable',
      businessCode: 210,
      safeService: 'sensitive-export',
      message: '敏感操作需要二级认证',
      detail: {
        source: 'business',
        operation: 'request',
        businessCode: 210,
        reason: 'SAFE_AUTH_REQUIRED',
        safeService: 'sensitive-export',
      },
    })

    expect(h.state.tokens).toEqual({ token: 'access-1', refreshToken: 'refresh-1' })
    expect(h.destinations).toEqual([])
    expect(h.notifications).toEqual(['敏感操作需要二级认证'])
    expect(onSafeAuthRequired).toHaveBeenCalledTimes(1)
    expect(onSafeAuthRequired.mock.calls[0][0]).toBeInstanceOf(SafeAuthRequestFailure)

    const failure = await pending.catch((err) => err)
    expect(classifySubmissionFailure(failure, 'start-approval')).toBe('refused')
  })

  it('openSafe 与 isSafe API helper 正确发送请求参数', async () => {
    const h = clientHarness((config) => {
      if (config.url === '/admin/system/index/openSafe') {
        return { code: 200, data: { safe: true, service: 'resetPwd' } }
      }
      return { code: 200, data: { safe: true, service: 'default' } }
    })
    configureRequest(h.recognition)

    await expect(openSafe('111111', 'resetPwd')).resolves.toMatchObject({
      code: 200,
      data: { safe: true, service: 'resetPwd' },
    })
    await expect(isSafe()).resolves.toMatchObject({
      code: 200,
      data: { safe: true, service: 'default' },
    })

    expect(h.calls[0].method).toBe('post')
    expect(h.calls[0].url).toBe('/admin/system/index/openSafe')
    expect(JSON.parse(h.calls[0].data)).toEqual({ password: '111111', service: 'resetPwd' })
    expect(h.calls[1]).toMatchObject({
      method: 'get',
      url: '/admin/system/index/isSafe',
    })
  })

  it('210 引导回调 resolve(true) 后重放原请求（#415 接线）', async () => {
    let attempt = 0
    const onSafeAuthRequired = vi.fn(async () => true)
    const h = clientHarness(
      () => {
        attempt += 1
        // 第一次 210，openSafe 之后的第二次放行
        if (attempt === 1) {
          return {
            code: 210,
            message: '敏感操作需要二级认证',
            data: { reason: 'SAFE_AUTH_REQUIRED', service: 'resetPwd' },
          }
        }
        return { code: 200, message: '', data: null }
      },
      { onSafeAuthRequired },
    )

    await expect(
      h.client({ method: 'post', url: '/admin/system/sysUser/2/resetPassword' }),
    ).resolves.toMatchObject({ code: 200 })

    // 原请求被真实重放一次（同一 URL、同一方法），而不是凭空返回成功
    expect(h.calls).toHaveLength(2)
    expect(h.calls[1]).toMatchObject({
      method: 'post',
      url: '/admin/system/sysUser/2/resetPassword',
    })
    expect(onSafeAuthRequired).toHaveBeenCalledTimes(1)
    expect(onSafeAuthRequired.mock.calls[0][0].safeService).toBe('resetPwd')
  })

  it('210 引导回调返回 falsy 时不重放，也不循环弹窗', async () => {
    const onSafeAuthRequired = vi.fn(async () => false)
    const h = clientHarness(
      () => ({
        code: 210,
        message: '敏感操作需要二级认证',
        data: { reason: 'SAFE_AUTH_REQUIRED', service: 'resetPwd' },
      }),
      { onSafeAuthRequired },
    )

    const pending = h.client({ method: 'post', url: '/admin/system/sysUser/2/resetPassword' })
    await expect(pending).rejects.toBeInstanceOf(SafeAuthRequestFailure)

    // 只发了一次原始请求；回调只调一次（用户取消后不再弹）
    expect(h.calls).toHaveLength(1)
    expect(onSafeAuthRequired).toHaveBeenCalledTimes(1)
  })
})
