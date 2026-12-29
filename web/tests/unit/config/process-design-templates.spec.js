import { describe, expect, it } from 'vitest'
import {
  blankDesign,
  conditionOperatorsForType,
  designIssues,
  designSummary,
  parseDesignDefinitionText,
  serializeDesignDefinition,
  updateBranchCondition,
  updateDesignNodeApprover,
} from '@/config/process-design'
import {
  DESIGN_EXAMPLE_OPTIONS,
  buildDesignExample,
  designExampleOption,
} from '@/config/process-design-templates'

const amountField = {
  field: 'amount',
  label: '报销金额',
  type: 'AMOUNT',
  operators: conditionOperatorsForType('AMOUNT'),
}
const deptField = {
  field: 'deptId',
  label: '申请部门',
  type: 'DEPT',
  operators: conditionOperatorsForType('DEPT'),
}

describe('config/process-design-templates', () => {
  it('lists blank and four structural examples in a stable order', () => {
    expect(DESIGN_EXAMPLE_OPTIONS.map((item) => [item.key, item.name])).toEqual([
      ['blank', '空白'],
      ['single', '单级审批'],
      ['multi', '多级审批'],
      ['amount', '金额分级审批'],
      ['department', '部门分流审批'],
    ])
    for (const option of DESIGN_EXAMPLE_OPTIONS) {
      expect(option.description.trim()).not.toBe('')
      expect(designExampleOption(option.key)).toEqual(option)
    }
    expect(designExampleOption('missing')).toBeNull()
  })

  it('builds a blank design equal to blankDesign', () => {
    const design = buildDesignExample('blank')
    expect(design).toEqual(blankDesign())
    expect(design).not.toBe(blankDesign())
  })

  it('builds the single-level example with one unbound approval node', () => {
    const design = buildDesignExample('single')
    expect(design).toEqual({
      version: 1,
      nodes: [
        {
          id: 'node_1',
          type: 'APPROVAL',
          name: '负责人审批',
          approver: { sourceType: '', targetId: '' },
          selfApproval: { mode: 'DENY', transferUser: '' },
          position: { x: 0, y: 0 },
        },
      ],
    })
    expect(designIssues(design).filter((issue) => issue.level === 'blocking')).toEqual([
      { level: 'blocking', nodeId: 'node_1', message: '审批节点[负责人审批]缺少审批人来源' },
    ])
  })

  it('builds the multi-level example with three ordered unbound approval nodes', () => {
    const design = buildDesignExample('multi')
    expect(design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'node_3'])
    expect(design.nodes.map((node) => node.name)).toEqual([
      '部门负责人审批',
      '分管领导审批',
      '总经理审批',
    ])
    for (const node of design.nodes) {
      expect(node.type).toBe('APPROVAL')
      if (node.type === 'APPROVAL') expect(node.approver).toEqual({ sourceType: '', targetId: '' })
    }
    expect(designSummary(design)).toEqual({ nodeCount: 3, branchCount: 0, longestPath: 3 })
    expect(
      designIssues(design)
        .filter((issue) => issue.level === 'blocking')
        .map((issue) => issue.message),
    ).toEqual([
      '审批节点[部门负责人审批]缺少审批人来源',
      '审批节点[分管领导审批]缺少审批人来源',
      '审批节点[总经理审批]缺少审批人来源',
    ])
  })

  it('builds the amount-tiered example with a threshold branch and default branch', () => {
    const design = buildDesignExample('amount')
    expect(design).toEqual({
      version: 1,
      nodes: [
        {
          id: 'node_1',
          type: 'APPROVAL',
          name: '部门负责人审批',
          approver: { sourceType: '', targetId: '' },
          selfApproval: { mode: 'DENY', transferUser: '' },
          position: { x: 0, y: 0 },
        },
        {
          id: 'cond_1',
          type: 'CONDITION',
          name: '金额分级',
          branches: [
            {
              id: 'branch_1',
              name: '超过 5000 元加审',
              groups: [
                {
                  conditions: [{ field: '', operator: 'GT', value: '5000', valueTo: '' }],
                },
              ],
              nodes: [
                {
                  id: 'node_2',
                  type: 'APPROVAL',
                  name: '财务负责人审批',
                  approver: { sourceType: '', targetId: '' },
                  selfApproval: { mode: 'DENY', transferUser: '' },
                  position: { x: 0, y: 0 },
                },
              ],
            },
          ],
          defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
          position: { x: 180, y: 80 },
        },
      ],
    })
    expect(designSummary(design)).toEqual({ nodeCount: 2, branchCount: 1, longestPath: 2 })
    expect(
      designIssues(design)
        .filter((issue) => issue.level === 'blocking')
        .map((issue) => issue.message),
    ).toEqual([
      '审批节点[部门负责人审批]缺少审批人来源',
      '审批节点[财务负责人审批]缺少审批人来源',
      '条件分支[超过 5000 元加审]缺少条件字段',
    ])
  })

  it('builds the department-routing example with in-branch and default approval nodes', () => {
    const design = buildDesignExample('department')
    expect(design).toEqual({
      version: 1,
      nodes: [
        {
          id: 'cond_1',
          type: 'CONDITION',
          name: '部门分流',
          branches: [
            {
              id: 'branch_1',
              name: '属于指定部门',
              groups: [{ conditions: [{ field: '', operator: 'IN', value: '', valueTo: '' }] }],
              nodes: [
                {
                  id: 'node_1',
                  type: 'APPROVAL',
                  name: '指定部门负责人审批',
                  approver: { sourceType: '', targetId: '' },
                  selfApproval: { mode: 'DENY', transferUser: '' },
                  position: { x: 0, y: 0 },
                },
              ],
            },
          ],
          defaultBranch: {
            id: 'cond_1_default',
            name: '默认分支',
            nodes: [
              {
                id: 'node_2',
                type: 'APPROVAL',
                name: '其他部门负责人审批',
                approver: { sourceType: '', targetId: '' },
                selfApproval: { mode: 'DENY', transferUser: '' },
                position: { x: 0, y: 0 },
              },
            ],
          },
          position: { x: 0, y: 80 },
        },
      ],
    })
    expect(designSummary(design)).toEqual({ nodeCount: 2, branchCount: 1, longestPath: 1 })
    expect(
      designIssues(design)
        .filter((issue) => issue.level === 'blocking')
        .map((issue) => issue.message),
    ).toEqual([
      '审批节点[指定部门负责人审批]缺少审批人来源',
      '审批节点[其他部门负责人审批]缺少审批人来源',
      '条件分支[属于指定部门]缺少条件字段',
    ])
  })

  it('round-trips every example through the design definition parser', () => {
    for (const option of DESIGN_EXAMPLE_OPTIONS) {
      const design = buildDesignExample(option.key)
      expect(parseDesignDefinitionText(serializeDesignDefinition(design)), option.key).toEqual(
        design,
      )
    }
  })

  it('returns independent deep copies so editing one design never leaks into others', () => {
    const first = buildDesignExample('amount')
    const second = buildDesignExample('amount')
    expect(first).not.toBe(second)
    expect(first.nodes).not.toBe(second.nodes)
    const firstCondition = first.nodes[1]
    expect(firstCondition.type).toBe('CONDITION')
    if (firstCondition.type !== 'CONDITION') return
    const firstBranch = firstCondition.branches[0]
    firstBranch.name = '已修改分支'
    firstBranch.groups[0].conditions[0].value = '9999'
    firstBranch.nodes[0].name = '已修改节点'
    firstCondition.defaultBranch.nodes.push({
      id: 'node_99',
      type: 'APPROVAL',
      name: '新增节点',
      approver: { sourceType: 'DEPT_LEADER', targetId: '' },
      selfApproval: { mode: 'DENY', transferUser: '' },
      position: { x: 0, y: 0 },
    })
    first.nodes[0].approver.sourceType = 'ROLE'

    const fresh = buildDesignExample('amount')
    expect(fresh).toEqual(buildDesignExample('amount'))
    expect(fresh).not.toEqual(first)
    const freshCondition = fresh.nodes[1]
    expect(freshCondition.type).toBe('CONDITION')
    if (freshCondition.type !== 'CONDITION') return
    expect(freshCondition.branches[0].name).toBe('超过 5000 元加审')
    expect(freshCondition.branches[0].groups[0].conditions[0].value).toBe('5000')
    expect(freshCondition.branches[0].nodes[0].name).toBe('财务负责人审批')
    expect(freshCondition.defaultBranch.nodes).toEqual([])
    expect(fresh.nodes[0].approver.sourceType).toBe('')

    const single = buildDesignExample('single')
    single.nodes[0].name = '被改掉'
    expect(buildDesignExample('single').nodes[0].name).toBe('负责人审批')
  })

  it('passes publish issues once an admin binds fields and approvers for amount example', () => {
    let design = buildDesignExample('amount')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'ROLE', targetId: 7 })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    expect(
      designIssues(design, [amountField]).filter((issue) => issue.level === 'blocking'),
    ).toEqual([])
    expect(
      designIssues(design, [amountField]).filter((issue) => issue.level === 'warning'),
    ).toEqual([])
  })

  it('passes publish issues once an admin binds fields and approvers for department example', () => {
    let design = buildDesignExample('department')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'deptId',
      operator: 'IN',
      value: '801',
    })
    expect(designIssues(design, [deptField]).filter((issue) => issue.level === 'blocking')).toEqual(
      [],
    )
    expect(designIssues(design, [deptField]).filter((issue) => issue.level === 'warning')).toEqual(
      [],
    )
  })
})
