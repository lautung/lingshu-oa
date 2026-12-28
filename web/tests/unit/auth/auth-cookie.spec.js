import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  getEntryId,
  getRefreshToken,
  getToken,
  removeToken,
  setEntryId,
  setRefreshToken,
  setToken,
} from '@/utils/auth'

const TOKEN_KEY = 'lingshu_oa_client_token'
const REFRESH_KEY = 'lingshu_oa_client_refresh_token'
const ENTRY_KEY = 'lingshu_oa_client_entry'

let cookieSetSpy
let originalLocation

function useHttps() {
  originalLocation = Object.getOwnPropertyDescriptor(window, 'location')
  Object.defineProperty(window, 'location', {
    configurable: true,
    value: { protocol: 'https:' },
  })
}

function writtenCookies() {
  return cookieSetSpy.mock.calls.map(([value]) => String(value))
}

beforeEach(() => {
  removeToken()
  originalLocation = undefined
  cookieSetSpy = vi.spyOn(document, 'cookie', 'set')
})

afterEach(() => {
  cookieSetSpy.mockRestore()
  if (originalLocation) {
    Object.defineProperty(window, 'location', originalLocation)
    originalLocation = undefined
  }
  removeToken()
})

describe('Token Cookie 安全属性', () => {
  it('在 http 环境写入 sameSite=Lax 且不设置 secure', () => {
    setToken('jwt-token')
    setRefreshToken('refresh-token')
    setEntryId('entry-1')

    const writes = writtenCookies()
    expect(writes).toHaveLength(3)
    expect(writes[0]).toContain(`${TOKEN_KEY}=jwt-token`)
    expect(writes[0]).toContain('sameSite=Lax')
    expect(writes[0]).not.toContain('secure')
    expect(writes[1]).toContain(`${REFRESH_KEY}=refresh-token`)
    expect(writes[1]).toContain('sameSite=Lax')
    expect(writes[1]).not.toContain('secure')
    expect(writes[2]).toContain(`${ENTRY_KEY}=entry-1`)
    expect(writes[2]).toContain('sameSite=Lax')
    expect(writes[2]).not.toContain('secure')

    expect(getToken()).toBe('jwt-token')
    expect(getRefreshToken()).toBe('refresh-token')
    expect(getEntryId()).toBe('entry-1')

    cookieSetSpy.mockClear()
    removeToken()
    for (const write of writtenCookies()) {
      expect(write).toContain('expires=')
      expect(write).toContain('sameSite=Lax')
      expect(write).not.toContain('secure')
    }
    expect(getToken()).toBeUndefined()
    expect(getRefreshToken()).toBeUndefined()
    expect(getEntryId()).toBeUndefined()
  })

  it('在 https 环境写入 sameSite=Lax 与 secure', () => {
    useHttps()

    setToken('jwt-token')
    setRefreshToken('refresh-token')
    setEntryId('entry-1')

    const writes = writtenCookies()
    expect(writes).toHaveLength(3)
    for (const write of writes) {
      expect(write).toContain('sameSite=Lax')
      expect(write).toContain('secure')
    }
  })

  it('删除时沿用同一套属性', () => {
    useHttps()

    removeToken()

    const writes = writtenCookies()
    expect(writes).toHaveLength(3)
    for (const write of writes) {
      expect(write).toContain('expires=')
      expect(write).toContain('sameSite=Lax')
      expect(write).toContain('secure')
    }
  })
})
