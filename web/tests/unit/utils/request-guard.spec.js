import { describe, expect, it } from 'vitest'

import { createRequestGuard, createRequestSequence } from '@/utils/request-guard'

describe('request guards', () => {
  it('invalidates stale sequence tokens and marks only the latest current', () => {
    const seq = createRequestSequence()
    const first = seq.next()
    const second = seq.next()
    expect(seq.isCurrent(first)).toBe(false)
    expect(seq.isCurrent(second)).toBe(true)
    seq.invalidate()
    expect(seq.isCurrent(second)).toBe(false)
  })

  it('locks duplicate target loads and releases loading state only for the latest token', () => {
    const guard = createRequestGuard()
    const first = guard.begin('5')
    expect(first).toBe(1)
    expect(guard.state.loadingId).toBe('5')
    expect(guard.state.loading).toBe(true)
    expect(guard.begin('5')).toBeNull()

    const second = guard.begin('6')
    expect(second).toBe(2)
    expect(guard.state.loadingId).toBe('6')
    expect(guard.state.target).toBe('6')
    expect(guard.isCurrent(first)).toBe(false)

    guard.finish(first)
    expect(guard.state.loading).toBe(true)
    expect(guard.state.loadingId).toBe('6')

    guard.finish(second)
    expect(guard.state.loading).toBe(false)
    expect(guard.state.loadingId).toBeNull()
    expect(guard.state.target).toBe('6')

    guard.invalidate()
    expect(guard.state.target).toBeNull()
    expect(guard.isCurrent(second)).toBe(false)
  })
})
