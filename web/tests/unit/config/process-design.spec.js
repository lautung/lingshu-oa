import { describe, expect, it } from 'vitest'
import {
  addApprovalNode,
  addApprovalToBranch,
  addBranchCondition,
  addBranchConditionGroup,
  addConditionNode,
  addConditionToBranch,
  addConditionToPath,
  addApprovalToPath,
  addDesignBranch,
  addParallelNode,
  addParallelPath,
  removeParallelPath,
  renameParallelPath,
  isParallelNode,
  allDesignNodes,
  blankDesign,
  canMoveDesignNode,
  copyDesignNode,
  copyDesignNodes,
  conditionFieldsFromForm,
  conditionNodeDepth,
  conditionSummary,
  conditionOperatorLabel,
  conditionOperatorOptions,
  approvalModeLabel,
  designApprovalModeOf,
  designApproverLabel,
  designBackupApproverLabel,
  designTimeLimitOf,
  timeLimitLabel,
  DESIGN_TIME_LIMIT_MAX_HOURS,
  DESIGN_TIME_LIMIT_PRESETS,
  parseConditionFieldCatalog,
  designBranchImpact,
  designContainerTargets,
  designIssues,
  designMoveTargets,
  designNodeImpact,
  designNodeLocation,
  designNodeSelection,
  designNodesImpact,
  designSummary,
  moveDesignBranch,
  moveDesignNode,
  moveDesignNodes,
  previewDesignNodesMove,
  reorderDesignBranch,
  parseDesignDefinition,
  parseDesignDefinitionText,
  removeDesignBranch,
  removeDesignNode,
  removeDesignNodes,
  renameDesignBranch,
  renameDesignNode,
  serializeDesignDefinition,
  updateBranchCondition,
  updateDesignNodeApprovalMode,
  updateDesignNodeApprover,
  updateDesignNodeBackupApprover,
  updateDesignNodeSelfApproval,
  updateDesignNodeTimeLimit,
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

  it('serializes old and new dept leader sources without target and labels them', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'OLD_DEPT_LEADER' })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'OLD_DEPT_LEADER', targetId: '' })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].approver).toEqual({
      sourceType: 'OLD_DEPT_LEADER',
    })
    expect(designApproverLabel({ approver: { sourceType: 'OLD_DEPT_LEADER', targetId: '' } })).toBe(
      '原部门负责人',
    )

    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'NEW_DEPT_LEADER' })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].approver).toEqual({
      sourceType: 'NEW_DEPT_LEADER',
    })
    expect(designApproverLabel({ approver: { sourceType: 'NEW_DEPT_LEADER', targetId: '' } })).toBe(
      '目标部门负责人',
    )
    expect(parseDesignDefinition(JSON.parse(serializeDesignDefinition(design)))).toEqual(design)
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

describe('可视化金额条件分支（#576）', () => {
  const formProps = JSON.stringify([
    { type: 'input', field: 'reason', title: '报销事由' },
    { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
    { type: 'inputNumber', field: 'count', title: '件数' },
  ])

  it('extracts condition fields from form props with stable field binding and business label', () => {
    const fields = conditionFieldsFromForm(formProps)
    expect(fields.map((field) => [field.field, field.label, field.type])).toEqual([
      ['reason', '报销事由', 'TEXT'],
      ['amount', '报销金额', 'AMOUNT'],
      ['count', '件数', 'NUMBER'],
    ])
    expect(fields[1].operators).toEqual(['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'])
    const renamed = conditionFieldsFromForm(
      JSON.stringify([
        { type: 'inputNumber', field: 'amount', title: '新业务名称', props: { precision: 2 } },
      ]),
    )
    expect(renamed[0].field).toBe('amount')
    expect(renamed[0].label).toBe('新业务名称')
    expect(conditionFieldsFromForm('{broken')).toEqual([])
  })

  it('隐藏容器整棵子树不进条件字段目录，可见嵌套字段照常列出', () => {
    const fields = conditionFieldsFromForm(
      JSON.stringify([
        {
          type: 'row',
          children: [
            {
              type: 'col',
              hidden: true,
              children: [
                { type: 'input', field: 'secret', title: '隐藏容器字段' },
                { type: 'select', field: 'tags', title: '隐藏多选', props: { multiple: true } },
              ],
            },
            { type: 'input', field: 'nested', title: '可见嵌套字段' },
          ],
        },
        {
          type: 'row',
          hidden: true,
          children: [{ type: 'inputNumber', field: 'hiddenAmount', title: '隐藏金额' }],
        },
        { type: 'input', field: 'visible', title: '可见字段' },
      ]),
    )

    expect(fields.map((field) => field.field)).toEqual(['nested', 'visible'])
  })

  it('隐藏容器里的字段按其首次出现占位，不因后续可见同名字段重新进入目录', () => {
    const fields = conditionFieldsFromForm(
      JSON.stringify([
        {
          type: 'row',
          hidden: true,
          children: [{ type: 'input', field: 'amount', title: '隐藏金额' }],
        },
        { type: 'input', field: 'amount', title: '可见金额' },
        { type: 'input', field: 'reason', title: '事由' },
      ]),
    )

    expect(fields.map((field) => field.field)).toEqual(['reason'])
  })

  it('normalizes reserved system field identifiers to trusted catalog definitions', () => {
    const fields = conditionFieldsFromForm(
      JSON.stringify([
        { type: 'input', field: 'applicantId', title: '伪造申请人' },
        { type: 'input', field: 'applicantDeptId', title: '伪造部门' },
      ]),
    )
    expect(fields.map((field) => [field.field, field.label, field.type])).toEqual([
      ['applicantId', '申请人', 'USER'],
      ['applicantDeptId', '申请部门', 'DEPT'],
    ])
    expect(fields[0].operators).toEqual(['IN', 'NOT_IN'])
    expect(fields[1].operators).toEqual(['IN', 'NOT_IN'])
  })

  it('builds condition node with fixed default branch, edits priority/conditions and round-trips', () => {
    let { design, node } = addConditionNode(blankDesign())
    expect(node).toMatchObject({
      id: 'cond_1',
      type: 'CONDITION',
      name: '条件分支 1',
      defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
    })
    expect(node.branches.map((branch) => branch.id)).toEqual(['branch_1'])

    design = addDesignBranch(design, 'cond_1')
    const second = design.nodes[0].branches[1]
    expect(second.id).toBe('branch_2')
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    design = updateBranchCondition(design, 'cond_1', 'branch_2', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '10000',
    })
    // 调整优先级：branch_2 上移到第一。
    design = moveDesignBranch(design, 'cond_1', 'branch_2', -1)
    expect(design.nodes[0].branches.map((branch) => branch.id)).toEqual(['branch_2', 'branch_1'])

    // 默认分支 id 删除无效（固定末尾不可删除）。
    const same = removeDesignBranch(design, 'cond_1', 'cond_1_default')
    expect(same.nodes[0].defaultBranch.id).toBe('cond_1_default')
    design = removeDesignBranch(design, 'cond_1', 'branch_2')
    expect(design.nodes[0].branches.map((branch) => branch.id)).toEqual(['branch_1'])

    const added = addApprovalToBranch(design, 'cond_1', 'branch_1')
    expect(added.node.id).toBe('node_1')
    expect(added.design.nodes[0].branches[0].nodes[0].id).toBe('node_1')
    design = added.design
    design = renameDesignNode(design, 'node_1', '财务负责人审批')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'ROLE', targetId: 826 })
    // 分支内节点也可通过同一接口选中/更新。
    expect(design.nodes[0].branches[0].nodes[0]).toMatchObject({
      name: '财务负责人审批',
      approver: { sourceType: 'ROLE', targetId: 826 },
    })

    const text = serializeDesignDefinition(design)
    expect(parseDesignDefinitionText(text)).toEqual(design)
  })

  it('supports groups/or conditions and reports publish blocking issues with field catalog', () => {
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    design = addBranchConditionGroup(design, 'cond_1', 'branch_1')
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 1, 0, {
      field: 'count',
      operator: 'GTE',
      value: '3',
    })
    const fields = conditionFieldsFromForm(formProps)
    expect(conditionSummary(design.nodes[0].branches[0].groups, fields)).toBe(
      '报销金额 大于 5000 或 件数 大于等于 3',
    )
    // 两个分支都含审批节点，全程无审批路径不再阻断；条件完整时只有 info。
    expect(designIssues(design, fields)).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])
    expect(designSummary(design)).toEqual({ nodeCount: 2, branchCount: 1, longestPath: 1 })

    // 未选字段/比较方式/阈值/字段失效都阻断发布。
    const incomplete = designIssues(
      updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
        field: '',
        operator: '',
        value: '',
      }),
      fields,
    )
    expect(incomplete.map((issue) => issue.message)).toContain('条件分支[条件分支 1]缺少条件字段')
    const unknown = designIssues(
      updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, { field: 'ghost' }),
      fields,
    )
    expect(unknown.map((issue) => issue.message)).toContain('条件字段[ghost]不存在')
    const badThreshold = designIssues(
      updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, { value: 'abc' }),
      fields,
    )
    expect(badThreshold.map((issue) => issue.message)).toContain('条件字段[报销金额]判断阈值无效')
  })

  it('supports countersign approval mode, defaults to or-sign and keeps legacy JSON unchanged', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'ROLE', targetId: 821 })
    const node = design.nodes[0]
    expect(node.type).toBe('APPROVAL')
    expect(designApprovalModeOf(node)).toBe('OR')
    expect(approvalModeLabel('OR')).toBe('或签')
    expect(approvalModeLabel('COUNTERSIGN')).toBe('会签')
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].approvalMode).toBeUndefined()

    design = updateDesignNodeApprovalMode(design, 'node_1', 'COUNTERSIGN')
    expect(designApprovalModeOf(design.nodes[0])).toBe('COUNTERSIGN')
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].approvalMode).toBe('COUNTERSIGN')
    const restored = parseDesignDefinitionText(serializeDesignDefinition(design))
    expect(restored).toEqual(design)
    expect(designApprovalModeOf(restored.nodes[0])).toBe('COUNTERSIGN')

    // 旧 JSON 没有 approvalMode 字段：读取视为或签；显式 OR 也归一为缺省。
    const legacy = parseDesignDefinitionText(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"旧节点","approver":{"sourceType":"DEPT_LEADER"}}]}',
    )
    expect(legacy.nodes[0].approvalMode).toBeUndefined()
    expect(designApprovalModeOf(legacy.nodes[0])).toBe('OR')
    const explicitOr = parseDesignDefinitionText(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"或签节点","approver":{"sourceType":"DEPT_LEADER"},"approvalMode":"OR"}]}',
    )
    expect(explicitOr.nodes[0].approvalMode).toBeUndefined()
    expect(() =>
      parseDesignDefinitionText(
        '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏方式","approver":{"sourceType":"DEPT_LEADER"},"approvalMode":"MAJORITY"}]}',
      ),
    ).toThrow('流程设计内容损坏或不兼容，请重试读取或返回')

    // 复制节点保留审批方式；切回或签后省略字段。
    const copied = copyDesignNode(design, 'node_1')
    expect(copied).not.toBeNull()
    expect(designApprovalModeOf(copied.node)).toBe('COUNTERSIGN')
    const backToOr = updateDesignNodeApprovalMode(design, 'node_1', 'OR')
    expect(designApprovalModeOf(backToOr.nodes[0])).toBe('OR')
    expect('approvalMode' in backToOr.nodes[0]).toBe(false)
    expect(serializeDesignDefinition(backToOr)).toBe(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"审批节点 1","approver":{"sourceType":"ROLE","targetId":821},"position":{"x":0,"y":0}}]}',
    )
  })

  it('still accepts linear v1 designs unchanged', () => {
    let { design } = addApprovalNode(blankDesign())
    design = renameDesignNode(design, 'node_1', '部门审批')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    expect(serializeDesignDefinition(design)).toBe(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"部门审批","approver":{"sourceType":"DEPT_LEADER"},"position":{"x":0,"y":0}}]}',
    )
    expect(parseDesignDefinition(JSON.parse(serializeDesignDefinition(design)))).toEqual(design)
  })
})

describe('审批人来源与节点自审策略（#575）', () => {
  it('supports designated user source, defaults to deny self and round-trips old JSON', () => {
    const { design: initial } = addApprovalNode(blankDesign())
    expect(initial.nodes[0].selfApproval).toEqual({ mode: 'DENY', transferUser: '' })

    let design = updateDesignNodeApprover(initial, 'node_1', { sourceType: 'USER', targetId: 3 })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'USER', targetId: 3 })
    expect(serializeDesignDefinition(design)).toBe(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"审批节点 1","approver":{"sourceType":"USER","targetId":3},"position":{"x":0,"y":0}}]}',
    )
    expect(parseDesignDefinitionText(serializeDesignDefinition(design))).toEqual(design)

    // 旧版本节点没有 selfApproval：读取视为默认禁止自审。
    const legacy = parseDesignDefinitionText(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"旧节点","approver":{"sourceType":"DEPT_LEADER"}}]}',
    )
    expect(legacy.nodes[0].selfApproval).toEqual({ mode: 'DENY', transferUser: '' })
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'POST' })
    expect(design.nodes[0].approver).toEqual({ sourceType: 'POST', targetId: '' })
  })

  it('serializes allow and transfer self-approval policies and validates transfer user', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'ALLOW' })
    expect(design.nodes[0].selfApproval).toEqual({ mode: 'ALLOW', transferUser: '' })
    const allowed = parseDesignDefinitionText(serializeDesignDefinition(design))
    expect(allowed.nodes[0].selfApproval).toEqual({ mode: 'ALLOW', transferUser: '' })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].selfApproval).toEqual({
      mode: 'ALLOW',
    })

    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'TRANSFER' })
    expect(design.nodes[0].selfApproval).toEqual({ mode: 'TRANSFER', transferUser: '' })
    design = updateDesignNodeSelfApproval(design, 'node_1', { transferUser: 4 })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].selfApproval).toEqual({
      mode: 'TRANSFER',
      transferUser: 4,
    })
    expect(parseDesignDefinitionText(serializeDesignDefinition(design))).toEqual(design)

    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'DENY' })
    expect(design.nodes[0].selfApproval).toEqual({ mode: 'DENY', transferUser: '' })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].selfApproval).toBeUndefined()

    expect(() =>
      parseDesignDefinitionText(
        '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏策略","approver":{"sourceType":"DEPT_LEADER"},"selfApproval":{"mode":"MAGIC"}}]}',
      ),
    ).toThrow('流程设计内容损坏或不兼容，请重试读取或返回')
  })

  it('reports blocking issues for missing user target or transfer user and warns on allow self', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'USER' })
    expect(designIssues(design)[0]).toEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]缺少指定人员目标',
    })

    design = updateDesignNodeApprover(design, 'node_1', { targetId: 3 })
    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'TRANSFER' })
    expect(designIssues(design)[0]).toEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]缺少转交人',
    })

    design = updateDesignNodeSelfApproval(design, 'node_1', { transferUser: 4 })
    expect(designIssues(design).filter((issue) => issue.level === 'blocking')).toEqual([])

    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'ALLOW' })
    expect(designIssues(design)).toContainEqual({
      level: 'warning',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]允许自审，存在申请人审批本人申请的风险',
    })
  })
})

describe('节点备用审批人（#601）', () => {
  it('默认不配置，配置后随设计定义往返且不改旧 JSON 形状', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'USER', targetId: 3 })
    expect(design.nodes[0].backupApprover).toBeUndefined()
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].backupApprover).toBeUndefined()

    design = updateDesignNodeBackupApprover(design, 'node_1', { sourceType: 'ROLE', targetId: 821 })
    expect(design.nodes[0].backupApprover).toEqual({ sourceType: 'ROLE', targetId: 821 })
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].backupApprover).toEqual({
      sourceType: 'ROLE',
      targetId: 821,
    })
    const restored = parseDesignDefinitionText(serializeDesignDefinition(design))
    expect(restored).toEqual(design)
    expect(
      designBackupApproverLabel(restored.nodes[0], { roles: [{ id: 821, name: '财务' }] }),
    ).toBe('角色：财务')
    expect(designBackupApproverLabel(restored.nodes[0])).toBe('角色：821')

    // 切换来源清空目标；清空来源后移除备用审批人字段。
    design = updateDesignNodeBackupApprover(design, 'node_1', { sourceType: 'USER' })
    expect(design.nodes[0].backupApprover).toEqual({ sourceType: 'USER', targetId: '' })
    design = updateDesignNodeBackupApprover(design, 'node_1', { targetId: 4 })
    expect(design.nodes[0].backupApprover).toEqual({ sourceType: 'USER', targetId: 4 })
    design = updateDesignNodeBackupApprover(design, 'node_1', { sourceType: '' })
    expect('backupApprover' in design.nodes[0]).toBe(false)
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].backupApprover).toBeUndefined()

    // 旧 JSON 没有备用审批人字段：读取为不配置。
    const legacy = parseDesignDefinitionText(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"旧节点","approver":{"sourceType":"DEPT_LEADER"}}]}',
    )
    expect(legacy.nodes[0].backupApprover).toBeUndefined()
    expect(designBackupApproverLabel(legacy.nodes[0])).toBe('未配置备用审批人')
  })

  it('校验备用审批人目标并在复制节点时深拷贝', () => {
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = updateDesignNodeBackupApprover(design, 'node_1', { sourceType: 'USER' })
    expect(designIssues(design)).toContainEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]的备用审批人缺少指定人员目标',
    })
    design = updateDesignNodeBackupApprover(design, 'node_1', { targetId: 4 })
    expect(designIssues(design).filter((issue) => issue.level === 'blocking')).toEqual([])
    const copied = copyDesignNode(design, 'node_1')
    expect(copied.node.backupApprover).toEqual({ sourceType: 'USER', targetId: 4 })
    copied.design.nodes[1].backupApprover.targetId = 9
    expect(copied.design.nodes[0].backupApprover.targetId).toBe(4)
  })

  it('拒绝损坏的备用审批人配置', () => {
    expect(() =>
      parseDesignDefinitionText(
        '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏备用","approver":{"sourceType":"DEPT_LEADER"},"backupApprover":{"sourceType":"MAGIC"}}]}',
      ),
    ).toThrow('流程设计内容损坏或不兼容，请重试读取或返回')
  })
})

describe('节点办理时限（#603）', () => {
  it('默认不限时，支持 12/24/48 预设与自定义小时并随 JSON 往返', () => {
    expect(DESIGN_TIME_LIMIT_PRESETS).toEqual([12, 24, 48])
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'USER', targetId: 3 })
    expect(design.nodes[0].timeLimitHours).toBeUndefined()
    expect(designTimeLimitOf(design.nodes[0])).toBeNull()
    expect(timeLimitLabel(undefined)).toBe('不限时')
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].timeLimitHours).toBeUndefined()

    for (const hours of [12, 24, 48, 6]) {
      design = updateDesignNodeTimeLimit(design, 'node_1', hours)
      expect(design.nodes[0].timeLimitHours).toBe(hours)
      expect(designTimeLimitOf(design.nodes[0])).toBe(hours)
      expect(timeLimitLabel(hours)).toBe(`${hours} 小时`)
      expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].timeLimitHours).toBe(hours)
      expect(
        parseDesignDefinitionText(serializeDesignDefinition(design)).nodes[0].timeLimitHours,
      ).toBe(hours)
    }

    // 自定义上限与旧 JSON 兼容；清回不限时后省略字段。
    design = updateDesignNodeTimeLimit(design, 'node_1', DESIGN_TIME_LIMIT_MAX_HOURS)
    expect(design.nodes[0].timeLimitHours).toBe(DESIGN_TIME_LIMIT_MAX_HOURS)
    design = updateDesignNodeTimeLimit(design, 'node_1', null)
    expect('timeLimitHours' in design.nodes[0]).toBe(false)
    expect(JSON.parse(serializeDesignDefinition(design)).nodes[0].timeLimitHours).toBeUndefined()
    const legacy = parseDesignDefinitionText(
      '{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"旧节点","approver":{"sourceType":"DEPT_LEADER"}}]}',
    )
    expect(legacy.nodes[0].timeLimitHours).toBeUndefined()
  })

  it('拒绝无效时限并在复制节点时保留配置', () => {
    for (const bad of ['0', '-1', '1.5', '"abc"', '8761']) {
      expect(() =>
        parseDesignDefinitionText(
          `{"version":1,"nodes":[{"id":"node_1","type":"APPROVAL","name":"坏时限","approver":{"sourceType":"DEPT_LEADER"},"timeLimitHours":${bad}}]}`,
        ),
      ).toThrow('流程设计内容损坏或不兼容，请重试读取或返回')
    }
    let { design } = addApprovalNode(blankDesign())
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = updateDesignNodeTimeLimit(design, 'node_1', 0)
    expect(design.nodes[0].timeLimitHours).toBeUndefined()
    design = updateDesignNodeTimeLimit(design, 'node_1', 24)
    const copied = copyDesignNode(design, 'node_1')
    expect(copied.node.timeLimitHours).toBe(24)
    expect(designIssues(design).filter((issue) => issue.level === 'blocking')).toEqual([])
    const invalid = { ...design, nodes: [{ ...design.nodes[0], timeLimitHours: 0 }] }
    expect(designIssues(invalid).map((issue) => issue.message)).toContain(
      '审批节点[审批节点 1]的办理时限无效',
    )
  })
})

describe('业务条件字段目录与组织成员判断（#577）', () => {
  it('解析服务端业务字段目录并拒绝损坏或不支持的类型', () => {
    const fields = parseConditionFieldCatalog([
      {
        field: 'totalAmount',
        label: '报销合计',
        type: 'AMOUNT',
        operators: ['GT', 'LTE', 'BETWEEN'],
      },
      { field: 'applicantDeptId', label: '申请部门', type: 'DEPT', operators: ['IN', 'NOT_IN'] },
      { field: 'applicantId', label: '申请人', type: 'USER', operators: ['IN', 'NOT_IN'] },
    ])
    expect(fields.map((field) => field.field)).toEqual([
      'totalAmount',
      'applicantDeptId',
      'applicantId',
    ])
    expect(fields[0].operators).toEqual(['GT', 'LTE', 'BETWEEN'])
    expect(fields[1].operators).toEqual(['IN', 'NOT_IN'])
    expect(conditionOperatorLabel('NOT_IN')).toBe('不属于')
    expect(() => parseConditionFieldCatalog(null)).toThrow('业务条件字段目录格式无效')
    expect(() =>
      parseConditionFieldCatalog([{ field: 'x', type: 'MAGIC', operators: [] }]),
    ).toThrow('业务条件字段类型不受支持')
  })

  it('部门与人员条件支持属于/不属于并校验标识阈值', () => {
    const fields = parseConditionFieldCatalog([
      { field: 'applicantDeptId', label: '申请部门', type: 'DEPT', operators: ['IN', 'NOT_IN'] },
      { field: 'applicantId', label: '申请人', type: 'USER', operators: ['IN', 'NOT_IN'] },
    ])
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'applicantDeptId',
      operator: 'IN',
      value: '801,802',
    })
    expect(conditionSummary(design.nodes[0].branches[0].groups, fields)).toBe(
      '申请部门 属于 801,802',
    )
    expect(designIssues(design, fields)).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])
    const bad = designIssues(
      updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, { value: 'dept-x' }),
      fields,
    )
    expect(bad.map((issue) => issue.message)).toContain('条件字段[申请部门]判断阈值无效')
  })
})

describe('九类条件字段类型与组合判断（#578）', () => {
  const allFormProps = JSON.stringify([
    {
      type: 'inputNumber',
      field: 'amount',
      title: '金额',
      props: { precision: 2 },
    },
    { type: 'inputNumber', field: 'days', title: '天数' },
    {
      type: 'radio',
      field: 'level',
      title: '级别',
      options: [
        { label: '普通', value: 'normal' },
        { label: 'VIP', value: 'vip' },
      ],
    },
    {
      type: 'select',
      field: 'tags',
      title: '标签',
      props: { multiple: true },
      options: [
        { label: '加班', value: 'ot' },
        { label: '外派', value: 'trip' },
      ],
    },
    { type: 'switch', field: 'flag', props: { activeValue: '1', inactiveValue: '0' } },
    { type: 'switch', field: 'urgent', title: '加急' },
    { type: 'datePicker', field: 'needDate', title: '需要日期' },
    { type: 'datePicker', field: 'range', title: '日期区间', props: { type: 'daterange' } },
    { type: 'input', field: 'reason', title: '事由' },
    { type: 'textarea', field: 'remark', title: '备注' },
    { type: 'dept', field: 'deptId', title: '部门' },
    { type: 'userSelect', field: 'ownerId', title: '负责人' },
  ])

  function conditionDesign(condition) {
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    return updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, condition)
  }

  it('提取九类表单控件、可用算子与单选多选选项，日期区间不参与判断', () => {
    const fields = conditionFieldsFromForm(allFormProps)
    expect(fields.map((field) => [field.field, field.type])).toEqual([
      ['amount', 'AMOUNT'],
      ['days', 'NUMBER'],
      ['level', 'OPTION'],
      ['tags', 'MULTI_OPTION'],
      ['urgent', 'BOOLEAN'],
      ['needDate', 'DATE'],
      ['reason', 'TEXT'],
      ['remark', 'TEXT'],
      ['deptId', 'DEPT'],
      ['ownerId', 'USER'],
    ])
    expect(fields.find((field) => field.field === 'level')).toMatchObject({
      operators: ['EQ', 'NE', 'ONE_OF'],
      options: [
        { label: '普通', value: 'normal' },
        { label: 'VIP', value: 'vip' },
      ],
    })
    expect(fields.find((field) => field.field === 'tags')?.operators).toEqual([
      'CONTAINS_ANY',
      'CONTAINS_ALL',
    ])
    expect(fields.find((field) => field.field === 'urgent')?.operators).toEqual([
      'IS_TRUE',
      'IS_FALSE',
    ])
    expect(fields.find((field) => field.field === 'needDate')?.operators).toEqual([
      'BEFORE',
      'AFTER',
      'BETWEEN',
    ])
    expect(fields.find((field) => field.field === 'reason')?.operators).toEqual([
      'EQ',
      'CONTAINS',
      'IS_EMPTY',
    ])
    expect(conditionOperatorLabel('ONE_OF')).toBe('属于其中之一')
    expect(conditionOperatorLabel('CONTAINS_ANY')).toBe('包含任一')
    expect(conditionOperatorLabel('BEFORE')).toBe('早于')
    expect(conditionOperatorLabel('IS_EMPTY')).toBe('为空')
  })

  it('条件摘要对无阈值算子不显示阈值，区间显示上下限', () => {
    const fields = conditionFieldsFromForm(allFormProps)
    let design = addConditionNode(blankDesign()).design
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'urgent',
      operator: 'IS_TRUE',
      value: '',
    })
    expect(conditionSummary(design.nodes[0].branches[0].groups, fields)).toBe('加急 是')
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'reason',
      operator: 'IS_EMPTY',
      value: '',
    })
    expect(conditionSummary(design.nodes[0].branches[0].groups, fields)).toBe('事由 为空')
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'needDate',
      operator: 'BETWEEN',
      value: '2026-03-01',
      valueTo: '2026-03-31',
    })
    expect(conditionSummary(design.nodes[0].branches[0].groups, fields)).toBe(
      '需要日期 区间 2026-03-01 至 2026-03-31',
    )
  })

  it('发布检查校验单选多选布尔日期文本阈值与类型不兼容', () => {
    const fields = conditionFieldsFromForm(allFormProps)
    const valid = [
      { field: 'level', operator: 'ONE_OF', value: 'normal,vip' },
      { field: 'tags', operator: 'CONTAINS_ALL', value: 'ot,trip' },
      { field: 'urgent', operator: 'IS_FALSE', value: '' },
      { field: 'needDate', operator: 'BETWEEN', value: '2026-03-01', valueTo: '2026-03-31' },
      { field: 'reason', operator: 'IS_EMPTY', value: '' },
      { field: 'deptId', operator: 'NOT_IN', value: '801,802' },
      { field: 'ownerId', operator: 'IN', value: '4' },
      { field: 'amount', operator: 'BETWEEN', value: '100', valueTo: '200' },
      { field: 'days', operator: 'GTE', value: '3' },
    ]
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    valid.forEach((condition, index) => {
      if (index > 0) design = addBranchCondition(design, 'cond_1', 'branch_1', 0)
      design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, index, condition)
    })
    expect(designIssues(design, fields)).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])

    const messages = (condition) =>
      designIssues(conditionDesign(condition), fields).map((issue) => issue.message)
    expect(messages({ field: 'level', operator: 'ONE_OF', value: ' , ' })).toContain(
      '条件分支[条件分支 1]缺少判断阈值',
    )
    expect(messages({ field: 'tags', operator: 'CONTAINS_ANY', value: '' })).toContain(
      '条件分支[条件分支 1]缺少判断阈值',
    )
    expect(messages({ field: 'needDate', operator: 'AFTER', value: '2026-02-30' })).toContain(
      '条件字段[需要日期]判断阈值无效',
    )
    expect(
      messages({
        field: 'needDate',
        operator: 'BETWEEN',
        value: '2026-04-01',
        valueTo: '2026-03-01',
      }),
    ).toContain('条件字段[需要日期]区间下限不能大于上限')
    expect(
      messages({ field: 'amount', operator: 'BETWEEN', value: '300', valueTo: '200' }),
    ).toContain('条件字段[金额]区间下限不能大于上限')
    expect(messages({ field: 'reason', operator: 'EQ', value: '' })).toContain(
      '条件分支[条件分支 1]缺少判断阈值',
    )
    expect(messages({ field: 'needDate', operator: 'GT', value: '2026-03-01' })).toContain(
      '条件字段[需要日期]的比较方式无效',
    )
    expect(messages({ field: 'ghost', operator: 'EQ', value: 'x' })).toContain(
      '条件字段[ghost]不存在',
    )
    expect(messages({ field: 'urgent', operator: 'IS_TRUE', value: '' })).not.toContain(
      '条件分支[条件分支 1]缺少判断阈值',
    )
    expect(messages({ field: 'reason', operator: 'IS_EMPTY', value: '' })).not.toContain(
      '条件分支[条件分支 1]缺少判断阈值',
    )
  })

  it('选项阈值用 JSON 字符串数组无损表达空格、逗号、分号与引号', () => {
    const fields = parseConditionFieldCatalog([
      {
        field: 'level',
        label: '级别',
        type: 'OPTION',
        operators: ['EQ', 'NE', 'ONE_OF'],
        options: [
          { label: '纽约', value: 'New York' },
          { label: '含逗号', value: 'A,B' },
        ],
      },
      {
        field: 'tags',
        label: '标签',
        type: 'MULTI_OPTION',
        operators: ['CONTAINS_ANY', 'CONTAINS_ALL'],
        options: [
          { label: 'A,B', value: 'A,B' },
          { label: 'C;D', value: 'C;D' },
          { label: '引号', value: 'say "hi"' },
        ],
      },
    ])
    const option = { field: 'level', operator: 'ONE_OF', value: '["New York","A,B"]' }
    expect(conditionSummary(conditionDesign(option).nodes[0].branches[0].groups, fields)).toBe(
      '级别 属于其中之一 New York,A,B',
    )
    const completeDesign = (condition) => {
      let design = conditionDesign(condition)
      design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
      return updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    }
    expect(designIssues(completeDesign(option), fields)).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])
    const multi = {
      field: 'tags',
      operator: 'CONTAINS_ALL',
      value: '["A,B","C;D","say \\"hi\\""]',
    }
    expect(designIssues(completeDesign(multi), fields)).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])
    // 旧逗号分隔设计仍然可用。
    expect(
      designIssues(
        completeDesign({ field: 'level', operator: 'ONE_OF', value: 'normal,vip' }),
        fields,
      ),
    ).toEqual([{ level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' }])

    const invalid = designIssues(
      conditionDesign({ field: 'level', operator: 'ONE_OF', value: '["","vip"]' }),
      fields,
    ).map((issue) => issue.message)
    expect(invalid).toContain('条件字段[级别]判断阈值无效')
    const empty = designIssues(
      conditionDesign({ field: 'level', operator: 'ONE_OF', value: '[]' }),
      fields,
    ).map((issue) => issue.message)
    expect(empty).toContain('条件分支[条件分支 1]缺少判断阈值')

    let reachDesign = addConditionNode(blankDesign()).design
    reachDesign = addApprovalToBranch(reachDesign, 'cond_1', 'cond_1_default').design
    reachDesign = addApprovalToBranch(reachDesign, 'cond_1', 'branch_1').design
    reachDesign = updateBranchCondition(reachDesign, 'cond_1', 'branch_1', 0, 0, {
      field: 'level',
      operator: 'ONE_OF',
      value: '["New York"]',
    })
    reachDesign = addDesignBranch(reachDesign, 'cond_1')
    reachDesign = updateBranchCondition(reachDesign, 'cond_1', 'branch_2', 0, 0, {
      field: 'level',
      operator: 'EQ',
      value: 'New York',
    })
    expect(
      designIssues(reachDesign, fields).some(
        (issue) => issue.branchId === 'branch_2' && issue.message.includes('已覆盖其全部取值'),
      ),
    ).toBe(true)
  })

  it('解析服务端目录中的选项列表与新增算子', () => {
    const fields = parseConditionFieldCatalog([
      {
        field: 'level',
        label: '级别',
        type: 'OPTION',
        operators: ['EQ', 'NE', 'ONE_OF'],
        options: [
          { label: '普通', value: 'normal' },
          { label: 'VIP', value: 'vip' },
        ],
      },
      {
        field: 'needDate',
        label: '需要日期',
        type: 'DATE',
        operators: ['BEFORE', 'AFTER', 'BETWEEN'],
        options: [],
      },
    ])
    expect(fields[0].operators).toEqual(['EQ', 'NE', 'ONE_OF'])
    expect(fields[0].options).toEqual([
      { label: '普通', value: 'normal' },
      { label: 'VIP', value: 'vip' },
    ])
    expect(fields[1].options).toBeUndefined()
    expect(fields[1].operators).toEqual(['BEFORE', 'AFTER', 'BETWEEN'])
  })
})

describe('嵌套分支与流程结构校验（#579）', () => {
  const fields = [
    {
      field: 'amount',
      label: '报销金额',
      type: 'AMOUNT',
      operators: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
    },
  ]

  function thresholdDesign(first, second) {
    let design = addApprovalNode(blankDesign()).design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addConditionNode(design).design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'ROLE', targetId: 821 })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: first,
    })
    design = addDesignBranch(design, 'cond_1')
    design = addApprovalToBranch(design, 'cond_1', 'branch_2').design
    design = updateDesignNodeApprover(design, 'node_3', { sourceType: 'ROLE', targetId: 822 })
    design = updateBranchCondition(design, 'cond_1', 'branch_2', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: second,
    })
    return design
  }

  it('blocks lower threshold first as unreachable and warns partial overlap after reordering', () => {
    const unreachable = designIssues(thresholdDesign('5000', '10000'), fields)
    expect(unreachable).toContainEqual({
      level: 'blocking',
      nodeId: 'cond_1',
      branchId: 'branch_2',
      message:
        '条件分支节点[条件分支 1]的分支[条件分支 2]永远不可达：更高优先级分支[条件分支 1]已覆盖其全部取值',
    })
    expect(unreachable.filter((issue) => issue.level === 'blocking')).toHaveLength(1)

    const reordered = designIssues(thresholdDesign('10000', '5000'), fields)
    expect(reordered.filter((issue) => issue.level === 'blocking')).toEqual([])
    expect(reordered).toContainEqual({
      level: 'warning',
      nodeId: 'cond_1',
      branchId: 'branch_2',
      message:
        '条件分支节点[条件分支 1]的分支[条件分支 2]与更高优先级分支[条件分支 1]存在部分重叠，重叠取值按更高优先级分支流转',
    })
  })

  it('blocks contradictory conditions within one branch and locates the branch', () => {
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    design = addBranchCondition(design, 'cond_1', 'branch_1', 0)
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 1, {
      field: 'amount',
      operator: 'LT',
      value: '4000',
    })
    const issues = designIssues(design, fields)
    expect(issues).toContainEqual({
      level: 'blocking',
      nodeId: 'cond_1',
      branchId: 'branch_1',
      message:
        '条件分支节点[条件分支 1]的分支[条件分支 1]永远不可达：分支内条件相互矛盾，没有任何取值可以满足',
    })
  })

  it('blocks approval-free path and locates the branch, clearing once an approval is added', () => {
    let design = addConditionNode(blankDesign()).design
    design = renameDesignNode(design, 'cond_1', '金额分流')
    design = updateBranchCondition(design, 'cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    expect(designIssues(design, fields)).toContainEqual({
      level: 'blocking',
      nodeId: 'cond_1',
      branchId: 'cond_1_default',
      message: '存在从发起到结束没有审批节点的路径：条件分支节点[金额分流]的分支[默认分支]',
    })

    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'DEPT_LEADER' })
    expect(
      designIssues(design, fields).filter(
        (issue) =>
          issue.level === 'blocking' &&
          issue.message.startsWith('存在从发起到结束没有审批节点的路径'),
      ),
    ).toEqual([])
  })

  it('nests condition branches up to three levels and rejects the fourth insertion', () => {
    let design = addConditionNode(blankDesign()).design
    const second = addConditionToBranch(design, 'cond_1', 'branch_1')
    expect(second?.node).toMatchObject({ id: 'cond_2', type: 'CONDITION' })
    design = second.design
    const third = addConditionToBranch(design, 'cond_2', 'cond_2_default')
    expect(third?.node.id).toBe('cond_3')
    design = third.design

    expect(conditionNodeDepth(design, 'cond_1')).toBe(1)
    expect(conditionNodeDepth(design, 'cond_2')).toBe(2)
    expect(conditionNodeDepth(design, 'cond_3')).toBe(3)
    expect(addConditionToBranch(design, 'cond_3', 'branch_1')).toBeNull()
    design = addApprovalToBranch(design, 'cond_3', 'branch_1').design
    expect(addConditionNode(design, 'node_1')).toBeNull()

    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    const text = serializeDesignDefinition(design)
    expect(parseDesignDefinitionText(text)).toEqual(design)
    const restored = parseDesignDefinitionText(text)
    expect(restored.nodes[0].branches[0].nodes[0]).toMatchObject({
      id: 'cond_2',
      type: 'CONDITION',
    })
  })

  it('rejects free wiring, cycles and cross-branch references during parsing', () => {
    const damaged = '流程设计内容损坏或不兼容，请重试读取或返回'
    expect(() =>
      parseDesignDefinition({
        version: 1,
        nodes: [
          { id: 'node_1', type: 'APPROVAL', name: '审批', approver: { sourceType: 'DEPT_LEADER' } },
        ],
        edges: [{ from: 'node_1', to: 'node_1' }],
      }),
    ).toThrow(damaged)
    expect(() =>
      parseDesignDefinition({
        version: 1,
        nodes: [
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: '审批',
            approver: { sourceType: 'DEPT_LEADER' },
            nextNodeId: 'node_1',
          },
        ],
      }),
    ).toThrow(damaged)
    expect(() =>
      parseDesignDefinitionText(
        '{"version":1,"nodes":[{"id":"cond_1","type":"CONDITION","name":"分流","branches":[{"id":"b1","name":"一","groups":[{"conditions":[{"field":"amount","operator":"GT","value":"1"}]}],"nodes":[{"id":"node_1","type":"APPROVAL","name":"甲","approver":{"sourceType":"DEPT_LEADER"}}]},{"id":"b2","name":"二","groups":[{"conditions":[{"field":"amount","operator":"LT","value":"1"}]}],"nodes":[{"id":"node_1","type":"APPROVAL","name":"乙","approver":{"sourceType":"DEPT_LEADER"}}]}],"defaultBranch":{"id":"cond_1_default","name":"默认分支","nodes":[]}}]}',
      ),
    ).toThrow(damaged)
  })
})

describe('多级审批与画布编辑（#573）', () => {
  const nestedDesign = () => {
    let { design } = addApprovalNode(blankDesign())
    design = renameDesignNode(design, 'node_1', '一审')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'DEPT_LEADER' })
    design = addConditionNode(design).design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = renameDesignNode(design, 'node_2', '财务审批')
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'ROLE', targetId: 7 })
    design = addConditionToBranch(design, 'cond_1', 'branch_1').design
    design = addApprovalToBranch(design, 'cond_2', 'cond_2_default').design
    design = renameDesignNode(design, 'node_3', '深审')
    design = updateDesignNodeApprover(design, 'node_3', { sourceType: 'USER', targetId: 5 })
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design
    design = renameDesignNode(design, 'node_4', '默认审批')
    design = updateDesignNodeApprover(design, 'node_4', { sourceType: 'POST', targetId: 5 })
    return design
  }

  it('copies an approval node right after itself with a new unique id and deep-copied properties', () => {
    let { design } = addApprovalNode(blankDesign())
    design = renameDesignNode(design, 'node_1', '部门审批')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'ROLE', targetId: 7 })
    design = updateDesignNodeSelfApproval(design, 'node_1', { mode: 'TRANSFER', transferUser: 3 })
    const copied = copyDesignNode(design, 'node_1')
    expect(copied).not.toBeNull()
    expect(copied.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])
    expect(copied.node).toMatchObject({
      id: 'node_2',
      type: 'APPROVAL',
      name: '部门审批 副本',
      approver: { sourceType: 'ROLE', targetId: 7 },
      selfApproval: { mode: 'TRANSFER', transferUser: 3 },
    })
    // 复制是深拷贝：修改副本不污染原节点。
    copied.design.nodes[1].approver.targetId = 99
    expect(copied.design.nodes[0].approver.targetId).toBe(7)
    // 再复制一次仍得到不重复的新 id，并紧跟被复制节点之后。
    const second = copyDesignNode(copied.design, 'node_1')
    expect(second.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_3', 'node_2'])
    expect(parseDesignDefinitionText(serializeDesignDefinition(second.design))).toEqual(
      second.design,
    )
  })

  it('copies a condition subtree with new unique node, branch and default-branch ids', () => {
    const design = nestedDesign()
    const copied = copyDesignNode(design, 'cond_1')
    expect(copied).not.toBeNull()
    expect(copied.design.nodes.map((node) => node.id)).toEqual(['node_1', 'cond_1', 'cond_3'])
    const copy = copied.design.nodes[2]
    expect(copy).toMatchObject({ id: 'cond_3', type: 'CONDITION', name: '条件分支 1 副本' })
    expect(copy.branches[0].id).toBe('branch_1')
    expect(copy.defaultBranch.id).toBe('cond_3_default')
    // 复制出的子树内部节点 id 全局唯一，且不与原设计重复。
    const originalIds = ['node_1', 'cond_1', 'node_2', 'cond_2', 'node_3', 'node_4']
    const copiedIds = []
    const walk = (nodes) => {
      for (const node of nodes) {
        copiedIds.push(node.id)
        if (node.type === 'CONDITION') {
          for (const branch of node.branches) walk(branch.nodes)
          if (node.defaultBranch) walk(node.defaultBranch.nodes)
        }
      }
    }
    walk(copied.design.nodes)
    expect(new Set(copied.design.nodes.map((node) => node.id)).size).toBe(3)
    expect(copiedIds.filter((id) => originalIds.includes(id))).toEqual(originalIds)
    expect(copiedIds).toHaveLength(originalIds.length + 5)
    expect(new Set(copiedIds).size).toBe(copiedIds.length)
    // 分支内的子节点被新 id 替换，结构与审批人保持不变。
    expect(copy.branches[0].nodes[0]).toMatchObject({
      type: 'APPROVAL',
      name: '财务审批 副本',
      approver: { sourceType: 'ROLE', targetId: 7 },
    })
    expect(copy.branches[0].nodes[0].id).not.toBe('node_2')
    expect(copy.defaultBranch.nodes[0].name).toBe('默认审批 副本')
    expect(parseDesignDefinitionText(serializeDesignDefinition(copied.design))).toEqual(
      copied.design,
    )
  })

  it('copies a node nested inside a branch right after its sibling in that branch', () => {
    let design = addConditionNode(blankDesign()).design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    const copied = copyDesignNode(design, 'node_1')
    expect(copied).not.toBeNull()
    const branchNodes = copied.design.nodes[0].branches[0].nodes
    expect(branchNodes.map((node) => node.id)).toEqual(['node_1', 'node_3', 'node_2'])
    expect(copied.design.nodes).toHaveLength(1)
    expect(copyDesignNode(design, 'missing')).toBeNull()
  })

  it('reports the affected node count before deleting a condition structure or branch', () => {
    const design = nestedDesign()
    expect(designNodeImpact(design, 'cond_1')).toEqual({
      nodeCount: 5,
      approvalCount: 3,
      conditionCount: 2,
      branchCount: 4,
      childNodeCount: 4,
    })
    expect(designNodeImpact(design, 'node_1')).toEqual({
      nodeCount: 1,
      approvalCount: 1,
      conditionCount: 0,
      branchCount: 0,
      childNodeCount: 0,
    })
    expect(designNodeImpact(design, 'missing')).toEqual({
      nodeCount: 0,
      approvalCount: 0,
      conditionCount: 0,
      branchCount: 0,
      childNodeCount: 0,
    })
    expect(designBranchImpact(design, 'cond_1', 'branch_1')).toEqual({
      nodeCount: 3,
      approvalCount: 2,
      conditionCount: 1,
      branchCount: 2,
      childNodeCount: 3,
    })
    expect(designBranchImpact(design, 'cond_1', 'cond_1_default')).toEqual({
      nodeCount: 1,
      approvalCount: 1,
      conditionCount: 0,
      branchCount: 0,
      childNodeCount: 1,
    })
    expect(designBranchImpact(design, 'cond_1', 'missing').nodeCount).toBe(0)
  })

  it('removes a node subtree or a nested branch node', () => {
    const design = nestedDesign()
    const withoutCondition = removeDesignNode(design, 'cond_1')
    expect(withoutCondition.nodes.map((node) => node.id)).toEqual(['node_1'])
    const withoutNestedApproval = removeDesignNode(design, 'node_2')
    expect(withoutNestedApproval.nodes[1].branches[0].nodes).toEqual([
      expect.objectContaining({ id: 'cond_2' }),
    ])
    expect(removeDesignNode(design, 'missing')).toBe(design)
  })

  it('moves nodes up and down within their sibling list at top level and inside branches', () => {
    let design = blankDesign()
    design = addApprovalNode(design).design
    design = addApprovalNode(design).design
    design = addApprovalNode(design).design
    design = renameDesignNode(design, 'node_1', 'A')
    design = renameDesignNode(design, 'node_2', 'B')
    design = renameDesignNode(design, 'node_3', 'C')

    expect(canMoveDesignNode(design, 'node_1', -1)).toBe(false)
    expect(canMoveDesignNode(design, 'node_1', 1)).toBe(true)
    expect(canMoveDesignNode(design, 'node_3', 1)).toBe(false)
    expect(canMoveDesignNode(design, 'missing', 1)).toBe(false)
    expect(moveDesignNode(design, 'node_1', -1)).toBe(design)
    expect(moveDesignNode(design, 'node_3', 1)).toBe(design)

    // A → B → C 下移 C 两次得到 C → A → B。
    design = moveDesignNode(design, 'node_3', -1)
    expect(design.nodes.map((node) => node.name)).toEqual(['A', 'C', 'B'])
    design = moveDesignNode(design, 'node_3', -1)
    expect(design.nodes.map((node) => node.name)).toEqual(['C', 'A', 'B'])
    design = moveDesignNode(design, 'node_1', 1)
    expect(design.nodes.map((node) => node.name)).toEqual(['C', 'B', 'A'])

    // 分支内节点顺序调整与汇合：只在该分支内移动，不影响其他分支或顶层。
    let branched = addConditionNode(blankDesign()).design
    branched = addApprovalToBranch(branched, 'cond_1', 'branch_1').design
    branched = addApprovalToBranch(branched, 'cond_1', 'branch_1').design
    branched = addApprovalToBranch(branched, 'cond_1', 'cond_1_default').design
    branched = renameDesignNode(branched, 'node_1', '分支甲')
    branched = renameDesignNode(branched, 'node_2', '分支乙')
    branched = renameDesignNode(branched, 'node_3', '默认')
    expect(canMoveDesignNode(branched, 'node_1', -1)).toBe(false)
    expect(canMoveDesignNode(branched, 'node_2', 1)).toBe(false)
    expect(canMoveDesignNode(branched, 'node_3', 1)).toBe(false)
    branched = moveDesignNode(branched, 'node_2', -1)
    expect(branched.nodes[0].branches[0].nodes.map((node) => node.name)).toEqual([
      '分支乙',
      '分支甲',
    ])
    expect(branched.nodes[0].defaultBranch.nodes.map((node) => node.name)).toEqual(['默认'])
    const saved = JSON.parse(serializeDesignDefinition(branched))
    expect(saved.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual(['node_2', 'node_1'])
  })
})

describe('设计组件共享投影（review #587）', () => {
  it('renders approver labels consistently for canvas, properties and nested branches', () => {
    const options = {
      roles: [{ id: 7, name: '审批主管' }],
      posts: [{ id: 8, name: '财务岗' }],
      users: [{ id: 3, name: '张三' }],
    }
    expect(designApproverLabel({ approver: { sourceType: '', targetId: '' } }, options)).toBe(
      '未配置审批人',
    )
    expect(
      designApproverLabel({ approver: { sourceType: 'DEPT_LEADER', targetId: '' } }, options),
    ).toBe('部门负责人')
    expect(designApproverLabel({ approver: { sourceType: 'ROLE', targetId: 7 } }, options)).toBe(
      '角色：审批主管',
    )
    expect(designApproverLabel({ approver: { sourceType: 'POST', targetId: '' } }, options)).toBe(
      '岗位：未选择目标',
    )
    expect(designApproverLabel({ approver: { sourceType: 'USER', targetId: 99 } }, options)).toBe(
      '指定人员：99',
    )
  })

  it('filters operator options from the shared type/field definition', () => {
    const amount = {
      field: 'amount',
      label: '金额',
      type: 'AMOUNT',
      operators: ['GT', 'BETWEEN'],
    }
    expect(conditionOperatorOptions(amount).map((option) => option.value)).toEqual([
      'GT',
      'BETWEEN',
    ])
    expect(conditionOperatorOptions(undefined).length).toBeGreaterThan(2)
  })
})

describe('分支优先级拖动（review #587）', () => {
  it('reorders branches to a target index and keeps default branch fixed at the end', () => {
    let design = addConditionNode(blankDesign()).design
    design = addDesignBranch(design, 'cond_1')
    design = addDesignBranch(design, 'cond_1')
    expect(design.nodes[0].branches.map((branch) => branch.id)).toEqual([
      'branch_1',
      'branch_2',
      'branch_3',
    ])
    expect(design.nodes[0].defaultBranch.id).toBe('cond_1_default')

    const movedToEnd = reorderDesignBranch(design, 'cond_1', 'branch_1', 2)
    expect(movedToEnd.nodes[0].branches.map((branch) => branch.id)).toEqual([
      'branch_2',
      'branch_3',
      'branch_1',
    ])
    const movedToStart = reorderDesignBranch(movedToEnd, 'cond_1', 'branch_1', 0)
    expect(movedToStart.nodes[0].branches.map((branch) => branch.id)).toEqual([
      'branch_1',
      'branch_2',
      'branch_3',
    ])
    // 默认分支固定末尾：拖动它不改变任何顺序，且默认分支仍在末尾。
    expect(reorderDesignBranch(design, 'cond_1', 'cond_1_default', 0)).toEqual(design)
    // 越界目标夹取到两端；无效下标/未知分支保持原 design。
    expect(
      reorderDesignBranch(design, 'cond_1', 'branch_1', 99).nodes[0].branches.map((b) => b.id),
    ).toEqual(['branch_2', 'branch_3', 'branch_1'])
    expect(
      reorderDesignBranch(design, 'cond_1', 'branch_1', -5).nodes[0].branches.map((b) => b.id),
    ).toEqual(['branch_1', 'branch_2', 'branch_3'])
    expect(reorderDesignBranch(design, 'cond_1', 'missing', 0)).toEqual(design)
    expect(reorderDesignBranch(design, 'cond_1', 'branch_1', 1.5)).toEqual(design)
  })
})

describe('并行启动与全路径汇合（#600）', () => {
  function parallelDesign() {
    let design = addParallelNode(blankDesign()).design
    design = addApprovalToPath(design, 'par_1', 'path_1').design
    design = addApprovalToPath(design, 'par_1', 'path_2').design
    return design
  }

  it('creates a top-level parallel node with two paths and adds approvals/conditions inside paths', () => {
    let design = addParallelNode(blankDesign()).design
    expect(design.nodes).toHaveLength(1)
    expect(design.nodes[0]).toMatchObject({
      id: 'par_1',
      type: 'PARALLEL',
      name: '并行节点 1',
      paths: [
        { id: 'path_1', name: '路径 1', nodes: [] },
        { id: 'path_2', name: '路径 2', nodes: [] },
      ],
    })
    expect(isParallelNode(design.nodes[0])).toBe(true)

    const firstApproval = addApprovalToPath(design, 'par_1', 'path_1')
    expect(firstApproval.node).toMatchObject({ id: 'node_1', type: 'APPROVAL' })
    design = firstApproval.design
    const condition = addConditionToPath(design, 'par_1', 'path_1')
    expect(condition.node).toMatchObject({ id: 'cond_1', type: 'CONDITION' })
    design = condition.design
    const nested = addConditionToBranch(design, 'cond_1', 'branch_1')
    expect(nested.node.id).toBe('cond_2')
    design = nested.design
    const deep = addConditionToBranch(design, 'cond_2', 'branch_1')
    expect(deep.node.id).toBe('cond_3')
    design = deep.design
    expect(addConditionToBranch(design, 'cond_3', 'branch_1')).toBeNull()

    design = addParallelPath(design, 'par_1')
    expect(design.nodes[0].paths.map((path) => path.id)).toEqual(['path_1', 'path_2', 'path_3'])
    design = renameParallelPath(design, 'par_1', 'path_2', '行政路径')
    expect(design.nodes[0].paths[1].name).toBe('行政路径')
    design = removeParallelPath(design, 'par_1', 'path_3')
    expect(design.nodes[0].paths).toHaveLength(2)

    const text = serializeDesignDefinition(design)
    expect(parseDesignDefinitionText(text)).toEqual(design)
  })

  it('rejects nested parallel nodes on parse and round-trips valid parallel structures', () => {
    const design = parallelDesign()
    expect(parseDesignDefinition(JSON.parse(serializeDesignDefinition(design)))).toEqual(design)

    for (const broken of [
      JSON.stringify({
        version: 1,
        nodes: [
          {
            id: 'cond_1',
            type: 'CONDITION',
            name: '条件',
            branches: [
              {
                id: 'branch_1',
                name: '分支',
                groups: [],
                nodes: [{ id: 'par_1', type: 'PARALLEL', name: '嵌套并行', paths: [] }],
              },
            ],
            defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
          },
        ],
      }),
      JSON.stringify({
        version: 1,
        nodes: [
          {
            id: 'par_1',
            type: 'PARALLEL',
            name: '外层并行',
            paths: [
              {
                id: 'path_1',
                name: '甲',
                nodes: [{ id: 'par_2', type: 'PARALLEL', name: '内层并行', paths: [] }],
              },
            ],
          },
        ],
      }),
    ]) {
      expect(() => parseDesignDefinitionText(broken), broken).toThrow(
        '流程设计内容损坏或不兼容，请重试读取或返回',
      )
    }
  })

  it('reports blocking issues, summary, impact and supports copy/move/remove inside paths', () => {
    let design = parallelDesign()
    design = renameDesignNode(design, 'node_1', '财务审批')
    design = renameDesignNode(design, 'node_2', '行政审批')
    design = updateDesignNodeApprover(design, 'node_1', { sourceType: 'USER', targetId: 3 })
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'ROLE', targetId: 823 })
    expect(designSummary(design)).toEqual({ nodeCount: 2, branchCount: 0, longestPath: 1 })
    expect(designIssues(design).filter((issue) => issue.level === 'blocking')).toEqual([])

    const emptyPath = addParallelNode(blankDesign()).design
    expect(designIssues(emptyPath).map((issue) => issue.message)).toContain(
      '并行节点[并行节点 1]的路径[路径 1]缺少审批节点',
    )
    const singlePath = removeParallelPath(emptyPath, 'par_1', 'path_2')
    expect(designIssues(singlePath).map((issue) => issue.message)).toContain(
      '并行节点[并行节点 1]至少需要两条路径',
    )

    const impact = designNodeImpact(design, 'par_1')
    expect(impact).toEqual({
      nodeCount: 3,
      approvalCount: 2,
      conditionCount: 0,
      branchCount: 0,
      childNodeCount: 2,
    })

    const copied = copyDesignNode(design, 'par_1')
    expect(copied.node.id).toBe('par_2')
    expect(copied.design.nodes.map((node) => node.id)).toEqual(['par_1', 'par_2'])
    const copiedIds = allDesignNodes(copied.design).map((node) => node.id)
    expect(new Set(copiedIds).size).toBe(copiedIds.length)

    const withSecond = addApprovalToPath(design, 'par_1', 'path_1').design
    expect(canMoveDesignNode(withSecond, 'node_1', 1)).toBe(true)
    const moved = moveDesignNode(withSecond, 'node_1', 1)
    expect(moved.nodes[0].paths[0].nodes.map((node) => node.id)).toEqual(['node_3', 'node_1'])
    const removed = removeDesignNode(design, 'node_2')
    expect(removed.nodes[0].paths[1].nodes).toEqual([])
  })
})

describe('并行无审批路径探针与服务端同口径（review 5107757318）', () => {
  const approvalFreeIssues = (design) =>
    designIssues(design).filter((issue) =>
      issue.message.startsWith('存在从发起到结束没有审批节点的路径'),
    )

  it('并行路径合取：仅一条路径含审批即不误报无审批路径（即使另一路径默认分支为空）', () => {
    let design = addParallelNode(blankDesign()).design
    design = addApprovalToPath(design, 'par_1', 'path_2').design
    design = addConditionToPath(design, 'par_1', 'path_1').design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    expect(approvalFreeIssues(design)).toEqual([])
  })

  it('并行后有公共尾段审批时直接短路，不报告无审批路径', () => {
    let design = addParallelNode(blankDesign()).design
    design = addApprovalNode(design).design
    expect(approvalFreeIssues(design)).toEqual([])
  })

  it('全部并行路径都可无审批且尾段无审批时仍阻断，定位首条无审批路径内分支', () => {
    let design = addParallelNode(blankDesign()).design
    design = addConditionToPath(design, 'par_1', 'path_1').design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    design = addConditionToPath(design, 'par_1', 'path_2').design
    design = addApprovalToBranch(design, 'cond_2', 'branch_1').design
    expect(approvalFreeIssues(design)).toEqual([
      {
        level: 'blocking',
        nodeId: 'cond_1',
        branchId: 'cond_1_default',
        message: '存在从发起到结束没有审批节点的路径：条件分支节点[条件分支 1]的分支[默认分支]',
      },
    ])
  })

  it('全部并行路径都无审批且无尾段审批时定位首条并行路径', () => {
    let design = addParallelNode(blankDesign()).design
    design = addConditionToPath(design, 'par_1', 'path_2').design
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design
    expect(approvalFreeIssues(design)).toEqual([
      {
        level: 'blocking',
        nodeId: 'par_1',
        branchId: 'path_1',
        message: '存在从发起到结束没有审批节点的路径：并行节点[并行节点 1]的路径[路径 1]',
      },
    ])
  })
})

describe('跨分支移动、同层批量操作与预览（#608）', () => {
  function buildDesign() {
    let design = blankDesign()
    design = addApprovalNode(design).design // node_1
    design = addApprovalNode(design).design // node_2
    design = addApprovalNode(design).design // node_3
    design = addConditionNode(design).design // cond_1
    design = addDesignBranch(design, 'cond_1')
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design // node_4
    design = addApprovalToBranch(design, 'cond_1', 'branch_1').design // node_5
    design = addApprovalToBranch(design, 'cond_1', 'branch_2').design // node_6
    design = addApprovalToBranch(design, 'cond_1', 'cond_1_default').design // node_7
    design = renameDesignNode(design, 'node_1', 'A')
    design = renameDesignNode(design, 'node_2', 'B')
    design = renameDesignNode(design, 'node_3', 'C')
    design = renameDesignNode(design, 'cond_1', '金额分流')
    design = renameDesignNode(design, 'node_4', 'D')
    design = renameDesignNode(design, 'node_5', 'E')
    design = renameDesignNode(design, 'node_6', 'F')
    design = renameDesignNode(design, 'node_7', 'G')
    design = renameDesignBranch(design, 'cond_1', 'branch_1', '大额')
    design = renameDesignBranch(design, 'cond_1', 'branch_2', '小额')
    design = updateDesignNodeApprover(design, 'node_2', { sourceType: 'ROLE', targetId: 7 })
    design = updateDesignNodeBackupApprover(design, 'node_2', { sourceType: 'POST', targetId: 8 })
    design = updateDesignNodeSelfApproval(design, 'node_2', { mode: 'TRANSFER', transferUser: 3 })
    design = updateDesignNodeApprovalMode(design, 'node_2', 'COUNTERSIGN')
    design = updateDesignNodeApprover(design, 'node_4', { sourceType: 'USER', targetId: 5 })
    return design
  }

  function parallelDesign() {
    let design = addParallelNode(blankDesign()).design // par_1
    design = addApprovalToPath(design, 'par_1', 'path_1').design // node_1
    design = addApprovalToPath(design, 'par_1', 'path_2').design // node_2
    design = renameDesignNode(design, 'par_1', '部门并行')
    design = renameParallelPath(design, 'par_1', 'path_1', '财务路径')
    design = renameParallelPath(design, 'par_1', 'path_2', '行政路径')
    return design
  }

  it('识别同层连续节点选择并拒绝跨层、不连续、缺失或重复选择', () => {
    const design = buildDesign()
    const ordered = designNodeSelection(design, ['node_2', 'node_1'])
    expect(ordered.ok).toBe(true)
    expect(ordered.ids).toEqual(['node_1', 'node_2'])
    expect(ordered.nodes.map((node) => node.name)).toEqual(['A', 'B'])
    expect(ordered.startIndex).toBe(0)
    expect(ordered.target).toMatchObject({ id: 'root', kind: 'ROOT', depth: 0 })

    const nested = designNodeSelection(design, ['node_5', 'node_4'])
    expect(nested.ok).toBe(true)
    expect(nested.ids).toEqual(['node_4', 'node_5'])
    expect(nested.target).toMatchObject({
      id: 'branch:cond_1:branch_1',
      kind: 'BRANCH',
      depth: 1,
      label: '条件分支节点[金额分流] / 分支[大额]',
    })
    expect(nested.startIndex).toBe(0)

    expect(designNodeSelection(design, [])).toEqual({
      ok: false,
      reason: '请选择要操作的节点',
    })
    expect(designNodeSelection(design, ['node_1', 'node_3'])).toEqual({
      ok: false,
      reason: '只能选择同一层连续节点',
    })
    expect(designNodeSelection(design, ['node_1', 'node_4'])).toEqual({
      ok: false,
      reason: '只能选择同一层的节点',
    })
    expect(designNodeSelection(design, ['node_1', 'node_99'])).toEqual({
      ok: false,
      reason: '节点不存在或已被删除',
    })
    expect(designNodeSelection(design, ['node_1', 'node_1'])).toEqual({
      ok: false,
      reason: '节点选择不能重复',
    })
  })

  it('列出容器目标并定位节点所在层（顶层、分支、默认分支与并行路径）', () => {
    const design = buildDesign()
    expect(designNodeLocation(design, 'node_4')).toEqual({
      target: expect.objectContaining({
        id: 'branch:cond_1:branch_1',
        kind: 'BRANCH',
        label: '条件分支节点[金额分流] / 分支[大额]',
        depth: 1,
      }),
      index: 0,
      siblingIds: ['node_4', 'node_5'],
    })
    expect(designNodeLocation(design, 'node_7')).toMatchObject({
      target: {
        id: 'default:cond_1:cond_1_default',
        kind: 'DEFAULT_BRANCH',
        label: '条件分支节点[金额分流] / 默认分支',
        depth: 1,
      },
      index: 0,
      siblingIds: ['node_7'],
    })
    expect(designNodeLocation(design, 'missing')).toBeNull()
    expect(designContainerTargets(design).map((target) => target.id)).toEqual([
      'root',
      'branch:cond_1:branch_1',
      'branch:cond_1:branch_2',
      'default:cond_1:cond_1_default',
    ])

    const parallel = parallelDesign()
    expect(designNodeLocation(parallel, 'node_2')).toEqual({
      target: expect.objectContaining({
        id: 'path:par_1:path_2',
        kind: 'PATH',
        label: '并行节点[部门并行] / 路径[行政路径]',
        depth: 0,
      }),
      index: 0,
      siblingIds: ['node_2'],
    })
    expect(designContainerTargets(parallel).map((target) => target.id)).toEqual([
      'root',
      'path:par_1:path_1',
      'path:par_1:path_2',
    ])
  })

  it('跨分支移动前预览目标位置与移动后节点数量', () => {
    const design = buildDesign()
    const preview = previewDesignNodesMove(design, ['node_2', 'node_3'], 'branch:cond_1:branch_1')
    expect(preview).toEqual({
      valid: true,
      reason: '',
      targetId: 'branch:cond_1:branch_1',
      targetLabel: '条件分支节点[金额分流] / 分支[大额]',
      position: 3,
      nodeCount: 2,
      afterCount: 4,
      text: '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 3 位），移动后该层共 4 个节点',
    })

    const before = previewDesignNodesMove(
      design,
      ['node_2', 'node_3'],
      'branch:cond_1:branch_1',
      'node_4',
    )
    expect(before).toMatchObject({
      valid: true,
      position: 1,
      afterCount: 4,
      text: '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」第 1 位，移动后该层共 4 个节点',
    })

    expect(
      previewDesignNodesMove(design, ['node_1'], 'default:cond_1:cond_1_default'),
    ).toMatchObject({
      valid: true,
      position: 2,
      afterCount: 2,
      text: '移动 1 个节点到「条件分支节点[金额分流] / 默认分支」末尾（第 2 位），移动后该层共 2 个节点',
    })

    // 同层移动到末尾也可预览；已在末尾则为无变化。
    expect(previewDesignNodesMove(design, ['node_1'], 'root')).toMatchObject({
      valid: true,
      position: 4,
      afterCount: 4,
    })
    expect(previewDesignNodesMove(design, ['cond_1'], 'root')).toMatchObject({
      valid: false,
      reason: '目标位置与当前位置相同',
      text: '不能移动：目标位置与当前位置相同',
    })

    expect(designMoveTargets(design, ['node_1', 'node_2']).map((target) => target.id)).toEqual([
      'root',
      'branch:cond_1:branch_1',
      'branch:cond_1:branch_2',
      'default:cond_1:cond_1_default',
    ])
    const targets = designMoveTargets(design, ['cond_1'])
    expect(targets.find((target) => target.id === 'branch:cond_1:branch_1')).toMatchObject({
      valid: false,
      reason: '不能将节点移动到自身或子节点内，会形成循环',
    })
    expect(targets.find((target) => target.id === 'root')).toMatchObject({
      valid: false,
      reason: '目标位置与当前位置相同',
    })
  })

  it('跨分支移动保留节点配置与审批人规则且不改动原设计', () => {
    const design = buildDesign()
    const originalText = serializeDesignDefinition(design)
    const result = moveDesignNodes(design, ['node_2', 'node_3'], 'branch:cond_1:branch_1')
    expect(result.ok).toBe(true)
    expect(result.preview.valid).toBe(true)
    expect(result.design.nodes.map((node) => node.id)).toEqual(['node_1', 'cond_1'])
    const branch = result.design.nodes[1].branches[0]
    expect(branch.nodes.map((node) => node.id)).toEqual(['node_4', 'node_5', 'node_2', 'node_3'])
    expect(branch.nodes[2]).toEqual(design.nodes[1])
    expect(branch.nodes[2]).toMatchObject({
      id: 'node_2',
      name: 'B',
      approver: { sourceType: 'ROLE', targetId: 7 },
      backupApprover: { sourceType: 'POST', targetId: 8 },
      selfApproval: { mode: 'TRANSFER', transferUser: 3 },
      approvalMode: 'COUNTERSIGN',
    })
    // 原设计未被修改（非法或成功移动都不丢数据）。
    expect(serializeDesignDefinition(design)).toBe(originalText)
    expect(parseDesignDefinitionText(serializeDesignDefinition(result.design))).toEqual(
      result.design,
    )

    // 分支内节点移回顶层，并可按锚点插入指定位置。
    const back = moveDesignNodes(design, ['node_4'], 'root', 'node_1')
    expect(back.ok).toBe(true)
    expect(back.design.nodes.map((node) => node.id)).toEqual([
      'node_4',
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])
    expect(back.design.nodes[0]).toMatchObject({
      id: 'node_4',
      approver: { sourceType: 'USER', targetId: 5 },
    })
    expect(back.design.nodes[4].branches[0].nodes.map((node) => node.id)).toEqual(['node_5'])

    // 同层调整连续节点顺序。
    const reordered = moveDesignNodes(design, ['node_3'], 'root', 'node_1')
    expect(reordered.ok).toBe(true)
    expect(reordered.design.nodes.map((node) => node.id)).toEqual([
      'node_3',
      'node_1',
      'node_2',
      'cond_1',
    ])
  })

  it('阻止循环、非法嵌套与超过三层条件的移动，且失败不改动数据', () => {
    const design = buildDesign()
    const originalText = serializeDesignDefinition(design)

    const cycle = moveDesignNodes(design, ['cond_1'], 'branch:cond_1:branch_1')
    expect(cycle.ok).toBe(false)
    expect(cycle.reason).toBe('不能将节点移动到自身或子节点内，会形成循环')
    expect(cycle.preview.valid).toBe(false)
    expect(serializeDesignDefinition(design)).toBe(originalText)

    const nestedInDefault = moveDesignNodes(design, ['cond_1'], 'default:cond_1:cond_1_default')
    expect(nestedInDefault.ok).toBe(false)
    expect(nestedInDefault.reason).toBe('不能将节点移动到自身或子节点内，会形成循环')

    const missingTarget = moveDesignNodes(design, ['node_1'], 'branch:cond_1:missing')
    expect(missingTarget.ok).toBe(false)
    expect(missingTarget.reason).toBe('目标位置不存在或已被删除')
    expect(serializeDesignDefinition(design)).toBe(originalText)

    const intoSelf = moveDesignNodes(design, ['node_1', 'node_2'], 'root', 'node_2')
    expect(intoSelf.ok).toBe(false)
    expect(intoSelf.reason).toBe('不能将节点移动到选中节点自身的位置')

    // 并行节点不允许移入条件分支或并行路径（非法嵌套，破坏汇合）。
    const parallel = parallelDesign()
    const parallelText = serializeDesignDefinition(parallel)
    let withCondition = addConditionNode(parallel).design
    withCondition = addApprovalToBranch(withCondition, 'cond_1', 'branch_1').design
    const nestedParallel = moveDesignNodes(withCondition, ['par_1'], 'branch:cond_1:branch_1')
    expect(nestedParallel.ok).toBe(false)
    expect(nestedParallel.reason).toBe('并行节点只能位于流程顶层，不能移动到条件分支或并行路径内')
    expect(serializeDesignDefinition(withCondition)).not.toBe(serializeDesignDefinition(parallel))
    expect(moveDesignNodes(withCondition, ['par_1'], 'path:par_1:path_1').ok).toBe(false)
    expect(serializeDesignDefinition(parallel)).toBe(parallelText)

    // 条件嵌套三层限制：cond_2 子树相对深度 2，移入深度 2 的 cond_4 分支会变成四层。
    let deep = addConditionNode(blankDesign()).design // cond_1 第 1 层
    deep = addDesignBranch(deep, 'cond_1')
    deep = addConditionToBranch(deep, 'cond_1', 'branch_1').design // cond_2 第 2 层
    deep = addConditionToBranch(deep, 'cond_2', 'branch_1').design // cond_3 第 3 层
    deep = addConditionToBranch(deep, 'cond_1', 'branch_2').design // cond_4 第 2 层
    const deepText = serializeDesignDefinition(deep)
    const tooDeep = moveDesignNodes(deep, ['cond_2'], 'branch:cond_4:branch_1')
    expect(tooDeep.ok).toBe(false)
    expect(tooDeep.reason).toBe('条件分支最多嵌套三层，移动后将超过三层')
    expect(serializeDesignDefinition(deep)).toBe(deepText)

    // 审批节点移入第三层分支不增加条件深度，允许。
    deep = addApprovalNode(deep).design // node_1 顶层
    const intoThird = moveDesignNodes(deep, ['node_1'], 'branch:cond_3:branch_1')
    expect(intoThird.ok).toBe(true)
    expect(parseDesignDefinitionText(serializeDesignDefinition(intoThird.design))).toEqual(
      intoThird.design,
    )
  })

  it('批量复制同层连续节点并深拷贝配置与审批人规则', () => {
    const design = buildDesign()
    const originalText = serializeDesignDefinition(design)
    const copied = copyDesignNodes(design, ['node_1', 'node_2'])
    expect(copied.ok).toBe(true)
    expect(copied.nodes.map((node) => node.id)).toEqual(['node_8', 'node_9'])
    expect(copied.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_8',
      'node_9',
      'node_3',
      'cond_1',
    ])
    expect(copied.nodes[1]).toMatchObject({
      name: 'B 副本',
      approver: { sourceType: 'ROLE', targetId: 7 },
      backupApprover: { sourceType: 'POST', targetId: 8 },
      selfApproval: { mode: 'TRANSFER', transferUser: 3 },
      approvalMode: 'COUNTERSIGN',
    })
    // 深拷贝：修改副本配置不影响原节点。
    copied.nodes[1].approver.targetId = 99
    expect(design.nodes[1].approver.targetId).toBe(7)
    expect(serializeDesignDefinition(design)).toBe(originalText)
    expect(parseDesignDefinitionText(serializeDesignDefinition(copied.design))).toEqual(
      copied.design,
    )

    // 分支内连续复制，插在原连续块之后。
    const inBranch = copyDesignNodes(design, ['node_4', 'node_5'])
    expect(inBranch.ok).toBe(true)
    expect(inBranch.design.nodes[3].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_4',
      'node_5',
      'node_8',
      'node_9',
    ])
    expect(inBranch.nodes[0]).toMatchObject({
      approver: { sourceType: 'USER', targetId: 5 },
    })

    // 非连续、跨层或缺失选择被拒绝且不改动。
    const nonConsecutive = copyDesignNodes(design, ['node_1', 'node_3'])
    expect(nonConsecutive).toEqual({ ok: false, reason: '只能选择同一层连续节点' })
    const crossLayer = copyDesignNodes(design, ['node_1', 'node_4'])
    expect(crossLayer).toEqual({ ok: false, reason: '只能选择同一层的节点' })
    expect(serializeDesignDefinition(design)).toBe(originalText)
  })

  it('批量删除同层连续节点并计算合并影响数量', () => {
    const design = buildDesign()
    const removed = removeDesignNodes(design, ['node_1', 'node_2'])
    expect(removed.ok).toBe(true)
    expect(removed.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])
    expect(removed.design.nodes.map((node) => node.id)).toEqual(['node_3', 'cond_1'])
    expect(parseDesignDefinitionText(serializeDesignDefinition(removed.design))).toEqual(
      removed.design,
    )

    const branchRemoved = removeDesignNodes(design, ['node_4', 'node_5'])
    expect(branchRemoved.ok).toBe(true)
    expect(branchRemoved.design.nodes[3].branches[0].nodes).toEqual([])
    expect(branchRemoved.design.nodes[3].branches[1].nodes).toEqual([
      expect.objectContaining({ id: 'node_6' }),
    ])
    expect(branchRemoved.design.nodes[3].defaultBranch.nodes).toEqual([
      expect.objectContaining({ id: 'node_7' }),
    ])

    expect(designNodesImpact(design, ['node_3', 'cond_1'])).toEqual({
      nodeCount: 6,
      approvalCount: 5,
      conditionCount: 1,
      branchCount: 3,
      childNodeCount: 4,
    })
    expect(designNodesImpact(design, ['node_1', 'node_3'])).toBeNull()

    const invalid = removeDesignNodes(design, ['node_1', 'node_3'])
    expect(invalid).toEqual({ ok: false, reason: '只能选择同一层连续节点' })
    expect(design.nodes).toHaveLength(4)
  })
})
