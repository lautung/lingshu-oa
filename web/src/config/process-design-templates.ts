import {
  blankDesign,
  cloneDesign,
  type ApprovalNode,
  type DesignDefinition,
} from './process-design'

/** 内置流程范例标识（#584）：空白 + 四个常见审批结构。 */
export type DesignExampleKey = 'blank' | 'single' | 'multi' | 'amount' | 'department'

export interface DesignExampleOption {
  key: DesignExampleKey
  name: string
  description: string
}

/**
 * 范例只复制流程结构（节点、顺序、分支与默认分支、阈值占位），不绑定具体组织人员、
 * 角色、岗位或条件字段；管理员创建后需自行绑定，未绑定项由发布检查阻断。
 */
export const DESIGN_EXAMPLE_OPTIONS: readonly DesignExampleOption[] = [
  {
    key: 'blank',
    name: '空白',
    description: '从空白画布开始编排审批节点与条件分支',
  },
  {
    key: 'single',
    name: '单级审批',
    description: '1 个审批节点，审批人待绑定',
  },
  {
    key: 'multi',
    name: '多级审批',
    description: '部门负责人 → 分管领导 → 总经理，审批人待绑定',
  },
  {
    key: 'amount',
    name: '金额分级审批',
    description: '金额超过 5000 元增加财务审批，默认分支仅部门负责人；条件字段待绑定',
  },
  {
    key: 'department',
    name: '部门分流审批',
    description: '按部门属于指定部门分流到不同审批节点，含默认分支；条件字段待绑定',
  },
]

function unboundApproval(
  id: string,
  name: string,
  position: { x: number; y: number },
): ApprovalNode {
  return {
    id,
    type: 'APPROVAL',
    name,
    approver: { sourceType: '', targetId: '' },
    selfApproval: { mode: 'DENY', transferUser: '' },
    position,
  }
}

const EXAMPLE_DESIGNS: Record<Exclude<DesignExampleKey, 'blank'>, DesignDefinition> = {
  single: {
    version: 1,
    nodes: [unboundApproval('node_1', '负责人审批', { x: 0, y: 0 })],
  },
  multi: {
    version: 1,
    nodes: [
      unboundApproval('node_1', '部门负责人审批', { x: 0, y: 0 }),
      unboundApproval('node_2', '分管领导审批', { x: 180, y: 0 }),
      unboundApproval('node_3', '总经理审批', { x: 360, y: 0 }),
    ],
  },
  amount: {
    version: 1,
    nodes: [
      unboundApproval('node_1', '部门负责人审批', { x: 0, y: 0 }),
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
            nodes: [unboundApproval('node_2', '财务负责人审批', { x: 0, y: 0 })],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 180, y: 80 },
      },
    ],
  },
  department: {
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
            nodes: [unboundApproval('node_1', '指定部门负责人审批', { x: 0, y: 0 })],
          },
        ],
        defaultBranch: {
          id: 'cond_1_default',
          name: '默认分支',
          nodes: [unboundApproval('node_2', '其他部门负责人审批', { x: 0, y: 0 })],
        },
        position: { x: 0, y: 80 },
      },
    ],
  },
}

export function designExampleOption(key: DesignExampleKey): DesignExampleOption | null {
  return DESIGN_EXAMPLE_OPTIONS.find((option) => option.key === key) ?? null
}

/**
 * 构建范例设计：每次返回独立深拷贝，修改一个设计不会影响其他设计或范例本身。
 * 空白范例同样返回新的空设计对象。
 */
export function buildDesignExample(key: DesignExampleKey): DesignDefinition {
  if (key === 'blank') return blankDesign()
  return cloneDesign(EXAMPLE_DESIGNS[key])
}
