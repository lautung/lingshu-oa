import { defineStore } from 'pinia'
import { translate as t } from '@/i18n'
import { openSafe } from '@/api/user'

/**
 * 敏感操作二次验证（#415 收口，ADR 0079 §5）。
 *
 * 收到 210（SAFE_AUTH_REQUIRED）时由 transport 调 `requestSafeAuth`：弹窗问一次当前用户
 * 密码 → `openSafe` 开启该 service 的 120 秒窗口 → resolve(true)，transport 随即重放原请求。
 *
 * 与锁屏（`shell/lock-screen.ts`）刻意分开：锁屏是「人离开了，锁一下」的本地遮罩，
 * 状态存 sessionStorage；这里是「这次操作要再验一次身份」的服务端窗口，二者语义不同，
 * 复用会把两件事混在一起。
 *
 * 并发：同时有多个 210 进来时共用同一次弹窗（模块级 `pending` 只有一份），
 * 不叠出多个输入框；同 service 的后到调用复用它当前的 Promise。不同 service
 * 不能复用前一次校验（openSafe 只开对应 service 的窗口），旧 pending 按拒绝
 * 结算后重新弹窗，由用户为新 service 重新验证。
 */
interface SafeAuthState {
  visible: boolean
  service: string
  password: string
  error: string
  submitting: boolean
}

/** 弹窗结果的一次性回收口：同一时刻只有一个，避免并发 210 叠出多个输入框。 */
interface SafeAuthResettable {
  visible: boolean
  password: string
  error: string
  submitting: boolean
}

interface PendingAuth {
  service: string
  promise: Promise<boolean>
  resolve: (ok: boolean) => void
  owner: SafeAuthResettable
}

let pending: PendingAuth | null = null

/** 208 退出、主动退出或弹窗卸载时调用：结算未完成请求并清理模块级 pending。 */
export function clearSafeAuth(): void {
  const current = pending
  if (!current) return
  pending = null
  current.owner.visible = false
  current.owner.password = ''
  current.owner.error = ''
  current.owner.submitting = false
  current.resolve(false)
}

export const useSafeAuthStore = defineStore('safe-auth', {
  state: (): SafeAuthState => ({
    visible: false,
    service: 'default',
    password: '',
    error: '',
    submitting: false,
  }),
  actions: {
    /** 用户点了取消：关窗，让原请求以 210 失败（请求层已提示）。 */
    cancel() {
      this.password = ''
      this.error = ''
      this.finish(false)
    },
    async submit() {
      if (!this.password) {
        this.error = t('safeAuth.passwordRequired')
        return
      }
      const owner = pending
      if (!owner || !this.visible) return
      this.submitting = true
      this.error = ''
      const password = this.password
      const service = this.service
      try {
        await openSafe(password, service)
        if (pending !== owner) return
        this.password = ''
        this.finish(true)
      } catch {
        if (pending !== owner) return
        // 错密码是业务 201，停在弹窗让用户重输；其他失败（网络、会话失效）由请求层
        // 自己提示，这里同样不关窗。
        this.error = t('safeAuth.wrongPassword')
      } finally {
        if (pending === owner || pending === null) this.submitting = false
      }
    },
    /** 供 transport 调用：打开弹窗并等待用户的结果。 */
    request(service: string): Promise<boolean> {
      const normalized = service || 'default'
      if (pending) {
        if (pending.service === normalized) {
          // 同一 service 的并发 210 **共用同一次输入**——后到请求拿到同一个 Promise，
          // 用户验一次，两边原请求都随之重放。
          return pending.promise
        }
        // 不同 service 不能借用上一次校验：旧请求结算为失败，为新 service 重新弹窗。
        clearSafeAuth()
      }
      this.service = normalized
      this.password = ''
      this.error = ''
      this.submitting = false
      this.visible = true
      let resolveOnce: (ok: boolean) => void = () => {}
      const promise = new Promise<boolean>((resolve) => {
        resolveOnce = resolve
      })
      pending = {
        service: normalized,
        promise,
        resolve: resolveOnce,
        owner: this,
      }
      return promise
    },
    /** 结算当前弹窗；重复调用安全（pending 已置空后是 no-op）。 */
    finish(ok: boolean) {
      const current = pending
      if (current && current.owner !== this) return
      pending = null
      this.visible = false
      current?.resolve(ok)
    },
  },
})

/**
 * transport 侧入口：打开弹窗，等用户验证完。
 *
 * 独立函数而不是直接读 store，是为了让 `request.ts` 不必依赖 pinia 生命周期
 * （transport 在应用初始化时就建好，pinia 可能还没装好）。
 */
export function requestSafeAuth(service: string): Promise<boolean> {
  return useSafeAuthStore().request(service)
}
