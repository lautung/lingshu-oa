import request from '@/request/request'
import {
  changeDeptsRequest,
  contractDeptsRequest,
  contractEmployeeOptionsRequest,
  contractRenewRequest,
  contractSaveRequest,
  contractTerminateRequest,
  employeeAccountsRequest,
  employeeContractsRequest,
  employeeDeptsRequest,
  employeeGetRequest,
  employeeLeadersRequest,
  employeePostsRequest,
  employeeRehireRequest,
  employeeRemoveRequest,
  employeeStatsRequest,
  employeeWriteRequest,
  resignRemoveRequest,
  resignSaveRequest,
  resignSubmitRequest,
  resignUpdateRequest,
  transferRemoveRequest,
  transferSaveRequest,
  transferSubmitRequest,
  transferUpdateRequest,
} from '@/config/hr'
import type {
  ApiResponse,
  DeptRecord,
  EntityId,
  HrAccountOption,
  HrContractEmployeeOption,
  HrContractForm,
  HrContractRecord,
  HrContractRenewForm,
  HrEmployeeForm,
  HrEmployeeRecord,
  HrEmployeeStatsRecord,
  HrLeaderOption,
  HrRehireForm,
  HrResignForm,
  HrResignRecord,
  HrTransferForm,
  HrTransferRecord,
  PostRecord,
} from '@/types/domain'

/**
 * 员工档案 API 薄包装（#377）：不出现 URL，只把 config 的请求描述交给 request。
 *
 * <p>三个列表页的读走 `createListPage` 直接消费 `config/hr` 的 `*ListRequest`（与考勤页同构），
 * 这里只留页面真正调用的动作。
 */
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

/** 劳动合同 API 薄包装（#378/#513）：员工详情走员工页自己的合同读端点。 */
export function fetchContractsByEmployee(
  employeeId: EntityId,
): Promise<ApiResponse<HrContractRecord[]>> {
  return request(employeeContractsRequest(employeeId))
}

/** 合同页部门筛选树（#513）。 */
export function fetchContractDepts(): Promise<ApiResponse<DeptRecord[]>> {
  return request(contractDeptsRequest())
}

/** 异动页部门筛选树（#513）。 */
export function fetchChangeDepts(): Promise<ApiResponse<DeptRecord[]>> {
  return request(changeDeptsRequest())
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

/** 调岗单 API 薄包装（#379）：草稿保存/编辑/删除、提交。 */
export function saveTransfer(form: HrTransferForm): Promise<ApiResponse<HrTransferRecord>> {
  return request(transferSaveRequest(form))
}

export function updateTransfer(form: HrTransferForm): Promise<ApiResponse<HrTransferRecord>> {
  return request(transferUpdateRequest(form))
}

export function removeTransfer(id: EntityId): Promise<ApiResponse<void>> {
  return request(transferRemoveRequest(id))
}

export function submitTransfer(
  id: EntityId,
  idempotencyKey: string,
): Promise<ApiResponse<HrTransferRecord>> {
  return request(transferSubmitRequest(id, idempotencyKey))
}

/** 离职单 API 薄包装（#379）。 */
export function saveResign(form: HrResignForm): Promise<ApiResponse<HrResignRecord>> {
  return request(resignSaveRequest(form))
}

export function updateResign(form: HrResignForm): Promise<ApiResponse<HrResignRecord>> {
  return request(resignUpdateRequest(form))
}

export function removeResign(id: EntityId): Promise<ApiResponse<void>> {
  return request(resignRemoveRequest(id))
}

export function submitResign(
  id: EntityId,
  idempotencyKey: string,
): Promise<ApiResponse<HrResignRecord>> {
  return request(resignSubmitRequest(id, idempotencyKey))
}
