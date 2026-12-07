import request from '@/request/request'
import {
  contractByEmployeeRequest,
  contractEmployeeOptionsRequest,
  contractGetRequest,
  contractListRequest,
  contractRenewRequest,
  contractSaveRequest,
  contractTerminateRequest,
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
  HrContractEmployeeOption,
  HrContractForm,
  HrContractRecord,
  HrContractRenewForm,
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

/** 劳动合同 API 薄包装（#378）：不出现 URL，只把 config 的请求描述交给 request。 */
export function fetchContracts(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): Promise<ApiResponse<{ records?: HrContractRecord[]; total?: number; pages?: number }>> {
  return request(contractListRequest(page, limit, searchObj))
}

export function getContract(id: EntityId): Promise<ApiResponse<HrContractRecord>> {
  return request(contractGetRequest(id))
}

export function fetchContractsByEmployee(
  employeeId: EntityId,
): Promise<ApiResponse<HrContractRecord[]>> {
  return request(contractByEmployeeRequest(employeeId))
}

export function fetchContractEmployeeOptions(): Promise<ApiResponse<HrContractEmployeeOption[]>> {
  return request(contractEmployeeOptionsRequest())
}

export function saveContract(form: HrContractForm): Promise<ApiResponse<void>> {
  return request(contractSaveRequest(form))
}

export function renewContract(id: EntityId, form: HrContractRenewForm): Promise<ApiResponse<void>> {
  return request(contractRenewRequest(id, form))
}

export function terminateContract(id: EntityId): Promise<ApiResponse<void>> {
  return request(contractTerminateRequest(id))
}
