import { reactive } from 'vue'
import type { ApiClient, EntityId, ProcessTemplatePublishScheduleRecord } from '@/types/domain'
import { failureMessage } from '@/request/request-failure'
import type { DesignDefinition, DesignIssue, DesignSummary } from './process-design'
import { designSummary } from './process-design'
import { businessClock, businessToday } from './business-date'

/** 发布检查问题级别（与服务端 PublishCheckService 同口径）。 */
export const PUBLISH_ISSUE_LEVEL_LABELS: Record<string, string> = {
  blocking: '阻断',
  warning: '警告',
  info: '提示',
}

/** 版本差异分类标签（#583/#606，与服务端 VersionDiffService 分类同口径）。 */
export const VERSION_DIFF_CATEGORY_LABELS: Record<string, string> = {
  NODE: '节点',
  PARALLEL: '并行结构',
  CONDITION: '条件',
  APPROVER: '审批人',
  APPROVAL_MODE: '审批方式',
  TIME_LIMIT: '办理时限',
  SELF_APPROVAL: '自审策略',
  BACKUP_APPROVER: '备用审批人',
  FORM: '表单',
  SOURCE: '流程来源',
}

/** 版本差异变化类型标签（与服务端 VersionDiffService changeType 同口径）。 */
export const VERSION_DIFF_CHANGE_TYPE_LABELS: Record<string, string> = {
  ADDED: '新增',
  REMOVED: '删除',
  RENAMED: '改名',
  CHANGED: '修改',
  REORDERED: '调整顺序',
}

export function versionDiffCategoryLabel(category: string): string {
  return VERSION_DIFF_CATEGORY_LABELS[category] || category
}

export function versionDiffChangeTypeLabel(changeType: string): string {
  return VERSION_DIFF_CHANGE_TYPE_LABELS[changeType] || changeType
}

/** 发布说明长度上限（与服务端 ProcessTemplatePublishRequest @Size 一致）。 */
export const RELEASE_NOTE_MAX_LENGTH = 500

/** 发布说明必填/长度提示（与服务端校验文案一致）。 */
export const RELEASE_NOTE_REQUIRED_MESSAGE = '发布说明不能为空'
export const RELEASE_NOTE_TOO_LONG_MESSAGE = '发布说明过长'
/** 发布说明为空时的提示文案（列表发布弹窗与发布检查步骤共用）。 */
export const RELEASE_NOTE_REQUIRED_HINT = '发布说明为必填项，填写后才能发布。'

export interface VersionDiffItem {
  category: string
  changeType: string
  message: string
  nodeId?: string
  branchId?: string
  before?: string
  after?: string
}

/** 版本差异报告（#583/#606）：比较基线与对比版本（或当前生效与待发布版本）的业务语义变化。 */
export interface VersionDiff {
  templateId?: EntityId
  baselineVersionId?: EntityId
  baselineVersionNo?: number
  candidateVersionId?: EntityId
  candidateVersionNo?: number
  firstPublish: boolean
  hasChanges: boolean
  summary: string
  items: readonly VersionDiffItem[]
}

/** 版本差异表格行（#606）：文字说明与修改前后值并列，页面只绑定表格列。 */
export interface VersionDiffRow {
  category: string
  categoryLabel: string
  changeType: string
  changeTypeLabel: string
  before: string
  after: string
  message: string
  nodeId?: string
  branchId?: string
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
  diff: VersionDiff | null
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

function parseDiffItem(value: unknown): VersionDiffItem | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const message = textOf(row.message)
  if (!message) return null
  const nodeId = optionalText(row.nodeId)
  const branchId = optionalText(row.branchId)
  const before = optionalText(row.before)
  const after = optionalText(row.after)
  return {
    category: textOf(row.category) || 'NODE',
    changeType: textOf(row.changeType) || 'CHANGED',
    message,
    ...(nodeId === undefined ? {} : { nodeId }),
    ...(branchId === undefined ? {} : { branchId }),
    ...(before === undefined ? {} : { before }),
    ...(after === undefined ? {} : { after }),
  }
}

/** 解析版本差异报告；缺失或形状不完整时返回 null（旧响应兼容，不阻断发布检查展示）。 */
export function parseVersionDiff(value: unknown): VersionDiff | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const items = Array.isArray(row.items)
    ? row.items.map(parseDiffItem).filter((item): item is VersionDiffItem => item !== null)
    : []
  const templateId = idOf(row.templateId)
  const baselineVersionId = idOf(row.baselineVersionId)
  const candidateVersionId = idOf(row.candidateVersionId)
  return {
    ...(templateId === undefined ? {} : { templateId }),
    ...(baselineVersionId === undefined ? {} : { baselineVersionId }),
    ...(typeof row.baselineVersionNo === 'number' && Number.isFinite(row.baselineVersionNo)
      ? { baselineVersionNo: row.baselineVersionNo }
      : {}),
    ...(candidateVersionId === undefined ? {} : { candidateVersionId }),
    ...(typeof row.candidateVersionNo === 'number' && Number.isFinite(row.candidateVersionNo)
      ? { candidateVersionNo: row.candidateVersionNo }
      : {}),
    firstPublish: row.firstPublish === true,
    hasChanges: row.hasChanges === true,
    summary: textOf(row.summary),
    items,
  }
}

/** 发布说明必填且最多 500 字；返回空串表示通过。 */
export function releaseNoteError(note: string | null | undefined): string {
  const text = (note ?? '').trim()
  if (!text) return RELEASE_NOTE_REQUIRED_MESSAGE
  if (text.length > RELEASE_NOTE_MAX_LENGTH) return RELEASE_NOTE_TOO_LONG_MESSAGE
  return ''
}

/** 发布说明输入框下方的提示：空白给必填提示，否则按长度校验给出错误或空串。 */
export function releaseNoteHint(note: string | null | undefined): string {
  if (!(note ?? '').trim()) return RELEASE_NOTE_REQUIRED_HINT
  return releaseNoteError(note)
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
    diff: parseVersionDiff(row.diff),
  }
}

export function publishCheckRequest(versionId: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/publishCheck/${encodeURIComponent(String(versionId))}`,
  }
}

/** 任意两个可视化版本差异对比请求（#606）：只读，不改动任何版本或在途申请。 */
export function versionDiffRequest(
  templateId: EntityId,
  baselineVersionId: EntityId,
  candidateVersionId: EntityId,
) {
  return {
    method: 'get' as const,
    url:
      `/admin/process/processTemplate/versionDiff/${encodeURIComponent(String(templateId))}` +
      `/${encodeURIComponent(String(baselineVersionId))}` +
      `/${encodeURIComponent(String(candidateVersionId))}`,
  }
}

/** 把版本差异报告投影成表格行：分类/变化类型转为中文标签，缺失的前后值显示占位符。 */
export function presentVersionDiffRows(diff: VersionDiff | null | undefined): VersionDiffRow[] {
  if (!diff) return []
  return diff.items.map((item) => ({
    category: item.category,
    categoryLabel: versionDiffCategoryLabel(item.category),
    changeType: item.changeType,
    changeTypeLabel: versionDiffChangeTypeLabel(item.changeType),
    before: item.before ?? '—',
    after: item.after ?? '—',
    message: item.message,
    ...(item.nodeId === undefined ? {} : { nodeId: item.nodeId }),
    ...(item.branchId === undefined ? {} : { branchId: item.branchId }),
  }))
}

export interface VersionCompareState {
  baselineVersionId: string
  candidateVersionId: string
  loading: boolean
  error: string
  diff: VersionDiff | null
  rows: VersionDiffRow[]
}

export interface VersionCompareSelection {
  baselineVersionId: string
  candidateVersionId: string
}

export interface VersionCompareController {
  state: VersionCompareState
  reset(selection?: VersionCompareSelection): void
  compare(templateId: EntityId | undefined, choicesCount: number): Promise<void>
}

const VERSION_COMPARE_ERROR_FALLBACK = '版本比较失败，请重试'

function versionCompareErrorMessage(error: unknown): string {
  return (
    failureMessage(error) ||
    (error instanceof Error && error.message ? error.message : '') ||
    VERSION_COMPARE_ERROR_FALLBACK
  )
}

/** 是否可发起版本比较：至少两个可视化版本、基线/对比均选中且当前未在比较。 */
export function canCompareVersions(
  choicesCount: number,
  state: Pick<VersionCompareState, 'baselineVersionId' | 'candidateVersionId' | 'loading'>,
): boolean {
  return (
    choicesCount >= 2 &&
    state.baselineVersionId !== '' &&
    state.candidateVersionId !== '' &&
    !state.loading
  )
}

/** 版本比较加载状态机：请求序号丢弃过期响应，选择与结果状态由领域模块持有。 */
export function createVersionCompareController(request: ApiClient): VersionCompareController {
  const state = reactive<VersionCompareState>({
    baselineVersionId: '',
    candidateVersionId: '',
    loading: false,
    error: '',
    diff: null,
    rows: [],
  })
  let requestNumber = 0

  function reset(selection?: VersionCompareSelection): void {
    requestNumber += 1
    state.loading = false
    state.error = ''
    state.diff = null
    state.rows = []
    if (selection) {
      state.baselineVersionId = selection.baselineVersionId
      state.candidateVersionId = selection.candidateVersionId
    }
  }

  async function compare(templateId: EntityId | undefined, choicesCount: number): Promise<void> {
    if (!canCompareVersions(choicesCount, state)) return
    if (templateId == null || templateId === '') return
    const number = ++requestNumber
    state.loading = true
    state.error = ''
    state.diff = null
    state.rows = []
    try {
      const response = await request(
        versionDiffRequest(templateId, state.baselineVersionId, state.candidateVersionId),
      )
      if (number !== requestNumber) return
      if (response.code !== 200) {
        throw new Error(response.message || VERSION_COMPARE_ERROR_FALLBACK)
      }
      const diff = parseVersionDiff(response.data)
      if (!diff) throw new Error('版本比较结果不完整，请重试')
      state.diff = diff
      state.rows = presentVersionDiffRows(diff)
    } catch (error: unknown) {
      if (number !== requestNumber) return
      state.diff = null
      state.rows = []
      state.error = versionCompareErrorMessage(error)
    } finally {
      if (number === requestNumber) {
        state.loading = false
      }
    }
  }

  return { state, reset, compare }
}

/** 导出可视化版本生成产物（#583）：二进制下载，已发布版本返回冻结发布产物。 */
export function exportArtifactRequest(versionId: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/exportArtifact/${encodeURIComponent(String(versionId))}`,
    responseType: 'blob' as const,
  }
}

/** 下载上传版本原件（#583）：返回上传的原始流程 zip。 */
export function downloadOriginalRequest(versionId: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/downloadOriginal/${encodeURIComponent(String(versionId))}`,
    responseType: 'blob' as const,
  }
}

/** 产物下载文件名在客户端生成：二进制响应不暴露 Content-Disposition 头。 */
export function artifactDownloadName(
  versionId: EntityId,
  versionNo: number | undefined,
  kind: 'export' | 'original',
): string {
  const prefix = kind === 'export' ? 'visual' : 'upload'
  const version = versionNo == null ? 'v1' : `v${versionNo}`
  return `${prefix}-${String(versionId)}-${version}.zip`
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

// ------------------------------------------------------------------
// 预约发布（#604，审批二期 P5b）
// ------------------------------------------------------------------

/** 预约发布状态文案（与服务端 ProcessTemplatePublishSchedule.STATUS_* 同口径）。 */
export const PUBLISH_SCHEDULE_STATUS_LABELS: Record<string, string> = {
  PENDING: '预约发布中',
  EXECUTED: '已按预约发布',
  FAILED: '预约发布失败',
  CANCELLED: '已取消预约',
}

export const SCHEDULE_TIME_REQUIRED_MESSAGE = '预约发布时间不能为空'
export const SCHEDULE_TIME_INVALID_MESSAGE = '预约发布时间格式无效'
export const SCHEDULE_TIME_PAST_MESSAGE = '预约发布时间必须晚于当前时间'

export function publishScheduleStatusLabel(status: string | null | undefined): string {
  if (!status) return '—'
  return PUBLISH_SCHEDULE_STATUS_LABELS[status] || status
}

/** 解析服务端预约发布投影；形状不完整或缺失返回 null（旧响应兼容，不阻断列表展示）。 */
export function parsePublishSchedule(value: unknown): ProcessTemplatePublishScheduleRecord | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const row = value as Record<string, unknown>
  const id = idOf(row.id)
  const status = optionalText(row.status)
  if (id === undefined && !status) return null
  const templateId = idOf(row.templateId)
  const versionId = idOf(row.versionId)
  const operatorId = idOf(row.operatorId)
  const scheduledAt = optionalText(row.scheduledAt)
  const releaseNote = optionalText(row.releaseNote)
  const executedAt = optionalText(row.executedAt)
  const failureReason = optionalText(row.failureReason)
  const createTime = optionalText(row.createTime)
  const updateTime = optionalText(row.updateTime)
  return {
    ...(id === undefined ? {} : { id }),
    ...(templateId === undefined ? {} : { templateId }),
    ...(versionId === undefined ? {} : { versionId }),
    ...(status === undefined ? {} : { status }),
    ...(scheduledAt === undefined ? {} : { scheduledAt }),
    ...(operatorId === undefined ? {} : { operatorId }),
    ...(releaseNote === undefined ? {} : { releaseNote }),
    ...(executedAt === undefined ? {} : { executedAt }),
    ...(failureReason === undefined ? {} : { failureReason }),
    ...(createTime === undefined ? {} : { createTime }),
    ...(updateTime === undefined ? {} : { updateTime }),
  }
}

/** 版本是否被待执行预约锁定（预约期间禁止编辑/自动保存/删除/立即发布）。 */
export function publishScheduleLocked(
  record: { publishSchedule?: ProcessTemplatePublishScheduleRecord } | null | undefined,
): boolean {
  return record?.publishSchedule?.status === 'PENDING'
}

/** 预约时间补齐到秒级（与 `<input type="datetime-local">` 的 `YYYY-MM-DDTHH:mm` 同形）。 */
export function normalizeScheduleTime(value: string | null | undefined): string {
  const text = (value ?? '').trim()
  if (!text) return ''
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(text)) return `${text}:00`
  return text.slice(0, 19)
}

/**
 * 预约时间校验：必填、格式合法且必须晚于业务当前时刻（UTC+8，与服务端
 * `LocalDateTime.now()` 同源，ADR 0031/0082）。返回空串表示通过。
 */
export function publishScheduleAtError(
  value: string | null | undefined,
  now: Date = new Date(),
): string {
  const normalized = normalizeScheduleTime(value)
  if (!normalized) return SCHEDULE_TIME_REQUIRED_MESSAGE
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/.test(normalized)) {
    return SCHEDULE_TIME_INVALID_MESSAGE
  }
  const nowSeconds = `${businessToday(now)}T${businessClock(now)}`
  if (normalized <= nowSeconds) return SCHEDULE_TIME_PAST_MESSAGE
  return ''
}

/** 预约发布请求：POST /admin/process/processTemplate/schedule/{versionId}。 */
export function schedulePublishRequest(
  versionId: EntityId,
  input: {
    scheduledAt: string
    revision: number
    releaseNote: string
    confirmedWarnings?: readonly string[]
  },
) {
  const codes = (input.confirmedWarnings ?? []).filter(
    (code) => typeof code === 'string' && code.trim() !== '',
  )
  return {
    method: 'post' as const,
    url: `/admin/process/processTemplate/schedule/${encodeURIComponent(String(versionId))}`,
    data: {
      scheduledAt: normalizeScheduleTime(input.scheduledAt),
      revision: input.revision,
      releaseNote: input.releaseNote.trim(),
      ...(codes.length ? { confirmedWarnings: [...codes] } : {}),
    },
  }
}

/** 取消预约发布请求：POST /admin/process/processTemplate/schedule/{versionId}/cancel。 */
export function cancelPublishScheduleRequest(versionId: EntityId) {
  return {
    method: 'post' as const,
    url: `/admin/process/processTemplate/schedule/${encodeURIComponent(String(versionId))}/cancel`,
  }
}

/** 读取版本最近一条预约发布：GET /admin/process/processTemplate/schedule/{versionId}。 */
export function publishScheduleRequest(versionId: EntityId) {
  return {
    method: 'get' as const,
    url: `/admin/process/processTemplate/schedule/${encodeURIComponent(String(versionId))}`,
  }
}
