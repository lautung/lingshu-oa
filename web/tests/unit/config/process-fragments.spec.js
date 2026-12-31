import { describe, expect, it } from 'vitest'
import {
  DESIGN_FRAGMENT_API,
  DESIGN_FRAGMENT_PAGE_SIZE,
  designFragmentCandidate,
  designFragmentInsertAnchor,
  designFragmentSummary,
  fragmentDeleteRequest,
  fragmentDetailRequest,
  fragmentInsertRequest,
  fragmentListRequest,
  fragmentSaveRequest,
  parseDesignFragmentDetail,
  parseDesignFragmentInsert,
  parseDesignFragmentPage,
  parseDesignFragments,
  resolveDesignFragmentName,
} from '@/config/process-fragments'
import { serializeDesignDefinition } from '@/config/process-design'

const approvalNode = (id, name, extra = {}) => ({
  id,
  type: 'APPROVAL',
  name,
  approver: { sourceType: 'USER', targetId: 3 },
  selfApproval: { mode: 'DENY' },
  position: { x: 0, y: 0 },
  ...extra,
})

const conditionNode = (id, name, extra = {}) => ({
  id,
  type: 'CONDITION',
  name,
  branches: [
    {
      id: 'branch_1',
      name: '大额',
      groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000', valueTo: '' }] }],
      nodes: [approvalNode(`${id}_branch_node`, '大额加审')],
    },
  ],
  defaultBranch: { id: `${id}_default`, name: '默认分支', nodes: [] },
  position: { x: 0, y: 80 },
  ...extra,
})

const design = (nodes) => ({ version: 1, nodes })

describe('流程片段领域模块（#609）', () => {
  it('把同层连续审批节点或条件分支投影为片段定义（含节点配置）', () => {
    const current = design([
      approvalNode('node_1', '部门初审'),
      approvalNode('node_2', '财务复核', {
        approvalMode: 'COUNTERSIGN',
        timeLimitHours: 24,
        backupApprover: { sourceType: 'USER', targetId: 9 },
      }),
      conditionNode('cond_1', '金额分流'),
    ])

    const candidate = designFragmentCandidate(current, ['node_1', 'node_2'])
    expect(candidate.ok).toBe(true)
    expect(candidate.summary).toBe('2 个审批节点')
    expect(candidate.suggestedName).toBe('部门初审片段')
    const parsed = JSON.parse(candidate.definition)
    expect(parsed.version).toBe(1)
    expect(parsed.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])
    expect(parsed.nodes[1]).toMatchObject({
      approvalMode: 'COUNTERSIGN',
      timeLimitHours: 24,
      backupApprover: { sourceType: 'USER', targetId: 9 },
    })

    const condition = designFragmentCandidate(current, ['cond_1'])
    expect(condition.ok).toBe(true)
    expect(condition.summary).toBe('1 个审批节点、1 个条件分支')
    expect(JSON.parse(condition.definition).nodes[0].defaultBranch).toMatchObject({
      id: 'cond_1_default',
      name: '默认分支',
    })
    expect(JSON.parse(condition.definition)).toEqual(
      JSON.parse(serializeDesignDefinition(design([current.nodes[2]]))),
    )
  })

  it('拒绝未选择、跨层/不连续/重复选择、并行节点与缺默认分支的条件分支', () => {
    const current = design([
      approvalNode('node_1', '甲'),
      approvalNode('node_2', '乙'),
      conditionNode('cond_1', '分流'),
      {
        id: 'par_1',
        type: 'PARALLEL',
        name: '并行',
        paths: [
          { id: 'p1', name: '甲', nodes: [approvalNode('node_3', '并行甲')] },
          { id: 'p2', name: '乙', nodes: [approvalNode('node_4', '并行乙')] },
        ],
        position: { x: 0, y: 0 },
      },
    ])
    expect(designFragmentCandidate(current, [])).toEqual({
      ok: false,
      reason: '请先选择要保存的连续审批节点或条件分支',
    })
    expect(designFragmentCandidate(current, ['node_1', 'cond_1'])).toEqual({
      ok: false,
      reason: '只能选择同一层连续节点',
    })
    expect(designFragmentCandidate(current, ['node_1', 'node_3'])).toEqual({
      ok: false,
      reason: '只能选择同一层的节点',
    })
    expect(designFragmentCandidate(current, ['par_1'])).toEqual({
      ok: false,
      reason: '流程片段只支持连续审批节点或条件分支',
    })
    const missingDefault = design([
      {
        ...conditionNode('cond_missing', '缺省分支'),
        defaultBranch: null,
      },
    ])
    expect(designFragmentCandidate(missingDefault, ['cond_missing'])).toEqual({
      ok: false,
      reason: '条件分支节点[缺省分支]缺少默认分支',
    })
  })

  it('插入位置以最后一个所选节点为锚点，无选择时追加到末尾', () => {
    const current = design([
      approvalNode('node_1', '甲'),
      approvalNode('node_2', '乙'),
      conditionNode('cond_1', '分流'),
    ])
    expect(designFragmentInsertAnchor(current, [])).toEqual({
      afterNodeId: null,
      label: '追加到流程末尾',
    })
    expect(designFragmentInsertAnchor(current, ['node_2', 'node_1'])).toEqual({
      afterNodeId: 'node_2',
      label: '插入到节点[乙]之后',
    })
    expect(designFragmentInsertAnchor(current, ['cond_1'])).toEqual({
      afterNodeId: 'cond_1',
      label: '插入到节点[分流]之后',
    })
    // 非法选择（跨层）退回追加末尾，由用户重新选择后插入。
    expect(designFragmentInsertAnchor(current, ['node_1', 'cond_1'])).toEqual({
      afterNodeId: null,
      label: '追加到流程末尾',
    })
  })

  it('名称解析留空用建议名称并校验长度', () => {
    expect(resolveDesignFragmentName('', '财务复核片段')).toEqual({
      ok: true,
      name: '财务复核片段',
    })
    expect(resolveDesignFragmentName('  自定义片段 ', '忽略')).toEqual({
      ok: true,
      name: '自定义片段',
    })
    expect(resolveDesignFragmentName('名'.repeat(101), '忽略')).toEqual({
      ok: false,
      reason: '流程片段名称过长',
    })
    expect(resolveDesignFragmentName('', ' ')).toEqual({
      ok: false,
      reason: '流程片段名称不能为空',
    })
  })

  it('解析分页片段摘要与插入结果，拒绝残缺载荷', () => {
    const definition = serializeDesignDefinition(design([approvalNode('node_1', '甲')]))
    const page = parseDesignFragmentPage({
      current: 1,
      size: DESIGN_FRAGMENT_PAGE_SIZE,
      total: 5,
      records: [
        {
          id: 7,
          name: ' 财务复核片段 ',
          summary: '1 个审批节点',
          createdBy: 1,
          createTime: '2026-12-31 10:00:00',
        },
        { id: 8, name: '旧摘要片段', definition },
      ],
    })
    expect(page.total).toBe(5)
    expect(page.fragments).toEqual([
      {
        id: 7,
        name: '财务复核片段',
        summary: '1 个审批节点',
        createdBy: 1,
        createTime: '2026-12-31 10:00:00',
      },
      { id: 8, name: '旧摘要片段', summary: '1 个审批节点' },
    ])
    expect(parseDesignFragments({ records: page.fragments, total: 2 })).toEqual(page.fragments)
    expect(designFragmentSummary(definition)).toBe('1 个审批节点')
    expect(() => parseDesignFragments({})).toThrow('流程片段列表格式无效')
    expect(() => parseDesignFragments([])).toThrow('流程片段列表格式无效')
    expect(() =>
      parseDesignFragments({ records: [{ id: 1, name: '', summary: '1 个审批节点' }] }),
    ).toThrow('流程片段列表格式无效')
    expect(() => parseDesignFragments({ records: [{ id: 1, name: '缺摘要' }] })).toThrow(
      '流程片段列表格式无效',
    )
    const detail = parseDesignFragmentDetail({
      id: 7,
      name: '财务复核片段',
      summary: '1 个审批节点',
      definition,
    })
    expect(detail.definition).toBe(definition)
    expect(detail.summary).toBe('1 个审批节点')
    expect(() =>
      parseDesignFragmentDetail({ id: 7, name: '缺定义', summary: '1 个审批节点' }),
    ).toThrow('流程片段列表格式无效')

    const inserted = parseDesignFragmentInsert({
      fragmentId: 7,
      fragmentName: '财务复核片段',
      designDefinition: definition,
      insertedNodeIds: ['node_1'],
    })
    expect(inserted.design.nodes.map((node) => node.id)).toEqual(['node_1'])
    expect(inserted.insertedNodeIds).toEqual(['node_1'])
    expect(inserted.fragmentName).toBe('财务复核片段')
    expect(() => parseDesignFragmentInsert(null)).toThrow('流程片段插入结果不完整')
    expect(() =>
      parseDesignFragmentInsert({ designDefinition: '{}', insertedNodeIds: [] }),
    ).toThrow('流程片段插入结果不完整')
    expect(() =>
      parseDesignFragmentInsert({ designDefinition: definition, insertedNodeIds: [1] }),
    ).toThrow('流程片段插入结果不完整')
  })

  it('构造列表/详情/保存/删除/插入请求地址与载荷', () => {
    expect(fragmentListRequest()).toEqual({
      method: 'get',
      url: DESIGN_FRAGMENT_API,
      params: { page: 1, limit: DESIGN_FRAGMENT_PAGE_SIZE },
    })
    expect(fragmentListRequest(2, 20)).toEqual({
      method: 'get',
      url: DESIGN_FRAGMENT_API,
      params: { page: 2, limit: 20 },
    })
    expect(fragmentDetailRequest(9)).toEqual({
      method: 'get',
      url: `${DESIGN_FRAGMENT_API}/9`,
    })
    expect(fragmentSaveRequest('片段', '{"version":1,"nodes":[]}')).toEqual({
      method: 'post',
      url: DESIGN_FRAGMENT_API,
      data: { name: '片段', definition: '{"version":1,"nodes":[]}' },
    })
    expect(fragmentDeleteRequest('9')).toEqual({
      method: 'delete',
      url: `${DESIGN_FRAGMENT_API}/9`,
    })
    expect(
      fragmentInsertRequest(9, {
        designDefinition: '{"version":1,"nodes":[]}',
        afterNodeId: 'node_1',
        versionId: '8',
      }),
    ).toEqual({
      method: 'post',
      url: `${DESIGN_FRAGMENT_API}/9/insert`,
      data: {
        designDefinition: '{"version":1,"nodes":[]}',
        afterNodeId: 'node_1',
        versionId: '8',
      },
    })
    expect(fragmentInsertRequest(9, { designDefinition: '{"version":1,"nodes":[]}' }).data).toEqual(
      { designDefinition: '{"version":1,"nodes":[]}' },
    )
  })
})
