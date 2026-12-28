import type {
  ApiRequestConfig,
  DeptRecord,
  DeptSelectNode,
  DeptTreeNode,
  EntityId,
  PostOption,
  PostRecord,
  UserForm,
  UserListItem,
  UserRecord,
} from '@/types/domain'
import { lengthRule, requiredRule, type LengthRule, type RequiredRule } from './form-rules'
import { presentDeptTree } from './sys-dept'

/** 用户页的按钮点（ADR 0052/0056，V110 种子）：重置密码不复用编辑点。 */
export const SYS_USER_PERMISSIONS = {
  add: 'system:user:add',
  edit: 'system:user:edit',
  remove: 'system:user:remove',
  assignRole: 'system:user:assignRole',
  resetPassword: 'system:user:resetPwd',
} as const

/** 列表与导出的状态筛选（#259）：服务端按 sys_user.status 过滤。 */
export const USER_STATUS_OPTIONS = [
  { label: '正常', value: 1 },
  { label: '停用', value: 0 },
] as const

export const PASSWORD_MIN_LENGTH = 6

export const PASSWORD_MAX_LENGTH = 100

export const PASSWORD_LENGTH_MESSAGE = '密码长度必须在 6 到 100 位之间'

export const RESET_PASSWORD_MIN_LENGTH = PASSWORD_MIN_LENGTH

export const RESET_PASSWORD_MAX_LENGTH = PASSWORD_MAX_LENGTH

export const RESET_PASSWORD_LENGTH_MESSAGE = PASSWORD_LENGTH_MESSAGE

export const BAN_DURATION_OPTIONS = [
  { label: '15 分钟', seconds: 15 * 60 },
  { label: '1 小时', seconds: 60 * 60 },
  { label: '24 小时', seconds: 24 * 60 * 60 },
  { label: '7 天', seconds: 7 * 24 * 60 * 60 },
] as const

export const BAN_MIN_SECONDS = 1
export const BAN_MAX_SECONDS = 30 * 24 * 60 * 60

export interface ResetPasswordForm {
  newPassword: string
  confirmPassword: string
}

export interface MatchRule {
  validator(rule: unknown, value: unknown, callback: (error?: Error) => void): void
}

export type ResetPasswordRule = RequiredRule | LengthRule | MatchRule

export type UserFormRule = RequiredRule | LengthRule

export function presentListRecord(record: UserRecord = {}): UserListItem {
  return {
    id: record.id || '',
    username: record.username,
    name: record.name,
    phone: record.phone,
    status: record.status,
    statusEnabled: record.status === 1,
    createTime: record.createTime,
  }
}

export function presentListPage(
  page: { records?: UserRecord[]; total?: number; pages?: number } = {},
) {
  return {
    records: (page.records || []).map(presentListRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

const SYS_USER_API = '/admin/system/sysUser'

/** 左树「全部」节点的 id：0 保留给「不过滤」，部门主键从 1 起。 */
export const ALL_DEPTS_ID = 0

/**
 * 用户页的只读部门树（#249）：走用户页自己的端点，只判 `/system/sysUser` 页面授予，
 * 不要求部门管理页的授予；写入口仍在部门管理页。
 */
export function deptTreeRequest(): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_USER_API}/depts`,
  }
}

/** 表单岗位多选的只读选项（#249）：同样只判用户页授予，服务端只回启用岗位。 */
export function postOptionsRequest(): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_USER_API}/posts`,
  }
}

/** 左树：prepend「全部」根节点，部门保持服务端的嵌套与排序。 */
export function presentDeptFilterTree(nodes: DeptRecord[] = []): DeptSelectNode[] {
  return [{ id: ALL_DEPTS_ID, name: '全部', children: presentDeptTree(nodes) }]
}

function toSelectNode(node: DeptTreeNode): DeptSelectNode {
  return {
    ...node,
    // 停用部门仍出现在左侧过滤树（历史用户仍归属它），但表单不能新选。
    disabled: node.status !== 1,
    children: node.children.map(toSelectNode),
  }
}

/** 表单的部门树：停用部门置 disabled，服务端仍会再用 201 拒绝。 */
export function presentDeptFormTree(nodes: DeptRecord[] = []): DeptSelectNode[] {
  return presentDeptTree(nodes).map(toSelectNode)
}

export function presentPostOptions(records: PostRecord[] = []): PostOption[] {
  return records
    .filter((record) => record.id !== undefined && record.id !== '')
    .map((record) => ({ id: record.id as EntityId, name: record.name || '' }))
}

export function listRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_USER_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function getRequest(id: EntityId): ApiRequestConfig {
  return {
    method: 'get',
    url: `${SYS_USER_API}/get/${encodeURIComponent(String(id))}`,
  }
}

export function removeRequest(id: EntityId): ApiRequestConfig {
  return {
    method: 'delete',
    url: `${SYS_USER_API}/remove/${encodeURIComponent(String(id))}`,
  }
}

export function updateStatusRequest(id: EntityId, status: number): ApiRequestConfig {
  return {
    method: 'put',
    url: `${SYS_USER_API}/updateStatus/${encodeURIComponent(String(id))}/${encodeURIComponent(String(status))}`,
  }
}

/** 管理员重置他人的密码（#250）：请求体只收新密码，不需要旧密码。 */
export function resetPasswordRequest(id: EntityId, newPassword: string): ApiRequestConfig {
  return {
    method: 'post',
    url: `${SYS_USER_API}/${encodeURIComponent(String(id))}/resetPassword`,
    data: { newPassword },
  }
}

/** 管理员临时封禁账号（#346 US 10）：与 sys_user.status 正交，按秒生效。 */
export function banUserRequest(id: EntityId, seconds: number): ApiRequestConfig {
  return {
    method: 'post',
    url: `${SYS_USER_API}/${encodeURIComponent(String(id))}/ban`,
    data: { seconds },
  }
}

/** 管理员解除账号临时封禁（#346 US 10）。 */
export function unbanUserRequest(id: EntityId): ApiRequestConfig {
  return {
    method: 'post',
    url: `${SYS_USER_API}/${encodeURIComponent(String(id))}/unban`,
  }
}

export function emptyResetPasswordForm(): ResetPasswordForm {
  return {
    newPassword: '',
    confirmPassword: '',
  }
}

/** 必填、长度与两次一致都镜像服务端 SysUserResetPasswordRequest（ADR 0038）。 */
export function resetPasswordRules(
  readForm: () => ResetPasswordForm,
): Record<'newPassword' | 'confirmPassword', ResetPasswordRule[]> {
  return {
    newPassword: [
      requiredRule('密码不能为空'),
      lengthRule(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH, PASSWORD_LENGTH_MESSAGE),
    ],
    confirmPassword: [
      requiredRule('确认密码不能为空'),
      {
        validator(_rule, value, callback) {
          if (value !== readForm().newPassword) {
            callback(new Error('两次输入的密码不一致'))
            return
          }
          callback()
        },
      },
    ],
  }
}

export interface UserWriteOptions {
  orgReadOnly?: boolean
  /** 编辑前的原始表单：用于省略未变化的 deptId/postIds，避免停用归属阻塞资料编辑（#514）。 */
  original?: UserForm | UserRecord
}

function trimmedText(value?: string): string | undefined {
  return typeof value === 'string' ? value.trim() : value
}

function sameOrgId(left: EntityId | undefined | null, right: EntityId | undefined | null): boolean {
  return String(left ?? '') === String(right ?? '')
}

function sameOrgIdList(left: EntityId[] | undefined, right: EntityId[] | undefined): boolean {
  const normalize = (ids: EntityId[] | undefined) =>
    Array.from(new Set((ids || []).map((id) => String(id)))).sort()
  const a = normalize(left)
  const b = normalize(right)
  return a.length === b.length && a.every((id, index) => id === b[index])
}

function userPayload(
  form: UserForm | UserRecord,
  {
    includePassword = false,
    orgReadOnly = false,
    original,
  }: { includePassword?: boolean; orgReadOnly?: boolean; original?: UserForm | UserRecord } = {},
) {
  const data: {
    id?: EntityId
    username?: string
    name?: string
    phone?: string
    status: number
    deptId?: EntityId
    postIds?: EntityId[]
    password?: string
  } = {
    username: trimmedText(form.username),
    name: trimmedText(form.name),
    phone: trimmedText(form.phone),
    status: form.status == null ? 1 : form.status,
  }

  // 有档案账号的组织归属由人事档案维护（#377，ADR 0071）：只读时两个键都不发，
  // 服务端仍会 201 兜底；无档案账号维持「空数组=清空、未传=保留」的既有语义。
  if (!orgReadOnly) {
    const postIds = form.postIds || []
    // 编辑时只发送真正变化的组织字段（#514）：旧部门/岗位停用后，未变化的键
    // 若照发会被服务端启用态校验拒绝；update 未传 postIds=保留、空部门=不覆盖。
    if (!original || !sameOrgIdList(postIds, original.postIds)) {
      data.postIds = postIds
    }
    // 空部门不发送：save 表示不归属，update 表示不覆盖（ADR 0034 的空字段语义）。
    if (
      form.deptId !== undefined &&
      form.deptId !== null &&
      form.deptId !== '' &&
      (!original || !sameOrgId(form.deptId, original.deptId))
    ) {
      data.deptId = form.deptId
    }
  }

  if (form.id) {
    data.id = form.id
  }

  if (includePassword) {
    data.password = form.password
  }

  return data
}

/**
 * 写载荷。{@code orgReadOnly}（有员工档案的账号）时跳过 {@code deptId} 与 {@code postIds}
 * 两个键——服务端对这类账号的组织变更 201 拒绝，客户端只做展示与不发脏字段。
 * 编辑时传入 {@code original}（回读表单）以省略未变化的组织字段（#514）。
 */
export function writeRequest(
  form: UserForm | UserRecord,
  options: UserWriteOptions = {},
): ApiRequestConfig {
  const orgReadOnly = options.orgReadOnly === true
  if (form.id) {
    return {
      method: 'put',
      url: `${SYS_USER_API}/update`,
      data: userPayload(form, { orgReadOnly, original: options.original }),
    }
  }

  return {
    method: 'post',
    url: `${SYS_USER_API}/save`,
    data: userPayload(form, { includePassword: true, orgReadOnly }),
  }
}

export function emptyForm(): UserForm {
  return {
    id: '',
    username: '',
    password: '',
    name: '',
    phone: '',
    status: 1,
    deptId: '',
    postIds: [],
  }
}

export function presentForm(record: UserRecord = {}): UserForm {
  return {
    id: record.id || '',
    username: record.username || '',
    password: '',
    name: record.name || '',
    phone: record.phone || '',
    status: record.status == null ? 1 : record.status,
    deptId: record.deptId == null ? '' : record.deptId,
    postIds: (record.postIds || []).filter((id) => id !== undefined && id !== null && id !== ''),
  }
}

/** 必填、长度与密码文案镜像 SysUserSaveRequest/Request(ADR 0034/0038/#478/#524);phone 选填。 */
export function formRules(): Record<'username' | 'password' | 'name' | 'phone', UserFormRule[]> {
  return {
    username: [requiredRule('用户名不能为空'), lengthRule(1, 20, '用户名过长')],
    password: [
      requiredRule('密码不能为空'),
      lengthRule(PASSWORD_MIN_LENGTH, PASSWORD_MAX_LENGTH, PASSWORD_LENGTH_MESSAGE),
    ],
    name: [requiredRule('姓名不能为空'), lengthRule(1, 20, '姓名过长')],
    phone: [lengthRule(1, 20, '手机号过长')],
  }
}
