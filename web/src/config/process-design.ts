import type { EntityId } from '@/types/domain'

/** 可视化流程设计定义版本（与 server ProcessDesignDefinition.SUPPORTED_VERSION 对齐）。 */
export const DESIGN_DEFINITION_VERSION = 1 as const

export const DESIGN_APPROVER_SOURCE_OPTIONS = [
  { value: 'USER', label: '指定人员' },
  { value: 'DEPT_LEADER', label: '部门负责人' },
  { value: 'OLD_DEPT_LEADER', label: '原部门负责人' },
  { value: 'NEW_DEPT_LEADER', label: '目标部门负责人' },
  { value: 'ROLE', label: '角色' },
  { value: 'POST', label: '岗位' },
] as const

export const DESIGN_SELF_APPROVAL_OPTIONS = [
  { value: 'DENY', label: '禁止自审' },
  { value: 'ALLOW', label: '允许自审' },
  { value: 'TRANSFER', label: '转交指定人员' },
] as const

export type DesignSelfApprovalMode = (typeof DESIGN_SELF_APPROVAL_OPTIONS)[number]['value']

/** 节点审批方式（#599）：或签沿用既有语义，会签全员分别表态、全部同意才继续。 */
export const DESIGN_APPROVAL_MODE_OPTIONS = [
  { value: 'OR', label: '或签' },
  { value: 'COUNTERSIGN', label: '会签' },
] as const

export type DesignApprovalMode = (typeof DESIGN_APPROVAL_MODE_OPTIONS)[number]['value']

/** 节点办理时限（#603）：默认不限时，可选 12/24/48 小时或自定义自然小时数。 */
export const DESIGN_TIME_LIMIT_PRESETS = [12, 24, 48] as const
export const DESIGN_TIME_LIMIT_MAX_HOURS = 8760

/** 节点自审策略（#575，ADR 0092）：默认禁止自审；TRANSFER 需选择转交人。 */
export interface DesignNodeSelfApproval {
  mode: DesignSelfApprovalMode
  transferUser: EntityId | ''
}

export const DESIGN_NUMERIC_CONDITION_OPERATORS = [
  { value: 'GT', label: '大于' },
  { value: 'GTE', label: '大于等于' },
  { value: 'EQ', label: '等于' },
  { value: 'NE', label: '不等于' },
  { value: 'LT', label: '小于' },
  { value: 'LTE', label: '小于等于' },
  { value: 'BETWEEN', label: '区间' },
] as const

export const DESIGN_MEMBERSHIP_CONDITION_OPERATORS = [
  { value: 'IN', label: '属于' },
  { value: 'NOT_IN', label: '不属于' },
] as const

export const DESIGN_CONDITION_OPERATORS = [
  ...DESIGN_NUMERIC_CONDITION_OPERATORS,
  ...DESIGN_MEMBERSHIP_CONDITION_OPERATORS,
  { value: 'ONE_OF', label: '属于其中之一' },
  { value: 'CONTAINS_ANY', label: '包含任一' },
  { value: 'CONTAINS_ALL', label: '包含全部' },
  { value: 'IS_TRUE', label: '是' },
  { value: 'IS_FALSE', label: '否' },
  { value: 'BEFORE', label: '早于' },
  { value: 'AFTER', label: '晚于' },
  { value: 'CONTAINS', label: '包含' },
  { value: 'IS_EMPTY', label: '为空' },
] as const

export type DesignConditionOperatorValue = (typeof DESIGN_CONDITION_OPERATORS)[number]['value']

export type DesignConditionOperator = DesignConditionOperatorValue | ''

export const DESIGN_CONDITION_FIELD_TYPES = [
  { value: 'AMOUNT', label: '金额' },
  { value: 'NUMBER', label: '数字' },
  { value: 'USER', label: '人员' },
  { value: 'DEPT', label: '部门' },
  { value: 'TEXT', label: '文本' },
  { value: 'BOOLEAN', label: '布尔' },
  { value: 'DATE', label: '日期' },
  { value: 'OPTION', label: '单选' },
  { value: 'MULTI_OPTION', label: '多选' },
] as const

export type DesignConditionFieldType =
  | (typeof DESIGN_CONDITION_FIELD_TYPES)[number]['value']
  | 'USER'
  | 'DEPT'
  | 'TEXT'
  | 'BOOLEAN'
  | 'DATE'
  | 'OPTION'
  | 'MULTI_OPTION'

const CONDITION_OPERATOR_VALUES_BY_TYPE: Record<
  DesignConditionFieldType,
  readonly DesignConditionOperatorValue[]
> = {
  AMOUNT: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
  NUMBER: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
  OPTION: ['EQ', 'NE', 'ONE_OF'],
  MULTI_OPTION: ['CONTAINS_ANY', 'CONTAINS_ALL'],
  BOOLEAN: ['IS_TRUE', 'IS_FALSE'],
  DATE: ['BEFORE', 'AFTER', 'BETWEEN'],
  DEPT: ['IN', 'NOT_IN'],
  USER: ['IN', 'NOT_IN'],
  TEXT: ['EQ', 'CONTAINS', 'IS_EMPTY'],
}

/** 按字段类型返回可用比较方式（与服务端 ConditionFieldType.supportedOperators 同口径）。 */
export function conditionOperatorsForType(
  type: DesignConditionFieldType,
): readonly DesignConditionOperator[] {
  return [...CONDITION_OPERATOR_VALUES_BY_TYPE[type]]
}

/** 条件字段可选的比较方式选项：按目录项声明的 operators 过滤；无字段时给全量选项。 */
export function conditionOperatorOptions(
  field: DesignConditionField | undefined,
): readonly (typeof DESIGN_CONDITION_OPERATORS)[number][] {
  if (!field) return [...DESIGN_CONDITION_OPERATORS]
  return DESIGN_CONDITION_OPERATORS.filter((option) => field.operators.includes(option.value))
}

/** 单选/多选控件的候选项：显示标签 + 稳定取值。 */
export interface DesignConditionOption {
  label: string
  value: string
}

/** 条件字段目录项（#576/#578，ADR 0092/0094）：稳定标识绑定，业务名称展示。 */
export interface DesignConditionField {
  field: string
  label: string
  type: DesignConditionFieldType
  operators: readonly DesignConditionOperator[]
  options?: readonly DesignConditionOption[]
}

export type DesignApproverSource = (typeof DESIGN_APPROVER_SOURCE_OPTIONS)[number]['value'] | ''

/** 节点审批人配置：sourceType 为空表示未配置（允许保存，发布清单标阻断）。 */
export interface DesignNodeApprover {
  sourceType: DesignApproverSource
  targetId: EntityId | ''
}

export interface DesignCondition {
  field: string
  operator: DesignConditionOperator
  value: string
  valueTo: string
}

export interface DesignConditionGroup {
  conditions: DesignCondition[]
}

export interface ApprovalNode {
  id: string
  type: 'APPROVAL'
  name: string
  approver: DesignNodeApprover
  /** 备用审批人（#601）：默认不配置；仅组织缺员时启用，规则随发布冻结。 */
  backupApprover?: DesignNodeApprover
  selfApproval: DesignNodeSelfApproval
  /** 节点审批方式：缺省/OR 为或签；只有会签显式存储（与服务端 JSON 兼容）。 */
  approvalMode?: DesignApprovalMode
  /** 节点办理时限（自然小时，#603）：缺省表示不限时。 */
  timeLimitHours?: number
  position: { x: number; y: number }
}

/** 节点办理时限取值唯一校验（#603）：1..MAX 的自然小时整数，其余视为无效。 */
export function isValidDesignTimeLimit(hours: unknown): hours is number {
  return (
    typeof hours === 'number' &&
    Number.isInteger(hours) &&
    hours >= 1 &&
    hours <= DESIGN_TIME_LIMIT_MAX_HOURS
  )
}

/** 自定义办理时限输入（#603）：只接受 1..MAX 的纯数字小时，其余返回 null 不落库。 */
export function parseDesignTimeLimitInput(
  value: string | number | null | undefined,
): number | null {
  const text = String(value ?? '').trim()
  if (!/^\d+$/.test(text)) return null
  const hours = Number(text)
  return isValidDesignTimeLimit(hours) ? hours : null
}

/** 节点办理时限（未配置时为 null 表示不限时）。 */
export function designTimeLimitOf(node: Pick<ApprovalNode, 'timeLimitHours'>): number | null {
  const hours = node.timeLimitHours
  return isValidDesignTimeLimit(hours) ? hours : null
}

/** 节点办理时限中文标签。 */
export function timeLimitLabel(hours: number | null | undefined): string {
  return hours == null ? '不限时' : `${hours} 小时`
}

/** 节点审批方式（缺省视为或签）。 */
export function designApprovalModeOf(node: Pick<ApprovalNode, 'approvalMode'>): DesignApprovalMode {
  return node.approvalMode === 'COUNTERSIGN' ? 'COUNTERSIGN' : 'OR'
}

/** 节点审批方式中文标签。 */
export function approvalModeLabel(mode: DesignApprovalMode | undefined): string {
  return mode === 'COUNTERSIGN' ? '会签' : '或签'
}

export interface ConditionBranch {
  id: string
  name: string
  groups: DesignConditionGroup[]
  nodes: DesignNode[]
}

export interface ConditionDefaultBranch {
  id: string
  name: string
  nodes: DesignNode[]
}

export interface ConditionNode {
  id: string
  type: 'CONDITION'
  name: string
  branches: ConditionBranch[]
  defaultBranch: ConditionDefaultBranch | null
  position: { x: number; y: number }
}

/** 并行路径（#600）：同时启动的一条审批路径，路径内支持顺序、条件、或签与会签。 */
export interface ParallelPath {
  id: string
  name: string
  nodes: DesignNode[]
}

/**
 * 并行节点（#600）：多条路径同时启动，全部通过后自动汇合，汇合后可继续编排公共节点。
 * 只能位于流程顶层，不支持并行嵌套。
 */
export interface ParallelNode {
  id: string
  type: 'PARALLEL'
  name: string
  paths: ParallelPath[]
  position: { x: number; y: number }
}

export type DesignNode = ApprovalNode | ConditionNode | ParallelNode

/** 审批节点审批人展示文案的选项源（画布、属性面板与嵌套分支共用）。 */
export interface DesignApproverLabelOptions {
  roles?: readonly { id: EntityId; name: string }[]
  posts?: readonly { id: EntityId; name: string }[]
  users?: readonly { id: EntityId; name: string }[]
}

/** 审批节点审批人来源与目标的展示文案（三处设计组件唯一投影）。 */
export function designApproverLabel(
  node: Pick<ApprovalNode, 'approver'>,
  options: DesignApproverLabelOptions = {},
): string {
  const { sourceType, targetId } = node.approver
  if (!sourceType) return '未配置审批人'
  if (sourceType === 'DEPT_LEADER') return '部门负责人'
  if (sourceType === 'OLD_DEPT_LEADER') return '原部门负责人'
  if (sourceType === 'NEW_DEPT_LEADER') return '目标部门负责人'
  const candidates =
    sourceType === 'ROLE'
      ? (options.roles ?? [])
      : sourceType === 'POST'
        ? (options.posts ?? [])
        : (options.users ?? [])
  const target = candidates.find((option) => String(option.id) === String(targetId))
  const name = target?.name || (targetId === '' ? '未选择目标' : String(targetId))
  const label = sourceType === 'ROLE' ? '角色' : sourceType === 'POST' ? '岗位' : '指定人员'
  return `${label}：${name}`
}

/** 保留旧名供既有调用方使用（审批节点）。 */
export type DesignNodeApproval = ApprovalNode

/** 节点备用审批人配置：未配置时返回空审批人。 */
export function designBackupApproverOf(
  node: Pick<ApprovalNode, 'backupApprover'>,
): DesignNodeApprover {
  return node.backupApprover ?? { sourceType: '', targetId: '' }
}

/** 备用审批人展示文案（未配置时明确提示）。 */
export function designBackupApproverLabel(
  node: Pick<ApprovalNode, 'backupApprover'>,
  options: DesignApproverLabelOptions = {},
): string {
  const backup = designBackupApproverOf(node)
  if (!backup.sourceType) return '未配置备用审批人'
  return designApproverLabel({ approver: backup }, options)
}

/**
 * 可视化设计定义（#572/#576）：结构化 JSON 是可视化版本唯一编辑依据，不需要手写表达式。
 * version=1 同时承载线性审批节点与条件分支节点（含默认分支），向后兼容 #572。
 */
export interface DesignDefinition {
  version: typeof DESIGN_DEFINITION_VERSION
  nodes: DesignNode[]
}

export interface DesignIssue {
  level: 'blocking' | 'warning' | 'info'
  message: string
  nodeId?: string
  branchId?: string
}

export interface DesignSummary {
  nodeCount: number
  branchCount: number
  longestPath: number
}

const DESIGN_ERROR = '流程设计内容损坏或不兼容，请重试读取或返回'
const NODE_ID_PATTERN = /^[A-Za-z][A-Za-z0-9_-]{0,63}$/
const DECIMAL_PATTERN = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$/
const ID_LIST_PATTERN = /^[1-9]\d*(?:[\s,，;；]+[1-9]\d*)*$/

export const MAX_CONDITION_DEPTH = 3

const FORBIDDEN_ROOT_FIELDS = ['edges', 'links', 'connections'] as const
const FORBIDDEN_CONNECTION_FIELDS = [
  'edges',
  'links',
  'connections',
  'next',
  'nextId',
  'nextNodeId',
  'goto',
  'jumpTo',
  'from',
  'to',
] as const

export function blankDesign(): DesignDefinition {
  return { version: DESIGN_DEFINITION_VERSION, nodes: [] }
}

export function isApprovalNode(node: DesignNode): node is ApprovalNode {
  return node.type === 'APPROVAL'
}

export function isConditionNode(node: DesignNode): node is ConditionNode {
  return node.type === 'CONDITION'
}

export function isParallelNode(node: DesignNode): node is ParallelNode {
  return node.type === 'PARALLEL'
}

function cloneNodes(nodes: DesignNode[]): DesignNode[] {
  return nodes.map((node) => {
    if (isApprovalNode(node)) {
      return {
        id: node.id,
        type: 'APPROVAL',
        name: node.name,
        approver: { ...node.approver },
        ...(node.backupApprover ? { backupApprover: { ...node.backupApprover } } : {}),
        selfApproval: { ...node.selfApproval },
        ...(node.approvalMode ? { approvalMode: node.approvalMode } : {}),
        ...(node.timeLimitHours != null ? { timeLimitHours: node.timeLimitHours } : {}),
        position: { ...node.position },
      }
    }
    if (isParallelNode(node)) {
      return {
        id: node.id,
        type: 'PARALLEL',
        name: node.name,
        paths: node.paths.map((path) => ({
          id: path.id,
          name: path.name,
          nodes: cloneNodes(path.nodes),
        })),
        position: { ...node.position },
      }
    }
    return {
      id: node.id,
      type: 'CONDITION',
      name: node.name,
      branches: node.branches.map((branch) => ({
        id: branch.id,
        name: branch.name,
        groups: branch.groups.map((group) => ({
          conditions: group.conditions.map((condition) => ({ ...condition })),
        })),
        nodes: cloneNodes(branch.nodes),
      })),
      defaultBranch: node.defaultBranch
        ? {
            id: node.defaultBranch.id,
            name: node.defaultBranch.name,
            nodes: cloneNodes(node.defaultBranch.nodes),
          }
        : null,
      position: { ...node.position },
    }
  })
}

export function cloneDesign(design: DesignDefinition): DesignDefinition {
  return { version: DESIGN_DEFINITION_VERSION, nodes: cloneNodes(design.nodes) }
}

function isApproverSource(value: unknown): value is DesignApproverSource {
  return (
    value === '' ||
    value === 'USER' ||
    value === 'DEPT_LEADER' ||
    value === 'OLD_DEPT_LEADER' ||
    value === 'NEW_DEPT_LEADER' ||
    value === 'ROLE' ||
    value === 'POST'
  )
}

function targetSource(sourceType: DesignApproverSource): boolean {
  return sourceType === 'USER' || sourceType === 'ROLE' || sourceType === 'POST'
}

function defaultSelfApproval(): DesignNodeSelfApproval {
  return { mode: 'DENY', transferUser: '' }
}

function parseSelfApproval(value: unknown): DesignNodeSelfApproval {
  if (value == null) return defaultSelfApproval()
  if (typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const rawMode = record.mode ?? 'DENY'
  if (rawMode !== 'DENY' && rawMode !== 'ALLOW' && rawMode !== 'TRANSFER')
    throw new Error(DESIGN_ERROR)
  return {
    mode: rawMode,
    transferUser: rawMode === 'TRANSFER' ? parseTargetId(record.transferUser) : '',
  }
}

function parseApprovalMode(value: unknown): DesignApprovalMode | undefined {
  if (value == null) return undefined
  if (value === 'COUNTERSIGN') return 'COUNTERSIGN'
  if (value === 'OR') return undefined
  throw new Error(DESIGN_ERROR)
}

function parseTargetId(value: unknown): EntityId | '' {
  if (value == null || value === '') return ''
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) return value.trim()
  throw new Error(DESIGN_ERROR)
}

function parseOptionalBackupApprover(value: unknown): DesignNodeApprover | undefined {
  if (value == null) return undefined
  if (typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const raw = value as Record<string, unknown>
  const sourceType = raw.sourceType ?? ''
  if (!isApproverSource(sourceType)) throw new Error(DESIGN_ERROR)
  if (!sourceType) return undefined
  return {
    sourceType,
    targetId: targetSource(sourceType) ? parseTargetId(raw.targetId) : '',
  }
}

function parseApprovalNode(
  record: Record<string, unknown>,
  id: string,
  base: { position: { x: number; y: number }; name: string },
): ApprovalNode {
  let approver: DesignNodeApprover = { sourceType: '', targetId: '' }
  if (record.approver != null) {
    if (typeof record.approver !== 'object' || Array.isArray(record.approver))
      throw new Error(DESIGN_ERROR)
    const raw = record.approver as Record<string, unknown>
    const sourceType = raw.sourceType ?? ''
    if (!isApproverSource(sourceType)) throw new Error(DESIGN_ERROR)
    approver = {
      sourceType,
      targetId: targetSource(sourceType) ? parseTargetId(raw.targetId) : '',
    }
  }
  const backupApprover = parseOptionalBackupApprover(record.backupApprover)
  const selfApproval = parseSelfApproval(record.selfApproval)
  const approvalMode = parseApprovalMode(record.approvalMode)
  const timeLimitHours = parseTimeLimitHours(record.timeLimitHours)
  return {
    id,
    type: 'APPROVAL',
    name: base.name,
    approver,
    ...(backupApprover ? { backupApprover } : {}),
    selfApproval,
    ...(approvalMode ? { approvalMode } : {}),
    ...(timeLimitHours != null ? { timeLimitHours } : {}),
    position: base.position,
  }
}

function parseTimeLimitHours(value: unknown): number | undefined {
  if (value == null) return undefined
  const parsed =
    typeof value === 'number' && Number.isInteger(value)
      ? value
      : typeof value === 'string' && /^\d+$/.test(value.trim())
        ? Number(value.trim())
        : null
  if (!isValidDesignTimeLimit(parsed)) throw new Error(DESIGN_ERROR)
  return parsed
}

function parseConditionText(value: unknown): string {
  if (value == null) return ''
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  throw new Error(DESIGN_ERROR)
}

function parseCondition(value: unknown): DesignCondition {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const field = record.field ?? ''
  const operator = record.operator ?? ''
  if (typeof field !== 'string' || typeof operator !== 'string') throw new Error(DESIGN_ERROR)
  const known = DESIGN_CONDITION_OPERATORS.some((item) => item.value === operator)
  if (operator !== '' && !known) throw new Error(DESIGN_ERROR)
  return {
    field,
    operator: operator as DesignConditionOperator,
    value: parseConditionText(record.value),
    valueTo: parseConditionText(record.valueTo),
  }
}

function parseNode(
  value: unknown,
  seenIds: Set<string>,
  depth: number,
  allowParallel = true,
): DesignNode {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const rawId = record.id
  if (typeof rawId !== 'string' || !rawId.trim() || !NODE_ID_PATTERN.test(rawId.trim()))
    throw new Error(DESIGN_ERROR)
  const id = rawId.trim()
  if (seenIds.has(id)) throw new Error(DESIGN_ERROR)
  seenIds.add(id)
  if (typeof record.name !== 'string' || !record.name.trim()) throw new Error(DESIGN_ERROR)
  for (const forbidden of FORBIDDEN_CONNECTION_FIELDS) {
    if (record[forbidden] != null) throw new Error(DESIGN_ERROR)
  }
  let position = { x: 0, y: 0 }
  if (record.position != null) {
    if (typeof record.position !== 'object' || Array.isArray(record.position))
      throw new Error(DESIGN_ERROR)
    const raw = record.position as Record<string, unknown>
    if (typeof raw.x !== 'number' || !Number.isFinite(raw.x)) throw new Error(DESIGN_ERROR)
    if (typeof raw.y !== 'number' || !Number.isFinite(raw.y)) throw new Error(DESIGN_ERROR)
    position = { x: raw.x, y: raw.y }
  }
  if (record.type === 'APPROVAL') {
    return parseApprovalNode(record, id, { position, name: record.name })
  }
  if (record.type === 'PARALLEL') {
    if (!allowParallel) throw new Error(DESIGN_ERROR)
    return parseParallelNode(record, id, position, seenIds)
  }
  if (record.type !== 'CONDITION') throw new Error(DESIGN_ERROR)
  if (depth > MAX_CONDITION_DEPTH) throw new Error(DESIGN_ERROR)
  const branches: ConditionBranch[] = []
  const usedBranchIds = new Set<string>()
  const rawBranches = record.branches
  if (rawBranches != null) {
    if (!Array.isArray(rawBranches)) throw new Error(DESIGN_ERROR)
    for (const rawBranch of rawBranches) {
      branches.push(parseBranch(rawBranch, seenIds, usedBranchIds, depth))
    }
  }
  let defaultBranch: ConditionDefaultBranch | null = null
  if (record.defaultBranch != null) {
    if (typeof record.defaultBranch !== 'object' || Array.isArray(record.defaultBranch))
      throw new Error(DESIGN_ERROR)
    const rawDefault = record.defaultBranch as Record<string, unknown>
    const defaultId = rawDefault.id
    if (
      typeof defaultId !== 'string' ||
      !defaultId.trim() ||
      !NODE_ID_PATTERN.test(defaultId.trim()) ||
      usedBranchIds.has(defaultId.trim())
    )
      throw new Error(DESIGN_ERROR)
    usedBranchIds.add(defaultId.trim())
    const defaultName = rawDefault.name == null ? '' : rawDefault.name
    if (typeof defaultName !== 'string') throw new Error(DESIGN_ERROR)
    defaultBranch = {
      id: defaultId.trim(),
      name: defaultName,
      nodes: parseChildNodes(rawDefault.nodes, seenIds, depth + 1, false),
    }
  }
  return { id, type: 'CONDITION', name: record.name, branches, defaultBranch, position }
}

function parseParallelNode(
  record: Record<string, unknown>,
  id: string,
  position: { x: number; y: number },
  seenIds: Set<string>,
): ParallelNode {
  const paths: ParallelPath[] = []
  const usedPathIds = new Set<string>()
  const rawPaths = record.paths
  if (rawPaths != null) {
    if (!Array.isArray(rawPaths)) throw new Error(DESIGN_ERROR)
    for (const rawPath of rawPaths) {
      if (!rawPath || typeof rawPath !== 'object' || Array.isArray(rawPath))
        throw new Error(DESIGN_ERROR)
      const pathRecord = rawPath as Record<string, unknown>
      const rawPathId = pathRecord.id
      if (
        typeof rawPathId !== 'string' ||
        !rawPathId.trim() ||
        !NODE_ID_PATTERN.test(rawPathId.trim()) ||
        usedPathIds.has(rawPathId.trim())
      )
        throw new Error(DESIGN_ERROR)
      const pathId = rawPathId.trim()
      usedPathIds.add(pathId)
      const pathName = pathRecord.name == null ? '' : pathRecord.name
      if (typeof pathName !== 'string') throw new Error(DESIGN_ERROR)
      paths.push({
        id: pathId,
        name: pathName,
        nodes: parseChildNodes(pathRecord.nodes, seenIds, 1, false),
      })
    }
  }
  return {
    id,
    type: 'PARALLEL',
    name: record.name as string,
    paths,
    position,
  }
}

function parseBranch(
  value: unknown,
  seenIds: Set<string>,
  usedBranchIds: Set<string>,
  depth: number,
): ConditionBranch {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const rawId = record.id
  if (typeof rawId !== 'string' || !rawId.trim() || !NODE_ID_PATTERN.test(rawId.trim()))
    throw new Error(DESIGN_ERROR)
  const id = rawId.trim()
  if (usedBranchIds.has(id)) throw new Error(DESIGN_ERROR)
  usedBranchIds.add(id)
  const name = record.name == null ? '' : record.name
  if (typeof name !== 'string') throw new Error(DESIGN_ERROR)
  const groups: DesignConditionGroup[] = []
  if (record.groups != null) {
    if (!Array.isArray(record.groups)) throw new Error(DESIGN_ERROR)
    for (const rawGroup of record.groups) {
      if (!rawGroup || typeof rawGroup !== 'object' || Array.isArray(rawGroup))
        throw new Error(DESIGN_ERROR)
      const groupRecord = rawGroup as Record<string, unknown>
      const rawConditions = groupRecord.conditions
      if (rawConditions != null && !Array.isArray(rawConditions)) throw new Error(DESIGN_ERROR)
      groups.push({
        conditions: Array.isArray(rawConditions) ? rawConditions.map(parseCondition) : [],
      })
    }
  }
  return {
    id,
    name,
    groups,
    nodes: parseChildNodes(record.nodes, seenIds, depth + 1, false),
  }
}

function parseChildNodes(
  value: unknown,
  seenIds: Set<string>,
  depth: number,
  allowParallel: boolean,
): DesignNode[] {
  if (value == null) return []
  if (!Array.isArray(value)) throw new Error(DESIGN_ERROR)
  return value.map((child) => parseNode(child, seenIds, depth, allowParallel))
}

/** 读取设计定义：损坏、版本不兼容或形状不齐一律明确失败，不静默降级为空白。 */
export function parseDesignDefinitionText(text: string): DesignDefinition {
  let parsed: unknown
  try {
    parsed = text ? JSON.parse(text) : null
  } catch {
    throw new Error(DESIGN_ERROR)
  }
  return parseDesignDefinition(parsed)
}

export function parseDesignDefinition(value: unknown): DesignDefinition {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const root = value as Record<string, unknown>
  if (root.version !== DESIGN_DEFINITION_VERSION) throw new Error(DESIGN_ERROR)
  if (!Array.isArray(root.nodes)) throw new Error(DESIGN_ERROR)
  for (const forbidden of FORBIDDEN_ROOT_FIELDS) {
    if (root[forbidden] != null) throw new Error(DESIGN_ERROR)
  }
  const seenIds = new Set<string>()
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: root.nodes.map((node) => parseNode(node, seenIds, 1)),
  }
}

function serializeApprover(approver: DesignNodeApprover) {
  if (!approver.sourceType) return { sourceType: '' }
  if (!targetSource(approver.sourceType)) return { sourceType: approver.sourceType }
  return { sourceType: approver.sourceType, targetId: approver.targetId }
}

function serializeSelfApproval(selfApproval: DesignNodeSelfApproval) {
  if (selfApproval.mode === 'DENY' && selfApproval.transferUser === '') return null
  if (selfApproval.mode === 'TRANSFER' && selfApproval.transferUser !== '') {
    return { mode: selfApproval.mode, transferUser: selfApproval.transferUser }
  }
  return { mode: selfApproval.mode }
}

function serializeNodes(nodes: DesignNode[]): unknown[] {
  return nodes.map((node) => {
    if (isApprovalNode(node)) {
      const selfApproval = serializeSelfApproval(node.selfApproval)
      return {
        id: node.id,
        type: node.type,
        name: node.name,
        approver: serializeApprover(node.approver),
        ...(node.backupApprover?.sourceType
          ? { backupApprover: serializeApprover(node.backupApprover) }
          : {}),
        ...(selfApproval ? { selfApproval } : {}),
        ...(node.approvalMode === 'COUNTERSIGN' ? { approvalMode: node.approvalMode } : {}),
        ...(node.timeLimitHours != null ? { timeLimitHours: node.timeLimitHours } : {}),
        position: { x: node.position.x, y: node.position.y },
      }
    }
    if (isParallelNode(node)) {
      return {
        id: node.id,
        type: 'PARALLEL',
        name: node.name,
        paths: node.paths.map((path) => ({
          id: path.id,
          name: path.name,
          nodes: serializeNodes(path.nodes),
        })),
        position: { x: node.position.x, y: node.position.y },
      }
    }
    return {
      id: node.id,
      type: node.type,
      name: node.name,
      branches: node.branches.map((branch) => ({
        id: branch.id,
        name: branch.name,
        groups: branch.groups.map((group) => ({
          conditions: group.conditions.map((condition) => ({
            field: condition.field,
            operator: condition.operator,
            value: condition.value,
            ...(condition.valueTo ? { valueTo: condition.valueTo } : {}),
          })),
        })),
        nodes: serializeNodes(branch.nodes),
      })),
      defaultBranch: node.defaultBranch
        ? {
            id: node.defaultBranch.id,
            name: node.defaultBranch.name,
            nodes: serializeNodes(node.defaultBranch.nodes),
          }
        : null,
      position: { x: node.position.x, y: node.position.y },
    }
  })
}

export function serializeDesignDefinition(design: DesignDefinition): string {
  return JSON.stringify({
    version: DESIGN_DEFINITION_VERSION,
    nodes: serializeNodes(design.nodes),
  })
}

function walkNodes(nodes: DesignNode[], visit: (node: DesignNode) => void): void {
  for (const node of nodes) {
    visit(node)
    if (isConditionNode(node)) {
      for (const branch of node.branches) walkNodes(branch.nodes, visit)
      if (node.defaultBranch) walkNodes(node.defaultBranch.nodes, visit)
    } else if (isParallelNode(node)) {
      for (const path of node.paths) walkNodes(path.nodes, visit)
    }
  }
}

export function allDesignNodes(design: DesignDefinition): DesignNode[] {
  const nodes: DesignNode[] = []
  walkNodes(design.nodes, (node) => nodes.push(node))
  return nodes
}

export function findDesignNode(design: DesignDefinition, nodeId: string): DesignNode | null {
  return allDesignNodes(design).find((node) => node.id === nodeId) ?? null
}

/** 条件节点所在嵌套层数（顶层为 1）；审批节点或未找到返回 0。 */
export function conditionNodeDepth(design: DesignDefinition, nodeId: string): number {
  let depth = 0
  const walk = (nodes: DesignNode[], enclosing: number): void => {
    for (const node of nodes) {
      if (isParallelNode(node)) {
        for (const path of node.paths) walk(path.nodes, enclosing)
        continue
      }
      if (!isConditionNode(node)) continue
      const currentDepth = enclosing + 1
      if (node.id === nodeId) depth = currentDepth
      for (const branch of node.branches) walk(branch.nodes, currentDepth)
      if (node.defaultBranch) walk(node.defaultBranch.nodes, currentDepth)
    }
  }
  walk(design.nodes, 0)
  return depth
}

function insertionConditionDepth(design: DesignDefinition, afterNodeId?: string): number {
  if (!afterNodeId) return 1
  let depth = 1
  let found = false
  const walk = (nodes: DesignNode[], enclosing: number): void => {
    for (const node of nodes) {
      if (found) return
      if (node.id === afterNodeId) {
        depth = enclosing + 1
        found = true
        return
      }
      if (isParallelNode(node)) {
        for (const path of node.paths) {
          walk(path.nodes, enclosing)
          if (found) return
        }
        continue
      }
      if (!isConditionNode(node)) continue
      const nestedEnclosing = enclosing + 1
      for (const branch of node.branches) {
        walk(branch.nodes, nestedEnclosing)
        if (found) return
      }
      if (node.defaultBranch) walk(node.defaultBranch.nodes, nestedEnclosing)
    }
  }
  walk(design.nodes, 0)
  return found ? depth : 1
}

function mapNodesDeep(nodes: DesignNode[], update: (node: DesignNode) => DesignNode): DesignNode[] {
  return nodes.map((node) => {
    if (isApprovalNode(node)) return update(node)
    if (isParallelNode(node)) {
      const mapped: ParallelNode = {
        ...node,
        paths: node.paths.map((path) => ({
          ...path,
          nodes: mapNodesDeep(path.nodes, update),
        })),
      }
      return update(mapped)
    }
    const mapped: ConditionNode = {
      ...node,
      branches: node.branches.map((branch) => ({
        ...branch,
        nodes: mapNodesDeep(branch.nodes, update),
      })),
      defaultBranch: node.defaultBranch
        ? { ...node.defaultBranch, nodes: mapNodesDeep(node.defaultBranch.nodes, update) }
        : null,
    }
    return update(mapped)
  })
}

function nextIdOf(nodes: DesignNode[], prefix: string, pattern: RegExp): string {
  let max = 0
  for (const node of nodes) {
    if (node.id === prefix) continue
    const match = pattern.exec(node.id)
    if (match) max = Math.max(max, Number(match[1]))
  }
  return `${prefix}_${max + 1}`
}

function nextNodeId(design: DesignDefinition): string {
  let max = 0
  walkNodes(design.nodes, (node) => {
    const match = /^node_(\d+)$/.exec(node.id)
    if (match) max = Math.max(max, Number(match[1]))
  })
  return `node_${max + 1}`
}

function nextConditionId(design: DesignDefinition): string {
  return nextIdOf(allDesignNodes(design), 'cond', /^cond_(\d+)$/)
}

function nextBranchId(
  branches: ConditionBranch[],
  defaultBranch: ConditionDefaultBranch | null,
): string {
  let max = 0
  for (const branch of branches) {
    const match = /^branch_(\d+)$/.exec(branch.id)
    if (match) max = Math.max(max, Number(match[1]))
  }
  if (defaultBranch) {
    const match = /^branch_(\d+)$/.exec(defaultBranch.id)
    if (match) max = Math.max(max, Number(match[1]))
  }
  return `branch_${max + 1}`
}

function approvalCount(design: DesignDefinition): number {
  let count = 0
  walkNodes(design.nodes, (node) => {
    if (isApprovalNode(node)) count++
  })
  return count
}

function insertNodeAfter(
  nodes: DesignNode[],
  afterNodeId: string | undefined,
  node: DesignNode,
): { nodes: DesignNode[]; inserted: boolean } {
  if (!afterNodeId) return { nodes: nodes.concat(node), inserted: true }
  const index = nodes.findIndex((item) => item.id === afterNodeId)
  if (index >= 0) {
    const next = nodes.slice()
    next.splice(index + 1, 0, node)
    return { nodes: next, inserted: true }
  }
  for (let i = 0; i < nodes.length; i++) {
    const item = nodes[i]
    if (isParallelNode(item)) {
      let inserted = false
      const paths = item.paths.map((path) => {
        if (inserted) return path
        const result = insertNodeAfter(path.nodes, afterNodeId, node)
        if (result.inserted) inserted = true
        return { ...path, nodes: result.nodes }
      })
      if (inserted) {
        const next = nodes.slice()
        next[i] = { ...item, paths }
        return { nodes: next, inserted: true }
      }
      continue
    }
    if (!isConditionNode(item)) continue
    let inserted = false
    const branches = item.branches.map((branch) => {
      if (inserted) return branch
      const result = insertNodeAfter(branch.nodes, afterNodeId, node)
      if (result.inserted) inserted = result.inserted
      return { ...branch, nodes: result.nodes }
    })
    let defaultBranch = item.defaultBranch
    if (!inserted && defaultBranch) {
      const result = insertNodeAfter(defaultBranch.nodes, afterNodeId, node)
      if (result.inserted) {
        inserted = true
        defaultBranch = { ...defaultBranch, nodes: result.nodes }
      }
    }
    if (inserted) {
      const next = nodes.slice()
      next[i] = { ...item, branches, defaultBranch }
      return { nodes: next, inserted: true }
    }
  }
  return { nodes: nodes.concat(node), inserted: true }
}

/** 通过加号插入审批节点：afterNodeId 给出时插在其后（可在分支内），否则追加到末尾。 */
export function addApprovalNode(
  design: DesignDefinition,
  afterNodeId?: string,
): { design: DesignDefinition; node: ApprovalNode } {
  const id = nextNodeId(design)
  const node: ApprovalNode = {
    id,
    type: 'APPROVAL',
    name: `审批节点 ${approvalCount(design) + 1}`,
    approver: { sourceType: '', targetId: '' },
    selfApproval: defaultSelfApproval(),
    position: { x: 0, y: 0 },
  }
  const topIndex = afterNodeId ? design.nodes.findIndex((item) => item.id === afterNodeId) : -1
  const index = topIndex >= 0 ? topIndex + 1 : design.nodes.length
  if (!afterNodeId || topIndex >= 0) {
    node.position = { x: index * 180, y: 0 }
    const nodes = design.nodes.slice()
    nodes.splice(index, 0, node)
    return { design: { version: DESIGN_DEFINITION_VERSION, nodes }, node }
  }
  const existing = findDesignNode(design, afterNodeId)
  if (existing) node.position = { x: 0, y: 80 }
  const result = insertNodeAfter(design.nodes, afterNodeId, node)
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes: result.nodes }, node }
}

/** 加号插入条件分支节点：默认带一条未填完条件分支与固定默认分支（默认分支不可删除）。 */
export function addConditionNode(
  design: DesignDefinition,
  afterNodeId?: string,
): { design: DesignDefinition; node: ConditionNode } | null {
  if (insertionConditionDepth(design, afterNodeId) > MAX_CONDITION_DEPTH) return null
  const node = createConditionNode(design)
  const result = insertNodeAfter(design.nodes, afterNodeId, node)
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes: result.nodes }, node }
}

function emptyCondition(): DesignCondition {
  return { field: '', operator: '', value: '', valueTo: '' }
}

function emptyBranch(id: string, name: string): ConditionBranch {
  return {
    id,
    name,
    groups: [{ conditions: [emptyCondition()] }],
    nodes: [],
  }
}

function createConditionNode(design: DesignDefinition): ConditionNode {
  const id = nextConditionId(design)
  return {
    id,
    type: 'CONDITION',
    name: `条件分支 ${allDesignNodes(design).filter(isConditionNode).length + 1}`,
    branches: [emptyBranch('branch_1', '条件分支 1')],
    defaultBranch: { id: `${id}_default`, name: '默认分支', nodes: [] },
    position: { x: design.nodes.length * 180, y: 80 },
  }
}

function nextParallelId(design: DesignDefinition): string {
  let max = 0
  walkNodes(design.nodes, (node) => {
    const match = /^par_(\d+)$/.exec(node.id)
    if (match) max = Math.max(max, Number(match[1]))
  })
  return `par_${max + 1}`
}

function nextPathId(paths: ParallelPath[]): string {
  let max = 0
  for (const path of paths) {
    const match = /^path_(\d+)$/.exec(path.id)
    if (match) max = Math.max(max, Number(match[1]))
  }
  return `path_${max + 1}`
}

function createParallelNode(design: DesignDefinition): ParallelNode {
  const id = nextParallelId(design)
  return {
    id,
    type: 'PARALLEL',
    name: `并行节点 ${allDesignNodes(design).filter(isParallelNode).length + 1}`,
    paths: [
      { id: 'path_1', name: '路径 1', nodes: [] },
      { id: 'path_2', name: '路径 2', nodes: [] },
    ],
    position: { x: design.nodes.length * 180, y: 80 },
  }
}

function createApprovalNodeForDesign(design: DesignDefinition): ApprovalNode {
  return {
    id: nextNodeId(design),
    type: 'APPROVAL',
    name: `审批节点 ${approvalCount(design) + 1}`,
    approver: { sourceType: '', targetId: '' },
    selfApproval: defaultSelfApproval(),
    position: { x: 0, y: 0 },
  }
}

/** 顶层加号插入并行节点（#600）：默认两条空路径；只允许顶层，不支持并行嵌套。 */
export function addParallelNode(
  design: DesignDefinition,
  afterNodeId?: string,
): { design: DesignDefinition; node: ParallelNode } {
  const node = createParallelNode(design)
  const topIndex = afterNodeId ? design.nodes.findIndex((item) => item.id === afterNodeId) : -1
  const index = topIndex >= 0 ? topIndex + 1 : design.nodes.length
  node.position = { x: index * 180, y: 80 }
  const nodes = design.nodes.slice()
  nodes.splice(index, 0, node)
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes }, node }
}

function updateParallelNode(
  design: DesignDefinition,
  parallelId: string,
  update: (node: ParallelNode) => ParallelNode,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) =>
      node.id === parallelId && isParallelNode(node) ? update(node) : node,
    ),
  }
}

export function addParallelPath(design: DesignDefinition, parallelId: string): DesignDefinition {
  return updateParallelNode(design, parallelId, (node) => {
    const id = nextPathId(node.paths)
    return {
      ...node,
      paths: node.paths.concat({
        id,
        name: `路径 ${node.paths.length + 1}`,
        nodes: [],
      }),
    }
  })
}

export function removeParallelPath(
  design: DesignDefinition,
  parallelId: string,
  pathId: string,
): DesignDefinition {
  return updateParallelNode(design, parallelId, (node) => ({
    ...node,
    paths: node.paths.filter((path) => path.id !== pathId),
  }))
}

export function renameParallelPath(
  design: DesignDefinition,
  parallelId: string,
  pathId: string,
  name: string,
): DesignDefinition {
  return updateParallelNode(design, parallelId, (node) => ({
    ...node,
    paths: node.paths.map((path) => (path.id === pathId ? { ...path, name } : path)),
  }))
}

/** 在并行路径末尾追加审批节点。 */
export function addApprovalToPath(
  design: DesignDefinition,
  parallelId: string,
  pathId: string,
): { design: DesignDefinition; node: ApprovalNode } | null {
  const parallel = findDesignNode(design, parallelId)
  if (!parallel || !isParallelNode(parallel)) return null
  if (!parallel.paths.some((path) => path.id === pathId)) return null
  const node = createApprovalNodeForDesign(design)
  const next = updateParallelNode(design, parallelId, (current) => ({
    ...current,
    paths: current.paths.map((path) =>
      path.id === pathId ? { ...path, nodes: path.nodes.concat(node) } : path,
    ),
  }))
  return { design: next, node }
}

/** 在并行路径末尾追加条件节点（路径内条件嵌套仍受三层上限约束）。 */
export function addConditionToPath(
  design: DesignDefinition,
  parallelId: string,
  pathId: string,
): { design: DesignDefinition; node: ConditionNode } | null {
  const parallel = findDesignNode(design, parallelId)
  if (!parallel || !isParallelNode(parallel)) return null
  if (!parallel.paths.some((path) => path.id === pathId)) return null
  const node = createConditionNode(design)
  const next = updateParallelNode(design, parallelId, (current) => ({
    ...current,
    paths: current.paths.map((path) =>
      path.id === pathId ? { ...path, nodes: path.nodes.concat(node) } : path,
    ),
  }))
  return { design: next, node }
}

/** 在条件节点的指定分支（含默认分支 id）末尾追加审批节点。 */
export function addApprovalToBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
): { design: DesignDefinition; node: ApprovalNode } | null {
  const condition = findDesignNode(design, conditionId)
  if (!condition || !isConditionNode(condition)) return null
  const node: ApprovalNode = {
    id: nextNodeId(design),
    type: 'APPROVAL',
    name: `审批节点 ${approvalCount(design) + 1}`,
    approver: { sourceType: '', targetId: '' },
    selfApproval: defaultSelfApproval(),
    position: { x: 0, y: 0 },
  }
  let updated = false
  const nodes = mapNodesDeep(design.nodes, (current) => {
    if (current.id !== conditionId || !isConditionNode(current)) return current
    if (current.defaultBranch && current.defaultBranch.id === branchId) {
      updated = true
      return {
        ...current,
        defaultBranch: {
          ...current.defaultBranch,
          nodes: current.defaultBranch.nodes.concat(node),
        },
      }
    }
    return {
      ...current,
      branches: current.branches.map((branch) => {
        if (branch.id !== branchId) return branch
        updated = true
        return { ...branch, nodes: branch.nodes.concat(node) }
      }),
    }
  })
  if (!updated) return null
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes }, node }
}

/** 在条件分支（含默认分支）末尾嵌套条件节点；第四层返回 null 由调用方拒绝并提示。 */
export function addConditionToBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
): { design: DesignDefinition; node: ConditionNode } | null {
  const parentDepth = conditionNodeDepth(design, conditionId)
  if (parentDepth === 0 || parentDepth + 1 > MAX_CONDITION_DEPTH) return null
  const node = createConditionNode(design)
  let updated = false
  const nodes = mapNodesDeep(design.nodes, (current) => {
    if (current.id !== conditionId || !isConditionNode(current)) return current
    if (current.defaultBranch && current.defaultBranch.id === branchId) {
      updated = true
      return {
        ...current,
        defaultBranch: {
          ...current.defaultBranch,
          nodes: current.defaultBranch.nodes.concat(node),
        },
      }
    }
    return {
      ...current,
      branches: current.branches.map((branch) => {
        if (branch.id !== branchId) return branch
        updated = true
        return { ...branch, nodes: branch.nodes.concat(node) }
      }),
    }
  })
  if (!updated) return null
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes }, node }
}

export function renameDesignNode(
  design: DesignDefinition,
  nodeId: string,
  name: string,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => (node.id === nodeId ? { ...node, name } : node)),
  }
}

export function updateDesignNodeApprover(
  design: DesignDefinition,
  nodeId: string,
  change: Partial<DesignNodeApprover>,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => {
      if (node.id !== nodeId || !isApprovalNode(node)) return node
      const sourceType = change.sourceType != null ? change.sourceType : node.approver.sourceType
      const sourceChanged =
        change.sourceType != null && change.sourceType !== node.approver.sourceType
      const targetId = targetSource(sourceType)
        ? change.targetId != null
          ? change.targetId
          : sourceChanged
            ? ''
            : node.approver.targetId
        : ''
      return { ...node, approver: { sourceType, targetId } }
    }),
  }
}

/** 更新节点备用审批人（#601）：清空来源即移除配置，保持旧 JSON 形状不变。 */
export function updateDesignNodeBackupApprover(
  design: DesignDefinition,
  nodeId: string,
  change: Partial<DesignNodeApprover>,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => {
      if (node.id !== nodeId || !isApprovalNode(node)) return node
      const current = designBackupApproverOf(node)
      const sourceType = change.sourceType != null ? change.sourceType : current.sourceType
      if (!sourceType) {
        const next = { ...node }
        delete next.backupApprover
        return next
      }
      const sourceChanged = change.sourceType != null && change.sourceType !== current.sourceType
      const targetId = targetSource(sourceType)
        ? change.targetId != null
          ? change.targetId
          : sourceChanged
            ? ''
            : current.targetId
        : ''
      return { ...node, backupApprover: { sourceType, targetId } }
    }),
  }
}

export function updateDesignNodeSelfApproval(
  design: DesignDefinition,
  nodeId: string,
  change: Partial<DesignNodeSelfApproval>,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => {
      if (node.id !== nodeId || !isApprovalNode(node)) return node
      const mode = change.mode != null ? change.mode : node.selfApproval.mode
      const modeChanged = change.mode != null && change.mode !== node.selfApproval.mode
      const transferUser =
        mode === 'TRANSFER'
          ? change.transferUser != null
            ? change.transferUser
            : modeChanged
              ? ''
              : node.selfApproval.transferUser
          : ''
      return { ...node, selfApproval: { mode, transferUser } }
    }),
  }
}

/** 更新节点审批方式（或签/会签）；或签省略字段以保持旧 JSON 形状。 */
export function updateDesignNodeApprovalMode(
  design: DesignDefinition,
  nodeId: string,
  mode: DesignApprovalMode,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => {
      if (node.id !== nodeId || !isApprovalNode(node)) return node
      if (mode === 'COUNTERSIGN') return { ...node, approvalMode: 'COUNTERSIGN' }
      const next = { ...node }
      delete next.approvalMode
      return next
    }),
  }
}

/**
 * 更新节点办理时限（#603）：null 清回不限时并移除字段以保持旧 JSON 形状；非法小时数不落库。
 */
export function updateDesignNodeTimeLimit(
  design: DesignDefinition,
  nodeId: string,
  hours: number | null,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) => {
      if (node.id !== nodeId || !isApprovalNode(node)) return node
      if (hours == null) {
        const next = { ...node }
        delete next.timeLimitHours
        return next
      }
      if (!isValidDesignTimeLimit(hours)) return node
      return { ...node, timeLimitHours: hours }
    }),
  }
}

function updateConditionNode(
  design: DesignDefinition,
  conditionId: string,
  update: (node: ConditionNode) => ConditionNode,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: mapNodesDeep(design.nodes, (node) =>
      node.id === conditionId && isConditionNode(node) ? update(node) : node,
    ),
  }
}

export function addDesignBranch(design: DesignDefinition, conditionId: string): DesignDefinition {
  return updateConditionNode(design, conditionId, (node) => {
    const id = nextBranchId(node.branches, node.defaultBranch)
    return {
      ...node,
      branches: node.branches.concat(emptyBranch(id, `条件分支 ${node.branches.length + 1}`)),
    }
  })
}

/** 删除条件分支：默认分支固定末尾、不可删除（传入默认分支 id 返回原 design）。 */
export function removeDesignBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
): DesignDefinition {
  return updateConditionNode(design, conditionId, (node) => {
    if (node.defaultBranch?.id === branchId) return node
    return { ...node, branches: node.branches.filter((branch) => branch.id !== branchId) }
  })
}

export interface DesignNodeImpact {
  /** 被删除的节点总数（含目标节点自身与其全部子节点）。 */
  nodeCount: number
  /** 其中审批节点数（含目标节点自身若为审批节点）。 */
  approvalCount: number
  /** 其中条件节点数（含目标节点自身若为条件节点）。 */
  conditionCount: number
  /** 其中条件分支数（含默认分支）。 */
  branchCount: number
  /** 目标节点以下的子节点数（不含目标节点自身）；分支影响时等于 nodeCount。 */
  childNodeCount: number
}

function emptyImpact(): DesignNodeImpact {
  return { nodeCount: 0, approvalCount: 0, conditionCount: 0, branchCount: 0, childNodeCount: 0 }
}

function impactOfNode(node: DesignNode): DesignNodeImpact {
  if (isApprovalNode(node)) {
    return { nodeCount: 1, approvalCount: 1, conditionCount: 0, branchCount: 0, childNodeCount: 0 }
  }
  let nodeCount = 1
  let approvalCount = 0
  let conditionCount = isConditionNode(node) ? 1 : 0
  let branchCount = isConditionNode(node) ? node.branches.length + (node.defaultBranch ? 1 : 0) : 0
  const visit = (children: DesignNode[]) => {
    for (const child of children) {
      const impact = impactOfNode(child)
      nodeCount += impact.nodeCount
      approvalCount += impact.approvalCount
      conditionCount += impact.conditionCount
      branchCount += impact.branchCount
    }
  }
  if (isParallelNode(node)) {
    for (const path of node.paths) visit(path.nodes)
    return { nodeCount, approvalCount, conditionCount, branchCount, childNodeCount: nodeCount - 1 }
  }
  for (const branch of node.branches) visit(branch.nodes)
  if (node.defaultBranch) visit(node.defaultBranch.nodes)
  return { nodeCount, approvalCount, conditionCount, branchCount, childNodeCount: nodeCount - 1 }
}

/** 删除节点前的影响数量（含自身与全部子节点）；未找到返回全零。 */
export function designNodeImpact(design: DesignDefinition, nodeId: string): DesignNodeImpact {
  const node = findDesignNode(design, nodeId)
  return node ? impactOfNode(node) : emptyImpact()
}

/** 删除条件分支前的影响数量（该分支内全部节点与嵌套分支）；默认分支也可查询。 */
export function designBranchImpact(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
): DesignNodeImpact {
  const condition = findDesignNode(design, conditionId)
  if (!condition || !isConditionNode(condition)) return emptyImpact()
  const defaultBranch = condition.defaultBranch
  const children =
    defaultBranch?.id === branchId
      ? defaultBranch.nodes
      : condition.branches.find((branch) => branch.id === branchId)?.nodes
  if (!children) return emptyImpact()
  const total = emptyImpact()
  for (const child of children) {
    const impact = impactOfNode(child)
    total.nodeCount += impact.nodeCount
    total.approvalCount += impact.approvalCount
    total.conditionCount += impact.conditionCount
    total.branchCount += impact.branchCount
  }
  total.childNodeCount = total.nodeCount
  return total
}

function findSiblingLocation(
  nodes: DesignNode[],
  nodeId: string,
): { nodes: DesignNode[]; index: number } | null {
  const index = nodes.findIndex((node) => node.id === nodeId)
  if (index >= 0) return { nodes, index }
  for (const node of nodes) {
    if (isParallelNode(node)) {
      for (const path of node.paths) {
        const found = findSiblingLocation(path.nodes, nodeId)
        if (found) return found
      }
      continue
    }
    if (!isConditionNode(node)) continue
    for (const branch of node.branches) {
      const found = findSiblingLocation(branch.nodes, nodeId)
      if (found) return found
    }
    if (node.defaultBranch) {
      const found = findSiblingLocation(node.defaultBranch.nodes, nodeId)
      if (found) return found
    }
  }
  return null
}

function mapSiblingNodes(
  design: DesignDefinition,
  nodeId: string,
  update: (nodes: DesignNode[], index: number) => DesignNode[],
): DesignDefinition {
  const walk = (nodes: DesignNode[]): { nodes: DesignNode[]; done: boolean } => {
    const index = nodes.findIndex((node) => node.id === nodeId)
    if (index >= 0) return { nodes: update(nodes, index), done: true }
    let done = false
    const next = nodes.map((node) => {
      if (done) return node
      if (isParallelNode(node)) {
        const paths = node.paths.map((path) => {
          if (done) return path
          const result = walk(path.nodes)
          if (!result.done) return path
          done = true
          return { ...path, nodes: result.nodes }
        })
        return done ? { ...node, paths } : node
      }
      if (!isConditionNode(node)) return node
      const branches = node.branches.map((branch) => {
        if (done) return branch
        const result = walk(branch.nodes)
        if (!result.done) return branch
        done = true
        return { ...branch, nodes: result.nodes }
      })
      let defaultBranch = node.defaultBranch
      if (!done && defaultBranch) {
        const result = walk(defaultBranch.nodes)
        if (result.done) {
          done = true
          defaultBranch = { ...defaultBranch, nodes: result.nodes }
        }
      }
      if (!done) return node
      return { ...node, branches, defaultBranch }
    })
    return { nodes: done ? next : nodes, done }
  }
  const result = walk(design.nodes)
  return result.done ? { version: DESIGN_DEFINITION_VERSION, nodes: result.nodes } : design
}

function createNodeIdAllocator(design: DesignDefinition): {
  nextNodeId: () => string
  nextConditionId: () => string
  nextParallelId: () => string
} {
  let maxNode = 0
  let maxCondition = 0
  let maxParallel = 0
  walkNodes(design.nodes, (node) => {
    const nodeMatch = /^node_(\d+)$/.exec(node.id)
    if (nodeMatch) maxNode = Math.max(maxNode, Number(nodeMatch[1]))
    const conditionMatch = /^cond_(\d+)$/.exec(node.id)
    if (conditionMatch) maxCondition = Math.max(maxCondition, Number(conditionMatch[1]))
    const parallelMatch = /^par_(\d+)$/.exec(node.id)
    if (parallelMatch) maxParallel = Math.max(maxParallel, Number(parallelMatch[1]))
  })
  return {
    nextNodeId: () => `node_${++maxNode}`,
    nextConditionId: () => `cond_${++maxCondition}`,
    nextParallelId: () => `par_${++maxParallel}`,
  }
}

function cloneNodeWithNewIds(
  node: DesignNode,
  allocator: ReturnType<typeof createNodeIdAllocator>,
): DesignNode {
  if (isApprovalNode(node)) {
    return {
      id: allocator.nextNodeId(),
      type: 'APPROVAL',
      name: `${node.name} 副本`,
      approver: { ...node.approver },
      ...(node.backupApprover ? { backupApprover: { ...node.backupApprover } } : {}),
      selfApproval: { ...node.selfApproval },
      ...(node.approvalMode ? { approvalMode: node.approvalMode } : {}),
      ...(node.timeLimitHours != null ? { timeLimitHours: node.timeLimitHours } : {}),
      position: { ...node.position },
    }
  }
  if (isParallelNode(node)) {
    return {
      id: allocator.nextParallelId(),
      type: 'PARALLEL',
      name: `${node.name} 副本`,
      paths: node.paths.map((path) => ({
        id: path.id,
        name: path.name,
        nodes: path.nodes.map((child) => cloneNodeWithNewIds(child, allocator)),
      })),
      position: { ...node.position },
    }
  }
  const id = allocator.nextConditionId()
  let branchNumber = 0
  const branches: ConditionBranch[] = node.branches.map((branch) => ({
    id: `branch_${++branchNumber}`,
    name: branch.name,
    groups: branch.groups.map((group) => ({
      conditions: group.conditions.map((condition) => ({ ...condition })),
    })),
    nodes: branch.nodes.map((child) => cloneNodeWithNewIds(child, allocator)),
  }))
  return {
    id,
    type: 'CONDITION',
    name: `${node.name} 副本`,
    branches,
    defaultBranch: node.defaultBranch
      ? {
          id: `${id}_default`,
          name: node.defaultBranch.name,
          nodes: node.defaultBranch.nodes.map((child) => cloneNodeWithNewIds(child, allocator)),
        }
      : null,
    position: { ...node.position },
  }
}

/**
 * 跨分支移动与同层连续节点批量操作（#608，ADR 0102）。
 * 节点所在层用容器目标描述：顶层流程 root、条件分支 branch:<conditionId>:<branchId>、
 * 默认分支 default:<conditionId>:<branchId>、并行路径 path:<parallelId>:<pathId>。
 * 分支/路径标识只在所属条件/并行节点内唯一，因此目标标识必须带父节点标识。
 */
export type DesignContainerKind = 'ROOT' | 'BRANCH' | 'DEFAULT_BRANCH' | 'PATH'

export interface DesignContainerTarget {
  id: string
  kind: DesignContainerKind
  label: string
  /** 顶层/并行路径为 0；条件分支/默认分支为其所属条件节点的嵌套深度（1 起）。 */
  depth: number
  conditionId?: string
  parallelId?: string
  branchId?: string
  pathId?: string
}

interface DesignContainerEntry {
  target: DesignContainerTarget
  nodes: DesignNode[]
  /** 容器所在的祖先节点 id（从外到内，含所属条件/并行节点），用于阻止移入自身子树。 */
  ancestorIds: string[]
  /** 容器内直接插入条件节点时，该条件节点的绝对嵌套深度（顶层/并行路径内为 1）。 */
  conditionDepth: number
}

function designNodeLabel(node: { id: string; name: string }): string {
  return node.name.trim() || node.id
}

function designContainerEntries(design: DesignDefinition): DesignContainerEntry[] {
  const entries: DesignContainerEntry[] = []
  const visit = (
    nodes: DesignNode[],
    conditionDepth: number,
    ancestorIds: string[],
    target: DesignContainerTarget,
  ) => {
    entries.push({ target, nodes, ancestorIds, conditionDepth })
    for (const node of nodes) {
      if (isConditionNode(node)) {
        const nextDepth = conditionDepth + 1
        const nextAncestors = ancestorIds.concat(node.id)
        for (const branch of node.branches) {
          visit(branch.nodes, nextDepth, nextAncestors, {
            id: `branch:${node.id}:${branch.id}`,
            kind: 'BRANCH',
            label: `条件分支节点[${designNodeLabel(node)}] / 分支[${branch.name.trim() || branch.id}]`,
            depth: nextDepth,
            conditionId: node.id,
            branchId: branch.id,
          })
        }
        if (node.defaultBranch) {
          visit(node.defaultBranch.nodes, nextDepth, nextAncestors, {
            id: `default:${node.id}:${node.defaultBranch.id}`,
            kind: 'DEFAULT_BRANCH',
            label: `条件分支节点[${designNodeLabel(node)}] / 默认分支`,
            depth: nextDepth,
            conditionId: node.id,
            branchId: node.defaultBranch.id,
          })
        }
      } else if (isParallelNode(node)) {
        const nextAncestors = ancestorIds.concat(node.id)
        for (const path of node.paths) {
          visit(path.nodes, 0, nextAncestors, {
            id: `path:${node.id}:${path.id}`,
            kind: 'PATH',
            label: `并行节点[${designNodeLabel(node)}] / 路径[${path.name.trim() || path.id}]`,
            depth: 0,
            parallelId: node.id,
            pathId: path.id,
          })
        }
      }
    }
  }
  visit(design.nodes, 0, [], { id: 'root', kind: 'ROOT', label: '顶层流程', depth: 0 })
  return entries
}

/** 列出流程中所有可插入节点的容器目标（顶层优先，其后深度优先）。 */
export function designContainerTargets(design: DesignDefinition): DesignContainerTarget[] {
  return designContainerEntries(design).map((entry) => entry.target)
}

export interface DesignNodeLocation {
  target: DesignContainerTarget
  index: number
  siblingIds: string[]
}

/** 定位节点所在层与同级顺序；未找到返回 null。 */
export function designNodeLocation(
  design: DesignDefinition,
  nodeId: string,
): DesignNodeLocation | null {
  for (const entry of designContainerEntries(design)) {
    const index = entry.nodes.findIndex((node) => node.id === nodeId)
    if (index >= 0) {
      return { target: entry.target, index, siblingIds: entry.nodes.map((node) => node.id) }
    }
  }
  return null
}

export interface DesignNodeSelection {
  ids: string[]
  nodes: DesignNode[]
  target: DesignContainerTarget
  startIndex: number
}

export type DesignNodeSelectionResult =
  ({ ok: true } & DesignNodeSelection) | { ok: false; reason: string }

/**
 * 解析同层连续节点选择（#608）：只允许同一层的连续一段，不支持任意跨层多选。
 * 返回按同级顺序排列的节点与起点；不合法时给出可展示的原因。
 */
export function designNodeSelection(
  design: DesignDefinition,
  nodeIds: readonly string[],
): DesignNodeSelectionResult {
  if (!Array.isArray(nodeIds) || nodeIds.length === 0) {
    return { ok: false, reason: '请选择要操作的节点' }
  }
  const seen = new Set<string>()
  for (const id of nodeIds) {
    if (typeof id !== 'string' || !id) return { ok: false, reason: '节点不存在或已被删除' }
    if (seen.has(id)) return { ok: false, reason: '节点选择不能重复' }
    seen.add(id)
  }
  const located = new Map<
    string,
    { entry: DesignContainerEntry; index: number; node: DesignNode }
  >()
  for (const entry of designContainerEntries(design)) {
    entry.nodes.forEach((node, index) => {
      if (seen.has(node.id)) located.set(node.id, { entry, index, node })
    })
  }
  if (located.size !== nodeIds.length) return { ok: false, reason: '节点不存在或已被删除' }
  const locations = nodeIds.map((id) => located.get(id)!)
  const targetId = locations[0].entry.target.id
  if (locations.some((location) => location.entry.target.id !== targetId)) {
    return { ok: false, reason: '只能选择同一层的节点' }
  }
  const sorted = locations.slice().sort((left, right) => left.index - right.index)
  const startIndex = sorted[0].index
  if (sorted[sorted.length - 1].index - startIndex + 1 !== sorted.length) {
    return { ok: false, reason: '只能选择同一层连续节点' }
  }
  return {
    ok: true,
    ids: sorted.map((location) => location.node.id),
    nodes: sorted.map((location) => location.node),
    target: locations[0].entry.target,
    startIndex,
  }
}

/** 批量删除前的影响数量（所选节点及其全部子树之和）；选择不合法返回 null。 */
export function designNodesImpact(
  design: DesignDefinition,
  nodeIds: readonly string[],
): DesignNodeImpact | null {
  const selection = designNodeSelection(design, nodeIds)
  if (!selection.ok) return null
  const total = emptyImpact()
  for (const node of selection.nodes) {
    const impact = impactOfNode(node)
    total.nodeCount += impact.nodeCount
    total.approvalCount += impact.approvalCount
    total.conditionCount += impact.conditionCount
    total.branchCount += impact.branchCount
    total.childNodeCount += impact.childNodeCount
  }
  return total
}

function nodeContainsParallel(node: DesignNode): boolean {
  if (isParallelNode(node)) return true
  if (!isConditionNode(node)) return false
  return (
    node.branches.some((branch) => branch.nodes.some(nodeContainsParallel)) ||
    (node.defaultBranch?.nodes.some(nodeContainsParallel) ?? false)
  )
}

function nodeListConditionDepth(nodes: DesignNode[]): number {
  let depth = 0
  for (const node of nodes) depth = Math.max(depth, relativeConditionDepth(node))
  return depth
}

/** 子树内条件节点相对自身顶层的最大嵌套深度（审批节点为 0）。 */
function relativeConditionDepth(node: DesignNode): number {
  if (isApprovalNode(node)) return 0
  if (isParallelNode(node))
    return Math.max(0, ...node.paths.map((path) => nodeListConditionDepth(path.nodes)))
  const children = node.branches.reduce<DesignNode[]>((all, branch) => all.concat(branch.nodes), [])
  if (node.defaultBranch) children.push(...node.defaultBranch.nodes)
  return 1 + nodeListConditionDepth(children)
}

function updateContainerNodes(
  nodes: DesignNode[],
  target: DesignContainerTarget,
  update: (nodes: DesignNode[]) => DesignNode[],
): DesignNode[] {
  return nodes.map((node) => {
    if (isParallelNode(node)) {
      let changed = false
      const paths = node.paths.map((path) => {
        if (target.kind === 'PATH' && target.parallelId === node.id && target.pathId === path.id) {
          changed = true
          return { ...path, nodes: update(path.nodes) }
        }
        const inner = updateContainerNodes(path.nodes, target, update)
        if (inner === path.nodes) return path
        changed = true
        return { ...path, nodes: inner }
      })
      return changed ? { ...node, paths } : node
    }
    if (isConditionNode(node)) {
      let changed = false
      const branches = node.branches.map((branch) => {
        if (
          target.kind === 'BRANCH' &&
          target.conditionId === node.id &&
          target.branchId === branch.id
        ) {
          changed = true
          return { ...branch, nodes: update(branch.nodes) }
        }
        const inner = updateContainerNodes(branch.nodes, target, update)
        if (inner === branch.nodes) return branch
        changed = true
        return { ...branch, nodes: inner }
      })
      let defaultBranch = node.defaultBranch
      if (defaultBranch) {
        if (
          target.kind === 'DEFAULT_BRANCH' &&
          target.conditionId === node.id &&
          target.branchId === defaultBranch.id
        ) {
          changed = true
          defaultBranch = { ...defaultBranch, nodes: update(defaultBranch.nodes) }
        } else {
          const inner = updateContainerNodes(defaultBranch.nodes, target, update)
          if (inner !== defaultBranch.nodes) {
            changed = true
            defaultBranch = { ...defaultBranch, nodes: inner }
          }
        }
      }
      return changed ? { ...node, branches, defaultBranch } : node
    }
    return node
  })
}

function updateDesignContainer(
  design: DesignDefinition,
  targetId: string,
  update: (nodes: DesignNode[]) => DesignNode[],
): DesignDefinition {
  const entry = designContainerEntries(design).find((item) => item.target.id === targetId)
  if (!entry) return design
  if (entry.target.kind === 'ROOT') {
    return { version: DESIGN_DEFINITION_VERSION, nodes: update(design.nodes) }
  }
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: updateContainerNodes(design.nodes, entry.target, update),
  }
}

export interface DesignMovePreview {
  valid: boolean
  reason: string
  targetId: string
  targetLabel: string
  /** 移动完成后目标层内的 1 起始插入位置；非法移动为 0。 */
  position: number
  nodeCount: number
  /** 移动完成后目标层内的节点总数；非法移动为 0。 */
  afterCount: number
  text: string
}

export interface DesignMoveTargetOption {
  id: string
  label: string
  kind: DesignContainerKind
  depth: number
  valid: boolean
  reason: string
  text: string
}

interface DesignMovePlan {
  valid: boolean
  reason: string
  preview: DesignMovePreview
  sourceTargetId?: string
  targetId?: string
  sourceStart?: number
  movedIds?: string[]
  insertIndex?: number
  beforeNodeId?: string
  sameContainer?: boolean
}

function rejectMove(
  reason: string,
  base: { targetId?: string; targetLabel?: string; nodeCount?: number } = {},
): DesignMovePlan {
  return {
    valid: false,
    reason,
    preview: {
      valid: false,
      reason,
      targetId: base.targetId ?? '',
      targetLabel: base.targetLabel ?? '',
      position: 0,
      nodeCount: base.nodeCount ?? 0,
      afterCount: 0,
      text: `不能移动：${reason}`,
    },
  }
}

function analyzeDesignMove(
  design: DesignDefinition,
  nodeIds: readonly string[],
  targetId: string,
  beforeNodeId?: string,
): DesignMovePlan {
  const selection = designNodeSelection(design, nodeIds)
  if (!selection.ok) return rejectMove(selection.reason, { targetId })
  const entries = designContainerEntries(design)
  const sourceEntry = entries.find((entry) => entry.target.id === selection.target.id)
  const targetEntry = entries.find((entry) => entry.target.id === targetId)
  const count = selection.ids.length
  if (!targetEntry) {
    return rejectMove('目标位置不存在或已被删除', { targetId, nodeCount: count })
  }
  const base = {
    targetId: targetEntry.target.id,
    targetLabel: targetEntry.target.label,
    nodeCount: count,
  }
  const selectedSet = new Set(selection.ids)
  if (targetEntry.ancestorIds.some((id) => selectedSet.has(id))) {
    return rejectMove('不能将节点移动到自身或子节点内，会形成循环', base)
  }
  if (targetEntry.target.kind !== 'ROOT' && selection.nodes.some(nodeContainsParallel)) {
    return rejectMove('并行节点只能位于流程顶层，不能移动到条件分支或并行路径内', base)
  }
  const maxRelativeDepth = Math.max(0, ...selection.nodes.map(relativeConditionDepth))
  if (maxRelativeDepth > 0 && targetEntry.conditionDepth + maxRelativeDepth > MAX_CONDITION_DEPTH) {
    return rejectMove('条件分支最多嵌套三层，移动后将超过三层', base)
  }
  if (beforeNodeId != null) {
    if (selectedSet.has(beforeNodeId)) {
      return rejectMove('不能将节点移动到选中节点自身的位置', base)
    }
    if (!targetEntry.nodes.some((node) => node.id === beforeNodeId)) {
      return rejectMove('目标位置不存在或已被删除', base)
    }
  }
  const sourceNodes = sourceEntry?.nodes ?? []
  const sameContainer = targetEntry.target.id === selection.target.id
  const movedNodes = selection.nodes
  let insertIndex: number
  let afterCount: number
  if (sameContainer) {
    const remaining = sourceNodes.filter(
      (_, index) => index < selection.startIndex || index >= selection.startIndex + count,
    )
    insertIndex =
      beforeNodeId != null
        ? remaining.findIndex((node) => node.id === beforeNodeId)
        : remaining.length
    if (insertIndex < 0) return rejectMove('目标位置不存在或已被删除', base)
    const afterIds = [
      ...remaining.slice(0, insertIndex),
      ...movedNodes,
      ...remaining.slice(insertIndex),
    ].map((node) => node.id)
    if (
      afterIds.length === sourceNodes.length &&
      afterIds.every((id, index) => id === sourceNodes[index].id)
    ) {
      return rejectMove('目标位置与当前位置相同', base)
    }
    afterCount = sourceNodes.length
  } else {
    insertIndex =
      beforeNodeId != null
        ? targetEntry.nodes.findIndex((node) => node.id === beforeNodeId)
        : targetEntry.nodes.length
    if (insertIndex < 0) return rejectMove('目标位置不存在或已被删除', base)
    afterCount = targetEntry.nodes.length + count
  }
  const appended = beforeNodeId == null
  const position = insertIndex + 1
  const text = `移动 ${count} 个节点到「${targetEntry.target.label}」${
    appended ? `末尾（第 ${position} 位）` : `第 ${position} 位`
  }，移动后该层共 ${afterCount} 个节点`
  return {
    valid: true,
    reason: '',
    preview: {
      valid: true,
      reason: '',
      targetId: targetEntry.target.id,
      targetLabel: targetEntry.target.label,
      position,
      nodeCount: count,
      afterCount,
      text,
    },
    sourceTargetId: selection.target.id,
    targetId: targetEntry.target.id,
    sourceStart: selection.startIndex,
    movedIds: selection.ids,
    insertIndex,
    ...(beforeNodeId != null ? { beforeNodeId } : {}),
    sameContainer,
  }
}

/** 跨分支移动前的位置预览（#608）：不修改设计，返回目标层、插入位置与移动后数量。 */
export function previewDesignNodesMove(
  design: DesignDefinition,
  nodeIds: readonly string[],
  targetId: string,
  beforeNodeId?: string,
): DesignMovePreview {
  return analyzeDesignMove(design, nodeIds, targetId, beforeNodeId).preview
}

/** 列出可移动目标（含不可用原因与预览文案）；选择本身不合法时返回空列表。 */
export function designMoveTargets(
  design: DesignDefinition,
  nodeIds: readonly string[],
): DesignMoveTargetOption[] {
  if (!designNodeSelection(design, nodeIds).ok) return []
  return designContainerEntries(design).map((entry) => {
    const preview = previewDesignNodesMove(design, nodeIds, entry.target.id)
    return {
      id: entry.target.id,
      label: entry.target.label,
      kind: entry.target.kind,
      depth: entry.target.depth,
      valid: preview.valid,
      reason: preview.reason,
      text: preview.text,
    }
  })
}

export type DesignMoveResult =
  | { ok: true; design: DesignDefinition; preview: DesignMovePreview }
  | { ok: false; reason: string; preview: DesignMovePreview }

/**
 * 移动同层连续节点到目标容器（#608）：保留节点配置及审批人规则，校验循环、非法嵌套与
 * 三层条件限制；非法移动不修改设计、不丢数据，返回原因与预览。
 */
export function moveDesignNodes(
  design: DesignDefinition,
  nodeIds: readonly string[],
  targetId: string,
  beforeNodeId?: string,
): DesignMoveResult {
  const plan = analyzeDesignMove(design, nodeIds, targetId, beforeNodeId)
  if (
    !plan.valid ||
    plan.sourceTargetId == null ||
    plan.targetId == null ||
    plan.sourceStart == null ||
    plan.movedIds == null ||
    plan.insertIndex == null
  ) {
    return { ok: false, reason: plan.reason, preview: plan.preview }
  }
  const selection = designNodeSelection(design, nodeIds)
  if (!selection.ok) return { ok: false, reason: selection.reason, preview: plan.preview }
  const movedSet = new Set(plan.movedIds)
  const movedNodes = selection.nodes
  let next: DesignDefinition
  if (plan.sameContainer) {
    const insertAt = plan.insertIndex
    next = updateDesignContainer(design, plan.targetId, (nodes) => {
      const remaining = nodes.filter((node) => !movedSet.has(node.id))
      return [...remaining.slice(0, insertAt), ...movedNodes, ...remaining.slice(insertAt)]
    })
  } else {
    const withoutMoved = updateDesignContainer(design, plan.sourceTargetId, (nodes) =>
      nodes.filter((node) => !movedSet.has(node.id)),
    )
    next = updateDesignContainer(withoutMoved, plan.targetId, (nodes) => {
      const found =
        plan.beforeNodeId != null
          ? nodes.findIndex((node) => node.id === plan.beforeNodeId)
          : nodes.length
      const insertAt = found < 0 ? nodes.length : found
      return [...nodes.slice(0, insertAt), ...movedNodes, ...nodes.slice(insertAt)]
    })
  }
  return { ok: true, design: next, preview: plan.preview }
}

export type DesignNodesOperationResult =
  { ok: true; design: DesignDefinition; nodes: DesignNode[] } | { ok: false; reason: string }

/** 批量复制同层连续节点：深拷贝配置与审批人规则，生成全局唯一标识并插在原连续块之后。 */
export function copyDesignNodes(
  design: DesignDefinition,
  nodeIds: readonly string[],
): DesignNodesOperationResult {
  const selection = designNodeSelection(design, nodeIds)
  if (!selection.ok) return { ok: false, reason: selection.reason }
  const allocator = createNodeIdAllocator(design)
  const copies = selection.nodes.map((node) => cloneNodeWithNewIds(node, allocator))
  const insertAt = selection.startIndex + selection.ids.length
  const next = updateDesignContainer(design, selection.target.id, (nodes) => [
    ...nodes.slice(0, insertAt),
    ...copies,
    ...nodes.slice(insertAt),
  ])
  return { ok: true, design: next, nodes: copies }
}

/** 批量删除同层连续节点（条件节点连同其分支/子节点一起移除）。 */
export function removeDesignNodes(
  design: DesignDefinition,
  nodeIds: readonly string[],
): DesignNodesOperationResult {
  const selection = designNodeSelection(design, nodeIds)
  if (!selection.ok) return { ok: false, reason: selection.reason }
  const removed = new Set(selection.ids)
  const next = updateDesignContainer(design, selection.target.id, (nodes) =>
    nodes.filter((node) => !removed.has(node.id)),
  )
  return { ok: true, design: next, nodes: selection.nodes }
}

/**
 * 复制节点（含条件分支子树）：生成全局唯一的节点/条件/分支标识，插在原节点之后（同一层）。
 * 原节点不存在返回 null。
 */
export function copyDesignNode(
  design: DesignDefinition,
  nodeId: string,
): { design: DesignDefinition; node: DesignNode } | null {
  const result = copyDesignNodes(design, [nodeId])
  if (!result.ok) return null
  return { design: result.design, node: result.nodes[0] }
}

/** 删除节点（条件分支节点连同其分支与全部子节点一起移除）。未找到返回原 design。 */
export function removeDesignNode(design: DesignDefinition, nodeId: string): DesignDefinition {
  const result = removeDesignNodes(design, [nodeId])
  return result.ok ? result.design : design
}

/** 节点能否在同层内上下移动（offset=-1 上移 / +1 下移）。 */
export function canMoveDesignNode(
  design: DesignDefinition,
  nodeId: string,
  offset: number,
): boolean {
  if (!Number.isInteger(offset) || offset === 0) return false
  const location = findSiblingLocation(design.nodes, nodeId)
  if (!location) return false
  const target = location.index + offset
  return target >= 0 && target < location.nodes.length
}

/** 同层内上下移动节点（顶层或条件分支/默认分支内）；越界或未找到返回原 design。 */
export function moveDesignNode(
  design: DesignDefinition,
  nodeId: string,
  offset: number,
): DesignDefinition {
  if (!canMoveDesignNode(design, nodeId, offset)) return design
  return mapSiblingNodes(design, nodeId, (nodes, index) => {
    const target = index + offset
    const next = nodes.slice()
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    return next
  })
}

/** 调整条件分支优先级：offset=-1 上移 / +1 下移；默认分支不参与排序。 */
export function moveDesignBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  offset: number,
): DesignDefinition {
  return updateConditionNode(design, conditionId, (node) => {
    const index = node.branches.findIndex((branch) => branch.id === branchId)
    const target = index + offset
    if (index < 0 || target < 0 || target >= node.branches.length) return node
    const next = node.branches.slice()
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    return { ...node, branches: next }
  })
}

/** 拖动调整条件分支优先级到目标下标（0 起始）；默认分支固定末尾不参与，越界夹取到两端。 */
export function reorderDesignBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  targetIndex: number,
): DesignDefinition {
  if (!Number.isInteger(targetIndex)) return design
  return updateConditionNode(design, conditionId, (node) => {
    if (node.defaultBranch?.id === branchId) return node
    const index = node.branches.findIndex((branch) => branch.id === branchId)
    if (index < 0) return node
    const target = Math.max(0, Math.min(targetIndex, node.branches.length - 1))
    if (target === index) return node
    const next = node.branches.slice()
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    return { ...node, branches: next }
  })
}

export function renameDesignBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  name: string,
): DesignDefinition {
  return updateConditionNode(design, conditionId, (node) => ({
    ...node,
    branches: node.branches.map((branch) =>
      branch.id === branchId ? { ...branch, name } : branch,
    ),
  }))
}

function updateBranch(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  update: (branch: ConditionBranch) => ConditionBranch,
): DesignDefinition {
  return updateConditionNode(design, conditionId, (node) => ({
    ...node,
    branches: node.branches.map((branch) => (branch.id === branchId ? update(branch) : branch)),
  }))
}

export function updateBranchCondition(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  groupIndex: number,
  conditionIndex: number,
  change: Partial<DesignCondition>,
): DesignDefinition {
  return updateBranch(design, conditionId, branchId, (branch) => ({
    ...branch,
    groups: branch.groups.map((group, gi) => {
      if (gi !== groupIndex) return group
      return {
        ...group,
        conditions: group.conditions.map((condition, ci) =>
          ci === conditionIndex ? { ...condition, ...change } : condition,
        ),
      }
    }),
  }))
}

export function addBranchCondition(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  groupIndex: number,
): DesignDefinition {
  return updateBranch(design, conditionId, branchId, (branch) => ({
    ...branch,
    groups: branch.groups.map((group, gi) =>
      gi === groupIndex
        ? { ...group, conditions: group.conditions.concat(emptyCondition()) }
        : group,
    ),
  }))
}

export function addBranchConditionGroup(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
): DesignDefinition {
  return updateBranch(design, conditionId, branchId, (branch) => ({
    ...branch,
    groups: branch.groups.concat({ conditions: [emptyCondition()] }),
  }))
}

export function removeBranchCondition(
  design: DesignDefinition,
  conditionId: string,
  branchId: string,
  groupIndex: number,
  conditionIndex: number,
): DesignDefinition {
  return updateBranch(design, conditionId, branchId, (branch) => ({
    ...branch,
    groups: branch.groups.map((group, gi) =>
      gi === groupIndex
        ? {
            ...group,
            conditions: group.conditions.filter((_, ci) => ci !== conditionIndex),
          }
        : group,
    ),
  }))
}

function formOptionsOf(
  rule: Record<string, unknown>,
  props: Record<string, unknown> | null,
): DesignConditionOption[] {
  const rawOptions = Array.isArray(rule.options)
    ? rule.options
    : props && Array.isArray(props.options)
      ? props.options
      : null
  if (!rawOptions) return []
  const options: DesignConditionOption[] = []
  const seen = new Set<string>()
  for (const raw of rawOptions) {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) continue
    const item = raw as Record<string, unknown>
    const value = item.value
    if (typeof value !== 'string' && typeof value !== 'number' && typeof value !== 'boolean') {
      continue
    }
    const normalized = String(value).trim()
    if (!normalized || seen.has(normalized)) continue
    seen.add(normalized)
    const label = typeof item.label === 'string' && item.label.trim() ? item.label : normalized
    options.push({ label, value: normalized })
  }
  return options
}

function formControlType(
  type: unknown,
  props: Record<string, unknown> | null,
  rule: Record<string, unknown>,
): DesignConditionFieldType | null {
  const precision =
    props && typeof props.precision === 'number' && Number.isFinite(props.precision)
      ? props.precision
      : 0
  const hasOptions =
    (Array.isArray(rule.options) && rule.options.length > 0) ||
    (props !== null && Array.isArray(props.options) && props.options.length > 0)
  switch (type) {
    case 'inputNumber':
    case 'number':
      return precision >= 2 ? 'AMOUNT' : 'NUMBER'
    case 'input':
      if (props?.type === 'number') return precision >= 2 ? 'AMOUNT' : 'NUMBER'
      if (props?.type === 'date') return 'DATE'
      return 'TEXT'
    case 'textarea':
      return 'TEXT'
    case 'radio':
      return 'OPTION'
    case 'select':
      return props?.multiple === true ? 'MULTI_OPTION' : 'OPTION'
    case 'checkbox':
      return hasOptions ? 'MULTI_OPTION' : 'BOOLEAN'
    case 'switch':
      if (
        props &&
        (['activeValue', 'active-value'].some((key) => key in props && props[key] !== true) ||
          ['inactiveValue', 'inactive-value'].some((key) => key in props && props[key] !== false))
      )
        return null
      return 'BOOLEAN'
    case 'datePicker':
    case 'date': {
      const pickerType = props && typeof props.type === 'string' ? props.type : ''
      return !pickerType || pickerType === 'date' ? 'DATE' : null
    }
    case 'dept':
    case 'deptSelect':
    case 'department':
      return 'DEPT'
    case 'user':
    case 'userSelect':
    case 'person':
      return 'USER'
    default:
      return null
  }
}

/** 保留系统字段：目录固定为受信任定义，不接受通用表单同名控件改写类型/标题（review #587）。 */
const SYSTEM_CONDITION_FIELDS: Record<string, Pick<DesignConditionField, 'label' | 'type'>> = {
  applicantId: { label: '申请人', type: 'USER' },
  applicantDeptId: { label: '申请部门', type: 'DEPT' },
}

/** 从 form-create 规则数组提取条件字段目录（与服务端 ConditionFieldCatalog 同口径）。 */
export function conditionFieldsFromForm(formPropsText: string): DesignConditionField[] {
  let parsed: unknown
  try {
    parsed = formPropsText ? JSON.parse(formPropsText) : []
  } catch {
    return []
  }
  if (!Array.isArray(parsed)) return []
  const fields: DesignConditionField[] = []
  const seen = new Set<string>()
  const walk = (rules: unknown[], inheritedHidden: boolean) => {
    for (const raw of rules) {
      if (!raw || typeof raw !== 'object' || Array.isArray(raw)) continue
      const rule = raw as Record<string, unknown>
      const hidden = inheritedHidden || rule.hidden === true || rule.type === 'hidden'
      const field = typeof rule.field === 'string' ? rule.field.trim() : ''
      if (field && !seen.has(field)) {
        seen.add(field)
        if (!hidden) {
          const props =
            rule.props && typeof rule.props === 'object' && !Array.isArray(rule.props)
              ? (rule.props as Record<string, unknown>)
              : null
          const system = SYSTEM_CONDITION_FIELDS[field]
          const type = system?.type || formControlType(rule.type, props, rule)
          if (type) {
            const title =
              system?.label ||
              (typeof rule.title === 'string' && rule.title.trim() ? rule.title : field)
            const options = system ? [] : formOptionsOf(rule, props)
            fields.push({
              field,
              label: title,
              type,
              operators: conditionOperatorsForType(type),
              ...(options.length ? { options } : {}),
            })
          }
        }
      }
      if (Array.isArray(rule.children)) walk(rule.children, hidden)
    }
  }
  walk(parsed, false)
  return fields
}

/** 服务端业务条件字段目录（#577/#578）的形状校验：不认识的内容明确失败，不静默丢字段。 */
export function parseConditionFieldCatalog(value: unknown): DesignConditionField[] {
  if (!Array.isArray(value)) throw new Error('业务条件字段目录格式无效')
  const knownTypes = new Set<string>(DESIGN_CONDITION_FIELD_TYPES.map((item) => item.value))
  const knownOperators = new Set<string>(DESIGN_CONDITION_OPERATORS.map((item) => item.value))
  return value.map((raw) => {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
      throw new Error('业务条件字段目录格式无效')
    }
    const record = raw as Record<string, unknown>
    const field = typeof record.field === 'string' ? record.field.trim() : ''
    if (!field) throw new Error('业务条件字段目录格式无效')
    const type = typeof record.type === 'string' ? record.type : ''
    if (!knownTypes.has(type)) throw new Error('业务条件字段类型不受支持')
    const label =
      typeof record.label === 'string' && record.label.trim() ? record.label.trim() : field
    const operators = Array.isArray(record.operators)
      ? record.operators.filter(
          (item): item is DesignConditionOperator =>
            typeof item === 'string' && knownOperators.has(item),
        )
      : []
    const options = formOptionsOf(record, null)
    return {
      field,
      label,
      type: type as DesignConditionFieldType,
      operators,
      ...(options.length ? { options } : {}),
    }
  })
}

export function conditionFieldTypeLabel(type: string): string {
  return DESIGN_CONDITION_FIELD_TYPES.find((item) => item.value === type)?.label || type
}

export function conditionOperatorLabel(operator: string): string {
  return DESIGN_CONDITION_OPERATORS.find((item) => item.value === operator)?.label || operator
}

export function conditionFieldLabel(
  fields: readonly DesignConditionField[],
  fieldId: string,
): string {
  if (!fieldId) return '未选字段'
  return fields.find((field) => field.field === fieldId)?.label || fieldId
}

const THRESHOLDLESS_OPERATORS: ReadonlySet<string> = new Set(['IS_TRUE', 'IS_FALSE', 'IS_EMPTY'])

export function conditionSummary(
  groups: DesignConditionGroup[],
  fields: readonly DesignConditionField[],
): string {
  if (!groups.length) return '尚未配置条件'
  const groupTexts = groups.map((group) => {
    if (!group.conditions.length) return '尚未配置条件'
    return group.conditions
      .map((condition) => {
        const fieldLabel = conditionFieldLabel(fields, condition.field)
        const operatorLabel =
          DESIGN_CONDITION_OPERATORS.find((item) => item.value === condition.operator)?.label ||
          '未选比较方式'
        if (THRESHOLDLESS_OPERATORS.has(condition.operator)) {
          return `${fieldLabel} ${operatorLabel}`
        }
        if (condition.operator === 'BETWEEN') {
          const value = condition.value || '?'
          const valueTo = condition.valueTo || '?'
          return `${fieldLabel} ${operatorLabel} ${value} 至 ${valueTo}`
        }
        if (OPTION_MULTI_OPERATORS.has(condition.operator)) {
          const tokens = optionThresholdTokensOrNull(condition.value)
          if (tokens && tokens.length) {
            return `${fieldLabel} ${operatorLabel} ${tokens.join(',')}`
          }
        }
        return `${fieldLabel} ${operatorLabel} ${condition.value || '未填阈值'}`
      })
      .join(' 且 ')
  })
  return groupTexts.join(' 或 ')
}

const ISO_DATE_PATTERN = /^(\d{4})-(\d{2})-(\d{2})$/

function isIsoDateText(text: string): boolean {
  const match = ISO_DATE_PATTERN.exec(text.trim())
  if (!match) return false
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  if (month < 1 || month > 12 || day < 1 || day > 31) return false
  const date = new Date(Date.UTC(year, month - 1, day))
  return (
    date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day
  )
}

const OPTION_MULTI_OPERATORS: ReadonlySet<string> = new Set([
  'ONE_OF',
  'CONTAINS_ANY',
  'CONTAINS_ALL',
])

type ReachValue = null | number | string | boolean | string[]

const MAX_REACH_COMBINATIONS = 200_000
const MAX_MULTI_OPTION_TOKENS = 10
const MAX_TEXT_LITERALS = 8
const TEXT_SEPARATOR = '\u0001'

function splitTokens(text: string): string[] {
  return text
    .trim()
    .split(/[\s,，;；]+/)
    .map((token) => token.trim())
    .filter((token) => token.length > 0)
}

/**
 * 选项阈值解析（与服务端 ConditionOperatorMatcher.optionTokens 同口径）：
 * JSON 字符串数组无损保留空格、逗号、分号与引号，非数组形态回退旧空白/逗号/分号切分。
 */
export function optionThresholdTokens(text: string): string[] {
  const trimmed = text.trim()
  if (!trimmed) return []
  if (!trimmed.startsWith('[')) return splitTokens(text)
  let parsed: unknown
  try {
    parsed = JSON.parse(trimmed)
  } catch {
    throw new Error('invalid option threshold')
  }
  if (!Array.isArray(parsed)) throw new Error('invalid option threshold')
  const tokens: string[] = []
  const seen = new Set<string>()
  for (const item of parsed) {
    if (typeof item !== 'string') throw new Error('invalid option threshold')
    const token = item.trim()
    if (!token) throw new Error('invalid option threshold')
    if (!seen.has(token)) {
      seen.add(token)
      tokens.push(token)
    }
  }
  return tokens
}

function optionThresholdTokensOrNull(text: string): string[] | null {
  try {
    return optionThresholdTokens(text)
  } catch {
    return null
  }
}

function hasValidOptionTokens(text: string): boolean {
  const tokens = optionThresholdTokensOrNull(text)
  return tokens != null && tokens.length > 0
}

function isEmptyReachValue(value: ReachValue): boolean {
  if (value == null) return true
  if (typeof value === 'string') return value.trim() === ''
  if (Array.isArray(value)) return value.length === 0
  return false
}

function reachLabel(name: string, id: string): string {
  return name.trim() ? name : id
}

function conditionLooksComplete(
  condition: DesignCondition,
  field: DesignConditionField | undefined,
): field is DesignConditionField {
  if (!condition.field || !field) return false
  if (!condition.operator || !field.operators.includes(condition.operator)) return false
  if (THRESHOLDLESS_OPERATORS.has(condition.operator) || field.type === 'BOOLEAN') return true
  if (!condition.value.trim()) return false
  if (field.type === 'AMOUNT' || field.type === 'NUMBER') {
    if (!DECIMAL_PATTERN.test(condition.value.trim())) return false
    if (condition.operator === 'BETWEEN') {
      if (!condition.valueTo.trim() || !DECIMAL_PATTERN.test(condition.valueTo.trim())) return false
      if (Number(condition.value.trim()) > Number(condition.valueTo.trim())) return false
    }
    return true
  }
  if (field.type === 'DATE') {
    if (!isIsoDateText(condition.value)) return false
    if (condition.operator === 'BETWEEN') {
      if (!isIsoDateText(condition.valueTo)) return false
      if (condition.value.trim() > condition.valueTo.trim()) return false
    }
    return true
  }
  if (field.type === 'USER' || field.type === 'DEPT') {
    return ID_LIST_PATTERN.test(condition.value.trim())
  }
  if (field.type === 'MULTI_OPTION') return hasValidOptionTokens(condition.value)
  if (field.type === 'OPTION' && condition.operator === 'ONE_OF') {
    return hasValidOptionTokens(condition.value)
  }
  return true
}

function shiftIsoDate(iso: string, days: number): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso.trim())
  if (!match) return iso
  const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])))
  date.setUTCDate(date.getUTCDate() + days)
  const year = String(date.getUTCFullYear()).padStart(4, '0')
  const month = String(date.getUTCMonth() + 1).padStart(2, '0')
  const day = String(date.getUTCDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

function daysBetweenIso(from: string, to: string): number {
  const parse = (iso: string) => {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso.trim())
    if (!match) return NaN
    return Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]))
  }
  return Math.round((parse(to) - parse(from)) / 86_400_000)
}

function numericReachCandidates(conditions: DesignCondition[]): ReachValue[] {
  const thresholds = new Set<number>()
  for (const condition of conditions) {
    const value = Number(condition.value.trim())
    if (!Number.isFinite(value)) throw new Error('invalid threshold')
    thresholds.add(value)
    if (condition.operator === 'BETWEEN') {
      const upper = Number(condition.valueTo.trim())
      if (!Number.isFinite(upper)) throw new Error('invalid threshold')
      thresholds.add(upper)
    }
  }
  const sorted = [...thresholds].sort((left, right) => left - right)
  const values: ReachValue[] = [null]
  if (!sorted.length) {
    values.push(0)
    return values
  }
  for (let index = 0; index < sorted.length; index++) {
    const point = sorted[index]
    values.push(point)
    if (index + 1 < sorted.length) {
      values.push((point + sorted[index + 1]) / 2)
    }
  }
  values.push(sorted[0] - 1, sorted[sorted.length - 1] + 1)
  return values
}

function dateReachCandidates(conditions: DesignCondition[]): ReachValue[] {
  const thresholds = new Set<string>()
  for (const condition of conditions) {
    if (!isIsoDateText(condition.value)) throw new Error('invalid date')
    thresholds.add(condition.value.trim())
    if (condition.operator === 'BETWEEN') {
      if (!isIsoDateText(condition.valueTo)) throw new Error('invalid date')
      thresholds.add(condition.valueTo.trim())
    }
  }
  const sorted = [...thresholds].sort()
  const values: ReachValue[] = [null]
  if (!sorted.length) {
    values.push('2000-01-01')
    return values
  }
  for (let index = 0; index < sorted.length; index++) {
    const point = sorted[index]
    values.push(point)
    if (index + 1 < sorted.length && daysBetweenIso(point, sorted[index + 1]) > 1) {
      values.push(shiftIsoDate(point, 1))
    }
  }
  values.push(shiftIsoDate(sorted[0], -1), shiftIsoDate(sorted[sorted.length - 1], 1))
  return values
}

function optionReachCandidates(conditions: DesignCondition[]): ReachValue[] {
  const literals = new Set<string>()
  for (const condition of conditions) {
    if (condition.operator === 'ONE_OF') {
      for (const token of optionThresholdTokens(condition.value)) literals.add(token)
    } else if (condition.value.trim()) {
      literals.add(condition.value.trim())
    }
  }
  let sentinel = '__cond_other__'
  while (literals.has(sentinel)) sentinel += '_'
  return [null, ...literals, sentinel]
}

function membershipReachCandidates(conditions: DesignCondition[]): ReachValue[] {
  const ids = new Set<string>()
  for (const condition of conditions) {
    for (const token of splitTokens(condition.value)) ids.add(token)
  }
  let sentinel = 999_999_999
  while (ids.has(String(sentinel))) sentinel++
  return [null, ...ids, String(sentinel)]
}

function multiOptionReachCandidates(conditions: DesignCondition[]): ReachValue[] | null {
  const tokens = new Set<string>()
  for (const condition of conditions) {
    for (const token of optionThresholdTokens(condition.value)) tokens.add(token)
  }
  if (tokens.size > MAX_MULTI_OPTION_TOKENS) return null
  const ordered = [...tokens]
  const values: ReachValue[] = [null]
  const total = 1 << ordered.length
  for (let mask = 1; mask < total; mask++) {
    const subset: string[] = []
    for (let bit = 0; bit < ordered.length; bit++) {
      if (mask & (1 << bit)) subset.push(ordered[bit])
    }
    values.push(subset)
  }
  return values
}

function textReachCandidates(conditions: DesignCondition[]): ReachValue[] | null {
  const literals = new Set<string>()
  for (const condition of conditions) {
    if (condition.operator === 'IS_EMPTY') continue
    const value = condition.value.trim()
    if (value) literals.add(value)
  }
  const ordered = [...literals]
  const values: ReachValue[] = [null, '']
  if (!ordered.length) {
    values.push('x')
    return values
  }
  if (ordered.length > MAX_TEXT_LITERALS) return null
  values.push(TEXT_SEPARATOR)
  for (const literal of ordered) {
    values.push(literal, literal + TEXT_SEPARATOR)
  }
  const total = 1 << ordered.length
  for (let mask = 1; mask < total; mask++) {
    const parts: string[] = []
    for (let bit = 0; bit < ordered.length; bit++) {
      if (mask & (1 << bit)) parts.push(ordered[bit])
    }
    values.push(parts.join(TEXT_SEPARATOR))
  }
  return values
}

function reachCandidatesFor(
  field: DesignConditionField,
  conditions: DesignCondition[],
): ReachValue[] | null {
  switch (field.type) {
    case 'AMOUNT':
    case 'NUMBER':
      return numericReachCandidates(conditions)
    case 'DATE':
      return dateReachCandidates(conditions)
    case 'BOOLEAN':
      return [null, true, false]
    case 'OPTION':
      return optionReachCandidates(conditions)
    case 'MULTI_OPTION':
      return multiOptionReachCandidates(conditions)
    case 'USER':
    case 'DEPT':
      return membershipReachCandidates(conditions)
    case 'TEXT':
      return textReachCandidates(conditions)
  }
}

function evaluateReachRule(
  condition: DesignCondition,
  field: DesignConditionField,
  raw: ReachValue,
): boolean {
  if (condition.operator === 'IS_EMPTY') return isEmptyReachValue(raw)
  if (isEmptyReachValue(raw)) return false
  switch (field.type) {
    case 'AMOUNT':
    case 'NUMBER': {
      const actual = raw as number
      const expected = Number(condition.value.trim())
      switch (condition.operator) {
        case 'GT':
          return actual > expected
        case 'GTE':
          return actual >= expected
        case 'EQ':
          return actual === expected
        case 'NE':
          return actual !== expected
        case 'LT':
          return actual < expected
        case 'LTE':
          return actual <= expected
        case 'BETWEEN': {
          const upper = Number(condition.valueTo.trim())
          return actual >= expected && actual <= upper
        }
        default:
          return false
      }
    }
    case 'DATE': {
      const actual = (raw as string).trim()
      const expected = condition.value.trim()
      if (condition.operator === 'BEFORE') return actual < expected
      if (condition.operator === 'AFTER') return actual > expected
      if (condition.operator === 'BETWEEN') {
        const upper = condition.valueTo.trim()
        return actual >= expected && actual <= upper
      }
      return false
    }
    case 'BOOLEAN': {
      const actual = raw as boolean
      if (condition.operator === 'IS_TRUE') return actual === true
      if (condition.operator === 'IS_FALSE') return actual === false
      return false
    }
    case 'OPTION': {
      const actual = String(raw).trim()
      if (condition.operator === 'EQ') return actual === condition.value.trim()
      if (condition.operator === 'NE') return actual !== condition.value.trim()
      if (condition.operator === 'ONE_OF')
        return optionThresholdTokens(condition.value).includes(actual)
      return false
    }
    case 'MULTI_OPTION': {
      const actual = raw as string[]
      const expected = optionThresholdTokens(condition.value)
      if (condition.operator === 'CONTAINS_ANY') {
        return expected.some((token) => actual.includes(token))
      }
      if (condition.operator === 'CONTAINS_ALL') {
        return expected.length > 0 && expected.every((token) => actual.includes(token))
      }
      return false
    }
    case 'USER':
    case 'DEPT': {
      const actual = String(raw).trim()
      const contained = splitTokens(condition.value).includes(actual)
      return condition.operator === 'IN' ? contained : !contained
    }
    case 'TEXT': {
      const actual = String(raw).trim()
      const expected = condition.value.trim()
      if (condition.operator === 'EQ') return actual === expected
      if (condition.operator === 'CONTAINS') return actual.includes(expected)
      return false
    }
  }
}

function analyzeConditionReachability(
  node: ConditionNode,
  fieldsMap: Map<string, DesignConditionField>,
): DesignIssue[] {
  if (!node.name.trim() || !node.defaultBranch || !node.branches.length) return []
  for (const branch of node.branches) {
    if (!branch.name.trim() || !branch.groups.length) return []
    for (const group of branch.groups) {
      if (!group.conditions.length) return []
      for (const condition of group.conditions) {
        const field = fieldsMap.get(condition.field)
        if (!conditionLooksComplete(condition, field)) return []
      }
    }
  }
  const rulesByField = new Map<string, DesignCondition[]>()
  for (const branch of node.branches) {
    for (const group of branch.groups) {
      for (const condition of group.conditions) {
        const bucket = rulesByField.get(condition.field)
        if (bucket) bucket.push(condition)
        else rulesByField.set(condition.field, [condition])
      }
    }
  }
  const fieldOrder = [...rulesByField.keys()]
  const fieldDefs = new Map<string, DesignConditionField>()
  const candidates = new Map<string, ReachValue[]>()
  let combinations = 1
  try {
    for (const fieldId of fieldOrder) {
      const field = fieldsMap.get(fieldId)
      if (!field) return []
      const values = reachCandidatesFor(field, rulesByField.get(fieldId) ?? [])
      if (!values || !values.length) return []
      fieldDefs.set(fieldId, field)
      candidates.set(fieldId, values)
      combinations *= values.length
      if (combinations > MAX_REACH_COMBINATIONS) return []
    }
  } catch {
    return []
  }

  const branchCount = node.branches.length
  const standalone = new Array<boolean>(branchCount).fill(false)
  const reachable = new Array<boolean>(branchCount).fill(false)
  const overlap = Array.from({ length: branchCount }, () =>
    new Array<boolean>(branchCount).fill(false),
  )
  const assignment = new Map<string, ReachValue>()
  const branchMatches = (branch: ConditionBranch): boolean => {
    for (const group of branch.groups) {
      let all = true
      for (const condition of group.conditions) {
        const field = fieldDefs.get(condition.field)
        if (
          !field ||
          !evaluateReachRule(condition, field, assignment.get(condition.field) ?? null)
        ) {
          all = false
          break
        }
      }
      if (all) return true
    }
    return false
  }
  const evaluateAll = (): void => {
    const matched = node.branches.map((branch) => branchMatches(branch))
    for (let index = 0; index < branchCount; index++) {
      if (!matched[index]) continue
      standalone[index] = true
      let preempted = false
      for (let earlier = 0; earlier < index; earlier++) {
        if (matched[earlier]) {
          overlap[index][earlier] = true
          overlap[earlier][index] = true
          preempted = true
        }
      }
      if (!preempted) reachable[index] = true
    }
  }
  const enumerate = (index: number): void => {
    if (index === fieldOrder.length) {
      evaluateAll()
      return
    }
    const fieldId = fieldOrder[index]
    for (const value of candidates.get(fieldId) ?? []) {
      assignment.set(fieldId, value)
      enumerate(index + 1)
    }
    assignment.delete(fieldId)
  }
  enumerate(0)

  const issues: DesignIssue[] = []
  const nodeLabel = reachLabel(node.name, node.id)
  for (let index = 0; index < branchCount; index++) {
    const branch = node.branches[index]
    const branchLabel = reachLabel(branch.name, branch.id)
    if (!standalone[index]) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        branchId: branch.id,
        message: `条件分支节点[${nodeLabel}]的分支[${branchLabel}]永远不可达：分支内条件相互矛盾，没有任何取值可以满足`,
      })
      continue
    }
    if (!reachable[index]) {
      const covering: string[] = []
      for (let earlier = 0; earlier < index; earlier++) {
        if (overlap[index][earlier]) {
          covering.push(reachLabel(node.branches[earlier].name, node.branches[earlier].id))
        }
      }
      const coveringText = covering.length ? `更高优先级分支[${covering.join('、')}]` : '前面的分支'
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        branchId: branch.id,
        message: `条件分支节点[${nodeLabel}]的分支[${branchLabel}]永远不可达：${coveringText}已覆盖其全部取值`,
      })
      continue
    }
    for (let earlier = 0; earlier < index; earlier++) {
      if (!overlap[index][earlier]) continue
      const earlierBranch = node.branches[earlier]
      issues.push({
        level: 'warning',
        nodeId: node.id,
        branchId: branch.id,
        message: `条件分支节点[${nodeLabel}]的分支[${branchLabel}]与更高优先级分支[${reachLabel(earlierBranch.name, earlierBranch.id)}]存在部分重叠，重叠取值按更高优先级分支流转`,
      })
      break
    }
  }
  return issues
}

interface ApprovalPathProbe {
  approvalFree: boolean
  text?: string
  nodeId?: string
  branchId?: string
}

function combinePathProbe(
  condition: ConditionNode,
  branchName: string,
  branchId: string,
  branchProbe: ApprovalPathProbe,
  tailProbe: ApprovalPathProbe,
): ApprovalPathProbe {
  if (branchProbe.text) return branchProbe
  if (tailProbe.text) return tailProbe
  const nodeLabel = reachLabel(condition.name, condition.id)
  const branchLabel = reachLabel(branchName, branchId)
  return {
    approvalFree: true,
    text: `条件分支节点[${nodeLabel}]的分支[${branchLabel}]`,
    nodeId: condition.id,
    branchId,
  }
}

function probeApprovalFreePath(nodes: DesignNode[]): ApprovalPathProbe {
  for (let index = 0; index < nodes.length; index++) {
    const node = nodes[index]
    if (isApprovalNode(node)) return { approvalFree: false }
    const tailProbe = probeApprovalFreePath(nodes.slice(index + 1))
    if (isParallelNode(node)) {
      // 与服务端 ProcessDesignDefinition.probeApprovalFreePath 同口径：并行后有公共尾段审批
      // 则所有执行都经过它，直接短路；并行路径同时执行（合取语义），仅当全部路径都无审批时
      // 才存在无审批路径，定位取首条无审批路径（review 5107757318）。
      if (!tailProbe.approvalFree) return { approvalFree: false }
      if (node.paths.length === 0) {
        return {
          approvalFree: true,
          text: `并行节点[${reachLabel(node.name, node.id)}]`,
          nodeId: node.id,
        }
      }
      let firstFree: { probe: ApprovalPathProbe; path: ParallelPath } | null = null
      for (const path of node.paths) {
        const pathProbe = probeApprovalFreePath(path.nodes)
        if (!pathProbe.approvalFree) return { approvalFree: false }
        if (!firstFree) firstFree = { probe: pathProbe, path }
      }
      const first = firstFree as { probe: ApprovalPathProbe; path: ParallelPath }
      if (first.probe.text) return first.probe
      if (tailProbe.text) return tailProbe
      return {
        approvalFree: true,
        text: `并行节点[${reachLabel(node.name, node.id)}]的路径[${reachLabel(first.path.name, first.path.id)}]`,
        nodeId: node.id,
        branchId: first.path.id,
      }
    }
    if (!tailProbe.approvalFree) return { approvalFree: false }
    for (const branch of node.branches) {
      const branchProbe = probeApprovalFreePath(branch.nodes)
      if (branchProbe.approvalFree) {
        return combinePathProbe(node, branch.name, branch.id, branchProbe, tailProbe)
      }
    }
    if (node.defaultBranch) {
      const branchProbe = probeApprovalFreePath(node.defaultBranch.nodes)
      if (branchProbe.approvalFree) {
        return combinePathProbe(
          node,
          node.defaultBranch.name,
          node.defaultBranch.id,
          branchProbe,
          tailProbe,
        )
      }
    }
    return { approvalFree: false }
  }
  return { approvalFree: true }
}

function nodesContainApproval(nodes: DesignNode[]): boolean {
  return nodes.some((node) => {
    if (isApprovalNode(node)) return true
    if (isConditionNode(node)) {
      return (
        node.branches.some((branch) => nodesContainApproval(branch.nodes)) ||
        (node.defaultBranch ? nodesContainApproval(node.defaultBranch.nodes) : false)
      )
    }
    return node.paths.some((path) => nodesContainApproval(path.nodes))
  })
}

/** 发布检查问题清单（#576/#578）：阻断项 + 普通提示；不可达/重叠检查由 #579/#582 补齐。 */
export function designIssues(
  design: DesignDefinition,
  conditionFields?: readonly DesignConditionField[],
): DesignIssue[] {
  const issues: DesignIssue[] = []
  const approvals = allDesignNodes(design).filter(isApprovalNode)
  const conditions = allDesignNodes(design).filter(isConditionNode)
  const parallels = allDesignNodes(design).filter(isParallelNode)
  if (approvals.length === 0) {
    issues.push({ level: 'blocking', message: '流程至少需要一个审批节点' })
  }
  for (const node of parallels) {
    const label = node.name.trim() || node.id
    if (!node.name.trim()) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `并行节点[${node.id}]名称不能为空`,
      })
    }
    if (node.paths.length < 2) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `并行节点[${label}]至少需要两条路径`,
      })
    }
    for (const path of node.paths) {
      const pathLabel = path.name.trim() || path.id
      if (!path.name.trim()) {
        issues.push({
          level: 'blocking',
          nodeId: node.id,
          message: '并行路径名称不能为空',
        })
      }
      if (!nodesContainApproval(path.nodes)) {
        issues.push({
          level: 'blocking',
          nodeId: node.id,
          message: `并行节点[${label}]的路径[${pathLabel}]缺少审批节点`,
        })
      }
    }
  }
  for (const node of approvals) {
    const label = node.name.trim() || node.id
    if (!node.name.trim()) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${node.id}]名称不能为空`,
      })
    }
    if (!node.approver.sourceType) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]缺少审批人来源`,
      })
    } else if (targetSource(node.approver.sourceType) && node.approver.targetId === '') {
      const targetLabel =
        node.approver.sourceType === 'ROLE'
          ? '角色'
          : node.approver.sourceType === 'POST'
            ? '岗位'
            : '指定人员'
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]缺少${targetLabel}目标`,
      })
    }
    if (
      node.backupApprover?.sourceType &&
      targetSource(node.backupApprover.sourceType) &&
      node.backupApprover.targetId === ''
    ) {
      const targetLabel =
        node.backupApprover.sourceType === 'ROLE'
          ? '角色'
          : node.backupApprover.sourceType === 'POST'
            ? '岗位'
            : '指定人员'
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]的备用审批人缺少${targetLabel}目标`,
      })
    }
    if (node.timeLimitHours != null && !isValidDesignTimeLimit(node.timeLimitHours)) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]的办理时限无效`,
      })
    }
    if (node.selfApproval.mode === 'TRANSFER' && node.selfApproval.transferUser === '') {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]缺少转交人`,
      })
    }
    if (node.selfApproval.mode === 'ALLOW') {
      issues.push({
        level: 'warning',
        nodeId: node.id,
        message: `审批节点[${label}]允许自审，存在申请人审批本人申请的风险`,
      })
    }
  }
  for (const node of conditions) {
    const label = node.name.trim() || node.id
    if (!node.name.trim()) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `条件分支节点[${node.id}]名称不能为空`,
      })
    }
    if (conditionNodeDepth(design, node.id) > MAX_CONDITION_DEPTH) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: '条件分支最多嵌套三层',
      })
    }
    if (!node.defaultBranch) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `条件分支节点[${label}]缺少默认分支`,
      })
    }
    if (node.branches.length === 0) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `条件分支节点[${label}]缺少条件分支`,
      })
    }
    for (const branch of node.branches) {
      const branchLabel = branch.name.trim() || branch.id
      if (!branch.name.trim()) {
        issues.push({
          level: 'blocking',
          nodeId: node.id,
          message: `条件分支[${branchLabel}]名称不能为空`,
        })
      }
      if (branch.groups.length === 0) {
        issues.push({
          level: 'blocking',
          nodeId: node.id,
          message: `条件分支[${branchLabel}]缺少条件组`,
        })
      }
      for (const group of branch.groups) {
        if (group.conditions.length === 0) {
          issues.push({
            level: 'blocking',
            nodeId: node.id,
            message: `条件分支[${branchLabel}]缺少判断条件`,
          })
        }
        for (const condition of group.conditions) {
          if (!condition.field) {
            issues.push({
              level: 'blocking',
              nodeId: node.id,
              message: `条件分支[${branchLabel}]缺少条件字段`,
            })
            continue
          }
          if (conditionFields !== undefined) {
            const field = conditionFields.find((item) => item.field === condition.field)
            if (!field) {
              issues.push({
                level: 'blocking',
                nodeId: node.id,
                message: `条件字段[${condition.field}]不存在`,
              })
              continue
            }
            if (!condition.operator) {
              issues.push({
                level: 'blocking',
                nodeId: node.id,
                message: `条件分支[${branchLabel}]缺少比较方式`,
              })
              continue
            }
            if (!field.operators.includes(condition.operator)) {
              issues.push({
                level: 'blocking',
                nodeId: node.id,
                message: `条件字段[${field.label}]的比较方式无效`,
              })
              continue
            }
            const type = field.type
            if (type === 'AMOUNT' || type === 'NUMBER') {
              if (!condition.value.trim()) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              } else if (!DECIMAL_PATTERN.test(condition.value.trim())) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件字段[${field.label}]判断阈值无效`,
                })
              }
              if (condition.operator === 'BETWEEN') {
                if (!condition.valueTo.trim()) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件分支[${branchLabel}]缺少区间上限`,
                  })
                } else if (!DECIMAL_PATTERN.test(condition.valueTo.trim())) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件字段[${field.label}]区间上限无效`,
                  })
                } else if (
                  DECIMAL_PATTERN.test(condition.value.trim()) &&
                  Number(condition.value.trim()) > Number(condition.valueTo.trim())
                ) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件字段[${field.label}]区间下限不能大于上限`,
                  })
                }
              }
            } else if (type === 'USER' || type === 'DEPT') {
              if (!condition.value.trim()) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              } else if (!ID_LIST_PATTERN.test(condition.value.trim())) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件字段[${field.label}]判断阈值无效`,
                })
              }
            } else if (type === 'OPTION') {
              if (condition.operator === 'ONE_OF') {
                const tokens = optionThresholdTokensOrNull(condition.value)
                if (condition.value.trim() && tokens === null) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件字段[${field.label}]判断阈值无效`,
                  })
                } else if (!tokens || tokens.length === 0) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件分支[${branchLabel}]缺少判断阈值`,
                  })
                }
              } else if (!condition.value.trim()) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              }
            } else if (type === 'MULTI_OPTION') {
              const tokens = optionThresholdTokensOrNull(condition.value)
              if (condition.value.trim() && tokens === null) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件字段[${field.label}]判断阈值无效`,
                })
              } else if (!tokens || tokens.length === 0) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              }
            } else if (type === 'DATE') {
              if (!condition.value.trim()) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              } else if (!isIsoDateText(condition.value)) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件字段[${field.label}]判断阈值无效`,
                })
              }
              if (condition.operator === 'BETWEEN') {
                if (!condition.valueTo.trim()) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件分支[${branchLabel}]缺少区间上限`,
                  })
                } else if (!isIsoDateText(condition.valueTo)) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件字段[${field.label}]区间上限无效`,
                  })
                } else if (
                  isIsoDateText(condition.value) &&
                  condition.value.trim() > condition.valueTo.trim()
                ) {
                  issues.push({
                    level: 'blocking',
                    nodeId: node.id,
                    message: `条件字段[${field.label}]区间下限不能大于上限`,
                  })
                }
              }
            } else if (type === 'TEXT') {
              if (condition.operator !== 'IS_EMPTY' && !condition.value.trim()) {
                issues.push({
                  level: 'blocking',
                  nodeId: node.id,
                  message: `条件分支[${branchLabel}]缺少判断阈值`,
                })
              }
            }
          } else {
            if (!condition.operator) {
              issues.push({
                level: 'blocking',
                nodeId: node.id,
                message: `条件分支[${branchLabel}]缺少比较方式`,
              })
            } else if (
              !THRESHOLDLESS_OPERATORS.has(condition.operator) &&
              !condition.value.trim()
            ) {
              issues.push({
                level: 'blocking',
                nodeId: node.id,
                message: `条件分支[${branchLabel}]缺少判断阈值`,
              })
            }
          }
        }
      }
    }
  }
  if (approvals.length > 0) {
    const pathProbe = probeApprovalFreePath(design.nodes)
    if (pathProbe.approvalFree) {
      issues.push({
        level: 'blocking',
        ...(pathProbe.nodeId ? { nodeId: pathProbe.nodeId } : {}),
        ...(pathProbe.branchId ? { branchId: pathProbe.branchId } : {}),
        message: `存在从发起到结束没有审批节点的路径：${pathProbe.text ?? ''}`,
      })
    }
  }
  if (conditionFields !== undefined) {
    const fieldsMap = new Map(conditionFields.map((field) => [field.field, field]))
    for (const node of conditions) {
      issues.push(...analyzeConditionReachability(node, fieldsMap))
    }
  }
  const summary = designSummary(design)
  issues.push({
    level: 'info',
    message: `共 ${summary.nodeCount} 个审批节点，最长审批路径 ${summary.longestPath} 步，分支 ${summary.branchCount} 个`,
  })
  return issues
}

function pathApprovalCount(nodes: DesignNode[]): number {
  let approvals = 0
  for (let i = 0; i < nodes.length; i++) {
    const node = nodes[i]
    if (isApprovalNode(node)) {
      approvals++
      continue
    }
    const tail = pathApprovalCount(nodes.slice(i + 1))
    let branchMax: number
    if (isParallelNode(node)) {
      const pathCounts = node.paths.map((path) => pathApprovalCount(path.nodes))
      branchMax = pathCounts.length ? Math.max(...pathCounts) : 0
    } else {
      const branchCounts = node.branches.map((branch) => pathApprovalCount(branch.nodes))
      if (node.defaultBranch) branchCounts.push(pathApprovalCount(node.defaultBranch.nodes))
      branchMax = branchCounts.length ? Math.max(...branchCounts) : 0
    }
    return approvals + branchMax + tail
  }
  return approvals
}

export function designSummary(design: DesignDefinition): DesignSummary {
  const nodes = allDesignNodes(design)
  return {
    nodeCount: nodes.filter(isApprovalNode).length,
    branchCount: nodes
      .filter(isConditionNode)
      .reduce((total, node) => total + node.branches.length, 0),
    longestPath: pathApprovalCount(design.nodes),
  }
}
