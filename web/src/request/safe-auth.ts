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
 * 不叠出多个输入框；后到的调用复用它当前的 Promise。
 */
interface SafeAuthState {
  visible: boolean
  service: string
  password: string
  error: string
  submitting: boolean
}

/** 弹窗结果的一次性回收口：同一时刻只有一个，避免并发 210 叠出多个输入框。 */
let pending: { promise: Promise<boolean>; resolve: (ok: boolean) => void } | null = null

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
      this.submitting = true
      this.error = ''
      try {
        await openSafe(this.password, this.service)
        this.password = ''
        this.finish(true)
      } catch {
        // 错密码是业务 201，停在弹窗让用户重输；其他失败（网络、会话失效）由请求层
        // 自己提示，这里同样不关窗。
        this.error = t('safeAuth.wrongPassword')
      } finally {
        this.submitting = false
      }
    },
    /** 供 transport 调用：打开弹窗并等待用户的结果。 */
    request(service: string): Promise<boolean> {
      // 已有弹窗在等：**共用同一次输入**——后到的 210 拿到的是同一个 Promise，
      // 用户验一次，两边的原请求都随之重放。各自 resolve(false) 会让后到的请求
      // 在用户还没输密码时就失败。
      if (pending) return pending.promise
      this.service = service || 'default'
      this.password = ''
      this.error = ''
      this.visible = true
      let resolveOnce: (ok: boolean) => void = () => {}
      const promise = new Promise<boolean>((resolve) => {
        resolveOnce = resolve
      })
      pending = { promise, resolve: resolveOnce }
      return promise
    },
    /** 结算当前弹窗；重复调用安全（pending 已置空后是 no-op）。 */
    finish(ok: boolean) {
      const current = pending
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
