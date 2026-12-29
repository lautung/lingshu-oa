import { describe, expect, it } from 'vitest'
import {
  addApprovalNode,
  blankDesign,
  designIssues,
  designSummary,
  parseDesignDefinition,
  parseDesignDefinitionText,
  renameDesignNode,
  serializeDesignDefinition,
  updateDesignNodeApprover,
} from '@/config/process-design'

describe('config/process-design', () => {
  it('starts from a blank ordered approval flow and inserts nodes with plus semantics', () => {
    const blank = blankDesign()
    expect(serializeDesignDefinition(blank)).toBe('{"version":1,"nodes":[]}')

    const first = addApprovalNode(blank)
    expect(first.node).toMatchObject({
      id: 'node_1',
      type: 'APPROVAL',
      name: '审批节点 1',
      approver: { sourceType: '', targetId: '' },
    })
    const second = addApprovalNode(first.design)
    expect(second.node.id).toBe('node_2')
    const inserted = addApprovalNode(second.design, 'node_1')
    expect(inserted.node.id).toBe('node_3')
    expect(inserted.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_3', 'node_2'])
  })

  it('renames nodes and updates approver source/target with reset on source change', () => {
    let { design } = addApprovalNode(blankDesign())
    const nodeId = design.nodes[0].id
    design = renameDesignNode(design, nodeId, '部门审批')
    expect(design.nodes[0].name).toBe('部门审批')

    design = updateDesignNodeApprover(design, nodeId, { sourceType: 'ROLE', targetId: 7 })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'ROLE', targetId: 7 })
    design = updateDesignNodeApprover(design, nodeId, { sourceType: 'POST' })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'POST', targetId: '' })
    design = updateDesignNodeApprover(design, nodeId, { targetId: 5 })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'POST', targetId: 5 })
    design = updateDesignNodeApprover(design, nodeId, { sourceType: 'DEPT_LEADER' })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'DEPT_LEADER', targetId: '' })
  })

  it('round-trips serialized structure and rejects damaged or incompatible definitions', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'ROLE', targetId: 7 })
    const text = serializeDesignDefinition(design)
    expect(parseDesignDefinitionText(text)).toEqual(design)
    expect(parseDesignDefinition(JSON.parse(text))).toEqual(design)

    for (const broken of [
      '',
      '{broken',
      '[]',
      '{"version":2,"nodes":[]}',
      '{"version":1}',
      '{"version":1,"nodes":[{"id":"node_1","type":"SCRIPT","name":"x"}]}',
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"x","approver":{"sourceType":"MAGIC"}}]}',
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"x"},{"id":"node_1","type":"APPROVAL","name":"y"}]}',
    ]) {
      expect(() => parseDesignDefinitionText(broken), broken).toThrow(
        '流程设计内容损坏或不兼容，请重试读取或返回',
      )
    }
  })

  it('lists blocking issues and summary for publish check skeleton', () => {
    expect(designIssues(blankDesign())).toEqual([
      { level: 'blocking', message: '流程至少需要一个审批节点' },
      { level: 'info', message: '共 0 个审批节点，最长审批路径 0 步，分支 0 个' },
    ])

    let { design } = addApprovalNode(blankDesign())
    expect(designIssues(design)).toEqual([
      { level: 'blocking', nodeId: 'node_1', message: '审批节点[审批节点 1]缺少审批人来源' },
      { level: 'info', message: '共 1 个审批节点，最长审批路径 1 步，分支 0 个' },
    ])

    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'ROLE' })
    expect(designIssues(design)[0]).toEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]缺少角色目标',
    })

    design = renameDesignNode(design, 'node_1', '  ')
    expect(designIssues(design).map((issue) => issue.message)).toEqual([
      '审批节点[node_1]名称不能为空',
      '审批节点[node_1]缺少角色目标',
      '共 1 个审批节点，最长审批路径 1 步，分支 0 个',
    ])

    design = updateDesignNodeApprover(renameDesignNode(design, 'node_1', '部门审批'), 'node_1', {
      sourceType: 'DEPT_LEADER',
    })
    expect(designIssues(design)).toEqual([
      { level: 'info', message: '共 1 个审批节点，最长审批路径 1 步，分支 0 个' },
    ])
    expect(designSummary(design)).toEqual({ nodeCount: 1, branchCount: 0, longestPath: 1 })
  })
})
