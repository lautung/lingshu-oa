import request from '@/request/request'
import {
  myClaimGetRequest,
  myClaimRemoveRequest,
  myClaimSaveRequest,
  myClaimSubmitRequest,
  myClaimUpdateRequest,
} from '@/config/expense'
import type { ApiResponse, EntityId, ExpenseClaimForm, ExpenseClaimRecord } from '@/types/domain'

/** 我的报销单写与详情读（#384，ADR 0072）：列表读由页面把 config 的请求交给列表工厂。 */
export function getMyClaim(id: EntityId): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimGetRequest(id))
}

export function saveMyClaim(form: ExpenseClaimForm): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimSaveRequest(form))
}

export function updateMyClaim(form: ExpenseClaimForm): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimUpdateRequest(form))
}

export function removeMyClaim(id: EntityId): Promise<ApiResponse<null>> {
  return request<null>(myClaimRemoveRequest(id))
}

export function submitMyClaim(
  id: EntityId,
  idempotencyKey: string,
): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimSubmitRequest(id, idempotencyKey))
}
