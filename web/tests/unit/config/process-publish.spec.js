import { describe, expect, it } from 'vitest'
import {
  coverageSummaryText,
  mergePublishIssues,
  parsePublishCheckResult,
  publishCheckRequest,
  publishRevisionMismatch,
  publishStatsOf,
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
