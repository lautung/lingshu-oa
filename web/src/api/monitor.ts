import request, { type ScopedRequestConfig } from '@/request/request'
import { clearPermissionCacheRequest, deleteCacheKeyRequest } from '@/config/monitor-cache'
import { runJobRequest, updateJobRequest, type MonitorJobUpdatePayload } from '@/config/monitor-job'
import { forceLogoutRequest, listRequest } from '@/config/monitor-online'
import type { ApiResponse, EntityId, OnlineSessionRecord, PageResult } from '@/types/domain'

export function findPage(
  page: number,
  limit: number,
  params: Record<string, string | number> = {},
): Promise<ApiResponse<PageResult<OnlineSessionRecord>>> {
  return request<PageResult<OnlineSessionRecord>>(listRequest(page, limit, params))
}

export function forceLogout(sessionId: string): Promise<ApiResponse<void>> {
  return request<void>(forceLogoutRequest(sessionId))
}

/** 单键删除：只收 perm: 前缀（服务端把关），按钮点 monitor:cache:clean。 */
export function deleteCacheKey(key: string): Promise<ApiResponse<void>> {
  return request<void>(deleteCacheKeyRequest(key))
}

/** 清空全部权限缓存键（perm:cache:*），返回删除数量；按钮点 monitor:cache:clean。 */
export function clearPermissionCache(): Promise<ApiResponse<number>> {
  return request<number>(clearPermissionCacheRequest())
}

/** 编辑 cron / 启停 / 并发 / 备注（null 不覆盖）；按钮点 monitor:job:edit。 */
export function updateJob(
  id: EntityId,
  payload: MonitorJobUpdatePayload,
  options: { notifyNormalErrors?: boolean } = {},
): Promise<ApiResponse<void>> {
  const config: ScopedRequestConfig = {
    ...updateJobRequest(id, payload),
    ...(options.notifyNormalErrors === undefined
      ? {}
      : { _notifyNormalErrors: options.notifyNormalErrors }),
  }
  return request<void>(config)
}

/** 手动执行：异步触发立即返回；disabled 任务允许手跑；按钮点 monitor:job:run。 */
export function runJob(id: EntityId): Promise<ApiResponse<void>> {
  return request<void>(runJobRequest(id))
}
