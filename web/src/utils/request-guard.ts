import { reactive } from 'vue'

/**
 * 页面异步请求归属守卫（#512）：把「请求序号 / 在途加载锁 / 最新目标」从页面组件
 * 收口到可复用的守卫实例，迟到响应按序号判定过期，重复点击同目标时锁住第二次请求。
 */
export interface RequestSequence {
  /** 开始一次新请求并返回归属序号；已有在途请求的序号随即过期。 */
  next(): number
  /** 序号是否仍是当前最新的一次。 */
  isCurrent(token: number): boolean
  /** 使所有在途请求过期。 */
  invalidate(): void
}

export function createRequestSequence(): RequestSequence {
  let sequence = 0
  return {
    next: () => ++sequence,
    isCurrent: (token) => token === sequence,
    invalidate: () => {
      sequence += 1
    },
  }
}

export interface RequestGuardState<TTarget = string | number> {
  /** 正在加载的目标 id；无目标锁的请求保持 null。 */
  loadingId: TTarget | null
  /** 请求在途标记，按最新序号自动复位。 */
  loading: boolean
  /** 当前最新请求绑定的目标；invalidate 时清空。 */
  target: TTarget | null
}

export interface RequestGuard<TTarget = string | number> {
  readonly state: RequestGuardState<TTarget>
  /**
   * 开始一次新请求：传入 target 时若同目标已在途返回 null（锁住重复加载）；
   * 否则返回归属序号，结束时用 finish 释放。
   */
  begin(target?: TTarget): number | null
  isCurrent(token: number): boolean
  finish(token: number): void
  invalidate(): void
}

export function createRequestGuard<TTarget = string | number>(): RequestGuard<TTarget> {
  const state = reactive<RequestGuardState<TTarget>>({
    loadingId: null,
    loading: false,
    target: null,
  })
  let sequence = 0
  return {
    state,
    begin(target?: TTarget): number | null {
      if (target !== undefined && state.loadingId === target) return null
      const token = ++sequence
      state.loading = true
      if (target !== undefined) {
        state.loadingId = target
        state.target = target
      }
      return token
    },
    isCurrent(token: number): boolean {
      return token === sequence
    },
    finish(token: number): void {
      if (token !== sequence) return
      state.loading = false
      state.loadingId = null
    },
    invalidate(): void {
      sequence += 1
      state.loading = false
      state.loadingId = null
      state.target = null
    },
  }
}
