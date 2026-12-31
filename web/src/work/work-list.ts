import {
  WORK_LIST_KINDS,
  returnPathOfRoute,
  workDetailPath,
  workListKindOf,
  workListPath,
  type WorkListKind,
} from '@/router/paths'
import { formFields } from '@/work/form-values'
import type { RouteLocationNormalizedLoaded } from 'vue-router'
import type {
  ApiRequestConfig,
  EntityId,
  FormDataRecord,
  PageResult,
  ProcessFormValues,
  ProcessInstanceRecord,
  ProcessTaskRecord,
  PresentedTaskOption,
  PresentedWorkListRecord,
} from '@/types/domain'

const LIST_HIDDEN_FIELD_KEYS = ['图片']

const LIST_ENDPOINTS: Record<WorkListKind, string> = {
  [WORK_LIST_KINDS.PENDING]: 'findPending',
  [WORK_LIST_KINDS.PROCESSED]: 'findProcessed',
  [WORK_LIST_KINDS.STARTED]: 'findStarted',
  [WORK_LIST_KINDS.COPIED]: 'findCarbonCopied',
}

export interface WorkListDefinition {
  title: string
  subtitle: string
  emptyDescription: string
  readOnly: boolean
  emphasis: string
  relationLabel: string
}

const LIST_PAGES: Record<WorkListKind, WorkListDefinition> = {
  [WORK_LIST_KINDS.PENDING]: {
    title: '待处理',
    subtitle: '当前轮到您处理的审批事项，包含直接指派、候选待认领及加签任务',
    emptyDescription: '暂无待处理审批',
    readOnly: false,
    emphasis: '审批动作',
    relationLabel: '等待我处理',
  },
  [WORK_LIST_KINDS.PROCESSED]: {
    title: '已处理',
    subtitle: '您已通过或拒绝处理过的审批记录',
    emptyDescription: '暂无已处理审批',
    readOnly: true,
    emphasis: '回看',
    relationLabel: '我已处理',
  },
  [WORK_LIST_KINDS.STARTED]: {
    title: '已发起',
    subtitle: '由您发起的全部审批请求，可查看进度、催办或撤回',
    emptyDescription: '暂无已发起审批',
    readOnly: true,
    emphasis: '整体进度',
    relationLabel: '我发起的审批',
  },
  [WORK_LIST_KINDS.COPIED]: {
    title: '抄送我的',
    subtitle: '抄送给您知情的审批记录，仅作只读查阅',
    emptyDescription: '暂无抄送审批',
    readOnly: true,
    emphasis: '知情',
    relationLabel: '抄送给我',
  },
}

export interface WorkListPage {
  kind: WorkListKind
  title: string
  emptyDescription: string
  records: PresentedWorkListRecord[]
  total: number
  pages: number
}

export interface WorkListPerspective {
  kind: WorkListKind | null
  title: string
  returnPath: string
  readOnly: boolean
  emphasis: string
}

export function statusLabel(status: number | undefined): string {
  if (status === 1) return '审批中'
  if (status === 2) return '审批通过'
  if (status === -1) return '审批拒绝'
  if (status === -2) return '已撤回'
  return ''
}

export type StatusTagType = 'warning' | 'success' | 'danger' | 'info'

export function statusTagType(status: number | undefined): StatusTagType {
  if (status === 1) return 'warning'
  if (status === 2) return 'success'
  if (status === -1) return 'danger'
  if (status === -2) return 'info'
  return 'info'
}

export function parseFormValues(formValues: unknown): ProcessFormValues {
  if (!formValues) {
    return { formShowData: {} }
  }
  if (typeof formValues === 'object') {
    return formValues as ProcessFormValues
  }
  if (typeof formValues !== 'string') {
    return { formShowData: {} }
  }
  try {
    const parsed: unknown = JSON.parse(formValues)
    return typeof parsed === 'object' && parsed !== null
      ? (parsed as ProcessFormValues)
      : { formShowData: {} }
  } catch {
    return { formShowData: {} }
  }
}

export function summaryFields(formShowData: FormDataRecord = {}) {
  return formFields(formShowData).filter((field) => !LIST_HIDDEN_FIELD_KEYS.includes(field.key))
}

/**
 * 待办任务展示文案（#597）：优先 BPMN 节点名，缺名时按动作面回退。
 * 同一审批多个任务时客户端据此让用户明确选择要处理的任务。
 */
export function pendingTaskLabel(task: ProcessTaskRecord = {}): string {
  if (task.taskName) return task.taskName
  if (task.actionKind === 'ADD_SIGN') return '加签任务'
  if (task.actionKind === 'CANDIDATE') return '候选人任务'
  return '待处理任务'
}

/**
 * 待处理行任务选择项（#597）：优先使用服务端下发的 pendingTasks 全量清单；
 * 旧响应没有清单时回退为行上的单个 taskId，保证串行审批行为不变。
 */
function presentTaskOptions(
  kind: WorkListKind,
  record: ProcessInstanceRecord = {},
): PresentedTaskOption[] {
  if (kind !== WORK_LIST_KINDS.PENDING) return []
  const source =
    Array.isArray(record.pendingTasks) && record.pendingTasks.length
      ? record.pendingTasks
      : record.taskId != null && record.taskId !== ''
        ? [
            {
              taskId: record.taskId,
              actionKind: record.actionKind,
              suspended: record.suspended,
              overdue: record.overdue,
              autoUrged: record.autoUrged,
            },
          ]
        : []
  const seen = new Set<string>()
  return source
    .filter((task) => !!task && task.taskId != null && task.taskId !== '')
    .filter((task) => {
      const key = String(task.taskId)
      if (seen.has(key)) return false
      seen.add(key)
      return true
    })
    .map((task) => ({
      taskId: task.taskId as EntityId,
      taskName: task.taskName || '',
      actionKind: task.actionKind,
      suspended: !!task.suspended,
      ...(task.overdue ? { overdue: true } : {}),
      ...(task.autoUrged ? { autoUrged: true } : {}),
      label: pendingTaskLabel(task),
      detailPath: workDetailPath(kind, { id: record.id, taskId: task.taskId }),
    }))
}

/**
 * 待处理行状态文案（#288，ADR 0068）：挂起行「等待加签人处理」、候选人行「候选人之一，
 * 处理即认领」；其余（含加签行）维持默认关系文案。与服务端下发的行标记一一对应。
 */
export function pendingRowLabel(
  record: Pick<ProcessInstanceRecord, 'actionKind' | 'suspended'>,
): string {
  if (record.suspended) return '等待加签人处理'
  if (record.actionKind === 'CANDIDATE') return '候选人之一，处理即认领'
  return ''
}

export function workListDefinition(kind: WorkListKind): WorkListDefinition {
  return LIST_PAGES[kind]
}

export function workListRequest(kind: WorkListKind, page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `/admin/process/${encodeURIComponent(LIST_ENDPOINTS[kind])}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

function presentWorkListItem(
  kind: WorkListKind,
  record: ProcessInstanceRecord = {},
): PresentedWorkListRecord {
  const page = LIST_PAGES[kind]
  const formValues = parseFormValues(record.formValues)
  const formShowData = formValues.formShowData || {}

  return {
    id: record.id,
    taskId: record.taskId,
    title: record.title,
    name: record.name,
    processTypeName: record.processTypeName,
    processTemplateName: record.processTemplateName,
    createTime: record.createTime,
    status: record.status,
    statusLabel: statusLabel(record.status),
    statusTagType: statusTagType(record.status),
    summaryFields: summaryFields(formShowData),
    detailPath: workDetailPath(kind, record),
    kind,
    relationLabel: page.relationLabel,
    progressLabel: kind === WORK_LIST_KINDS.STARTED ? record.description || '' : '',
    rowKey: record.taskId ? `${record.id}-${record.taskId}` : String(record.id),
    pendingRowLabel: kind === WORK_LIST_KINDS.PENDING ? pendingRowLabel(record) : '',
    urged: kind === WORK_LIST_KINDS.PENDING && record.urged === true,
    ...(kind === WORK_LIST_KINDS.PENDING && record.overdue === true ? { overdue: true } : {}),
    ...(kind === WORK_LIST_KINDS.PENDING && record.autoUrged === true ? { autoUrged: true } : {}),
    pendingTasks: presentTaskOptions(kind, record),
  }
}

export function presentWorkList(
  kind: WorkListKind,
  page: PageResult<ProcessInstanceRecord> = {},
): WorkListPage {
  const definition = LIST_PAGES[kind]
  return {
    kind,
    title: definition.title,
    emptyDescription: definition.emptyDescription,
    records: (page.records || []).map((record) => presentWorkListItem(kind, record)),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

export function workListPerspective(kind: WorkListKind): WorkListPerspective {
  const definition = LIST_PAGES[kind]
  return {
    kind,
    title: definition.title,
    returnPath: workListPath(kind),
    readOnly: definition.readOnly,
    emphasis: definition.emphasis,
  }
}

export function workListPerspectiveFromRoute(
  route: Pick<RouteLocationNormalizedLoaded, 'meta' | 'path'>,
): WorkListPerspective {
  const kind = workListKindOf(route.meta)
  if (!kind) {
    return {
      kind: null,
      title: '',
      returnPath: returnPathOfRoute(route.path),
      readOnly: true,
      emphasis: '',
    }
  }
  return workListPerspective(kind)
}
