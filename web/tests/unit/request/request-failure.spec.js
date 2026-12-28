import { AxiosError } from 'axios'
import { afterEach, describe, expect, it } from 'vitest'

import { DEFAULT_LOCALE, setLocale } from '@/i18n'
import { transportFailure } from '@/request/request-failure'

function axiosFailure(message, code, status) {
  const config = { url: '/admin/test' }
  return new AxiosError(
    message,
    code,
    config,
    null,
    status ? { status, data: null, headers: {}, config } : undefined,
  )
}

afterEach(() => {
  setLocale(DEFAULT_LOCALE)
})

describe('transportFailure 本地化', () => {
  it('maps Axios timeout errors to Chinese copy without leaking raw English text', () => {
    const failure = transportFailure(
      axiosFailure('timeout of 15000ms exceeded', 'ECONNABORTED'),
    )

    expect(failure.message).toBe('请求超时，请重试')
    expect(failure.detail).toMatchObject({ source: 'timeout', operation: 'request' })
  })

  it('maps Axios network errors to a network hint', () => {
    const failure = transportFailure(axiosFailure('Network Error', 'ERR_NETWORK'))

    expect(failure.message).toBe('网络异常，请检查网络连接')
    expect(failure.message).not.toContain('Network')
    expect(failure.detail).toMatchObject({ source: 'network' })
  })

  it('localizes HTTP failures by status instead of exposing Axios error text', () => {
    const server = transportFailure(
      axiosFailure('Request failed with status code 500', 'ERR_BAD_RESPONSE', 500),
    )
    const client = transportFailure(
      axiosFailure('Request failed with status code 400', 'ERR_BAD_REQUEST', 400),
    )

    expect(server.message).toBe('服务暂时不可用，请稍后重试')
    expect(client.message).toBe('请求失败')
    expect(server.message).not.toContain('Request failed')
    expect(client.message).not.toContain('Request failed')
  })

  it('preserves an already localized Chinese Axios message', () => {
    const failure = transportFailure(axiosFailure('空间加载失败', 'ERR_NETWORK'))
    expect(failure.message).toBe('空间加载失败')
  })

  it('uses the active locale for fallback and non-Error failures', () => {
    expect(transportFailure('boom').message).toBe('请求失败')

    setLocale('en')
    expect(transportFailure('boom').message).toBe('Request failed')
  })
})
