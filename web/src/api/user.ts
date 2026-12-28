import request, { type ScopedRequestConfig } from '@/request/request'
import type { ApiResponse, LoginCredentials, LoginTokens, UserInfo } from '@/types/domain'

/** 登录失败由登录页行内错误行展示；请求层不再重复弹全局提示。 */
export function login(data: LoginCredentials): Promise<ApiResponse<LoginTokens>> {
  const config: ScopedRequestConfig = {
    url: '/admin/system/index/login',
    method: 'post',
    data,
    _notifyNormalErrors: false,
  }
  return request<LoginTokens>(config)
}

export function getInfo(): Promise<ApiResponse<UserInfo>> {
  return request({
    url: '/admin/system/index/info',
    method: 'get',
  })
}

export function logout(refreshToken: string): Promise<ApiResponse<void>> {
  return request({
    url: '/admin/system/index/logout',
    method: 'post',
    data: { refreshToken },
  })
}

export function openSafe(
  password: string,
  service?: string,
): Promise<ApiResponse<{ safe: boolean; service: string }>> {
  return request({
    url: '/admin/system/index/openSafe',
    method: 'post',
    data: service ? { password, service } : { password },
  })
}

export function isSafe(service?: string): Promise<ApiResponse<{ safe: boolean; service: string }>> {
  return request({
    url: '/admin/system/index/isSafe',
    method: 'get',
    ...(service ? { params: { service } } : {}),
  })
}
