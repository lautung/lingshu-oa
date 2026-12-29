import type { ApiRequestConfig, EntityId, PostForm, PostListItem, PostRecord } from '@/types/domain'
import {
  enumRule,
  lengthRule,
  requiredRule,
  type LengthRule,
  type RequiredRule,
  type ValidatorRule,
} from './form-rules'
import { ENABLED_STATUS_OPTIONS } from './status'

/** 岗位页的按钮点（ADR 0056）：读只判页面授予，不设 system:post:query。 */
export const POST_PERMISSIONS = {
  add: 'system:post:add',
  edit: 'system:post:edit',
  remove: 'system:post:remove',
} as const

/** 岗位状态两档（#248），与部门/字典共用同一份。 */
export const POST_STATUS_OPTIONS = ENABLED_STATUS_OPTIONS

export function postStatusLabel(status: number | null | undefined): string {
  return POST_STATUS_OPTIONS.find((option) => option.value === status)?.label || ''
}

export function presentListRecord(record: PostRecord = {}): PostListItem {
  return {
    id: record.id || '',
    postCode: record.postCode,
    name: record.name,
    sortValue: record.sortValue,
    status: record.status,
    statusLabel: postStatusLabel(record.status),
    createTime: record.createTime,
  }
}

export function presentListPage(
  page: { records?: PostRecord[]; total?: number; pages?: number } = {},
) {
  return {
    records: (page.records || []).map(presentListRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

const SYS_POST_API = '/admin/system/sysPost'

export function listRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_POST_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function removeRequest(id: EntityId): ApiRequestConfig {
  return {
    method: 'delete',
    url: `${SYS_POST_API}/remove/${encodeURIComponent(String(id))}`,
  }
}

export function writeRequest(form: PostForm | PostRecord): ApiRequestConfig {
  const data: {
    id?: EntityId
    postCode?: string
    name?: string
    sortValue: number
    status: number
  } = {
    postCode: form.postCode == null ? '' : form.postCode.trim(),
    name: form.name == null ? '' : form.name.trim(),
    sortValue: form.sortValue == null ? 0 : form.sortValue,
    status: form.status == null ? 1 : form.status,
  }

  if (form.id) {
    data.id = form.id
    return {
      method: 'put',
      url: `${SYS_POST_API}/update`,
      data,
    }
  }

  return {
    method: 'post',
    url: `${SYS_POST_API}/save`,
    data,
  }
}

export function emptyForm(): PostForm {
  return {
    id: '',
    postCode: '',
    name: '',
    sortValue: 0,
    status: 1,
  }
}

export function presentForm(record: PostRecord = {}): PostForm {
  return {
    id: record.id || '',
    postCode: record.postCode || '',
    name: record.name || '',
    sortValue: record.sortValue == null ? 0 : record.sortValue,
    status: record.status == null ? 1 : record.status,
  }
}

/**
 * 必填、长度与状态值域镜像服务端 SysPostSaveRequest（ADR 0034/0038/#524）：
 * 岗位编码与名称始终必填；排序有默认值，状态限制 0/1。
 */
export function formRules(): Record<
  'postCode' | 'name' | 'status',
  (RequiredRule | LengthRule | ValidatorRule)[]
> {
  return {
    postCode: [requiredRule('岗位编码不能为空'), lengthRule(1, 50, '岗位编码过长')],
    name: [requiredRule('岗位名称不能为空'), lengthRule(1, 50, '岗位名称过长')],
    status: [enumRule([0, 1], '状态只能为 0 或 1')],
  }
}
