import { describe, expect, it } from 'vitest'
import {
  applicantLabel,
  approverDisplay,
  buildSimulationTestData,
  parseSimulationApplicants,
  parseSimulationResult,
  parseSimulationScenario,
  parseSimulationScenarioRerun,
  parseSimulationScenarios,
  scenarioTestDataText,
  simulationFieldHint,
  simulationInputFields,
  simulationPathSummary,
  simulationPhaseLabel,
  simulationResultStatus,
  stepApprovalModeText,
  stepApproverText,
  stepBackupApproverText,
  stepBranchText,
  stepNodeTypeLabel,
  stepParallelPathText,
} from '@/config/process-simulation'

const fields = [
  { field: 'amount', label: '报销金额', type: 'AMOUNT', operators: [], options: [] },
  { field: 'reason', label: '事由', type: 'TEXT', operators: [], options: [] },
  {
    field: 'tags',
    label: '标签',
    type: 'MULTI_OPTION',
    operators: [],
    options: [
      { label: '加班', value: 'ot' },
      { label: '外派', value: 'trip' },
    ],
  },
  { field: 'applicantId', label: '申请人', type: 'USER', operators: [], options: [] },
  { field: 'applicantDeptId', label: '申请部门', type: 'DEPT', operators: [], options: [] },
]

describe('config/process-simulation', () => {
  it('parses scoped applicant options and drops malformed rows', () => {
    expect(
      parseSimulationApplicants([
        { id: 4, username: 'lisi', name: '李四', deptId: 801, deptName: '研发部' },
        { id: '7', username: 'wang' },
        { username: 'bad' },
        null,
      ]),
    ).toEqual([
      { id: 4, username: 'lisi', name: '李四', deptId: 801, deptName: '研发部' },
      { id: '7', username: 'wang', name: 'wang' },
    ])
    expect(() => parseSimulationApplicants({})).toThrow('模拟读取结果不完整，请重试')
  })

  it('hides derived applicant fields and builds test data by field type', () => {
    expect(simulationInputFields(fields).map((field) => field.field)).toEqual([
      'amount',
      'reason',
      'tags',
    ])
    expect(
      buildSimulationTestData(fields, {
        amount: ' 5000.01 ',
        reason: '',
        tags: 'ot，trip',
        applicantId: '99',
      }),
    ).toEqual({ amount: '5000.01', tags: ['ot', 'trip'] })
  })

  it('多选模拟输入支持 JSON 字符串数组无损保留空格与逗号，并兼容旧逗号分隔', () => {
    const optionFields = [
      {
        field: 'tags',
        label: '标签',
        type: 'MULTI_OPTION',
        operators: ['CONTAINS_ANY', 'CONTAINS_ALL'],
        options: [
          { label: '纽约', value: 'New York' },
          { label: '含逗号', value: 'A,B' },
        ],
      },
    ]
    expect(buildSimulationTestData(optionFields, { tags: '["New York","A,B"]' })).toEqual({
      tags: ['New York', 'A,B'],
    })
    expect(buildSimulationTestData(optionFields, { tags: ['New York', 'A,B'] })).toEqual({
      tags: ['New York', 'A,B'],
    })
    expect(buildSimulationTestData(optionFields, { tags: 'ot，trip' })).toEqual({
      tags: ['ot', 'trip'],
    })
    expect(buildSimulationTestData(optionFields, { tags: '[]' })).toEqual({})
    expect(() => buildSimulationTestData(optionFields, { tags: '["New York", 1]' })).toThrow(
      '多选字段[标签]输入格式无效',
    )
  })

  it('解析组织缺员启用备用审批人的标记与原因', () => {
    const result = parseSimulationResult({
      contentFingerprint: 'b'.repeat(64),
      success: true,
      steps: [
        {
          nodeId: 'node_1',
          nodeType: 'APPROVAL',
          nodeName: '财务审批',
          backupApproverUsed: true,
          backupReason: '指定人员不存在或已停用',
          approvers: [{ visible: true, id: 4, username: 'lisi', name: '李四' }],
        },
        { nodeId: 'node_2', nodeType: 'APPROVAL', nodeName: '常规审批', approvers: [] },
      ],
      fields: [],
      warnings: [],
    })
    expect(result.steps[0].backupApproverUsed).toBe(true)
    expect(result.steps[0].backupReason).toBe('指定人员不存在或已停用')
    expect(stepBackupApproverText(result.steps[0])).toBe(
      '已启用备用审批人（原因：指定人员不存在或已停用）',
    )
    expect(result.steps[1].backupApproverUsed).toBeUndefined()
    expect(stepBackupApproverText(result.steps[1])).toBe('')
  })

  it('describes field hints and applicant labels', () => {
    expect(simulationFieldHint(fields[2])).toContain('多选')
    expect(
      simulationFieldHint({ field: 'tags', label: '标签', type: 'MULTI_OPTION', operators: [] }),
    ).toContain('JSON')
    expect(
      simulationFieldHint({ field: 'tags', label: '标签', type: 'MULTI_OPTION', operators: [] }),
    ).toContain('逗号')
    expect(simulationFieldHint({ field: 'flag', label: '加急', type: 'BOOLEAN' })).toContain('true')
    expect(simulationFieldHint({ field: 'd', label: '日期', type: 'DATE' })).toContain('yyyy-MM-dd')
    expect(applicantLabel({ id: 4, username: 'lisi', name: '李四', deptName: '研发部' })).toBe(
      '李四（lisi） · 研发部',
    )
  })

  it('parses simulation result and renders visible or restricted approvers', () => {
    const result = parseSimulationResult({
      id: 11,
      contentFingerprint: 'a'.repeat(64),
      success: true,
      applicantId: 4,
      steps: [
        {
          nodeId: 'node_1',
          nodeType: 'APPROVAL',
          nodeName: '部门审批',
          candidate: true,
          approvers: [
            { visible: true, id: 3, username: 'zhangsan', name: '张三' },
            { visible: false },
          ],
        },
        {
          nodeId: 'cond_1',
          nodeType: 'CONDITION',
          nodeName: '金额分流',
          selectedBranchId: 'cond_1_default',
          selectedBranchName: '默认分支',
          defaultBranchSelected: true,
          branches: [
            { branchId: 'branch_1', branchName: '超过 5000', matched: false, evaluated: true },
          ],
        },
      ],
      warnings: ['连续同人审批'],
      fields: [{ field: 'amount', label: '报销金额', type: 'AMOUNT', value: '5000.01' }],
    })
    expect(result.contentFingerprint).toHaveLength(64)
    expect(result.steps).toHaveLength(2)
    expect(stepApproverText(result.steps[0])).toBe('张三、无权限查看')
    expect(result.steps[0].candidate).toBe(true)
    expect(stepApprovalModeText(result.steps[0])).toBe('（或签）')
    expect(stepBranchText(result.steps[1])).toBe('默认分支（默认分支）')
    expect(approverDisplay({ visible: false })).toBe('无权限查看')
    expect(simulationResultStatus(result)).toBe('模拟成功')
    expect(simulationPhaseLabel('START')).toBe('发起时阻止')
    expect(simulationPhaseLabel('MIDWAY')).toBe('中途处理阻止')
    expect(simulationPhaseLabel(undefined)).toBe('')

    const countersign = parseSimulationResult({
      contentFingerprint: 'b'.repeat(64),
      success: true,
      steps: [
        {
          nodeId: 'node_1',
          nodeType: 'APPROVAL',
          nodeName: '全员会签',
          approvalMode: 'COUNTERSIGN',
          candidate: false,
          approvers: [
            { visible: true, id: 3, username: 'zhangsan', name: '张三' },
            { visible: true, id: 4, username: 'lisi', name: '李四' },
          ],
        },
      ],
      warnings: [],
      fields: [],
    })
    expect(countersign.steps[0].approvalMode).toBe('COUNTERSIGN')
    expect(stepApprovalModeText(countersign.steps[0])).toBe('（会签）')
    expect(stepApproverText(countersign.steps[0])).toBe('张三、李四')
    expect(result.warnings).toEqual(['连续同人审批'])
  })

  it('parses parallel step metadata and same-person hints', () => {
    const result = parseSimulationResult({
      contentFingerprint: 'c'.repeat(64),
      success: true,
      steps: [
        { nodeId: 'par_1', nodeType: 'PARALLEL', nodeName: '部门并行' },
        {
          nodeId: 'node_1',
          nodeType: 'APPROVAL',
          nodeName: '财务审批',
          parallelNodeId: 'par_1',
          parallelNodeName: '部门并行',
          parallelPathId: 'path_1',
          parallelPathName: '财务路径',
          sameApproverAcrossPaths: true,
          parallelWithNodeId: 'node_2',
          parallelWithNodeName: '行政审批',
          approvers: [{ visible: true, id: 3, username: 'zhangsan', name: '张三' }],
        },
      ],
      warnings: ['并行路径同人多职责'],
      fields: [],
    })
    expect(result.steps[0].nodeType).toBe('PARALLEL')
    expect(stepNodeTypeLabel(result.steps[0].nodeType)).toBe('并行节点')
    expect(stepNodeTypeLabel('CONDITION')).toBe('条件分支')
    expect(stepNodeTypeLabel('APPROVAL')).toBe('审批节点')
    expect(stepParallelPathText(result.steps[1])).toBe('部门并行 / 财务路径')
    expect(stepParallelPathText(result.steps[0])).toBe('')
    expect(result.steps[1].sameApproverAcrossPaths).toBe(true)
    expect(result.steps[1].parallelWithNodeName).toBe('行政审批')
    expect(result.warnings).toEqual(['并行路径同人多职责'])
  })

  it('formats failure results and rejects malformed envelopes', () => {
    const failed = parseSimulationResult({
      success: false,
      error: '第 1 步审批人无法解析（部门负责人）',
      errorNodeName: '部门审批',
      errorPhase: 'START',
    })
    expect(simulationResultStatus(failed)).toBe('模拟失败')
    expect(failed.errorNodeName).toBe('部门审批')
    expect(() => parseSimulationResult(null)).toThrow('模拟读取结果不完整，请重试')
    expect(() => parseSimulationResult({ success: 'yes' })).toThrow('模拟读取结果不完整，请重试')
  })

  it('parses saved simulation scenarios and drops malformed rows', () => {
    const scenarios = parseSimulationScenarios([
      {
        id: 11,
        templateId: 7,
        templateVersionId: 8,
        name: '3天请假',
        applicantId: 4,
        applicantName: '李四',
        applicantDeptId: 801,
        applicantDeptName: '研发部',
        testData: { leaveDays: '3' },
        lastSimulationId: 21,
        lastTemplateVersionId: 8,
        lastContentFingerprint: 'a'.repeat(64),
        lastSuccess: true,
        lastRunTime: '2026-12-31 12:00:00',
      },
      { name: '缺少 id' },
      null,
    ])
    expect(scenarios).toHaveLength(1)
    expect(scenarios[0]).toEqual({
      id: 11,
      templateId: 7,
      templateVersionId: 8,
      name: '3天请假',
      applicantId: 4,
      applicantName: '李四',
      applicantDeptId: 801,
      applicantDeptName: '研发部',
      testData: { leaveDays: '3' },
      lastSimulationId: 21,
      lastTemplateVersionId: 8,
      lastContentFingerprint: 'a'.repeat(64),
      lastSuccess: true,
      lastRunTime: '2026-12-31 12:00:00',
    })
    expect(parseSimulationScenario({ id: '12', name: '' })).toEqual({
      id: '12',
      name: '未命名场景',
      testData: {},
    })
    expect(() => parseSimulationScenarios({})).toThrow('模拟场景读取结果不完整，请重试')
    expect(() => parseSimulationScenario({})).toThrow('模拟场景读取结果不完整，请重试')
  })

  it('formats scenario test data with field labels and path summaries', () => {
    const scenario = {
      id: 11,
      name: '多天请假',
      testData: { leaveDays: '4', leaveTypeId: '2', tags: ['A', 'B'], note: '' },
    }
    expect(scenarioTestDataText(scenario, fields)).toBe(
      'leaveDays=4；leaveTypeId=2；标签=A、B；note=（空）',
    )
    expect(scenarioTestDataText(scenario, [{ field: 'leaveDays', label: '请假天数' }])).toContain(
      '请假天数=4',
    )
    expect(scenarioTestDataText({ id: 1, name: '空', testData: {} })).toBe('（无手填字段）')

    const result = parseSimulationResult({
      success: true,
      steps: [
        {
          nodeId: 'node_1',
          nodeType: 'APPROVAL',
          nodeName: '部门审批',
          candidate: true,
          approvers: [{ visible: true, id: 3, username: 'zhangsan', name: '张三' }],
        },
        {
          nodeId: 'cond_1',
          nodeType: 'CONDITION',
          nodeName: '请假天数分流',
          selectedBranchId: 'branch_long',
          selectedBranchName: '超过 3 天加审',
        },
        {
          nodeId: 'node_2',
          nodeType: 'APPROVAL',
          nodeName: '长假加审',
          approvalMode: 'COUNTERSIGN',
          approvers: [{ visible: true, id: 4, username: 'lisi', name: '李四' }],
        },
      ],
      fields: [],
      warnings: [],
    })
    expect(simulationPathSummary(result)).toBe(
      '部门审批（张三（或签）） → 请假天数分流（超过 3 天加审） → 长假加审（李四（会签））',
    )
    expect(simulationPathSummary(null)).toBe('')
  })

  it('parses batch rerun results with path diffs and change details', () => {
    const rerun = parseSimulationScenarioRerun({
      templateVersionId: 8,
      contentFingerprint: 'b'.repeat(64),
      total: 2,
      changed: 1,
      failed: 0,
      items: [
        {
          scenarioId: 11,
          name: '3天请假',
          applicantId: 4,
          applicantName: '李四',
          success: true,
          runId: 31,
          contentFingerprint: 'b'.repeat(64),
          previousContentFingerprint: 'a'.repeat(64),
          contentFingerprintChanged: true,
          previousSuccess: true,
          changed: false,
          diff: { hasBaseline: true, changed: false, summary: '路径无变化', changes: [] },
          result: {
            success: true,
            contentFingerprint: 'b'.repeat(64),
            steps: [
              {
                nodeId: 'cond_1',
                nodeType: 'CONDITION',
                nodeName: '请假天数分流',
                selectedBranchId: 'cond_1_default',
                selectedBranchName: '默认分支',
                defaultBranchSelected: true,
              },
            ],
            fields: [],
            warnings: [],
          },
        },
        {
          scenarioId: 12,
          name: '4天请假',
          success: true,
          changed: true,
          contentFingerprintChanged: true,
          diff: {
            hasBaseline: true,
            changed: true,
            summary: '路径发生变化（2 处）',
            changes: [
              {
                type: 'BRANCH_CHANGED',
                nodeId: 'cond_1',
                nodeName: '请假天数分流',
                before: '超过 3 天加审',
                after: '默认分支',
                message: '节点[请假天数分流]命中分支由[超过 3 天加审]变为[默认分支]',
              },
              { type: '', message: '' },
            ],
          },
        },
        { name: '缺少场景 id' },
      ],
    })
    expect(rerun.templateVersionId).toBe(8)
    expect(rerun.contentFingerprint).toHaveLength(64)
    expect(rerun.total).toBe(2)
    expect(rerun.items).toHaveLength(2)
    expect(rerun.items[0].diff.summary).toBe('路径无变化')
    expect(rerun.items[0].result.steps[0].selectedBranchName).toBe('默认分支')
    expect(rerun.items[1].changed).toBe(true)
    expect(rerun.items[1].diff.changes).toEqual([
      {
        type: 'BRANCH_CHANGED',
        nodeId: 'cond_1',
        nodeName: '请假天数分流',
        before: '超过 3 天加审',
        after: '默认分支',
        message: '节点[请假天数分流]命中分支由[超过 3 天加审]变为[默认分支]',
      },
    ])
    expect(() => parseSimulationScenarioRerun(null)).toThrow('模拟场景批量重跑结果不完整，请重试')
    expect(() => parseSimulationScenarioRerun({ items: {} })).toThrow(
      '模拟场景批量重跑结果不完整，请重试',
    )
  })
})
