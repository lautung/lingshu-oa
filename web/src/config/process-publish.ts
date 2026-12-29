import type { EntityId } from '@/types/domain'
import type { DesignDefinition, DesignIssue, DesignSummary } from './process-design'
import { designSummary } from './process-design'

/** 发布检查问题级别（与服务端 PublishCheckService 同口径）。 */
export const PUBLISH_ISSUE_LEVEL_LABELS: Record<string, string> = {
  blocking: '阻断',
  warning: '警告',
  info: '提示',
}

export interface PublishCheckIssue {
  level: 'blocking' | 'warning' | 'info'
  code: string
  message: string
  nodeId?: string
  branchId?: string
}

export interface PublishCheckBranch {
  nodeId: string
  nodeName: string
  branchId: string
  branchName: string
  defaultBranch: boolean
  covered: boolean
}

export interface PublishCheckCoverage {
  totalBranches: number
  coveredBranches: number
  uncoveredBranches: number
  totalPaths?: number
  coveredPaths?: number
  uncoveredPaths?: number
  branches: readonly PublishCheckBranch[]
}

export interface PublishCheckStats {
  nodeCount: number
  longestPath: number
  branchCount: number
}

/** 服务端发布检查结果（GET publishCheck/{id}）。 */
export interface PublishCheckResult {
  versionId?: EntityId
  templateId?: EntityId
  versionNo?: number
  revision: number
  processSource?: string
  canPublish: boolean
  simulationValid: boolean
  contentFingerprint?: string
  simulationId?: EntityId
  simulationTime?: string
  blocking: readonly PublishCheckIssue[]
  warnings: readonly PublishCheckIssue[]
  infos: readonly PublishCheckIssue[]
  stats: PublishCheckStats
  coverage: PublishCheckCoverage | null
  warningFingerprint?: string
}

export interface DisplayPublishIssue {
  level: 'blocking' | 'warning' | 'info'
  message: string
  nodeId?: string
  branchId?: string
  code?: string
}

function parseError(): Error {
  return new Error('发布检查结果不完整，请重试')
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

function optionalNumberOf(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined
}

function parseLevel(value: unknown): PublishCheckIssue['level'] | null {
  if (value === 'blocking' || value === 'warning' || value === 'info') return value
  return null
}

function parseIssue(
  value: unknown,
  fallbackLevel: PublishCheckIssue['level'],
): PublishCheckIssue | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const message = textOf(row.message)
  if (!message) return null
  const level = parseLevel(row.level) ?? fallbackLevel
  const nodeId = optionalText(row.nodeId)
  const branchId = optionalText(row.branchId)
  return {
    level,
    code: textOf(row.code) || `${level}:${message}`,
    message,
    ...(nodeId === undefined ? {} : { nodeId }),
    ...(branchId === undefined ? {} : { branchId }),
  }
}

function parseIssues(
  value: unknown,
  fallbackLevel: PublishCheckIssue['level'],
): PublishCheckIssue[] {
  if (!Array.isArray(value)) return []
  return value
    .map((item) => parseIssue(item, fallbackLevel))
    .filter((item): item is PublishCheckIssue => item !== null)
}

function parseBranch(value: unknown): PublishCheckBranch | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const nodeId = textOf(row.nodeId)
  const branchId = textOf(row.branchId)
  if (!nodeId || !branchId) return null
  return {
    nodeId,
    nodeName: textOf(row.nodeName) || nodeId,
    branchId,
    branchName: textOf(row.branchName) || branchId,
    defaultBranch: row.defaultBranch === true,
    covered: row.covered === true,
  }
}

function parseCoverage(value: unknown): PublishCheckCoverage | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const branches = Array.isArray(row.branches)
    ? row.branches.map(parseBranch).filter((item): item is PublishCheckBranch => item !== null)
    : []
  const totalPaths = optionalNumberOf(row.totalPaths)
  const coveredPaths = optionalNumberOf(row.coveredPaths)
  const uncoveredPaths = optionalNumberOf(row.uncoveredPaths)
  return {
    totalBranches: numberOf(row.totalBranches),
    coveredBranches: numberOf(row.coveredBranches),
    uncoveredBranches: numberOf(row.uncoveredBranches),
    ...(totalPaths === undefined ? {} : { totalPaths }),
    ...(coveredPaths === undefined ? {} : { coveredPaths }),
    ...(uncoveredPaths === undefined ? {} : { uncoveredPaths }),
    branches,
  }
}

function parseStats(value: unknown): PublishCheckStats {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw parseError()
  }
  const row = value as Record<string, unknown>
  return {
    nodeCount: numberOf(row.nodeCount),
    longestPath: numberOf(row.longestPath),
    branchCount: numberOf(row.branchCount),
  }
}

/** 解析发布检查响应：形状不完整时抛错，不静默展示错误结论。 */
export function parsePublishCheckResult(value: unknown): PublishCheckResult {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw parseError()
  const row = value as Record<string, unknown>
  if (typeof row.revision !== 'number' || !Number.isFinite(row.revision)) throw parseError()
  const versionId = idOf(row.versionId)
  const templateId = idOf(row.templateId)
  const simulationId = idOf(row.simulationId)
  const simulationTime = optionalText(row.simulationTime)
  const contentFingerprint = optionalText(row.contentFingerprint)
  const processSource = optionalText(row.processSource)
  const warningFingerprint = optionalText(row.warningFingerprint)
  return {
    revision: row.revision,
    ...(versionId === undefined ? {} : { versionId }),
    ...(templateId === undefined ? {} : { templateId }),
    ...(typeof row.versionNo === 'number' ? { versionNo: row.versionNo } : {}),
    ...(processSource === undefined ? {} : { processSource }),
    canPublish: row.canPublish === true,
    simulationValid: row.simulationValid === true,
    ...(contentFingerprint === undefined ? {} : { contentFingerprint }),
    ...(simulationId === undefined ? {} : { simulationId }),
    ...(simulationTime === undefined ? {} : { simulationTime }),
    ...(warningFingerprint === undefined ? {} : { warningFingerprint }),
    blocking: parseIssues(row.blocking, 'blocking'),
    warnings: parseIssues(row.warnings, 'warning'),
    infos: parseIssues(row.infos, 'info'),
    stats: parseStats(row.stats),
    coverage: parseCoverage(row.coverage),
  }
}

export function publishCheckRequest(versionId: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/publishCheck/${encodeURIComponent(String(versionId))}`,
  }
}

/** 当前警告的稳定 code 列表（确认项集合）。 */
export function warningCodesOf(check: PublishCheckResult | null | undefined): string[] {
  if (!check) return []
  return check.warnings.map((warning) => warning.code).filter((code) => code.length > 0)
}

/** 合并客户端结构校验与服务端发布检查：同文案去重，服务端补充组织/模拟/覆盖结论。 */
export function mergePublishIssues(
  localIssues: readonly DesignIssue[],
  check: PublishCheckResult | null | undefined,
): DisplayPublishIssue[] {
  const merged: DisplayPublishIssue[] = localIssues.map((issue) => ({
    level: issue.level,
    message: issue.message,
    ...(issue.nodeId === undefined ? {} : { nodeId: issue.nodeId }),
    ...(issue.branchId === undefined ? {} : { branchId: issue.branchId }),
  }))
  if (!check) return merged
  for (const issue of [...check.blocking, ...check.warnings, ...check.infos]) {
    if (merged.some((existing) => existing.message === issue.message)) continue
    merged.push({
      level: issue.level,
      message: issue.message,
      code: issue.code,
      ...(issue.nodeId === undefined ? {} : { nodeId: issue.nodeId }),
      ...(issue.branchId === undefined ? {} : { branchId: issue.branchId }),
    })
  }
  return merged
}

export function publishStatsOf(
  check: PublishCheckResult | null | undefined,
  design: DesignDefinition | null | undefined,
): DesignSummary {
  if (check) return check.stats
  if (!design) return { nodeCount: 0, longestPath: 0, branchCount: 0 }
  return designSummary(design)
}

export function coverageSummaryText(coverage: PublishCheckCoverage): string {
  const branchText = `已覆盖 ${coverage.coveredBranches}/${coverage.totalBranches} 个分支`
  if (
    coverage.totalPaths == null ||
    coverage.coveredPaths == null ||
    coverage.uncoveredPaths == null
  ) {
    return branchText
  }
  return `${branchText}，已覆盖 ${coverage.coveredPaths}/${coverage.totalPaths} 条路径`
}

export function simulationInvalidHint(check: PublishCheckResult | null | undefined): string {
  if (!check || check.processSource !== 'VISUAL') return ''
  if (check.simulationValid) return ''
  return '当前内容尚无有效成功模拟：请先运行一次成功模拟后再发布；流程、条件、审批人或字段变更后需重新模拟。'
}

export function publishRevisionMismatch(
  check: PublishCheckResult | null | undefined,
  revision: number,
): boolean {
  return !!check && check.revision !== revision
}
