import type {
  ApiRequestConfig,
  EntityId,
  HrAccountOption,
  HrApprovalSummaryRecord,
  HrChangeListItem,
  HrChangeQuery,
  HrChangeRecord,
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
  HrResignForm,
  HrResignListItem,
  HrResignRecord,
  HrTransferForm,
  HrTransferListItem,
  HrTransferRecord,
  PostRecord,
  UserOption,
} from '@/types/domain'
import { businessToday } from './business-date'
import {
  enumRule,
  lengthRule,
  requiredRule,
  type LengthRule,
  type RequiredRule,
  type RuleCallback,
  type ValidatorRule,
} from './form-rules'
import { randomKey } from '@/utils/random-key'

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

/**
 * 今天的 yyyy-MM-dd，按**业务日**（Asia/Shanghai）而不是浏览器本地时区（#409）。
 *
 * 服务端 `LocalDate.now()` 读的是 JVM 的 +08:00（ADR 0031），客户端跟着同一口径：
 * 浏览器在 UTC 时，业务日 00:00–08:00 两侧本地日期会比业务日早一天。
 */
export function todayText(now: Date = new Date()): string {
  return businessToday(now)
}

/**
 * 「待入职」的唯一判定：服务端算好并下发的 `pendingOnboard` 优先，缺省才按
 * `hireDate > today` 本地派生（与服务端 `HrEmployeeVo#getPendingOnboard` 同一条规则）。
 *
 * 列表行已带着服务端算好的值；客户端再按自己的时钟覆盖会造出「同一行状态标签与
 * 统计卡数字相反」（#409）：服务端业务日 12-10 说在职，浏览器 UTC 的 12-09 说待入职。
 * `today` 只在服务端没给派生值时参与判定。
 */
export function isPendingOnboard(
  record: Pick<HrEmployeeRecord, 'status' | 'hireDate' | 'pendingOnboard'> | undefined,
  today: string = todayText(),
): boolean {
  if (!record) return false
  if (typeof record.pendingOnboard === 'boolean') return record.pendingOnboard
  if (record.status !== 1 || !record.hireDate) return false
  return record.hireDate > today
}

/** 列表行状态文案：派生的「待入职」优先于在职/离职，服务端已算的值优先于本地派生。 */
export function employeeStatusLabel(
  record: Pick<HrEmployeeRecord, 'status' | 'hireDate' | 'pendingOnboard'> | undefined,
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
  return {
    method: 'get',
    url: `${EMPLOYEE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function employeeGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${EMPLOYEE_API}/get/${encodeURIComponent(String(id))}` }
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

/** 员工详情的劳动合同只读区（#513）：只判员工档案页授予并套五档范围。 */
export function employeeContractsRequest(employeeId: EntityId): ApiRequestConfig {
  return {
    method: 'get',
    url: `${EMPLOYEE_API}/${encodeURIComponent(String(employeeId))}/contracts`,
  }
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

export function presentEmployeeStatsTiles(
  stats: ReturnType<typeof presentEmployeeStats> = presentEmployeeStats(),
): { label: string; value: number }[] {
  return [
    { label: '在职', value: stats.onboard },
    { label: '待入职', value: stats.pendingOnboard },
    { label: '合同 30 天内到期', value: stats.contractExpiring },
    { label: '合同已到期', value: stats.contractExpired },
  ]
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
    // 修改时显式 null 表示清空绑定账号，省略才保留旧值（#500，服务端 userIdSpecified 语义）。
    // el-select 清空默认发出 undefined，这里与空串一并显式转 null。
    userId: form.userId == null || form.userId === '' ? null : form.userId,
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
  return { method: 'delete', url: `${EMPLOYEE_API}/remove/${encodeURIComponent(String(id))}` }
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
    url: `${EMPLOYEE_API}/${encodeURIComponent(String(id))}/rehire`,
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
  if (query.contractFilter === 'expiring' || query.contractExpiring === true) {
    params.contractExpiring = 'true'
  }
  if (query.contractFilter === 'expired' || query.contractExpired === true) {
    params.contractExpired = 'true'
  }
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

/** 生日不能晚于今天：按业务日比较（服务端 `LocalDate.now()` 同源），空值不校验。 */
export function birthdayRule(today: string = todayText()): OptionalRule {
  return {
    validator(_rule, value, callback) {
      const text = value == null ? '' : String(value).trim()
      if (!text) {
        callback()
        return
      }
      if (text > today) {
        callback(new Error('生日不能晚于今天'))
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

/**
 * 新建且选择了绑定账号时，档案姓名/手机留空由服务端从账号一次性回填（#524，ADR 0071）：
 * 本地不阻断提交；未绑定账号或编辑档案仍按服务端 DTO 必填（编辑壳 @NotBlank）。
 */
export function canBackfillFromAccount(
  form: Partial<Pick<HrEmployeeForm, 'id' | 'userId'>> = {},
): boolean {
  return !form.id && form.userId != null && form.userId !== ''
}

/** 必填文案逐字镜像 HrEmployeeSaveRequest/UpdateRequest 的 Bean Validation 注解。 */
export function employeeFormRules(
  readForm: () => HrEmployeeForm = () => emptyEmployeeForm(),
): Record<
  | 'name'
  | 'phone'
  | 'gender'
  | 'birthday'
  | 'hireDate'
  | 'deptId'
  | 'postId'
  | 'idCard'
  | 'emergencyContactName'
  | 'emergencyContactPhone'
  | 'remark',
  (RequiredRule | OptionalRule | LengthRule | ValidatorRule)[]
> {
  const backfill = canBackfillFromAccount(readForm() as Partial<HrEmployeeForm>)
  return {
    name: backfill
      ? [lengthRule(1, 20, '姓名过长')]
      : [requiredRule('姓名不能为空'), lengthRule(1, 20, '姓名过长')],
    phone: backfill
      ? [lengthRule(1, 20, '手机过长')]
      : [requiredRule('手机号不能为空'), lengthRule(1, 20, '手机过长')],
    gender: [enumRule([0, 1, 2], '性别取值不正确')],
    birthday: [birthdayRule()],
    hireDate: [requiredRule('入职日期不能为空')],
    deptId: [requiredRule('部门不能为空')],
    postId: [requiredRule('主岗位不能为空')],
    idCard: [idCardRule(), lengthRule(1, 18, '身份证号过长')],
    emergencyContactName: [emergencyContactRule(readForm), lengthRule(1, 20, '紧急联系人姓名过长')],
    emergencyContactPhone: [
      emergencyContactRule(readForm),
      lengthRule(1, 20, '紧急联系人电话过长'),
    ],
    remark: [lengthRule(1, 255, '备注过长')],
  }
}

export function rehireFormRules(): Record<
  'hireDate' | 'deptId' | 'postId' | 'remark',
  (RequiredRule | LengthRule)[]
> {
  return {
    hireDate: [requiredRule('入职日期不能为空')],
    deptId: [requiredRule('部门不能为空')],
    postId: [requiredRule('主岗位不能为空')],
    remark: [lengthRule(1, 255, '备注过长')],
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

/** 合同行标签色调（合同页与员工详情合同区共用）。 */
export function contractTagType(
  row: Pick<HrContractRecord, 'status'> & { expiring?: boolean; expired?: boolean },
): 'success' | 'warning' | 'danger' | 'info' {
  if (row.status === 2 || row.status === 3) return 'info'
  if (row.expired) return 'danger'
  if (row.expiring) return 'warning'
  return 'success'
}

/** 合同剩余天数文案：只对生效合同展示，负数按「已过期」表达。 */
export function contractRemainingText(
  record: Pick<HrContractRecord, 'status' | 'endDate'> & { remainingDays?: number | null },
  today: string = todayText(),
): string {
  const days =
    record.remainingDays == null ? contractRemainingDays(record, today) : record.remainingDays
  if (days == null) return ''
  if (days < 0) return `已过期 ${Math.abs(days)} 天`
  return `剩 ${days} 天`
}

/** 员工行状态色调（待入职 / 在职 / 离职）。 */
export function employeeStatusTagType(
  row: Pick<HrEmployeeRecord, 'status' | 'pendingOnboard'>,
): 'success' | 'warning' | 'info' {
  if (row.pendingOnboard) return 'warning'
  return row.status === 0 ? 'info' : 'success'
}

export function contractListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${CONTRACT_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function contractGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/get/${encodeURIComponent(String(id))}` }
}

export function contractByEmployeeRequest(employeeId: EntityId): ApiRequestConfig {
  return {
    method: 'get',
    url: `${CONTRACT_API}/by-employee/${encodeURIComponent(String(employeeId))}`,
  }
}

/** 合同页部门筛选树（#513）：只判合同页授予，不借道员工档案页。 */
export function contractDeptsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${CONTRACT_API}/depts` }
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
  return {
    method: 'post',
    url: `${CONTRACT_API}/${encodeURIComponent(String(id))}/renew`,
    data: contractPayload(form),
  }
}

export function contractTerminateRequest(id: EntityId): ApiRequestConfig {
  return { method: 'post', url: `${CONTRACT_API}/${encodeURIComponent(String(id))}/terminate` }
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
  'employeeId' | 'contractType' | 'startDate' | 'endDate' | 'remark',
  (RequiredRule | OptionalRule | LengthRule)[]
> {
  return {
    employeeId: [requiredRule('员工档案不能为空')],
    contractType: [requiredRule('合同类型不能为空'), enumRule([1, 2, 3, 4], '合同类型不正确')],
    startDate: [requiredRule('开始日期不能为空')],
    endDate: [contractEndDateRule(readForm)],
    remark: [lengthRule(1, 255, '备注过长')],
  }
}

/** 续签表单规则：与新增共享类型/开始/结束日期口径（不带员工）。 */
export function contractRenewFormRules(
  readForm: () => HrContractRenewForm = () => emptyRenewForm(),
): Record<
  'contractType' | 'startDate' | 'endDate' | 'remark',
  (RequiredRule | OptionalRule | LengthRule)[]
> {
  return {
    contractType: [requiredRule('合同类型不能为空'), enumRule([1, 2, 3, 4], '合同类型不正确')],
    startDate: [requiredRule('开始日期不能为空')],
    endDate: [
      contractEndDateRule(
        () =>
          readForm() as unknown as Pick<HrContractForm, 'contractType' | 'startDate' | 'endDate'>,
      ),
    ],
    remark: [lengthRule(1, 255, '备注过长')],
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

// ---------------- 人事单据：调岗单 / 离职单 / 异动台账（#379，ADR 0071） ----------------

export const TRANSFER_API = `${HR_API}/transfer`

export const RESIGN_API = `${HR_API}/resign`

export const CHANGE_API = `${HR_API}/change`

/** 单据状态五档（ADR 0071/0075）：0 草稿 / 1 审批中 / 2 通过 / -1 拒绝 / -2 撤回。 */
export const APPLY_STATUS_OPTIONS = [
  { value: 0, label: '草稿' },
  { value: 1, label: '审批中' },
  { value: 2, label: '通过' },
  { value: -1, label: '拒绝' },
  { value: -2, label: '撤回' },
] as const

/** 异动类型四档（ADR 0071 §异动）：1 入职 / 2 调岗 / 3 离职 / 9 其他。 */
export const CHANGE_TYPE_OPTIONS = [
  { value: 1, label: '入职' },
  { value: 2, label: '调岗' },
  { value: 3, label: '离职' },
  { value: 9, label: '其他' },
] as const

export function applyStatusLabel(status: number | null | undefined): string {
  return APPLY_STATUS_OPTIONS.find((option) => option.value === status)?.label || '草稿'
}

export function applyStatusTagType(
  status: number | null | undefined,
): 'success' | 'warning' | 'info' | 'danger' | 'primary' {
  if (status === 1) return 'primary'
  if (status === 2) return 'success'
  if (status === -1) return 'danger'
  if (status === -2) return 'warning'
  return 'info'
}

/** 草稿/拒绝/撤回可改可重提；审批中与通过锁定（与服务端同口径）。 */
export function applyEditable(status: number | null | undefined): boolean {
  return status === 0 || status === -1 || status === -2
}

/** 仅草稿可删（#379）：拒绝/撤回只能编辑重提，不能删除单据。 */
export function applyDeletable(status: number | null | undefined): boolean {
  return status === 0
}

export function changeTypeLabel(changeType: number | null | undefined): string {
  return CHANGE_TYPE_OPTIONS.find((option) => option.value === changeType)?.label || '其他'
}

export function changeTypeTagType(
  changeType: number | null | undefined,
): 'success' | 'warning' | 'info' | 'primary' {
  if (changeType === 1) return 'success'
  if (changeType === 2) return 'primary'
  if (changeType === 3) return 'warning'
  return 'info'
}

/** 提交标识（同单据同键重放返回原审批）：带 `hr-` 前缀的密码学随机源，长度 ≤ 64。 */
export function newIdempotencyKey(): string {
  return randomKey('hr')
}

function approvalOf(record: { approval?: HrApprovalSummaryRecord | null }) {
  return record.approval || null
}

// -------- 调岗单 --------

export function transferByEmployeeRequest(
  employeeId: EntityId,
  query: { status?: '' | number } = {},
): ApiRequestConfig {
  const params: Record<string, string | number> = {}
  if (query.status !== undefined && query.status !== '' && query.status !== null) {
    params.status = query.status
  }
  return {
    method: 'get',
    url: `${TRANSFER_API}/by-employee/${encodeURIComponent(String(employeeId))}`,
    params,
  }
}

export function transferGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${TRANSFER_API}/get/${encodeURIComponent(String(id))}` }
}

function transferPayload(form: HrTransferForm) {
  return {
    employeeId: form.employeeId,
    newDeptId: form.newDeptId,
    newPostId: form.newPostId,
    effectiveDate: form.effectiveDate,
    reason: form.reason == null ? '' : form.reason.trim(),
  }
}

export function transferSaveRequest(form: HrTransferForm): ApiRequestConfig {
  return { method: 'post', url: `${TRANSFER_API}/save`, data: transferPayload(form) }
}

export function transferUpdateRequest(form: HrTransferForm): ApiRequestConfig {
  return {
    method: 'put',
    url: `${TRANSFER_API}/update`,
    data: { id: form.id, ...transferPayload(form) },
  }
}

export function transferRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${TRANSFER_API}/remove/${encodeURIComponent(String(id))}` }
}

export function transferSubmitRequest(id: EntityId, idempotencyKey: string): ApiRequestConfig {
  return {
    method: 'post',
    url: `${TRANSFER_API}/${encodeURIComponent(String(id))}/submit`,
    data: { idempotencyKey },
  }
}

/** 「变更前 → 变更后」一行；缺失侧留空，不拼「undefined」。 */
export function transferDetailText(
  record: Pick<HrTransferRecord, 'deptName' | 'postName' | 'newDeptName' | 'newPostName'> = {},
): string {
  const from = [record.deptName || '', record.postName || ''].filter(Boolean).join(' / ')
  const to = [record.newDeptName || '', record.newPostName || ''].filter(Boolean).join(' / ')
  return `${from} → ${to}`
}

export function presentTransferRecord(record: HrTransferRecord = {}): HrTransferListItem {
  const status = record.status == null ? 0 : record.status
  const editable = applyEditable(status)
  return {
    ...record,
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    employeeNo: record.employeeNo || '',
    employeeName: record.employeeName || '',
    userId: record.userId == null ? null : record.userId,
    deptId: record.deptId == null ? '' : record.deptId,
    deptName: record.deptName || '',
    postName: record.postName || '',
    newDeptId: record.newDeptId == null ? '' : record.newDeptId,
    newDeptName: record.newDeptName || '',
    newPostId: record.newPostId == null ? '' : record.newPostId,
    newPostName: record.newPostName || '',
    effectiveDate: record.effectiveDate == null ? '' : record.effectiveDate,
    reason: record.reason || '',
    status,
    statusLabel: applyStatusLabel(status),
    statusTagType: applyStatusTagType(status),
    editable,
    submittable: editable,
    canDelete: applyDeletable(status),
    detailText: transferDetailText(record),
    approval: approvalOf(record),
  }
}

export function presentTransferList(records: HrTransferRecord[] = []): HrTransferListItem[] {
  return records.map(presentTransferRecord)
}

export function emptyTransferForm(employeeId: EntityId | '' = ''): HrTransferForm {
  return {
    employeeId,
    newDeptId: '',
    newPostId: '',
    effectiveDate: todayText(),
    reason: '',
  }
}

export function presentTransferForm(record: HrTransferRecord = {}): HrTransferForm {
  return {
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    newDeptId: record.newDeptId == null ? '' : record.newDeptId,
    newPostId: record.newPostId == null ? '' : record.newPostId,
    effectiveDate: record.effectiveDate || todayText(),
    reason: record.reason || '',
  }
}

/** 必填文案逐字镜像 HrTransferRequest 的 Bean Validation 注解。 */
export function transferFormRules(): Record<
  'employeeId' | 'newDeptId' | 'newPostId' | 'effectiveDate' | 'reason',
  (RequiredRule | LengthRule)[]
> {
  return {
    employeeId: [requiredRule('员工档案不能为空')],
    newDeptId: [requiredRule('新部门不能为空')],
    newPostId: [requiredRule('新岗位不能为空')],
    effectiveDate: [requiredRule('生效日期不能为空')],
    reason: [lengthRule(1, 255, '原因过长')],
  }
}

// -------- 离职单 --------

export function resignByEmployeeRequest(
  employeeId: EntityId,
  query: { status?: '' | number } = {},
): ApiRequestConfig {
  const params: Record<string, string | number> = {}
  if (query.status !== undefined && query.status !== '' && query.status !== null) {
    params.status = query.status
  }
  return {
    method: 'get',
    url: `${RESIGN_API}/by-employee/${encodeURIComponent(String(employeeId))}`,
    params,
  }
}

export function resignGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${RESIGN_API}/get/${encodeURIComponent(String(id))}` }
}

function resignPayload(form: HrResignForm) {
  return {
    employeeId: form.employeeId,
    leaveDate: form.leaveDate,
    reasonCode: form.reasonCode,
    handoverNote: form.handoverNote == null ? '' : form.handoverNote.trim(),
  }
}

export function resignSaveRequest(form: HrResignForm): ApiRequestConfig {
  return { method: 'post', url: `${RESIGN_API}/save`, data: resignPayload(form) }
}

export function resignUpdateRequest(form: HrResignForm): ApiRequestConfig {
  return {
    method: 'put',
    url: `${RESIGN_API}/update`,
    data: { id: form.id, ...resignPayload(form) },
  }
}

export function resignRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${RESIGN_API}/remove/${encodeURIComponent(String(id))}` }
}

export function resignSubmitRequest(id: EntityId, idempotencyKey: string): ApiRequestConfig {
  return {
    method: 'post',
    url: `${RESIGN_API}/${encodeURIComponent(String(id))}/submit`,
    data: { idempotencyKey },
  }
}

/** 「原因 离职，日期」一行；标签缺失时回退代码。 */
export function resignDetailText(
  record: Pick<HrResignRecord, 'reasonCode' | 'reasonLabel' | 'leaveDate'> = {},
): string {
  const reason = record.reasonLabel || record.reasonCode || ''
  const date = record.leaveDate || ''
  return [reason ? `${reason} 离职` : '', date].filter(Boolean).join('，')
}

export function presentResignRecord(record: HrResignRecord = {}): HrResignListItem {
  const status = record.status == null ? 0 : record.status
  const editable = applyEditable(status)
  return {
    ...record,
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    employeeNo: record.employeeNo || '',
    employeeName: record.employeeName || '',
    userId: record.userId == null ? null : record.userId,
    deptId: record.deptId == null ? '' : record.deptId,
    deptName: record.deptName || '',
    leaveDate: record.leaveDate == null ? '' : record.leaveDate,
    reasonCode: record.reasonCode == null ? '' : record.reasonCode,
    reasonLabel: record.reasonLabel == null ? '' : record.reasonLabel,
    handoverNote: record.handoverNote || '',
    status,
    statusLabel: applyStatusLabel(status),
    statusTagType: applyStatusTagType(status),
    editable,
    submittable: editable,
    canDelete: applyDeletable(status),
    detailText: resignDetailText(record),
    approval: approvalOf(record),
  }
}

export function presentResignList(records: HrResignRecord[] = []): HrResignListItem[] {
  return records.map(presentResignRecord)
}

export function emptyResignForm(employeeId: EntityId | '' = ''): HrResignForm {
  return {
    employeeId,
    leaveDate: todayText(),
    reasonCode: '',
    handoverNote: '',
  }
}

export function presentResignForm(record: HrResignRecord = {}): HrResignForm {
  return {
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    leaveDate: record.leaveDate || todayText(),
    reasonCode: record.reasonCode == null ? '' : record.reasonCode,
    handoverNote: record.handoverNote || '',
  }
}

/** 必填文案逐字镜像 HrResignRequest：离职日期必填、原因必选（服务端「离职原因不能为空」）。 */
export function resignFormRules(): Record<
  'employeeId' | 'leaveDate' | 'reasonCode' | 'handoverNote',
  (RequiredRule | LengthRule)[]
> {
  return {
    employeeId: [requiredRule('员工档案不能为空')],
    leaveDate: [requiredRule('离职日期不能为空')],
    reasonCode: [requiredRule('离职原因不能为空'), lengthRule(1, 64, '离职原因过长')],
    handoverNote: [lengthRule(1, 500, '交接说明过长')],
  }
}

// -------- 异动台账（只读） --------

export function changeListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${CHANGE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

/** 异动页部门筛选树（#513）：只判异动页授予，不借道员工档案页。 */
export function changeDeptsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${CHANGE_API}/depts` }
}

/** 只带非空筛选：类型 0 不是合法值，但显式 1/2/3/9 与日期要原样带上。 */
export function changeQueryOf(query: HrChangeQuery = {}): Record<string, string | number> {
  const params: Record<string, string | number> = {}
  if (query.keyword && query.keyword.trim()) params.keyword = query.keyword.trim()
  if (query.changeType !== undefined && query.changeType !== '' && query.changeType !== null) {
    params.changeType = query.changeType
  }
  if (query.deptId !== undefined && query.deptId !== null && query.deptId !== '') {
    params.deptId = query.deptId
  }
  if (query.beginDate) params.beginDate = query.beginDate
  if (query.endDate) params.endDate = query.endDate
  return params
}

function sideText(
  deptName: string | null | undefined,
  postName: string | null | undefined,
): string {
  return [deptName || '', postName || ''].filter(Boolean).join(' / ')
}

/** 来源单据文案：调岗单/离职单 #id；入职与其他无来源单据为「—」。 */
export function changeSourceText(
  record: Pick<HrChangeRecord, 'businessType' | 'businessId'> = {},
): string {
  if (record.businessType === 'hr.transfer' && record.businessId != null) {
    return `调岗单 #${record.businessId}`
  }
  if (record.businessType === 'hr.resign' && record.businessId != null) {
    return `离职单 #${record.businessId}`
  }
  return '—'
}

export function presentChangeRecord(record: HrChangeRecord = {}): HrChangeListItem {
  return {
    ...record,
    id: record.id || '',
    employeeId: record.employeeId == null ? '' : record.employeeId,
    employeeNo: record.employeeNo || '',
    employeeName: record.employeeName || '',
    userId: record.userId == null ? null : record.userId,
    changeType: record.changeType == null ? 9 : record.changeType,
    changeTypeLabel: changeTypeLabel(record.changeType),
    changeTypeTagType: changeTypeTagType(record.changeType),
    oldDeptName: record.oldDeptName || '',
    deptName: record.deptName || '',
    oldPostName: record.oldPostName || '',
    postName: record.postName || '',
    effectiveDate: record.effectiveDate == null ? '' : record.effectiveDate,
    businessType: record.businessType || '',
    operatorName: record.operatorName || '',
    reason: record.reason || '',
    fromText: sideText(record.oldDeptName, record.oldPostName),
    toText: sideText(record.deptName, record.postName),
    sourceText: changeSourceText(record),
  }
}

export function presentChangeListPage(
  page: { records?: HrChangeRecord[]; total?: number; pages?: number } = {},
) {
  return {
    records: (page.records || []).map(presentChangeRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}
