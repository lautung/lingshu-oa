import request from '@/request/request'
import {
  listRequest,
  reassignmentsRequest,
  reassignRequest,
  targetsRequest,
} from '@/config/process-exception'
import type {
  ApiResponse,
  ProcessExceptionRecord,
  ProcessReassignRecord,
  ProcessReassignTarget,
} from '@/types/domain'

export function listExceptions(
  page: number,
  limit: number,
): Promise<ApiResponse<{ records?: ProcessExceptionRecord[]; total?: number }>> {
  return request(listRequest(page, limit))
}

export function listReassignments(
  page: number,
  limit: number,
): Promise<ApiResponse<{ records?: ProcessReassignRecord[]; total?: number }>> {
  return request(reassignmentsRequest(page, limit))
}

export function listReassignTargets(
  processId: string | number,
  keyword = '',
): Promise<ApiResponse<ProcessReassignTarget[]>> {
  return request(targetsRequest(processId, keyword))
}

export function reassignException(payload: {
  processId: string | number
  taskId: string | number
  targetUserId: string | number
  reason: string
}): Promise<ApiResponse<void>> {
  return request(reassignRequest(payload))
}
