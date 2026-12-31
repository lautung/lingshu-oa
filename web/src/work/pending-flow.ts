import { presentConditionRecords, type ConditionRecordView } from '@/work/condition-records'
import { formFields } from '@/work/form-values'
import {
  parseFormValues,
  pendingTaskLabel,
  statusLabel,
  statusTagType,
  type WorkListPerspective,
} from '@/work/work-list'
import type {
  EntityId,
  PendingRowState,
  ProcessDetailPayload,
  ProcessInstanceRecord,
  ProcessTaskRecord,
  WorkRecordEntry,
  WorkSummaryField,
} from '@/types/domain'

export interface PendingTaskOption {
  taskId: EntityId
  taskName: string
  actionKind?: string
  suspended: boolean
  overdue?: boolean
  autoUrged?: boolean
  label: string
}

export function presentPendingTasks(
  pendingRow: PendingRowState | null | undefined,
): PendingTaskOption[] {
  if (!pendingRow) return []
  const tasks = Array.isArray(pendingRow.pendingTasks) ? pendingRow.pendingTasks : []
  return tasks
    .filter(
      (task): task is ProcessTaskRecord => !!task && task.taskId != null && task.taskId !== '',
    )
    .map((task) => ({
      taskId: task.taskId as EntityId,
      taskName: task.taskName || '',
      actionKind: task.actionKind,
      suspended: !!task.suspended,
      ...(task.overdue ? { overdue: true } : {}),
      ...(task.autoUrged ? { autoUrged: true } : {}),
      label: pendingTaskLabel(task),
    }))
}

export interface ProcessDetailViewModel {
  id?: EntityId
  title?: string
  createTime?: string
  status?: number
  statusLabel: string
  statusTagType: 'warning' | 'success' | 'danger' | 'info'
  progressLabel: string
  recordsFirst: boolean
  formFields: WorkSummaryField[]
  records: WorkRecordEntry[]
  canApprove: boolean
  /** 查看者的待处理行状态（#288）：挂起/候选人/催办标记在详情头部呈现。 */
  pendingRow: PendingRowState | null
  /** 查看者在本审批上的待处理任务清单（#597）：多职责时据此选择要处理的任务。 */
  pendingTasks: PendingTaskOption[]
  /** 条件判断记录（#580）：按当时版本解释审批路径；无记录时为空列表，不虚构依据。 */
  conditionRecords: ConditionRecordView[]
  perspective: Partial<WorkListPerspective>
}

/**
 * 转办/加签候选过滤：按当前用户 id 排除本人，不按显示姓名（同名同事不误隐藏）。
 * 缺少当前用户 id 时无法判定本人，原样返回全部候选（不按姓名猜测），服务端写前校验兜底。
 */
export function availableActionTargets<T extends { id: EntityId }>(
  targets: T[] = [],
  currentUserId?: EntityId | '' | null,
): T[] {
  if (currentUserId === '' || currentUserId == null) return targets
  return targets.filter((target) => String(target.id) !== String(currentUserId))
}

export function presentDetail(
  payload: ProcessDetailPayload = {},
  perspective: Partial<WorkListPerspective> = {},
): ProcessDetailViewModel {
  const process: ProcessInstanceRecord = payload.process || {}
  const formValues = parseFormValues(process.formValues)
  const formShowData = formValues.formShowData || {}
  const readOnly = !!perspective.readOnly
  const emphasizeProgress = perspective.emphasis === '整体进度'

  return {
    id: process.id,
    title: process.title,
    createTime: process.createTime,
    status: process.status,
    statusLabel: statusLabel(process.status),
    statusTagType: statusTagType(process.status),
    progressLabel: emphasizeProgress ? process.description || '' : '',
    recordsFirst: emphasizeProgress,
    formFields: formFields(formShowData),
    records: (payload.processRecordList || []).map((record) => ({
      operateUser: record.operateUser,
      description: record.description,
      createTime: record.createTime,
    })),
    canApprove: !readOnly && !!payload.isApprove,
    pendingRow: payload.pendingRow || null,
    pendingTasks: presentPendingTasks(payload.pendingRow),
    conditionRecords: presentConditionRecords(payload.conditionRecords),
    perspective,
  }
}
