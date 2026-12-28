import { afterEach, describe, expect, it, vi } from 'vitest'

import { newSubmitKey } from '@/config/expense'
import { newIdempotencyKey } from '@/config/hr'
import { newBookingKey, newEventKey } from '@/config/schedule'

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('幂等键随机源（#521）', () => {
  it('优先使用 crypto.randomUUID', () => {
    const uuid = '11111111-1111-4111-8111-111111111111'
    const getRandomValues = vi.fn()
    vi.stubGlobal('crypto', { randomUUID: vi.fn(() => uuid), getRandomValues })

    expect(newSubmitKey()).toBe(uuid)
    expect(newIdempotencyKey()).toBe(uuid)
    expect(newBookingKey()).toBe(uuid)
    expect(newEventKey()).toBe(uuid)
    expect(getRandomValues).not.toHaveBeenCalled()
  })

  it('缺少 randomUUID 时退到 crypto.getRandomValues，不再使用 Math.random', () => {
    let counter = 0
    const getRandomValues = vi.fn((bytes) => {
      counter += 1
      bytes.fill(counter)
      return bytes
    })
    vi.stubGlobal('crypto', { getRandomValues })
    const randomSpy = vi.spyOn(Math, 'random')

    const keys = [newSubmitKey(), newIdempotencyKey(), newBookingKey(), newEventKey()]

    for (const key of keys) {
      expect(key).toMatch(/^[0-9a-z-]{8,}$/i)
      expect(key.length).toBeLessThanOrEqual(64)
    }
    expect(new Set(keys).size).toBe(keys.length)
    expect(getRandomValues).toHaveBeenCalledTimes(4)
    expect(randomSpy).not.toHaveBeenCalled()
  })

  it('没有可用随机源时明确失败', () => {
    vi.stubGlobal('crypto', undefined)
    expect(() => newSubmitKey()).toThrow(/随机源/)
    expect(() => newIdempotencyKey()).toThrow(/随机源/)
    expect(() => newBookingKey()).toThrow(/随机源/)
    expect(() => newEventKey()).toThrow(/随机源/)
  })
})
