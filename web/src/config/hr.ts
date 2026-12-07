import type {
  ApiRequestConfig,
  EntityId,
  HrAccountOption,
  HrEmployeeForm,
  HrEmployeeListItem,
  HrEmployeeQuery,
  HrEmployeeRecord,
  HrEmployeeStatsRecord,
  HrLeaderOption,
  HrRehireForm,
  PostRecord,
  UserOption,
} from '@/types/domain'
import { requiredRule, type RequiredRule, type RuleCallback } from './form-rules'

/**
 * 员工档案页（#377，ADR 0071）的投影、请求与校验的唯一 owner。
 *
 * <p>组织归属的唯一写入口是档案：建档/编辑/再入职提交的组织字段会同事务回写
 * {@code sys_user}，所以用户管理页对「已有档案」账号只读（client-modules 的 sys-user）。
 * 状态只有在职/离职两态，「待入职」由未来入职日期派生——派生函数一律接受 {@code today}
 * 参数，不在模块里裸读 {@code new Date()}（否则单测随日期漂移）。
 * 必填文案逐字镜像服务端 {@code vo/hr} 的请求 DTO。
 */

/** 员工档案页的按钮点：读只判页面授予，不设 hr:*:query（ADR 0071）。 */
export const HR_PERMISSIONS = {
  add: 'hr:employee:add',
  edit: 'hr:employee:edit',
  remove: 'hr:employee:remove',
  transfer: 'hr:employee:transfer',
  resign: 'hr:employee:resign',
  rehire: 'hr:employee:rehire',
  contractAdd: 'hr:contract:add',
  contractRenew: 'hr:contract:renew',
  contractTerminate: 'hr:contract:terminate',
} as const

export const HR_API = '/admin/hr'

export const EMPLOYEE_API = `${HR_API}/employee`

/** 状态三档（ADR 0071）：1 在职 / 0 离职 / 2 派生「待入职」（在职且入职日期在未来）。 */
export const EMPLOYEE_STATUS_OPTIONS = [
  { value: 1, label: '在职' },
  { value: 0, label: '离职' },
  { value: 2, label: '待入职' },
] as const

export const GENDER_OPTIONS = [
  { value: 0, label: '未知' },
  { value: 1, label: '男' },
  { value: 2, label: '女' },
] as const

/** 本地「今天」的 yyyy-MM-dd；派生判定与日期默认值共用，单测可传固定值。 */
export function todayText(now: Date = new Date()): string {
  const month = String(now.getMonth() + 1).padStart(2, '0')
  const day = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${month}-${day}`
}

/** 在职且入职日期在未来（服务端同一口径，见 HrEmployeeVo#getPendingOnboard）。 */
export function isPendingOnboard(
  record: Pick<HrEmployeeRecord, 'status' | 'hireDate'> | undefined,
  today: string = todayText(),
): boolean {
  if (!record || record.status !== 1 || !record.hireDate) return false
  return record.hireDate > today
}

/** 列表行状态文案：派生的「待入职」优先于在职/离职。 */
export function employeeStatusLabel(
  record: Pick<HrEmployeeRecord, 'status' | 'hireDate'> | undefined,
  today: string = todayText(),
): string {
  if (isPendingOnboard(record, today)) return '待入职'
  return record && record.status === 0 ? '离职' : '在职'
}

export function genderLabel(gender: number | null | undefined): string {
  return GENDER_OPTIONS.find((option) => option.value === gender)?.label || '未知'
}

export function employeeListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/${page}/${limit}`, params: searchObj }
}

export function employeeGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/get/${id}` }
}

export function employeeStatsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/stats` }
}

/** 可绑定账号：编辑时带 {@code employeeId}，把自己当前的绑定留在候选里。 */
export function employeeAccountsRequest(employeeId?: EntityId | ''): ApiRequestConfig {
  const id = employeeId === undefined || employeeId === null ? '' : String(employeeId)
  return {
    method: 'get',
    url: `${EMPLOYEE_API}/accounts`,
    params: id ? { employeeId: id } : {},
  }
}

export function employeeDeptsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/depts` }
}

export function employeePostsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/posts` }
}

export function employeeLeadersRequest(excludeId?: EntityId | ''): ApiRequestConfig {
  const id = excludeId === undefined || excludeId === null ? '' : String(excludeId)
  return {
    method: 'get',
    url: `${EMPLOYEE_API}/leaders`,
    params: id ? { excludeId: id } : {},
  }
}

export function presentEmployeeRecord(
  record: HrEmployeeRecord = {},
  today: string = todayText(),
): HrEmployeeListItem {
  return {
    id: record.id || '',
    employeeNo: record.employeeNo || '',
    userId: record.userId == null ? null : record.userId,
    username: record.username || '',
    name: record.name || '',
    phone: record.phone || '',
    gender: record.gender == null ? 0 : record.gender,
    birthday: record.birthday == null ? '' : record.birthday,
    idCard: record.idCard || '',
    emergencyContactName: record.emergencyContactName || '',
    emergencyContactPhone: record.emergencyContactPhone || '',
    deptId: record.deptId == null ? '' : record.deptId,
    deptName: record.deptName || '',
    postId: record.postId == null ? '' : record.postId,
    postName: record.postName || '',
    leaderId: record.leaderId == null ? null : record.leaderId,
    leaderName: record.leaderName || '',
    hireDate: record.hireDate == null ? '' : record.hireDate,
    leaveDate: record.leaveDate == null ? '' : record.leaveDate,
    status: record.status == null ? 1 : record.status,
    remark: record.remark || '',
    statusLabel: employeeStatusLabel(record, today),
    pendingOnboard: isPendingOnboard(record, today),
    accountBound: record.accountBound == null ? record.userId != null : record.accountBound,
    contractExpiring: record.contractExpiring === true,
  }
}

export function presentEmployeeListPage(
  page: { records?: HrEmployeeRecord[]; total?: number; pages?: number } = {},
  today: string = todayText(),
) {
  return {
    records: (page.records || []).map((record) => presentEmployeeRecord(record, today)),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

export function presentEmployeeStats(record: HrEmployeeStatsRecord = {}) {
  return {
    onboard: record.onboard == null ? 0 : record.onboard,
    pendingOnboard: record.pendingOnboard == null ? 0 : record.pendingOnboard,
    contractExpiring: record.contractExpiring == null ? 0 : record.contractExpiring,
  }
}

export function emptyEmployeeForm(): HrEmployeeForm {
  return {
    id: '',
    userId: '',
    name: '',
    phone: '',
    gender: 0,
    birthday: '',
    idCard: '',
    emergencyContactName: '',
    emergencyContactPhone: '',
    deptId: '',
    postId: '',
    leaderId: '',
    hireDate: '',
    remark: '',
  }
}

export function presentEmployeeForm(record: HrEmployeeRecord = {}): HrEmployeeForm {
  return {
    id: record.id || '',
    userId: record.userId == null ? '' : record.userId,
    name: record.name || '',
    phone: record.phone || '',
    gender: record.gender == null ? 0 : record.gender,
    birthday: record.birthday || '',
    idCard: record.idCard || '',
    emergencyContactName: record.emergencyContactName || '',
    emergencyContactPhone: record.emergencyContactPhone || '',
    deptId: record.deptId == null ? '' : record.deptId,
    postId: record.postId == null ? '' : record.postId,
    leaderId: record.leaderId == null ? '' : record.leaderId,
    hireDate: record.hireDate || '',
    remark: record.remark || '',
  }
}

function employeePayload(form: HrEmployeeForm) {
  const data: Record<string, unknown> = {
    name: form.name.trim(),
    phone: form.phone.trim(),
    gender: form.gender == null ? 0 : form.gender,
    birthday: form.birthday || null,
    idCard: form.idCard == null || !form.idCard.trim() ? null : form.idCard.trim(),
    emergencyContactName:
      form.emergencyContactName == null || !form.emergencyContactName.trim()
        ? null
        : form.emergencyContactName.trim(),
    emergencyContactPhone:
      form.emergencyContactPhone == null || !form.emergencyContactPhone.trim()
        ? null
        : form.emergencyContactPhone.trim(),
    deptId: form.deptId,
    postId: form.postId,
    leaderId: form.leaderId === '' ? null : form.leaderId,
    hireDate: form.hireDate,
    remark: form.remark == null ? '' : form.remark.trim(),
    userId: form.userId === '' ? null : form.userId,
  }
  return data
}

/** 有 id → PUT update，否则 POST save（工号由服务端生成，载荷不带 employeeNo）。 */
export function employeeWriteRequest(form: HrEmployeeForm): ApiRequestConfig {
  const data = employeePayload(form)
  if (form.id) {
    return { method: 'put', url: `${EMPLOYEE_API}/update`, data: { ...data, id: form.id } }
  }
  return { method: 'post', url: `${EMPLOYEE_API}/save`, data }
}

export function employeeRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${EMPLOYEE_API}/remove/${id}` }
}

export function emptyRehireForm(): HrRehireForm {
  return {
    hireDate: todayText(),
    deptId: '',
    postId: '',
    leaderId: '',
    remark: '',
  }
}

export function presentRehireForm(record: HrEmployeeRecord = {}): HrRehireForm {
  return {
    hireDate: todayText(),
    deptId: record.deptId == null ? '' : record.deptId,
    postId: record.postId == null ? '' : record.postId,
    leaderId: record.leaderId == null ? '' : record.leaderId,
    remark: '',
  }
}

export function employeeRehireRequest(id: EntityId, form: HrRehireForm): ApiRequestConfig {
  return {
    method: 'post',
    url: `${EMPLOYEE_API}/${id}/rehire`,
    data: {
      hireDate: form.hireDate,
      deptId: form.deptId,
      postId: form.postId,
      leaderId: form.leaderId === '' ? null : form.leaderId,
      remark: form.remark == null ? '' : form.remark.trim(),
    },
  }
}

/** 只带非空筛选：状态 0 是合法值，不能用真值判断丢成「全部」。 */
export function employeeQueryOf(query: HrEmployeeQuery = {}): Record<string, string | number> {
  const params: Record<string, string | number> = {}
  if (query.keyword && query.keyword.trim()) params.keyword = query.keyword.trim()
  if (query.deptId !== undefined && query.deptId !== null && query.deptId !== '') {
    params.deptId = query.deptId
  }
  if (query.status !== undefined && query.status !== '' && query.status !== null) {
    params.status = query.status
  }
  if (query.contractExpiring === true) params.contractExpiring = 'true'
  return params
}

/** 只带 validator 的选填规则（空值放行），与必填规则区分类型。 */
export interface OptionalRule {
  validator(rule: unknown, value: unknown, callback: RuleCallback): void
}

/** 18 位身份证：允许末位 X/x，空值不校验（服务端同口径）。 */
export function idCardRule(): OptionalRule {
  return {
    validator(_rule, value, callback) {
      const text = value == null ? '' : String(value).trim()
      if (!text) {
        callback()
        return
      }
      if (!/^\d{17}[\dXx]$/.test(text)) {
        callback(new Error('身份证号格式不正确'))
        return
      }
      callback()
    },
  }
}

/** 紧急联系人姓名与电话成对填写（服务端同文案）：两个字段共用同一条跨字段规则。 */
export function emergencyContactRule(
  readForm: () => Pick<HrEmployeeForm, 'emergencyContactName' | 'emergencyContactPhone'>,
): OptionalRule {
  return {
    validator(_rule, _value, callback) {
      const form = readForm()
      const name = form.emergencyContactName == null ? '' : form.emergencyContactName.trim()
      const phone = form.emergencyContactPhone == null ? '' : form.emergencyContactPhone.trim()
      if (Boolean(name) !== Boolean(phone)) {
        callback(new Error('紧急联系人姓名与电话必须同时填写'))
        return
      }
      callback()
    },
  }
}

/** 必填文案逐字镜像 HrEmployeeSaveRequest/UpdateRequest 的 Bean Validation 注解。 */
export function employeeFormRules(
  readForm: () => HrEmployeeForm = () => emptyEmployeeForm(),
): Record<
  | 'name'
  | 'phone'
  | 'hireDate'
  | 'deptId'
  | 'postId'
  | 'idCard'
  | 'emergencyContactName'
  | 'emergencyContactPhone',
  (RequiredRule | OptionalRule)[]
> {
  return {
    name: [requiredRule('姓名不能为空')],
    phone: [requiredRule('手机号不能为空')],
    hireDate: [requiredRule('入职日期不能为空')],
    deptId: [requiredRule('部门不能为空')],
    postId: [requiredRule('主岗位不能为空')],
    idCard: [idCardRule()],
    emergencyContactName: [emergencyContactRule(readForm)],
    emergencyContactPhone: [emergencyContactRule(readForm)],
  }
}

export function rehireFormRules(): Record<'hireDate' | 'deptId' | 'postId', RequiredRule[]> {
  return {
    hireDate: [requiredRule('入职日期不能为空')],
    deptId: [requiredRule('部门不能为空')],
    postId: [requiredRule('主岗位不能为空')],
  }
}

/** 账号下拉：服务端已排除已占用与停用账号，这里只补展示字段。 */
export function presentAccountOptions(records: HrAccountOption[] = []): HrAccountOption[] {
  return records
    .filter((record) => record.id !== undefined && record.id !== '')
    .map((record) => ({
      id: record.id as EntityId,
      username: record.username || '',
      name: record.name || '',
      label:
        record.label ||
        (record.name ? `${record.name}（${record.username || record.id}）` : record.username || ''),
    }))
}

/** 直属上级下拉：只列在职档案；标签「姓名（工号）」。 */
export function presentLeaderOptions(records: HrLeaderOption[] = []): UserOption[] {
  return records
    .filter((record) => record.id !== undefined && record.id !== '')
    .map((record) => ({
      id: record.id as EntityId,
      username: record.employeeNo || '',
      name: record.name || '',
      label: record.employeeNo ? `${record.name || ''}（${record.employeeNo}）` : record.name || '',
    }))
}

export function presentEmployeePostOptions(records: PostRecord[] = []) {
  return records
    .filter((record) => record.id !== undefined && record.id !== '')
    .map((record) => ({ id: record.id as EntityId, name: record.name || '' }))
}
