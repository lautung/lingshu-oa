import type {
  ApiRequestConfig,
  EntityId,
  ExpenseClaimForm,
  ExpenseClaimListItem,
  ExpenseClaimRecord,
  ExpenseInvoiceForm,
  ExpenseItemForm,
  ExpenseLedgerRecord,
  ExpenseStatSummaryRecord,
} from '@/types/domain'

import { businessToday } from './business-date'
import { lengthRule, type LengthRule } from './form-rules'

/**
 * 我的报销单（#384，ADR 0072）的投影、请求与校验的唯一 owner。
 *
 * <p>金额真相是明细之和：页面只显示服务端重算的 {@code totalAmount}，前端求和仅用于
 * 「报销合计 vs 发票合计」差额提示（不阻断提交）。状态文案是报销域自己的（ADR 0066），
 * 派生函数一律接受调用方传入的金额/状态，不裸读环境。
 */

/** 报销域状态文案（ADR 0072）：0 草稿 / 1 审批中 / 2 已通过 / -1 已拒绝 / -2 已撤回。 */
export const EXPENSE_STATUS_OPTIONS = [
  { value: 0, label: '草稿', tagType: 'info' as const },
  { value: 1, label: '审批中', tagType: 'warning' as const },
  { value: 2, label: '已通过', tagType: 'success' as const },
  { value: -1, label: '已拒绝', tagType: 'danger' as const },
  { value: -2, label: '已撤回', tagType: 'danger' as const },
] as const

export const EXPENSE_API = '/admin/expense'
export const MY_EXPENSE_API = `${EXPENSE_API}/my`
export const EXPENSE_TYPE_DICT = 'expense_type'

/** 服务端规则镜像（#504，低 228-4）：明细/发票条数、金额与字段长度上限。 */
export const MAX_ITEMS = 50
export const MAX_INVOICES = 50
export const MAX_AMOUNT = 999999999999.99
export const MAX_REASON_LENGTH = 255
export const MAX_DESCRIPTION_LENGTH = 255
export const MAX_INVOICE_REMARK_LENGTH = 255
export const MAX_INVOICE_NO_LENGTH = 64
export const MAX_INVOICE_CODE_LENGTH = 64

/** 仅草稿可删（ADR 0072）；草稿/拒绝/撤回可编辑。 */
export function isExpenseEditable(status: number | undefined): boolean {
  return status === 0 || status === -1 || status === -2
}

export function isExpenseDeletable(status: number | undefined): boolean {
  return status === 0
}

/** 状态 → 文案与标签色（未知档回退「未知」，不抛）。 */
export function expenseStatusOf(status: number | undefined): {
  label: string
  tagType: 'success' | 'warning' | 'info' | 'primary' | 'danger'
} {
  const match = EXPENSE_STATUS_OPTIONS.find((option) => option.value === status)
  return match ? { label: match.label, tagType: match.tagType } : { label: '未知', tagType: 'info' }
}

/** 金额格式化：两位小数 + 千分位；空值显示 0.00。 */
export function formatAmount(value: number | null | undefined): string {
  const amount = typeof value === 'number' && Number.isFinite(value) ? value : 0
  return amount.toFixed(2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
}

/** 明细之和（前端提示用；服务端仍是唯一真相）。 */
export function sumItems(items: readonly ExpenseItemForm[] | undefined): number {
  if (!items?.length) return 0
  return items.reduce((total, item) => total + (Number(item.amount) || 0), 0)
}

/** 发票票面之和（前端提示用）。 */
export function sumInvoices(invoices: readonly ExpenseInvoiceForm[] | undefined): number {
  if (!invoices?.length) return 0
  return invoices.reduce((total, invoice) => total + (Number(invoice.amount) || 0), 0)
}

/** 差额提示文案：「报销合计 vs 发票合计」只提示不阻断（ADR 0072）。 */
export function invoiceDiffText(itemsTotal: number, invoicesTotal: number): string {
  const diff = Number((itemsTotal - invoicesTotal).toFixed(2))
  if (diff === 0) return '发票合计与报销合计一致'
  if (diff > 0) return `报销比发票多 ${formatAmount(diff)} 元`
  return `报销比发票少 ${formatAmount(-diff)} 元`
}

/** 列表行投影：补状态文案、金额与差额提示（列表工厂按单条 record 调用）。 */
export function presentClaimRow(record: ExpenseClaimRecord): ExpenseClaimListItem {
  const status = expenseStatusOf(record.status)
  const itemsTotal = Number(record.totalAmount) || 0
  const invoicesTotal = Number(record.invoiceTotal) || 0
  return {
    ...record,
    statusLabel: status.label,
    statusTagType: status.tagType,
    totalText: formatAmount(itemsTotal),
    invoiceDiffText: invoiceDiffText(itemsTotal, invoicesTotal),
  }
}

/** 整表投影（页面把读结果一次性映射时用）。 */
export function presentClaimList(records: readonly ExpenseClaimRecord[]): ExpenseClaimListItem[] {
  return records.map(presentClaimRow)
}

/** 我的报销单分页请求。 */
export function myClaimListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${MY_EXPENSE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function myClaimGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${MY_EXPENSE_API}/${encodeURIComponent(String(id))}` }
}

export function myClaimSaveRequest(form: ExpenseClaimForm): ApiRequestConfig {
  return { method: 'post', url: `${MY_EXPENSE_API}/save`, data: claimPayload(form) }
}

export function myClaimUpdateRequest(form: ExpenseClaimForm): ApiRequestConfig {
  return { method: 'put', url: `${MY_EXPENSE_API}/update`, data: claimPayload(form) }
}

export function myClaimRemoveRequest(id: EntityId): ApiRequestConfig {
  return { method: 'delete', url: `${MY_EXPENSE_API}/remove/${encodeURIComponent(String(id))}` }
}

/**
 * 明细 `invoiceRef` → 发票 `id` 的重编号：提交前把编辑态的下标映射回真实载荷里的下标。
 *
 * <p>发票必须带 `id`：服务端按 id 增量合并（ADR 0072），缺 id 的行会被当成新行、
 * 原有行则整批判为「请求里没出现」而软删——附件挂在发票行上，一次普通保存就会
 * 把已上传的发票文件全部清掉。
 */
export function claimPayload(form: ExpenseClaimForm): Record<string, unknown> {
  return {
    id: form.id || undefined,
    reason: form.reason?.trim() || undefined,
    items: (form.items || []).map((item) => ({
      expenseDate: item.expenseDate,
      expenseType: item.expenseType,
      amount: item.amount,
      description: item.description?.trim() || undefined,
      invoiceRef:
        item.invoiceRef === null || item.invoiceRef === undefined ? undefined : item.invoiceRef,
    })),
    invoices: (form.invoices || []).map((invoice) => ({
      id: invoice.id || undefined,
      invoiceNo: invoice.invoiceNo?.trim() || undefined,
      invoiceCode: invoice.invoiceCode?.trim() || undefined,
      amount: invoice.amount ?? undefined,
      invoiceDate: invoice.invoiceDate ?? undefined,
      remark: invoice.remark?.trim() || undefined,
    })),
  }
}

/** 服务端详情 → 编辑态表单（invoiceId 映射回 invoices 下标）。 */
export function claimToForm(record: ExpenseClaimRecord): ExpenseClaimForm {
  const invoices = (record.invoices || []).map<ExpenseInvoiceForm>((invoice) => ({
    id: invoice.id,
    invoiceNo: invoice.invoiceNo ?? '',
    invoiceCode: invoice.invoiceCode ?? '',
    amount: invoice.amount ?? null,
    invoiceDate: invoice.invoiceDate ?? null,
    remark: invoice.remark ?? '',
  }))
  const indexOfInvoice = new Map<EntityId, number>()
  invoices.forEach((invoice, index) => {
    if (invoice.id) indexOfInvoice.set(invoice.id, index)
  })
  const items = (record.items || []).map<ExpenseItemForm>((item) => ({
    id: item.id,
    expenseDate: item.expenseDate,
    expenseType: item.expenseType,
    amount: item.amount,
    description: item.description ?? '',
    invoiceRef: item.invoiceId != null ? (indexOfInvoice.get(item.invoiceId) ?? null) : null,
  }))
  return { id: record.id, reason: record.reason ?? '', items, invoices }
}

/**
 * 空明细：发生日期默认取业务日（`businessToday()`，Asia/Shanghai，#409）。
 *
 * 「新建明细」的默认值与「空表单里的那条明细」必须同源：两处各自拼一遍字面量时，
 * 改默认日期要改两个地方，漏一处就又回到浏览器本地日。
 */
export function emptyClaimItem(today: string = businessToday()): ExpenseItemForm {
  return { expenseDate: today, expenseType: '', amount: null, description: '', invoiceRef: null }
}

/**
 * 空表单：一条空明细，无发票。
 *
 * `today` 缺省取业务日（`businessToday()`，Asia/Shanghai，#409）：服务端按
 * `LocalDate.now()` 拒绝「发生日期晚于今天」，浏览器在 +08 以东时本地「今天」会
 * 比业务日早一天，预填就撞 201「费用发生日期不合法」。
 */
export function emptyClaimForm(today: string = businessToday()): ExpenseClaimForm {
  return { reason: '', items: [emptyClaimItem(today)], invoices: [] }
}

/** 数值的小数位数（兼容科学计数法），用于镜像服务端两位小数约束。 */
function decimalPlaces(value: number): number {
  const text = String(value).toLowerCase()
  const [mantissa, exponentText] = text.split('e')
  const fraction = mantissa.split('.')[1]?.length ?? 0
  const exponent = exponentText ? Number(exponentText) : 0
  return Math.max(0, fraction - exponent)
}

/** 明细金额：必填、> 0、最多两位小数、不超上限（镜像 ExpenseClaimItemRequest 文案）。 */
export function itemAmountRule(): LengthRule {
  return {
    validator(_rule, value, callback) {
      if (value == null || value === '') {
        callback(new Error('费用金额必须大于 0'))
        return
      }
      const amount = Number(value)
      if (Number.isNaN(amount) || amount <= 0) {
        callback(new Error('费用金额必须大于 0'))
        return
      }
      if (amount > MAX_AMOUNT) {
        callback(new Error('费用金额超出上限'))
        return
      }
      if (decimalPlaces(amount) > 2) {
        callback(new Error('费用金额最多两位小数'))
        return
      }
      callback()
    },
  }
}

/** 发票金额：选填、非负、最多两位小数、不超上限（镜像 ExpenseInvoiceRequest 文案）。 */
export function invoiceAmountRule(): LengthRule {
  return {
    validator(_rule, value, callback) {
      if (value == null || value === '') {
        callback()
        return
      }
      const amount = Number(value)
      if (Number.isNaN(amount) || amount < 0) {
        callback(new Error('发票金额不能为负数'))
        return
      }
      if (amount > MAX_AMOUNT) {
        callback(new Error('发票金额超出上限'))
        return
      }
      if (decimalPlaces(amount) > 2) {
        callback(new Error('发票金额最多两位小数'))
        return
      }
      callback()
    },
  }
}

/** 事由长度（≤255）：镜像 ExpenseClaimSaveRequest/UpdateRequest 的 @Size 文案。 */
export function claimReasonRule(): LengthRule {
  return lengthRule(1, MAX_REASON_LENGTH, '事由不能超过 255 个字符')
}

/** 明细说明长度（≤255）：镜像 ExpenseClaimItemRequest 的 @Size 文案。 */
export function itemDescriptionRule(): LengthRule {
  return lengthRule(1, MAX_DESCRIPTION_LENGTH, '费用说明不能超过 255 个字符')
}

/** 发票号长度（≤64）：镜像 ExpenseInvoiceRequest 的 @Size 文案。 */
export function invoiceNoRule(): LengthRule {
  return lengthRule(1, MAX_INVOICE_NO_LENGTH, '发票号不能超过 64 个字符')
}

/** 发票代码长度（≤64）：镜像 ExpenseInvoiceRequest 的 @Size 文案。 */
export function invoiceCodeRule(): LengthRule {
  return lengthRule(1, MAX_INVOICE_CODE_LENGTH, '发票代码不能超过 64 个字符')
}

/** 发票备注长度（≤255）：镜像 ExpenseInvoiceRequest 的 @Size 文案。 */
export function invoiceRemarkRule(): LengthRule {
  return lengthRule(1, MAX_INVOICE_REMARK_LENGTH, '发票备注不能超过 255 个字符')
}

/** 报销单表单规则（reason 挂 el-form；明细/发票逐行规则在各自 *FormRules 里）。 */
export function claimFormRules(): Record<'reason', LengthRule[]> {
  return { reason: [claimReasonRule()] }
}

export function itemFormRules(): Record<'amount' | 'description', LengthRule[]> {
  return {
    amount: [itemAmountRule()],
    description: [itemDescriptionRule()],
  }
}

export function invoiceFormRules(): Record<
  'invoiceNo' | 'invoiceCode' | 'amount' | 'remark',
  LengthRule[]
> {
  return {
    invoiceNo: [invoiceNoRule()],
    invoiceCode: [invoiceCodeRule()],
    amount: [invoiceAmountRule()],
    remark: [invoiceRemarkRule()],
  }
}

/** 费用明细条数上限提示（条数超过上限时；镜像服务端 @Size / validate 文案）。 */
export function itemCountLimitMessage(count: number): string | undefined {
  return count > MAX_ITEMS ? `费用明细不能超过 ${MAX_ITEMS} 条` : undefined
}

/** 发票条数上限提示（条数超过上限时；镜像服务端 @Size / validate 文案）。 */
export function invoiceCountLimitMessage(count: number): string | undefined {
  return count > MAX_INVOICES ? `发票不能超过 ${MAX_INVOICES} 条` : undefined
}

/** 明细与发票条数上限提示（镜像服务端 @Size / validate 文案）。 */
export function claimCountLimitMessage(
  form: Pick<ExpenseClaimForm, 'items' | 'invoices'>,
): string | undefined {
  return (
    itemCountLimitMessage(form.items?.length ?? 0) ??
    invoiceCountLimitMessage(form.invoices?.length ?? 0)
  )
}

/** 报销合计上限（明细之和 > 999999999999.99）：镜像服务端「报销合计超出上限」。 */
export function claimTotalLimitMessage(form: Pick<ExpenseClaimForm, 'items'>): string | undefined {
  if (Math.round(sumItems(form.items) * 100) > Math.round(MAX_AMOUNT * 100)) {
    return '报销合计超出上限'
  }
  return undefined
}

/** 发票业务附件下载凭证（#383 端口）：POST 预签名，返回 downloadUrl。 */
export function myClaimDownloadRequest(
  invoiceId: EntityId,
  attachmentId: EntityId,
): ApiRequestConfig {
  return {
    method: 'post',
    url: `/admin/attachments/businesses/expense.invoice/${encodeURIComponent(String(invoiceId))}/${encodeURIComponent(String(attachmentId))}/download-url`,
  }
}

/** 发票附件的业务键（ADR 0072）：附件挂在发票行上，随单据状态冻结。 */
export const INVOICE_ATTACHMENT_BUSINESS_TYPE = 'expense.invoice'

/** 某张发票上已确认的附件清单（本人可编辑态才可写，服务端端口判权）。 */
export function invoiceAttachmentListRequest(invoiceId: EntityId): ApiRequestConfig {
  return {
    method: 'get',
    url: `/admin/attachments/businesses/${INVOICE_ATTACHMENT_BUSINESS_TYPE}/${encodeURIComponent(String(invoiceId))}`,
  }
}

/** 移除发票附件（软删元数据，对象按引用计数提交后清理）。 */
export function invoiceAttachmentRemoveRequest(
  invoiceId: EntityId,
  attachmentId: EntityId,
): ApiRequestConfig {
  return {
    method: 'delete',
    url: `/admin/attachments/businesses/${INVOICE_ATTACHMENT_BUSINESS_TYPE}/${encodeURIComponent(String(invoiceId))}/${encodeURIComponent(String(attachmentId))}`,
  }
}

/** 发票附件直传登记：业务键与草稿/审批互斥（服务端校验），故不带 draftId。 */
export function invoiceAttachmentUploadRequest(input: {
  invoiceId: EntityId
  fileName: string
  contentType: string
  sizeBytes: number
}): ApiRequestConfig {
  return {
    method: 'post',
    url: '/admin/attachments/uploads',
    data: {
      businessType: INVOICE_ATTACHMENT_BUSINESS_TYPE,
      businessId: input.invoiceId,
      fileName: input.fileName,
      contentType: input.contentType,
      sizeBytes: input.sizeBytes,
    },
  }
}

/** 直传确认：转永久对象并置 ATTACHED（业务附件不进 pending 的 24 小时清理）。 */
export function invoiceAttachmentCompleteRequest(attachmentId: EntityId): ApiRequestConfig {
  return {
    method: 'post',
    url: `/admin/attachments/${encodeURIComponent(String(attachmentId))}/complete`,
  }
}

/** 提交（发起审批）：客户端每次尝试生成新幂等键（#385）。 */
export function myClaimSubmitRequest(id: EntityId, idempotencyKey: string): ApiRequestConfig {
  return {
    method: 'post',
    url: `${MY_EXPENSE_API}/${encodeURIComponent(String(id))}/submit`,
    data: { idempotencyKey },
  }
}

/** 新一轮提交标识：crypto.randomUUID 不可用时退回时间戳 + 随机串。 */
export function newSubmitKey(): string {
  const cryptoRef = globalThis.crypto
  if (cryptoRef && typeof cryptoRef.randomUUID === 'function') return cryptoRef.randomUUID()
  return `exp-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

/** 是否可提交（草稿/拒绝/撤回）。 */
export function isExpenseSubmittable(status: number | undefined): boolean {
  return status === 0 || status === -1 || status === -2
}

// ---------------------------------------------------------------------------
// 后台台账与统计（#386，ADR 0072）
// ---------------------------------------------------------------------------

/** 台账页按钮点（付款登记/撤销）。 */
export const EXPENSE_PERMISSIONS = {
  pay: 'expense:claim:pay',
} as const

export const EXPENSE_LEDGER_API = `${EXPENSE_API}/ledger`
export const EXPENSE_STAT_API = `${EXPENSE_API}/stat`

export interface ExpenseLedgerQuery {
  status?: '' | number
  expenseType?: string
  beginDate?: string
  endDate?: string
  applicantId?: EntityId | ''
  deptId?: EntityId | ''
  payStatus?: '' | number
  [key: string]: string | number | undefined
}

export function ledgerListRequest(
  page: number,
  limit: number,
  searchObj: Record<string, string | number> = {},
): ApiRequestConfig {
  return {
    method: 'get',
    url: `${EXPENSE_LEDGER_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
    params: searchObj,
  }
}

export function ledgerGetRequest(id: EntityId): ApiRequestConfig {
  return { method: 'get', url: `${EXPENSE_LEDGER_API}/get/${encodeURIComponent(String(id))}` }
}

/** 台账部门筛选下拉：报销域自己的只读端点（只判台账页授予，不借道部门管理页）。 */
export function ledgerDeptsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${EXPENSE_LEDGER_API}/depts` }
}

export function ledgerPayRequest(id: EntityId): ApiRequestConfig {
  return { method: 'post', url: `${EXPENSE_LEDGER_API}/${encodeURIComponent(String(id))}/pay` }
}

export function ledgerUnpayRequest(id: EntityId): ApiRequestConfig {
  return { method: 'post', url: `${EXPENSE_LEDGER_API}/${encodeURIComponent(String(id))}/unpay` }
}

export function statSummaryRequest(params: Record<string, string | number> = {}): ApiRequestConfig {
  return { method: 'get', url: `${EXPENSE_STAT_API}/summary`, params }
}

/**
 * 统计页的部门筛选下拉（#398）：走统计页自己的端点。
 *
 * <p>原先复用 `ledgerDeptsRequest()`（挂台账页授予），只授统计页的角色一打开页面就 205。
 */
export function statDeptsRequest(): ApiRequestConfig {
  return { method: 'get', url: `${EXPENSE_STAT_API}/depts` }
}

export function statMonthlyRequest(params: Record<string, string | number> = {}): ApiRequestConfig {
  return { method: 'get', url: `${EXPENSE_STAT_API}/monthly`, params }
}

/** 台账查询 → 请求参数（空值剔除，部门/申请人空串不传）。 */
export function ledgerQueryParams(query: ExpenseLedgerQuery): Record<string, string | number> {
  const params: Record<string, string | number> = {}
  for (const [key, value] of Object.entries(query || {})) {
    if (value === '' || value === undefined || value === null) continue
    params[key] = value as string | number
  }
  return params
}

/** 台账行投影：状态文案、付款状态文案与金额。 */
export interface ExpenseLedgerRow extends ExpenseLedgerRecord {
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'info' | 'primary' | 'danger'
  totalText: string
  payStatusLabel: string
}

export function presentLedgerRow(record: ExpenseLedgerRecord): ExpenseLedgerRow {
  const status = expenseStatusOf(record.status)
  return {
    ...record,
    statusLabel: status.label,
    statusTagType: status.tagType,
    totalText: formatAmount(Number(record.totalAmount) || 0),
    payStatusLabel: record.payStatus === 1 ? '已付款' : '未付款',
  }
}

/** 汇总卡展示文案。 */
export function presentSummary(summary: ExpenseStatSummaryRecord | null): {
  monthText: string
  yearText: string
  unpaidText: string
} {
  return {
    monthText: formatAmount(summary?.monthApprovedAmount ?? 0),
    yearText: formatAmount(summary?.yearApprovedAmount ?? 0),
    unpaidText: formatAmount(summary?.unpaidApprovedAmount ?? 0),
  }
}
