import type { EntityId } from '@/types/domain'

/** 可视化流程设计定义版本（与 server ProcessDesignDefinition.SUPPORTED_VERSION 对齐）。 */
export const DESIGN_DEFINITION_VERSION = 1 as const

export const DESIGN_APPROVER_SOURCE_OPTIONS = [
  { value: 'USER', label: '指定人员' },
  { value: 'DEPT_LEADER', label: '部门负责人' },
  { value: 'ROLE', label: '角色' },
  { value: 'POST', label: '岗位' },
] as const

export const DESIGN_SELF_APPROVAL_OPTIONS = [
  { value: 'DENY', label: '禁止自审' },
  { value: 'ALLOW', label: '允许自审' },
  { value: 'TRANSFER', label: '转交指定人员' },
] as const

export type DesignSelfApprovalMode = (typeof DESIGN_SELF_APPROVAL_OPTIONS)[number]['value']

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
  selfApproval: DesignNodeSelfApproval
  position: { x: number; y: number }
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

export type DesignNode = ApprovalNode | ConditionNode

/** 保留旧名供既有调用方使用（审批节点）。 */
export type DesignNodeApproval = ApprovalNode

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

export function blankDesign(): DesignDefinition {
  return { version: DESIGN_DEFINITION_VERSION, nodes: [] }
}

export function isApprovalNode(node: DesignNode): node is ApprovalNode {
  return node.type === 'APPROVAL'
}

export function isConditionNode(node: DesignNode): node is ConditionNode {
  return node.type === 'CONDITION'
}

function cloneNodes(nodes: DesignNode[]): DesignNode[] {
  return nodes.map((node) => {
    if (isApprovalNode(node)) {
      return {
        id: node.id,
        type: 'APPROVAL',
        name: node.name,
        approver: { ...node.approver },
        selfApproval: { ...node.selfApproval },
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

function parseTargetId(value: unknown): EntityId | '' {
  if (value == null || value === '') return ''
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) return value.trim()
  throw new Error(DESIGN_ERROR)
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
  const selfApproval = parseSelfApproval(record.selfApproval)
  return { id, type: 'APPROVAL', name: base.name, approver, selfApproval, position: base.position }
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

function parseNode(value: unknown, seenIds: Set<string>, depth: number): DesignNode {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  if (depth > 3) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const rawId = record.id
  if (typeof rawId !== 'string' || !rawId.trim() || !NODE_ID_PATTERN.test(rawId.trim()))
    throw new Error(DESIGN_ERROR)
  const id = rawId.trim()
  if (seenIds.has(id)) throw new Error(DESIGN_ERROR)
  seenIds.add(id)
  if (typeof record.name !== 'string' || !record.name.trim()) throw new Error(DESIGN_ERROR)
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
  if (record.type !== 'CONDITION') throw new Error(DESIGN_ERROR)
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
      nodes: parseChildNodes(rawDefault.nodes, seenIds, depth + 1),
    }
  }
  return { id, type: 'CONDITION', name: record.name, branches, defaultBranch, position }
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
    nodes: parseChildNodes(record.nodes, seenIds, depth + 1),
  }
}

function parseChildNodes(value: unknown, seenIds: Set<string>, depth: number): DesignNode[] {
  if (value == null) return []
  if (!Array.isArray(value)) throw new Error(DESIGN_ERROR)
  return value.map((child) => parseNode(child, seenIds, depth))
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
  const seenIds = new Set<string>()
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: root.nodes.map((node) => parseNode(node, seenIds, 1)),
  }
}

function serializeApprover(approver: DesignNodeApprover) {
  if (approver.sourceType === 'DEPT_LEADER') return { sourceType: approver.sourceType }
  return approver.sourceType
    ? { sourceType: approver.sourceType, targetId: approver.targetId }
    : { sourceType: '' }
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
        ...(selfApproval ? { selfApproval } : {}),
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

function mapNodesDeep(nodes: DesignNode[], update: (node: DesignNode) => DesignNode): DesignNode[] {
  return nodes.map((node) => {
    if (isApprovalNode(node)) return update(node)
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
): { design: DesignDefinition; node: ConditionNode } {
  const id = nextConditionId(design)
  const node: ConditionNode = {
    id,
    type: 'CONDITION',
    name: `条件分支 ${allDesignNodes(design).filter(isConditionNode).length + 1}`,
    branches: [emptyBranch('branch_1', '条件分支 1')],
    defaultBranch: { id: `${id}_default`, name: '默认分支', nodes: [] },
    position: { x: design.nodes.length * 180, y: 80 },
  }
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
  const walk = (rules: unknown[]) => {
    for (const raw of rules) {
      if (!raw || typeof raw !== 'object' || Array.isArray(raw)) continue
      const rule = raw as Record<string, unknown>
      if (rule.hidden === true || rule.type === 'hidden') continue
      const field = typeof rule.field === 'string' ? rule.field.trim() : ''
      const props =
        rule.props && typeof rule.props === 'object' && !Array.isArray(rule.props)
          ? (rule.props as Record<string, unknown>)
          : null
      const type = formControlType(rule.type, props, rule)
      if (field && type && !seen.has(field)) {
        seen.add(field)
        const title = typeof rule.title === 'string' && rule.title.trim() ? rule.title : field
        const options = formOptionsOf(rule, props)
        fields.push({
          field,
          label: title,
          type,
          operators: conditionOperatorsForType(type),
          ...(options.length ? { options } : {}),
        })
      }
      if (Array.isArray(rule.children)) walk(rule.children)
    }
  }
  walk(parsed)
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

function hasThresholdTokens(text: string): boolean {
  return text
    .trim()
    .split(/[\s,，;；]+/)
    .some((token) => token.trim().length > 0)
}

/** 发布检查问题清单（#576/#578）：阻断项 + 普通提示；不可达/重叠检查由 #579/#582 补齐。 */
export function designIssues(
  design: DesignDefinition,
  conditionFields?: readonly DesignConditionField[],
): DesignIssue[] {
  const issues: DesignIssue[] = []
  const approvals = allDesignNodes(design).filter(isApprovalNode)
  const conditions = allDesignNodes(design).filter(isConditionNode)
  if (approvals.length === 0) {
    issues.push({ level: 'blocking', message: '流程至少需要一个审批节点' })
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
                if (!hasThresholdTokens(condition.value)) {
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
              if (!hasThresholdTokens(condition.value)) {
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
    const branchCounts = node.branches.map((branch) => pathApprovalCount(branch.nodes))
    if (node.defaultBranch) branchCounts.push(pathApprovalCount(node.defaultBranch.nodes))
    const branchMax = branchCounts.length ? Math.max(...branchCounts) : 0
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
