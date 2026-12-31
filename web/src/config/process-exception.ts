import type {
  ApiRequestConfig,
  ProcessExceptionListItem,
  ProcessExceptionRecord,
  ProcessReassignListItem,
  ProcessReassignRecord,
} from '@/types/domain'
import { requiredRule, type RequiredRule } from './form-rules'

const PROCESS_EXCEPTION_API = '/admin/process/exception'

/** 审批异常清单页的独立按钮点（V173 种子，#602）。 */
export const PROCESS_EXCEPTION_PERMISSIONS = {
  reassign: 'process:exception:reassign',
} as const

export const EXCEPTION_TYPE_LABELS: Record<string, string> = {
  HANDLER_DISABLED: '处理人账号停用',
  HANDLER_MISSING: '处理人不存在',
  HANDLER_UNAVAILABLE: '任务无人可审',
  NO_APPROVER_BLOCKED: '无人可审阻断',
}

export const EXCEPTION_PHASE_LABELS: Record<string, string> = {
  START: '发起阻断',
  MIDWAY: '中途阻断',
  TASK: '已创建任务',
}

export const EXCEPTION_TASK_KIND_LABELS: Record<string, string> = {
  ENGINE: '引擎任务',
  ADD_SIGN: '加签任务',
}

export const REASSIGN_REASON_MAX_LENGTH = 200
/** 改派目标候选远程搜索去抖间隔（毫秒）。 */
export const REASSIGN_TARGET_SEARCH_DEBOUNCE_MS = 300

export function presentExceptionRecord(
  record: ProcessExceptionRecord = {},
): ProcessExceptionListItem {
  const exceptionType = record.exceptionType || ''
  const phase = record.phase || ''
  const taskKind = record.taskKind || ''
  const taskId = record.taskId == null ? '' : String(record.taskId)
  const taskKindLabel = EXCEPTION_TASK_KIND_LABELS[taskKind] || taskKind
  const handlerName = record.handlerName || record.handlerUsername || ''
  return {
    ...record,
    id: record.id == null ? '' : record.id,
    rowKey: `${record.id ?? ''}:${record.processId ?? ''}:${taskId}`,
    exceptionTypeLabel: EXCEPTION_TYPE_LABELS[exceptionType] || exceptionType || '—',
    phaseLabel: EXCEPTION_PHASE_LABELS[phase] || phase || '—',
    taskKindLabel,
    taskSummary: taskId ? `${taskKindLabel || '任务'} ${taskId}` : '—',
    handlerLabel: handlerName || '—',
    processLabel: record.processCode || (record.processId == null ? '发起阻断（未生成审批）' : '—'),
    reassignable: record.reassignable === true,
    occurredAtText: record.occurredAt || '—',
  }
}

export function presentReassignRecord(record: ProcessReassignRecord = {}): ProcessReassignListItem {
  return {
    ...record,
    id: record.id == null ? '' : record.id,
    processLabel: record.processCode || (record.processId == null ? '—' : String(record.processId)),
    previousUserLabel: record.previousUserName || '—',
    targetUserLabel: record.targetUserName || '—',
    createTimeText: record.createTime || '—',
  }
}

export function listRequest(page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_EXCEPTION_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

export function reassignmentsRequest(page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_EXCEPTION_API}/reassignments/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

export function targetsRequest(processId: string | number, keyword = ''): ApiRequestConfig {
  const trimmed = keyword.trim()
  return {
    method: 'get',
    url: `${PROCESS_EXCEPTION_API}/targets/${encodeURIComponent(String(processId))}`,
    ...(trimmed ? { params: { keyword: trimmed } } : {}),
  }
}

export function reassignRequest(payload: {
  processId: string | number
  taskId: string | number
  targetUserId: string | number
  reason: string
}): ApiRequestConfig {
  return {
    method: 'post',
    url: `${PROCESS_EXCEPTION_API}/reassign`,
    data: {
      processId: payload.processId,
      taskId: payload.taskId,
      targetUserId: payload.targetUserId,
      reason: payload.reason.trim(),
    },
  }
}

export interface ReassignFormState {
  processId: string | number
  taskId: string
  targetUserId: string | number | ''
  reason: string
}

export function emptyReassignForm(): ReassignFormState {
  return {
    processId: '',
    taskId: '',
    targetUserId: '',
    reason: '',
  }
}

export function formRules(): Record<'targetUserId' | 'reason', RequiredRule[]> {
  return {
    targetUserId: [requiredRule('改派目标不能为空')],
    reason: [requiredRule('改派原因不能为空')],
  }
}

export function reassignConfirmMessage(row: ProcessExceptionListItem, targetName: string): string {
  const oldName = row.handlerLabel || '原处理人'
  return `确认将「${row.title || row.processLabel}」的处理人从 ${oldName} 改派给 ${targetName || '新处理人'}？原处理人与原因将留痕，已完成决定不会重置。`
}
