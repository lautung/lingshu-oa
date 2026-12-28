import request, { requestBinary, type ScopedRequestConfig } from '@/request/request'
import {
  banUserRequest,
  deptTreeRequest,
  getRequest,
  postOptionsRequest,
  removeRequest,
  resetPasswordRequest,
  unbanUserRequest,
  updateStatusRequest,
  writeRequest,
  type UserWriteOptions,
} from '@/config/sys-user'
import { exportRequest, importRequest, importTemplateRequest } from '@/config/user-export'
import type {
  ApiResponse,
  DeptRecord,
  EntityId,
  PostRecord,
  UserImportResult,
  UserRecord,
} from '@/types/domain'

export function getById(id: EntityId): Promise<ApiResponse<UserRecord>> {
  return request(getRequest(id))
}

/** 有员工档案的账号（#377）：组织归属由人事档案维护，载荷跳过 deptId/postIds。 */
export function saveOrUpdate(
  form: UserRecord,
  options: UserWriteOptions = {},
): Promise<ApiResponse<void>> {
  return request(writeRequest(form, options))
}

export function removeById(id: EntityId): Promise<ApiResponse<void>> {
  return request(removeRequest(id))
}

export function updateStatus(id: EntityId, status: number): Promise<ApiResponse<void>> {
  return request(updateStatusRequest(id, status))
}

/** 管理员重置密码（#250）：成功后目标用户全部会话失效，操作者不受影响。 */
export function resetPassword(id: EntityId, newPassword: string): Promise<ApiResponse<void>> {
  return request(resetPasswordRequest(id, newPassword))
}

/** 管理员临时封禁用户（#346 US 10）。 */
export function banUser(id: EntityId, seconds: number): Promise<ApiResponse<void>> {
  return request(banUserRequest(id, seconds))
}

/** 管理员解除用户临时封禁（#346 US 10）。 */
export function unbanUser(id: EntityId): Promise<ApiResponse<void>> {
  return request(unbanUserRequest(id))
}

/** 用户页只读部门树（#249）：只判 `/system/sysUser` 页面授予，维护入口在部门管理页。 */
export function findDeptTree(): Promise<ApiResponse<DeptRecord[]>> {
  return request(deptTreeRequest())
}

/** 用户页只读岗位选项（#249）：服务端只回启用岗位。 */
export function findPostOptions(): Promise<ApiResponse<PostRecord[]>> {
  return request(postOptionsRequest())
}

/** 按当前筛选导出 xlsx（#259）：二进制响应不与 JSON 信封混用。 */
export function exportUsers(searchObj: Record<string, string | number>): Promise<Blob> {
  return requestBinary(exportRequest(searchObj))
}

/** 导入模板是空的 xlsx，下载走同一二进制入口（#259）；调用方弹窗内展示失败时静默。 */
export function downloadImportTemplate(
  options: { notifyNormalErrors?: boolean } = {},
): Promise<Blob> {
  return requestBinary(importTemplateRequest(), options)
}

/**
 * 逐行导入（#259/#263）：multipart 字段 `file` + `initialPassword`，返回部分成功汇总。
 * 初始密码是动作参数（必填、6–100 位），不是模板列，响应也不回显。
 * 调用方在导入弹窗内展示失败文案时传 `notifyNormalErrors: false`，避免再弹一条全局提示。
 */
export function importUsers(
  file: File,
  initialPassword: string,
  options: { notifyNormalErrors?: boolean } = {},
): Promise<ApiResponse<UserImportResult>> {
  const config: ScopedRequestConfig = {
    ...importRequest(file, initialPassword),
    _notifyNormalErrors: options.notifyNormalErrors,
  }
  return request(config)
}
