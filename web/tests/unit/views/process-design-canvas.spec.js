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
