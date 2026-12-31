import { reactive } from 'vue'
import type { ApiClient, EntityId } from '@/types/domain'
import { failureMessage } from '@/request/request-failure'

/** 流程包结构分析（#610，P8b）：报告只做结构分析，不改变实际可执行性。 */
export interface PackageExecutionBoundary {
  analysisScope: string
  structuralAnalysisOnly: boolean
  executabilityUnaffected: boolean
  executabilityBasis: string
  note: string
}

export interface PackageApproverRule {
  sourceType: string
  targetId?: EntityId
  targetName?: string
}

export interface PackageApprovalNode {
  nodeId: string
  nodeName: string
  nodeType: string
  bpmnAssignee: string
  bpmnCandidateUsers: readonly string[]
  bpmnCandidateGroups: readonly string[]
  approverRule: PackageApproverRule | null
  approverSource: string
  designerSupported: boolean
  designerNote: string
}

export interface PackageConditionBranch {
  gatewayId: string
  gatewayName: string
  gatewayType: string
  flowId: string
  flowName: string
  conditionExpression: string
  defaultBranch: boolean
  targetId: string
  targetName: string
  targetType: string
  designerExpressible: boolean
  reason: string
}

export interface PackageNodeRef {
  nodeId: string
  nodeName: string
  nodeType: string
}

export interface PackageParallelStructure {
  structureId: string
  name: string
  kind: string
  elementType: string
  role: string
  branchTargets: readonly PackageNodeRef[]
  sequential: boolean
  collection: string
  loopCardinality: string
  completionCondition: string
  designerExpressible: boolean
  reason: string
}

export interface PackageUnsupportedNode {
  nodeId: string
  nodeName: string
  nodeType: string
  category: string
  reason: string
  detail: string
}

export interface PackageLimitation {
  code: string
  message: string
}

export interface PackageReportSummary {
  approvalNodeCount: number
  conditionBranchCount: number
  parallelStructureCount: number
  unsupportedNodeCount: number
  designerExpressible: boolean
}

export interface PackageReport {
  analysisScope: string
  execution: PackageExecutionBoundary
  processDefinitionKey: string
  processName: string
  parseError: string
  approvalNodes: readonly PackageApprovalNode[]
  conditionBranches: readonly PackageConditionBranch[]
  parallelStructures: readonly PackageParallelStructure[]
  unsupportedNodes: readonly PackageUnsupportedNode[]
  limitations: readonly PackageLimitation[]
  summary: PackageReportSummary
}

export const PACKAGE_UNSUPPORTED_CATEGORY_LABELS: Record<string, string> = {
  PARALLEL: '并行',
  TIMER: '定时器',
  EVENT: '事件',
  BOUNDARY_EVENT: '边界事件',
  SUBPROCESS: '子流程',
  CALL_ACTIVITY: '调用活动',
  AUTOMATIC_TASK: '自动任务',
  GATEWAY: '网关',
  MULTI_INSTANCE: '多实例',
  OTHER: '其他',
}

export const PACKAGE_APPROVER_SOURCE_LABELS: Record<string, string> = {
  RULE: '已配置审批人规则',
  BPMN_ASSIGNEE: 'BPMN 写死 assignee',
  BPMN_CANDIDATE: 'BPMN 候选人/候选组',
  MISSING: '未配置审批人来源',
}

export const PACKAGE_RULE_SOURCE_LABELS: Record<string, string> = {
  DEPT_LEADER: '部门负责人',
  OLD_DEPT_LEADER: '原部门负责人',
  NEW_DEPT_LEADER: '目标部门负责人',
  ROLE: '角色',
  POST: '岗位',
  USER: '指定人员',
}

export const PACKAGE_PARALLEL_KIND_LABELS: Record<string, string> = {
  PARALLEL_GATEWAY: '并行网关',
  MULTI_INSTANCE: '多实例',
}

export const PACKAGE_PARALLEL_ROLE_LABELS: Record<string, string> = {
  FORK: '分叉',
  JOIN: '汇合',
  GATEWAY: '网关',
  MULTI_INSTANCE: '多实例',
}

export const PACKAGE_REPORT_INCOMPLETE_MESSAGE = '流程包结构分析结果不完整，请重试'

function fail(): Error {
  return new Error(PACKAGE_REPORT_INCOMPLETE_MESSAGE)
}

function asObject(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw fail()
  return value as Record<string, unknown>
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

function numberOf(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : 0
}

function stringList(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.filter((item): item is string => typeof item === 'string' && item !== '')
}

function arrayOf(value: unknown): unknown[] {
  if (!Array.isArray(value)) throw fail()
  return value
}

function parseExecution(value: unknown): PackageExecutionBoundary {
  const row = asObject(value)
  const note = textOf(row.note)
  if (!note) throw fail()
  return {
    analysisScope: textOf(row.analysisScope) || 'STRUCTURAL',
    structuralAnalysisOnly: row.structuralAnalysisOnly === true,
    executabilityUnaffected: row.executabilityUnaffected === true,
    executabilityBasis: textOf(row.executabilityBasis),
    note,
  }
}

function parseRule(value: unknown): PackageApproverRule | null {
  if (value == null) return null
  const row = asObject(value)
  const sourceType = textOf(row.sourceType)
  if (!sourceType) throw fail()
  const targetId = idOf(row.targetId)
  const targetName = optionalText(row.targetName)
  return {
    sourceType,
    ...(targetId === undefined ? {} : { targetId }),
    ...(targetName === undefined ? {} : { targetName }),
  }
}

function parseApprovalNode(value: unknown): PackageApprovalNode {
  const row = asObject(value)
  const nodeId = textOf(row.nodeId)
  if (!nodeId) throw fail()
  return {
    nodeId,
    nodeName: textOf(row.nodeName),
    nodeType: textOf(row.nodeType) || 'userTask',
    bpmnAssignee: textOf(row.bpmnAssignee),
    bpmnCandidateUsers: stringList(row.bpmnCandidateUsers),
    bpmnCandidateGroups: stringList(row.bpmnCandidateGroups),
    approverRule: parseRule(row.approverRule),
    approverSource: textOf(row.approverSource) || 'MISSING',
    designerSupported: row.designerSupported !== false,
    designerNote: textOf(row.designerNote),
  }
}

function parseConditionBranch(value: unknown): PackageConditionBranch {
  const row = asObject(value)
  const gatewayId = textOf(row.gatewayId)
  const flowId = textOf(row.flowId)
  if (!gatewayId || !flowId) throw fail()
  return {
    gatewayId,
    gatewayName: textOf(row.gatewayName),
    gatewayType: textOf(row.gatewayType) || 'exclusiveGateway',
    flowId,
    flowName: textOf(row.flowName),
    conditionExpression: textOf(row.conditionExpression),
    defaultBranch: row.defaultBranch === true,
    targetId: textOf(row.targetId),
    targetName: textOf(row.targetName),
    targetType: textOf(row.targetType),
    designerExpressible: row.designerExpressible === true,
    reason: textOf(row.reason),
  }
}

function parseNodeRef(value: unknown): PackageNodeRef {
  const row = asObject(value)
  const nodeId = textOf(row.nodeId)
  if (!nodeId) throw fail()
  return {
    nodeId,
    nodeName: textOf(row.nodeName),
    nodeType: textOf(row.nodeType),
  }
}

function parseParallelStructure(value: unknown): PackageParallelStructure {
  const row = asObject(value)
  const structureId = textOf(row.structureId)
  if (!structureId) throw fail()
  return {
    structureId,
    name: textOf(row.name),
    kind: textOf(row.kind),
    elementType: textOf(row.elementType),
    role: textOf(row.role),
    branchTargets: Array.isArray(row.branchTargets) ? row.branchTargets.map(parseNodeRef) : [],
    sequential: row.sequential === true,
    collection: textOf(row.collection),
    loopCardinality: textOf(row.loopCardinality),
    completionCondition: textOf(row.completionCondition),
    designerExpressible: row.designerExpressible === true,
    reason: textOf(row.reason),
  }
}

function parseUnsupportedNode(value: unknown): PackageUnsupportedNode {
  const row = asObject(value)
  const nodeId = textOf(row.nodeId)
  const category = textOf(row.category)
  const reason = textOf(row.reason)
  if (!nodeId || !category || !reason) throw fail()
  return {
    nodeId,
    nodeName: textOf(row.nodeName),
    nodeType: textOf(row.nodeType),
    category,
    reason,
    detail: textOf(row.detail),
  }
}

function parseLimitation(value: unknown): PackageLimitation {
  const row = asObject(value)
  const code = textOf(row.code)
  const message = textOf(row.message)
  if (!code || !message) throw fail()
  return { code, message }
}

function parseSummary(value: unknown): PackageReportSummary {
  const row = asObject(value)
  return {
    approvalNodeCount: numberOf(row.approvalNodeCount),
    conditionBranchCount: numberOf(row.conditionBranchCount),
    parallelStructureCount: numberOf(row.parallelStructureCount),
    unsupportedNodeCount: numberOf(row.unsupportedNodeCount),
    designerExpressible: row.designerExpressible === true,
  }
}

/** 解析服务端结构报告；形状不齐直接拒绝，不静默丢结构。 */
export function parsePackageReport(value: unknown): PackageReport {
  const row = asObject(value)
  return {
    analysisScope: textOf(row.analysisScope) || 'STRUCTURAL',
    execution: parseExecution(row.execution),
    processDefinitionKey: textOf(row.processDefinitionKey),
    processName: textOf(row.processName),
    parseError: textOf(row.parseError),
    approvalNodes: arrayOf(row.approvalNodes).map(parseApprovalNode),
    conditionBranches: arrayOf(row.conditionBranches).map(parseConditionBranch),
    parallelStructures: arrayOf(row.parallelStructures).map(parseParallelStructure),
    unsupportedNodes: arrayOf(row.unsupportedNodes).map(parseUnsupportedNode),
    limitations: arrayOf(row.limitations).map(parseLimitation),
    summary: parseSummary(row.summary),
  }
}

/** 上传响应里的报告是附加只读信息：缺失或形状不齐时不阻断上传主流程。 */
export function parseUploadedPackageReport(value: unknown): PackageReport | null {
  if (value == null) return null
  try {
    return parsePackageReport(value)
  } catch {
    return null
  }
}

export function packageReportRequest(id: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/packageReport/${encodeURIComponent(String(id))}`,
  }
}

export type PackageReportStatus = 'idle' | 'loading' | 'ready' | 'error'

export interface PackageReportState {
  report: PackageReport | null
  status: PackageReportStatus
  error: string
  versionId: EntityId
}

export interface PackageReportController {
  state: PackageReportState
  load(versionId: EntityId): Promise<void>
  reset(): void
  retry(): Promise<void>
}

const PACKAGE_REPORT_ERROR_FALLBACK = '流程包结构分析读取失败，请重试'

function packageReportErrorMessage(error: unknown): string {
  return (
    failureMessage(error) ||
    (error instanceof Error && error.message ? error.message : '') ||
    PACKAGE_REPORT_ERROR_FALLBACK
  )
}

/** 流程包结构分析加载状态机：切换版本/重试共用请求序号，过期响应直接丢弃。 */
export function createPackageReportController(request: ApiClient): PackageReportController {
  const state = reactive<PackageReportState>({
    report: null,
    status: 'idle',
    error: '',
    versionId: '',
  })
  let requestNumber = 0

  function reset(): void {
    requestNumber += 1
    state.report = null
    state.status = 'idle'
    state.error = ''
    state.versionId = ''
  }

  async function load(versionId: EntityId): Promise<void> {
    if (versionId == null || versionId === '') return
    const number = ++requestNumber
    state.versionId = versionId
    state.report = null
    state.status = 'loading'
    state.error = ''
    try {
      const response = await request(packageReportRequest(versionId))
      if (number !== requestNumber) return
      if (response.code !== 200) {
        throw new Error(response.message || PACKAGE_REPORT_ERROR_FALLBACK)
      }
      state.report = parsePackageReport(response.data)
      state.status = 'ready'
    } catch (error: unknown) {
      if (number !== requestNumber) return
      state.report = null
      state.status = 'error'
      state.error = packageReportErrorMessage(error)
    }
  }

  function retry(): Promise<void> {
    if (state.status !== 'error' || state.versionId === '') return Promise.resolve()
    return load(state.versionId)
  }

  return { state, load, reset, retry }
}

export interface PackageApprovalRow {
  key: string
  title: string
  nodeType: string
  approverText: string
  designerText: string
  note: string
}

export interface PackageConditionRow {
  key: string
  title: string
  branchText: string
  expressionText: string
  defaultText: string
  targetText: string
  designerText: string
  reason: string
}

export interface PackageParallelRow {
  key: string
  title: string
  kindText: string
  targetText: string
  designerText: string
  reason: string
}

export interface PackageUnsupportedRow {
  key: string
  title: string
  typeText: string
  categoryText: string
  reason: string
  detail: string
}

export interface PackageLimitationRow {
  key: string
  message: string
}

export interface PackageReportView {
  scopeText: string
  executabilityText: string
  executionNote: string
  summaryText: string
  expressibleText: string
  parseError: string
  approvalRows: readonly PackageApprovalRow[]
  conditionRows: readonly PackageConditionRow[]
  parallelRows: readonly PackageParallelRow[]
  unsupportedRows: readonly PackageUnsupportedRow[]
  limitationRows: readonly PackageLimitationRow[]
}

function ruleTargetText(rule: PackageApproverRule): string {
  const source = PACKAGE_RULE_SOURCE_LABELS[rule.sourceType] || rule.sourceType
  if (rule.targetId == null || rule.targetId === '') return source
  const target =
    rule.targetName && rule.targetName.trim() ? rule.targetName.trim() : `目标 #${rule.targetId}`
  return `${source}：${target}`
}

function approverText(node: PackageApprovalNode): string {
  if (node.approverRule) return ruleTargetText(node.approverRule)
  if (node.bpmnAssignee) return `BPMN 写死：${node.bpmnAssignee}`
  const candidates = [...node.bpmnCandidateUsers, ...node.bpmnCandidateGroups]
  if (candidates.length) return `BPMN 候选：${candidates.join('、')}`
  return PACKAGE_APPROVER_SOURCE_LABELS.MISSING || '未配置审批人来源'
}

function designerText(expressible: boolean): string {
  return expressible ? '可直接表达' : '不可直接表达（需人工重建）'
}

function parallelTargetText(structure: PackageParallelStructure): string {
  const targets = structure.branchTargets.map((target) => target.nodeName || target.nodeId)
  if (targets.length) return targets.join('、')
  const details: string[] = []
  if (structure.collection) details.push(`集合：${structure.collection}`)
  if (structure.loopCardinality) details.push(`基数：${structure.loopCardinality}`)
  if (structure.completionCondition) details.push(`完成条件：${structure.completionCondition}`)
  return details.join('；')
}

/** 把服务端报告投影成视图直接渲染的文案与行；不在页面里重算标签。 */
export function presentPackageReport(report: PackageReport): PackageReportView {
  const summary = report.summary
  const expressible = summary.designerExpressible
  return {
    scopeText: '结构分析（仅描述流程包结构与设计器表达限制）',
    executabilityText:
      '实际可执行性：不受本报告影响（原有上传、审批人检查、发布校验与执行入口保持不变）',
    executionNote: report.execution.note,
    summaryText:
      `审批节点 ${summary.approvalNodeCount} 个，条件分支 ${summary.conditionBranchCount} 条，` +
      `并行结构 ${summary.parallelStructureCount} 个，不支持节点 ${summary.unsupportedNodeCount} 个`,
    expressibleText:
      `可视化设计器可直接表达：${expressible ? '是' : '否（需人工重建）'}` +
      '（仅结构判断，不代表实际可执行性）',
    parseError: report.parseError,
    approvalRows: report.approvalNodes.map((node) => ({
      key: node.nodeId,
      title: node.nodeName || node.nodeId,
      nodeType: node.nodeType,
      approverText: approverText(node),
      designerText: node.designerSupported ? '支持' : '不支持',
      note: node.designerNote,
    })),
    conditionRows: report.conditionBranches.map((branch) => ({
      key: `${branch.gatewayId}:${branch.flowId}`,
      title: branch.gatewayName || branch.gatewayId,
      branchText: branch.flowName || branch.flowId,
      expressionText: branch.conditionExpression ? `条件表达式：${branch.conditionExpression}` : '',
      defaultText: branch.defaultBranch ? '默认分支' : '',
      targetText: branch.targetName || branch.targetId,
      designerText: designerText(branch.designerExpressible),
      reason: branch.reason,
    })),
    parallelRows: report.parallelStructures.map((structure) => ({
      key: structure.structureId,
      title: structure.name || structure.structureId,
      kindText: `${PACKAGE_PARALLEL_KIND_LABELS[structure.kind] || structure.kind} · ${
        PACKAGE_PARALLEL_ROLE_LABELS[structure.role] || structure.role
      }`,
      targetText: parallelTargetText(structure),
      designerText: designerText(structure.designerExpressible),
      reason: structure.reason,
    })),
    unsupportedRows: report.unsupportedNodes.map((node) => ({
      key: node.nodeId,
      title: node.nodeName || node.nodeId,
      typeText: node.nodeType,
      categoryText: PACKAGE_UNSUPPORTED_CATEGORY_LABELS[node.category] || node.category,
      reason: node.reason,
      detail: node.detail,
    })),
    limitationRows: report.limitations.map((item) => ({
      key: item.code,
      message: item.message,
    })),
  }
}
