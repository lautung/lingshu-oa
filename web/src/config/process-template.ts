import type {
  ApiClient,
  ApiRequestConfig,
  ApiResponse,
  FormDesignerOption,
  FormRule,
  PageResult,
  BusinessTemplateBindingRecord,
  ProcessTemplateListItem,
  ProcessTemplateRecord,
  ProcessTemplateStartGroup,
  ProcessTemplateVersionItem,
  ProcessTemplateVersionDetail,
  ProcessTemplateVersionRule,
  ProcessTemplateVersionStep,
  ProcessTypeRecord,
  PresentedProcessTemplate,
} from '@/types/domain'
import {
  allDesignNodes,
  isApprovalNode,
  isConditionNode,
  parseDesignDefinitionText,
} from './process-design'
import {
  cancelPublishScheduleRequest,
  parsePublishSchedule,
  publishScheduleAtError,
  publishScheduleLocked,
  releaseNoteError,
  schedulePublishRequest,
} from './process-publish'
import { failureMessage } from '@/request/request-failure'

const PROCESS_TEMPLATE_API = '/admin/process/processTemplate'

/** 审批模板页的按钮点（ADR 0052/0056，V110 种子；上传与发布是两个独立动作）。 */
export const PROCESS_TEMPLATE_PERMISSIONS = {
  add: 'process:template:add',
  edit: 'process:template:edit',
  remove: 'process:template:remove',
  upload: 'process:template:upload',
  publish: 'process:template:publish',
  simulate: 'process:template:simulate',
} as const

/** 保存/发布修订冲突统一文案（#574，ADR 0095），与服务端 ApprovalTemplateSupport 一致。 */
export const TEMPLATE_CONFLICT_MESSAGE = '审批模板已被其他管理员更新，请查看最新版后重试'

/** 预约发布锁定版本时的保存拒绝文案（#604/#607），与服务端 ProcessTemplatePublishScheduleService 一致。 */
export const TEMPLATE_SCHEDULE_LOCK_MESSAGE = '模板已预约发布，取消预约后才能修改'

/** 发布前二次确认文案（#524）：发布后模板可供发起，取消不发送写入请求。 */
export const PUBLISH_CONFIRM_MESSAGE = '发布后审批模板将可供发起，确认发布？'

/** 停用模板发布时的确认文案（#568，ADR 0093）：发布与启停独立，发布不会解除停用。 */
export const PUBLISH_DISABLED_CONFIRM_MESSAGE =
  '模板当前为停用状态，发布后仍保持停用、不会接受新申请，确认发布？'

/** 创建新版本（修订）确认文案（#569）：复制当前生效版本，发布前原版本继续服务。 */
export const CREATE_REVISION_CONFIRM_MESSAGE =
  '将复制当前生效版本生成未发布的新版本，原当前生效版本继续服务，确认创建？'

/** 从历史版本恢复确认文案（#570）：复制历史版本生成新的未发布版本，不改变当前生效版本。 */
export const RESTORE_VERSION_CONFIRM_MESSAGE =
  '将复制该历史版本的内容生成新的未发布版本，原当前生效版本继续服务，确认恢复？'

export function restoreVersionConfirmMessage(
  version: Pick<ProcessTemplateVersionItem, 'versionLabel' | 'versionNo'> | null | undefined,
): string {
  const label = version?.versionLabel || versionLabel(version?.versionNo)
  return label
    ? `将复制历史版本 ${label} 的内容生成新的未发布版本，原当前生效版本继续服务，确认恢复？`
    : RESTORE_VERSION_CONFIRM_MESSAGE
}

/** 停用确认文案（#568）：停用只暂停新申请，不改变已发布内容与在途审批。 */
export const DISABLE_CONFIRM_MESSAGE =
  '停用后模板将禁止新发起，已发布内容与在途审批不受影响，确认停用？'

/** 启用确认文案（#568）：重新启用仍须核验发布证据与发起资格。 */
export const ENABLE_CONFIRM_MESSAGE =
  '启用后模板将重新接受新申请（仍需通过发起资格核验），确认启用？'

export function canInitiate(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && record.status === 1 && record.availableForInitiation !== false
}

export function canWrite(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && record.status !== 1
}

/** 模板列表「设置用途」入口：用途未锁定或旧模板待核实时可点。 */
export function canSetPurpose(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && (record.purposeLocked === false || !!record.purposeReviewRequired)
}

/** 模板列表「设为业务绑定」入口：业务单据用途且当前行是当前生效版本。 */
export function canBindBusiness(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && record.templatePurpose === 'BUSINESS' && record.currentVersion === true
}

/** 模板版本状态文案：已发布 / 未发布。 */
export function templateStatusLabel(status: number | undefined): string {
  return status === 1 ? '已发布' : '未发布'
}

/** 模板启停状态展示文案：未下发时返回 undefined，由页面显示占位符。 */
export function templateEnabledLabel(
  record: Pick<ProcessTemplateRecord, 'templateEnabled'> | null | undefined,
): string | undefined {
  if (!record || record.templateEnabled == null) return undefined
  return record.templateEnabled ? '启用' : '停用'
}

/** 模板列表页的用途设置弹窗回填。 */
export interface TemplatePurposeFormState {
  templateId: string | number
  purpose: string
  businessType: string
  locked: boolean
}

export function presentPurposeForm(record: ProcessTemplateRecord = {}): TemplatePurposeFormState {
  return {
    templateId: record.templateId ?? record.id ?? '',
    purpose:
      record.templatePurpose === 'BUSINESS'
        ? 'BUSINESS'
        : record.templatePurpose === 'GENERAL'
          ? 'GENERAL'
          : '',
    businessType: record.templateBusinessType || '',
    locked: record.purposeLocked === true,
  }
}

/** 是否有模拟运行按钮点（视图只做绑定，判定收在领域模块）。 */
export function canSimulateTemplate(permissions: readonly string[] | null | undefined): boolean {
  return (permissions || []).includes(PROCESS_TEMPLATE_PERMISSIONS.simulate)
}

/** 列表「模拟运行」入口：仅未发布的可视化版本可打开已保存设计进行只读模拟（review #587）。 */
export function canOpenSimulation(record: ProcessTemplateRecord | null | undefined): boolean {
  if (!record || record.id == null || record.id === '') return false
  if (record.status === 1) return false
  return record.processSource === 'VISUAL'
}

/**
 * 模板设置页是否可编辑（review #587）：新建看 add，已保存版本看 edit 或 upload。
 * 仅有 simulate/publish 权限的账号以只读方式打开，可查看并模拟，但不能修改、保存或发布。
 */
export function canEditTemplate(
  permissions: readonly string[] | null | undefined,
  targetId: string | number | null | undefined,
): boolean {
  const granted = permissions || []
  if (targetId == null || targetId === '') {
    return granted.includes(PROCESS_TEMPLATE_PERMISSIONS.add)
  }
  return (
    granted.includes(PROCESS_TEMPLATE_PERMISSIONS.edit) ||
    granted.includes(PROCESS_TEMPLATE_PERMISSIONS.upload)
  )
}

/** 发布动作是否被授予（视图按钮之外的第二道客户端闸；服务端仍是唯一强制点）。 */
export function canPublishTemplate(permissions: readonly string[] | null | undefined): boolean {
  return (permissions || []).includes(PROCESS_TEMPLATE_PERMISSIONS.publish)
}

/** 模板预览弹窗的版本与标签投影（#570）：版本列表、当前生效/未发布标签与初始选中版本。 */
export interface TemplatePreviewProjection {
  versions: ProcessTemplateVersionItem[]
  purposeLabel: string
  enabledLabel: string
  currentVersionLabel: string
  unpublishedVersionLabel: string
  initialVersion: ProcessTemplateVersionItem | null
}

export function presentTemplatePreview(
  record: ProcessTemplateRecord = {},
): TemplatePreviewProjection {
  const versions = (
    Array.isArray(record.versions) && record.versions.length > 0 ? record.versions : [record]
  ).map((version) => presentVersion(version as ProcessTemplateRecord))
  const currentVersionLabel =
    versions.find((version) => version.currentVersion)?.versionLabel ||
    (record.status === 1 ? versionLabel(record.versionNo) : undefined) ||
    '—'
  const unpublishedVersionLabel =
    versions.find((version) => version.status !== 1)?.versionLabel ||
    (record.status !== 1 ? versionLabel(record.versionNo) : undefined) ||
    '—'
  const initialVersion = versions.find((version) => version.currentVersion) || versions[0] || null
  return {
    versions,
    purposeLabel: templatePurposeLabel(record) || '—',
    enabledLabel: templateEnabledLabel(record) || '—',
    currentVersionLabel,
    unpublishedVersionLabel,
    initialVersion,
  }
}

/** 版本对比可选版本（#606）：只列已保存 id 的可视化版本；上传流程 zip 不参与结构对比。 */
export function visualVersionChoices(
  versions: readonly ProcessTemplateVersionItem[] | null | undefined,
): ProcessTemplateVersionItem[] {
  return (versions || []).filter(
    (version): version is ProcessTemplateVersionItem =>
      !!version && version.processSource === 'VISUAL' && version.id != null && version.id !== '',
  )
}

/** 版本对比默认选择（#606）：当前生效版本作基线，最新另一个可视化版本作对比；只有一个时两边相同。 */
export function defaultVersionCompareSelection(
  versions: readonly ProcessTemplateVersionItem[] | null | undefined,
): { baselineVersionId: string; candidateVersionId: string } {
  const choices = visualVersionChoices(versions)
  if (choices.length === 0) return { baselineVersionId: '', candidateVersionId: '' }
  const baseline = choices.find((version) => version.currentVersion) || choices[0]
  const baselineId = String(baseline.id)
  const others = choices.filter((version) => String(version.id) !== baselineId)
  const candidate = others.length > 0 ? others[others.length - 1] : baseline
  return { baselineVersionId: baselineId, candidateVersionId: String(candidate.id) }
}

export function versionChoiceLabel(
  version: Pick<ProcessTemplateVersionItem, 'versionLabel' | 'versionNo'> | null | undefined,
): string {
  return version?.versionLabel || versionLabel(version?.versionNo) || '—'
}

/** 发布弹窗提交结果：页面只负责提示、关闭弹窗与刷新列表。 */
export interface TemplatePublishOutcome {
  ok: boolean
  message: string
  conflict: boolean
}

/** 发布弹窗唯一提交路径：校验发布说明、调用发布接口并归一化错误/冲突结论。 */
export async function submitTemplatePublish(
  template: ProcessTemplateRecord,
  releaseNote: string,
  request: ApiClient,
): Promise<TemplatePublishOutcome> {
  if (!template || !canWrite(template)) {
    return { ok: false, message: '已发布的审批模板不能再发布', conflict: false }
  }
  if (publishScheduleLocked(template)) {
    return {
      ok: false,
      message: '模板已预约发布，请先取消预约或等待到期发布',
      conflict: false,
    }
  }
  const noteError = releaseNoteError(releaseNote)
  if (noteError) {
    return { ok: false, message: noteError, conflict: false }
  }
  try {
    const response = await publish(template, request, [], releaseNote)
    if (response?.code !== 200) {
      throw new Error(response?.message || '发布失败，请重试')
    }
    return { ok: true, message: publishSuccessMessage(template), conflict: false }
  } catch (error: unknown) {
    const message =
      failureMessage(error) ||
      (error instanceof Error && error.message ? error.message : '') ||
      '发布失败，请重试'
    return { ok: false, message, conflict: message === TEMPLATE_CONFLICT_MESSAGE }
  }
}

/** 预约发布成功文案（停用模板预约后到期仍保持停用，与立即发布同一启停规则）。 */
export function schedulePublishSuccessMessage(
  record: ProcessTemplateRecord | null | undefined,
): string {
  return record?.templateEnabled === false
    ? '已预约发布，到期复验通过后切换版本（模板仍保持停用）'
    : '已预约发布，到期复验通过后切换版本'
}

/** 预约发布弹窗唯一提交路径（#604）：校验预约时间、发布说明与锁定状态，归一化错误/冲突。 */
export async function submitTemplateSchedule(
  template: ProcessTemplateRecord,
  scheduledAt: string,
  releaseNote: string,
  request: ApiClient,
  confirmedWarnings: readonly string[] = [],
): Promise<TemplatePublishOutcome> {
  if (!template || !canWrite(template)) {
    return { ok: false, message: '已发布的审批模板不能预约发布', conflict: false }
  }
  if (publishScheduleLocked(template)) {
    return { ok: false, message: '模板已预约发布，请先取消原预约', conflict: false }
  }
  const noteError = releaseNoteError(releaseNote)
  if (noteError) {
    return { ok: false, message: noteError, conflict: false }
  }
  const timeError = publishScheduleAtError(scheduledAt)
  if (timeError) {
    return { ok: false, message: timeError, conflict: false }
  }
  try {
    const response = await schedulePublish(
      template,
      scheduledAt,
      request,
      confirmedWarnings,
      releaseNote,
    )
    if (response?.code !== 200) {
      throw new Error(response?.message || '预约发布失败，请重试')
    }
    return { ok: true, message: schedulePublishSuccessMessage(template), conflict: false }
  } catch (error: unknown) {
    const message =
      failureMessage(error) ||
      (error instanceof Error && error.message ? error.message : '') ||
      '预约发布失败，请重试'
    return { ok: false, message, conflict: message === TEMPLATE_CONFLICT_MESSAGE }
  }
}

/** 可切换启停：服务端返回模板启停状态的行（新模板/版本行都带 templateEnabled）。 */
export function canToggleEnabled(record: ProcessTemplateRecord | null | undefined): boolean {
  if (!record || record.templateEnabled == null) return false
  return record.templateId != null || (record.id != null && record.id !== '')
}

/** 启停操作按钮文案：停用态显示「启用」，启用态显示「停用」。 */
export function enabledToggleLabel(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false ? '启用' : '停用'
}

export function enabledToggleConfirmMessage(
  record: ProcessTemplateRecord | null | undefined,
): string {
  return record?.templateEnabled === false ? ENABLE_CONFIRM_MESSAGE : DISABLE_CONFIRM_MESSAGE
}

export function enabledToggleSuccessMessage(
  record: ProcessTemplateRecord | null | undefined,
): string {
  return record?.templateEnabled === false ? '模板已启用' : '模板已停用'
}

/** 发布确认文案按启停状态区分：停用模板发布成功也不会自动恢复可发起。 */
export function publishConfirmMessage(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false
    ? PUBLISH_DISABLED_CONFIRM_MESSAGE
    : PUBLISH_CONFIRM_MESSAGE
}

export function publishSuccessMessage(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false ? '发布成功，模板仍为停用状态' : '发布成功'
}

/** 发布弹窗的停用提示：模板停用时提醒发布后仍保持停用。 */
export function publishDialogHint(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false ? PUBLISH_DISABLED_CONFIRM_MESSAGE : ''
}

/**
 * 只有当前生效版本且模板没有未发布版本时，才显示「创建新版本」入口（#569）：
 * 同一模板最多一个未发布版本，已有修订时继续编辑或删除它。
 */
export function canCreateRevision(record: ProcessTemplateRecord | null | undefined): boolean {
  if (!record || record.status !== 1 || record.currentVersion !== true) return false
  if (record.templateId == null || record.id == null || record.id === '') return false
  const versions = Array.isArray(record.versions) ? record.versions : []
  return !versions.some((version) => version.status !== 1)
}

/**
 * 是否可以从该版本恢复（#570）：只允许历史已发布版本；当前生效版本走「创建新版本」；
 * 已有未发布版本时不可恢复（服务端以单一未发布版本约束再兜底拒绝）。
 */
export function canRestoreVersion(
  template: ProcessTemplateRecord | null | undefined,
  version:
    | Pick<ProcessTemplateRecord, 'id' | 'status' | 'currentVersion'>
    | Pick<ProcessTemplateVersionItem, 'id' | 'status' | 'currentVersion'>
    | null
    | undefined,
): boolean {
  if (!template || !version) return false
  if (version.id == null || version.id === '' || version.status !== 1) return false
  if (version.currentVersion === true) return false
  const templateId = template.templateId ?? template.id
  if (templateId == null || templateId === '') return false
  const versions = Array.isArray(template.versions) ? template.versions : []
  return !versions.some((item) => item.status !== 1)
}

export const PROCESS_SOURCE_OPTIONS = [
  { value: 'VISUAL', label: '可视化设计' },
  { value: 'UPLOAD', label: '流程 zip' },
] as const

export type ProcessSource = (typeof PROCESS_SOURCE_OPTIONS)[number]['value']

const PROCESS_SOURCE_LABELS: Record<string, string> = {
  UPLOAD: '流程 zip',
  VISUAL: '可视化设计',
}

const TEMPLATE_PURPOSE_LABELS: Record<string, string> = {
  GENERAL: '通用审批',
  BUSINESS: '业务单据审批',
  UNKNOWN: '用途待核实',
}

/** 模板用途选项（#567）：创建/确认用途时选择；首次发布后固定。 */
export const TEMPLATE_PURPOSE_OPTIONS = [
  { value: 'GENERAL', label: '通用审批' },
  { value: 'BUSINESS', label: '指定业务单据' },
] as const

/** 可选业务单据类型（与各域 BusinessApprovalCallback.businessType 一致）。 */
export const BUSINESS_TYPE_OPTIONS = [
  { value: 'expense.claim', label: '报销单' },
  { value: 'attendance.leave', label: '请假单' },
  { value: 'attendance.overtime', label: '加班单' },
  { value: 'hr.transfer', label: '调岗单' },
  { value: 'hr.resign', label: '离职单' },
  { value: 'schedule.room_booking', label: '会议室预约' },
] as const

export function processSourceLabel(source: string | undefined): string | undefined {
  if (!source) return undefined
  return PROCESS_SOURCE_LABELS[source] || source
}

export function templatePurposeLabel(record: ProcessTemplateRecord = {}): string | undefined {
  const purpose = record.templatePurpose
  if (!purpose) return undefined
  const label = TEMPLATE_PURPOSE_LABELS[purpose] || purpose
  if (purpose === 'BUSINESS' && record.templateBusinessType) {
    return `${label}（${record.templateBusinessType}）`
  }
  return label
}

export function versionLabel(versionNo: number | undefined): string | undefined {
  return versionNo == null ? undefined : `V${versionNo}`
}

/** 版本在历史列表中的状态：当前生效 / 历史已发布 / 未发布（#570）。 */
export function versionStateLabel(
  record: Pick<ProcessTemplateRecord, 'status' | 'currentVersion'> = {},
): string {
  if (record.currentVersion === true) return '当前生效'
  return record.status === 1 ? '历史已发布' : '未发布'
}

/** 恢复来源展示文案：如「恢复自 V2」（#570）。 */
export function restoredFromLabel(
  record: Pick<ProcessTemplateRecord, 'restoredFromVersionId' | 'restoredFromVersionNo'> = {},
): string | undefined {
  if (record.restoredFromVersionNo != null) return `恢复自 V${record.restoredFromVersionNo}`
  if (record.restoredFromVersionId != null && record.restoredFromVersionId !== '') {
    return `恢复自版本 #${record.restoredFromVersionId}`
  }
  return undefined
}

const APPROVER_SOURCE_LABELS: Record<string, string> = {
  USER: '指定人员',
  DEPT_LEADER: '部门负责人',
  OLD_DEPT_LEADER: '原部门负责人',
  NEW_DEPT_LEADER: '目标部门负责人',
  ROLE: '角色',
  POST: '岗位',
  BPMN_ASSIGNEE: 'BPMN 写死',
}

export function approverSourceLabel(source: string | undefined): string {
  if (!source) return '未配置'
  return APPROVER_SOURCE_LABELS[source] || source
}

function approverTargetLabel(
  source: string | undefined,
  targetId: string | number | undefined,
): string {
  if (source === 'DEPT_LEADER') return '按发起人所在部门解析'
  if (source === 'OLD_DEPT_LEADER') return '按员工原部门解析'
  if (source === 'NEW_DEPT_LEADER') return '按目标部门解析'
  if (source === 'BPMN_ASSIGNEE') return '沿用 BPMN 写死'
  if (targetId == null || targetId === '') return '—'
  return `#${targetId}`
}

export function presentVersion(record: ProcessTemplateRecord = {}): ProcessTemplateVersionItem {
  const restoredLabel = restoredFromLabel(record)
  const publishSchedule = parsePublishSchedule(record.publishSchedule)
  return {
    id: record.id || '',
    versionNo: record.versionNo,
    versionLabel: versionLabel(record.versionNo),
    status: record.status,
    statusLabel: templateStatusLabel(record.status),
    versionStateLabel: versionStateLabel(record),
    processSource: record.processSource,
    processSourceLabel: processSourceLabel(record.processSource),
    currentVersion: !!record.currentVersion,
    createTime: record.createTime,
    formProps: record.formProps,
    formOptions: record.formOptions,
    designDefinition: record.designDefinition,
    approverRules: Array.isArray(record.approverRules) ? record.approverRules : [],
    ...(record.restoredFromVersionId == null
      ? {}
      : { restoredFromVersionId: record.restoredFromVersionId }),
    ...(record.restoredFromVersionNo == null
      ? {}
      : { restoredFromVersionNo: record.restoredFromVersionNo }),
    ...(restoredLabel ? { restoredFromVersionLabel: restoredLabel } : {}),
    ...(publishSchedule ? { publishSchedule } : {}),
  }
}

/** 历史版本详情投影：原表单、流程步骤与审批人规则一次投影给只读查看（#570）。 */
export function presentVersionDetail(
  record: ProcessTemplateRecord = {},
): ProcessTemplateVersionDetail {
  const formRule = parseJson<FormRule[]>(record.formProps, [])
  const rawOption = parseJson<FormDesignerOption>(record.formOptions, {})
  const formOption: FormDesignerOption = {
    ...(rawOption && typeof rawOption === 'object' ? rawOption : {}),
    submitBtn: false,
    resetBtn: false,
  }
  const steps: ProcessTemplateVersionStep[] = []
  const rules: ProcessTemplateVersionRule[] = []
  const ruleKeys = new Set<string>()
  const stepKeys = new Set<string>()
  const addStep = (step: ProcessTemplateVersionStep) => {
    if (stepKeys.has(step.key)) return
    stepKeys.add(step.key)
    steps.push(step)
  }
  const addRule = (rule: ProcessTemplateVersionRule) => {
    if (!rule.nodeKey || ruleKeys.has(rule.nodeKey)) return
    ruleKeys.add(rule.nodeKey)
    rules.push(rule)
  }
  const names = new Map<string, string>()
  if (record.processSource === 'VISUAL' && record.designDefinition) {
    try {
      const design = parseDesignDefinitionText(record.designDefinition)
      for (const node of allDesignNodes(design)) {
        if (isApprovalNode(node)) {
          names.set(node.id, node.name)
          const source = approverSourceLabel(node.approver.sourceType)
          const target = approverTargetLabel(node.approver.sourceType, node.approver.targetId)
          addStep({
            key: node.id,
            name: node.name,
            kindLabel: '审批节点',
            approverLabel: `${source}（${target}）`,
          })
          addRule({
            nodeKey: node.id,
            nodeName: node.name,
            sourceLabel: source,
            targetLabel: target,
          })
        } else if (isConditionNode(node)) {
          addStep({
            key: node.id,
            name: node.name,
            kindLabel: '条件分支',
            approverLabel: `${node.branches.length} 条分支`,
          })
        }
      }
    } catch {
      // 损坏的历史设计定义不阻断查看：步骤区留空，表单与规则仍可读取。
    }
  }
  const rawRules = Array.isArray(record.approverRules) ? record.approverRules : []
  for (const row of rawRules) {
    const key = row.taskDefinitionKey?.trim()
    if (!key) continue
    const name = names.get(key) || key
    const source = approverSourceLabel(row.sourceType)
    const target = approverTargetLabel(row.sourceType, row.targetId)
    if (record.processSource !== 'VISUAL') {
      addStep({
        key,
        name,
        kindLabel: '审批节点',
        approverLabel: `${source}（${target}）`,
      })
    }
    addRule({ nodeKey: key, nodeName: name, sourceLabel: source, targetLabel: target })
  }
  return {
    versionLabel: versionLabel(record.versionNo),
    versionStateLabel: versionStateLabel(record),
    processSourceLabel: processSourceLabel(record.processSource),
    restoredFromVersionLabel: restoredFromLabel(record),
    formRule,
    formOption,
    steps,
    approverRules: rules,
  }
}

export function presentListRecord(record: ProcessTemplateRecord = {}): ProcessTemplateListItem {
  const scheduleLocked = publishScheduleLocked(record)
  const writable = canWrite(record) && !scheduleLocked
  const publishSchedule = parsePublishSchedule(record.publishSchedule)
  const sourceLabel = processSourceLabel(record.processSource)
  const purposeLabel = templatePurposeLabel(record)
  const versionText = versionLabel(record.versionNo)
  const versions = Array.isArray(record.versions) ? record.versions.map(presentVersion) : undefined

  return {
    id: record.id || '',
    name: record.name,
    iconUrl: record.iconUrl,
    processTypeId: record.processTypeId,
    processTypeName: record.processTypeName,
    formProps: record.formProps || '',
    formOptions: record.formOptions || '',
    processDefinitionKey: record.processDefinitionKey,
    processDefinitionPath: record.processDefinitionPath,
    description: record.description,
    status: record.status,
    statusLabel: templateStatusLabel(record.status),
    createTime: record.createTime,
    updateTime: record.updateTime,
    canEdit: writable,
    canDelete: writable,
    canPublish: writable,
    ...(scheduleLocked ? { canCancelSchedule: true } : {}),
    ...(publishSchedule ? { publishSchedule } : {}),
    ...(canCreateRevision(record) ? { canCreateRevision: true } : {}),
    ...(canToggleEnabled(record) ? { canToggleEnabled: true } : {}),
    ...(record.availableForInitiation == null
      ? {}
      : { availableForInitiation: record.availableForInitiation }),
    ...(record.availabilityMessage ? { availabilityMessage: record.availabilityMessage } : {}),
    ...(record.templateId == null ? {} : { templateId: record.templateId }),
    ...(record.versionNo == null ? {} : { versionNo: record.versionNo }),
    ...(record.revision == null ? {} : { revision: record.revision }),
    ...(versionText ? { versionLabel: versionText } : {}),
    ...(record.processSource ? { processSource: record.processSource } : {}),
    ...(sourceLabel ? { processSourceLabel: sourceLabel } : {}),
    ...(record.designDefinition == null ? {} : { designDefinition: record.designDefinition }),
    ...(record.templatePurpose ? { templatePurpose: record.templatePurpose } : {}),
    ...(purposeLabel ? { purposeLabel } : {}),
    ...(record.templateBusinessType ? { templateBusinessType: record.templateBusinessType } : {}),
    ...(record.templateEnabled == null ? {} : { templateEnabled: record.templateEnabled }),
    ...(templateEnabledLabel(record) == null
      ? {}
      : { templateEnabledLabel: templateEnabledLabel(record) }),
    ...(record.templateCurrentVersionId == null
      ? {}
      : { templateCurrentVersionId: record.templateCurrentVersionId }),
    ...(record.currentVersion == null ? {} : { currentVersion: record.currentVersion }),
    ...(record.purposeReviewRequired ? { purposeReviewRequired: true } : {}),
    ...(record.purposeReviewMessage ? { purposeReviewMessage: record.purposeReviewMessage } : {}),
    ...(record.purposeLocked == null ? {} : { purposeLocked: record.purposeLocked }),
    ...(record.restoredFromVersionId == null
      ? {}
      : { restoredFromVersionId: record.restoredFromVersionId }),
    ...(record.restoredFromVersionNo == null
      ? {}
      : { restoredFromVersionNo: record.restoredFromVersionNo }),
    ...(restoredFromLabel(record) ? { restoredFromVersionLabel: restoredFromLabel(record) } : {}),
    ...(versions ? { versions } : {}),
  }
}

export function presentListPage(page: PageResult<ProcessTemplateRecord> = {}) {
  return {
    records: (page.records || []).map(presentListRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

export function listRequest(page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_TEMPLATE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

export function emptyForm(): PresentedProcessTemplate {
  return {
    id: '',
    name: '',
    iconUrl: '',
    processTypeId: '',
    formProps: '',
    formOptions: '',
    processDefinitionKey: '',
    processDefinitionPath: '',
    description: '',
    status: 0,
    purpose: 'GENERAL',
    businessType: '',
    versionNo: 1,
    processSource: 'VISUAL',
    designDefinition: '',
    revision: 0,
  }
}

function parseJson<T>(value: string | undefined, fallback: T): T {
  try {
    return value ? (JSON.parse(value) as T) : fallback
  } catch {
    return fallback
  }
}

export function presentDesignerState(form: ProcessTemplateRecord = {}): {
  rule: FormRule[]
  option: FormDesignerOption
} {
  return {
    rule: parseJson(form.formProps, []),
    option: parseJson(form.formOptions, {}),
  }
}

const ZIP_MIME_TYPES = ['application/zip', 'application/x-zip', 'application/x-zip-compressed']
const MAX_ZIP_BYTES = 2048 * 1024

interface UploadFileCandidate {
  type?: string
  name?: string
  size?: number
}

function isZipFile(file: UploadFileCandidate = {}): boolean {
  return ZIP_MIME_TYPES.includes(file.type || '') || /\.zip$/i.test(file.name || '')
}

export function zipUploadError(file: UploadFileCandidate = {}): string | null {
  if (!isZipFile(file)) {
    return '只能上传 zip 压缩文件'
  }
  if ((file.size || 0) > MAX_ZIP_BYTES) {
    return '文件不能超过 2048kb'
  }
  return null
}

function presentStartGroups(types: ProcessTypeRecord[] = []): ProcessTemplateStartGroup[] {
  return types
    .map((type) => ({
      id: type.id,
      name: type.name,
      templates: (type.processTemplateList || []).filter(canInitiate).map((template) => ({
        id: template.id,
        name: template.name,
        iconUrl: template.iconUrl,
      })),
    }))
    .filter((group) => group.templates.length > 0)
}

export async function publish(
  template: ProcessTemplateRecord,
  request: ApiClient,
  confirmedWarnings: readonly string[] = [],
  releaseNote = '',
): Promise<ApiResponse<unknown>> {
  if (!canWrite(template)) {
    return Promise.reject(new Error('已发布的审批模板不能再发布'))
  }
  const codes = confirmedWarnings.filter((code) => typeof code === 'string' && code.trim() !== '')
  return request({
    method: 'post',
    url: `${PROCESS_TEMPLATE_API}/publish/${encodeURIComponent(String(template.id))}`,
    data: {
      revision: template.revision ?? 0,
      releaseNote: releaseNote.trim(),
      ...(codes.length ? { confirmedWarnings: [...codes] } : {}),
    },
  })
}

/** 预约发布（#604）：按 UTC+8 预约未发布版本，预约期间锁定该版本。 */
export async function schedulePublish(
  template: ProcessTemplateRecord,
  scheduledAt: string,
  request: ApiClient,
  confirmedWarnings: readonly string[] = [],
  releaseNote = '',
): Promise<ApiResponse<unknown>> {
  if (!canWrite(template)) {
    return Promise.reject(new Error('已发布的审批模板不能预约发布'))
  }
  return request(
    schedulePublishRequest(template.id ?? '', {
      scheduledAt,
      revision: template.revision ?? 0,
      releaseNote,
      confirmedWarnings,
    }),
  )
}

/** 取消预约发布（#604）：解除未发布版本锁定，取消后到期不再执行。 */
export async function cancelPublishSchedule(
  versionId: string | number,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request(cancelPublishScheduleRequest(versionId))
}

/** 列表行是否可发起预约发布（未发布且未被待执行预约锁定）。 */
export function canSchedulePublish(record: ProcessTemplateRecord | null | undefined): boolean {
  return canWrite(record) && !publishScheduleLocked(record)
}

/** 列表行是否可取消预约发布（存在待执行预约）。 */
export function canCancelPublishSchedule(
  record: ProcessTemplateRecord | null | undefined,
): boolean {
  return publishScheduleLocked(record)
}

export async function createRevision(
  templateId: string | number,
  request: ApiClient,
): Promise<ApiResponse<ProcessTemplateRecord>> {
  return request<ProcessTemplateRecord>({
    method: 'post',
    url: `${PROCESS_TEMPLATE_API}/template/${encodeURIComponent(String(templateId))}/revision`,
  })
}

export async function restoreVersion(
  templateId: string | number,
  versionId: string | number,
  request: ApiClient,
): Promise<ApiResponse<ProcessTemplateRecord>> {
  return request<ProcessTemplateRecord>({
    method: 'post',
    url: `${PROCESS_TEMPLATE_API}/template/${encodeURIComponent(String(templateId))}/restore/${encodeURIComponent(String(versionId))}`,
  })
}

export async function setTemplatePurpose(
  templateId: string | number,
  data: { purpose: string; businessType: string },
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/purpose/${encodeURIComponent(String(templateId))}`,
    data,
  })
}

export async function setTemplateEnabled(
  templateId: string | number,
  enabled: boolean,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/enabled/${encodeURIComponent(String(templateId))}`,
    data: { enabled },
  })
}

export async function bindBusinessTemplate(
  businessType: string,
  templateId: string | number,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/businessBindings/${encodeURIComponent(businessType)}`,
    data: { templateId },
  })
}

export async function listBusinessBindings(
  request: ApiClient,
): Promise<BusinessTemplateBindingRecord[]> {
  const response = await request<BusinessTemplateBindingRecord[]>({
    method: 'get',
    url: `${PROCESS_TEMPLATE_API}/businessBindings`,
  })
  return response.data || []
}

export async function removeUnpublished(
  template: ProcessTemplateRecord,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  if (!canWrite(template)) {
    return Promise.reject(new Error('已发布的审批模板不能删除'))
  }
  return request({
    method: 'delete',
    url: `${PROCESS_TEMPLATE_API}/remove/${encodeURIComponent(String(template.id))}`,
  })
}

export async function findStartable(request: ApiClient): Promise<ProcessTemplateStartGroup[]> {
  const response = await request<ProcessTypeRecord[]>({
    method: 'get',
    url: '/admin/process/findStartable',
  })
  return presentStartGroups(response.data || [])
}

export const TEMPLATE_ICONS = [
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1t695CFYqK1RjSZLeXXbXppXa-102-102.png', tag: '请假' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1bHOWCSzqK1RjSZFjXXblCFXa-112-112.png', tag: '出差' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1cbCYCPTpK1RjSZKPXXa3UpXa-112-112.png', tag: '机票出差' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1cbCYCPTpK1RjSZKPXXa3UpXa-112-112.png', tag: '机票改签' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '外出' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1Yfa0CG6qK1RjSZFmXXX0PFXa-112-112.png', tag: '补卡申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1Y8PlCNjaK1RjSZKzXXXVwXXa-112-112.png', tag: '加班' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB11X99CNTpK1RjSZFKXXa2wXXa-102-102.png', tag: '居家隔离' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png', tag: '请假' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB13ca1CMDqK1RjSZSyXXaxEVXa-102-102.png', tag: '调岗' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1U9iBCSzqK1RjSZPcXXbTepXa-112-112.png', tag: '离职' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB11pS_CFzqK1RjSZSgXXcpAVXa-102-102.png', tag: '费用申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1t695CFYqK1RjSZLeXXbXppXa-102-102.png', tag: '用章申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB13f_aCQzoK1RjSZFlXXai4VXa-112-112.png', tag: '携章外出' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png',
    tag: '学期内分期',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png', tag: '特殊学费' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1Yfa0CG6qK1RjSZFmXXX0PFXa-112-112.png',
    tag: '充值卡申领',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '礼品申领' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1FNG.CMHqK1RjSZFgXXa7JXXa-102-102.png',
    tag: '邮寄快递申请',
  },
  {
    iconUrl:
      'https://gw.alicdn.com/imgextra/i3/O1CN01LLn0YV1LhBXs7T2iO_!!6000000001330-2-tps-120-120.png',
    tag: '合同审批',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '合同借阅' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png',
    tag: '魔点临时开门权限',
  },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1bHOWCSzqK1RjSZFjXXblCFXa-112-112.png',
    tag: '北京科技园车证审批',
  },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png',
    tag: '魔点访客提前预约审批',
  },
] as const
