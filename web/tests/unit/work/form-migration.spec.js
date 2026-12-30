import { describe, expect, it } from 'vitest'
import { migrateFormData } from '@/work/form-migration'

describe('表单字段兼容映射', () => {
  it('保留同标识且同类型的字段值，并按新字段标题展示', () => {
    const oldRules = [
      { type: 'input', field: 'reason', title: '事由' },
      { type: 'inputNumber', field: 'amount', title: '金额', props: { precision: 2 } },
      { type: 'datePicker', field: 'needDate', title: '需要日期' },
      {
        type: 'radio',
        field: 'kind',
        title: '类型',
        options: [{ label: '差旅', value: 'travel' }],
      },
    ]
    const newRules = [
      { type: 'textarea', field: 'reason', title: '申请事由' },
      { type: 'input', field: 'amount', title: '报销金额', props: { type: 'number' } },
      { type: 'datePicker', field: 'needDate', title: '需要日期' },
      {
        type: 'select',
        field: 'kind',
        title: '类型',
        options: [{ label: '差旅费', value: 'travel' }],
      },
    ]

    const result = migrateFormData(
      oldRules,
      { reason: '出差', amount: 100.5, needDate: '2026-01-02', kind: 'travel' },
      newRules,
    )

    expect(result.formData).toEqual({
      reason: '出差',
      amount: 100.5,
      needDate: '2026-01-02',
      kind: 'travel',
    })
    expect(result.kept.map((field) => [field.field, field.title])).toEqual([
      ['reason', '申请事由'],
      ['amount', '报销金额'],
      ['needDate', '需要日期'],
      ['kind', '类型'],
    ])
    expect(result.incompatible).toEqual([])
    expect(result.missingRequired).toEqual([])
  })

  it('列出已删除与类型变更的字段且不保留其值', () => {
    const oldRules = [
      { type: 'input', field: 'reason', title: '事由' },
      { type: 'input', field: 'days', title: '天数' },
      { type: 'input', field: 'code', title: '编号' },
      { type: 'datePicker', field: 'range', title: '日期区间' },
    ]
    const newRules = [
      { type: 'input', field: 'reason', title: '事由' },
      { type: 'inputNumber', field: 'code', title: '编号', props: { precision: 0 } },
      { type: 'datePicker', field: 'range', title: '日期区间', props: { type: 'daterange' } },
    ]

    const result = migrateFormData(
      oldRules,
      { reason: '保留', days: 3, code: 'A-1', range: '2026-01-02' },
      newRules,
    )

    expect(result.formData).toEqual({ reason: '保留' })
    expect(result.kept).toEqual([{ field: 'reason', title: '事由', value: '保留' }])
    expect(result.incompatible).toEqual([
      expect.objectContaining({ field: 'days', reason: 'removed' }),
      expect.objectContaining({ field: 'code', reason: 'type' }),
      expect.objectContaining({ field: 'range', reason: 'type' }),
    ])
  })

  it('选项变更时保留仍存在的选项值，移除不再存在的选项值并标记不兼容', () => {
    const oldRules = [
      {
        type: 'radio',
        field: 'kind',
        title: '类型',
        options: [
          { label: '差旅', value: 'travel' },
          { label: '招待', value: 'meet' },
        ],
      },
      {
        type: 'select',
        field: 'tags',
        title: '标签',
        props: { multiple: true },
        options: [
          { label: 'A', value: 'a' },
          { label: 'B', value: 'b' },
        ],
      },
    ]
    const newRules = [
      {
        type: 'radio',
        field: 'kind',
        title: '类型',
        options: [
          { label: '差旅费', value: 'travel' },
          { label: '其他', value: 'other' },
        ],
      },
      {
        type: 'select',
        field: 'tags',
        title: '标签',
        props: { multiple: true },
        options: [
          { label: 'A', value: 'a' },
          { label: 'C', value: 'c' },
        ],
      },
    ]

    const keptResult = migrateFormData(oldRules, { kind: 'travel' }, newRules)
    expect(keptResult.formData).toEqual({ kind: 'travel' })
    expect(keptResult.incompatible).toEqual([])

    const changedResult = migrateFormData(oldRules, { kind: 'meet', tags: ['a', 'b'] }, newRules)
    expect(changedResult.formData).toEqual({})
    expect(changedResult.incompatible).toEqual([
      expect.objectContaining({ field: 'kind', reason: 'options' }),
      expect.objectContaining({ field: 'tags', reason: 'options' }),
    ])
  })

  it('列出新版新增必填与原有必填缺失项，已保留的值不算缺失', () => {
    const oldRules = [
      { type: 'input', field: 'reason', title: '事由', $required: true },
      { type: 'input', field: 'note', title: '备注' },
    ]
    const newRules = [
      { type: 'input', field: 'reason', title: '事由', $required: true },
      { type: 'input', field: 'remark', title: '补充说明', $required: '请填写补充说明' },
      { type: 'input', field: 'note', title: '备注', effect: { required: true } },
      { type: 'input', field: 'hiddenReq', title: '隐藏项', $required: true, hidden: true },
      {
        type: 'input',
        field: 'controlReq',
        title: '条件项',
        $required: true,
        control: { value: 'x' },
      },
    ]

    const result = migrateFormData(oldRules, { reason: '保留' }, newRules)

    expect(result.formData).toEqual({ reason: '保留' })
    expect(result.missingRequired).toEqual([
      { field: 'remark', title: '补充说明', message: '请填写补充说明' },
      { field: 'note', title: '备注', message: '备注不能为空' },
    ])
  })

  it('遍历嵌套规则并忽略隐藏字段', () => {
    const oldRules = [
      {
        type: 'row',
        children: [
          { type: 'input', field: 'nested', title: '嵌套字段' },
          { type: 'input', field: 'secret', title: '隐藏', hidden: true },
        ],
      },
    ]
    const newRules = [
      { type: 'row', children: [{ type: 'input', field: 'nested', title: '嵌套字段（新）' }] },
    ]

    const result = migrateFormData(oldRules, { nested: 'v', secret: 's' }, newRules)

    expect(result.formData).toEqual({ nested: 'v' })
    expect(result.kept).toEqual([{ field: 'nested', title: '嵌套字段（新）', value: 'v' }])
    expect(result.incompatible).toEqual([])
  })

  it('隐藏容器内的字段沿祖先继承隐藏，不参与迁移与必填', () => {
    const oldRules = [
      {
        type: 'row',
        children: [
          {
            type: 'col',
            hidden: true,
            children: [{ type: 'input', field: 'secret', title: '隐藏容器字段' }],
          },
          { type: 'input', field: 'visible', title: '可见字段' },
        ],
      },
    ]
    const newRules = [
      {
        type: 'row',
        children: [
          {
            type: 'col',
            hidden: true,
            children: [
              { type: 'input', field: 'secret', title: '隐藏容器字段', $required: true },
              { type: 'input', field: 'hiddenNewReq', title: '隐藏新必填', $required: true },
            ],
          },
          { type: 'input', field: 'visible', title: '可见字段', $required: true },
        ],
      },
    ]

    const result = migrateFormData(oldRules, { secret: 's', visible: 'v' }, newRules)

    expect(result.formData).toEqual({ visible: 'v' })
    expect(result.kept).toEqual([{ field: 'visible', title: '可见字段', value: 'v' }])
    expect(result.incompatible).toEqual([])
    expect(result.missingRequired).toEqual([])
  })

  it('旧表单值中已对应新版字段的键在复核刷新后保留', () => {
    const oldRules = [{ type: 'input', field: 'reason', title: '事由' }]
    const newRules = [
      { type: 'input', field: 'reason', title: '事由' },
      { type: 'input', field: 'remark', title: '补充说明', $required: true },
    ]

    const result = migrateFormData(oldRules, { reason: '保留', remark: '已填写' }, newRules)

    expect(result.formData).toEqual({ reason: '保留', remark: '已填写' })
    expect(result.missingRequired).toEqual([])
  })
})
