import type { EntityId } from '@/types/domain'
import {
  DESIGN_DEFINITION_VERSION,
  designNodeSelection,
  isParallelNode,
  parseDesignDefinitionText,
  serializeDesignDefinition,
  type DesignDefinition,
  type DesignNode,
} from './process-design'

/** 审批流程片段（#609，审批二期 P8a）：保存连续审批节点或条件分支为片段，插入独立副本。 */
export const DESIGN_FRAGMENT_API = '/admin/process/processTemplate/fragments'
export const DESIGN_FRAGMENT_NAME_MAX = 100
export const DESIGN_FRAGMENT_PAGE_SIZE = 50
export const DESIGN_FRAGMENT_UNSUPPORTED_MESSAGE = '流程片段只支持连续审批节点或条件分支'

export interface DesignFragment {
  id: EntityId
  name: string
  /** 片段节点摘要（审批节点数/条件分支数），来自服务端摘要字段（旧载荷可由定义计算）。 */
  summary: string
  createdBy?: EntityId
  createTime?: string
  updateTime?: string
}

export interface DesignFragmentDetail extends DesignFragment {
  definition: string
}

export interface DesignFragmentPage {
  fragments: DesignFragment[]
  total: number
}

export interface DesignFragmentCandidateOk {
  ok: true
  definition: string
  nodes: DesignNode[]
  summary: string
  suggestedName: string
}

export type DesignFragmentCandidate = DesignFragmentCandidateOk | { ok: false; reason: string }

export interface DesignFragmentAnchor {
  afterNodeId: string | null
  label: string
}

export interface DesignFragmentInsertPayload {
  designDefinition: string
  afterNodeId?: string
  versionId?: EntityId
}

export interface DesignFragmentInsertResult {
  fragmentId?: EntityId
  fragmentName?: string
  designDefinition: string
  design: DesignDefinition
  insertedNodeIds: string[]
}

function idOf(value: unknown): EntityId | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') return value.trim()
  return undefined
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

function optionalText(value: unknown): string | undefined {
  const text = textOf(value)
  return text === '' ? undefined : text
}

function countNode(node: DesignNode): { approvals: number; conditions: number } {
  if (node.type === 'APPROVAL') return { approvals: 1, conditions: 0 }
  if (node.type === 'PARALLEL') {
    let approvals = 0
    let conditions = 0
    for (const path of node.paths) {
      for (const child of path.nodes) {
        const counted = countNode(child)
        approvals += counted.approvals
        conditions += counted.conditions
      }
    }
    return { approvals, conditions }
  }
  let approvals = 0
  let conditions = 1
  for (const branch of node.branches) {
    for (const child of branch.nodes) {
      const counted = countNode(child)
      approvals += counted.approvals
      conditions += counted.conditions
    }
  }
  if (node.defaultBranch) {
    for (const child of node.defaultBranch.nodes) {
      const counted = countNode(child)
      approvals += counted.approvals
      conditions += counted.conditions
    }
  }
  return { approvals, conditions }
}

export function designNodesSummary(nodes: readonly DesignNode[]): string {
  let approvals = 0
  let conditions = 0
  for (const node of nodes) {
    const counted = countNode(node)
    approvals += counted.approvals
    conditions += counted.conditions
  }
  const parts: string[] = []
  if (approvals > 0) parts.push(`${approvals} 个审批节点`)
  if (conditions > 0) parts.push(`${conditions} 个条件分支`)
  return parts.length ? parts.join('、') : '空片段'
}

export function designFragmentSummary(definition: string): string {
  try {
    return designNodesSummary(parseDesignDefinitionText(definition).nodes)
  } catch {
    return '结构无法解析'
  }
}

function missingDefaultBranchMessage(node: DesignNode): string | null {
  if (node.type === 'PARALLEL') return DESIGN_FRAGMENT_UNSUPPORTED_MESSAGE
  if (node.type !== 'CONDITION') return null
  if (!node.defaultBranch) return `条件分支节点[${node.name}]缺少默认分支`
  for (const branch of node.branches) {
    for (const child of branch.nodes) {
      const message = missingDefaultBranchMessage(child)
      if (message) return message
    }
  }
  for (const child of node.defaultBranch.nodes) {
    const message = missingDefaultBranchMessage(child)
    if (message) return message
  }
  return null
}

/**
 * 当前同层连续选择能否保存为流程片段：只允许审批节点或条件分支（不含并行节点，
 * 条件分支须保留固定默认分支）；返回深拷贝定义与建议名称微文案。
 */
export function designFragmentCandidate(
  design: DesignDefinition,
  selectedNodeIds: readonly string[],
): DesignFragmentCandidate {
  if (!Array.isArray(selectedNodeIds) || selectedNodeIds.length === 0) {
    return { ok: false, reason: '请先选择要保存的连续审批节点或条件分支' }
  }
  const selection = designNodeSelection(design, selectedNodeIds)
  if (!selection.ok) return { ok: false, reason: selection.reason }
  if (selection.nodes.some((node) => isParallelNode(node))) {
    return { ok: false, reason: DESIGN_FRAGMENT_UNSUPPORTED_MESSAGE }
  }
  for (const node of selection.nodes) {
    const message = missingDefaultBranchMessage(node)
    if (message) return { ok: false, reason: message }
  }
  const definition = serializeDesignDefinition({
    version: DESIGN_DEFINITION_VERSION,
    nodes: selection.nodes,
  })
  const first = selection.nodes[0]
  const base = (first.name || first.id || '流程').trim() || '流程'
  const suggestedName = `${base.slice(0, DESIGN_FRAGMENT_NAME_MAX - 2)}片段`
  return {
    ok: true,
    definition,
    nodes: selection.nodes,
    summary: designNodesSummary(selection.nodes),
    suggestedName,
  }
}

/** 片段保存/修改名称解析：留空时使用建议名称，过长或空白明确拒绝。 */
export function resolveDesignFragmentName(
  rawName: string,
  suggestedName = '流程片段',
): { ok: true; name: string } | { ok: false; reason: string } {
  const name = (rawName || '').trim() || suggestedName.trim()
  if (!name) return { ok: false, reason: '流程片段名称不能为空' }
  if ([...name].length > DESIGN_FRAGMENT_NAME_MAX) {
    return { ok: false, reason: '流程片段名称过长' }
  }
  return { ok: true, name }
}

/**
 * 插入位置：有合法同层选择时插到所选最后一个节点之后（同容器）；否则追加到流程末尾。
 * 返回服务端 insert 接口使用的锚点节点标识与可展示文案。
 */
export function designFragmentInsertAnchor(
  design: DesignDefinition,
  selectedNodeIds: readonly string[],
): DesignFragmentAnchor {
  if (!Array.isArray(selectedNodeIds) || selectedNodeIds.length === 0) {
    return { afterNodeId: null, label: '追加到流程末尾' }
  }
  const selection = designNodeSelection(design, selectedNodeIds)
  if (!selection.ok) return { afterNodeId: null, label: '追加到流程末尾' }
  const last = selection.nodes[selection.nodes.length - 1]
  const label = (last.name || last.id).trim() || last.id
  return {
    afterNodeId: last.id,
    label: `插入到节点[${label}]之后`,
  }
}

export function parseDesignFragment(value: unknown): DesignFragment {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('流程片段列表格式无效')
  }
  const row = value as Record<string, unknown>
  const id = idOf(row.id)
  const name = textOf(row.name).trim()
  const definition = textOf(row.definition)
  const summary = optionalText(row.summary) || (definition ? designFragmentSummary(definition) : '')
  if (id === undefined || !name || !summary) {
    throw new Error('流程片段列表格式无效')
  }
  return {
    id,
    name,
    summary,
    ...(idOf(row.createdBy) !== undefined ? { createdBy: idOf(row.createdBy) } : {}),
    ...(optionalText(row.createTime) ? { createTime: optionalText(row.createTime) } : {}),
    ...(optionalText(row.updateTime) ? { updateTime: optionalText(row.updateTime) } : {}),
  }
}

export function parseDesignFragmentPage(value: unknown): DesignFragmentPage {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('流程片段列表格式无效')
  }
  const page = value as Record<string, unknown>
  if (!Array.isArray(page.records)) throw new Error('流程片段列表格式无效')
  const fragments = page.records.map(parseDesignFragment)
  const rawTotal = page.total
  const total =
    typeof rawTotal === 'number' && Number.isFinite(rawTotal) && rawTotal >= fragments.length
      ? rawTotal
      : fragments.length
  return { fragments, total }
}

export function parseDesignFragments(value: unknown): DesignFragment[] {
  return parseDesignFragmentPage(value).fragments
}

/** 详情解析：服务端按 id 读取返回完整定义（列表摘要不含定义）。 */
export function parseDesignFragmentDetail(value: unknown): DesignFragmentDetail {
  const fragment = parseDesignFragment(value)
  const definition = textOf((value as Record<string, unknown>).definition)
  if (!definition) throw new Error('流程片段列表格式无效')
  return { ...fragment, definition }
}

/** 解析插入结果：校验设计定义可解析且插入节点标识存在，避免把残缺结果落入编辑会话。 */
export function parseDesignFragmentInsert(value: unknown): DesignFragmentInsertResult {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('流程片段插入结果不完整')
  }
  const row = value as Record<string, unknown>
  const designDefinition = textOf(row.designDefinition)
  if (!designDefinition || !Array.isArray(row.insertedNodeIds)) {
    throw new Error('流程片段插入结果不完整')
  }
  let design: DesignDefinition
  try {
    design = parseDesignDefinitionText(designDefinition)
  } catch {
    throw new Error('流程片段插入结果不完整')
  }
  const insertedNodeIds: string[] = []
  for (const raw of row.insertedNodeIds) {
    if (typeof raw !== 'string' || !raw.trim()) {
      throw new Error('流程片段插入结果不完整')
    }
    insertedNodeIds.push(raw.trim())
  }
  const fragmentId = idOf(row.fragmentId)
  const fragmentName = optionalText(row.fragmentName)
  return {
    ...(fragmentId !== undefined ? { fragmentId } : {}),
    ...(fragmentName ? { fragmentName } : {}),
    designDefinition,
    design,
    insertedNodeIds,
  }
}

export function fragmentListRequest(page = 1, limit = DESIGN_FRAGMENT_PAGE_SIZE) {
  return {
    method: 'get' as const,
    url: DESIGN_FRAGMENT_API,
    params: { page, limit },
  }
}

export function fragmentDetailRequest(id: EntityId) {
  return {
    method: 'get' as const,
    url: `${DESIGN_FRAGMENT_API}/${encodeURIComponent(String(id))}`,
  }
}

export function fragmentSaveRequest(name: string, definition: string) {
  return { method: 'post' as const, url: DESIGN_FRAGMENT_API, data: { name, definition } }
}

export function fragmentUpdateRequest(id: EntityId, name: string, definition: string) {
  return {
    method: 'put' as const,
    url: `${DESIGN_FRAGMENT_API}/${encodeURIComponent(String(id))}`,
    data: { name, definition },
  }
}

export function fragmentDeleteRequest(id: EntityId) {
  return {
    method: 'delete' as const,
    url: `${DESIGN_FRAGMENT_API}/${encodeURIComponent(String(id))}`,
  }
}

export function fragmentInsertRequest(id: EntityId, payload: DesignFragmentInsertPayload) {
  return {
    method: 'post' as const,
    url: `${DESIGN_FRAGMENT_API}/${encodeURIComponent(String(id))}/insert`,
    data: {
      designDefinition: payload.designDefinition,
      ...(payload.afterNodeId ? { afterNodeId: payload.afterNodeId } : {}),
      ...(payload.versionId != null && payload.versionId !== ''
        ? { versionId: payload.versionId }
        : {}),
    },
  }
}
