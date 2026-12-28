/**
 * 可聚焦元素选择器与查找 helper（#520）：侧栏抽屉、命令面板与 inert 焦点守卫共用，
 * 统一排除禁用控件与 tabindex="-1"，并覆盖 contenteditable 区域。
 */
export const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
  '[contenteditable="true"]',
].join(', ')

/** 按文档顺序返回 root 内可聚焦的元素（再次同步过滤 disabled / tabIndex=-1）。 */
export function focusableElements(root: ParentNode): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (element) => !element.hasAttribute('disabled') && element.getAttribute('tabindex') !== '-1',
  )
}

export function firstFocusable(root: ParentNode): HTMLElement | null {
  return focusableElements(root)[0] || null
}
