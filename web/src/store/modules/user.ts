import { defineStore } from 'pinia'
import { getToken, getRefreshToken } from '@/utils/auth'
import { login, logout as logoutRequest } from '@/api/user'
import { getDefaultPostLoginRoute } from '@/navigation/constants'
import type { Recognition, RecoveryState } from '@/recognition'
import type { BackofficeMenuEntry, EntityId, LoginCredentials, UserInfo } from '@/types/domain'

interface UserState {
  token: string
  refreshToken: string
  userId: EntityId | ''
  name: string
  avatar: string
  roles: string[]
  permissions: string[]
  menus: BackofficeMenuEntry[]
  recognized: boolean
  recovery: RecoveryState
  recognition: Recognition | null
}

/** 登出只等一个很短的时间窗去作废服务端凭证；超时也立即本地退出（#523）。 */
export const LOGOUT_REQUEST_TIMEOUT_MS = 1500

export const useUserStore = defineStore('user', {
  state: (): UserState => ({
    token: getToken() || '',
    refreshToken: getRefreshToken() || '',
    userId: '',
    name: '',
    avatar: '',
    roles: [],
    permissions: [],
    menus: [],
    recognized: false,
    recovery: { status: 'idle', target: '' },
    recognition: null,
  }),
  actions: {
    async login(userInfo: LoginCredentials): Promise<void> {
      if (!this.recognition) throw new Error('认出 module 尚未接入')
      const response = await login({
        username: userInfo.username.trim(),
        password: userInfo.password,
      })
      this.recognition.establish(response.data)
    },
    async getInfo(): Promise<UserInfo> {
      if (!this.recognition) throw new Error('认出 module 尚未接入')
      return this.recognition.recognize()
    },
    async logout() {
      const recognition = this.recognition
      if (recognition) {
        let timer: ReturnType<typeof setTimeout> | undefined
        try {
          // 让服务端作废这台客户端手里的凭证；失败或超时也要离开。
          const revoke = logoutRequest(recognition.credentials().refreshToken || '')
          // 超时后原请求仍在途：挂上拒收处理，迟到失败不再产生未处理拒绝。
          void revoke.catch(() => {})
          await Promise.race([
            revoke,
            new Promise<void>((resolve) => {
              timer = setTimeout(resolve, LOGOUT_REQUEST_TIMEOUT_MS)
            }),
          ])
        } catch {
          // 本地退出优先：网络或服务端拒绝都不留在已进入状态。
        } finally {
          if (timer !== undefined) clearTimeout(timer)
        }
      }
      recognition?.exit(getDefaultPostLoginRoute())
    },
    resetToken() {
      this.recognition?.forget()
    },
  },
})
