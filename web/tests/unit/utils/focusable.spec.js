import { afterEach, describe, expect, it } from 'vitest'

import { FOCUSABLE_SELECTOR, firstFocusable, focusableElements } from '@/utils/focusable'

afterEach(() => {
  document.body.innerHTML = ''
})

describe('focusable helper', () => {
  it('keeps one shared selector covering controls and contenteditable', () => {
    expect(FOCUSABLE_SELECTOR).toContain('button:not([disabled])')
    expect(FOCUSABLE_SELECTOR).toContain('[tabindex]:not([tabindex="-1"])')
    expect(FOCUSABLE_SELECTOR).toContain('[contenteditable="true"]')
  })

  it('returns focusable elements in document order while skipping disabled and tabindex -1', () => {
    document.body.innerHTML = `
      <div id="root">
        <button id="first">first</button>
        <button id="disabled" disabled>disabled</button>
        <span id="negative" tabindex="-1">negative</span>
        <a id="link" href="#a">link</a>
        <div id="editable" contenteditable="true">editable</div>
      </div>
    `
    const root = document.getElementById('root')
    expect(focusableElements(root).map((element) => element.id)).toEqual([
      'first',
      'link',
      'editable',
    ])
    expect(firstFocusable(root)?.id).toBe('first')
  })
})
