import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import {
  LOCK_SCREEN_FAILURES_STORAGE_KEY,
  LOCK_SCREEN_STORAGE_KEY,
  MAX_UNLOCK_FAILURES,
  useLockScreenStore,
} from '@/shell/lock-screen'
import { fakeRecognition, installHttp, ok, setupSession } from '../support/harness'

function freshSession(options = {}) {
  const session = setupSession(options)
  return { ...session, lockScreen: useLockScreenStore(session.pinia) }
}

function wrongPassword() {
  return { code: 201, message: '密码错误' }
}

describe('锁屏状态', () => {
  let http

  beforeEach(() => {
    sessionStorage.clear()
  })

  afterEach(() => {
    http?.restore()
    http = undefined
    sessionStorage.clear()
  })

  it('locks the tab and keeps that state in sessionStorage', () => {
    const { lockScreen } = freshSession()

    expect(lockScreen.isLocked()).toBe(false)
    lockScreen.lock()

    expect(lockScreen.isLocked()).toBe(true)
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
  })

  it('restores a locked tab after a reload and starts unlocked without the marker', () => {
    sessionStorage.setItem(LOCK_SCREEN_STORAGE_KEY, '1')
    const restored = freshSession()
    expect(restored.lockScreen.isLocked()).toBe(true)

    sessionStorage.clear()
    const fresh = freshSession()
    expect(fresh.lockScreen.isLocked()).toBe(false)
  })

  it('unlocks with the current password, clears the marker and keeps the session', async () => {
    http = installHttp(() => ok(null))
    const recognition = fakeRecognition({ exit: vi.fn() })
    const { lockScreen } = freshSession({ recognition })
    lockScreen.lock()

    await expect(lockScreen.unlock('111111')).resolves.toBe(true)

    expect(lockScreen.isLocked()).toBe(false)
    expect(lockScreen.failures).toBe(0)
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBeNull()
    expect(http.calls.map((call) => call.url)).toEqual(['/admin/system/index/verifyPassword'])
    expect(JSON.parse(http.calls[0].data)).toEqual({ password: '111111' })
    expect(recognition.exit).not.toHaveBeenCalled()
  })

  it('stays locked and counts each wrong password', async () => {
    http = installHttp(wrongPassword)
    const { lockScreen } = freshSession()
    lockScreen.lock()

    for (let attempt = 1; attempt < MAX_UNLOCK_FAILURES; attempt += 1) {
      await expect(lockScreen.unlock(`wrong-${attempt}`)).resolves.toBe(false)
      expect(lockScreen.isLocked()).toBe(true)
      expect(lockScreen.failures).toBe(attempt)
    }

    expect(lockScreen.error).toBe('密码错误')
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBe('4')
  })

  it('keeps the failure count and stored counter when locking again', async () => {
    http = installHttp(wrongPassword)
    const { lockScreen } = freshSession()
    lockScreen.lock()
    await expect(lockScreen.unlock('wrong-1')).resolves.toBe(false)
    expect(lockScreen.failures).toBe(1)
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBe('1')

    lockScreen.lock()

    expect(lockScreen.isLocked()).toBe(true)
    expect(lockScreen.failures).toBe(1)
    expect(lockScreen.error).toBe('')
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBe('1')

    await expect(lockScreen.unlock('wrong-2')).resolves.toBe(false)
    expect(lockScreen.failures).toBe(2)
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBe('2')
    expect(freshSession().lockScreen.failures).toBe(2)
  })

  it('restores the failure count after a reload', async () => {
    http = installHttp(wrongPassword)
    const first = freshSession()
    first.lockScreen.lock()
    for (let attempt = 1; attempt < MAX_UNLOCK_FAILURES; attempt += 1) {
      await first.lockScreen.unlock(`wrong-${attempt}`)
    }

    const reloaded = freshSession()
    expect(reloaded.lockScreen.isLocked()).toBe(true)
    expect(reloaded.lockScreen.failures).toBe(MAX_UNLOCK_FAILURES - 1)
  })

  it('exits the login after five consecutive wrong passwords', async () => {
    http = installHttp((config) => (config.url.includes('/logout') ? ok(null) : wrongPassword()))
    const recognition = fakeRecognition({ exit: vi.fn() })
    const { lockScreen } = freshSession({ recognition })
    lockScreen.lock()

    for (let attempt = 1; attempt <= MAX_UNLOCK_FAILURES; attempt += 1) {
      await lockScreen.unlock(`wrong-${attempt}`)
    }

    expect(lockScreen.isLocked()).toBe(false)
    expect(lockScreen.failures).toBe(0)
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBeNull()
    expect(recognition.exit).toHaveBeenCalledTimes(1)
    expect(http.calls.some((call) => call.url.includes('/logout'))).toBe(true)
  })

  it('keeps the lock and its marker when logout fails after five failures', async () => {
    http = installHttp((config) => (config.url.includes('/logout') ? ok(null) : wrongPassword()))
    const session = freshSession()
    const logout = vi
      .spyOn(session.user, 'logout')
      .mockRejectedValueOnce(new Error('logout failed'))
    session.lockScreen.lock()

    for (let attempt = 1; attempt <= MAX_UNLOCK_FAILURES; attempt += 1) {
      await session.lockScreen.unlock(`wrong-${attempt}`)
    }

    expect(logout).toHaveBeenCalledTimes(1)
    expect(session.lockScreen.loggingOut).toBe(false)
    expect(session.lockScreen.isLocked()).toBe(true)
    expect(session.lockScreen.error).toBeTruthy()
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBe(
      String(MAX_UNLOCK_FAILURES),
    )
  })

  it('keeps the marker until logout settles and ignores concurrent submits', async () => {
    http = installHttp((config) => (config.url.includes('/logout') ? ok(null) : wrongPassword()))
    const session = freshSession()
    let resolveLogout
    vi.spyOn(session.user, 'logout').mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveLogout = resolve
        }),
    )
    session.lockScreen.lock()

    for (let attempt = 1; attempt < MAX_UNLOCK_FAILURES; attempt += 1) {
      await session.lockScreen.unlock(`wrong-${attempt}`)
    }
    const exit = session.lockScreen.unlock('wrong-final')
    await vi.waitFor(() => expect(session.lockScreen.loggingOut).toBe(true))

    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
    await expect(session.lockScreen.unlock('wrong-concurrent')).resolves.toBe(false)
    expect(
      http.calls.filter((call) => call.url === '/admin/system/index/verifyPassword'),
    ).toHaveLength(MAX_UNLOCK_FAILURES)

    resolveLogout()
    await exit

    expect(session.lockScreen.isLocked()).toBe(false)
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBeNull()
    expect(sessionStorage.getItem(LOCK_SCREEN_FAILURES_STORAGE_KEY)).toBeNull()
  })

  it('does not count a transport failure as a wrong password', async () => {
    http = installHttp(() => {
      throw new Error('offline')
    })
    const { lockScreen } = freshSession()
    lockScreen.lock()

    await expect(lockScreen.unlock('111111')).resolves.toBe(false)

    expect(lockScreen.isLocked()).toBe(true)
    expect(lockScreen.failures).toBe(0)
    expect(lockScreen.error).toBeTruthy()
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
  })
})

describe('锁屏 sessionStorage 异常容错', () => {
  let http

  beforeEach(() => {
    sessionStorage.clear()
  })

  afterEach(() => {
    vi.restoreAllMocks()
    http?.restore()
    http = undefined
    sessionStorage.clear()
  })

  it('falls back to in-memory defaults when sessionStorage reads throw', () => {
    const spy = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('storage denied')
    })
    try {
      const { lockScreen } = freshSession()
      expect(lockScreen.isLocked()).toBe(false)
      expect(lockScreen.failures).toBe(0)
      expect(() => lockScreen.lock()).not.toThrow()
      expect(lockScreen.isLocked()).toBe(true)
    } finally {
      spy.mockRestore()
    }
  })

  it('keeps locking and counting failures when sessionStorage writes throw', async () => {
    http = installHttp(wrongPassword)
    const { lockScreen } = freshSession()
    const spy = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('quota exceeded')
    })
    try {
      lockScreen.lock()
      expect(lockScreen.isLocked()).toBe(true)
      await expect(lockScreen.unlock('wrong')).resolves.toBe(false)
      expect(lockScreen.failures).toBe(1)
      expect(lockScreen.error).toBe('密码错误')
      expect(lockScreen.isLocked()).toBe(true)
    } finally {
      spy.mockRestore()
    }
  })

  it('unlocks with in-memory cleanup when sessionStorage removeItem throws', async () => {
    http = installHttp(() => ok(null))
    const { lockScreen } = freshSession()
    lockScreen.lock()
    const spy = vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => {
      throw new Error('storage denied')
    })
    try {
      await expect(lockScreen.unlock('111111')).resolves.toBe(true)
      expect(lockScreen.isLocked()).toBe(false)
      expect(lockScreen.failures).toBe(0)
      expect(lockScreen.error).toBe('')
    } finally {
      spy.mockRestore()
    }
  })
})
