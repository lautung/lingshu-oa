import type { EntityId } from '@/types/domain'
import type { DesignConditionField } from './process-design'

/** 模拟可选申请人（后端按操作者数据范围过滤后的启用用户）。 */
export interface SimulationApplicant {
  id: EntityId
  username: string
  name: string
  deptId?: EntityId
  deptName?: string
}

/** 模拟预计审批人：范围外只回 visible=false，不携带身份信息。 */
export interface SimulationApprover {
  visible: boolean
  id?: EntityId
  username?: string
  name?: string
}

export interface SimulationBranch {
  branchId: string
  branchName: string
  matched: boolean
  defaultBranch: boolean
  evaluated: boolean
}

export interface SimulationStep {
  nodeId: string
  nodeType: string
  nodeName: string
  approverSourceType?: string
  approvalMode?: string
  candidate?: boolean
  /** 是否因组织缺员启用了备用审批人（#601）。 */
  backupApproverUsed?: boolean
  /** 启用备用审批人的原因（主审批人组织缺员原因）。 */
  backupReason?: string
  approvers?: readonly SimulationApprover[]
  consecutiveSameApprover?: boolean
  consecutiveWithNodeId?: string
  consecutiveWithNodeName?: string
  parallelNodeId?: string
  parallelNodeName?: string
  parallelPathId?: string
  parallelPathName?: string
  sameApproverAcrossPaths?: boolean
  parallelWithNodeId?: string
  parallelWithNodeName?: string
  selectedBranchId?: string
  selectedBranchName?: string
  defaultBranchSelected?: boolean
  branches?: readonly SimulationBranch[]
  error?: string
}

export interface SimulationField {
  field: string
  label: string
  type: string
  value: unknown
}

export interface SimulationResult {
  id?: EntityId
  templateVersionId?: EntityId
  templateId?: EntityId
  contentFingerprint: string
  success: boolean
  error?: string
  errorNodeId?: string
  errorNodeName?: string
  errorPhase?: string
  applicantId?: EntityId
  applicantName?: string
  applicantDeptId?: EntityId
  applicantDeptName?: string
  fields: readonly SimulationField[]
  steps: readonly SimulationStep[]
  warnings: readonly string[]
}

/** 申请人与申请部门由服务端按选定申请人从组织数据推导，不接受手填覆盖。 */
export const SIMULATION_DERIVED_FIELDS = new Set(['applicantId', 'applicantDeptId'])

function parseError(): Error {
  return new Error('模拟读取结果不完整，请重试')
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

function optionalText(value: unknown): string | undefined {
  const text = textOf(value)
  return text === '' ? undefined : text
}

function idOf(value: unknown): EntityId | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') return value.trim()
  return undefined
}

function booleanOf(value: unknown): boolean {
  return value === true
}

export function parseSimulationApplicants(value: unknown): SimulationApplicant[] {
  if (!Array.isArray(value)) throw parseError()
  return value.flatMap((item): SimulationApplicant[] => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) return []
    const row = item as Record<string, unknown>
    const id = idOf(row.id)
    if (id === undefined) return []
    const username = textOf(row.username)
    const name = textOf(row.name) || username || String(id)
    const deptId = idOf(row.deptId)
    const deptName = optionalText(row.deptName)
    return [
      {
        id,
        username,
        name,
        ...(deptId === undefined ? {} : { deptId }),
        ...(deptName === undefined ? {} : { deptName }),
      },
    ]
  })
}

function parseApprover(value: unknown): SimulationApprover | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const visible = booleanOf(row.visible)
  if (!visible) return { visible: false }
  const id = idOf(row.id)
  const username = optionalText(row.username)
  const name = optionalText(row.name)
  return {
    visible: true,
    ...(id === undefined ? {} : { id }),
    ...(username === undefined ? {} : { username }),
    ...(name === undefined ? {} : { name }),
  }
}

function parseBranch(value: unknown): SimulationBranch | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const branchId = textOf(row.branchId)
  if (!branchId) return null
  return {
    branchId,
    branchName: textOf(row.branchName) || branchId,
    matched: booleanOf(row.matched),
    defaultBranch: booleanOf(row.defaultBranch),
    evaluated: booleanOf(row.evaluated),
  }
}

function parseStep(value: unknown): SimulationStep | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const nodeId = textOf(row.nodeId)
  const nodeType = textOf(row.nodeType)
  if (!nodeId || !nodeType) return null
  const approvers = Array.isArray(row.approvers)
    ? row.approvers.map(parseApprover).filter((item): item is SimulationApprover => item !== null)
    : undefined
  const branches = Array.isArray(row.branches)
    ? row.branches.map(parseBranch).filter((item): item is SimulationBranch => item !== null)
    : undefined
  const error = optionalText(row.error)
  return {
    nodeId,
    nodeType,
    nodeName: textOf(row.nodeName) || nodeId,
    ...(optionalText(row.approverSourceType)
      ? { approverSourceType: optionalText(row.approverSourceType) }
      : {}),
    ...(optionalText(row.approvalMode) ? { approvalMode: optionalText(row.approvalMode) } : {}),
    ...(typeof row.candidate === 'boolean' ? { candidate: row.candidate } : {}),
    ...(typeof row.backupApproverUsed === 'boolean'
      ? { backupApproverUsed: row.backupApproverUsed }
      : {}),
    ...(optionalText(row.backupReason) ? { backupReason: optionalText(row.backupReason) } : {}),
    ...(approvers === undefined ? {} : { approvers }),
    ...(typeof row.consecutiveSameApprover === 'boolean'
      ? { consecutiveSameApprover: row.consecutiveSameApprover }
      : {}),
    ...(optionalText(row.consecutiveWithNodeId)
      ? { consecutiveWithNodeId: optionalText(row.consecutiveWithNodeId) }
      : {}),
    ...(optionalText(row.consecutiveWithNodeName)
      ? { consecutiveWithNodeName: optionalText(row.consecutiveWithNodeName) }
      : {}),
    ...(optionalText(row.parallelNodeId)
      ? { parallelNodeId: optionalText(row.parallelNodeId) }
      : {}),
    ...(optionalText(row.parallelNodeName)
      ? { parallelNodeName: optionalText(row.parallelNodeName) }
      : {}),
    ...(optionalText(row.parallelPathId)
      ? { parallelPathId: optionalText(row.parallelPathId) }
      : {}),
    ...(optionalText(row.parallelPathName)
      ? { parallelPathName: optionalText(row.parallelPathName) }
      : {}),
    ...(typeof row.sameApproverAcrossPaths === 'boolean'
      ? { sameApproverAcrossPaths: row.sameApproverAcrossPaths }
      : {}),
    ...(optionalText(row.parallelWithNodeId)
      ? { parallelWithNodeId: optionalText(row.parallelWithNodeId) }
      : {}),
    ...(optionalText(row.parallelWithNodeName)
      ? { parallelWithNodeName: optionalText(row.parallelWithNodeName) }
      : {}),
    ...(optionalText(row.selectedBranchId)
      ? { selectedBranchId: optionalText(row.selectedBranchId) }
      : {}),
    ...(optionalText(row.selectedBranchName)
      ? { selectedBranchName: optionalText(row.selectedBranchName) }
      : {}),
    ...(typeof row.defaultBranchSelected === 'boolean'
      ? { defaultBranchSelected: row.defaultBranchSelected }
      : {}),
    ...(branches === undefined ? {} : { branches }),
    ...(error === undefined ? {} : { error }),
  }
}

function parseField(value: unknown): SimulationField | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const field = textOf(row.field)
  if (!field) return null
  return {
    field,
    label: textOf(row.label) || field,
    type: textOf(row.type),
    value: row.value,
  }
}

/** 解析模拟运行响应（形状不完整时抛错，不静默展示错结果）。 */
export function parseSimulationResult(value: unknown): SimulationResult {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw parseError()
  const row = value as Record<string, unknown>
  if (typeof row.success !== 'boolean') throw parseError()
  const steps = Array.isArray(row.steps)
    ? row.steps.map(parseStep).filter((item): item is SimulationStep => item !== null)
    : []
  const fields = Array.isArray(row.fields)
    ? row.fields.map(parseField).filter((item): item is SimulationField => item !== null)
    : []
  const warnings = Array.isArray(row.warnings)
    ? row.warnings.filter((item): item is string => typeof item === 'string')
    : []
  const result: SimulationResult = {
    contentFingerprint: textOf(row.contentFingerprint),
    success: row.success,
    fields,
    steps,
    warnings,
  }
  const optional: Array<[keyof SimulationResult, string | undefined]> = [
    ['error', optionalText(row.error)],
    ['errorNodeId', optionalText(row.errorNodeId)],
    ['errorNodeName', optionalText(row.errorNodeName)],
    ['errorPhase', optionalText(row.errorPhase)],
    ['applicantName', optionalText(row.applicantName)],
    ['applicantDeptName', optionalText(row.applicantDeptName)],
  ]
  for (const [key, text] of optional) {
    if (text !== undefined) (result as unknown as Record<string, unknown>)[key] = text
  }
  const ids: Array<[keyof SimulationResult, EntityId | undefined]> = [
    ['id', idOf(row.id)],
    ['templateVersionId', idOf(row.templateVersionId)],
    ['templateId', idOf(row.templateId)],
    ['applicantId', idOf(row.applicantId)],
    ['applicantDeptId', idOf(row.applicantDeptId)],
  ]
  for (const [key, id] of ids) {
    if (id !== undefined) (result as unknown as Record<string, unknown>)[key] = id
  }
  return result
}

/** 需要手填的条件字段：过滤掉由选定申请人推导的申请人与申请部门。 */
export function simulationInputFields(
  fields: readonly DesignConditionField[],
): DesignConditionField[] {
  return fields.filter((field) => !SIMULATION_DERIVED_FIELDS.has(field.field))
}

function multiOptionValues(raw: unknown, label: string): string[] {
  if (Array.isArray(raw)) {
    const values: string[] = []
    for (const item of raw) {
      if (typeof item !== 'string') throw new Error(`多选字段[${label}]输入格式无效`)
      const value = item.trim()
      if (value) values.push(value)
    }
    return values
  }
  const text = typeof raw === 'string' ? raw.trim() : ''
  if (!text) return []
  if (text.startsWith('[')) {
    let parsed: unknown
    try {
      parsed = JSON.parse(text)
    } catch {
      throw new Error(`多选字段[${label}]输入格式无效`)
    }
    if (!Array.isArray(parsed) || parsed.some((item) => typeof item !== 'string')) {
      throw new Error(`多选字段[${label}]输入格式无效`)
    }
    return parsed
      .map((item) => (item as string).trim())
      .filter((value): value is string => value.length > 0)
  }
  return text
    .split(/[,，;；\s]+/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0)
}

/** 把表单里的输入装配成按字段标识索引的测试数据；空输入不入参（可选字段为空）。 */
export function buildSimulationTestData(
  fields: readonly DesignConditionField[],
  values: Record<string, string | readonly string[] | undefined>,
): Record<string, unknown> {
  const data: Record<string, unknown> = {}
  for (const field of simulationInputFields(fields)) {
    const raw = values[field.field]
    if (field.type === 'MULTI_OPTION') {
      const list = multiOptionValues(raw, field.label)
      if (list.length) data[field.field] = list
      continue
    }
    const text = typeof raw === 'string' ? raw.trim() : ''
    if (text === '') continue
    data[field.field] = text
  }
  return data
}

export function simulationFieldHint(field: DesignConditionField): string {
  if (field.type === 'MULTI_OPTION') {
    if (field.options?.length) return '可多选；留空表示无值'
    return '多个值填 JSON 字符串数组（如 ["A","B"]）或逗号分隔；留空表示无值'
  }
  if (field.type === 'BOOLEAN') return '填 true 或 false；留空表示无值'
  if (field.type === 'DATE') return 'yyyy-MM-dd；留空表示无值'
  if (field.type === 'OPTION' && field.options?.length) {
    return `可选值：${field.options.map((option) => option.value).join('、')}；留空表示无值`
  }
  return '留空表示可选字段为空'
}

export function applicantLabel(applicant: SimulationApplicant): string {
  const name = applicant.name || applicant.username || String(applicant.id)
  const extra = applicant.deptName ? ` · ${applicant.deptName}` : ''
  const username =
    applicant.username && applicant.username !== name ? `（${applicant.username}）` : ''
  return `${name}${username}${extra}`
}

export function approverDisplay(approver: SimulationApprover): string {
  if (!approver.visible) return '无权限查看'
  return approver.name || approver.username || (approver.id != null ? `#${approver.id}` : '未知')
}

export function stepApproverText(step: SimulationStep): string {
  const approvers = step.approvers ?? []
  if (!approvers.length) return '（无）'
  return approvers.map(approverDisplay).join('、')
}

/** 模拟审批节点的备用审批人启用说明；未启用时返回空串（#601）。 */
export function stepBackupApproverText(step: SimulationStep): string {
  if (!step.backupApproverUsed) return ''
  return step.backupReason ? `已启用备用审批人（原因：${step.backupReason}）` : '已启用备用审批人'
}

/** 模拟审批节点的审批方式后缀：会签优先，其次或签候选。 */
export function stepApprovalModeText(step: SimulationStep): string {
  if (step.approvalMode === 'COUNTERSIGN') return '（会签）'
  if (step.candidate) return '（或签）'
  return ''
}

export function stepBranchText(step: SimulationStep): string {
  if (step.defaultBranchSelected) {
    return `默认分支（${step.selectedBranchName || step.selectedBranchId || ''}）`
  }
  return step.selectedBranchName || step.selectedBranchId || '（未选择）'
}

export function simulationPhaseLabel(phase: string | undefined): string {
  if (phase === 'START') return '发起时阻止'
  if (phase === 'MIDWAY') return '中途处理阻止'
  return ''
}

/** 模拟节点类型中文标签：条件分支 / 并行节点 / 审批节点。 */
export function stepNodeTypeLabel(nodeType: string): string {
  if (nodeType === 'CONDITION') return '条件分支'
  if (nodeType === 'PARALLEL') return '并行节点'
  return '审批节点'
}

/** 并行路径展示文案（并行节点 / 路径）；非并行路径内节点返回空串。 */
export function stepParallelPathText(step: SimulationStep): string {
  const path = step.parallelPathName || step.parallelPathId || ''
  if (!path) return ''
  const parallel = step.parallelNodeName || step.parallelNodeId || ''
  return parallel ? `${parallel} / ${path}` : path
}

export function simulationResultStatus(result: SimulationResult): string {
  return result.success ? '模拟成功' : '模拟失败'
}
