import { describe, expect, it } from 'vitest'
import {
  PACKAGE_APPROVER_SOURCE_LABELS,
  PACKAGE_UNSUPPORTED_CATEGORY_LABELS,
  packageReportRequest,
  parsePackageReport,
  parseUploadedPackageReport,
  presentPackageReport,
} from '@/config/process-package-report'

const report = (extra = {}) => ({
  analysisScope: 'STRUCTURAL',
  execution: {
    analysisScope: 'STRUCTURAL',
    structuralAnalysisOnly: true,
    executabilityUnaffected: true,
    executabilityBasis: 'ORIGINAL_UPLOAD_AND_PUBLISH_RULES',
    note: '本报告仅分析流程包结构与可视化设计器表达限制，不改变实际可执行性。',
  },
  processDefinitionKey: 'parallelTimer',
  processName: '并行与定时器样例',
  approvalNodes: [
    {
      nodeId: 'first',
      nodeName: '一审',
      nodeType: 'userTask',
      bpmnAssignee: 'zhangsan',
      bpmnCandidateUsers: [],
      bpmnCandidateGroups: [],
      approverRule: null,
      approverSource: 'BPMN_ASSIGNEE',
      designerSupported: true,
    },
    {
      nodeId: 'second',
      nodeName: '二审',
      nodeType: 'userTask',
      bpmnAssignee: '',
      bpmnCandidateUsers: [],
      bpmnCandidateGroups: [],
      approverRule: { sourceType: 'ROLE', targetId: 821, targetName: '审批角色' },
      approverSource: 'RULE',
      designerSupported: true,
    },
  ],
  conditionBranches: [
    {
      gatewayId: 'amountCheck',
      gatewayName: '金额分流',
      gatewayType: 'exclusiveGateway',
      flowId: 'flowAmount',
      flowName: '大额',
      conditionExpression: '${amount > 5000}',
      defaultBranch: false,
      targetId: 'third',
      targetName: '财务复核',
      targetType: 'userTask',
      designerExpressible: false,
      reason: '可视化设计器按条件字段配置分支，不支持直接导入 BPMN 条件表达式，需人工重建。',
    },
    {
      gatewayId: 'amountCheck',
      gatewayName: '金额分流',
      gatewayType: 'exclusiveGateway',
      flowId: 'flowDefault',
      flowName: '',
      conditionExpression: '',
      defaultBranch: true,
      targetId: 'timerWait',
      targetName: '等待一小时',
      targetType: 'intermediateCatchEvent',
      designerExpressible: true,
    },
  ],
  parallelStructures: [
    {
      structureId: 'fork',
      name: '并行开始',
      kind: 'PARALLEL_GATEWAY',
      elementType: 'parallelGateway',
      role: 'FORK',
      branchTargets: [
        { nodeId: 'first', nodeName: '一审', nodeType: 'userTask' },
        { nodeId: 'second', nodeName: '二审', nodeType: 'userTask' },
      ],
      sequential: false,
      designerExpressible: false,
      reason:
        '流程包使用并行网关（parallelGateway）；可视化设计器仅在顶层支持并行路径（不支持并行嵌套），且不提供 BPMN 自动转换，需按设计器支持的并行结构人工重建。',
    },
  ],
  unsupportedNodes: [
    {
      nodeId: 'timerWait',
      nodeName: '等待一小时',
      nodeType: 'intermediateCatchEvent',
      category: 'TIMER',
      reason: '可视化设计器不支持定时器事件（timer），不能自动转换。',
      detail: 'timerEventDefinition(timeDuration=PT1H)',
    },
  ],
  limitations: [
    { code: 'NO_AUTO_CONVERSION', message: '可视化设计器不提供 BPMN 自动转换。' },
    { code: 'NO_TIMER_EVENT', message: '可视化设计器不支持定时器事件。' },
  ],
  summary: {
    approvalNodeCount: 2,
    conditionBranchCount: 2,
    parallelStructureCount: 1,
    unsupportedNodeCount: 1,
    designerExpressible: false,
  },
  ...extra,
})

describe('流程包结构报告解析与展示（#610）', () => {
  it('parses a server report and keeps structure analysis separate from executability', () => {
    const parsed = parsePackageReport(report())
    expect(parsed.analysisScope).toBe('STRUCTURAL')
    expect(parsed.execution.structuralAnalysisOnly).toBe(true)
    expect(parsed.execution.executabilityUnaffected).toBe(true)
    expect(parsed.execution.note).toContain('实际可执行性')
    expect(parsed.approvalNodes).toHaveLength(2)
    expect(parsed.conditionBranches[0]).toMatchObject({
      gatewayId: 'amountCheck',
      defaultBranch: false,
      designerExpressible: false,
    })
    expect(parsed.parallelStructures[0].branchTargets).toHaveLength(2)
    expect(parsed.unsupportedNodes[0]).toMatchObject({
      nodeId: 'timerWait',
      category: 'TIMER',
    })
    expect(parsed.summary.designerExpressible).toBe(false)
  })

  it('rejects incomplete report shapes and treats missing upload report as optional', () => {
    expect(() => parsePackageReport(null)).toThrow('流程包结构分析结果不完整，请重试')
    expect(() => parsePackageReport({ analysisScope: 'STRUCTURAL' })).toThrow(
      '流程包结构分析结果不完整，请重试',
    )
    expect(() => parsePackageReport(report({ approvalNodes: null }))).toThrow(
      '流程包结构分析结果不完整',
    )
    expect(parseUploadedPackageReport(undefined)).toBeNull()
    expect(parseUploadedPackageReport({ broken: true })).toBeNull()
    expect(parseUploadedPackageReport(report()).processDefinitionKey).toBe('parallelTimer')
  })

  it('builds the package report request path with encoded version id', () => {
    expect(packageReportRequest('t/1')).toEqual({
      method: 'get',
      url: '/admin/process/processTemplate/packageReport/t%2F1',
    })
  })

  it('projects approver config, condition branches, parallel structure and unsupported reasons', () => {
    const view = presentPackageReport(parsePackageReport(report()))

    expect(view.scopeText).toContain('结构分析')
    expect(view.executabilityText).toContain('实际可执行性')
    expect(view.executionNote).toContain('不改变实际可执行性')
    expect(view.summaryText).toBe('审批节点 2 个，条件分支 2 条，并行结构 1 个，不支持节点 1 个')
    expect(view.expressibleText).toContain('否')
    expect(view.expressibleText).toContain('不代表实际可执行性')

    expect(view.approvalRows).toHaveLength(2)
    expect(view.approvalRows[0]).toMatchObject({
      title: '一审',
      approverText: 'BPMN 写死：zhangsan',
    })
    expect(view.approvalRows[1]).toMatchObject({
      title: '二审',
      approverText: '角色：审批角色',
    })

    expect(view.conditionRows).toHaveLength(2)
    expect(view.conditionRows[0]).toMatchObject({
      title: '金额分流',
      branchText: '大额',
      expressionText: '条件表达式：${amount > 5000}',
      targetText: '财务复核',
      designerText: '不可直接表达（需人工重建）',
    })
    expect(view.conditionRows[0].reason).toContain('条件表达式')
    expect(view.conditionRows[1]).toMatchObject({
      branchText: 'flowDefault',
      defaultText: '默认分支',
      designerText: '可直接表达',
    })

    expect(view.parallelRows[0]).toMatchObject({
      title: '并行开始',
      kindText: '并行网关 · 分叉',
      targetText: '一审、二审',
      designerText: '不可直接表达（需人工重建）',
    })
    expect(view.parallelRows[0].reason).toContain('并行网关')

    expect(view.unsupportedRows[0]).toMatchObject({
      title: '等待一小时',
      typeText: 'intermediateCatchEvent',
      categoryText: PACKAGE_UNSUPPORTED_CATEGORY_LABELS.TIMER,
      detail: 'timerEventDefinition(timeDuration=PT1H)',
    })
    expect(view.unsupportedRows[0].reason).toContain('定时器')
    expect(view.limitationRows.map((item) => item.message)).toContain(
      '可视化设计器不提供 BPMN 自动转换。',
    )
  })

  it('shows rule target fallback and missing approver config clearly', () => {
    const parsed = parsePackageReport(
      report({
        approvalNodes: [
          {
            nodeId: 'missing',
            nodeName: '未配置节点',
            nodeType: 'userTask',
            bpmnAssignee: '',
            bpmnCandidateUsers: ['alice'],
            bpmnCandidateGroups: [],
            approverRule: { sourceType: 'POST', targetId: 99, targetName: '' },
            approverSource: 'RULE',
            designerSupported: true,
            designerNote: '流程包使用 BPMN 候选人/候选组配置',
          },
          {
            nodeId: 'none',
            nodeName: '',
            nodeType: 'userTask',
            bpmnAssignee: '',
            bpmnCandidateUsers: [],
            bpmnCandidateGroups: [],
            approverRule: null,
            approverSource: 'MISSING',
            designerSupported: true,
          },
        ],
        parseError: '流程 zip 里没有可解析的流程图',
        summary: {
          approvalNodeCount: 2,
          conditionBranchCount: 0,
          parallelStructureCount: 0,
          unsupportedNodeCount: 0,
          designerExpressible: false,
        },
      }),
    )
    const view = presentPackageReport(parsed)

    expect(view.approvalRows[0].approverText).toBe('岗位：目标 #99')
    expect(view.approvalRows[0].note).toContain('候选人/候选组')
    expect(view.approvalRows[1].title).toBe('none')
    expect(view.approvalRows[1].approverText).toBe(PACKAGE_APPROVER_SOURCE_LABELS.MISSING)
    expect(view.parseError).toBe('流程 zip 里没有可解析的流程图')
  })
})
