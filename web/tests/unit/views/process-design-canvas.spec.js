import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ProcessDesignCanvas from '@/views/config/processTemplate/ProcessDesignCanvas.vue'

const buttonStub = {
  name: 'ElButton',
  props: ['disabled', 'loading', 'type', 'size', 'circle'],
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
  props: ['modelValue', 'disabled'],
  emits: ['update:modelValue'],
  template: '<select :disabled="disabled"><slot /></select>',
}
const optionStub = {
  name: 'ElOption',
  props: ['label', 'value'],
  template: '<option>{{ label }}</option>',
}
const drawerStub = {
  name: 'ElDrawer',
  props: ['modelValue', 'title', 'direction', 'size'],
  emits: ['update:modelValue'],
  template:
    '<div v-if="modelValue" class="el-drawer-stub" role="dialog" :aria-label="title"><h2>{{ title }}</h2><slot /></div>',
}

const approvalNode = (id, name) => ({
  id,
  type: 'APPROVAL',
  name,
  approver: { sourceType: 'DEPT_LEADER', targetId: '' },
  selfApproval: { mode: 'DENY', transferUser: '' },
  position: { x: 0, y: 0 },
})
const conditionNode = () => ({
  id: 'cond_1',
  type: 'CONDITION',
  name: '金额分流',
  branches: [
    {
      id: 'branch_1',
      name: '大额',
      groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
      nodes: [approvalNode('node_2', '财务审批')],
    },
  ],
  defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
  position: { x: 0, y: 80 },
})

async function mountCanvas(props = {}) {
  const wrapper = mount(ProcessDesignCanvas, {
    props: {
      design: { version: 1, nodes: [approvalNode('node_1', '部门审批')] },
      selectedNodeId: '',
      editable: true,
      roles: [{ id: 7, name: '审批主管' }],
      posts: [],
      users: [{ id: 3, name: '张三' }],
      conditionFields: [{ field: 'amount', label: '报销金额', type: 'AMOUNT', operators: ['GT'] }],
      ...props,
    },
    global: {
      stubs: {
        'el-button': buttonStub,
        'el-input': inputStub,
        'el-select': selectStub,
        'el-option': optionStub,
        'el-drawer': drawerStub,
      },
    },
  })
  await flushPromises()
  return wrapper
}

function setViewport(width, narrow) {
  Object.defineProperty(window, 'innerWidth', { configurable: true, value: width })
  window.matchMedia = vi.fn().mockImplementation((query) => ({
    matches: narrow,
    media: query,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  }))
}

beforeEach(() => {
  setViewport(1440, false)
})
afterEach(() => {
  vi.restoreAllMocks()
})

describe('ProcessDesignCanvas 画布交互与属性面板（#573）', () => {
  it('桌面视口显示右侧属性面板，选中节点后可改名、上下移动、复制和删除', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [approvalNode('node_1', 'A'), approvalNode('node_2', 'B')] },
    })
    expect(wrapper.find('.flow-designer').attributes('data-panel-mode')).toBe('panel')
    expect(wrapper.find('aside.flow-properties').exists()).toBe(true)
    expect(wrapper.find('.el-drawer-stub').exists()).toBe(false)

    await wrapper.find('.flow-node[data-node-id="node_1"]').trigger('click')
    expect(wrapper.emitted('select')).toEqual([['node_1']])

    await wrapper.setProps({ selectedNodeId: 'node_1' })
    const properties = wrapper.find('aside.flow-properties')
    expect(properties.find('#design-node-name').element.value).toBe('A')
    await properties.find('#design-node-name').setValue('一审')
    expect(wrapper.emitted('rename')).toEqual([['node_1', '一审']])

    const moveUp = properties.find('button[aria-label="上移节点"]')
    const moveDown = properties.find('button[aria-label="下移节点"]')
    expect(moveUp.attributes('disabled')).toBeDefined()
    expect(moveDown.attributes('disabled')).toBeUndefined()
    await moveDown.trigger('click')
    expect(wrapper.emitted('moveNode')).toEqual([['node_1', 1]])
    await properties.find('button[aria-label="复制节点"]').trigger('click')
    expect(wrapper.emitted('copyNode')).toEqual([['node_1']])
    await properties.find('button[aria-label="删除节点"]').trigger('click')
    expect(wrapper.emitted('removeNode')).toEqual([['node_1']])
  })

  it('手机视口把属性面板改为抽屉，选中节点打开抽屉并可在抽屉内编辑', async () => {
    setViewport(390, true)
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [approvalNode('node_1', 'A')] },
    })
    expect(wrapper.find('.flow-designer').attributes('data-panel-mode')).toBe('drawer')
    expect(wrapper.find('aside.flow-properties').exists()).toBe(false)
    expect(wrapper.find('.el-drawer-stub').exists()).toBe(false)

    await wrapper.find('.flow-node[data-node-id="node_1"]').trigger('click')
    expect(wrapper.emitted('select')).toEqual([['node_1']])
    await wrapper.setProps({ selectedNodeId: 'node_1' })
    const drawer = wrapper.find('.el-drawer-stub')
    expect(drawer.exists()).toBe(true)
    expect(drawer.attributes('aria-label')).toBe('节点属性')
    await drawer.find('#design-node-name').setValue('手机改名')
    expect(wrapper.emitted('rename')).toEqual([['node_1', '手机改名']])

    // 选中节点被删除后抽屉关闭。
    await wrapper.setProps({ selectedNodeId: '' })
    expect(wrapper.find('.el-drawer-stub').exists()).toBe(false)
  })

  it('缩放、平移与适应画布通过工具栏与滚轮更新视口变换', async () => {
    const wrapper = await mountCanvas()
    const zoom = () => wrapper.find('.flow-canvas__zoom').text()
    expect(zoom()).toBe('100%')
    await wrapper.find('button[aria-label="放大画布"]').trigger('click')
    expect(zoom()).toBe('110%')
    await wrapper.find('button[aria-label="缩小画布"]').trigger('click')
    expect(zoom()).toBe('99%')
    await wrapper.find('button[aria-label="适应画布"]').trigger('click')
    expect(zoom()).toBe('100%')

    const viewport = wrapper.find('.flow-canvas__viewport')
    await viewport.trigger('wheel', {
      deltaY: -100,
      deltaX: 0,
      ctrlKey: true,
      clientX: 100,
      clientY: 100,
    })
    expect(zoom()).toBe('110%')
    const transformAfterZoom = viewport.attributes('style')
    await viewport.trigger('wheel', { deltaY: 20, deltaX: 30, ctrlKey: false })
    expect(viewport.attributes('style')).not.toBe(transformAfterZoom)
    await wrapper.find('button[aria-label="适应画布"]').trigger('click')
    expect(viewport.attributes('style')).toContain('scale(1)')
  })

  it('并行节点在画布展示路径并支持加审批、加条件与路径改名', async () => {
    const parallelNode = {
      id: 'par_1',
      type: 'PARALLEL',
      name: '部门并行',
      paths: [
        {
          id: 'path_1',
          name: '财务路径',
          nodes: [approvalNode('node_1', '财务审批')],
        },
        { id: 'path_2', name: '行政路径', nodes: [] },
      ],
      position: { x: 0, y: 80 },
    }
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [parallelNode] },
      selectedNodeId: 'par_1',
    })
    expect(wrapper.find('.flow-node--parallel').exists()).toBe(true)
    expect(wrapper.text()).toContain('并行节点 · 2 条路径')
    expect(wrapper.findAll('.flow-path')).toHaveLength(2)

    await wrapper.find('button[aria-label="添加并行节点"]').trigger('click')
    expect(wrapper.emitted('addParallel')).toEqual([[]])
    await wrapper.find('button[aria-label="在节点后添加并行节点"]').trigger('click')
    expect(wrapper.emitted('addParallel').at(-1)).toEqual(['par_1'])

    await wrapper.find('button[aria-label="在并行路径[财务路径]添加审批节点"]').trigger('click')
    expect(wrapper.emitted('addPathApproval').at(-1)).toEqual(['par_1', 'path_1'])
    await wrapper.find('button[aria-label="在并行路径[行政路径]添加条件分支"]').trigger('click')
    expect(wrapper.emitted('addPathCondition').at(-1)).toEqual(['par_1', 'path_2'])

    const pathInput = wrapper.find('.flow-path[data-path-id="path_1"] input')
    await pathInput.setValue('财务路径二')
    expect(wrapper.emitted('renamePath').at(-1)).toEqual(['par_1', 'path_1', '财务路径二'])
    await wrapper.find('button[aria-label="删除路径行政路径"]').trigger('click')
    expect(wrapper.emitted('removePath').at(-1)).toEqual(['par_1', 'path_2'])
    await wrapper.find('button[aria-label="为并行节点[部门并行]添加路径"]').trigger('click')
    expect(wrapper.emitted('addPath').at(-1)).toEqual(['par_1'])

    const properties = wrapper.find('aside.flow-properties')
    expect(properties.text()).toContain('不支持并行嵌套')
  })

  it('撤销重做按钮按可用态禁用，条件节点属性显示删除影响数量', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [conditionNode()] },
      selectedNodeId: 'cond_1',
      canUndo: true,
      canRedo: false,
    })
    const undo = wrapper.find('button[aria-label="撤销"]')
    const redo = wrapper.find('button[aria-label="重做"]')
    expect(undo.attributes('disabled')).toBeUndefined()
    expect(redo.attributes('disabled')).toBeDefined()
    await undo.trigger('click')
    expect(wrapper.emitted('undo')).toHaveLength(1)

    const properties = wrapper.find('aside.flow-properties')
    expect(properties.text()).toContain('删除该条件节点将同时移除 2 个分支和 1 个下级节点')
    expect(properties.text()).toContain('删除将影响 1 个节点')
    expect(properties.find('.branch-editor[data-branch-id="branch_1"]').exists()).toBe(true)
  })
})

describe('分支优先级拖动（review #587）', () => {
  const multiBranchCondition = (id = 'cond_1', name = '金额分流') => ({
    id,
    type: 'CONDITION',
    name,
    branches: [
      {
        id: `${id}_b1`,
        name: '一',
        groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
        nodes: [],
      },
      {
        id: `${id}_b2`,
        name: '二',
        groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '10000' }] }],
        nodes: [],
      },
      {
        id: `${id}_b3`,
        name: '三',
        groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '20000' }] }],
        nodes: [],
      },
    ],
    defaultBranch: { id: `${id}_default`, name: '默认分支', nodes: [] },
    position: { x: 0, y: 0 },
  })

  function dragData() {
    return { effectAllowed: '', dropEffect: '', setData: vi.fn() }
  }

  it('drags a branch handle onto another branch and emits the target priority index', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [multiBranchCondition()] },
      selectedNodeId: 'cond_1',
    })
    const properties = wrapper.find('aside.flow-properties')
    const source = properties.find('.branch-editor[data-branch-id="cond_1_b3"]')
    const target = properties.find('.branch-editor[data-branch-id="cond_1_b1"]')
    await source
      .find('[data-drag-handle="branch"]')
      .trigger('dragstart', { dataTransfer: dragData() })
    await target.trigger('dragover', { dataTransfer: dragData() })
    await target.trigger('drop', { dataTransfer: dragData() })
    expect(wrapper.emitted('reorderBranch')).toEqual([['cond_1', 'cond_1_b3', 0]])
  })

  it('keeps the default branch fixed: no drag handle, not draggable and not a drop target', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [multiBranchCondition()] },
      selectedNodeId: 'cond_1',
    })
    const properties = wrapper.find('aside.flow-properties')
    const defaultBranch = properties.find('.branch-editor--default')
    expect(defaultBranch.attributes('data-default-branch')).toBe('true')
    expect(defaultBranch.find('[data-drag-handle="branch"]').exists()).toBe(false)
    expect(defaultBranch.find('[draggable="true"]').exists()).toBe(false)

    const source = properties.find('.branch-editor[data-branch-id="cond_1_b1"]')
    await source
      .find('[data-drag-handle="branch"]')
      .trigger('dragstart', { dataTransfer: dragData() })
    await defaultBranch.trigger('drop', { dataTransfer: dragData() })
    expect(wrapper.emitted('reorderBranch')).toBeUndefined()

    // 保留上移/下移按钮作为可访问替代。
    expect(properties.find('button[aria-label="上移分支三"]').exists()).toBe(true)
    expect(properties.find('button[aria-label="下移分支一"]').exists()).toBe(true)
  })

  it('supports dragging branches of a nested condition node and forwards through canvas branches', async () => {
    const nested = multiBranchCondition('cond_2', '嵌套分流')
    const outer = {
      ...multiBranchCondition('cond_1', '外层分流'),
      branches: [
        {
          id: 'cond_1_b1',
          name: '外层分支',
          groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '1' }] }],
          nodes: [nested],
        },
      ],
    }
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [outer] },
      selectedNodeId: 'cond_2',
    })
    const properties = wrapper.find('aside.flow-properties')
    const source = properties.find('.branch-editor[data-branch-id="cond_2_b3"]')
    const target = properties.find('.branch-editor[data-branch-id="cond_2_b1"]')
    await source
      .find('[data-drag-handle="branch"]')
      .trigger('dragstart', { dataTransfer: dragData() })
    await target.trigger('drop', { dataTransfer: dragData() })
    expect(wrapper.emitted('reorderBranch')).toEqual([['cond_2', 'cond_2_b3', 0]])

    // 画布嵌套分支组件同样可拖动并把条件节点 id 透传回画布。
    const nestedSource = wrapper.find('.flow-branch[data-branch-id="cond_2_b3"]')
    const nestedTarget = wrapper.find('.flow-branch[data-branch-id="cond_2_b1"]')
    await nestedSource
      .find('[data-drag-handle="branch"]')
      .trigger('dragstart', { dataTransfer: dragData() })
    await nestedTarget.trigger('dragover', { dataTransfer: dragData() })
    await nestedTarget.trigger('drop', { dataTransfer: dragData() })
    expect(wrapper.emitted('reorderBranch')).toEqual([
      ['cond_2', 'cond_2_b3', 0],
      ['cond_2', 'cond_2_b3', 0],
    ])
  })
})

describe('流程画布批量选择（#608）', () => {
  it('节点复选框反映选择状态并发出 toggleSelect，分支与并行路径内节点同样可勾选', async () => {
    const condition = conditionNode()
    const parallelNode = {
      id: 'par_1',
      type: 'PARALLEL',
      name: '部门并行',
      paths: [
        {
          id: 'path_1',
          name: '财务路径',
          nodes: [approvalNode('node_5', '路径审批')],
        },
        { id: 'path_2', name: '行政路径', nodes: [] },
      ],
      position: { x: 0, y: 80 },
    }
    const wrapper = await mountCanvas({
      design: {
        version: 1,
        nodes: [approvalNode('node_1', 'A'), approvalNode('node_3', 'B'), condition, parallelNode],
      },
      selectedNodeIds: ['node_1', 'node_3'],
    })
    const selectA = wrapper.find('input[type="checkbox"][aria-label="选择节点A"]')
    const selectB = wrapper.find('input[type="checkbox"][aria-label="选择节点B"]')
    expect(selectA.exists()).toBe(true)
    expect(selectA.element.checked).toBe(true)
    expect(selectB.element.checked).toBe(true)

    await selectB.setValue(false)
    expect(wrapper.emitted('toggleSelect').at(-1)).toEqual(['node_3'])
    expect(wrapper.emitted('select')).toBeUndefined()

    const nested = wrapper.find('input[type="checkbox"][aria-label="选择节点财务审批"]')
    expect(nested.exists()).toBe(true)
    await nested.setValue(true)
    expect(wrapper.emitted('toggleSelect').at(-1)).toEqual(['node_2'])

    const inPath = wrapper.find('input[type="checkbox"][aria-label="选择节点路径审批"]')
    expect(inPath.exists()).toBe(true)
    await inPath.setValue(true)
    expect(wrapper.emitted('toggleSelect').at(-1)).toEqual(['node_5'])

    // 只读时不再渲染选择复选框，点击节点也不会触发选择。
    await wrapper.setProps({ editable: false })
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    await wrapper.find('.flow-node[data-node-id="node_1"]').trigger('click')
    expect(wrapper.emitted('select')).toBeUndefined()
  })
})

describe('节点键盘事件来源隔离（review W3）', () => {
  const parallelNode = () => ({
    id: 'par_1',
    type: 'PARALLEL',
    name: '部门并行',
    paths: [
      { id: 'path_1', name: '财务路径', nodes: [approvalNode('node_1', '财务审批')] },
      { id: 'path_2', name: '行政路径', nodes: [] },
    ],
    position: { x: 0, y: 80 },
  })

  it('并行路径输入框与操作按钮的回车不冒泡选择并行节点，节点自身回车仍可选中', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [parallelNode()] },
      selectedNodeId: '',
    })
    await wrapper
      .find('.flow-path[data-path-id="path_1"] input')
      .trigger('keydown', { key: 'Enter' })
    await wrapper
      .find('button[aria-label="在并行路径[财务路径]添加审批节点"]')
      .trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('select')).toBeUndefined()

    await wrapper.find('.flow-node--parallel > button.flow-node__body').trigger('click')
    expect(wrapper.emitted('select')).toEqual([['par_1']])
  })

  it('条件分支内按钮与嵌套节点复选框的回车不选择外层条件节点', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [conditionNode()] },
      selectedNodeId: '',
    })
    await wrapper
      .find('button[aria-label="在分支[大额]添加审批节点"]')
      .trigger('keydown', { key: 'Enter' })
    await wrapper
      .find('.flow-branch input[type="checkbox"][aria-label="选择节点财务审批"]')
      .trigger('keydown', { key: 'Enter' })
    expect(wrapper.emitted('select')).toBeUndefined()

    await wrapper.find('.flow-node--condition > button.flow-node__body').trigger('click')
    expect(wrapper.emitted('select')).toEqual([['cond_1']])
  })
})

describe('节点选择控件的无障碍结构（review W4）', () => {
  it('节点选择用原生 button 承载，checkbox 不在按钮内，只读时禁用并标记 aria-disabled', async () => {
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [approvalNode('node_1', '部门审批')] },
    })
    expect(wrapper.find('[role="button"]').exists()).toBe(false)
    const node = wrapper.find('.flow-node[data-node-id="node_1"]')
    const body = wrapper.find('.flow-node[data-node-id="node_1"] > button.flow-node__body')
    expect(body.exists()).toBe(true)
    expect(body.attributes('type')).toBe('button')
    expect(body.attributes('disabled')).toBeUndefined()
    expect(body.find('.flow-node__name').text()).toBe('部门审批')
    expect(body.find('input[type="checkbox"]').exists()).toBe(false)
    expect(node.find(':scope > input[type="checkbox"]').exists()).toBe(true)
    await body.trigger('click')
    expect(wrapper.emitted('select')).toEqual([['node_1']])

    await wrapper.setProps({ editable: false })
    expect(wrapper.find('[role="button"]').exists()).toBe(false)
    const disabledBody = wrapper.find('.flow-node[data-node-id="node_1"] > button.flow-node__body')
    expect(disabledBody.attributes('disabled')).toBeDefined()
    expect(node.attributes('aria-disabled')).toBe('true')
    await disabledBody.trigger('click')
    expect(wrapper.emitted('select')).toEqual([['node_1']])
  })

  it('并行与条件节点只读时也标记 aria-disabled，嵌套交互控件不在按钮角色内', async () => {
    const parallelNode = {
      id: 'par_1',
      type: 'PARALLEL',
      name: '部门并行',
      paths: [
        { id: 'path_1', name: '财务路径', nodes: [approvalNode('node_1', '财务审批')] },
        { id: 'path_2', name: '行政路径', nodes: [] },
      ],
      position: { x: 0, y: 80 },
    }
    const wrapper = await mountCanvas({
      design: { version: 1, nodes: [conditionNode(), parallelNode] },
      editable: false,
    })
    for (const id of ['cond_1', 'par_1']) {
      const node = wrapper.find(`.flow-node[data-node-id="${id}"]`)
      expect(node.attributes('aria-disabled')).toBe('true')
      const body = wrapper.find(`.flow-node[data-node-id="${id}"] > button.flow-node__body`)
      expect(body.attributes('disabled')).toBeDefined()
    }
    expect(wrapper.find('button.flow-node__body button').exists()).toBe(false)
    expect(wrapper.find('button.flow-node__body input').exists()).toBe(false)
    expect(wrapper.find('button.flow-node__body .flow-branches').exists()).toBe(false)
    expect(wrapper.find('button.flow-node__body .flow-paths').exists()).toBe(false)
  })
})
