import { describe, expect, it } from 'vitest'

import { trimmedText, trimmedTextOrEmpty } from '@/utils/text'

describe('text helpers', () => {
  it('trims optional text while preserving non-string values', () => {
    expect(trimmedText('  张三  ')).toBe('张三')
    expect(trimmedText('')).toBe('')
    expect(trimmedText(undefined)).toBeUndefined()
  })

  it('normalizes nullish text to empty and trims strings', () => {
    expect(trimmedTextOrEmpty('  a  ')).toBe('a')
    expect(trimmedTextOrEmpty(null)).toBe('')
    expect(trimmedTextOrEmpty(undefined)).toBe('')
  })
})
