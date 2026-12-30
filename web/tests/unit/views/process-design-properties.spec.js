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

async function mountProperties(node) {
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
