import { markRaw, reactive, readonly } from 'vue'
import { classifySubmissionFailure } from '@/request/submission-outcome'
import { getDefaultPostLoginRoute } from '@/navigation/constants'
import { processTemplateListPath, templateSetPath } from '@/router/paths'
import type { RequestScope } from '@/request/request-scope'
import type {
  ApiRequestConfig,
  EntityId,
  PresentedProcessTemplate,
  ProcessTypeRecord,
  ProcessTemplateRecord,
} from '@/types/domain'
import { requiredRule, type RequiredRule } from './form-rules'
import {
  buildSimulationTestData,
  parseSimulationApplicants,
  parseSimulationResult,
  parseSimulationScenario,
  parseSimulationScenarioRerun,
  parseSimulationScenarios,
  simulationInputFields,
  type SimulationApplicant,
  type SimulationResult,
  type SimulationScenario,
  type SimulationScenarioRerunResult,
} from './process-simulation'
import {
  DESIGN_FRAGMENT_PAGE_SIZE,
  designFragmentCandidate as designFragmentCandidateOf,
  designFragmentInsertAnchor,
  fragmentDeleteRequest,
  fragmentInsertRequest,
  fragmentListRequest,
  fragmentSaveRequest,
  parseDesignFragment,
  parseDesignFragmentInsert,
  parseDesignFragmentPage,
  resolveDesignFragmentName,
  type DesignFragment,
  type DesignFragmentCandidate,
  type DesignFragmentInsertResult,
} from './process-fragments'
import {
  parsePublishCheckResult,
  parsePublishSchedule,
  publishCheckRequest,
  publishScheduleAtError,
  publishScheduleLocked,
  releaseNoteError,
  schedulePublishRequest,
  warningCodesOf,
  type PublishCheckResult,
} from './process-publish'
import {
  addApprovalNode as appendApprovalNode,
  addApprovalToBranch as appendApprovalToBranch,
  addApprovalToPath as appendApprovalToPath,
  addBranchCondition as appendBranchCondition,
  addBranchConditionGroup as appendBranchConditionGroup,
  addConditionNode as appendConditionNode,
  addConditionToBranch as appendConditionToBranch,
  addConditionToPath as appendConditionToPath,
  addDesignBranch as appendDesignBranch,
  addParallelNode as appendParallelNode,
  addParallelPath as appendParallelPath,
  allDesignNodes,
  blankDesign,
  canMoveDesignNode,
  cloneDesign,
  conditionFieldsFromForm,
  copyDesignNodes as copyNodesInDesign,
  designBranchImpact,
  designIssues,
  designMoveTargets as designMoveTargetsInDesign,
  designNodeImpact,
  designNodeSelection,
  designNodesImpact,
  findDesignNode,
  isConditionNode,
  isParallelNode,
  moveDesignBranch as moveBranchInDesign,
  moveDesignNode as moveNodeInDesign,
  moveDesignNodes as moveNodesInDesign,
  previewDesignNodesMove,
  reorderDesignBranch as reorderBranchInDesign,
  parseConditionFieldCatalog,
  parseDesignDefinitionText,
  removeBranchCondition as removeConditionFromBranch,
  removeDesignBranch as removeBranchFromDesign,
  removeDesignNode as removeNodeInDesign,
  removeDesignNodes as removeNodesInDesign,
  removeParallelPath as removePathFromParallel,
  renameDesignBranch as renameBranchInDesign,
  renameDesignNode as renameNodeInDesign,
  renameParallelPath as renamePathInParallel,
  serializeDesignDefinition,
  updateBranchCondition as updateConditionInBranch,
  updateDesignNodeApprovalMode as updateNodeApprovalModeInDesign,
  updateDesignNodeApprover as updateNodeApproverInDesign,
  updateDesignNodeBackupApprover as updateNodeBackupApproverInDesign,
  updateDesignNodeSelfApproval as updateNodeSelfApprovalInDesign,
  updateDesignNodeTimeLimit as updateNodeTimeLimitInDesign,
  type DesignApprovalMode,
  type DesignCondition,
  type DesignConditionField,
  type DesignDefinition,
  type DesignIssue,
  type DesignMovePreview,
  type DesignMoveResult,
  type DesignMoveTargetOption,
  type DesignNode,
  type DesignNodeApprover,
  type DesignNodeImpact,
  type DesignNodeSelfApproval,
} from './process-design'
import {
  TEMPLATE_CONFLICT_MESSAGE,
  TEMPLATE_SCHEDULE_LOCK_MESSAGE,
  emptyForm,
  zipUploadError,
} from './process-template'
import {
  packageReportRequest,
  parsePackageReport,
  parseUploadedPackageReport,
  type PackageReport,
} from './process-package-report'

const API = '/admin/process/processTemplate'
const LIST = processTemplateListPath()
/** 可视化版本停止编辑后自动保存的等待时长（#607，ADR 0099）。 */
export const TEMPLATE_AUTO_SAVE_DELAY_MS = 30_000
export type TemplateSaveStatus =
  'saved' | 'unsaved' | 'saving' | 'conflict' | 'uncertain' | 'locked'
export const TEMPLATE_SAVE_STATUS_LABELS: Record<TemplateSaveStatus, string> = {
  saved: '已保存',
  unsaved: '有未保存修改',
  saving: '保存中…',
  conflict: '保存冲突，已暂停保存',
  uncertain: '保存结果待确认，已暂停编辑与重试',
  locked: '已预约发布，已暂停编辑与自动保存',
}
export function templateSaveStatusLabel(status: string | undefined): string {
  return TEMPLATE_SAVE_STATUS_LABELS[status as TemplateSaveStatus] || ''
}
interface Design {
  rule: unknown[]
  option: Record<string, unknown>
}
interface Designer {
  setRule(rule: unknown[]): void
  setOption(option: Record<string, unknown>): void
  getRule(): unknown
  getOption(): unknown
}
interface EditorOptions {
  openScope: () => RequestScope
  entryId(): string
  designer(): Promise<Designer>
  /** 当前账号是否可编辑该模板（新建看 add、已保存版本看 edit/upload）；缺省允许（模块单测）。 */
  canEdit?(targetId: EntityId | undefined): boolean
  /** 当前账号是否可发布；缺省允许（服务端仍强制）。 */
  canPublish?(): boolean
  confirm(
    message: string,
    kind: 'leave' | 'end-editing' | 'discard-approvers' | 'delete-design' | 'replace-design',
  ): Promise<boolean>
  dismissConfirm(): void
  notify(message: string, level: 'success' | 'warning'): void
  navigate(path: string): void
  replace(path: string): void
  openList(path: string): void
}
interface ZipReference {
  name: string
  path: string
  key: string
}
type Phase =
  | 'loading'
  | 'load-error'
  | 'ready'
  | 'design-error'
  | 'readonly'
  | 'saving'
  | 'uncertain'
  | 'closed'

/** 节点审批人来源（ADR 0069）：BPMN 写死不是规则行——没有规则的节点沿用 zip 里的 assignee。 */
export const APPROVER_SOURCE_OPTIONS = [
  { value: 'BPMN_ASSIGNEE', label: 'BPMN 写死' },
  { value: 'DEPT_LEADER', label: '部门负责人' },
  { value: 'OLD_DEPT_LEADER', label: '原部门负责人' },
  { value: 'NEW_DEPT_LEADER', label: '目标部门负责人' },
  { value: 'ROLE', label: '角色' },
  { value: 'POST', label: '岗位' },
] as const

export type ApproverSourceChoice = (typeof APPROVER_SOURCE_OPTIONS)[number]['value'] | ''
type RuleSourceType = 'DEPT_LEADER' | 'OLD_DEPT_LEADER' | 'NEW_DEPT_LEADER' | 'ROLE' | 'POST'

/** 配置页一个节点的审批人选择行：key 是 BPMN userTask id，来源与目标由管理员编辑。 */
export interface ApproverRow {
  key: string
  name: string
  assignee: string
  sourceType: ApproverSourceChoice
  targetId: EntityId | ''
}

/** 角色/岗位目标选项（id + 展示名）。 */
export interface ApproverTargetOption {
  id: EntityId
  name: string
}

interface ApproverNodeRef {
  key: string
  name: string
  assignee: string
}

interface ApproverRuleLine {
  taskDefinitionKey: string
  sourceType: RuleSourceType
  targetId: EntityId | ''
}

function errorMessage(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
}
function validDesign(rule: unknown, option: unknown): Design {
  if (!Array.isArray(rule) || !option || typeof option !== 'object' || Array.isArray(option))
    throw new Error('表单设计内容损坏或不兼容，请重试读取或返回')
  return { rule, option: option as Record<string, unknown> }
}

function isRuleSource(value: unknown): value is RuleSourceType {
  return (
    value === 'DEPT_LEADER' ||
    value === 'OLD_DEPT_LEADER' ||
    value === 'NEW_DEPT_LEADER' ||
    value === 'ROLE' ||
    value === 'POST'
  )
}

function ruleNeedsTarget(sourceType: RuleSourceType): boolean {
  return sourceType === 'ROLE' || sourceType === 'POST'
}

function targetIdOf(value: unknown): EntityId | '' {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) return value.trim()
  return ''
}

/** 一次读取的形状校验（GET approverRules）：不认识的数据当读取失败，不静默丢配置。 */
function parseApproverConfig(data: unknown): {
  nodes: ApproverNodeRef[]
  rules: ApproverRuleLine[]
} {
  const fail = () => new Error('审批人配置读取结果不完整，请重试')
  if (!data || typeof data !== 'object' || Array.isArray(data)) throw fail()
  const { userTasks, rules } = data as { userTasks?: unknown; rules?: unknown }
  if (!Array.isArray(userTasks) || !Array.isArray(rules)) throw fail()
  const nodes = userTasks.map((task): ApproverNodeRef => {
    if (!task || typeof task !== 'object') throw fail()
    const key = (task as { key?: unknown }).key
    if (typeof key !== 'string' || !key.trim()) throw fail()
    const name = (task as { name?: unknown }).name
    const assignee = (task as { assignee?: unknown }).assignee
    return {
      key,
      name: typeof name === 'string' ? name : '',
      assignee: typeof assignee === 'string' ? assignee : '',
    }
  })
  const lines = rules.map((rule): ApproverRuleLine => {
    if (!rule || typeof rule !== 'object') throw fail()
    const taskDefinitionKey = (rule as { taskDefinitionKey?: unknown }).taskDefinitionKey
    const sourceType = (rule as { sourceType?: unknown }).sourceType
    if (typeof taskDefinitionKey !== 'string' || !taskDefinitionKey.trim()) throw fail()
    if (!isRuleSource(sourceType)) throw fail()
    const targetId = ruleNeedsTarget(sourceType)
      ? targetIdOf((rule as { targetId?: unknown }).targetId)
      : ''
    if (ruleNeedsTarget(sourceType) && targetId === '') throw fail()
    return { taskDefinitionKey, sourceType, targetId }
  })
  return { nodes, rules: lines }
}

/** 上传响应里的节点清单是已采用 zip 的权威解析结果；形状不齐时按「解析不出」处理。 */
function parseUploadedUserTasks(value: unknown): ApproverNodeRef[] {
  if (!Array.isArray(value)) return []
  return value.flatMap((task): ApproverNodeRef[] => {
    if (!task || typeof task !== 'object') return []
    const key = (task as { key?: unknown }).key
    if (typeof key !== 'string' || !key.trim()) return []
    const name = (task as { name?: unknown }).name
    const assignee = (task as { assignee?: unknown }).assignee
    return [
      {
        key,
        name: typeof name === 'string' ? name : '',
        assignee: typeof assignee === 'string' ? assignee : '',
      },
    ]
  })
}

/** 目标选项投影：角色读 roleName、岗位读 name，只留有 id 的行。 */
function targetOptions(records: unknown, nameField: 'roleName' | 'name'): ApproverTargetOption[] {
  if (!Array.isArray(records)) return []
  return records.flatMap((record): ApproverTargetOption[] => {
    if (!record || typeof record !== 'object') return []
    const id = (record as { id?: unknown }).id
    if (id == null || id === '') return []
    const name = (record as Record<string, unknown>)[nameField]
    return [{ id: id as EntityId, name: typeof name === 'string' ? name : '' }]
  })
}

/**
 * 节点行装配：已编辑选择优先（换 zip 后同 key 保留），其次落库规则，
 * 都没有时回落 BPMN 写死；无 assignee 且无规则的节点是「未配置」，发布会被拒绝。
 */
function approverRows(
  nodes: ApproverNodeRef[],
  previous: ApproverRow[],
  rules: ApproverRuleLine[],
): ApproverRow[] {
  const choiceByKey = new Map<
    string,
    { sourceType: ApproverSourceChoice; targetId: EntityId | '' }
  >()
  for (const row of previous)
    choiceByKey.set(row.key, { sourceType: row.sourceType, targetId: row.targetId })
  for (const rule of rules)
    if (!choiceByKey.has(rule.taskDefinitionKey))
      choiceByKey.set(rule.taskDefinitionKey, {
        sourceType: rule.sourceType,
        targetId: rule.targetId,
      })
  return nodes.map((node) => {
    const choice = choiceByKey.get(node.key)
    const sourceType = choice?.sourceType || (node.assignee ? 'BPMN_ASSIGNEE' : '')
    return {
      key: node.key,
      name: node.name || node.key,
      assignee: node.assignee,
      sourceType,
      targetId:
        choice && (choice.sourceType === 'ROLE' || choice.sourceType === 'POST')
          ? choice.targetId
          : '',
    }
  })
}

function loadedForm(record: ProcessTemplateRecord, id: EntityId): PresentedProcessTemplate {
  const form = emptyForm()
  const textFields = [
    'name',
    'iconUrl',
    'description',
    'formProps',
    'formOptions',
    'processDefinitionPath',
    'processDefinitionKey',
    'designDefinition',
  ] as const
  for (const field of textFields) {
    const value = record[field]
    if (value != null && typeof value !== 'string')
      throw new Error('审批模板内容格式不兼容，请重试读取或返回')
    form[field] = value ?? ''
  }
  if (record.processTypeId != null && !['string', 'number'].includes(typeof record.processTypeId))
    throw new Error('审批类型无法确认，请重试读取或返回')
  form.processTypeId = record.processTypeId ?? ''
  const rawPurpose = record.templatePurpose
  if (rawPurpose != null && typeof rawPurpose !== 'string')
    throw new Error('模板用途无法确认，请重试读取或返回')
  if (rawPurpose && !['GENERAL', 'BUSINESS', 'UNKNOWN'].includes(rawPurpose))
    throw new Error('模板用途无法确认，请重试读取或返回')
  if (record.templateBusinessType != null && typeof record.templateBusinessType !== 'string')
    throw new Error('业务类型无法确认，请重试读取或返回')
  form.purpose = rawPurpose === 'UNKNOWN' ? '' : rawPurpose === 'BUSINESS' ? 'BUSINESS' : 'GENERAL'
  form.businessType = record.templateBusinessType ?? ''
  form.purposeLocked = record.purposeLocked === true
  const source = record.processSource
  if (source != null && source !== 'UPLOAD' && source !== 'VISUAL')
    throw new Error('流程来源无法确认，请重试读取或返回')
  form.processSource = source === 'VISUAL' ? 'VISUAL' : 'UPLOAD'
  form.versionNo = typeof record.versionNo === 'number' ? record.versionNo : 1
  form.templateEnabled = record.templateEnabled !== false
  if (record.restoredFromVersionNo != null) {
    if (typeof record.restoredFromVersionNo !== 'number')
      throw new Error('恢复来源无法确认，请重试读取或返回')
    form.restoredFromVersionNo = record.restoredFromVersionNo
  }
  if (record.restoredFromVersionId != null) {
    if (!['string', 'number'].includes(typeof record.restoredFromVersionId))
      throw new Error('恢复来源无法确认，请重试读取或返回')
    form.restoredFromVersionId = record.restoredFromVersionId
  }
  if (record.revision != null) {
    if (
      typeof record.revision !== 'number' ||
      !Number.isInteger(record.revision) ||
      record.revision < 0
    )
      throw new Error('模板修订无法确认，请重试读取或返回')
    form.revision = record.revision
  }
  const publishSchedule = parsePublishSchedule(record.publishSchedule)
  if (publishSchedule) form.publishSchedule = publishSchedule
  form.id = id
  form.status = record.status!
  return form
}

/** One opening owns the entire edit; HTTP and designer cooperation stay behind this interface. */
export function createTemplateEditor(options: EditorOptions) {
  let releaseCurrent = () => {}
  function open(rawId?: EntityId, initialStep?: number) {
    // 空串查询参数（?id=）按无 id 新建处理，不能拼出 /get/ 空路径。
    let id = rawId === '' || rawId == null ? undefined : rawId
    const requestedStep =
      typeof initialStep === 'number' &&
      Number.isInteger(initialStep) &&
      initialStep >= 0 &&
      initialStep <= 3
        ? initialStep
        : null
    releaseCurrent()
    const scope = options.openScope()
    let released = false
    let leftIntentionally = false
    const current = () => !released && scope.current()
    const request = <TData = unknown>(config: ApiRequestConfig, isRelevant?: () => boolean) =>
      scope.request<TData>(config, isRelevant ? () => current() && isRelevant() : () => current())
    const state = reactive({
      phase: 'loading' as Phase,
      step: 0,
      form: emptyForm(),
      currentVersionNo: 0,
      types: [] as ProcessTypeRecord[],
      error: '',
      uploadError: '',
      zipStatus: 'empty' as 'empty' | 'uploading' | 'ready' | 'error',
      zip: null as ZipReference | null,
      design: blankDesign() as DesignDefinition,
      undoStack: [] as string[],
      redoStack: [] as string[],
      businessConditionFields: [] as DesignConditionField[],
      conditionCatalogBusinessType: '',
      conditionCatalogError: '',
      selectedNodeId: '',
      selectedNodeIds: [] as string[],
      designMoveTargetId: '',
      designFragments: [] as DesignFragment[],
      designFragmentsTotal: 0,
      designFragmentsStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      designFragmentsError: '',
      designFragmentsLoadingMore: false,
      designFragmentName: '',
      designFragmentError: '',
      designFragmentSaving: false,
      designFragmentDeletingId: '' as EntityId | '',
      designFragmentInsertingId: '' as EntityId | '',
      approvers: [] as ApproverRow[],
      approverStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      approverError: '',
      approverSaving: false,
      approverSaveError: '',
      approverDirty: false,
      approverRoles: [] as ApproverTargetOption[],
      approverPosts: [] as ApproverTargetOption[],
      approverUsers: [] as ApproverTargetOption[],
      approverOptionsError: '',
      packageReport: null as PackageReport | null,
      packageReportStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      packageReportError: '',
      simulationApplicants: [] as SimulationApplicant[],
      simulationApplicantsStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      simulationApplicantsError: '',
      simulationApplicantId: '' as EntityId | '',
      simulationTestData: {} as Record<string, string | string[]>,
      simulationResult: null as SimulationResult | null,
      simulationRunning: false,
      simulationError: '',
      simulationScenarios: [] as SimulationScenario[],
      simulationScenariosStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      simulationScenariosError: '',
      simulationScenarioName: '',
      simulationScenarioSaving: false,
      simulationScenarioError: '',
      simulationScenarioDeletingId: '' as EntityId | '',
      simulationScenarioRerunRunning: false,
      simulationScenarioRerunResult: null as SimulationScenarioRerunResult | null,
      simulationScenarioRerunError: '',
      publishCheck: null as PublishCheckResult | null,
      publishCheckStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      publishCheckError: '',
      confirmedWarnings: [] as string[],
      releaseNote: '',
      publishing: false,
      publishError: '',
      dirty: false,
      saveConflict: false,
      capturing: false,
      leaving: false,
      snapshot: null as PresentedProcessTemplate | null,
      get inspectionDesign(): Design | null {
        if (!state.snapshot) return null
        // form-create initializes its own rule data; every renderer gets a copy of the fixed JSON.
        const design = validDesign(
          JSON.parse(state.snapshot.formProps),
          JSON.parse(state.snapshot.formOptions),
        )
        const form = design.option.form
        return markRaw({
          rule: design.rule,
          option: {
            ...design.option,
            form: { ...(form && typeof form === 'object' ? form : {}), disabled: true },
            submitBtn: false,
            resetBtn: false,
          },
        })
      },
      /** 预约发布锁定（#604）：待执行预约期间禁止编辑、保存、发布与自动保存。 */
      get scheduleLocked(): boolean {
        return publishScheduleLocked(state.form)
      },
      get canEdit(): boolean {
        return (
          current() &&
          state.phase === 'ready' &&
          !state.capturing &&
          !state.leaving &&
          !state.scheduleLocked &&
          (options.canEdit ? options.canEdit(id) : true)
        )
      },
      get canNavigateSteps(): boolean {
        return (
          state.canEdit ||
          (current() &&
            !!state.snapshot &&
            ['saving', 'uncertain'].includes(state.phase) &&
            !state.leaving)
        )
      },
      get canSave(): boolean {
        if (!state.canEdit || state.saveConflict) return false
        // 片段插入在途与保存互斥：避免保存把 phase 切到 saving 后插入结果被静默丢弃。
        if (state.designFragmentInsertingId !== '') return false
        if (!state.form.name.trim() || !state.form.processTypeId) return false
        if (!state.form.purpose) return false
        if (state.form.purpose === 'BUSINESS' && !state.form.businessType.trim()) return false
        if (state.form.processSource === 'VISUAL') {
          return allDesignNodes(state.design).every((node) => node.name.trim() !== '')
        }
        return state.zipStatus === 'ready' && !!state.zip?.path && !!state.zip?.key
      },
      /** 明确的保存状态（#607，ADR 0099）：已保存/未保存修改/保存中/冲突/待确认/预约锁定。 */
      get saveStatus(): TemplateSaveStatus {
        if (state.scheduleLocked) return 'locked'
        if (state.phase === 'saving') return 'saving'
        if (state.phase === 'uncertain') return 'uncertain'
        if (state.saveConflict) return 'conflict'
        if (state.dirty) return 'unsaved'
        return 'saved'
      },
      get canEditDesign(): boolean {
        return current() && state.canEdit && state.form.processSource === 'VISUAL'
      },
      get canUndoDesign(): boolean {
        return state.canEditDesign && state.undoStack.length > 0
      },
      get canRedoDesign(): boolean {
        return state.canEditDesign && state.redoStack.length > 0
      },
      /** 跨分支移动可选目标（含不可用原因与预览文案）；无选择或不可编辑时为空。 */
      get designMoveTargets(): DesignMoveTargetOption[] {
        if (!state.canEditDesign || state.selectedNodeIds.length === 0) return []
        return designMoveTargetsInDesign(state.design, state.selectedNodeIds)
      },
      /** 跨分支移动前的位置预览；未选目标或不可编辑时为 null。 */
      get designMovePreview(): DesignMovePreview | null {
        if (
          !state.canEditDesign ||
          !state.designMoveTargetId ||
          state.selectedNodeIds.length === 0
        ) {
          return null
        }
        return previewDesignNodesMove(state.design, state.selectedNodeIds, state.designMoveTargetId)
      },
      /** 当前同层连续选择能否保存为流程片段（#609）：非流程片段节点返回可展示原因。 */
      get designFragmentCandidate(): DesignFragmentCandidate | null {
        if (!state.canEditDesign) return null
        return designFragmentCandidateOf(state.design, state.selectedNodeIds)
      },
      /** 片段插入位置投影：有合法选择时插到所选最后节点之后，否则追加到流程末尾。 */
      get designFragmentAnchor(): { afterNodeId: string | null; label: string } {
        return designFragmentInsertAnchor(state.design, state.selectedNodeIds)
      },
      get canSaveDesignFragment(): boolean {
        if (!state.canEditDesign || state.designFragmentSaving) return false
        const candidate = state.designFragmentCandidate
        if (!candidate?.ok) return false
        return resolveDesignFragmentName(state.designFragmentName, candidate.suggestedName).ok
      },
      get canInsertDesignFragment(): boolean {
        return (
          state.canEditDesign &&
          state.designFragments.length > 0 &&
          state.designFragmentInsertingId === ''
        )
      },
      get canLoadMoreDesignFragments(): boolean {
        return (
          state.designFragmentsStatus === 'ready' &&
          !state.designFragmentsLoadingMore &&
          state.designFragments.length < state.designFragmentsTotal
        )
      },
      get conditionFields(): readonly DesignConditionField[] {
        if (state.form.purpose === 'BUSINESS') return state.businessConditionFields
        return conditionFieldsFromForm(state.form.formProps)
      },
      get selectedDesignNode(): DesignNode | null {
        return findDesignNode(state.design, state.selectedNodeId)
      },
      get publishIssues(): DesignIssue[] {
        if (state.form.processSource === 'VISUAL') {
          return designIssues(state.design, state.conditionFields)
        }
        const issues: DesignIssue[] = []
        if (!state.zip || state.zipStatus === 'empty') {
          issues.push({ level: 'blocking', message: '尚未采用流程 zip' })
        } else if (state.zipStatus === 'uploading') {
          issues.push({ level: 'blocking', message: '流程 zip 正在上传，完成前不可保存' })
        } else if (state.zipStatus === 'error') {
          issues.push({ level: 'blocking', message: '流程 zip 上传失败，请重试或恢复旧 zip' })
        } else if (state.zipUnparsable) {
          issues.push({ level: 'blocking', message: '流程 zip 解析不出 BPMN 节点' })
        } else {
          for (const row of state.approvers) {
            if (!row.sourceType) {
              issues.push({
                level: 'blocking',
                message: `审批节点[${row.name || row.key}]缺少审批人来源`,
              })
            }
          }
          issues.push({ level: 'info', message: `共 ${state.approvers.length} 个审批节点` })
        }
        return issues
      },
      get canRestoreZip(): boolean {
        return (
          state.canEdit &&
          state.form.processSource === 'UPLOAD' &&
          !!previousZip &&
          state.zipStatus !== 'ready'
        )
      },
      /** 已采用 zip 但解析不出任何 BPMN 节点：可保存，发布会被拒绝（明示不可发布）。 */
      get zipUnparsable(): boolean {
        return (
          state.zipStatus === 'ready' &&
          state.approverStatus === 'ready' &&
          state.approvers.length === 0
        )
      },
      /** 落库规则引用了当前节点清单里已不存在的节点：保存审批人配置后清除。 */
      get staleApproverKeys(): string[] {
        if (state.zipStatus !== 'ready') return []
        const keys = new Set(state.approvers.map((row) => row.key))
        return savedRuleKeys.filter((key) => !keys.has(key))
      },
      get canEditApprovers(): boolean {
        return (
          state.canEdit && id != null && state.approverStatus === 'ready' && !state.approverSaving
        )
      },
      /** 已上传/更换的流程 zip 尚未随模板提交保存：规则会落到旧 zip 版本。 */
      get approverZipUnsaved(): boolean {
        return (
          state.zipStatus === 'ready' &&
          !!state.zip &&
          (!savedZip || state.zip.path !== savedZip.path || state.zip.key !== savedZip.key)
        )
      },
      get canSaveApprovers(): boolean {
        return (
          state.canEdit &&
          id != null &&
          state.approverStatus === 'ready' &&
          !state.approverSaving &&
          state.zipStatus === 'ready' &&
          !!state.zip &&
          !state.approverZipUnsaved &&
          state.approvers.length > 0 &&
          state.approvers.every(
            (row) =>
              (row.sourceType !== 'ROLE' && row.sourceType !== 'POST') || row.targetId !== '',
          )
        )
      },
      get canRunSimulation(): boolean {
        return (
          current() &&
          state.phase === 'ready' &&
          id != null &&
          state.form.processSource === 'VISUAL' &&
          !state.capturing &&
          !state.leaving &&
          !state.simulationRunning &&
          state.simulationApplicantId !== ''
        )
      },
      get canSaveSimulationScenario(): boolean {
        return (
          current() &&
          state.phase === 'ready' &&
          id != null &&
          state.form.processSource === 'VISUAL' &&
          !state.capturing &&
          !state.leaving &&
          !state.simulationRunning &&
          !state.simulationScenarioSaving &&
          state.simulationApplicantId !== ''
        )
      },
      get canRerunSimulationScenarios(): boolean {
        return (
          current() &&
          state.phase === 'ready' &&
          id != null &&
          state.form.processSource === 'VISUAL' &&
          !state.capturing &&
          !state.leaving &&
          !state.simulationRunning &&
          !state.simulationScenarioRerunRunning &&
          state.simulationScenarios.length > 0
        )
      },
      get warningsConfirmed(): boolean {
        const check = state.publishCheck
        if (!check || check.warnings.length === 0) return false
        return check.warnings.every((warning) => state.confirmedWarnings.includes(warning.code))
      },
      /** 服务端发布检查无阻断、模拟有效、警告已确认、发布说明已填写且修订一致时才可发布。 */
      get canPublish(): boolean {
        if (!current() || state.phase !== 'ready' || id == null) return false
        if (state.scheduleLocked) return false
        if (options.canPublish && !options.canPublish()) return false
        if (state.capturing || state.leaving || state.publishing || state.dirty) return false
        const check = state.publishCheck
        if (!check || state.publishCheckStatus !== 'ready') return false
        if (check.revision !== (state.form.revision ?? 0)) return false
        if (check.blocking.length > 0) return false
        if (state.form.processSource === 'VISUAL' && !check.simulationValid) return false
        if (check.warnings.length > 0 && !state.warningsConfirmed) return false
        if (releaseNoteError(state.releaseNote)) return false
        return true
      },
    })
    let baselineDesign = ''
    let previousZip: ZipReference | null = null
    let savedZip: ZipReference | null = null
    let selectedFile: File | null = null
    let uploadNumber = 0
    let confirming = false
    let confirmingSave = false
    // 落库规则的节点 key（DB 真相）：换 zip 后用来给出「陈旧规则」警告，保存成功后更新。
    let savedRuleKeys: string[] = []
    let previousZipReport: PackageReport | null = null
    let packageReportReadNumber = 0
    const DESIGN_HISTORY_LIMIT = 50
    let lastCoalesceKey = ''
    // 自动保存（#607，ADR 0099）：可视化版本停止编辑 30 秒后自动提交一次；保存失败/冲突/待确认/
    // 预约锁定后暂停，直到下一次编辑或重新打开；设计器内容按秒轻量比对以感知表单编辑。
    let autoSaveTimer: ReturnType<typeof setTimeout> | undefined
    let designerPollTimer: ReturnType<typeof setTimeout> | undefined
    let autoSaveBlocked = false
    let observedDesign = ''
    let capturedDesignText = ''
    const DESIGNER_POLL_MS = 1000
    function clearAutoSaveTimer() {
      if (autoSaveTimer !== undefined) {
        clearTimeout(autoSaveTimer)
        autoSaveTimer = undefined
      }
    }
    function clearDesignerPoll() {
      if (designerPollTimer !== undefined) {
        clearTimeout(designerPollTimer)
        designerPollTimer = undefined
      }
    }
    function autoSaveEligible() {
      return (
        current() &&
        state.phase === 'ready' &&
        state.form.processSource === 'VISUAL' &&
        state.dirty &&
        !state.saveConflict &&
        !state.leaving &&
        !state.capturing &&
        state.canEdit &&
        state.canSave
      )
    }
    function scheduleAutoSave() {
      // 不可保存时不清既有计时（review W2）：采集设计器内容期间 capturing 为真，若先把
      // 已排的 30 秒计时清掉且不再重排，退出采集后（下一步/重试设计器）就永远不自动保存。
      if (autoSaveBlocked || !autoSaveEligible()) return
      clearAutoSaveTimer()
      autoSaveTimer = setTimeout(() => {
        autoSaveTimer = undefined
        void runAutoSave()
      }, TEMPLATE_AUTO_SAVE_DELAY_MS)
    }
    function noteEdited() {
      autoSaveBlocked = false
      scheduleAutoSave()
    }
    async function runAutoSave() {
      if (!autoSaveEligible()) return
      await performSave(true)
    }
    function scheduleDesignerPoll() {
      clearDesignerPoll()
      if (!current()) return
      designerPollTimer = setTimeout(() => {
        designerPollTimer = undefined
        void pollDesigner()
      }, DESIGNER_POLL_MS)
    }
    async function pollDesigner() {
      if (!current()) return
      if (
        state.phase === 'ready' &&
        state.form.processSource === 'VISUAL' &&
        state.step === 1 &&
        state.canEdit &&
        !state.capturing
      ) {
        try {
          const instance = await designer()
          if (
            instance &&
            current() &&
            state.phase === 'ready' &&
            state.form.processSource === 'VISUAL' &&
            state.step === 1 &&
            state.canEdit
          ) {
            const design = validDesign(instance.getRule(), instance.getOption())
            const text = JSON.stringify(design)
            if (text !== observedDesign) {
              observedDesign = text
              invalidateSimulation()
              state.form.formProps = JSON.stringify(design.rule)
              state.form.formOptions = JSON.stringify(design.option)
              if (text !== baselineDesign) {
                state.dirty = true
                noteEdited()
              }
            }
          }
        } catch {
          // 设计器暂不可读时由下一步/保存明确提示；轮询不打断编辑。
        }
      }
      scheduleDesignerPoll()
    }
    function invalidateSimulation() {
      state.simulationResult = null
      state.simulationError = ''
      state.simulationScenarioRerunResult = null
      state.simulationScenarioRerunError = ''
    }
    function pruneDesignSelection() {
      if (state.selectedNodeId && !findDesignNode(state.design, state.selectedNodeId)) {
        state.selectedNodeId = ''
      }
      const existing = state.selectedNodeIds.filter((id) => !!findDesignNode(state.design, id))
      if (existing.length === 0) {
        state.selectedNodeIds = []
        state.designMoveTargetId = ''
        return
      }
      const check = designNodeSelection(state.design, existing)
      if (!check.ok) {
        state.selectedNodeIds = []
        state.designMoveTargetId = ''
        return
      }
      state.selectedNodeIds = check.ids
    }
    function resetDesignHistory() {
      state.undoStack = []
      state.redoStack = []
      lastCoalesceKey = ''
    }
    function recordDesignHistory(coalesceKey?: string) {
      if (!coalesceKey || coalesceKey !== lastCoalesceKey) {
        state.undoStack.push(serializeDesignDefinition(state.design))
        if (state.undoStack.length > DESIGN_HISTORY_LIMIT) state.undoStack.shift()
        lastCoalesceKey = coalesceKey ?? ''
      }
      state.redoStack = []
    }
    function applyDesign(next: DesignDefinition, coalesceKey?: string) {
      if (next === state.design) return
      recordDesignHistory(coalesceKey)
      state.design = next
      invalidateSimulation()
      pruneDesignSelection()
      state.dirty = true
      noteEdited()
    }
    function restoreDesign(text: string) {
      state.design = parseDesignDefinitionText(text)
      invalidateSimulation()
      pruneDesignSelection()
      state.dirty = true
      noteEdited()
    }
    /**
     * 整体替换流程设计（范例快捷创建，#584）：深拷贝传入设计、清空选中、置脏并进入
     * 当前会话的撤销栈。已有设计内容时先按覆盖确认惯例提示，取消保留原设计。
     */
    async function replaceDesign(next: DesignDefinition, label = ''): Promise<boolean> {
      if (!state.canEditDesign) return false
      if (state.design.nodes.length > 0) {
        const target = label.trim() ? `应用范例[${label.trim()}]` : '应用空白设计'
        const confirmed = await options.confirm(
          `当前流程设计已有内容，${target}将替换当前设计（应用后可在当前会话内撤销），确认替换？`,
          'replace-design',
        )
        if (!confirmed || !state.canEditDesign) return false
      }
      applyDesign(cloneDesign(next))
      state.selectedNodeId = ''
      state.selectedNodeIds = []
      state.designMoveTargetId = ''
      return true
    }
    function undoDesign() {
      if (!state.canUndoDesign) return
      const previous = state.undoStack.pop()
      if (previous == null) return
      state.redoStack.push(serializeDesignDefinition(state.design))
      if (state.redoStack.length > DESIGN_HISTORY_LIMIT) state.redoStack.shift()
      lastCoalesceKey = ''
      restoreDesign(previous)
    }
    function redoDesign() {
      if (!state.canRedoDesign) return
      const next = state.redoStack.pop()
      if (next == null) return
      state.undoStack.push(serializeDesignDefinition(state.design))
      if (state.undoStack.length > DESIGN_HISTORY_LIMIT) state.undoStack.shift()
      lastCoalesceKey = ''
      restoreDesign(next)
    }
    function release() {
      released = true
      leftIntentionally = false
      clearAutoSaveTimer()
      clearDesignerPoll()
      autoSaveBlocked = false
      observedDesign = ''
      state.phase = 'closed'
      state.form = emptyForm()
      state.snapshot = null
      state.saveConflict = false
      state.dirty = false
      state.zip = null
      state.design = blankDesign()
      resetDesignHistory()
      state.businessConditionFields = []
      state.conditionCatalogBusinessType = ''
      state.conditionCatalogError = ''
      state.selectedNodeId = ''
      state.selectedNodeIds = []
      state.designMoveTargetId = ''
      designFragmentReadNumber++
      state.designFragments = []
      state.designFragmentsTotal = 0
      state.designFragmentsStatus = 'idle'
      state.designFragmentsError = ''
      state.designFragmentsLoadingMore = false
      state.designFragmentName = ''
      state.designFragmentError = ''
      state.designFragmentSaving = false
      state.designFragmentDeletingId = ''
      state.designFragmentInsertingId = ''
      state.approvers = []
      state.approverStatus = 'idle'
      state.approverError = ''
      state.approverSaving = false
      state.approverSaveError = ''
      state.approverDirty = false
      state.approverRoles = []
      state.approverPosts = []
      state.approverUsers = []
      state.approverOptionsError = ''
      packageReportReadNumber++
      state.packageReport = null
      state.packageReportStatus = 'idle'
      state.packageReportError = ''
      previousZipReport = null
      state.simulationApplicants = []
      state.simulationApplicantsStatus = 'idle'
      state.simulationApplicantsError = ''
      state.simulationApplicantId = ''
      state.simulationTestData = {}
      state.simulationResult = null
      state.simulationRunning = false
      state.simulationError = ''
      simulationScenarioReadNumber++
      state.simulationScenarios = []
      state.simulationScenariosStatus = 'idle'
      state.simulationScenariosError = ''
      state.simulationScenarioName = ''
      state.simulationScenarioSaving = false
      state.simulationScenarioError = ''
      state.simulationScenarioDeletingId = ''
      state.simulationScenarioRerunRunning = false
      state.simulationScenarioRerunResult = null
      state.simulationScenarioRerunError = ''
      state.publishCheck = null
      state.publishCheckStatus = 'idle'
      state.publishCheckError = ''
      state.confirmedWarnings = []
      state.releaseNote = ''
      state.publishing = false
      state.publishError = ''
      selectedFile = null
      previousZip = null
      savedZip = null
      savedRuleKeys = []
    }
    releaseCurrent = release
    async function designer() {
      const instance = await options.designer()
      return current() ? instance : null
    }
    async function captureDesign() {
      const instance = await designer()
      if (!instance) return false
      const design = validDesign(instance.getRule(), instance.getOption())
      const text = JSON.stringify(design)
      const changed = text !== observedDesign
      observedDesign = text
      capturedDesignText = text
      if (changed) invalidateSimulation()
      if (text !== baselineDesign) {
        state.dirty = true
        noteEdited()
      }
      state.form.formProps = JSON.stringify(design.rule)
      state.form.formOptions = JSON.stringify(design.option)
      return true
    }
    let catalogReadNumber = 0
    // 业务条件字段目录（#577）：业务模板的字段来自业务模块提供方，不走 form_props 提取。
    async function loadBusinessConditionFields(businessType: string): Promise<boolean> {
      const normalized = businessType.trim()
      if (!normalized) {
        state.businessConditionFields = []
        state.conditionCatalogBusinessType = ''
        state.conditionCatalogError = ''
        return false
      }
      if (state.conditionCatalogBusinessType === normalized) return true
      const number = ++catalogReadNumber
      state.conditionCatalogError = ''
      try {
        const response = await request<unknown>({
          method: 'get',
          url: `${API}/conditionFields`,
          params: { businessType: normalized },
        })
        if (!current() || number !== catalogReadNumber) return false
        if (response.code !== 200) {
          throw new Error(response.message || '业务条件字段目录读取失败，请重试')
        }
        state.businessConditionFields = parseConditionFieldCatalog(response.data)
        state.conditionCatalogBusinessType = normalized
        state.conditionCatalogError = ''
        return true
      } catch (error: unknown) {
        if (!current() || number !== catalogReadNumber) return false
        state.businessConditionFields = []
        state.conditionCatalogBusinessType = ''
        state.conditionCatalogError = errorMessage(error, '业务条件字段目录读取失败，请重试')
        return false
      }
    }
    let readNumber = 0
    async function reload() {
      if (!current() || !['loading', 'load-error'].includes(state.phase) || state.leaving) return
      const number = ++readNumber
      clearAutoSaveTimer()
      autoSaveBlocked = false
      state.phase = 'loading'
      state.error = ''
      state.saveConflict = false
      state.dirty = false
      packageReportReadNumber++
      state.packageReport = null
      state.packageReportStatus = 'idle'
      state.packageReportError = ''
      try {
        // 模板设置页专用类型选项端点（#513）：挂审批模板页授予，不借道审批类型页。
        const types = await request<ProcessTypeRecord[]>({
          method: 'get',
          url: `${API}/typeOptions`,
        })
        if (!current() || number !== readNumber) return
        state.types = Array.isArray(types.data) ? types.data : []
        if (id != null) {
          const response = await request<ProcessTemplateRecord>({
            method: 'get',
            url: `${API}/get/${encodeURIComponent(String(id))}`,
          })
          if (!current() || number !== readNumber) return
          if (response.code !== 200 || !response.data || String(response.data.id) !== String(id))
            throw new Error('审批模板不存在或读取结果与目标不一致，请重试或返回')
          if (response.data.status !== 0 && response.data.status !== 1)
            throw new Error('审批模板发布状态无法确认，请重试或返回')
          state.form = loadedForm(response.data, id)
          const currentVersionId = response.data.templateCurrentVersionId
          const versions = Array.isArray(response.data.versions) ? response.data.versions : []
          const activeVersion = versions.find(
            (version) => version.id != null && String(version.id) === String(currentVersionId),
          )
          state.currentVersionNo =
            activeVersion && typeof activeVersion.versionNo === 'number'
              ? activeVersion.versionNo
              : 0
          if (state.form.status === 1) {
            state.phase = 'readonly'
            state.error = '已发布的审批模板只读，请在列表中选择“查看”'
            options.notify(state.error, 'warning')
            options.navigate(LIST)
            return
          }
          state.design =
            state.form.processSource === 'VISUAL'
              ? parseDesignDefinitionText(state.form.designDefinition)
              : blankDesign()
          state.selectedNodeId = ''
          state.selectedNodeIds = []
          state.designMoveTargetId = ''
          resetDesignHistory()
          if (state.form.purpose === 'BUSINESS' && state.form.businessType.trim()) {
            const loaded = await loadBusinessConditionFields(state.form.businessType)
            if (!current() || number !== readNumber) return
            if (!loaded) state.error = state.conditionCatalogError
          }
        }
        const design = validDesign(
          state.form.formProps ? JSON.parse(state.form.formProps) : [],
          state.form.formOptions ? JSON.parse(state.form.formOptions) : {},
        )
        const instance = await designer()
        if (!instance || number !== readNumber) return
        instance.setRule(design.rule)
        instance.setOption(design.option)
        baselineDesign = JSON.stringify(validDesign(instance.getRule(), instance.getOption()))
        observedDesign = baselineDesign
        if (state.form.processDefinitionPath && state.form.processDefinitionKey) {
          state.zip = {
            name: state.form.processDefinitionPath,
            path: state.form.processDefinitionPath,
            key: state.form.processDefinitionKey,
          }
          previousZip = { ...state.zip }
          savedZip = { ...state.zip }
          state.zipStatus = 'ready'
        }
        state.phase = 'ready'
        if (requestedStep != null) state.step = requestedStep
        scheduleDesignerPoll()
        if (id != null && state.form.processSource === 'UPLOAD') void loadApprovers()
        if (id != null && state.form.processSource === 'UPLOAD') void loadPackageReport()
        if (state.form.processSource === 'VISUAL') {
          void loadTargetOptions(++approverOptionReadNumber)
          void loadDesignFragments()
        }
      } catch (error: unknown) {
        if (!current() || number !== readNumber) return
        state.phase = 'load-error'
        state.error = errorMessage(error, '审批模板读取失败，请重试')
      }
    }
    function updateBasic(
      change: Partial<
        Pick<
          PresentedProcessTemplate,
          | 'name'
          | 'processTypeId'
          | 'iconUrl'
          | 'description'
          | 'purpose'
          | 'businessType'
          | 'processSource'
        >
      >,
    ) {
      if (!state.canEdit) return
      if (
        change.processSource != null &&
        id != null &&
        change.processSource !== state.form.processSource
      )
        return
      const next = { ...change }
      if (state.form.purposeLocked) {
        delete next.purpose
        delete next.businessType
      }
      if (next.purpose !== undefined && next.purpose !== 'BUSINESS') next.businessType = ''
      const businessTypeChanged =
        (next.businessType !== undefined && next.businessType !== state.form.businessType) ||
        (next.purpose !== undefined && next.purpose !== state.form.purpose)
      const processSourceChanged =
        next.processSource !== undefined && next.processSource !== state.form.processSource
      Object.assign(state.form, next)
      if (businessTypeChanged || processSourceChanged) invalidateSimulation()
      if (next.processSource !== undefined && next.processSource !== 'UPLOAD') {
        packageReportReadNumber++
        state.packageReport = null
        state.packageReportStatus = 'idle'
        state.packageReportError = ''
      }
      if (businessTypeChanged) {
        state.businessConditionFields = []
        state.conditionCatalogBusinessType = ''
        state.conditionCatalogError = ''
      }
      state.dirty = true
      noteEdited()
    }
    async function next() {
      if (!state.canNavigateSteps) return
      if (!state.canEdit) {
        if (state.step < 3) state.step++
        return
      }
      if (state.step === 0) {
        if (!state.form.processTypeId || !state.form.name.trim()) {
          state.error = '请填写审批类型和名称'
          return
        }
        if (!state.form.purpose) {
          state.error = '请选择模板用途'
          return
        }
        if (state.form.purpose === 'BUSINESS' && !state.form.businessType.trim()) {
          state.error = '请选择业务类型'
          return
        }
        if (state.form.purpose === 'BUSINESS') {
          const loaded = await loadBusinessConditionFields(state.form.businessType)
          if (!current()) return
          if (!loaded) {
            state.error = state.conditionCatalogError || '业务条件字段目录读取失败，请重试'
            return
          }
        }
        state.error = ''
        state.step = 1
      } else if (state.step === 1) {
        state.capturing = true
        try {
          if (await captureDesign()) state.step = 2
        } catch (error: unknown) {
          if (current()) {
            state.phase = 'design-error'
            state.error = errorMessage(error, '设计器无法读取表单设计，请重试或返回')
          }
        } finally {
          if (current()) {
            state.capturing = false
            if (state.dirty) scheduleAutoSave()
          }
        }
      } else if (state.step === 2) {
        state.step = 3
      } else await save()
    }
    function previous() {
      if (state.canNavigateSteps && state.step > 0) state.step--
    }
    async function selectZip(file: File) {
      if (!state.canEdit || state.form.processSource !== 'UPLOAD') return
      selectedFile = file
      state.dirty = true
      const number = ++uploadNumber
      state.zip = null
      packageReportReadNumber++
      state.packageReport = null
      state.packageReportStatus = 'idle'
      state.packageReportError = ''
      const invalid = zipUploadError(file)
      state.uploadError = invalid || ''
      state.zipStatus = invalid ? 'error' : 'uploading'
      if (invalid) return
      try {
        const data = new FormData()
        data.append('file', file)
        const response = await request<{
          processDefinitionPath?: string
          processDefinitionKey?: string
          userTasks?: unknown
          packageReport?: unknown
        }>(
          {
            method: 'post',
            url: `${API}/uploadProcessDefinition`,
            data,
          },
          () => number === uploadNumber,
        )
        if (!current() || number !== uploadNumber) return
        const { processDefinitionPath: path, processDefinitionKey: key } = response.data || {}
        if (
          response.code !== 200 ||
          typeof path !== 'string' ||
          !path.trim() ||
          typeof key !== 'string' ||
          !key.trim()
        )
          throw new Error('上传结果不完整，请重试或明确恢复旧 zip')
        state.zip = { name: file.name, path, key }
        previousZip = { ...state.zip }
        state.zipStatus = 'ready'
        // 上传响应的 userTasks 是已采用 zip 的权威节点清单：作废在途配置读取，
        // 同 key 的选择保留（previous 行已含落库规则的回显）。
        approverReadNumber++
        approverEditVersion++
        state.approvers = approverRows(
          parseUploadedUserTasks(response.data?.userTasks),
          state.approvers,
          [],
        )
        state.approverStatus = 'ready'
        const report = parseUploadedPackageReport(response.data?.packageReport)
        packageReportReadNumber++
        state.packageReport = report
        state.packageReportStatus = report ? 'ready' : 'idle'
        state.packageReportError = ''
        previousZipReport = report
      } catch (error: unknown) {
        if (!current() || number !== uploadNumber) return
        state.zipStatus = 'error'
        state.uploadError = errorMessage(error, '流程 zip 上传失败，请重试')
      }
    }
    async function retryUpload() {
      if (selectedFile) await selectZip(selectedFile)
    }
    function removeZip() {
      if (!state.canEdit || state.form.processSource !== 'UPLOAD') return
      uploadNumber++
      state.zip = null
      state.zipStatus = 'empty'
      state.uploadError = ''
      selectedFile = null
      packageReportReadNumber++
      state.packageReport = null
      state.packageReportStatus = 'idle'
      state.packageReportError = ''
      state.dirty = true
    }
    function restoreZip() {
      if (!state.canRestoreZip || !previousZip) return
      uploadNumber++
      state.zip = { ...previousZip }
      state.zipStatus = 'ready'
      state.uploadError = ''
      selectedFile = null
      packageReportReadNumber++
      if (previousZipReport) {
        state.packageReport = previousZipReport
        state.packageReportStatus = 'ready'
        state.packageReportError = ''
      } else if (id != null && savedZip && previousZip.path === savedZip.path) {
        state.packageReport = null
        state.packageReportStatus = 'idle'
        state.packageReportError = ''
        void loadPackageReport()
      } else {
        state.packageReport = null
        state.packageReportStatus = 'idle'
        state.packageReportError = ''
      }
    }

    // 审批人配置（ADR 0069，#286）：读取、编辑与整体替换保存。行与选择都在 state.approvers，
    // 换 zip 的节点清单替换行（同 key 保留选择），保存是把当前配置整体 PUT 给服务端。
    // 角色/岗位目标选项与节点读取互不阻塞：选项失败只降级目标下拉，不挡配置回显。
    let approverReadNumber = 0
    // 角色/岗位目标选项独立序号：换 zip 只作废在途节点读取，不作废在途选项读取。
    let approverOptionReadNumber = 0
    // 审批人行编辑代际：保存回包只在发起后没有新编辑时清除 dirty。
    let approverEditVersion = 0
    async function loadTargetOptions(number: number) {
      // 目标选项走 process 模块的专用只读端点（启用角色 + 启用岗位，#286 审查轮），
      // 不再借道 /admin/system/sysRole/findAll 与 /admin/system/sysUser/posts。
      try {
        const response = await request<{ roles: unknown; posts: unknown; users?: unknown }>({
          method: 'get',
          url: `${API}/ruleTargets`,
        })
        if (!current() || number !== approverOptionReadNumber) return
        state.approverRoles = targetOptions(response.data?.roles, 'name')
        state.approverPosts = targetOptions(response.data?.posts, 'name')
        state.approverUsers = targetOptions(response.data?.users, 'name')
        state.approverOptionsError = ''
      } catch {
        if (!current() || number !== approverOptionReadNumber) return
        state.approverRoles = []
        state.approverPosts = []
        state.approverUsers = []
        state.approverOptionsError = '角色、岗位或人员选项读取失败，目标下拉可能为空'
      }
    }
    async function loadApprovers() {
      if (id == null || !current() || state.leaving) return
      const number = ++approverReadNumber
      const optionNumber = ++approverOptionReadNumber
      state.approverStatus = 'loading'
      state.approverError = ''
      void loadTargetOptions(optionNumber)
      try {
        const config = await request<unknown>({
          method: 'get',
          url: `${API}/approverRules/${encodeURIComponent(String(id))}`,
        })
        if (!current() || number !== approverReadNumber) return
        if (config.code !== 200) throw new Error(config.message || '审批人配置读取失败，请重试')
        const parsed = parseApproverConfig(config.data)
        state.approvers = approverRows(parsed.nodes, [], parsed.rules)
        savedRuleKeys = parsed.rules.map((rule) => rule.taskDefinitionKey)
        state.approverStatus = 'ready'
      } catch (error: unknown) {
        if (!current() || number !== approverReadNumber) return
        state.approverStatus = 'error'
        state.approverError = errorMessage(error, '审批人配置读取失败，请重试')
      }
    }
    function retryApprovers() {
      if (!current() || state.approverStatus !== 'error') return
      return loadApprovers()
    }
    async function loadPackageReport() {
      if (id == null || !current() || state.leaving) return
      if (state.form.processSource !== 'UPLOAD') return
      const number = ++packageReportReadNumber
      state.packageReportStatus = 'loading'
      state.packageReportError = ''
      try {
        const response = await request<unknown>(packageReportRequest(id))
        if (!current() || number !== packageReportReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '流程包结构分析读取失败，请重试')
        }
        state.packageReport = parsePackageReport(response.data)
        state.packageReportStatus = 'ready'
        state.packageReportError = ''
      } catch (error: unknown) {
        if (!current() || number !== packageReportReadNumber) return
        state.packageReport = null
        state.packageReportStatus = 'error'
        state.packageReportError = errorMessage(error, '流程包结构分析读取失败，请重试')
      }
    }
    function retryPackageReport() {
      if (!current() || state.packageReportStatus !== 'error') return
      return loadPackageReport()
    }
    function updateApprover(
      key: string,
      change: Partial<Pick<ApproverRow, 'sourceType' | 'targetId'>>,
    ) {
      if (!state.canEditApprovers) return
      const row = state.approvers.find((item) => item.key === key)
      if (!row) return
      if (change.sourceType != null && change.sourceType !== row.sourceType) {
        row.sourceType = change.sourceType
        // 目标 id 只在角色/岗位内有效：换来源后旧目标不再成立（含 ROLE <-> POST）。
        row.targetId = ''
      }
      if (change.targetId != null) row.targetId = change.targetId
      approverEditVersion++
      state.approverDirty = true
    }
    async function saveApprovers() {
      if (!state.canSaveApprovers) return
      const revision = approverEditVersion
      state.approverSaving = true
      state.approverSaveError = ''
      try {
        const lines = state.approvers
          .filter((row): row is ApproverRow & { sourceType: RuleSourceType } =>
            isRuleSource(row.sourceType),
          )
          .map((row) =>
            ruleNeedsTarget(row.sourceType)
              ? { taskDefinitionKey: row.key, sourceType: row.sourceType, targetId: row.targetId }
              : { taskDefinitionKey: row.key, sourceType: row.sourceType },
          )
        const response = await request({
          method: 'put',
          url: `${API}/approverRules/${encodeURIComponent(String(id))}`,
          data: lines,
        })
        if (!current()) return
        if (response.code !== 200) throw new Error(response.message || '无法确认审批人配置保存结果')
        savedRuleKeys = lines.map((line) => line.taskDefinitionKey)
        if (revision === approverEditVersion) state.approverDirty = false
        options.notify('审批人配置已保存', 'success')
      } catch (error: unknown) {
        if (!current()) return
        state.approverSaveError = errorMessage(error, '审批人配置保存失败，请重试')
      } finally {
        if (current()) state.approverSaving = false
      }
    }
    function addDesignNode(afterNodeId?: string) {
      if (!state.canEditDesign) return null
      const result = appendApprovalNode(state.design, afterNodeId)
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addConditionNode(afterNodeId?: string) {
      if (!state.canEditDesign) return null
      const result = appendConditionNode(state.design, afterNodeId)
      if (!result) {
        options.notify('条件分支最多嵌套三层', 'warning')
        return null
      }
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addDesignApprovalToBranch(conditionId: string, branchId: string) {
      if (!state.canEditDesign) return null
      const result = appendApprovalToBranch(state.design, conditionId, branchId)
      if (!result) return null
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addParallelNode(afterNodeId?: string) {
      if (!state.canEditDesign) return null
      const result = appendParallelNode(state.design, afterNodeId)
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addDesignApprovalToPath(parallelId: string, pathId: string) {
      if (!state.canEditDesign) return null
      const result = appendApprovalToPath(state.design, parallelId, pathId)
      if (!result) return null
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addDesignConditionToPath(parallelId: string, pathId: string) {
      if (!state.canEditDesign) return null
      const result = appendConditionToPath(state.design, parallelId, pathId)
      if (!result) return null
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function addDesignParallelPath(parallelId: string) {
      if (!state.canEditDesign) return
      const parallel = findDesignNode(state.design, parallelId)
      if (!parallel || !isParallelNode(parallel)) return
      applyDesign(appendParallelPath(state.design, parallelId))
    }
    async function removeDesignParallelPath(parallelId: string, pathId: string) {
      if (!state.canEditDesign) return
      const parallel = findDesignNode(state.design, parallelId)
      if (!parallel || !isParallelNode(parallel)) return
      const path = parallel.paths.find((item) => item.id === pathId)
      if (!path) return
      if (path.nodes.length > 0) {
        const confirmed = await options.confirm(
          `删除并行路径[${path.name || path.id}]将同时删除路径内 ${path.nodes.length} 个节点，确认删除？`,
          'delete-design',
        )
        if (!confirmed || !state.canEditDesign) return
      }
      applyDesign(removePathFromParallel(state.design, parallelId, pathId))
      if (state.selectedNodeId === pathId || !findDesignNode(state.design, state.selectedNodeId)) {
        state.selectedNodeId = ''
      }
    }
    function renameDesignParallelPath(parallelId: string, pathId: string, name: string) {
      if (!state.canEditDesign) return
      const parallel = findDesignNode(state.design, parallelId)
      if (!parallel || !isParallelNode(parallel)) return
      applyDesign(
        renamePathInParallel(state.design, parallelId, pathId, name),
        `rename-path:${parallelId}:${pathId}`,
      )
    }
    function addDesignConditionToBranch(conditionId: string, branchId: string) {
      if (!state.canEditDesign) return null
      const condition = findDesignNode(state.design, conditionId)
      if (!condition || condition.type !== 'CONDITION') return null
      const result = appendConditionToBranch(state.design, conditionId, branchId)
      if (!result) {
        options.notify('条件分支最多嵌套三层', 'warning')
        return null
      }
      applyDesign(result.design)
      state.selectedNodeId = result.node.id
      state.selectedNodeIds = [result.node.id]
      state.designMoveTargetId = ''
      return result.node
    }
    function selectDesignNode(nodeId: string) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      state.selectedNodeId = nodeId
      state.selectedNodeIds = [nodeId]
      state.designMoveTargetId = ''
    }
    /** 勾选/取消同层连续节点；跨层或不连续选择被拒绝并提示，不修改当前选择。 */
    function toggleDesignNodeSelection(nodeId: string, selected?: boolean): boolean {
      if (!state.canEditDesign) return false
      if (!findDesignNode(state.design, nodeId)) return false
      const has = state.selectedNodeIds.includes(nodeId)
      const shouldSelect = selected == null ? !has : selected
      if (shouldSelect === has) return true
      const next = shouldSelect
        ? state.selectedNodeIds.concat(nodeId)
        : state.selectedNodeIds.filter((id) => id !== nodeId)
      if (next.length === 0) {
        state.selectedNodeIds = []
        state.selectedNodeId = ''
        state.designMoveTargetId = ''
        return true
      }
      const check = designNodeSelection(state.design, next)
      if (!check.ok) {
        options.notify(check.reason, 'warning')
        return false
      }
      state.selectedNodeIds = check.ids
      if (shouldSelect) state.selectedNodeId = nodeId
      else if (!check.ids.includes(state.selectedNodeId)) state.selectedNodeId = check.ids[0] ?? ''
      state.designMoveTargetId = ''
      return true
    }
    function clearDesignSelection() {
      if (!state.canEditDesign) return
      state.selectedNodeIds = []
      state.selectedNodeId = ''
      state.designMoveTargetId = ''
    }
    function setDesignMoveTarget(targetId: string) {
      if (!state.canEditDesign) return
      state.designMoveTargetId = typeof targetId === 'string' ? targetId : ''
    }
    function renameDesignNode(nodeId: string, name: string) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(renameNodeInDesign(state.design, nodeId, name), `rename-node:${nodeId}`)
    }
    function updateDesignNodeApprover(nodeId: string, change: Partial<DesignNodeApprover>) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(updateNodeApproverInDesign(state.design, nodeId, change))
    }
    function updateDesignNodeBackupApprover(nodeId: string, change: Partial<DesignNodeApprover>) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(updateNodeBackupApproverInDesign(state.design, nodeId, change))
    }
    function updateDesignNodeSelfApproval(nodeId: string, change: Partial<DesignNodeSelfApproval>) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(updateNodeSelfApprovalInDesign(state.design, nodeId, change))
    }
    function updateDesignNodeApprovalMode(nodeId: string, mode: DesignApprovalMode) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(updateNodeApprovalModeInDesign(state.design, nodeId, mode))
    }
    function updateDesignNodeTimeLimit(nodeId: string, hours: number | null) {
      if (!state.canEditDesign) return
      if (!findDesignNode(state.design, nodeId)) return
      applyDesign(updateNodeTimeLimitInDesign(state.design, nodeId, hours))
    }
    function addDesignBranch(conditionId: string) {
      if (!state.canEditDesign) return
      applyDesign(appendDesignBranch(state.design, conditionId))
    }
    function deleteNodeMessage(node: DesignNode, impact: DesignNodeImpact): string {
      const label = node.name.trim() || node.id
      if (isParallelNode(node)) {
        return `删除并行节点[${label}]将同时删除 ${node.paths.length} 条路径和 ${impact.childNodeCount} 个下级节点，确认删除？`
      }
      if (isConditionNode(node)) {
        return `删除条件分支节点[${label}]将同时删除 ${impact.branchCount} 个分支和 ${impact.childNodeCount} 个下级节点，确认删除？`
      }
      return `删除审批节点[${label}]，确认删除？`
    }
    async function removeDesignNode(nodeId: string) {
      if (!state.canEditDesign) return
      const node = findDesignNode(state.design, nodeId)
      if (!node) return
      const impact = designNodeImpact(state.design, nodeId)
      const needsConfirm =
        impact.childNodeCount > 0 ||
        (isConditionNode(node) && impact.branchCount > 0) ||
        (isParallelNode(node) && node.paths.length > 0)
      if (needsConfirm) {
        const confirmed = await options.confirm(deleteNodeMessage(node, impact), 'delete-design')
        if (!confirmed || !state.canEditDesign || !findDesignNode(state.design, nodeId)) return
      }
      applyDesign(removeNodeInDesign(state.design, nodeId))
      if (state.selectedNodeId === nodeId || !findDesignNode(state.design, state.selectedNodeId)) {
        state.selectedNodeId = ''
      }
    }
    function copyDesignNode(nodeId: string) {
      if (!state.canEditDesign) return null
      const result = copyNodesInDesign(state.design, [nodeId])
      if (!result.ok) return null
      applyDesign(result.design)
      state.selectedNodeId = result.nodes[0].id
      state.selectedNodeIds = [result.nodes[0].id]
      state.designMoveTargetId = ''
      return result.nodes[0]
    }
    /** 批量复制当前同层连续选择；副本紧随原连续块之后并被选中。 */
    function copyDesignSelection(): DesignNode[] | null {
      if (!state.canEditDesign) return null
      const result = copyNodesInDesign(state.design, state.selectedNodeIds)
      if (!result.ok) {
        options.notify(result.reason, 'warning')
        return null
      }
      applyDesign(result.design)
      state.selectedNodeIds = result.nodes.map((node) => node.id)
      state.selectedNodeId = result.nodes[0]?.id ?? ''
      state.designMoveTargetId = ''
      return result.nodes
    }
    /** 按已选目标或显式目标移动当前同层连续选择；非法移动不修改设计并提示原因。 */
    function moveDesignSelection(targetId?: string): DesignMoveResult | null {
      if (!state.canEditDesign) return null
      const target = targetId ?? state.designMoveTargetId
      if (!target) return null
      const result = moveNodesInDesign(state.design, state.selectedNodeIds, target)
      if (!result.ok) {
        options.notify(result.reason, 'warning')
        return result
      }
      applyDesign(result.design)
      state.designMoveTargetId = ''
      return result
    }
    /** 批量删除当前选择；多节点或含子结构时先确认影响数量。 */
    async function removeDesignSelection(): Promise<boolean> {
      if (!state.canEditDesign) return false
      const selection = designNodeSelection(state.design, state.selectedNodeIds)
      if (!selection.ok) {
        options.notify(selection.reason, 'warning')
        return false
      }
      const count = selection.ids.length
      const impact = designNodesImpact(state.design, selection.ids)
      if (!impact) return false
      const needsConfirm =
        count > 1 ||
        selection.nodes.some((node) => isConditionNode(node) || isParallelNode(node)) ||
        impact.childNodeCount > 0
      if (needsConfirm) {
        const message =
          count === 1
            ? deleteNodeMessage(selection.nodes[0], impact)
            : `删除选中的 ${count} 个节点将同时移除 ${impact.nodeCount} 个节点（含 ${impact.childNodeCount} 个下级节点），确认删除？`
        const confirmed = await options.confirm(message, 'delete-design')
        if (!confirmed || !state.canEditDesign) return false
        const recheck = designNodeSelection(state.design, state.selectedNodeIds)
        if (!recheck.ok || recheck.ids.length !== count) return false
      }
      const result = removeNodesInDesign(state.design, selection.ids)
      if (!result.ok) {
        options.notify(result.reason, 'warning')
        return false
      }
      applyDesign(result.design)
      state.selectedNodeIds = []
      state.selectedNodeId = ''
      state.designMoveTargetId = ''
      return true
    }
    function moveDesignNode(nodeId: string, offset: number) {
      if (!state.canEditDesign) return
      if (!canMoveDesignNode(state.design, nodeId, offset)) return
      applyDesign(moveNodeInDesign(state.design, nodeId, offset))
    }
    async function removeDesignBranch(conditionId: string, branchId: string) {
      if (!state.canEditDesign) return
      const condition = findDesignNode(state.design, conditionId)
      if (!condition || !isConditionNode(condition)) return
      if (condition.defaultBranch?.id === branchId) return
      const branch = condition.branches.find((item) => item.id === branchId)
      if (!branch) return
      const impact = designBranchImpact(state.design, conditionId, branchId)
      if (impact.nodeCount > 0) {
        const confirmed = await options.confirm(
          `删除分支[${branch.name || branch.id}]将同时删除分支内 ${impact.nodeCount} 个节点，确认删除？`,
          'delete-design',
        )
        if (!confirmed || !state.canEditDesign) return
      }
      applyDesign(removeBranchFromDesign(state.design, conditionId, branchId))
    }
    function moveDesignBranch(conditionId: string, branchId: string, offset: number) {
      if (!state.canEditDesign) return
      applyDesign(moveBranchInDesign(state.design, conditionId, branchId, offset))
    }
    function reorderDesignBranch(conditionId: string, branchId: string, targetIndex: number) {
      if (!state.canEditDesign) return
      applyDesign(reorderBranchInDesign(state.design, conditionId, branchId, targetIndex))
    }
    function renameDesignBranch(conditionId: string, branchId: string, name: string) {
      if (!state.canEditDesign) return
      applyDesign(
        renameBranchInDesign(state.design, conditionId, branchId, name),
        `rename-branch:${conditionId}:${branchId}`,
      )
    }
    function updateBranchCondition(
      conditionId: string,
      branchId: string,
      groupIndex: number,
      conditionIndex: number,
      change: Partial<DesignCondition>,
    ) {
      if (!state.canEditDesign) return
      applyDesign(
        updateConditionInBranch(
          state.design,
          conditionId,
          branchId,
          groupIndex,
          conditionIndex,
          change,
        ),
        `condition:${conditionId}:${branchId}:${groupIndex}:${conditionIndex}`,
      )
    }
    function addBranchCondition(conditionId: string, branchId: string, groupIndex: number) {
      if (!state.canEditDesign) return
      applyDesign(appendBranchCondition(state.design, conditionId, branchId, groupIndex))
    }
    function addBranchConditionGroup(conditionId: string, branchId: string) {
      if (!state.canEditDesign) return
      applyDesign(appendBranchConditionGroup(state.design, conditionId, branchId))
    }
    function removeBranchCondition(
      conditionId: string,
      branchId: string,
      groupIndex: number,
      conditionIndex: number,
    ) {
      if (!state.canEditDesign) return
      applyDesign(
        removeConditionFromBranch(state.design, conditionId, branchId, groupIndex, conditionIndex),
      )
    }
    // 流程片段（#609，审批二期 P8a）：保存当前同层连续节点为片段，或把片段作为独立副本插入
    // 目标设计（服务端重新生成标识并重新校验结构）；插入后使旧模拟失效并按正常保存/发布流程处理。
    let designFragmentReadNumber = 0
    let designFragmentPage = 1
    async function loadDesignFragments() {
      if (!current() || state.leaving) return
      const number = ++designFragmentReadNumber
      designFragmentPage = 1
      state.designFragmentsStatus = 'loading'
      state.designFragmentsError = ''
      state.designFragmentsLoadingMore = false
      try {
        const response = await request<unknown>(fragmentListRequest(1, DESIGN_FRAGMENT_PAGE_SIZE))
        if (!current() || number !== designFragmentReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '流程片段读取失败，请重试')
        }
        const page = parseDesignFragmentPage(response.data)
        state.designFragments = page.fragments
        state.designFragmentsTotal = page.total
        state.designFragmentsStatus = 'ready'
      } catch (error: unknown) {
        if (!current() || number !== designFragmentReadNumber) return
        state.designFragments = []
        state.designFragmentsTotal = 0
        state.designFragmentsStatus = 'error'
        state.designFragmentsError = errorMessage(error, '流程片段读取失败，请重试')
      }
    }
    async function loadMoreDesignFragments() {
      if (
        !current() ||
        state.leaving ||
        state.designFragmentsStatus !== 'ready' ||
        state.designFragmentsLoadingMore ||
        state.designFragments.length >= state.designFragmentsTotal
      ) {
        return
      }
      const number = ++designFragmentReadNumber
      const nextPage = designFragmentPage + 1
      state.designFragmentsLoadingMore = true
      state.designFragmentsError = ''
      try {
        const response = await request<unknown>(
          fragmentListRequest(nextPage, DESIGN_FRAGMENT_PAGE_SIZE),
        )
        if (!current() || number !== designFragmentReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '流程片段读取失败，请重试')
        }
        const page = parseDesignFragmentPage(response.data)
        const known = new Set(state.designFragments.map((item) => String(item.id)))
        state.designFragments = [
          ...state.designFragments,
          ...page.fragments.filter((item) => !known.has(String(item.id))),
        ]
        state.designFragmentsTotal = page.total
        designFragmentPage = nextPage
      } catch (error: unknown) {
        if (!current() || number !== designFragmentReadNumber) return
        state.designFragmentsError = errorMessage(error, '流程片段读取失败，请重试')
      } finally {
        if (current() && number === designFragmentReadNumber) {
          state.designFragmentsLoadingMore = false
        }
      }
    }
    function updateDesignFragmentName(value: string | number | null | undefined) {
      if (!current()) return
      state.designFragmentName = typeof value === 'string' ? value : ''
      state.designFragmentError = ''
    }
    async function saveDesignFragment(): Promise<DesignFragment | null> {
      if (!state.canEditDesign || state.designFragmentSaving) return null
      const candidate = designFragmentCandidateOf(state.design, state.selectedNodeIds)
      if (!candidate.ok) {
        options.notify(candidate.reason, 'warning')
        return null
      }
      const resolved = resolveDesignFragmentName(state.designFragmentName, candidate.suggestedName)
      if (!resolved.ok) {
        options.notify(resolved.reason, 'warning')
        return null
      }
      state.designFragmentSaving = true
      state.designFragmentError = ''
      try {
        const response = await request<unknown>(
          fragmentSaveRequest(resolved.name, candidate.definition),
        )
        if (!current()) return null
        if (response.code !== 200) {
          throw new Error(response.message || '保存流程片段失败，请重试')
        }
        const fragment = parseDesignFragment(response.data)
        const existed = state.designFragments.some(
          (item) => String(item.id) === String(fragment.id),
        )
        state.designFragments = [
          fragment,
          ...state.designFragments.filter((item) => String(item.id) !== String(fragment.id)),
        ]
        if (!existed) state.designFragmentsTotal += 1
        state.designFragmentsStatus = 'ready'
        state.designFragmentName = ''
        options.notify('流程片段已保存', 'success')
        return fragment
      } catch (error: unknown) {
        if (!current()) return null
        const message = errorMessage(error, '保存流程片段失败，请重试')
        state.designFragmentError = message
        options.notify(message, 'warning')
        return null
      } finally {
        if (current()) state.designFragmentSaving = false
      }
    }
    async function deleteDesignFragment(fragmentId: EntityId): Promise<boolean> {
      if (!state.canEditDesign || state.designFragmentDeletingId !== '') return false
      state.designFragmentDeletingId = fragmentId
      state.designFragmentError = ''
      try {
        const response = await request<unknown>(fragmentDeleteRequest(fragmentId))
        if (!current()) return false
        if (response.code !== 200) {
          throw new Error(response.message || '删除流程片段失败，请重试')
        }
        const before = state.designFragments.length
        state.designFragments = state.designFragments.filter(
          (item) => String(item.id) !== String(fragmentId),
        )
        if (state.designFragments.length < before) {
          state.designFragmentsTotal = Math.max(0, state.designFragmentsTotal - 1)
        }
        return true
      } catch (error: unknown) {
        if (!current()) return false
        const message = errorMessage(error, '删除流程片段失败，请重试')
        state.designFragmentError = message
        options.notify(message, 'warning')
        return false
      } finally {
        if (current()) state.designFragmentDeletingId = ''
      }
    }
    async function insertDesignFragment(
      fragmentId: EntityId,
    ): Promise<DesignFragmentInsertResult | null> {
      if (!state.canEditDesign || state.designFragmentInsertingId !== '') return null
      const fragment = state.designFragments.find((item) => String(item.id) === String(fragmentId))
      if (!fragment) {
        options.notify('流程片段不存在，请刷新列表', 'warning')
        return null
      }
      const anchor = designFragmentInsertAnchor(state.design, state.selectedNodeIds)
      const sentDesign = serializeDesignDefinition(state.design)
      const targetId = id ?? state.form.id
      clearAutoSaveTimer()
      state.designFragmentInsertingId = fragmentId
      state.designFragmentError = ''
      try {
        const response = await request<unknown>(
          fragmentInsertRequest(fragmentId, {
            designDefinition: sentDesign,
            ...(anchor.afterNodeId ? { afterNodeId: anchor.afterNodeId } : {}),
            ...(targetId != null && targetId !== '' ? { versionId: targetId } : {}),
          }),
        )
        if (!current()) return null
        if (response.code !== 200) {
          throw new Error(response.message || '插入流程片段失败，请重试')
        }
        const result = parseDesignFragmentInsert(response.data)
        if (!state.canEditDesign) {
          const message = '当前无法插入流程片段：模板正在保存或不可编辑，请稍后重试'
          state.designFragmentError = message
          options.notify(message, 'warning')
          return null
        }
        if (serializeDesignDefinition(state.design) !== sentDesign) {
          options.notify('流程设计已变化，请重新插入片段', 'warning')
          return null
        }
        applyDesign(result.design)
        const inserted = result.insertedNodeIds.filter(
          (nodeId) => !!findDesignNode(state.design, nodeId),
        )
        const selection = designNodeSelection(state.design, inserted)
        if (selection.ok) {
          state.selectedNodeIds = selection.ids
          state.selectedNodeId = selection.ids[0] ?? ''
          state.designMoveTargetId = ''
        } else if (inserted[0]) {
          state.selectedNodeIds = [inserted[0]]
          state.selectedNodeId = inserted[0]
          state.designMoveTargetId = ''
        }
        options.notify(`已插入流程片段[${fragment.name}]`, 'success')
        return result
      } catch (error: unknown) {
        if (!current()) return null
        const message = errorMessage(error, '插入流程片段失败，请重试')
        state.designFragmentError = message
        options.notify(message, 'warning')
        return null
      } finally {
        if (current()) {
          state.designFragmentInsertingId = ''
          if (state.dirty) scheduleAutoSave()
        }
      }
    }
    // 只读模拟运行（#581，ADR 0095）：申请人按授权数据范围读取；测试数据只按字段标识手填装配。
    let simulationReadNumber = 0
    async function loadSimulationApplicants(keyword = '') {
      if (id == null || !current() || state.leaving) return
      const number = ++simulationReadNumber
      state.simulationApplicantsStatus = 'loading'
      state.simulationApplicantsError = ''
      try {
        const response = await request<unknown>({
          method: 'get',
          url: `${API}/simulate/applicants`,
          params: keyword.trim() ? { keyword: keyword.trim() } : undefined,
        })
        if (!current() || number !== simulationReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '模拟申请人读取失败，请重试')
        }
        state.simulationApplicants = parseSimulationApplicants(response.data)
        state.simulationApplicantsStatus = 'ready'
      } catch (error: unknown) {
        if (!current() || number !== simulationReadNumber) return
        state.simulationApplicants = []
        state.simulationApplicantsStatus = 'error'
        state.simulationApplicantsError = errorMessage(error, '模拟申请人读取失败，请重试')
      }
    }
    function selectSimulationApplicant(applicantId: EntityId | '') {
      if (!current()) return
      state.simulationApplicantId = applicantId
      state.simulationResult = null
      state.simulationError = ''
    }
    function updateSimulationTestData(field: string, value: string | string[]) {
      if (!current()) return
      state.simulationTestData[field] = value
      state.simulationResult = null
      state.simulationError = ''
    }
    async function runSimulation() {
      if (!state.canRunSimulation || id == null) return
      state.simulationRunning = true
      state.simulationError = ''
      try {
        const testData = buildSimulationTestData(
          simulationInputFields(state.conditionFields),
          state.simulationTestData,
        )
        const response = await request<unknown>({
          method: 'post',
          url: `${API}/simulate/${encodeURIComponent(String(id))}`,
          data: { applicantId: state.simulationApplicantId, testData },
        })
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '模拟运行失败，请重试')
        }
        state.simulationResult = parseSimulationResult(response.data)
        // 模拟结果变化会影响发布检查的覆盖、警告与有效模拟判定，立即重读。
        void loadPublishCheck()
      } catch (error: unknown) {
        if (!current()) return
        state.simulationResult = null
        state.simulationError = errorMessage(error, '模拟运行失败，请重试')
      } finally {
        if (current()) state.simulationRunning = false
      }
    }
    // 模拟场景与批量重跑（#605，审批二期 P6a）：保存手填测试输入与模拟申请人，修改流程后
    // 批量重跑比较路径变化。沿用模拟权限与数据范围；场景基准只作对比材料，不替代同版发布检查。
    let simulationScenarioReadNumber = 0
    async function loadSimulationScenarios() {
      if (id == null || !current() || state.leaving) return
      if (state.form.processSource !== 'VISUAL') return
      const number = ++simulationScenarioReadNumber
      state.simulationScenariosStatus = 'loading'
      state.simulationScenariosError = ''
      try {
        const response = await request<unknown>({
          method: 'get',
          url: `${API}/simulate/${encodeURIComponent(String(id))}/scenarios`,
        })
        if (!current() || number !== simulationScenarioReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '模拟场景读取失败，请重试')
        }
        state.simulationScenarios = parseSimulationScenarios(response.data)
        state.simulationScenariosStatus = 'ready'
      } catch (error: unknown) {
        if (!current() || number !== simulationScenarioReadNumber) return
        state.simulationScenarios = []
        state.simulationScenariosStatus = 'error'
        state.simulationScenariosError = errorMessage(error, '模拟场景读取失败，请重试')
      }
    }
    function updateSimulationScenarioName(value: string) {
      if (!current()) return
      state.simulationScenarioName = value
      state.simulationScenarioError = ''
    }
    async function saveSimulationScenario() {
      if (!state.canSaveSimulationScenario || id == null) return
      state.simulationScenarioSaving = true
      state.simulationScenarioError = ''
      try {
        const testData = buildSimulationTestData(
          simulationInputFields(state.conditionFields),
          state.simulationTestData,
        )
        const response = await request<unknown>({
          method: 'post',
          url: `${API}/simulate/${encodeURIComponent(String(id))}/scenarios`,
          data: {
            name: state.simulationScenarioName.trim(),
            applicantId: state.simulationApplicantId,
            testData,
          },
        })
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '保存模拟场景失败，请重试')
        }
        const scenario = parseSimulationScenario(response.data)
        state.simulationScenarios = [
          ...state.simulationScenarios.filter((item) => String(item.id) !== String(scenario.id)),
          scenario,
        ]
        state.simulationScenariosStatus = 'ready'
        state.simulationScenarioName = ''
        // 保存场景会运行一次同版模拟作为基准，发布检查的有效模拟与覆盖需同步刷新。
        void loadPublishCheck()
      } catch (error: unknown) {
        if (!current()) return
        state.simulationScenarioError = errorMessage(error, '保存模拟场景失败，请重试')
      } finally {
        if (current()) state.simulationScenarioSaving = false
      }
    }
    async function deleteSimulationScenario(scenarioId: EntityId) {
      if (!current() || id == null || state.leaving) return
      if (
        state.simulationScenarioDeletingId !== '' &&
        String(state.simulationScenarioDeletingId) === String(scenarioId)
      ) {
        return
      }
      state.simulationScenarioDeletingId = scenarioId
      state.simulationScenarioError = ''
      try {
        const response = await request<unknown>({
          method: 'delete',
          url: `${API}/simulate/scenarios/${encodeURIComponent(String(scenarioId))}`,
        })
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '删除模拟场景失败，请重试')
        }
        state.simulationScenarios = state.simulationScenarios.filter(
          (item) => String(item.id) !== String(scenarioId),
        )
        if (state.simulationScenarioRerunResult) {
          const items = state.simulationScenarioRerunResult.items.filter(
            (item) => String(item.scenarioId) !== String(scenarioId),
          )
          state.simulationScenarioRerunResult = {
            ...state.simulationScenarioRerunResult,
            items,
            total: items.length,
            changed: items.filter((item) => item.changed).length,
            failed: items.filter((item) => !item.success).length,
          }
        }
      } catch (error: unknown) {
        if (!current()) return
        state.simulationScenarioError = errorMessage(error, '删除模拟场景失败，请重试')
      } finally {
        if (current()) state.simulationScenarioDeletingId = ''
      }
    }
    async function rerunSimulationScenarios() {
      if (!state.canRerunSimulationScenarios || id == null) return
      state.simulationScenarioRerunRunning = true
      state.simulationScenarioRerunError = ''
      try {
        const response = await request<unknown>({
          method: 'post',
          url: `${API}/simulate/${encodeURIComponent(String(id))}/scenarios/rerun`,
        })
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '批量重跑模拟场景失败，请重试')
        }
        state.simulationScenarioRerunResult = parseSimulationScenarioRerun(response.data)
        void loadSimulationScenarios()
        void loadPublishCheck()
      } catch (error: unknown) {
        if (!current()) return
        state.simulationScenarioRerunResult = null
        state.simulationScenarioRerunError = errorMessage(error, '批量重跑模拟场景失败，请重试')
      } finally {
        if (current()) state.simulationScenarioRerunRunning = false
      }
    }
    // 发布检查（#582，ADR 0095）：服务端按已保存内容重新计算阻断/警告/提示、统计与覆盖；
    // 发布前必须确认当前全部风险警告，无有效模拟或存在阻断时不可发布。
    let publishCheckReadNumber = 0
    async function loadPublishCheck() {
      if (id == null || !current() || state.leaving) return
      const number = ++publishCheckReadNumber
      state.publishCheckStatus = 'loading'
      state.publishCheckError = ''
      try {
        const response = await request<unknown>(publishCheckRequest(id))
        if (!current() || number !== publishCheckReadNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '发布检查读取失败，请重试')
        }
        state.publishCheck = parsePublishCheckResult(response.data)
        state.publishCheckStatus = 'ready'
        state.confirmedWarnings = []
      } catch (error: unknown) {
        if (!current() || number !== publishCheckReadNumber) return
        state.publishCheck = null
        state.publishCheckStatus = 'error'
        state.publishCheckError = errorMessage(error, '发布检查读取失败，请重试')
      }
    }
    function setWarningsConfirmed(confirmed: boolean | string | number) {
      if (!current()) return
      state.confirmedWarnings = confirmed === true ? warningCodesOf(state.publishCheck) : []
    }
    function updateReleaseNote(value: string | number | null | undefined) {
      if (!current()) return
      state.releaseNote = typeof value === 'string' ? value : ''
    }
    async function publishTemplate() {
      if (!state.canPublish || id == null || !state.publishCheck) return
      state.publishing = true
      state.publishError = ''
      try {
        const codes = [...state.confirmedWarnings]
        const response = await request({
          method: 'post',
          url: `${API}/publish/${encodeURIComponent(String(id))}`,
          data: {
            revision: state.publishCheck.revision,
            releaseNote: state.releaseNote.trim(),
            ...(codes.length ? { confirmedWarnings: codes } : {}),
          },
        })
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '发布失败，请重试')
        }
        options.notify('发布成功', 'success')
        release()
        options.navigate(LIST)
      } catch (error: unknown) {
        if (!current()) return
        const message = errorMessage(error, '发布失败，请重试')
        state.publishError = message
        if (message === TEMPLATE_CONFLICT_MESSAGE) state.saveConflict = true
        void loadPublishCheck()
      } finally {
        if (current()) state.publishing = false
      }
    }
    /** 预约发布（#604）：与立即发布同一检查门槛（模拟依据、无阻断、警告已确认、修订一致），
     *  按 UTC+8 预约；成功后预约期间锁定未发布版本并回到列表。 */
    async function scheduleTemplate(scheduledAt: string) {
      if (!state.canPublish || id == null || !state.publishCheck) return
      const timeError = publishScheduleAtError(scheduledAt)
      if (timeError) {
        state.publishError = timeError
        return
      }
      state.publishing = true
      state.publishError = ''
      try {
        const codes = [...state.confirmedWarnings]
        const response = await request(
          schedulePublishRequest(id, {
            scheduledAt,
            revision: state.publishCheck.revision,
            releaseNote: state.releaseNote.trim(),
            confirmedWarnings: codes,
          }),
        )
        if (!current()) return
        if (response.code !== 200) {
          throw new Error(response.message || '预约发布失败，请重试')
        }
        options.notify('已预约发布', 'success')
        release()
        options.navigate(LIST)
      } catch (error: unknown) {
        if (!current()) return
        const message = errorMessage(error, '预约发布失败，请重试')
        state.publishError = message
        if (message === TEMPLATE_CONFLICT_MESSAGE) state.saveConflict = true
      } finally {
        if (current()) state.publishing = false
      }
    }
    function savedIdentity(
      data: unknown,
      existingId: EntityId | undefined,
      existingRevision: number,
    ) {
      const obj =
        data && typeof data === 'object' && !Array.isArray(data)
          ? (data as Record<string, unknown>)
          : null
      const rawId = obj?.id
      const responseId =
        typeof rawId === 'number' || (typeof rawId === 'string' && rawId.trim() !== '')
          ? (rawId as EntityId)
          : undefined
      const rawRevision = obj?.revision
      const responseRevision =
        typeof rawRevision === 'number' && Number.isInteger(rawRevision) && rawRevision >= 0
          ? rawRevision
          : undefined
      const resolvedId = responseId ?? existingId
      const resolvedRevision =
        responseRevision ?? (existingId != null && existingId !== '' ? existingRevision + 1 : 0)
      return { id: resolvedId, revision: resolvedRevision }
    }
    async function save() {
      await performSave(false)
    }
    async function performSave(auto: boolean) {
      if (auto) {
        if (!autoSaveEligible()) return
      } else if (!state.canSave || confirmingSave) {
        return
      }
      clearAutoSaveTimer()
      if (!auto && state.approverDirty) {
        confirmingSave = true
        let proceed: boolean
        try {
          proceed = await options.confirm(
            '节点审批人配置有未保存的修改，提交保存模板不会包含这些审批人修改，确认继续提交保存？',
            'discard-approvers',
          )
        } finally {
          confirmingSave = false
        }
        if (!current() || !proceed || !state.canSave) return
      }
      state.phase = 'saving'
      state.error = ''
      state.saveConflict = false
      try {
        if (!(await captureDesign())) return
      } catch (error: unknown) {
        if (current()) {
          state.phase = 'design-error'
          state.error = errorMessage(error, '设计器无法读取表单设计，请重试或返回')
        }
        return
      }
      if (!current()) return
      if (state.form.processSource === 'UPLOAD' && !state.zip) return
      const { processTypeId, formProps, formOptions, processSource } = state.form
      const name = state.form.name.trim()
      const iconUrl = state.form.iconUrl.trim()
      const description = state.form.description.trim()
      const businessType = state.form.purpose === 'BUSINESS' ? state.form.businessType.trim() : ''
      const wasNewTemplate = id == null || id === ''
      const snapshot: PresentedProcessTemplate = {
        id: id ?? '',
        name,
        iconUrl,
        processTypeId,
        formProps,
        formOptions,
        description,
        status: 0,
        purpose: state.form.purpose,
        businessType,
        processSource,
        designDefinition: processSource === 'VISUAL' ? serializeDesignDefinition(state.design) : '',
        processDefinitionPath: processSource === 'UPLOAD' && state.zip ? state.zip.path : '',
        processDefinitionKey: processSource === 'UPLOAD' && state.zip ? state.zip.key : '',
        versionNo: state.form.versionNo ?? 1,
        revision: state.form.revision ?? 0,
      }
      if (!id) {
        delete (snapshot as Partial<PresentedProcessTemplate>).id
        delete (snapshot as Partial<PresentedProcessTemplate>).revision
      }
      state.snapshot = { ...snapshot }
      try {
        const response = await request<unknown>({
          method: id ? 'put' : 'post',
          url: `${API}/${id ? 'update' : 'save'}`,
          data: Object.freeze(snapshot),
        })
        if (!current()) return
        if (response.code !== 200) throw new Error(response.message || '无法确认模板保存结果')
        const saved = savedIdentity(response.data, id, state.form.revision ?? 0)
        if (state.form.processSource === 'VISUAL' && (saved.id == null || saved.id === '')) {
          throw new Error('无法确认模板保存结果')
        }
        if (saved.id != null && saved.id !== '') {
          id = saved.id
          state.form.id = saved.id
        }
        state.form.revision = saved.revision
        state.dirty = false
        state.saveConflict = false
        state.error = ''
        state.snapshot = null
        baselineDesign = capturedDesignText
        observedDesign = capturedDesignText
        if (state.form.processSource === 'VISUAL') {
          state.phase = 'ready'
          state.simulationResult = null
          state.simulationError = ''
          state.simulationScenarioRerunResult = null
          state.simulationScenarioRerunError = ''
          if (!auto) options.notify('保存成功，审批模板仍为未发布', 'success')
          if (wasNewTemplate && saved.id != null && saved.id !== '') {
            options.replace(templateSetPath(String(saved.id), state.step))
          }
        } else {
          options.notify('保存成功，审批模板仍为未发布', 'success')
          release()
          options.navigate(LIST)
        }
      } catch (error: unknown) {
        if (!current()) return
        const refused = classifySubmissionFailure(error, 'save-template') === 'refused'
        const message = errorMessage(error, '无法确认模板保存结果')
        const conflict = refused && message === TEMPLATE_CONFLICT_MESSAGE
        const locked = refused && message === TEMPLATE_SCHEDULE_LOCK_MESSAGE
        autoSaveBlocked = true
        clearAutoSaveTimer()
        if (locked) {
          state.phase = 'ready'
          state.saveConflict = false
          state.snapshot = null
          state.form.publishSchedule = {
            ...(state.form.publishSchedule || {}),
            status: 'PENDING',
          }
          state.error = message
        } else if (refused) {
          state.phase = 'ready'
          state.saveConflict = conflict
          state.snapshot = null
          state.error = message
        } else {
          state.phase = 'uncertain'
          state.saveConflict = false
          state.error = message
        }
      }
    }
    function openLatest() {
      if (!current() || id == null) return
      options.openList(templateSetPath(String(id)))
    }
    function dismissPendingConfirm() {
      if (state.leaving || confirming) options.dismissConfirm()
    }
    async function requestLeave() {
      if (!current()) {
        dismissPendingConfirm()
        release()
        return true
      }
      if (state.leaving) return false
      state.leaving = true
      try {
        if (state.phase === 'ready') {
          try {
            await captureDesign()
          } catch {
            state.dirty = true
          }
        }
        if (!current()) return true
        const message =
          state.phase === 'saving'
            ? '审批模板正在保存。离开不撤销已提交的保存，原请求仍可能生效，确认离开？'
            : state.phase === 'uncertain'
              ? '原保存仍可能生效，再次新建或修改可能重复创建或覆盖。离开只清理本地内容，不代表保存失败，确认离开？'
              : state.dirty || state.approverDirty
                ? '当前有未保存修改，离开将丢弃本次编辑，确认离开？'
                : ''
        if (message && !(await options.confirm(message, 'leave'))) return !current()
        if (current()) {
          release()
          leftIntentionally = true
        }
        return true
      } finally {
        state.leaving = false
        if (current() && state.phase === 'ready') scheduleAutoSave()
      }
    }
    async function environmentChanged() {
      if (released) return
      if (!current()) {
        dismissPendingConfirm()
        const liveEntry = options.entryId()
        release()
        if (liveEntry) options.replace(getDefaultPostLoginRoute())
      }
    }
    async function back() {
      if (!current()) return
      if (
        (await requestLeave()) &&
        leftIntentionally &&
        releaseCurrent === release &&
        scope.current()
      )
        options.navigate(LIST)
    }
    function openList() {
      if (current() && state.phase === 'uncertain') options.openList(LIST)
    }
    async function endEditing() {
      if (!current() || state.phase !== 'uncertain' || confirming) return false
      confirming = true
      try {
        const accepted = await options.confirm(
          '原保存仍可能生效，再次新建或修改可能重复创建或覆盖。结束本次编辑只清理本地内容，不代表保存失败。',
          'end-editing',
        )
        if (!current() || !accepted) return false
        release()
        options.navigate(LIST)
        return true
      } finally {
        confirming = false
      }
    }
    async function retryDesigner() {
      if (!current() || state.phase !== 'design-error' || state.capturing) return
      state.capturing = true
      try {
        if (await captureDesign()) {
          state.phase = 'ready'
          state.error = ''
        }
      } catch (error: unknown) {
        if (current()) state.error = errorMessage(error, '设计器无法读取表单设计，请重试或返回')
      } finally {
        if (current()) {
          state.capturing = false
          if (state.phase === 'ready' && state.dirty) scheduleAutoSave()
        }
      }
    }
    const ready = reload()
    return {
      state: readonly(state),
      ready,
      updateBasic,
      next,
      previous,
      selectZip,
      retryUpload,
      removeZip,
      restoreZip,
      updateApprover,
      saveApprovers,
      addDesignNode,
      addConditionNode,
      addParallelNode,
      addDesignApprovalToPath,
      addDesignConditionToPath,
      addDesignParallelPath,
      removeDesignParallelPath,
      renameDesignParallelPath,
      replaceDesign,
      addDesignApprovalToBranch,
      addDesignConditionToBranch,
      selectDesignNode,
      renameDesignNode,
      updateDesignNodeApprover,
      updateDesignNodeBackupApprover,
      updateDesignNodeApprovalMode,
      updateDesignNodeTimeLimit,
      updateDesignNodeSelfApproval,
      addDesignBranch,
      removeDesignNode,
      copyDesignNode,
      copyDesignSelection,
      toggleDesignNodeSelection,
      clearDesignSelection,
      setDesignMoveTarget,
      moveDesignSelection,
      removeDesignSelection,
      loadDesignFragments,
      loadMoreDesignFragments,
      updateDesignFragmentName,
      saveDesignFragment,
      deleteDesignFragment,
      insertDesignFragment,
      moveDesignNode,
      undoDesign,
      redoDesign,
      removeDesignBranch,
      moveDesignBranch,
      reorderDesignBranch,
      renameDesignBranch,
      updateBranchCondition,
      addBranchCondition,
      addBranchConditionGroup,
      removeBranchCondition,
      retryApprovers,
      loadPackageReport,
      retryPackageReport,
      loadBusinessConditionFields,
      loadSimulationApplicants,
      selectSimulationApplicant,
      updateSimulationTestData,
      runSimulation,
      loadSimulationScenarios,
      updateSimulationScenarioName,
      saveSimulationScenario,
      deleteSimulationScenario,
      rerunSimulationScenarios,
      loadPublishCheck,
      setWarningsConfirmed,
      updateReleaseNote,
      publishTemplate,
      scheduleTemplate,
      save,
      reload,
      retryDesigner,
      openList,
      openLatest,
      endEditing,
      requestLeave,
      environmentChanged,
      back,
      dispose: release,
    }
  }
  return { open }
}
/** 基本设置两步的必填与文案镜像 ProcessTemplateSaveRequest(ADR 0034);拦截门仍在 canSave。 */
export function formRules(): Record<'name' | 'processTypeId', RequiredRule[]> {
  return {
    name: [requiredRule('审批模板名称不能为空')],
    processTypeId: [requiredRule('审批类型不能为空')],
  }
}

export type TemplateEditorOpening = ReturnType<ReturnType<typeof createTemplateEditor>['open']>
