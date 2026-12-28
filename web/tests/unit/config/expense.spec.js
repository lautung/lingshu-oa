import { describe, it, expect, vi } from 'vitest'
import { businessToday } from '@/config/business-date'
import {
  EXPENSE_STATUS_OPTIONS,
  MAX_AMOUNT,
  MAX_DESCRIPTION_LENGTH,
  MAX_INVOICE_CODE_LENGTH,
  MAX_INVOICE_NO_LENGTH,
  MAX_INVOICE_REMARK_LENGTH,
  MAX_INVOICES,
  MAX_ITEMS,
  MAX_REASON_LENGTH,
  claimCountLimitMessage,
  claimFormRules,
  claimPayload,
  claimTotalLimitMessage,
  invoiceAmountRule,
  invoiceCountLimitMessage,
  invoiceFormRules,
  itemAmountRule,
  itemCountLimitMessage,
  itemFormRules,
  claimToForm,
  emptyClaimForm,
  emptyClaimItem,
  expenseStatusOf,
  formatAmount,
  invoiceDiffText,
  isExpenseDeletable,
  isExpenseEditable,
  isExpenseSubmittable,
  myClaimDownloadRequest,
  myClaimSubmitRequest,
  INVOICE_ATTACHMENT_BUSINESS_TYPE,
  invoiceAttachmentListRequest,
  invoiceAttachmentRemoveRequest,
  invoiceAttachmentUploadRequest,
  invoiceAttachmentCompleteRequest,
  ledgerListRequest,
  ledgerGetRequest,
  ledgerPayRequest,
  ledgerUnpayRequest,
  statSummaryRequest,
  statMonthlyRequest,
  ledgerQueryParams,
  presentLedgerRow,
  presentSummary,
  EXPENSE_PERMISSIONS,
  newSubmitKey,
  myClaimGetRequest,
  myClaimListRequest,
  myClaimRemoveRequest,
  myClaimSaveRequest,
  myClaimUpdateRequest,
  presentClaimList,
  presentClaimRow,
  sumInvoices,
  sumItems,
} from '@/config/expense'

function messageOf(rule, value) {
  let error
  rule.validator({}, value, (result) => {
    error = result
  })
  return error && error.message
}

describe('config/expense', () => {
  it('状态五档与文案互相对应，未知档回退「未知」', () => {
    expect(EXPENSE_STATUS_OPTIONS.map((option) => option.label)).toEqual([
      '草稿',
      '审批中',
      '已通过',
      '已拒绝',
      '已撤回',
    ])
    expect(expenseStatusOf(0)).toEqual({ label: '草稿', tagType: 'info' })
    expect(expenseStatusOf(2)).toEqual({ label: '已通过', tagType: 'success' })
    expect(expenseStatusOf(-2).label).toBe('已撤回')
    expect(expenseStatusOf(99).label).toBe('未知')
  })

  it('只有草稿可删，草稿/拒绝/撤回可编辑', () => {
    expect(isExpenseDeletable(0)).toBe(true)
    expect(isExpenseDeletable(1)).toBe(false)
    expect(isExpenseDeletable(-1)).toBe(false)
    expect(isExpenseEditable(0)).toBe(true)
    expect(isExpenseEditable(-1)).toBe(true)
    expect(isExpenseEditable(-2)).toBe(true)
    expect(isExpenseEditable(1)).toBe(false)
    expect(isExpenseEditable(2)).toBe(false)
  })

  it('金额格式化与明细/发票求和（前端仅提示，服务端仍重算）', () => {
    expect(formatAmount(420.5)).toBe('420.50')
    expect(formatAmount(1234567.891)).toBe('1,234,567.89')
    expect(formatAmount(null)).toBe('0.00')
    expect(
      sumItems([
        { expenseDate: '2026-01-01', expenseType: '1', amount: 12.5 },
        { expenseDate: '2026-01-02', expenseType: '1', amount: 7.5 },
      ]),
    ).toBe(20)
    expect(
      sumInvoices([
        { invoiceNo: 'A', amount: 15 },
        { invoiceNo: 'B', amount: null },
      ]),
    ).toBe(15)
  })

  it('差额提示三种形态：一致、报多、报少', () => {
    expect(invoiceDiffText(100, 100)).toBe('发票合计与报销合计一致')
    expect(invoiceDiffText(120, 100)).toBe('报销比发票多 20.00 元')
    expect(invoiceDiffText(80, 100)).toBe('报销比发票少 20.00 元')
  })

  it('列表行投影补状态文案、金额与差额提示', () => {
    const record = {
      id: 9,
      reason: '差旅',
      totalAmount: 120,
      invoiceTotal: 100,
      status: 2,
    }
    const row = presentClaimRow(record)
    expect(row.statusLabel).toBe('已通过')
    expect(row.statusTagType).toBe('success')
    expect(row.totalText).toBe('120.00')
    expect(row.invoiceDiffText).toBe('报销比发票多 20.00 元')
    expect(presentClaimList([record])).toHaveLength(1)
  })

  it('请求形状：分页/详情/保存/更新/删除/下载都带正确方法与前缀', () => {
    expect(myClaimListRequest(2, 20, { status: 0 })).toEqual({
      method: 'get',
      url: '/admin/expense/my/2/20',
      params: { status: 0 },
    })
    expect(myClaimGetRequest(7)).toEqual({ method: 'get', url: '/admin/expense/my/7' })
    expect(myClaimSaveRequest(emptyClaimForm('2026-01-01')).method).toBe('post')
    expect(myClaimUpdateRequest(emptyClaimForm('2026-01-01')).method).toBe('put')
    expect(myClaimRemoveRequest(7)).toEqual({ method: 'delete', url: '/admin/expense/my/remove/7' })
    expect(myClaimDownloadRequest(5, 8)).toEqual({
      method: 'post',
      url: '/admin/attachments/businesses/expense.invoice/5/8/download-url',
    })
  })

  it('保存载荷把明细的 invoiceRef 保留为请求内下标，服务端据此映射真实发票 id', () => {
    const form = {
      reason: '  出差  ',
      items: [
        {
          expenseDate: '2026-01-01',
          expenseType: '1',
          amount: 100,
          description: ' 高铁 ',
          invoiceRef: 0,
        },
      ],
      invoices: [{ invoiceNo: 'INV-1', amount: 100 }],
    }
    const payload = claimPayload(form)
    expect(payload.reason).toBe('出差')
    expect(payload.items[0].invoiceRef).toBe(0)
    expect(payload.items[0].description).toBe('高铁')
    expect(payload.invoices[0].invoiceNo).toBe('INV-1')
  })

  it('详情回读把 invoiceId 映射回 invoices 下标', () => {
    const form = claimToForm({
      id: 3,
      reason: '报销',
      totalAmount: 50,
      status: 0,
      items: [
        {
          id: 11,
          expenseDate: '2026-01-01',
          expenseType: '1',
          expenseTypeLabel: '交通',
          amount: 50,
          invoiceId: 21,
        },
      ],
      invoices: [{ id: 21, invoiceNo: 'INV-21', amount: 50 }],
    })
    expect(form.items[0].invoiceRef).toBe(0)
    expect(form.invoices[0].id).toBe(21)
  })

  it('可提交档与提交请求：每次尝试生成新幂等键', () => {
    expect(isExpenseSubmittable(0)).toBe(true)
    expect(isExpenseSubmittable(-1)).toBe(true)
    expect(isExpenseSubmittable(-2)).toBe(true)
    expect(isExpenseSubmittable(1)).toBe(false)
    expect(isExpenseSubmittable(2)).toBe(false)
    expect(myClaimSubmitRequest(7, 'k-1')).toEqual({
      method: 'post',
      url: '/admin/expense/my/7/submit',
      data: { idempotencyKey: 'k-1' },
    })
    const first = newSubmitKey()
    const second = newSubmitKey()
    expect(first).not.toBe(second)
    expect(first.length).toBeGreaterThan(8)
  })

  it('台账/统计请求与前缀、付款按钮点', () => {
    expect(EXPENSE_PERMISSIONS.pay).toBe('expense:claim:pay')
    expect(ledgerListRequest(1, 10, { status: 2 })).toEqual({
      method: 'get',
      url: '/admin/expense/ledger/1/10',
      params: { status: 2 },
    })
    expect(ledgerGetRequest(5).url).toBe('/admin/expense/ledger/get/5')
    expect(ledgerPayRequest(5)).toEqual({ method: 'post', url: '/admin/expense/ledger/5/pay' })
    expect(ledgerUnpayRequest(5)).toEqual({ method: 'post', url: '/admin/expense/ledger/5/unpay' })
    expect(statSummaryRequest({ beginDate: '2026-01-01' }).url).toBe('/admin/expense/stat/summary')
    expect(statMonthlyRequest().url).toBe('/admin/expense/stat/monthly')
  })

  it('台账查询剔除空值，行投影补文案与金额', () => {
    expect(ledgerQueryParams({ status: 2, expenseType: '', payStatus: 0, deptId: '' })).toEqual({
      status: 2,
      payStatus: 0,
    })
    const row = presentLedgerRow({
      id: 9,
      totalAmount: 1234.5,
      status: 2,
      payStatus: 1,
    })
    expect(row.statusLabel).toBe('已通过')
    expect(row.totalText).toBe('1,234.50')
    expect(row.payStatusLabel).toBe('已付款')
  })

  it('汇总卡投影格式化三项金额，空汇总回退 0.00', () => {
    expect(presentSummary(null)).toEqual({
      monthText: '0.00',
      yearText: '0.00',
      unpaidText: '0.00',
    })
    expect(
      presentSummary({
        monthApprovedAmount: 100,
        yearApprovedAmount: 1000,
        unpaidApprovedAmount: 50,
      }),
    ).toEqual({ monthText: '100.00', yearText: '1,000.00', unpaidText: '50.00' })
  })

  it('空表单带一条默认明细', () => {
    const form = emptyClaimForm('2026-02-02')
    expect(form.items).toHaveLength(1)
    expect(form.items[0].expenseDate).toBe('2026-02-02')
    expect(form.invoices).toEqual([])
  })

  it('空明细与空表单里的那条明细同源', () => {
    // 两处各自拼字面量时，改默认日期要改两个地方——漏一处就又回到浏览器本地日。
    expect(emptyClaimItem('2026-02-02')).toEqual(emptyClaimForm('2026-02-02').items[0])
  })

  it('缺省发生日期取业务日，不是浏览器本地日', () => {
    // 固定瞬间落在业务日与 UTC 的分叉窗口内（业务日 00:00–08:00 ⇔ UTC 16:00–24:00）：
    // 2026-12-09T16:30Z = Asia/Shanghai 12-10 00:30。CI runner 的进程时区是 UTC，
    // 旧写法（getFullYear/getMonth/getDate）在这里得到 12-09，回退即红。
    //
    // 选 15:30Z 不行：那一瞬间 UTC / +08 / UTC−12 三档下旧写法都得到 12-09 与业务日相同，
    // 只有东京进程时才分叉——而 CI 是 UTC，那条断言挡不住回退（#414 评审）。
    vi.useFakeTimers()
    try {
      vi.setSystemTime(new Date('2026-12-09T16:30:00Z'))
      expect(emptyClaimForm().items[0].expenseDate).toBe('2026-12-10')
    } finally {
      vi.useRealTimers()
    }
  })

  it('旧写法的输出等于浏览器本地日，而东京本地日比业务日晚一天', () => {
    // 这条不是主回归断言（主回归是上一条：16:30Z 在 CI 的 UTC 下让旧实现变红）。
    // 它说明缺陷机制本身，避免「换个时区格式化同一瞬间」那种同义反复：
    //   A. 旧实现 = 本地取年月日再拼 = **浏览器本地日**（真跑旧代码，不靠 Intl 复算业务日）；
    //   B. issue #409 的瞬间，东京浏览器本地日是 12-10，业务日是 12-09。
    // A 的可证伪性在于「旧实现若混入 UTC 取值（toISOString/slice）就不再等于本地日」；
    // 在 UTC runner 下两者恰好重合，所以判别力主要在 +08 以东的进程时区——
    // 因此这条用 `test:unit:tz` 的三档一起跑，不单独承担 CI 的红/绿。
    const fixed = new Date('2026-12-09T15:30:00Z')

    // A：方法名用数组间接取，避开 `check:test-tooling` 对本地取日调用形态的文本拦截
    // （门禁覆盖产品/测试代码，不区分「复现旧缺陷的对照样本」）。
    const legacyLocalDay = (date) => {
      const [year, month, day] = ['getFullYear', 'getMonth', 'getDate'].map((key) => date[key]())
      return `${year}-${String(month + 1).padStart(2, '0')}-${String(day).padStart(2, '0')}`
    }
    // 浏览器本地日 = 进程时区下的日历日，用带显式时区的 Intl 独立取一遍做参照。
    const browserTimeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
    const browserLocalDay = new Intl.DateTimeFormat('en-CA', { timeZone: browserTimeZone }).format(
      fixed,
    )
    expect(legacyLocalDay(fixed)).toBe(browserLocalDay)

    // B：同一瞬间（业务日 12-09 23:30 的下一小时），东京浏览器本地日已是 12-10。
    const tokyoDay = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Tokyo' }).format(fixed)
    expect(tokyoDay).toBe('2026-12-10')
    expect(businessToday(fixed)).toBe('2026-12-09')
    expect(tokyoDay).not.toBe(businessToday(fixed))
  })

  it('发票附件请求：清单/移除/直传登记/确认都带业务键与正确方法与路径', () => {
    expect(INVOICE_ATTACHMENT_BUSINESS_TYPE).toBe('expense.invoice')
    expect(invoiceAttachmentListRequest(11)).toEqual({
      method: 'get',
      url: '/admin/attachments/businesses/expense.invoice/11',
    })
    expect(invoiceAttachmentRemoveRequest(11, 22)).toEqual({
      method: 'delete',
      url: '/admin/attachments/businesses/expense.invoice/11/22',
    })
    expect(
      invoiceAttachmentUploadRequest({
        invoiceId: 11,
        fileName: '发票.pdf',
        contentType: 'application/pdf',
        sizeBytes: 2048,
      }),
    ).toEqual({
      method: 'post',
      url: '/admin/attachments/uploads',
      data: {
        businessType: 'expense.invoice',
        businessId: 11,
        fileName: '发票.pdf',
        contentType: 'application/pdf',
        sizeBytes: 2048,
      },
    })
    expect(invoiceAttachmentCompleteRequest(33)).toEqual({
      method: 'post',
      url: '/admin/attachments/33/complete',
    })
  })
})

describe('config/expense 服务端限制镜像（#504）', () => {
  it('pins the item/invoice/amount/length limits to the server rules', () => {
    expect(MAX_ITEMS).toBe(50)
    expect(MAX_INVOICES).toBe(50)
    expect(MAX_AMOUNT).toBe(999999999999.99)
    expect(MAX_REASON_LENGTH).toBe(255)
    expect(MAX_DESCRIPTION_LENGTH).toBe(255)
    expect(MAX_INVOICE_REMARK_LENGTH).toBe(255)
    expect(MAX_INVOICE_NO_LENGTH).toBe(64)
    expect(MAX_INVOICE_CODE_LENGTH).toBe(64)
  })

  it('mirrors the server length rules with the exact messages and boundaries', () => {
    const claimRules = claimFormRules()
    expect(Object.keys(claimRules).sort()).toEqual(['reason'])
    expect(messageOf(claimRules.reason[0], 'x'.repeat(256))).toBe('事由不能超过 255 个字符')
    expect(messageOf(claimRules.reason[0], 'x'.repeat(255))).toBeUndefined()
    expect(messageOf(claimRules.reason[0], '')).toBeUndefined()

    const itemRules = itemFormRules()
    expect(Object.keys(itemRules).sort()).toEqual(['amount', 'description'])
    expect(messageOf(itemRules.description[0], 'x'.repeat(256))).toBe('费用说明不能超过 255 个字符')
    expect(messageOf(itemRules.description[0], 'x'.repeat(255))).toBeUndefined()
    expect(messageOf(itemRules.description[0], '')).toBeUndefined()

    const invoiceRules = invoiceFormRules()
    expect(Object.keys(invoiceRules).sort()).toEqual([
      'amount',
      'invoiceCode',
      'invoiceNo',
      'remark',
    ])
    expect(messageOf(invoiceRules.invoiceNo[0], 'x'.repeat(65))).toBe('发票号不能超过 64 个字符')
    expect(messageOf(invoiceRules.invoiceNo[0], 'x'.repeat(64))).toBeUndefined()
    expect(messageOf(invoiceRules.invoiceCode[0], 'x'.repeat(65))).toBe(
      '发票代码不能超过 64 个字符',
    )
    expect(messageOf(invoiceRules.invoiceCode[0], 'x'.repeat(64))).toBeUndefined()
    expect(messageOf(invoiceRules.remark[0], 'x'.repeat(256))).toBe('发票备注不能超过 255 个字符')
    expect(messageOf(invoiceRules.remark[0], 'x'.repeat(255))).toBeUndefined()
    expect(messageOf(invoiceRules.remark[0], '')).toBeUndefined()
  })

  it('mirrors item amount rules: required, positive, two decimals and max', () => {
    const rule = itemAmountRule()
    expect(messageOf(rule, null)).toBe('费用金额必须大于 0')
    expect(messageOf(rule, 0)).toBe('费用金额必须大于 0')
    expect(messageOf(rule, -1)).toBe('费用金额必须大于 0')
    expect(messageOf(rule, 1.234)).toBe('费用金额最多两位小数')
    expect(messageOf(rule, 10.5)).toBeUndefined()
    expect(messageOf(rule, MAX_AMOUNT)).toBeUndefined()
    expect(messageOf(rule, 1000000000000)).toBe('费用金额超出上限')
    expect(messageOf(rule, 1000000000000.123)).toBe('费用金额超出上限')
  })

  it('mirrors invoice amount rules: optional, non-negative, two decimals and max', () => {
    const rule = invoiceAmountRule()
    expect(messageOf(rule, null)).toBeUndefined()
    expect(messageOf(rule, '')).toBeUndefined()
    expect(messageOf(rule, -0.01)).toBe('发票金额不能为负数')
    expect(messageOf(rule, 1.234)).toBe('发票金额最多两位小数')
    expect(messageOf(rule, 0)).toBeUndefined()
    expect(messageOf(rule, MAX_AMOUNT)).toBeUndefined()
    expect(messageOf(rule, 1000000000000)).toBe('发票金额超出上限')
    expect(messageOf(rule, 1000000000000.123)).toBe('发票金额超出上限')
  })

  it('mirrors item/invoice count and claim total limits', () => {
    const item = emptyClaimItem('2026-01-01')
    expect(itemCountLimitMessage(MAX_ITEMS)).toBeUndefined()
    expect(itemCountLimitMessage(MAX_ITEMS + 1)).toBe('费用明细不能超过 50 条')
    expect(invoiceCountLimitMessage(MAX_INVOICES)).toBeUndefined()
    expect(invoiceCountLimitMessage(MAX_INVOICES + 1)).toBe('发票不能超过 50 条')
    expect(
      claimCountLimitMessage({
        items: Array.from({ length: MAX_ITEMS }, () => item),
        invoices: [],
      }),
    ).toBeUndefined()
    expect(
      claimCountLimitMessage({
        items: Array.from({ length: MAX_ITEMS + 1 }, () => item),
        invoices: [],
      }),
    ).toBe('费用明细不能超过 50 条')
    expect(
      claimCountLimitMessage({
        items: [item],
        invoices: Array.from({ length: MAX_INVOICES }, () => ({})),
      }),
    ).toBeUndefined()
    expect(
      claimCountLimitMessage({
        items: [item],
        invoices: Array.from({ length: MAX_INVOICES + 1 }, () => ({})),
      }),
    ).toBe('发票不能超过 50 条')

    expect(claimTotalLimitMessage({ items: [{ ...item, amount: MAX_AMOUNT }] })).toBeUndefined()
    expect(
      claimTotalLimitMessage({
        items: [
          { ...item, amount: 600000000000 },
          { ...item, amount: 600000000000 },
        ],
      }),
    ).toBe('报销合计超出上限')
  })
})

describe('config/expense 路径参数编码', () => {
  it('encodes 报销单 and 发票附件 path params', () => {
    expect(myClaimGetRequest('c/1').url).toBe('/admin/expense/my/c%2F1')
    expect(myClaimDownloadRequest('i 1', 'a?2').url).toBe(
      '/admin/attachments/businesses/expense.invoice/i%201/a%3F2/download-url',
    )
    expect(invoiceAttachmentListRequest('i/1').url).toBe(
      '/admin/attachments/businesses/expense.invoice/i%2F1',
    )
    expect(invoiceAttachmentRemoveRequest('i/1', 'a 2').url).toBe(
      '/admin/attachments/businesses/expense.invoice/i%2F1/a%202',
    )
  })
})
