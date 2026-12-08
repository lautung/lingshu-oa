import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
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

import MyExpensePage from '@/views/work/my-expense/index.vue'
import {
  ensureDomApis,
  installHttp,
  mountOptions,
  ok,
  paged,
  setupSession,
} from '../support/harness'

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

function mountPage() {
  const { pinia } = setupSession()
  return mount(MyExpensePage, mountOptions(pinia))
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
  throw new Error(`Unexpected request ${config.method} ${url}`)
}

beforeEach(() => {
  records = [draft, approved]
  messageMock.mockReset()
  messageMock.error.mockReset()
  messageMock.success.mockReset()
  messageMock.warning.mockReset()
  confirmMock.mockReset()
  http = installHttp(responder)
})

afterEach(() => {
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
})
