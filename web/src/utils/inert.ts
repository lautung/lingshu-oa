import type { Directive } from 'vue'

/**
 * `inert` 兼容指令（#520，构建目标 chrome85/firefox79/safari14.1）：
 * 目标浏览器不都支持原生 `inert`，除了写 `inert` 属性（现代浏览器与 jsdom 可见），
 * 还提供 `aria-hidden`、pointer-events 与焦点守卫三重回退，解锁时原样恢复。
 */
const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button',
  'input',
  'select',
  'textarea',
  '[tabindex]',
  '[contenteditable="true"]',
].join(',')

interface InertRecord {
  previousAriaHidden: string | null
  ariaHiddenChanged: boolean
  previousPointerEvents: string
  onFocusIn: (event: FocusEvent) => void
}

const records = new WeakMap<HTMLElement, InertRecord>()

function isInactive(value: unknown): boolean {
  return value === true || value === '' || value === 'true'
}

function focusFallback(inertElement: HTMLElement): void {
  const candidates = document.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)
  for (const candidate of candidates) {
    if (candidate.closest('[inert], [aria-hidden="true"]')) continue
    if (candidate.hasAttribute('disabled')) continue
    candidate.focus()
    if (document.activeElement === candidate) return
  }
}

function handleFocusIn(inertElement: HTMLElement, event: FocusEvent): void {
  const target = event.target
  if (!(target instanceof HTMLElement) || !inertElement.contains(target)) return
  // 老浏览器忽略 inert 属性：焦点进入禁区时立刻移出，避免键盘操作落在被禁用区域。
  target.blur()
  focusFallback(inertElement)
}

function activate(el: HTMLElement): void {
  if (records.has(el)) return
  const previousAriaHidden = el.getAttribute('aria-hidden')
  const ariaHiddenChanged = previousAriaHidden !== 'true'
  const record: InertRecord = {
    previousAriaHidden,
    ariaHiddenChanged,
    previousPointerEvents: el.style.pointerEvents,
    onFocusIn: (event) => handleFocusIn(el, event),
  }
  records.set(el, record)

  el.setAttribute('inert', '')
  if (ariaHiddenChanged) el.setAttribute('aria-hidden', 'true')
  el.style.pointerEvents = 'none'
  el.addEventListener('focusin', record.onFocusIn)

  if (el.contains(document.activeElement) && document.activeElement instanceof HTMLElement) {
    document.activeElement.blur()
    focusFallback(el)
  }
}

function deactivate(el: HTMLElement): void {
  const record = records.get(el)
  if (!record) return
  records.delete(el)

  el.removeEventListener('focusin', record.onFocusIn)
  el.removeAttribute('inert')
  if (record.ariaHiddenChanged) {
    if (record.previousAriaHidden === null) el.removeAttribute('aria-hidden')
    else el.setAttribute('aria-hidden', record.previousAriaHidden)
  }
  el.style.pointerEvents = record.previousPointerEvents
}

function apply(el: HTMLElement, value: unknown): void {
  if (isInactive(value)) activate(el)
  else deactivate(el)
}

export const vInert: Directive<HTMLElement, unknown> = {
  mounted(el, binding) {
    apply(el, binding.value)
  },
  updated(el, binding) {
    apply(el, binding.value)
  },
  unmounted(el) {
    deactivate(el)
  },
}
