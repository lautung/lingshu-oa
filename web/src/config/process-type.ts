import type { ApiRequestConfig, EntityId, ProcessTypeRecord } from '@/types/domain'
import { requiredRule, type RequiredRule } from './form-rules'

export interface ProcessTypeListItem extends ProcessTypeRecord {
  id: EntityId
}

export function presentListRecord(record: ProcessTypeRecord = {}): ProcessTypeListItem {
  return {
    id: record.id || '',
    name: record.name,
    description: record.description,
    createTime: record.createTime,
    updateTime: record.updateTime,
  }
}

export function presentListPage(
  page: { records?: ProcessTypeRecord[]; total?: number; pages?: number } = {},
) {
  return {
    records: (page.records || []).map(presentListRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

const PROCESS_TYPE_API = '/admin/process/processType'

/** 审批类型页的按钮点（ADR 0052/0056，V110 种子）。 */
export const PROCESS_TYPE_PERMISSIONS = {
  add: 'process:type:add',
  edit: 'process:type:edit',
  remove: 'process:type:remove',
} as const

export function listRequest(page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_TYPE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

export function getRequest(id: string | number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_TYPE_API}/get/${encodeURIComponent(String(id))}`,
  }
}

export function removeRequest(id: string | number): ApiRequestConfig {
  return {
    method: 'delete',
    url: `${PROCESS_TYPE_API}/remove/${encodeURIComponent(String(id))}`,
  }
}

export function findAllRequest(): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_TYPE_API}/findAll`,
  }
}

export function writeRequest(form: ProcessTypeRecord): ApiRequestConfig {
  const name = typeof form.name === 'string' ? form.name.trim() : form.name
  const description =
    typeof form.description === 'string' ? form.description.trim() : form.description
  if (form.id) {
    return {
      method: 'put',
      url: `${PROCESS_TYPE_API}/update`,
      data: { id: form.id, name, description },
    }
  }

  return {
    method: 'post',
    url: `${PROCESS_TYPE_API}/save`,
    data: { name, description },
  }
}

export function emptyForm(): Required<Pick<ProcessTypeRecord, 'id' | 'name' | 'description'>> {
  return {
    id: '',
    name: '',
    description: '',
  }
}

export function presentForm(
  record: ProcessTypeRecord = {},
): Required<Pick<ProcessTypeRecord, 'id' | 'name' | 'description'>> {
  return {
    id: record.id || '',
    name: record.name || '',
    description: record.description || '',
  }
}

/** 必填与文案镜像 ProcessTypeSaveRequest(ADR 0034);description 选填。 */
export function formRules(): Record<'name', RequiredRule[]> {
  return {
    name: [requiredRule('审批类型名称不能为空')],
  }
}
