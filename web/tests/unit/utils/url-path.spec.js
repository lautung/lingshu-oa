import { describe, expect, it } from 'vitest'

import {
  hasControlChar,
  isHttpProtocol,
  isSafeInternalPath,
  normalizeRoutePath,
  normalizeRoutePathKey,
} from '@/utils/url-path'

describe('url-path shared helper', () => {
  it('normalizes trailing slashes, query and hash consistently while preserving case', () => {
    expect(normalizeRoutePath(undefined)).toBe('/')
    expect(normalizeRoutePath('')).toBe('/')
    expect(normalizeRoutePath('/System/sysUser///?page=2#row')).toBe('/System/sysUser')
    expect(normalizeRoutePath('system/sysUser/')).toBe('/system/sysUser')
    expect(normalizeRoutePathKey('/System/sysUser///?page=2')).toBe('/system/sysuser')
    expect(normalizeRoutePathKey(undefined)).toBe('/')
  })

  it('detects control characters and accepts only http(s) protocols', () => {
    expect(hasControlChar('/work/pending')).toBe(false)
    expect(hasControlChar('/work\r\nLocation: /evil')).toBe(true)
    expect(hasControlChar('a\u0000b')).toBe(true)
    expect(hasControlChar('a\u007fb')).toBe(true)

    expect(isHttpProtocol('http:')).toBe(true)
    expect(isHttpProtocol('https:')).toBe(true)
    expect(isHttpProtocol('javascript:')).toBe(false)
    expect(isHttpProtocol('data:')).toBe(false)
  })

  it('accepts only internal paths for login redirect and rejects open-redirect vectors', () => {
    expect(isSafeInternalPath('/work/pending?page=2#row')).toBe(true)
    expect(isSafeInternalPath('/system/sysUser')).toBe(true)

    expect(isSafeInternalPath('//evil.example/steal')).toBe(false)
    expect(isSafeInternalPath('///evil.example/steal')).toBe(false)
    expect(isSafeInternalPath('https://evil.example/steal')).toBe(false)
    expect(isSafeInternalPath('javascript:alert(1)')).toBe(false)
    expect(isSafeInternalPath('/\\evil.example/steal')).toBe(false)
    expect(isSafeInternalPath('evil.example/steal')).toBe(false)
    expect(isSafeInternalPath('/work\npending')).toBe(false)
    expect(isSafeInternalPath('')).toBe(false)
  })
})
