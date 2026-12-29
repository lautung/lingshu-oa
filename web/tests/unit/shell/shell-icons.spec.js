import { describe, expect, it } from 'vitest'
import { shellIcon } from '@/shell/shell-icons'

describe('shell 图标查找', () => {
  it('reads only own properties and falls back to Document for prototype names', () => {
    const fallback = shellIcon('Document')
    expect(shellIcon('Search')).not.toBe(fallback)
    expect(shellIcon('toString')).toBe(fallback)
    expect(shellIcon('constructor')).toBe(fallback)
    expect(shellIcon('__proto__')).toBe(fallback)
  })
})
