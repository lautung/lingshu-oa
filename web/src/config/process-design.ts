import type { EntityId } from '@/types/domain'

/** 可视化流程设计定义版本（与 server ProcessDesignDefinition.SUPPORTED_VERSION 对齐）。 */
export const DESIGN_DEFINITION_VERSION = 1 as const

export const DESIGN_APPROVER_SOURCE_OPTIONS = [
  { value: 'DEPT_LEADER', label: '部门负责人' },
  { value: 'ROLE', label: '角色' },
  { value: 'POST', label: '岗位' },
] as const

export type DesignApproverSource = (typeof DESIGN_APPROVER_SOURCE_OPTIONS)[number]['value'] | ''

/** 节点审批人配置：sourceType 为空表示未配置（允许保存，发布清单标阻断）。 */
export interface DesignNodeApprover {
  sourceType: DesignApproverSource
  targetId: EntityId | ''
}

export interface DesignNode {
  id: string
  type: 'APPROVAL'
  name: string
  approver: DesignNodeApprover
  position: { x: number; y: number }
}

/**
 * 可视化设计定义（#572）：结构化 JSON 是可视化版本唯一编辑依据，不需要手写表达式。
 * 当前仅顺序审批节点；后续多级/条件分支/嵌套/自审策略在此结构上扩展。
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

export function blankDesign(): DesignDefinition {
  return { version: DESIGN_DEFINITION_VERSION, nodes: [] }
}

export function cloneDesign(design: DesignDefinition): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: design.nodes.map((node) => ({
      id: node.id,
      type: 'APPROVAL',
      name: node.name,
      approver: { ...node.approver },
      position: { ...node.position },
    })),
  }
}

function isApproverSource(value: unknown): value is DesignApproverSource {
  return value === '' || value === 'DEPT_LEADER' || value === 'ROLE' || value === 'POST'
}

function parseTargetId(value: unknown): EntityId | '' {
  if (value == null || value === '') return ''
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) return value.trim()
  throw new Error(DESIGN_ERROR)
}

function parseNode(value: unknown, seenIds: Set<string>): DesignNode {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(DESIGN_ERROR)
  const record = value as Record<string, unknown>
  const id = record.id
  if (typeof id !== 'string' || !id.trim() || !NODE_ID_PATTERN.test(id.trim()))
    throw new Error(DESIGN_ERROR)
  if (seenIds.has(id.trim())) throw new Error(DESIGN_ERROR)
  seenIds.add(id.trim())
  if (record.type !== 'APPROVAL') throw new Error(DESIGN_ERROR)
  if (typeof record.name !== 'string') throw new Error(DESIGN_ERROR)
  let approver: DesignNodeApprover = { sourceType: '', targetId: '' }
  if (record.approver != null) {
    if (typeof record.approver !== 'object' || Array.isArray(record.approver))
      throw new Error(DESIGN_ERROR)
    const raw = record.approver as Record<string, unknown>
    const sourceType = raw.sourceType ?? ''
    if (!isApproverSource(sourceType)) throw new Error(DESIGN_ERROR)
    approver = {
      sourceType,
      targetId: sourceType === 'ROLE' || sourceType === 'POST' ? parseTargetId(raw.targetId) : '',
    }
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
  return { id: id.trim(), type: 'APPROVAL', name: record.name, approver, position }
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
    nodes: root.nodes.map((node) => parseNode(node, seenIds)),
  }
}

export function serializeDesignDefinition(design: DesignDefinition): string {
  return JSON.stringify({
    version: DESIGN_DEFINITION_VERSION,
    nodes: design.nodes.map((node) => ({
      id: node.id,
      type: node.type,
      name: node.name,
      approver:
        node.approver.sourceType === 'DEPT_LEADER'
          ? { sourceType: node.approver.sourceType }
          : node.approver.sourceType
            ? { sourceType: node.approver.sourceType, targetId: node.approver.targetId }
            : { sourceType: '' },
      position: { x: node.position.x, y: node.position.y },
    })),
  })
}

function nextNodeId(nodes: DesignNode[]): string {
  let max = 0
  for (const node of nodes) {
    const match = /^node_(\d+)$/.exec(node.id)
    if (match) max = Math.max(max, Number(match[1]))
  }
  return `node_${max + 1}`
}

/** 通过加号插入审批节点：afterNodeId 给出时插在其后，否则追加到末尾。 */
export function addApprovalNode(
  design: DesignDefinition,
  afterNodeId?: string,
): { design: DesignDefinition; node: DesignNode } {
  const nodes = design.nodes.slice()
  const id = nextNodeId(nodes)
  const found = afterNodeId ? nodes.findIndex((node) => node.id === afterNodeId) : -1
  const index = found >= 0 ? found + 1 : nodes.length
  const node: DesignNode = {
    id,
    type: 'APPROVAL',
    name: `审批节点 ${nodes.length + 1}`,
    approver: { sourceType: '', targetId: '' },
    position: { x: index * 180, y: 0 },
  }
  nodes.splice(index, 0, node)
  return { design: { version: DESIGN_DEFINITION_VERSION, nodes }, node }
}

export function renameDesignNode(
  design: DesignDefinition,
  nodeId: string,
  name: string,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: design.nodes.map((node) => (node.id === nodeId ? { ...node, name } : node)),
  }
}

export function updateDesignNodeApprover(
  design: DesignDefinition,
  nodeId: string,
  change: Partial<DesignNodeApprover>,
): DesignDefinition {
  return {
    version: DESIGN_DEFINITION_VERSION,
    nodes: design.nodes.map((node) => {
      if (node.id !== nodeId) return node
      const sourceType = change.sourceType != null ? change.sourceType : node.approver.sourceType
      const sourceChanged =
        change.sourceType != null && change.sourceType !== node.approver.sourceType
      const targetId =
        sourceType === 'ROLE' || sourceType === 'POST'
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

/** 发布检查问题清单骨架（#572）：阻断项 + 普通提示；完整门禁由 #582/#583 补齐。 */
export function designIssues(design: DesignDefinition): DesignIssue[] {
  const issues: DesignIssue[] = []
  if (design.nodes.length === 0) {
    issues.push({ level: 'blocking', message: '流程至少需要一个审批节点' })
  }
  for (const node of design.nodes) {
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
    } else if (
      (node.approver.sourceType === 'ROLE' || node.approver.sourceType === 'POST') &&
      node.approver.targetId === ''
    ) {
      issues.push({
        level: 'blocking',
        nodeId: node.id,
        message: `审批节点[${label}]缺少${node.approver.sourceType === 'ROLE' ? '角色' : '岗位'}目标`,
      })
    }
  }
  const summary = designSummary(design)
  issues.push({
    level: 'info',
    message: `共 ${summary.nodeCount} 个审批节点，最长审批路径 ${summary.longestPath} 步，分支 ${summary.branchCount} 个`,
  })
  return issues
}

export function designSummary(design: DesignDefinition): DesignSummary {
  return {
    nodeCount: design.nodes.length,
    branchCount: 0,
    longestPath: design.nodes.length,
  }
}
