import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError } from 'axios'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock, confirmMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), {
    error: vi.fn(),
    success: vi.fn(),
    warning: vi.fn(),
    close: vi.fn(),
  }),
  confirmMock: vi.fn(),
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return {
    ...actual,
    ElMessage: messageMock,
    ElMessageBox: { confirm: confirmMock, close: vi.fn() },
  }
})

import ElementPlus from 'element-plus'
import MyExpensePage from '@/views/work/my-expense/index.vue'
import { hasPermi } from '@/permission'
import { MAX_AMOUNT, MAX_INVOICES, MAX_ITEMS, emptyClaimItem } from '@/config/expense'
import { INVALID_DOWNLOAD_URL_MESSAGE } from '@/utils/safe-url'
import { ensureDomApis, installHttp, ok, paged, setupSession } from '../support/harness'

ensureDomApis()

const draft = {
  id: 101,
  reason: '差旅',
  totalAmount: 420.5,
  invoiceTotal: 400,
  status: 0,
  submitTime: null,
}

const approved = {
  id: 102,
  reason: '采购',
  totalAmount: 88,
  invoiceTotal: 88,
  status: 2,
  submitTime: '2026-11-01 09:00:00',
}

const detail = {
  ...draft,
  items: [
    {
      id: 1,
      expenseDate: '2026-11-01',
      expenseType: '1',
      expenseTypeLabel: '交通',
      amount: 120.5,
    },
  ],
  invoices: [{ id: 21, invoiceNo: 'INV-21', amount: 400, attachments: [] }],
  latestApproval: null,
}

let http
let records

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

function mountPage() {
  const { pinia } = setupSession()
  return mount(MyExpensePage, {
    global: {
      plugins: [pinia, ElementPlus],
      directives: { hasPermi },
    },
  })
}

function responder(config) {
  const url = config.url || ''
  if (/^\/admin\/system\/dict\/data\/batch/.test(url)) {
    return ok({ expense_type: [{ dictLabel: '交通', dictValue: '1', sortValue: 1 }] })
  }
  if (/^\/admin\/expense\/my\/\d+\/\d+$/.test(url)) return paged(records)
  if (/^\/admin\/expense\/my\/\d+$/.test(url)) return ok(detail)
  if (url === '/admin/expense/my/save') return ok({ ...draft, id: 201 })
  if (url === '/admin/expense/my/update') return ok({ ...draft })
  if (url === '/admin/expense/my/remove/101') return ok(null)
  if (url === '/admin/expense/my/101/submit') return ok({ ...draft, status: 1 })
  if (url === '/admin/attachments/uploads')
    return ok({ attachmentId: 55, uploadUrl: 'http://localhost:9000/put', headers: {} })
  if (url === '/admin/attachments/55/complete')
    return ok({ id: 55, fileName: '发票.txt', sizeBytes: 4, contentType: 'text/plain' })
  if (url === '/admin/attachments/businesses/expense.invoice/21/55/download-url')
    return ok({ downloadUrl: 'http://localhost:9000/get' })
  if (config.method === 'delete' && url === '/admin/attachments/businesses/expense.invoice/21/55')
    return ok(null)
  throw new Error(`Unexpected request ${config.method} ${url}`)
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  records = [draft, approved]
  messageMock.mockReset()
  messageMock.error.mockReset()
  messageMock.success.mockReset()
  messageMock.warning.mockReset()
  confirmMock.mockReset()
  http = installHttp(responder)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  http.restore()
  vi.clearAllMocks()
})

describe('WorkMyExpense', () => {
  it('loads my claims with status label, amount and editability', async () => {
    const wrapper = mountPage()
    await flushPromises()

    expect(http.calls.map((call) => call.url)).toEqual(
      expect.arrayContaining(['/admin/expense/my/1/10']),
    )
    expect(wrapper.vm.rows).toHaveLength(2)
    expect(wrapper.vm.rows[0]).toEqual(
      expect.objectContaining({
        id: 101,
        statusLabel: '草稿',
        statusTagType: 'info',
        totalText: '420.50',
        invoiceDiffText: '报销比发票多 20.50 元',
      }),
    )
    expect(wrapper.vm.rows[1]).toEqual(
      expect.objectContaining({ id: 102, statusLabel: '已通过', statusTagType: 'success' }),
    )
  })

  it('filters by status and rebuilds the query', async () => {
    const wrapper = mountPage()
    await flushPromises()
    records = [draft]
    wrapper.vm.statusFilter = 0
    wrapper.vm.search()
    await flushPromises()

    const last = http.calls[http.calls.length - 1]
    expect(last.url).toBe('/admin/expense/my/1/10')
    expect(last.params).toEqual({ status: 0 })
  })

  it('ignores a late detail response when another claim was opened later', async () => {
    const slow = deferred()
    const detailA = { ...detail, id: 101, reason: 'A' }
    const detailB = { ...detail, id: 102, reason: 'B' }
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/expense/my/101') return slow.promise
      if (url === '/admin/expense/my/102') return ok(detailB)
      if (url === '/admin/expense/my/101/submit') return ok({ ...draft, status: 1 })
      if (/^\/admin\/expense\/my\/\d+\/\d+$/.test(url)) return paged(records)
      if (/^\/admin\/system\/dict\/data\/batch/.test(url)) {
        return ok({ expense_type: [{ dictLabel: '交通', dictValue: '1', sortValue: 1 }] })
      }
      throw new Error(`Unexpected request ${config.method} ${url}`)
    })
    const wrapper = mountPage()
    await flushPromises()

    const first = wrapper.vm.openDetail({ id: 101 })
    await flushPromises()
    expect(wrapper.vm.detailLoadingId).toBe(101)
    await wrapper.vm.openDetail({ id: 102 })
    await flushPromises()
    expect(wrapper.vm.detail.id).toBe(102)
    expect(wrapper.vm.detailVisible).toBe(true)

    slow.resolve(ok(detailA))
    await first
    expect(wrapper.vm.detail.id).toBe(102)
    expect(wrapper.vm.detail.reason).toBe('B')
    expect(wrapper.vm.detailLoadingId).toBeNull()
  })

  it('locks a duplicate edit load and ignores a late edit after opening create', async () => {
    const slow = deferred()
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/expense/my/101' && config.method === 'get') return slow.promise
      if (/^\/admin\/expense\/my\/\d+\/\d+$/.test(url)) return paged(records)
      if (/^\/admin\/system\/dict\/data\/batch/.test(url)) {
        return ok({ expense_type: [{ dictLabel: '交通', dictValue: '1', sortValue: 1 }] })
      }
      throw new Error(`Unexpected request ${config.method} ${url}`)
    })
    const wrapper = mountPage()
    await flushPromises()

    const first = wrapper.vm.openEdit({ id: 101 })
    await flushPromises()
    expect(wrapper.vm.editLoadingId).toBe(101)
    await wrapper.vm.openEdit({ id: 101 })
    expect(http.calls.filter((call) => call.url === '/admin/expense/my/101')).toHaveLength(1)

    wrapper.vm.openCreate()
    expect(wrapper.vm.formVisible).toBe(true)
    expect(wrapper.vm.form.id).toBeUndefined()

    slow.resolve(ok(detail))
    await first
    expect(wrapper.vm.formVisible).toBe(true)
    expect(wrapper.vm.form.id).toBeUndefined()
    expect(wrapper.vm.formTitle).toBe('新建报销')
    expect(wrapper.vm.editLoadingId).toBeNull()
  })

  it('sets submittingId while submitting and blocks concurrent submits', async () => {
    confirmMock.mockResolvedValue(true)
    const gate = deferred()
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/expense/my/101/submit') return gate.promise
      return responder(config)
    })
    const wrapper = mountPage()
    await flushPromises()

    const first = wrapper.vm.submitRow({ id: 101, status: 0 })
    await flushPromises()
    expect(wrapper.vm.submittingId).toBe(101)
    await wrapper.vm.submitRow({ id: 101, status: 0 })
    expect(http.calls.filter((call) => call.url === '/admin/expense/my/101/submit')).toHaveLength(1)

    gate.resolve(ok({ ...draft, status: 1 }))
    await first
    await flushPromises()
    expect(wrapper.vm.submittingId).toBe('')
  })

  it('resets submittingId and does not fake success when a submit fails', async () => {
    confirmMock.mockResolvedValue(true)
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/expense/my/101/submit') throw new AxiosError('提交失败')
      return responder(config)
    })
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.submitRow({ id: 101, status: 0 })
    await flushPromises()
    expect(wrapper.vm.submittingId).toBe('')
    expect(messageMock).not.toHaveBeenCalledWith(
      expect.objectContaining({ message: '已提交审批', type: 'success' }),
    )
  })

  it('resets the detail loading lock and keeps the dialog closed when loading fails', async () => {
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (url === '/admin/expense/my/101') throw new AxiosError('详情读取失败')
      return responder(config)
    })
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.openDetail({ id: 101 })
    expect(wrapper.vm.detailVisible).toBe(false)
    expect(wrapper.vm.detail).toBeNull()
    expect(wrapper.vm.detailLoadingId).toBeNull()
  })

  it('opens a draft for edit with items and invoice references mapped back', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openEdit({ id: 101 })
    await flushPromises()

    expect(wrapper.vm.formVisible).toBe(true)
    expect(wrapper.vm.form.id).toBe(101)
    expect(wrapper.vm.form.items).toHaveLength(1)
    expect(wrapper.vm.form.invoices[0].id).toBe(21)
  })

  it('saves a new draft and refreshes the list', async () => {
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form.reason = '新报销'
    wrapper.vm.form.items[0].expenseType = '1'
    wrapper.vm.form.items[0].amount = 10
    await wrapper.vm.save()
    await flushPromises()

    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(true)
    expect(messageMock.success).toHaveBeenCalledWith('已保存草稿')
  })

  it('warns and skips saving when there are no items', async () => {
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCreate()
    wrapper.vm.form.items = []
    await wrapper.vm.save()

    expect(messageMock.warning).toHaveBeenCalledWith('至少需要一条费用明细')
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)
  })

  it('submits a draft with a fresh idempotency key after confirmation', async () => {
    confirmMock.mockResolvedValue(true)
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.submitRow({ id: 101, status: 0 })
    await flushPromises()

    const submitCall = http.calls.find((call) => call.url === '/admin/expense/my/101/submit')
    expect(submitCall).toBeTruthy()
    const payload =
      typeof submitCall.data === 'string' ? JSON.parse(submitCall.data) : submitCall.data
    expect(payload.idempotencyKey).toBeTruthy()
  })

  it('deletes a draft after confirmation', async () => {
    confirmMock.mockResolvedValue(true)
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.removeRow({ id: 101 })
    await flushPromises()

    expect(http.calls.some((call) => call.url === '/admin/expense/my/remove/101')).toBe(true)
  })

  it('uploads an invoice attachment through the business key and reloads the detail', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openDetail({ id: 101 })
    await flushPromises()

    const input = { files: [{ name: '发票.txt', type: 'text/plain', size: 4 }], value: 'x' }
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true }))
    await wrapper.vm.uploadAttachmentTo(21, { currentTarget: input })
    await flushPromises()

    const upload = http.calls.find((call) => call.url === '/admin/attachments/uploads')
    expect(upload).toBeTruthy()
    const payload = typeof upload.data === 'string' ? JSON.parse(upload.data) : upload.data
    expect(payload).toEqual(
      expect.objectContaining({
        businessType: 'expense.invoice',
        businessId: 21,
        fileName: '发票.txt',
        sizeBytes: 4,
      }),
    )
    // 详情被重读，上传中状态复位。
    expect(
      http.calls.filter((call) => call.url === '/admin/expense/my/101').length,
    ).toBeGreaterThan(1)
    expect(wrapper.vm.uploadingInvoiceId).toBeNull()
    expect(messageMock.success).toHaveBeenCalledWith('附件已上传')
  })

  it('shows the direct PUT failure and resets the upload busy state', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openDetail({ id: 101 })
    await flushPromises()

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: false, status: 403 }))
    const input = { files: [{ name: '发票.txt', type: 'text/plain', size: 4 }], value: 'x' }
    await wrapper.vm.uploadAttachmentTo(21, { currentTarget: input })
    await flushPromises()

    expect(messageMock.error).toHaveBeenCalledWith('附件上传失败，请重试')
    expect(wrapper.vm.uploadingInvoiceId).toBeNull()
    expect(http.calls.some((call) => call.url.endsWith('/complete'))).toBe(false)
  })

  it('mirrors server field maxlength and amount max on the form', async () => {
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCreate()
    wrapper.vm.addInvoice()
    await flushPromises()

    expect(wrapper.find('input[placeholder="提交审批时必填"]').attributes('maxlength')).toBe('255')
    expect(wrapper.find('input[placeholder="说明"]').attributes('maxlength')).toBe('255')
    expect(wrapper.find('input[placeholder="发票号"]').attributes('maxlength')).toBe('64')
    expect(wrapper.find('input[placeholder="发票代码"]').attributes('maxlength')).toBe('64')
    expect(wrapper.find('input[placeholder="备注"]').attributes('maxlength')).toBe('255')

    const amounts = wrapper.findAllComponents({ name: 'ElInputNumber' })
    expect(amounts.length).toBeGreaterThanOrEqual(2)
    for (const amount of amounts) expect(amount.props('max')).toBe(MAX_AMOUNT)
  })

  it('blocks adding rows beyond the server item and invoice limits', async () => {
    const wrapper = mountPage()
    await flushPromises()
    // 不打开弹窗：满 50 行的表单在 jsdom 里渲染上百个 Element Plus 控件，慢速 CI 下会撞
    // Vitest 默认 5s 超时；这里直接调用组件新增方法验证守卫与文案，渲染细节由其它用例覆盖。
    wrapper.vm.form.items = Array.from({ length: MAX_ITEMS }, () => emptyClaimItem('2026-01-01'))
    wrapper.vm.form.invoices = Array.from({ length: MAX_INVOICES }, () => ({ invoiceNo: '' }))

    wrapper.vm.addItem()
    wrapper.vm.addInvoice()

    expect(wrapper.vm.form.items).toHaveLength(MAX_ITEMS)
    expect(wrapper.vm.form.invoices).toHaveLength(MAX_INVOICES)
    expect(messageMock.warning).toHaveBeenCalledWith('费用明细不能超过 50 条')
    expect(messageMock.warning).toHaveBeenCalledWith('发票不能超过 50 条')
  })

  // 打开弹窗渲染 Element Plus 表单并跑四轮校验：慢速 CI（本机 ~3s 的文件在 CI ~12s）下
  // 会撞 Vitest 默认 5s 超时（#562 CI 实测），显式放宽到 15s。
  it('rejects oversized or over-limit drafts before calling the api', async () => {
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCreate()
    await flushPromises()
    wrapper.vm.form.items[0].expenseType = '1'
    wrapper.vm.form.items[0].amount = 10

    // 事由超过 255：服务端 DTO @Size 同文案。
    wrapper.vm.form.reason = 'x'.repeat(256)
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)
    expect(wrapper.find('.el-form-item__error').text()).toContain('事由不能超过 255 个字符')

    // 明细金额/说明超限：表单逐行规则拒绝（输入 max 与 maxlength 在属性上兜底）。
    wrapper.vm.form.reason = '正常'
    wrapper.vm.form.items[0].amount = 0
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)
    expect(wrapper.find('.el-form-item__error').text()).toContain('费用金额必须大于 0')

    wrapper.vm.form.items[0].amount = 10
    wrapper.vm.form.items[0].description = 'x'.repeat(256)
    await wrapper.vm.save()
    await vi.advanceTimersByTimeAsync(150)
    await flushPromises()
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)
    expect(wrapper.find('.el-form-item__error').text()).toContain('费用说明不能超过 255 个字符')
    wrapper.vm.form.items[0].description = ''

    // 单条不超上限但合计超上限：服务端 validate 同文案。
    wrapper.vm.form.items[0].amount = 600000000000
    wrapper.vm.form.items.push({
      ...emptyClaimItem('2026-01-01'),
      expenseType: '1',
      amount: 600000000000,
    })
    await wrapper.vm.save()
    await flushPromises()
    expect(messageMock.warning).toHaveBeenCalledWith('报销合计超出上限')
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)

    // 发票条数超限：配置层计数规则拒绝。
    wrapper.vm.form.items = [{ ...emptyClaimItem('2026-01-01'), expenseType: '1', amount: 10 }]
    wrapper.vm.form.invoices = Array.from({ length: MAX_INVOICES + 1 }, () => ({}))
    await wrapper.vm.save()
    await flushPromises()
    expect(messageMock.warning).toHaveBeenCalledWith('发票不能超过 50 条')
    expect(http.calls.some((call) => call.url === '/admin/expense/my/save')).toBe(false)
  }, 15000)

  it('opens only safe attachment download URLs', async () => {
    const openSpy = vi.spyOn(window, 'open').mockImplementation(() => null)
    let downloadUrl = 'http://localhost:9000/get'
    http.restore()
    http = installHttp((config) => {
      const url = config.url || ''
      if (/^\/admin\/system\/dict\/data\/batch/.test(url)) return ok({ expense_type: [] })
      if (/^\/admin\/expense\/my\/\d+\/\d+$/.test(url)) return paged(records)
      if (url.endsWith('/download-url')) return ok({ downloadUrl })
      throw new Error(`Unexpected request ${config.method} ${url}`)
    })
    try {
      const wrapper = mountPage()
      await flushPromises()
      await wrapper.vm.downloadAttachment(21, 55)
      expect(openSpy).toHaveBeenCalledWith('http://localhost:9000/get', '_blank', 'noopener')

      openSpy.mockClear()
      downloadUrl = 'javascript:alert(1)'
      await wrapper.vm.downloadAttachment(21, 55)

      expect(openSpy).not.toHaveBeenCalled()
      expect(messageMock.error).toHaveBeenCalledWith(INVALID_DOWNLOAD_URL_MESSAGE)
    } finally {
      openSpy.mockRestore()
    }
  })

  it('removes an invoice attachment after confirmation and reloads the detail', async () => {
    confirmMock.mockResolvedValue(true)
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openDetail({ id: 101 })
    await flushPromises()
    await wrapper.vm.removeAttachment(21, 55)
    await flushPromises()

    expect(
      http.calls.some(
        (call) =>
          call.method === 'delete' &&
          call.url === '/admin/attachments/businesses/expense.invoice/21/55',
      ),
    ).toBe(true)
    // 列表工厂的 notify 走 ElMessage({ message, type }) 形态，不是 ElMessage.success。
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '已删除附件', type: 'success' }),
    )
  })
})
