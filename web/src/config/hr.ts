import type {
  ApiRequestConfig,
  EntityId,
  HrAccountOption,
  HrContractEmployeeOption,
  HrContractForm,
  HrContractListItem,
  HrContractQuery,
  HrContractRecord,
  HrContractRenewForm,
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

/** 员工页「合同」筛选：映射到服务端的 30 天内到期 / 已到期派生筛选。 */
export const CONTRACT_FILTER_OPTIONS = [
  { value: 'expiring', label: '30 天内到期' },
  { value: 'expired', label: '已到期' },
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
    contractExpired: record.contractExpired == null ? 0 : record.contractExpired,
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
  if (query.contractExpired === true) params.contractExpired = 'true'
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

// ---------------- 劳动合同（#378，ADR 0071 §劳动合同） ----------------

export const CONTRACT_API = `${HR_API}/contract`

/** 合同类型（ADR 0071 固定枚举，不走字典）。 */
export const CONTRACT_TYPE_OPTIONS = [
  { value: 1, label: '固定期限' },
  { value: 2, label: '无固定期限' },
  { value: 3, label: '实习' },
  { value: 4, label: '劳务' },
] as const

/**
 * 合同状态筛选：前三档是落库状态，后两档是派生筛选（到期不落状态）。
 * 「30 天内到期」= status=1 且 end_date 在今天与今天+30 之间；「已到期」= status=1 且 end_date < 今天。
 */
export const CONTRACT_STATUS_OPTIONS = [
  { value: 1, label: '生效' },
  { value: 2, label: '已续签' },
  { value: 3, label: '已终止' },
  { value: 4, label: '已到期' },
  { value: 5, label: '30 天内到期' },
] as const

/** 到期角标窗口固定 30 天（ADR 0071）；与服务端同口径。 */
export const CONTRACT_EXPIRING_DAYS = 30

export function contractTypeLabel(contractType: number | null | undefined): string {
  return CONTRACT_TYPE_OPTIONS.find((option) => option.value === contractType)?.label || '未知'
}

/** 在 yyyy-MM-dd 文本上加天数（不碰时区：按 UTC 解析再做日期运算）。 */
export function addDaysText(dateText: string, days: number): string {
  const [year, month, day] = dateText.split('-').map((part) => Number(part))
  const shifted = new Date(Date.UTC(year, month - 1, day + days))
  const m = String(shifted.getUTCMonth() + 1).padStart(2, '0')
  const d = String(shifted.getUTCDate()).padStart(2, '0')
  return `${shifted.getUTCFullYear()}-${m}-${d}`
}

/** 两个 yyyy-MM-dd 之间的天数差（后者减前者）。 */
export function daysBetweenText(fromText: string, toText: string): number {
  const parse = (text: string) => {
    const [year, month, day] = text.split('-').map((part) => Number(part))
    return Date.UTC(year, month - 1, day)
  }
  return Math.round((parse(toText) - parse(fromText)) / 86400000)
}

export function isContractExpired(
  record: Pick<HrContractRecord, 'status' | 'endDate'> | undefined,
  today: string = todayText(),
): boolean {
  if (!record || record.status !== 1 || !record.endDate) return false
  return record.endDate < today
}

export function isContractExpiring(
  record: Pick<HrContractRecord, 'status' | 'endDate'> | undefined,
  today: string = todayText(),
): boolean {
  if (!record || record.status !== 1 || !record.endDate) return false
  return record.endDate >= today && record.endDate <= addDaysText(today, CONTRACT_EXPIRING_DAYS)
}

/** 派生状态文案：落库三态优先，生效态再按结束日期推「已到期 / 30 天内到期」。 */
export function contractStatusOf(
  record: Pick<HrContractRecord, 'status' | 'endDate'> | undefined,
  today: string = todayText(),
): string {
  if (!record) return '生效'
  if (record.status === 2) return '已续签'
  if (record.status === 3) return '已终止'
  if (isContractExpired(record, today)) return '已到期'
  if (isContractExpiring(record, today)) return '30 天内到期'
  return '生效'
}

/** 生效合同的剩余天数（无固定期限/非生效合同为 null）。 */
export function contractRemainingDays(
  record: Pick<HrContractRecord, 'status' | 'endDate'> | undefined,
  today: string = todayText(),
): number | null {
  if (!record || record.status !== 1 || !record.endDate) return null
  return daysBetweenText(today, record.endDate)
}

export function contractListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/${page}/${limit}`, params: searchObj }
}

export function contractGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/get/${id}` }
}

export function contractByEmployeeRequest(employeeId: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/by-employee/${employeeId}` }
}

export function contractEmployeeOptionsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/employees` }
}

export function presentContractRecord(
  record: HrContractRecord = {},
  today: string = todayText(),
): HrContractListItem {
  return {
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    employeeNo: record.employeeNo || '',
    employeeName: record.employeeName || '',
    userId: record.userId == null ? null : record.userId,
    deptId: record.deptId == null ? '' : record.deptId,
    deptName: record.deptName || '',
    contractType: record.contractType == null ? 1 : record.contractType,
    startDate: record.startDate == null ? '' : record.startDate,
    endDate: record.endDate == null ? '' : record.endDate,
    signedDate: record.signedDate == null ? '' : record.signedDate,
    status: record.status == null ? 1 : record.status,
    remark: record.remark || '',
    contractTypeLabel: contractTypeLabel(record.contractType == null ? 1 : record.contractType),
    statusLabel: contractStatusOf(record, today),
    expiring: isContractExpiring(record, today),
    expired: isContractExpired(record, today),
    remainingDays: contractRemainingDays(record, today),
  }
}

export function presentContractListPage(
  page: { records?: HrContractRecord[]; total?: number; pages?: number } = {},
  today: string = todayText(),
) {
  return {
    records: (page.records || []).map((record) => presentContractRecord(record, today)),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

export function emptyContractForm(): HrContractForm {
  return {
    employeeId: '',
    contractType: 1,
    startDate: todayText(),
    endDate: '',
    signedDate: todayText(),
    remark: '',
  }
}

export function presentContractForm(record: HrContractRecord = {}): HrContractForm {
  return {
    employeeId: record.employeeId == null ? '' : record.employeeId,
    contractType: record.contractType == null ? 1 : record.contractType,
    startDate: record.startDate || '',
    endDate: record.endDate || '',
    signedDate: record.signedDate || '',
    remark: record.remark || '',
  }
}

/** 续签表单：类型沿用旧合同，开始日期默认取旧合同结束日期的次日，结束日期留空待填。 */
export function emptyRenewForm(
  record: Pick<HrContractRecord, 'contractType' | 'endDate'> = {},
): HrContractRenewForm {
  const start = record.endDate ? addDaysText(record.endDate, 1) : todayText()
  return {
    contractType: record.contractType == null ? 1 : record.contractType,
    startDate: start,
    endDate: '',
    signedDate: todayText(),
    remark: '',
  }
}

function contractPayload(form: HrContractRequestPayload) {
  const openEnded = form.contractType === 2
  return {
    contractType: form.contractType,
    startDate: form.startDate,
    endDate: openEnded || !form.endDate ? null : form.endDate,
    signedDate: form.signedDate || null,
    remark: form.remark == null ? '' : form.remark.trim(),
  }
}

interface HrContractRequestPayload {
  contractType: number
  startDate: string
  endDate: string
  signedDate: string
  remark: string
}

export function contractSaveRequest(form: HrContractForm): ApiRequestConfig {
  return {
    method: 'post',
    url: `${CONTRACT_API}/save`,
    data: { employeeId: form.employeeId, ...contractPayload(form) },
  }
}

export function contractRenewRequest(id: EntityId, form: HrContractRenewForm): ApiRequestConfig {
  return { method: 'post', url: `${CONTRACT_API}/${id}/renew`, data: contractPayload(form) }
}

export function contractTerminateRequest(id: EntityId): ApiRequestConfig {
  return { method: 'post', url: `${CONTRACT_API}/${id}/terminate` }
}

/** 只带非空筛选：状态/类型 0 不是合法值，空串与 null 都跳过。 */
export function contractQueryOf(query: HrContractQuery = {}): Record<string, string | number> {
  const params: Record<string, string | number> = {}
  if (query.keyword && query.keyword.trim()) params.keyword = query.keyword.trim()
  if (query.deptId !== undefined && query.deptId !== null && query.deptId !== '') {
    params.deptId = query.deptId
  }
  if (
    query.contractType !== undefined &&
    query.contractType !== '' &&
    query.contractType !== null
  ) {
    params.contractType = query.contractType
  }
  if (query.status !== undefined && query.status !== '' && query.status !== null) {
    params.status = query.status
  }
  return params
}

/** 结束日期规则：无固定期限（2）不校验；其他类型必填且不早于开始日期。 */
export function contractEndDateRule(
  readForm: () => Pick<HrContractForm, 'contractType' | 'startDate' | 'endDate'>,
): OptionalRule {
  return {
    validator(_rule, value, callback) {
      const form = readForm()
      if (form.contractType === 2) {
        callback()
        return
      }
      const text = value == null ? '' : String(value).trim()
      if (!text) {
        callback(new Error('结束日期不能为空'))
        return
      }
      if (form.startDate && text < form.startDate) {
        callback(new Error('结束日期不能早于开始日期'))
        return
      }
      callback()
    },
  }
}

/** 新增合同规则：员工必选；类型与开始日期必填；结束日期按类型派生。 */
export function contractFormRules(
  readForm: () => HrContractForm = () => emptyContractForm(),
): Record<
  'employeeId' | 'contractType' | 'startDate' | 'endDate',
  (RequiredRule | OptionalRule)[]
> {
  return {
    employeeId: [requiredRule('员工档案不能为空')],
    contractType: [requiredRule('合同类型不能为空')],
    startDate: [requiredRule('开始日期不能为空')],
    endDate: [contractEndDateRule(readForm)],
  }
}

/** 续签表单规则：与新增共享类型/开始/结束日期口径（不带员工）。 */
export function contractRenewFormRules(
  readForm: () => HrContractRenewForm = () => emptyRenewForm(),
): Record<'contractType' | 'startDate' | 'endDate', (RequiredRule | OptionalRule)[]> {
  return {
    contractType: [requiredRule('合同类型不能为空')],
    startDate: [requiredRule('开始日期不能为空')],
    endDate: [
      contractEndDateRule(
        () =>
          readForm() as unknown as Pick<HrContractForm, 'contractType' | 'startDate' | 'endDate'>,
      ),
    ],
  }
}

/** 员工候选下拉：标签「姓名（工号）」，只保留有 id 的行。 */
export function presentContractEmployeeOptions(
  records: HrContractEmployeeOption[] = [],
): (HrContractEmployeeOption & { label: string })[] {
  return records
    .filter((record) => record.id !== undefined && record.id !== '')
    .map((record) => ({
      ...record,
      label: record.employeeNo ? `${record.name || ''}（${record.employeeNo}）` : record.name || '',
    }))
}
