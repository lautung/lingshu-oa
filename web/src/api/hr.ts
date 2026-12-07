import request from '@/request/request'
import {
  employeeAccountsRequest,
  employeeDeptsRequest,
  employeeGetRequest,
  employeeLeadersRequest,
  employeeListRequest,
  employeePostsRequest,
  employeeRehireRequest,
  employeeRemoveRequest,
  employeeStatsRequest,
  employeeWriteRequest,
} from '@/config/hr'
import type {
  ApiResponse,
  DeptRecord,
  EntityId,
  HrAccountOption,
  HrEmployeeForm,
  HrEmployeeRecord,
  HrEmployeeStatsRecord,
  HrLeaderOption,
  HrRehireForm,
  PostRecord,
} from '@/types/domain'

/** 员工档案 API 薄包装（#377）：不出现 URL，只把 config 的请求描述交给 request。 */
export function fetchEmployees(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): Promise<ApiResponse<{ records?: HrEmployeeRecord[]; total?: number; pages?: number }>> {
  return request(employeeListRequest(page, limit, searchObj))
}

export function getEmployee(id: EntityId): Promise<ApiResponse<HrEmployeeRecord>> {
  return request(employeeGetRequest(id))
}

export function fetchEmployeeStats(): Promise<ApiResponse<HrEmployeeStatsRecord>> {
  return request(employeeStatsRequest())
}

export function fetchBindableAccounts(
  employeeId?: EntityId | '',
): Promise<ApiResponse<HrAccountOption[]>> {
  return request(employeeAccountsRequest(employeeId))
}

export function fetchEmployeeDepts(): Promise<ApiResponse<DeptRecord[]>> {
  return request(employeeDeptsRequest())
}

export function fetchEmployeePosts(): Promise<ApiResponse<PostRecord[]>> {
  return request(employeePostsRequest())
}

export function fetchLeaderOptions(
  excludeId?: EntityId | '',
): Promise<ApiResponse<HrLeaderOption[]>> {
  return request(employeeLeadersRequest(excludeId))
}

export function saveOrUpdateEmployee(form: HrEmployeeForm): Promise<ApiResponse<void>> {
  return request(employeeWriteRequest(form))
}

export function removeEmployee(id: EntityId): Promise<ApiResponse<void>> {
  return request(employeeRemoveRequest(id))
}

export function rehireEmployee(id: EntityId, form: HrRehireForm): Promise<ApiResponse<void>> {
  return request(employeeRehireRequest(id, form))
}
