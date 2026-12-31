import { describe, expect, it } from 'vitest'
import {
  RELEASE_NOTE_MAX_LENGTH,
  RELEASE_NOTE_REQUIRED_MESSAGE,
  RELEASE_NOTE_TOO_LONG_MESSAGE,
  VERSION_DIFF_CATEGORY_LABELS,
  artifactDownloadName,
  coverageSummaryText,
  downloadOriginalRequest,
  exportArtifactRequest,
  mergePublishIssues,
  PUBLISH_SCHEDULE_STATUS_LABELS,
  SCHEDULE_TIME_INVALID_MESSAGE,
  SCHEDULE_TIME_PAST_MESSAGE,
  SCHEDULE_TIME_REQUIRED_MESSAGE,
  cancelPublishScheduleRequest,
  normalizeScheduleTime,
  parsePublishCheckResult,
  parsePublishSchedule,
  parseVersionDiff,
  presentVersionDiffRows,
  versionDiffRequest,
  versionDiffCategoryLabel,
  versionDiffChangeTypeLabel,
  VERSION_DIFF_CHANGE_TYPE_LABELS,
  publishCheckRequest,
  publishScheduleAtError,
  publishScheduleLocked,
  publishScheduleRequest,
  publishScheduleStatusLabel,
  schedulePublishRequest,
  publishRevisionMismatch,
  publishStatsOf,
  releaseNoteError,
  releaseNoteHint,
  simulationInvalidHint,
  warningCodesOf,
} from '@/config/process-publish'

const check = (extra = {}) => ({
  versionId: 8,
  templateId: 3,
  versionNo: 1,
  revision: 2,
  processSource: 'VISUAL',
  canPublish: false,
  simulationValid: true,
  contentFingerprint: 'a'.repeat(64),
  simulationId: 11,
  blocking: [],
  warnings: [
    {
      level: 'warning',
      code: 'UNCOVERED_BRANCH:cond_1:cond_1_default',
      message: '条件分支节点[金额分流]的分支[默认分支]尚未被成功模拟覆盖',
      nodeId: 'cond_1',
      branchId: 'cond_1_default',
    },
  ],
  infos: [
    { level: 'info', code: 'SUMMARY', message: '共 2 个审批节点，最长审批路径 2 步，分支 1 个' },
  ],
  stats: { nodeCount: 2, longestPath: 2, branchCount: 1 },
  coverage: {
    totalBranches: 2,
    coveredBranches: 1,
    uncoveredBranches: 1,
    totalPaths: 2,
    coveredPaths: 1,
    uncoveredPaths: 1,
    branches: [
      {
        nodeId: 'cond_1',
        nodeName: '金额分流',
        branchId: 'branch_1',
        branchName: '超过 5000 元加审',
        defaultBranch: false,
        covered: true,
      },
    ],
  },
  warningFingerprint: 'b'.repeat(64),
  ...extra,
})

describe('发布检查解析与投影（#582）', () => {
  it('parses server publish check and rejects incomplete shapes', () => {
    const parsed = parsePublishCheckResult(check())
    expect(parsed.revision).toBe(2)
    expect(parsed.simulationValid).toBe(true)
    expect(parsed.warnings[0]).toMatchObject({
      code: 'UNCOVERED_BRANCH:cond_1:cond_1_default',
      nodeId: 'cond_1',
      branchId: 'cond_1_default',
    })
    expect(parsed.stats).toEqual({ nodeCount: 2, longestPath: 2, branchCount: 1 })
    expect(parsed.coverage.coveredBranches).toBe(1)
    expect(warningCodesOf(parsed)).toEqual(['UNCOVERED_BRANCH:cond_1:cond_1_default'])

    expect(() => parsePublishCheckResult(null)).toThrow('发布检查结果不完整，请重试')
    expect(() => parsePublishCheckResult({ revision: 2 })).toThrow('发布检查结果不完整，请重试')
    expect(() => parsePublishCheckResult(check({ stats: null }))).toThrow('发布检查结果不完整')
    expect(parsePublishCheckResult(check({ coverage: null })).coverage).toBeNull()
  })

  it('builds the publish check request path with encoded version id', () => {
    expect(publishCheckRequest('t/1')).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/publishCheck/t%2F1',
    })
  })

  it('merges local design issues with server check issues and dedupes by message', () => {
    const merged = mergePublishIssues(
      [
        { level: 'blocking', message: '审批节点[财务审批]缺少审批人来源', nodeId: 'node_2' },
        { level: 'info', message: '共 2 个审批节点，最长审批路径 2 步，分支 1 个' },
      ],
      parsePublishCheckResult(
        check({
          blocking: [
            {
              level: 'blocking',
              code: 'APPROVER_INVALID',
              message: '指定人员不存在或已停用',
              nodeId: 'node_1',
            },
          ],
        }),
      ),
    )
    expect(merged.map((issue) => issue.message)).toEqual([
      '审批节点[财务审批]缺少审批人来源',
      '共 2 个审批节点，最长审批路径 2 步，分支 1 个',
      '指定人员不存在或已停用',
      '条件分支节点[金额分流]的分支[默认分支]尚未被成功模拟覆盖',
    ])
    expect(mergePublishIssues([], null)).toEqual([])
  })

  it('projects stats, coverage text, simulation hint and revision mismatch', () => {
    const parsed = parsePublishCheckResult(check())
    expect(publishStatsOf(parsed, null)).toEqual({ nodeCount: 2, longestPath: 2, branchCount: 1 })
    expect(
      publishStatsOf(null, {
        version: 1,
        nodes: [
          { id: 'node_1', type: 'APPROVAL', name: '审批', approver: {}, position: { x: 0, y: 0 } },
        ],
      }),
    ).toEqual({ nodeCount: 1, longestPath: 1, branchCount: 0 })
    expect(publishStatsOf(null, null)).toEqual({ nodeCount: 0, longestPath: 0, branchCount: 0 })
    expect(coverageSummaryText(parsed.coverage)).toBe('已覆盖 1/2 个分支，已覆盖 1/2 条路径')
    expect(simulationInvalidHint(parsed)).toBe('')
    expect(
      simulationInvalidHint(parsePublishCheckResult(check({ simulationValid: false }))),
    ).toContain('当前内容尚无有效成功模拟')
    expect(simulationInvalidHint(parsePublishCheckResult(check({ processSource: 'UPLOAD' })))).toBe(
      '',
    )
    expect(publishRevisionMismatch(parsed, 2)).toBe(false)
    expect(publishRevisionMismatch(parsed, 3)).toBe(true)
  })
})

describe('版本差异、发布说明与产物下载（#583）', () => {
  it('parses version diff report and keeps missing diff null for older responses', () => {
    expect(parsePublishCheckResult(check()).diff).toBeNull()
    const parsed = parsePublishCheckResult(
      check({
        diff: {
          baselineVersionId: 1,
          baselineVersionNo: 1,
          candidateVersionId: 2,
          candidateVersionNo: 2,
          firstPublish: false,
          hasChanges: true,
          summary: '与 V1 相比：节点 1 项',
          items: [
            {
              category: 'CONDITION',
              changeType: 'CHANGED',
              message: '条件阈值变化：条件分支节点[金额分流]从「大于 5000」改为「大于 3000」',
              nodeId: 'cond_1',
              branchId: 'branch_1',
              before: '大于 5000',
              after: '大于 3000',
            },
            { category: 'FORM', changeType: 'REMOVED', message: '删除表单字段[报销事由(reason)]' },
          ],
        },
      }),
    )
    expect(parsed.diff).toMatchObject({
      baselineVersionId: 1,
      baselineVersionNo: 1,
      firstPublish: false,
      hasChanges: true,
      summary: '与 V1 相比：节点 1 项',
    })
    expect(parsed.diff.items).toHaveLength(2)
    expect(parsed.diff.items[0]).toMatchObject({
      category: 'CONDITION',
      nodeId: 'cond_1',
      branchId: 'branch_1',
      before: '大于 5000',
      after: '大于 3000',
    })
    expect(VERSION_DIFF_CATEGORY_LABELS).toMatchObject({
      NODE: '节点',
      CONDITION: '条件',
      APPROVER: '审批人',
      SELF_APPROVAL: '自审策略',
      FORM: '表单',
      SOURCE: '流程来源',
    })
  })

  it('parses any-two-version comparison with structured rows and before/after values (#606)', () => {
    const parsed = parseVersionDiff({
      templateId: 7,
      baselineVersionId: 1,
      baselineVersionNo: 1,
      candidateVersionId: 2,
      candidateVersionNo: 2,
      firstPublish: false,
      hasChanges: true,
      summary: '与 V1 相比：条件 1 项、审批方式 1 项、时限 1 项、备用审批人 1 项',
      items: [
        {
          category: 'CONDITION',
          changeType: 'CHANGED',
          message: '条件阈值变化：条件分支节点[金额分流]分支[超过 10000 元]',
          nodeId: 'cond_1',
          branchId: 'branch_1',
          before: '报销金额(amount) 大于 5000',
          after: '报销金额(amount) 大于 10000',
        },
        {
          category: 'APPROVAL_MODE',
          changeType: 'CHANGED',
          message: '审批方式变化：审批节点[财务审批]从「或签」改为「会签」',
          nodeId: 'node_1',
          before: '或签',
          after: '会签',
        },
        {
          category: 'TIME_LIMIT',
          changeType: 'CHANGED',
          message: '办理时限变化：审批节点[财务审批]从「不限时」改为「24 小时」',
          before: '不限时',
          after: '24 小时',
        },
        {
          category: 'BACKUP_APPROVER',
          changeType: 'CHANGED',
          message: '备用审批人变化：审批节点[财务审批]从「未配置」改为「指定人员（小叶）」',
          before: '未配置',
          after: '指定人员（小叶）',
        },
        {
          category: 'PARALLEL',
          changeType: 'ADDED',
          message: '新增并行节点[部门并行]（并行路径：财务路径 → 行政路径）',
          nodeId: 'par_1',
          after: '部门并行',
        },
      ],
    })
    expect(parsed.templateId).toBe(7)
    expect(parsed.items).toHaveLength(5)
    const rows = presentVersionDiffRows(parsed)
    expect(rows[0]).toMatchObject({
      category: 'CONDITION',
      categoryLabel: '条件',
      changeType: 'CHANGED',
      changeTypeLabel: '修改',
      before: '报销金额(amount) 大于 5000',
      after: '报销金额(amount) 大于 10000',
      message: '条件阈值变化：条件分支节点[金额分流]分支[超过 10000 元]',
    })
    expect(rows[1]).toMatchObject({ categoryLabel: '审批方式', before: '或签', after: '会签' })
    expect(rows[2]).toMatchObject({ categoryLabel: '办理时限', before: '不限时', after: '24 小时' })
    expect(rows[3]).toMatchObject({
      categoryLabel: '备用审批人',
      before: '未配置',
      after: '指定人员（小叶）',
    })
    expect(rows[4]).toMatchObject({
      categoryLabel: '并行结构',
      changeTypeLabel: '新增',
      before: '—',
      after: '部门并行',
    })
    expect(VERSION_DIFF_CATEGORY_LABELS).toMatchObject({
      PARALLEL: '并行结构',
      APPROVAL_MODE: '审批方式',
      TIME_LIMIT: '办理时限',
      BACKUP_APPROVER: '备用审批人',
    })
    expect(VERSION_DIFF_CHANGE_TYPE_LABELS).toMatchObject({
      ADDED: '新增',
      REMOVED: '删除',
      RENAMED: '改名',
      CHANGED: '修改',
      REORDERED: '调整顺序',
    })
    expect(versionDiffCategoryLabel('TIME_LIMIT')).toBe('办理时限')
    expect(versionDiffCategoryLabel('UNKNOWN')).toBe('UNKNOWN')
    expect(versionDiffChangeTypeLabel('REMOVED')).toBe('删除')
    expect(versionDiffChangeTypeLabel('UNKNOWN')).toBe('UNKNOWN')
    expect(presentVersionDiffRows(null)).toEqual([])
  })

  it('builds the any-two-version comparison request with encoded ids (#606)', () => {
    expect(versionDiffRequest('t/1', 'v/1', 3)).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/versionDiff/t%2F1/v%2F1/3',
    })
  })

  it('requires a release note and enforces the server length limit', () => {
    expect(RELEASE_NOTE_MAX_LENGTH).toBe(500)
    expect(releaseNoteError('')).toBe(RELEASE_NOTE_REQUIRED_MESSAGE)
    expect(releaseNoteError('   ')).toBe(RELEASE_NOTE_REQUIRED_MESSAGE)
    expect(releaseNoteError('调整报销制度')).toBe('')
    expect(releaseNoteError('长'.repeat(500))).toBe('')
    expect(releaseNoteError('长'.repeat(501))).toBe(RELEASE_NOTE_TOO_LONG_MESSAGE)
    expect(releaseNoteHint('')).toBe('发布说明为必填项，填写后才能发布。')
    expect(releaseNoteHint('   ')).toBe('发布说明为必填项，填写后才能发布。')
    expect(releaseNoteHint('调整报销制度')).toBe('')
    expect(releaseNoteHint('长'.repeat(501))).toBe(RELEASE_NOTE_TOO_LONG_MESSAGE)
  })

  it('builds artifact export and original download requests with encoded ids and names', () => {
    expect(exportArtifactRequest('v/1')).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/exportArtifact/v%2F1',
      responseType: 'blob',
    })
    expect(downloadOriginalRequest('v/1')).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/downloadOriginal/v%2F1',
      responseType: 'blob',
    })
    expect(artifactDownloadName('8', 2, 'export')).toBe('visual-8-v2.zip')
    expect(artifactDownloadName('8', undefined, 'original')).toBe('upload-8-v1.zip')
  })
})

describe('预约发布投影与请求（#604）', () => {
  it('parses schedule rows and labels states', () => {
    expect(parsePublishSchedule(null)).toBeNull()
    expect(parsePublishSchedule({})).toBeNull()
    expect(
      parsePublishSchedule({
        id: 9,
        templateId: 3,
        versionId: 8,
        status: 'FAILED',
        scheduledAt: '2027-01-01T12:00:00',
        releaseNote: '制度切换',
        failureReason: '指定人员不存在或已停用',
        executedAt: '2027-01-01T12:00:00',
      }),
    ).toEqual({
      id: 9,
      templateId: 3,
      versionId: 8,
      status: 'FAILED',
      scheduledAt: '2027-01-01T12:00:00',
      releaseNote: '制度切换',
      failureReason: '指定人员不存在或已停用',
      executedAt: '2027-01-01T12:00:00',
    })
    expect(publishScheduleStatusLabel('PENDING')).toBe(PUBLISH_SCHEDULE_STATUS_LABELS.PENDING)
    expect(publishScheduleStatusLabel('FAILED')).toBe('预约发布失败')
    expect(publishScheduleStatusLabel('OTHER')).toBe('OTHER')
    expect(publishScheduleStatusLabel(undefined)).toBe('—')
    expect(publishScheduleLocked({ publishSchedule: { status: 'PENDING' } })).toBe(true)
    expect(publishScheduleLocked({ publishSchedule: { status: 'FAILED' } })).toBe(false)
    expect(publishScheduleLocked(null)).toBe(false)
  })

  it('normalizes and validates schedule time against the UTC+8 business clock', () => {
    expect(normalizeScheduleTime('2027-01-01T12:00')).toBe('2027-01-01T12:00:00')
    expect(normalizeScheduleTime(' 2027-01-01T12:00:30 ')).toBe('2027-01-01T12:00:30')
    expect(normalizeScheduleTime('')).toBe('')

    // 2026-12-31T16:30:00Z = 业务时区 2027-01-01 00:30:00
    const now = new Date('2026-12-31T16:30:00Z')
    expect(publishScheduleAtError('', now)).toBe(SCHEDULE_TIME_REQUIRED_MESSAGE)
    expect(publishScheduleAtError('not-a-date', now)).toBe(SCHEDULE_TIME_INVALID_MESSAGE)
    expect(publishScheduleAtError('2026-12-31T23:00', now)).toBe(SCHEDULE_TIME_PAST_MESSAGE)
    expect(publishScheduleAtError('2027-01-01T00:30', now)).toBe(SCHEDULE_TIME_PAST_MESSAGE)
    expect(publishScheduleAtError('2027-01-01T00:31', now)).toBe('')
    expect(publishScheduleAtError('2027-01-01T12:00:00', now)).toBe('')
  })

  it('builds schedule, cancel and read requests with encoded paths', () => {
    expect(
      schedulePublishRequest('t/1', {
        scheduledAt: '2027-01-01T12:00',
        revision: 2,
        releaseNote: '  制度切换  ',
        confirmedWarnings: ['WARN_A', ' ', 'WARN_B'],
      }),
    ).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/schedule/t%2F1',
      data: {
        scheduledAt: '2027-01-01T12:00:00',
        revision: 2,
        releaseNote: '制度切换',
        confirmedWarnings: ['WARN_A', 'WARN_B'],
      },
    })
    expect(
      schedulePublishRequest('8', {
        scheduledAt: '2027-01-01T12:00',
        revision: 0,
        releaseNote: '说明',
      }),
    ).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/schedule/8',
      data: { scheduledAt: '2027-01-01T12:00:00', revision: 0, releaseNote: '说明' },
    })
    expect(cancelPublishScheduleRequest('8')).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/schedule/8/cancel',
    })
    expect(publishScheduleRequest('8')).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/schedule/8',
    })
  })
})
