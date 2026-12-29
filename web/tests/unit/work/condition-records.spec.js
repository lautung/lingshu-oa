import { describe, expect, it } from 'vitest'
import {
  conditionValueText,
  presentConditionRecord,
  presentConditionRecords,
} from '@/work/condition-records'
import { presentDetail } from '@/work/pending-flow'

describe('work/condition-records', () => {
  it('returns an empty list for missing or malformed payloads', () => {
    expect(presentConditionRecords(undefined)).toEqual([])
    expect(presentConditionRecords(null)).toEqual([])
    expect(presentConditionRecords({})).toEqual([])
  })

  it('presents masked fields, branch result, version and time for history explanation', () => {
    const view = presentConditionRecord({
      id: 9,
      conditionNodeId: 'cond_1',
      conditionNodeName: '金额分流',
      templateVersionNo: 1,
      versionState: 'HISTORICAL',
      versionStateLabel: '历史版本',
      templateName: '金额条件报销审批',
      selectedBranchId: 'branch_1',
      selectedBranchName: '超过 5000 元加审',
      hitBranchLabel: '超过 5000 元加审',
      defaultBranch: false,
      fields: [
        { field: 'amount', label: '报销金额', type: 'AMOUNT', value: '5000.01', masked: false },
        { field: 'phone', label: '手机号', type: 'TEXT', value: '138****8000', masked: true },
        { field: 'tags', label: '标签', type: 'MULTI_OPTION', value: ['加班', '外派'] },
      ],
      evaluations: [{ branchId: 'branch_1', branchName: '超过 5000 元加审', matched: true }],
      decidedAt: '2026-12-30 10:00:00',
    })

    expect(view).toMatchObject({
      conditionNodeName: '金额分流',
      versionLabel: 'V1',
      versionStateLabel: '历史版本',
      templateName: '金额条件报销审批',
      hitBranchLabel: '超过 5000 元加审',
      defaultBranch: false,
      decidedAt: '2026-12-30 10:00:00',
    })
    expect(view.fields).toEqual([
      { field: 'amount', label: '报销金额', value: '5000.01', masked: false },
      { field: 'phone', label: '手机号', value: '138****8000', masked: true },
      { field: 'tags', label: '标签', value: '加班、外派', masked: false },
    ])
    expect(view.evaluations).toEqual([
      { branchId: 'branch_1', branchName: '超过 5000 元加审', matched: true, matchedLabel: '命中' },
    ])
  })

  it('presents the default branch and falls back when version labels are absent', () => {
    const view = presentConditionRecord({
      conditionNodeId: 'cond_1',
      defaultBranch: true,
      selectedBranchId: 'cond_1_default',
      templateVersionNo: 3,
      fields: [
        { field: 'amount', label: '报销金额', value: null },
        { field: 'urgent', label: '加急', value: false },
      ],
      evaluations: [{ branchId: 'branch_1', branchName: '超过 5000 元加审', matched: false }],
    })

    expect(view.conditionNodeName).toBe('cond_1')
    expect(view.versionLabel).toBe('V3')
    expect(view.versionStateLabel).toBe('版本未知')
    expect(view.hitBranchLabel).toBe('默认分支')
    expect(view.defaultBranch).toBe(true)
    expect(view.fields.map((field) => field.value)).toEqual(['（空）', '否'])
    expect(view.evaluations[0].matchedLabel).toBe('未命中')
  })

  it('formats scalar values as plain business text', () => {
    expect(conditionValueText(null)).toBe('（空）')
    expect(conditionValueText('')).toBe('（空）')
    expect(conditionValueText(true)).toBe('是')
    expect(conditionValueText(false)).toBe('否')
    expect(conditionValueText(0)).toBe('0')
    expect(conditionValueText(['A', 'B'])).toBe('A、B')
    expect(conditionValueText([])).toBe('（空）')
  })

  it('wires condition records into the approval detail view model', () => {
    const detail = presentDetail({
      process: { id: 7, title: '金额审批', status: 1 },
      processRecordList: [],
      conditionRecords: [
        {
          conditionNodeId: 'cond_1',
          conditionNodeName: '金额分流',
          selectedBranchName: '超过 5000 元加审',
          fields: [{ field: 'amount', label: '报销金额', value: '5000.01' }],
        },
      ],
    })
    expect(detail.conditionRecords).toHaveLength(1)
    expect(detail.conditionRecords[0].conditionNodeName).toBe('金额分流')
    expect(detail.conditionRecords[0].fields[0].value).toBe('5000.01')

    expect(presentDetail({ process: { id: 8 } }).conditionRecords).toEqual([])
  })
})
