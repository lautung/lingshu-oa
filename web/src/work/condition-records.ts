import type { ConditionFieldValueRecord, ConditionRecordRecord } from '@/types/domain'

/** 条件判断字段的展示投影（#580）：值转为业务文本，敏感字段带脱敏标记。 */
export interface ConditionRecordFieldView {
  field: string
  label: string
  value: string
  masked: boolean
}

/** 条件分支求值结果的展示投影（#580）。 */
export interface ConditionRecordBranchView {
  branchId: string
  branchName: string
  matched: boolean
  matchedLabel: string
}

/** 单条条件判断记录的展示投影（#580，ADR 0094）：节点、适用版本、命中分支、字段值与时间。 */
export interface ConditionRecordView {
  id: string
  conditionNodeId: string
  conditionNodeName: string
  versionLabel: string
  versionStateLabel: string
  templateName: string
  hitBranchLabel: string
  defaultBranch: boolean
  fields: ConditionRecordFieldView[]
  evaluations: ConditionRecordBranchView[]
  decidedAt: string
}

/** 条件字段取值转业务文本：空值/空数组显示「（空）」，布尔显示是/否，多选顿号连接。 */
export function conditionValueText(value: unknown): string {
  if (value == null || value === '') return '（空）'
  if (Array.isArray(value)) {
    const items = value.map((item) => conditionValueText(item)).filter((item) => item !== '（空）')
    return items.length ? items.join('、') : '（空）'
  }
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (typeof value === 'object') {
    try {
      return JSON.stringify(value)
    } catch {
      return String(value)
    }
  }
  return String(value)
}

function versionStateLabel(record: ConditionRecordRecord): string {
  if (record.versionStateLabel) return record.versionStateLabel
  if (record.versionState === 'CURRENT') return '当前生效版本'
  if (record.versionState === 'HISTORICAL') return '历史版本'
  return '版本未知'
}

function presentField(field: ConditionFieldValueRecord = {}): ConditionRecordFieldView {
  const key = field.field || ''
  return {
    field: key,
    label: field.label || key || '—',
    value: conditionValueText(field.value),
    masked: field.masked === true,
  }
}

export function presentConditionRecord(record: ConditionRecordRecord = {}): ConditionRecordView {
  const defaultBranch = record.defaultBranch === true
  const nodeId = record.conditionNodeId || ''
  const versionLabel =
    record.versionLabel || (record.templateVersionNo ? `V${record.templateVersionNo}` : '')
  return {
    id: record.id == null ? '' : String(record.id),
    conditionNodeId: nodeId,
    conditionNodeName: record.conditionNodeName || nodeId || '条件节点',
    versionLabel,
    versionStateLabel: versionStateLabel(record),
    templateName: record.templateName || '',
    hitBranchLabel:
      (defaultBranch ? '默认分支' : record.hitBranchLabel) ||
      record.selectedBranchName ||
      record.selectedBranchId ||
      '—',
    defaultBranch,
    fields: (record.fields || []).map(presentField),
    evaluations: (record.evaluations || []).map((evaluation) => ({
      branchId: evaluation.branchId || '',
      branchName: evaluation.branchName || evaluation.branchId || '—',
      matched: evaluation.matched === true,
      matchedLabel: evaluation.matched === true ? '命中' : '未命中',
    })),
    decidedAt: record.decidedAt || '',
  }
}

export function presentConditionRecords(
  records?: ConditionRecordRecord[] | null,
): ConditionRecordView[] {
  if (!Array.isArray(records)) return []
  return records.map((record) => presentConditionRecord(record))
}
