import type { Locator, Page } from '@playwright/test'

import { businessToday } from '../helpers/business-date'
import { test, expect } from './helpers/fixtures'
import { poll, type Oracle } from './helpers/oracle'
import { marker } from './helpers/stack'
import {
  clickWorkItem,
  confirmMessageBox,
  decide,
  rowAcrossPages,
  uiLoginByApiExpectWork,
  uiLogout,
} from './helpers/ui'

/**
 * P0-14（#387）：W4 报销主路径的桌面闭环（ADR 0072）。
 *
 * alice 在「我的报销单」新建报销（事由 + 一条明细 + 一张发票）并保存草稿 →
 * 详情里给发票上传文件（业务附件 `expense.invoice`）→ 提交发起审批 →
 * bob（部门负责人）在审批详情看到摘要与附件快照后拒绝 → alice 改明细与发票并重提 →
 * bob 通过 → 管理员在报销台账核对、登记付款 → 报销统计出现金额。
 *
 * 造数：演示种子给出「演示报销审批」模板（启动时由 DemoApprovalPublisher 发布）、
 * `expense.claim` 映射、三条演示单据与 finance 角色；本用例自造的单据与附件全部带
 * runId 标记，失败可原地重跑。审批链要求 alice 在演示部门，先自愈。
 */

interface ClaimRecord {
  id: number
  reason?: string | null
  totalAmount: number
  status: number
  payStatus: number
  items?: { id: number; amount: number }[]
  invoices?: { id: number; invoiceNo?: string | null; attachments?: { id: number }[] }[]
  latestApproval?: { processId: number; status: number } | null
}

const TEMPLATE_NAME = '演示报销审批'

async function fillDate(page: Page, input: Locator, value: string): Promise<void> {
  await input.click()
  await input.fill(value)
  await input.press('Enter')
}

/**
 * 按事由定位「我的报销单」里的一行，找不到就翻页。
 *
 * 列表按创建时间倒序、默认 10 条/页；接口套件多轮造数后本轮单据可能落在第 2 页之后
 * （`API_ROUNDS=2` 时稳定复现，不是 flaky）。只查当前页会漏，故走 `rowAcrossPages`。
 */
async function claimRow(page: Page, reason: string): Promise<Locator> {
  const row = await rowAcrossPages(page, reason)
  expect(row, `「我的报销单」里找不到事由为 ${reason} 的行`).not.toBeNull()
  return row!
}

async function claimOf(oracle: Oracle, username: string, reason: string): Promise<ClaimRecord> {
  const page = await oracle.call<{ records: ClaimRecord[] }>(
    username,
    'get',
    '/admin/expense/my/1/50',
  )
  const found = page.records.find((record) => record.reason === reason)
  if (!found) throw new Error(`${username} 的报销单列表里找不到 ${reason}`)
  return found
}

async function claimDetail(oracle: Oracle, username: string, id: number): Promise<ClaimRecord> {
  return oracle.call<ClaimRecord>(username, 'get', `/admin/expense/my/${id}`)
}

interface StatSummary {
  monthApprovedAmount: number
  unpaidApprovedAmount: number
}

async function statSummary(oracle: Oracle): Promise<StatSummary> {
  return oracle.call<StatSummary>('admin', 'get', '/admin/expense/stat/summary')
}

test('W4 报销主路径：草稿 → 发票附件 → 提交 → 拒绝 → 改单重提 → 通过 → 台账付款与统计', async ({
  page,
  oracle,
}) => {
  await oracle.ensureAliceInDemoDept()
  const summaryBefore = await statSummary(oracle)
  const reason = marker('报销主路径')

  // ---------------- alice：新建草稿（事由 + 明细 + 发票） ----------------
  await uiLoginByApiExpectWork(page, 'alice')
  await page.goto('/work/my-expense')
  await expect(page.getByRole('heading', { name: '我的报销单' })).toBeVisible()
  await page.getByRole('button', { name: '新建报销' }).click()

  const formDialog = page.locator('.el-dialog', { hasText: '新建报销' })
  await expect(formDialog).toBeVisible()
  await formDialog.getByPlaceholder('提交审批时必填').fill(reason)

  const itemRow = formDialog.locator('.item-row').first()
  await fillDate(page, itemRow.getByPlaceholder('发生日期'), businessToday())
  // el-select 的占位文案是兄弟 span（.el-select__placeholder），不进 input 的 placeholder 属性，
  // getByPlaceholder('费用类型') 永远匹配不到（#398 main 回归红）。点 .el-select 本身。
  await itemRow.locator('.el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible', { hasText: '交通' }).first().click()
  await itemRow.getByPlaceholder('金额').fill('320')
  await itemRow.getByPlaceholder('说明').fill('高铁票')

  await formDialog.getByRole('button', { name: '添加发票' }).click()
  const invoiceRow = formDialog.locator('.invoice-row').first()
  await invoiceRow.getByPlaceholder('发票号').fill(`INV-${reason}`)
  await invoiceRow.getByPlaceholder('票面金额').fill('320')

  await formDialog.getByRole('button', { name: '保存草稿' }).click()
  await expect(formDialog).toBeHidden()
  await expect(await claimRow(page, reason)).toBeVisible()

  const draft = await poll(20_000, 500, async () => {
    const found = await claimOf(oracle, 'alice', reason)
    return found.status === 0 ? found : undefined
  })
  expect(draft, '保存后应是草稿').toBeTruthy()
  expect(Number(draft!.totalAmount), '合计由服务端按明细重算').toBe(320)
  // 列表接口刻意不展开 invoices（只给 invoiceTotal，避免 N+1 大载荷），发票明细只能从详情读。
  const draftDetail = await claimDetail(oracle, 'alice', draft!.id)
  expect(draftDetail.invoices?.length, '发票明细在详情里').toBe(1)
  const invoiceId = draftDetail.invoices![0].id

  // ---------------- alice：详情里给发票上传文件 ----------------
  await (await claimRow(page, reason)).getByRole('button', { name: '详情' }).click()
  const detailDialog = page.locator('.el-dialog', { hasText: '报销单详情' })
  await expect(detailDialog).toBeVisible()
  const fileName = `发票-${reason}.txt`
  await detailDialog
    .locator('input[type="file"]')
    .first()
    .setInputFiles({
      name: fileName,
      mimeType: 'text/plain',
      buffer: Buffer.from('演示发票文件'),
    })
  // 确认态正信号：附件行出现（上传行先乐观渲染文件名不算数）。
  // 用文本定位而不是 getByRole('link')：附件是 el-link，渲染成 <span> 而非 <a>，无 link role。
  await expect(detailDialog.getByText(fileName, { exact: true })).toBeVisible()

  const uploaded = await poll(20_000, 500, async () => {
    const files = await oracle.call<{ id: number; fileName: string }[]>(
      'alice',
      'get',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}`,
    )
    return files.find((file) => file.fileName === fileName)
  })
  expect(uploaded, '发票附件应已确认').toBeTruthy()
  await page.keyboard.press('Escape')
  await expect(detailDialog).toBeHidden()

  // ---------------- alice：提交发起审批 ----------------
  await (await claimRow(page, reason)).getByRole('button', { name: '提交', exact: true }).click()
  await confirmMessageBox(page)
  const submitted = await poll(20_000, 500, async () => {
    const found = await claimOf(oracle, 'alice', reason)
    return found.status === 1 ? found : undefined
  })
  expect(submitted, '提交后应是审批中').toBeTruthy()
  // latestApproval 与 invoices 一样只在详情装（列表为省载荷只给 invoiceTotal），
  // 从列表读会恒为 undefined，被误判成「没有发起审批」。
  const submittedDetail = await claimDetail(oracle, 'alice', submitted!.id)
  const firstProcessId = submittedDetail.latestApproval?.processId
  expect(firstProcessId, '提交应发起业务审批').toBeTruthy()

  // 审批侧附件是快照（新行），与业务附件 id 不同。
  const snapshot = await poll(20_000, 500, async () => {
    const list = await oracle.call<{ attachments: { id: number; fileName: string }[] }>(
      'bob',
      'get',
      `/admin/attachments/processes/${firstProcessId}`,
    )
    return list.attachments.find((file) => file.fileName === fileName)
  })
  expect(snapshot, '审批侧应有发票附件的快照').toBeTruthy()
  expect(snapshot!.id, '快照是新行，不复用业务附件 id').not.toBe(uploaded!.id)

  // ---------------- bob：查看摘要与附件后拒绝 ----------------
  await uiLogout(page)
  await uiLoginByApiExpectWork(page, 'bob')
  await clickWorkItem(page, TEMPLATE_NAME)
  await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
  // 摘要文本来自提交快照（formShowData），在表单信息区可见。
  await expect(page.getByText(reason, { exact: false }).first()).toBeVisible()
  await expect(page.getByText(fileName, { exact: false }).first()).toBeVisible()
  await decide(page, '拒绝')

  const rejected = await poll(20_000, 500, async () => {
    const found = await claimDetail(oracle, 'alice', draft!.id)
    return found.status === -1 ? found : undefined
  })
  expect(rejected, 'bob 拒绝后单据应翻已拒绝').toBeTruthy()

  // ---------------- alice：改明细与发票后重提 ----------------
  await uiLogout(page)
  await uiLoginByApiExpectWork(page, 'alice')
  await page.goto('/work/my-expense')
  const rejectedRow = await claimRow(page, reason)
  await expect(rejectedRow).toBeVisible()
  await rejectedRow.getByRole('button', { name: '编辑' }).click()

  const editDialog = page.locator('.el-dialog', { hasText: `编辑报销单 #${draft!.id}` })
  await expect(editDialog).toBeVisible()
  const editItemRow = editDialog.locator('.item-row').first()
  await editItemRow.getByPlaceholder('金额').fill('280')
  await editDialog.locator('.invoice-row').first().getByPlaceholder('票面金额').fill('280')
  await editDialog.getByRole('button', { name: '保存草稿' }).click()
  await expect(editDialog).toBeHidden()

  const revised = await poll(20_000, 500, async () => {
    const found = await claimDetail(oracle, 'alice', draft!.id)
    return Number(found.totalAmount) === 280 ? found : undefined
  })
  expect(revised?.status, '改单后仍是已拒绝').toBe(-1)
  expect(
    revised!.invoices?.[0].attachments?.map((file) => file.id),
    '改单保留发票行与已上传附件',
  ).toContain(uploaded!.id)

  await (await claimRow(page, reason)).getByRole('button', { name: '重新提交' }).click()
  await confirmMessageBox(page)
  const resubmitted = await poll(20_000, 500, async () => {
    const found = await claimDetail(oracle, 'alice', draft!.id)
    return found.status === 1 ? found : undefined
  })
  expect(resubmitted, '重提后应回到审批中').toBeTruthy()
  const secondProcessId = resubmitted!.latestApproval?.processId
  expect(secondProcessId).not.toBe(firstProcessId)

  // ---------------- bob：通过 ----------------
  await uiLogout(page)
  await uiLoginByApiExpectWork(page, 'bob')
  await clickWorkItem(page, TEMPLATE_NAME)
  await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
  await decide(page, '通过')

  const approved = await poll(20_000, 500, async () => {
    const found = await claimDetail(oracle, 'alice', draft!.id)
    return found.status === 2 ? found : undefined
  })
  expect(approved, 'bob 通过后单据应翻已通过').toBeTruthy()
  expect(approved!.payStatus).toBe(0)

  // ---------------- 管理员：台账核对 + 付款登记 ----------------
  await uiLogout(page)
  await uiLoginByApiExpectWork(page, 'admin')
  await page.goto('/business/expense/ledger')
  await expect(page.getByRole('heading', { name: '报销台账' })).toBeVisible()

  // 台账默认筛选「已通过」；按事由定位本轮单据。同样可能不在首页（多轮造数后
  // 「已通过」行会累积），走 rowAcrossPages 翻页找。
  const ledgerRow = await rowAcrossPages(page, reason)
  expect(ledgerRow, '已通过单据应出现在台账').not.toBeNull()
  await expect(ledgerRow!).toBeVisible()
  await expect(ledgerRow!).toContainText('艾丽丝')
  await expect(ledgerRow!).toContainText('未付款')

  await ledgerRow!.getByRole('button', { name: '付款登记' }).click()
  await confirmMessageBox(page)
  const paid = await poll(20_000, 500, async () => {
    const pageResult = await oracle.call<{ records: ClaimRecord[] }>(
      'admin',
      'get',
      '/admin/expense/ledger/1/100?status=2&payStatus=1',
    )
    return pageResult.records.find((record) => record.id === draft!.id)
  })
  expect(paid, '付款登记后单据应在已付款列表里').toBeTruthy()
  // 付款后行仍可能不在首页：重新翻页定位再断言状态文案。
  const paidRow = await rowAcrossPages(page, reason)
  expect(paidRow, '付款后仍应能在台账里找到该行').not.toBeNull()
  await expect(paidRow!).toContainText('已付款')

  // ---------------- 管理员：报销统计出现本月金额 ----------------
  const summaryResponsePromise = page.waitForResponse(
    (response) =>
      response.request().method() === 'GET' &&
      new URL(response.url()).pathname.endsWith('/admin/expense/stat/summary'),
    { timeout: 20_000 },
  )
  await page.goto('/business/expense/stat')
  await expect(page.getByRole('heading', { name: '报销统计' })).toBeVisible()
  const summaryResponse = await summaryResponsePromise
  expect(summaryResponse.ok(), '统计接口应成功响应').toBe(true)
  const summaryBody = (await summaryResponse.json()) as { code: number; data: StatSummary }
  expect(summaryBody.code, '统计接口业务码').toBe(200)
  const monthDelta =
    Number(summaryBody.data.monthApprovedAmount) - Number(summaryBefore.monthApprovedAmount)
  expect(monthDelta, '本轮通过的 280 元应计入本月已通过增量').toBe(280)
  const monthText = Number(summaryBody.data.monthApprovedAmount)
    .toFixed(2)
    .replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const monthCard = page.locator('.summary-card').first()
  await expect(monthCard).toContainText('本月已通过')
  await expect(monthCard, '汇总卡应展示接口返回的本月金额').toContainText(monthText)
  await expect(page.locator('.el-table__row').first()).toBeVisible()
})
