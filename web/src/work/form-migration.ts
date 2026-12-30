import type { FormDataRecord } from '@/types/domain'

export type FieldIncompatibilityReason = 'removed' | 'type' | 'options'

export interface MigratedField {
  field: string
  title: string
  value: unknown
}

export interface IncompatibleField {
  field: string
  title: string
  reason: FieldIncompatibilityReason
  message: string
}

export interface MissingRequiredField {
  field: string
  title: string
  message: string
}

export interface FormMigrationResult {
  formData: FormDataRecord
  kept: MigratedField[]
  incompatible: IncompatibleField[]
  missingRequired: MissingRequiredField[]
}

interface FieldDefinition {
  field: string
  title: string
  kind: string
  optionValues: string[] | null
  required: boolean
  requiredMessage: string
  hidden: boolean
}

const isObject = (value: unknown): value is Record<string, unknown> =>
  !!value && typeof value === 'object' && !Array.isArray(value)

const isEmptyValue = (value: unknown): boolean =>
  value === undefined ||
  value === null ||
  (typeof value === 'string' && value === '') ||
  (Array.isArray(value) && value.length === 0)

const cloneValue = <T>(value: T): T => {
  if (value === undefined) return value
  try {
    return JSON.parse(JSON.stringify(value)) as T
  } catch {
    return value
  }
}

function propsOf(rule: Record<string, unknown>): Record<string, unknown> | null {
  return isObject(rule.props) ? rule.props : null
}

function optionValuesOf(
  rule: Record<string, unknown>,
  props: Record<string, unknown> | null,
): string[] | null {
  const raw = Array.isArray(rule.options)
    ? rule.options
    : props && Array.isArray(props.options)
      ? props.options
      : null
  if (!raw) return null
  const values: string[] = []
  for (const item of raw) {
    if (isObject(item)) {
      if (item.value === undefined || item.value === null) continue
      values.push(String(item.value))
    } else if (item !== undefined && item !== null) {
      values.push(String(item))
    }
  }
  return values
}

/** 控件语义类型：同标识且同语义族的值才可直接沿用。 */
function semanticKind(
  rule: Record<string, unknown>,
  props: Record<string, unknown> | null,
): string {
  const type = typeof rule.type === 'string' ? rule.type : ''
  switch (type) {
    case 'inputNumber':
    case 'number':
    case 'slider':
    case 'rate':
      return 'number'
    case 'input':
      if (props?.type === 'number') return 'number'
      if (props?.type === 'date') return 'date'
      if (props?.type === 'datetime') return 'datetime'
      if (props?.type === 'time') return 'time'
      return 'text'
    case 'textarea':
      return 'text'
    case 'radio':
      return 'choice'
    case 'select':
      return props?.multiple === true ? 'multiChoice' : 'choice'
    case 'checkbox':
      return optionValuesOf(rule, props)?.length ? 'multiChoice' : 'boolean'
    case 'switch':
      return 'boolean'
    case 'datePicker':
    case 'date': {
      const pickerType = typeof props?.type === 'string' ? props.type : 'date'
      if (pickerType === 'date') return 'date'
      if (pickerType === 'datetime') return 'datetime'
      if (pickerType === 'daterange') return 'dateRange'
      if (pickerType === 'datetimerange') return 'datetimeRange'
      return `date:${pickerType}`
    }
    case 'timePicker':
    case 'time':
      return 'time'
    case 'dept':
    case 'deptSelect':
    case 'department':
      return 'dept'
    case 'user':
    case 'userSelect':
    case 'person':
      return 'user'
    default:
      return type ? `type:${type}` : ''
  }
}

function requiredInfo(
  rule: Record<string, unknown>,
  title: string,
): { required: boolean; message: string } {
  const raw = rule.$required
  let required = false
  let message = ''
  if (raw !== undefined) {
    if (typeof raw === 'boolean') required = raw
    else if (typeof raw === 'string' && raw.length > 0) {
      required = true
      message = raw
    }
  } else if (isObject(rule.effect) && typeof rule.effect.required === 'boolean') {
    required = rule.effect.required
  }
  return { required, message: message || `${title}不能为空` }
}

function isHiddenRule(rule: Record<string, unknown>): boolean {
  return rule.hidden === true || rule.type === 'hidden'
}

function isSkippedForRequired(rule: Record<string, unknown>, inheritedHidden = false): boolean {
  if (inheritedHidden || isHiddenRule(rule)) return true
  return rule.control !== undefined && rule.control !== null
}

function collectFields(rules: unknown): FieldDefinition[] {
  const fields: FieldDefinition[] = []
  const walk = (items: unknown, inheritedHidden = false) => {
    if (!Array.isArray(items)) return
    for (const raw of items) {
      if (!isObject(raw)) continue
      const hidden = inheritedHidden || isHiddenRule(raw)
      const field = typeof raw.field === 'string' ? raw.field.trim() : ''
      if (field) {
        const title = typeof raw.title === 'string' && raw.title.trim() ? raw.title.trim() : field
        const props = propsOf(raw)
        const required = isSkippedForRequired(raw, inheritedHidden)
          ? { required: false, message: '' }
          : requiredInfo(raw, title)
        fields.push({
          field,
          title,
          kind: semanticKind(raw, props),
          optionValues: optionValuesOf(raw, props),
          required: required.required,
          requiredMessage: required.message,
          hidden,
        })
      }
      walk(raw.children, hidden)
    }
  }
  walk(rules)
  return fields
}

function optionCompatible(newDef: FieldDefinition, value: unknown): boolean {
  if (newDef.kind !== 'choice' && newDef.kind !== 'multiChoice') return true
  const options = newDef.optionValues
  if (!options || options.length === 0) return true
  const allowed = new Set(options)
  const matches = (item: unknown) => allowed.has(String(item))
  if (newDef.kind === 'multiChoice') {
    if (Array.isArray(value)) return value.every(matches)
    if (isEmptyValue(value)) return true
    return matches(value)
  }
  if (isEmptyValue(value)) return true
  return matches(value)
}

/**
 * 旧表单值按稳定字段标识迁移到新版 formProps（#571，ADR 0093）：
 * - 同标识且同语义类型、选项仍存在的值保留；
 * - 字段被删除、类型变更、选项不兼容的条目明确列出且不保留其值；
 * - 新版必填且迁移后仍为空的字段列出要求补齐（隐藏与条件字段沿用服务端口径跳过）；
 * - 不静默提交：结果只供复核界面展示，提交由用户确认后携带新版本 id 发起。
 */
export function migrateFormData(
  oldRules: unknown,
  oldFormData: FormDataRecord | undefined,
  newRules: unknown,
): FormMigrationResult {
  const oldFields = collectFields(oldRules)
  const newFields = collectFields(newRules)
  const oldVisible = oldFields.filter((field) => !field.hidden)
  const oldHidden = new Set(oldFields.filter((field) => field.hidden).map((field) => field.field))
  const newVisible = newFields.filter((field) => !field.hidden)
  const newHidden = new Set(newFields.filter((field) => field.hidden).map((field) => field.field))
  const oldMap = new Map<string, FieldDefinition>()
  for (const field of oldVisible) {
    if (!oldMap.has(field.field)) oldMap.set(field.field, field)
  }
  const newMap = new Map<string, FieldDefinition>()
  for (const field of newVisible) {
    if (!newMap.has(field.field)) newMap.set(field.field, field)
  }
  const source = isObject(oldFormData) ? oldFormData : {}
  const formData: FormDataRecord = {}
  const kept: MigratedField[] = []
  const incompatible: IncompatibleField[] = []
  const considered = new Set<string>()

  const consider = (field: string, oldDef: FieldDefinition | undefined) => {
    if (considered.has(field)) return
    considered.add(field)
    if (!Object.prototype.hasOwnProperty.call(source, field)) return
    const value = source[field]
    const newDef = newMap.get(field)
    const title = oldDef?.title || field
    if (!newDef) {
      incompatible.push({
        field,
        title,
        reason: 'removed',
        message: `字段「${title}」已在新版中删除`,
      })
      return
    }
    if (oldDef && oldDef.kind !== newDef.kind) {
      incompatible.push({
        field,
        title,
        reason: 'type',
        message: `字段「${title}」类型已变更，无法保留原填写内容`,
      })
      return
    }
    if (!optionCompatible(newDef, value)) {
      incompatible.push({
        field,
        title,
        reason: 'options',
        message: `字段「${title}」的可选项已变更，原填写内容无法保留`,
      })
      return
    }
    const copied = cloneValue(value)
    formData[field] = copied
    if (!isEmptyValue(value)) {
      kept.push({ field, title: newDef.title, value: cloneValue(value) })
    }
  }

  for (const field of oldVisible) consider(field.field, oldMap.get(field.field))
  for (const key of Object.keys(source)) {
    if (oldHidden.has(key) || newHidden.has(key)) continue
    consider(key, oldMap.get(key))
  }

  const missingRequired: MissingRequiredField[] = []
  const requiredSeen = new Set<string>()
  for (const field of newVisible) {
    if (!field.required || requiredSeen.has(field.field)) continue
    requiredSeen.add(field.field)
    if (isEmptyValue(formData[field.field])) {
      missingRequired.push({
        field: field.field,
        title: field.title,
        message: field.requiredMessage,
      })
    }
  }

  return { formData, kept, incompatible, missingRequired }
}
