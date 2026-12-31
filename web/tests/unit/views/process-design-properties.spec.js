import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProcessDesignProperties from '@/views/config/processTemplate/ProcessDesignProperties.vue'

const buttonStub = {
  name: 'ElButton',
  props: ['disabled', 'loading', 'type', 'size'],
  emits: ['click'],
  template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
}
const inputStub = {
  name: 'ElInput',
  props: ['modelValue', 'disabled'],
  emits: ['update:modelValue'],
  template:
    '<input :value="modelValue" :disabled="disabled" @input="$emit(\'update:modelValue\', $event.target.value)" />',
}
const selectStub = {
  name: 'ElSelect',
  props: ['modelValue', 'disabled', 'multiple'],
  emits: ['update:modelValue'],
  methods: {
    onChange(event) {
      const target = event.target
      const value = this.multiple
        ? Array.from(target.selectedOptions).map((option) => option.value)
        : target.value
      this.$emit('update:modelValue', value)
    },
  },
  template:
    '<select :multiple="multiple" :data-model="JSON.stringify(modelValue)" @change="onChange"><slot /></select>',
}
const optionStub = {
  name: 'ElOption',
  props: ['label', 'value'],
  template: '<option :value="value">{{ label }}</option>',
}

const conditionNode = (value) => ({
  id: 'cond_1',
  type: 'CONDITION',
  name: '选项分流',
  branches: [
    {
      id: 'branch_1',
      name: '纽约',
      groups: [{ conditions: [{ field: 'level', operator: 'ONE_OF', value }] }],
      nodes: [],
    },
  ],
  defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
  position: { x: 0, y: 0 },
})

const conditionFields = [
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
]

async function mountProperties(node, overrides = {}) {
  const design = { version: 1, nodes: [node] }
  const wrapper = mount(ProcessDesignProperties, {
    props: {
      node,
      design,
      editable: true,
      canMoveUp: false,
      canMoveDown: false,
      roles: [],
      posts: [],
      conditionFields,
      ...overrides,
    },
    global: {
      stubs: {
        'el-button': buttonStub,
        'el-input': inputStub,
        'el-select': selectStub,
        'el-option': optionStub,
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('ProcessDesignProperties 选项阈值无损编码', () => {
  it('回显 JSON 数组阈值并按 JSON 数组写回多选值', async () => {
    const wrapper = await mountProperties(conditionNode('["New York","A,B"]'))
    const multi = wrapper.find('select[multiple=""]')
    expect(multi.exists()).toBe(true)
    expect(JSON.parse(multi.attributes('data-model'))).toEqual(['New York', 'A,B'])

    for (const option of multi.findAll('option')) {
      option.element.selected = option.element.value === 'A,B'
    }
    await multi.trigger('change')
    const emitted = wrapper.emitted('updateCondition')
    expect(emitted).toBeTruthy()
    expect(emitted.at(-1).slice(-1)[0]).toEqual({ value: '["A,B"]' })
  })

  it('兼容旧逗号分隔阈值回显', async () => {
    const wrapper = await mountProperties(conditionNode('normal,vip'))
    const multi = wrapper.find('select[multiple=""]')
    expect(JSON.parse(multi.attributes('data-model'))).toEqual(['normal', 'vip'])
  })
})

describe('ProcessDesignProperties 节点审批方式', () => {
  const approvalNode = (approvalMode) => ({
    id: 'node_1',
    type: 'APPROVAL',
    name: '会签审批',
    approver: { sourceType: 'ROLE', targetId: 7 },
    selfApproval: { mode: 'DENY', transferUser: '' },
    ...(approvalMode ? { approvalMode } : {}),
    position: { x: 0, y: 0 },
  })

  it('默认回显或签并在选择会签时发出 approvalMode 事件', async () => {
    const wrapper = await mountProperties(approvalNode())
    const select = wrapper.find('#design-node-approval-mode')
    expect(select.exists()).toBe(true)
    expect(JSON.parse(select.attributes('data-model'))).toBe('OR')
    await select.setValue('COUNTERSIGN')
    expect(wrapper.emitted('approvalMode').at(-1)).toEqual(['node_1', 'COUNTERSIGN'])
  })

  it('会签节点回显会签并展示名单冻结与全员同意说明', async () => {
    const wrapper = await mountProperties(approvalNode('COUNTERSIGN'))
    expect(JSON.parse(wrapper.find('#design-node-approval-mode').attributes('data-model'))).toBe(
      'COUNTERSIGN',
    )
    expect(wrapper.text()).toContain('全部同意才继续')
  })
})

describe('ProcessDesignProperties 办理时限（#603）', () => {
  const approvalNode = (timeLimitHours) => ({
    id: 'node_1',
    type: 'APPROVAL',
    name: '部门审批',
    approver: { sourceType: 'USER', targetId: 3 },
    selfApproval: { mode: 'DENY', transferUser: '' },
    ...(timeLimitHours != null ? { timeLimitHours } : {}),
    position: { x: 0, y: 0 },
  })

  it('默认不限时，选择预设时限发出 timeLimit 事件并展示自然时长说明', async () => {
    const wrapper = await mountProperties(approvalNode())
    const select = wrapper.find('#design-node-time-limit')
    expect(select.exists()).toBe(true)
    expect(JSON.parse(select.attributes('data-model'))).toBe('')
    expect(wrapper.text()).toContain('按任务收到时间计算自然时长')
    expect(wrapper.text()).toContain('每 24 小时最多自动催办一次')

    await select.setValue('24')
    expect(wrapper.emitted('timeLimit').at(-1)).toEqual(['node_1', 24])
    await select.setValue('')
    expect(wrapper.emitted('timeLimit').at(-1)).toEqual(['node_1', null])
  })

  it('自定义时限显示小时输入并只在合法整数时发出事件', async () => {
    const wrapper = await mountProperties(approvalNode(36))
    const select = wrapper.find('#design-node-time-limit')
    expect(JSON.parse(select.attributes('data-model'))).toBe('custom')
    const custom = wrapper.find('#design-node-time-limit-custom')
    expect(custom.exists()).toBe(true)
    expect(custom.element.value).toBe('36')

    await custom.setValue('0')
    expect(wrapper.emitted('timeLimit')).toBeFalsy()
    await custom.setValue('99999')
    expect(wrapper.emitted('timeLimit')).toBeFalsy()
    await custom.setValue('6')
    expect(wrapper.emitted('timeLimit').at(-1)).toEqual(['node_1', 6])
  })

  it('从预设切换到自定义时只展开输入框回显当前小时，输入后才发出事件', async () => {
    const wrapper = await mountProperties(approvalNode(12))
    const select = wrapper.find('#design-node-time-limit')
    expect(JSON.parse(select.attributes('data-model'))).toBe('12')
    await select.setValue('custom')
    expect(wrapper.emitted('timeLimit')).toBeFalsy()
    expect(wrapper.find('#design-node-time-limit-custom').element.value).toBe('12')
    await wrapper.find('#design-node-time-limit-custom').setValue('6')
    expect(wrapper.emitted('timeLimit').at(-1)).toEqual(['node_1', 6])
  })

  it('从不限时切到自定义不静默落为 12 小时，父级回传新节点对象也不收起输入框', async () => {
    const wrapper = await mountProperties(approvalNode())
    const select = wrapper.find('#design-node-time-limit')
    await select.setValue('custom')
    expect(wrapper.emitted('timeLimit')).toBeFalsy()
    const custom = wrapper.find('#design-node-time-limit-custom')
    expect(custom.exists()).toBe(true)
    expect(custom.element.value).toBe('')

    // 输入预设值 12 后仍保持自定义模式，父级以新节点对象回传 12 小时不收起输入框。
    await custom.setValue('12')
    expect(wrapper.emitted('timeLimit').at(-1)).toEqual(['node_1', 12])
    await wrapper.setProps({ node: approvalNode(12) })
    expect(wrapper.find('#design-node-time-limit-custom').exists()).toBe(true)
    expect(JSON.parse(wrapper.find('#design-node-time-limit').attributes('data-model'))).toBe(
      'custom',
    )
    expect(wrapper.find('#design-node-time-limit-custom').element.value).toBe('12')

    // 切换到另一个节点时按该节点已存时限重新初始化模式。
    await wrapper.setProps({ node: { ...approvalNode(24), id: 'node_2' } })
    expect(wrapper.find('#design-node-time-limit-custom').exists()).toBe(false)
    expect(JSON.parse(wrapper.find('#design-node-time-limit').attributes('data-model'))).toBe('24')
  })
})

describe('ProcessDesignProperties 备用审批人（#601）', () => {
  const approvalNode = (backupApprover) => ({
    id: 'node_1',
    type: 'APPROVAL',
    name: '财务审批',
    approver: { sourceType: 'USER', targetId: 3 },
    ...(backupApprover ? { backupApprover } : {}),
    selfApproval: { mode: 'DENY', transferUser: '' },
    position: { x: 0, y: 0 },
  })

  it('默认不配置备用审批人，可选择来源并填写目标', async () => {
    const wrapper = await mountProperties(approvalNode())
    const select = wrapper.find('#design-node-backup-source')
    expect(select.exists()).toBe(true)
    expect(JSON.parse(select.attributes('data-model'))).toBe('')
    expect(wrapper.text()).toContain('仅组织缺员时启用')

    await select.setValue('ROLE')
    expect(wrapper.emitted('backupApprover').at(-1)).toEqual(['node_1', { sourceType: 'ROLE' }])
  })

  it('配置角色后展示备用角色选择并发出事件', async () => {
    const wrapper = await mountProperties(approvalNode({ sourceType: 'ROLE', targetId: 821 }), {
      roles: [
        { id: 821, name: '财务' },
        { id: 822, name: '行政' },
      ],
    })
    const roleSelect = wrapper.find('#design-node-backup-role')
    expect(roleSelect.exists()).toBe(true)
    expect(JSON.parse(roleSelect.attributes('data-model'))).toBe(821)
    await roleSelect.setValue(822)
    expect(wrapper.emitted('backupApprover').at(-1)).toEqual(['node_1', { targetId: '822' }])
  })
})

describe('ProcessDesignProperties 并行节点（#600）', () => {
  const parallelNode = () => ({
    id: 'par_1',
    type: 'PARALLEL',
    name: '部门并行',
    paths: [
      {
        id: 'path_1',
        name: '财务路径',
        nodes: [
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: '财务审批',
            approver: { sourceType: 'USER', targetId: 3 },
            selfApproval: { mode: 'DENY', transferUser: '' },
            position: { x: 0, y: 0 },
          },
        ],
      },
      { id: 'path_2', name: '行政路径', nodes: [] },
    ],
    position: { x: 0, y: 80 },
  })

  it('回显并行节点与路径并可改名、增删路径', async () => {
    const wrapper = await mountProperties(parallelNode())
    expect(wrapper.text()).toContain('不支持并行嵌套')
    expect(wrapper.find('#design-parallel-name').element.value).toBe('部门并行')
    await wrapper.find('#design-parallel-name').setValue('新并行')
    expect(wrapper.emitted('rename').at(-1)).toEqual(['par_1', '新并行'])

    const pathInputs = wrapper.findAll('.parallel-path-editor input')
    expect(pathInputs).toHaveLength(2)
    await pathInputs[0].setValue('财务路径二')
    expect(wrapper.emitted('renamePath').at(-1)).toEqual(['par_1', 'path_1', '财务路径二'])

    await wrapper.find('button[aria-label="删除路径财务路径"]').trigger('click')
    expect(wrapper.emitted('removePath').at(-1)).toEqual(['par_1', 'path_1'])
    await wrapper.find('button[aria-label="为并行节点[部门并行]添加路径"]').trigger('click')
    expect(wrapper.emitted('addPath').at(-1)).toEqual(['par_1'])
    expect(wrapper.text()).toContain('路径内节点 1 个')
  })
})
