import type { Locator, Page } from '@playwright/test'

import { businessToday } from '../helpers/business-date'
import { runCleanup, type CleanupStep } from '../helpers/cleanup'
import { test, expect } from './helpers/fixtures'
import { poll, type Oracle } from './helpers/oracle'
import { composeService, marker, runId } from './helpers/stack'
import {
  clickWorkItem,
  confirmMessageBox,
  decide,
  openWorkList,
  rowAcrossPages,
  uiLoginByApiExpectWork,
  uiLogout,
} from './helpers/ui'

/**
 * 审批设计器全链路验收（#585，A01/A02/A03/A10/A12/A13）：
 * 真实主栈（浏览器 + 真实 lingshu-oa-server + MySQL/Redis/MinIO）上从后台四步向导配置、
 * 模拟、发布，到员工提交真实报销单、部门负责人/财务审批、历史与条件判断记录查询。
 *
 * 数据策略：模板名称与报销事由带 runId 标记；财务审批用一次性测试账号（挂 finance 角色），
 * 结束恢复 `expense.claim` 原有绑定并清理测试账号。已发布模板按 ADR 0003 冻结不可删除，
 * 是唯一允许的残留（与 p1-1 相同）。
 */

interface TemplateRecord {
  id: number
  templateId?: number
  name: string
  status: number
  revision?: number
  templatePurpose?: string
  templateBusinessType?: string
  currentVersion?: boolean
  templateCurrentVersionId?: number
}

interface ClaimRecord {
  id: number
  reason?: string | null
  totalAmount: number
  status: number
  payStatus: number
  latestApproval?: { processId: number; status: number } | null
}

interface BusinessBindingRecord {
  businessType: string
  templateId?: number
  templateName?: string
}

interface FinanceUser {
  id: number
  username: string
  name: string
}

async function findTemplateRecord(oracle: Oracle, name: string): Promise<TemplateRecord> {
  for (let page = 1; page <= 30; page++) {
    const result = await oracle.call<{ records: TemplateRecord[]; total: number }>(
      'admin',
      'get',
      `/admin/process/processTemplate/${page}/100`,
    )
    const found = result.records.find((record) => record.name === name)
    if (found) return found
    if (page * 100 >= result.total) break
  }
  throw new Error(`审批模板列表里找不到 ${name}`)
}

async function businessBindingOf(
  oracle: Oracle,
  businessType: string,
): Promise<BusinessBindingRecord | undefined> {
  const bindings = await oracle.call<BusinessBindingRecord[]>(
    'admin',
    'get',
    '/admin/process/processTemplate/businessBindings',
  )
  return bindings.find((binding) => binding.businessType === businessType)
}

async function financeRoleId(oracle: Oracle): Promise<number> {
  const roles = await oracle.call<{
    records: { id: number; roleName: string; roleCode?: string }[]
  }>('admin', 'get', '/admin/system/sysRole/1/100?roleName=财务')
  const role = roles.records.find((item) => item.roleCode === 'finance')
  if (!role) throw new Error('演示种子缺少 finance 角色')
  return role.id
}

async function createFinanceUser(oracle: Oracle): Promise<FinanceUser> {
  const username = `fin${runId()}`.replace(/[^a-zA-Z0-9]/g, '').slice(0, 20)
  const name = '财务验收员'
  await oracle.call('admin', 'post', '/admin/system/sysUser/save', {
    username,
    name,
    password: '111111',
    phone: '',
    status: 1,
  })
  const id = await oracle.userId('admin', username)
  await oracle.assignRoles('admin', id, [await financeRoleId(oracle)])
  return { id, username, name }
}

async function findStartedByTemplate(
  oracle: Oracle,
  user: string,
  templateName: string,
): Promise<{ id: number; status: number; title?: string; processTemplateName?: string }> {
  for (let page = 1; page <= 20; page++) {
    const result = await oracle.workList(user, 'started', page, 100)
    const found = result.records.find(
      (record) =>
        record.processTemplateName === templateName || (record.title ?? '').includes(templateName),
    )
    if (found) return found
    if (page * 100 >= result.total) break
  }
  throw new Error(`${user} 的已发起列表里找不到模板 ${templateName}`)
}

async function claimByReason(oracle: Oracle, reason: string): Promise<ClaimRecord | undefined> {
  for (let page = 1; page <= 20; page++) {
    const result = await oracle.call<{ records: ClaimRecord[]; total: number }>(
      'alice',
      'get',
      `/admin/expense/my/${page}/100`,
    )
    const found = result.records.find((record) => record.reason === reason)
    if (found) return found
    if (page * 100 >= result.total) break
  }
  return undefined
}

async function claimDetail(oracle: Oracle, id: number): Promise<ClaimRecord> {
  return oracle.call<ClaimRecord>('alice', 'get', `/admin/expense/my/${id}`)
}

async function fillDate(page: Page, input: Locator, value: string): Promise<void> {
  await input.click()
  await input.fill(value)
  await input.press('Enter')
}

async function openSelectById(page: Page, selector: string): Promise<void> {
  await page
    .locator(selector)
    .locator('xpath=ancestor::div[contains(@class,"el-select__wrapper")]')
    .click()
}

async function selectByLabel(
  page: Page,
  scope: Page | Locator,
  labelSelector: string,
  optionName: string,
): Promise<void> {
  await scope
    .locator('.el-form-item')
    .filter({ has: page.locator(labelSelector) })
    .locator('.el-select__wrapper')
    .click()
  await page.getByRole('option', { name: optionName, exact: true }).click()
}

async function bindApproverIn(
  page: Page,
  container: Locator,
  sourceLabel: string,
  targetLabel?: string,
): Promise<void> {
  await container
    .locator('.flow-property-field')
    .filter({ hasText: /^审批人来源/ })
    .locator('.el-select')
    .click()
  await page.getByRole('option', { name: sourceLabel, exact: true }).click()
  if (targetLabel) {
    const label = sourceLabel === '角色' ? '角色' : sourceLabel === '岗位' ? '岗位' : '指定人员'
    await container
      .locator('.flow-property-field')
      .filter({ hasText: new RegExp(`^${label}`) })
      .locator('.el-select')
      .click()
    await page.getByRole('option', { name: targetLabel, exact: true }).click()
  }
}

async function rowMustExist(page: Page, name: string): Promise<Locator> {
  const row = await rowAcrossPages(page, name, 30)
  expect(row, `列表里应能翻页找到模板 ${name}`).toBeTruthy()
  return row!
}

test('桌面全链路：配置金额分支报销审批 → 模拟 → 发布 → 提交报销 → 两级审批 → 判断记录与付款', async ({
  page,
  oracle,
}) => {
  await oracle.ensureAliceInDemoDept()
  const templateName = marker('设计器验收')
  const reason = marker('设计器报销')
  const originalBinding = await businessBindingOf(oracle, 'expense.claim')
  expect(originalBinding?.templateId, '演示栈应已绑定 expense.claim 业务模板').toBeTruthy()

  let financeUser: FinanceUser | undefined
  let createdTemplateId: number | undefined
  let testError: unknown
  try {
    financeUser = await createFinanceUser(oracle)

    // ---------------- admin：四步向导从范例绑定并保存 ----------------
    await uiLoginByApiExpectWork(page, 'admin')
    await page.goto('/system/processSet/processTemplate')
    await expect(page.getByRole('heading', { name: '审批模板', level: 2 })).toBeVisible()
    await page.getByRole('button', { name: '新建', exact: true }).click()
    await expect(page.locator('#template-name')).toBeVisible()
    await page.locator('#template-name').fill(templateName)
    await openSelectById(page, '#template-type')
    await page.getByRole('option', { name: '演示审批', exact: true }).click()
    await selectByLabel(page, page, 'label[for="template-purpose"]', '指定业务单据')
    await selectByLabel(page, page, 'label[for="template-business-type"]', '报销单')
    await page.getByRole('button', { name: '下一步', exact: true }).click()
    await expect(
      page.getByText('业务单据审批由业务模块提供表单与取值', { exact: false }),
    ).toBeVisible()
    await expect(page.getByText('报销合计', { exact: false }).first()).toBeVisible()
    await page.getByRole('button', { name: '下一步', exact: true }).click()
    await expect(page.locator('.flow-canvas')).toBeVisible()

    await page.getByRole('button', { name: '从范例创建：金额分级审批', exact: true }).click()
    await page.locator('.flow-node[data-node-id="node_1"]').click()
    let properties = page.getByRole('complementary', { name: '节点属性' })
    await bindApproverIn(page, properties, '部门负责人')

    await page.locator('.flow-node[data-node-id="node_2"]').click()
    properties = page.getByRole('complementary', { name: '节点属性' })
    await bindApproverIn(page, properties, '角色', '财务')

    await page
      .locator('.flow-node--condition[data-node-id="cond_1"] .flow-node__name')
      .first()
      .click()
    const branch = page.locator('.branch-editor[data-branch-id="branch_1"]')
    await branch.locator('.el-select').nth(0).click()
    await page.getByRole('option', { name: '报销合计', exact: true }).click()
    await branch.locator('.el-select').nth(1).click()
    await page.getByRole('option', { name: '大于', exact: true }).click()
    await expect(branch.getByLabel('判断阈值')).toHaveValue('5000')
    await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('部门负责人')
    await expect(page.locator('.flow-node[data-node-id="node_2"]')).toContainText('角色：财务')
    await expect(page.locator('.flow-node--condition[data-node-id="cond_1"]')).toContainText(
      '报销合计 大于 5000',
    )

    await page.getByRole('button', { name: '下一步', exact: true }).click()
    await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
    await expect(page.locator('.publish-issue.is-blocking')).toHaveCount(0)
    await page.getByRole('button', { name: '提交保存', exact: true }).click()
    await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=/)
    await expect(page.getByText('保存状态：已保存', { exact: false })).toBeVisible()

    const saved = await findTemplateRecord(oracle, templateName)
    expect(saved.status).toBe(0)
    expect(saved.templatePurpose).toBe('BUSINESS')
    expect(saved.templateBusinessType).toBe('expense.claim')
    createdTemplateId = saved.templateId

    // 从列表发布入口进入发布检查（同一入口与模拟/发布共用）。
    await page.goto('/system/processSet/processTemplate')
    const savedRow = await rowMustExist(page, templateName)
    await expect(savedRow).toContainText('未发布')
    await savedRow.getByRole('button', { name: '发布' }).click()
    await page.getByRole('button', { name: '前往发布检查' }).click()
    await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
    await expect(
      page.getByText('审批节点 2 个 · 最长审批路径 2 步 · 分支 1 个', { exact: false }),
    ).toBeVisible()
    await expect(page.getByRole('button', { name: '发布', exact: true })).toBeDisabled()

    // 只读模拟：选择 alice，手填 5000.01，核对预计路径与审批人。
    await openSelectById(page, '#simulation-applicant')
    await page.locator('.el-select-dropdown__item:visible', { hasText: 'alice' }).first().click()
    await page.locator('#simulation-field-totalAmount').fill('5000.01')
    await page.getByRole('button', { name: '运行模拟', exact: true }).click()
    const result = page.locator('.simulation-result')
    await expect(result).toBeVisible()
    await expect(result).toContainText('模拟成功')
    const steps = result.locator('.simulation-steps')
    await expect(steps).toContainText('部门负责人审批')
    await expect(steps).toContainText('预计审批人：鲍勃')
    await expect(steps).toContainText('命中：超过 5000 元加审')
    await expect(steps).toContainText('财务负责人审批')
    await expect(steps).toContainText(`预计审批人：${financeUser.name}`)

    // 发布检查刷新：确认未覆盖默认分支风险警告，填写发布说明后发布。
    await expect(
      page.getByText('我已确认以上 1 项风险警告，确认发布', { exact: false }),
    ).toBeVisible()
    await page.locator('.publish-confirm .el-checkbox').click()
    await page.locator('#publish-release-note').fill('验收发布：超过 5000 元增加财务审批')
    const publishButton = page.getByRole('button', { name: '发布', exact: true })
    await expect(publishButton).toBeEnabled()
    await publishButton.click()
    await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)

    const published = await findTemplateRecord(oracle, templateName)
    expect(published.status).toBe(1)
    expect(published.templateCurrentVersionId).toBe(published.id)
    expect(published.currentVersion).toBe(true)

    // 列表行「设为业务绑定」把 expense.claim 切换到新模板。
    const publishedRow = await rowMustExist(page, templateName)
    await expect(publishedRow).toContainText('已发布')
    await publishedRow.getByRole('button', { name: '设为业务绑定' }).click()
    await confirmMessageBox(page)
    const bound = await poll(20_000, 500, async () => {
      const binding = await businessBindingOf(oracle, 'expense.claim')
      return binding?.templateId === saved.templateId ? binding : undefined
    })
    expect(bound, '设为业务绑定后 expense.claim 应指向新模板').toBeTruthy()

    // ---------------- alice：新建并提交真实报销单 5000.01 ----------------
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'alice')
    await page.goto('/work/my-expense')
    await expect(page.getByRole('heading', { name: '我的报销单' })).toBeVisible()
    await page.getByRole('button', { name: '新建报销' }).click()
    const formDialog = page.locator('.el-dialog', { hasText: '新建报销' })
    await expect(formDialog).toBeVisible()
    await formDialog.getByPlaceholder('提交审批时必填').fill(reason)
    const itemRow = formDialog.locator('.item-row').first()
    await fillDate(page, itemRow.getByPlaceholder('发生日期'), businessToday())
    await itemRow.locator('.el-select').first().click()
    await page.locator('.el-select-dropdown__item:visible', { hasText: '交通' }).first().click()
    await itemRow.getByPlaceholder('金额').fill('5000.01')
    await itemRow.getByPlaceholder('说明').fill('验收临界金额')
    await formDialog.getByRole('button', { name: '保存草稿' }).click()
    await expect(formDialog).toBeHidden()
    await expect(await rowAcrossPages(page, reason)).not.toBeNull()

    const draft = await poll(20_000, 500, async () => {
      const found = await claimByReason(oracle, reason)
      return found?.status === 0 ? found : undefined
    })
    expect(draft, '保存后应是草稿').toBeTruthy()
    expect(Number(draft!.totalAmount), '合计由服务端按明细重算').toBe(5000.01)

    await (await rowAcrossPages(page, reason))!
      .getByRole('button', { name: '提交', exact: true })
      .click()
    await confirmMessageBox(page)
    const submitted = await poll(20_000, 500, async () => {
      const found = await claimByReason(oracle, reason)
      return found?.status === 1 ? found : undefined
    })
    expect(submitted, '提交后报销单应进入审批中').toBeTruthy()
    const detail = await claimDetail(oracle, draft!.id)
    const processId = detail.latestApproval?.processId
    expect(processId, '提交应发起业务审批').toBeTruthy()

    expect(
      (await oracle.pendingRow('bob', processId!))?.taskId,
      '部门负责人 bob 应收到待处理',
    ).toBeTruthy()
    expect(
      await oracle.pendingRow(financeUser.username, processId!),
      '财务审批此时不应有待办',
    ).toBeUndefined()

    // ---------------- bob（部门负责人）：通过后进入金额条件分流 ----------------
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'bob')
    await clickWorkItem(page, templateName)
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    await decide(page, '通过')

    const afterDept = await poll(20_000, 500, async () => {
      const found = await claimDetail(oracle, draft!.id)
      return found.status === 1 ? found : undefined
    })
    expect(afterDept, '部门负责人通过后单据仍为审批中').toBeTruthy()
    expect(
      (await oracle.pendingRow(financeUser.username, processId!))?.taskId,
      '超过 5000 元应增加财务审批待办',
    ).toBeTruthy()

    // 真实分流后的条件判断记录：命中超过 5000 元分支，快照合计来自服务端重算。
    const conditionRecord = await poll(20_000, 500, async () => {
      const show = await oracle.call<{
        conditionRecords: Array<{
          conditionNodeId: string
          conditionNodeName: string
          templateVersionId: number
          templateVersionNo: number
          versionState: string
          selectedBranchId: string
          selectedBranchName: string
          defaultBranch: boolean
          fields: Array<{ field: string; label: string; value: string }>
        }>
      }>('alice', 'get', `/admin/process/show/${processId}`)
      return show.conditionRecords?.[0]
    })
    expect(conditionRecord, '真实分流应写入条件判断记录').toBeTruthy()
    expect(conditionRecord).toMatchObject({
      conditionNodeId: 'cond_1',
      conditionNodeName: '金额分级',
      templateVersionId: published.id,
      templateVersionNo: 1,
      versionState: 'CURRENT',
      selectedBranchId: 'branch_1',
      selectedBranchName: '超过 5000 元加审',
      defaultBranch: false,
    })
    expect(conditionRecord!.fields.find((field) => field.field === 'totalAmount')?.value).toBe(
      '5000.01',
    )

    // ---------------- 财务验收员（角色来源）：查看判断记录并通过 ----------------
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, financeUser.username)
    await clickWorkItem(page, templateName)
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    const recordSection = page.locator('.condition-record-section')
    await expect(recordSection).toContainText('金额分级')
    await expect(recordSection).toContainText('超过 5000 元加审')
    await expect(recordSection).toContainText('报销合计')
    await expect(recordSection).toContainText('5000.01')
    await decide(page, '通过')

    const approved = await poll(20_000, 500, async () => {
      const found = await claimDetail(oracle, draft!.id)
      return found.status === 2 ? found : undefined
    })
    expect(approved, '财务审批通过后报销单应翻已通过').toBeTruthy()
    expect(approved!.payStatus).toBe(0)

    // ---------------- alice：历史详情仍能按当时版本解释判断依据 ----------------
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'alice')
    await openWorkList(page, '已发起')
    await clickWorkItem(page, templateName)
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    const historySection = page.locator('.condition-record-section')
    await expect(historySection).toContainText('超过 5000 元加审')
    await expect(historySection).toContainText('5000.01')
    await expect(historySection).toContainText('当前生效版本')

    // ---------------- admin：台账登记付款 ----------------
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'admin')
    await page.goto('/business/expense/ledger')
    await expect(page.getByRole('heading', { name: '报销台账' })).toBeVisible()
    const ledgerRow = await rowAcrossPages(page, reason, 30)
    expect(ledgerRow, '已通过单据应出现在台账').not.toBeNull()
    await expect(ledgerRow!).toContainText('未付款')
    await ledgerRow!.getByRole('button', { name: '付款登记' }).click()
    await confirmMessageBox(page)
    const paid = await poll(20_000, 500, async () => {
      const found = await claimDetail(oracle, draft!.id)
      return found.payStatus === 1 ? found : undefined
    })
    expect(paid, '付款登记后单据应翻已付款').toBeTruthy()
  } catch (error) {
    testError = error
    throw error
  } finally {
    const steps: CleanupStep[] = []
    if (originalBinding?.templateId) {
      steps.push({
        label: '恢复 expense.claim 原业务绑定',
        run: () =>
          oracle.call(
            'admin',
            'put',
            '/admin/process/processTemplate/businessBindings/expense.claim',
            { templateId: originalBinding.templateId },
          ),
      })
    }
    if (financeUser) {
      steps.push({
        label: `清理财务测试账号 ${financeUser.username} 角色`,
        run: () => oracle.assignRoles('admin', financeUser!.id, []),
      })
      steps.push({
        label: `清理财务测试账号 ${financeUser.username}`,
        run: () =>
          oracle.call('admin', 'delete', `/admin/system/sysUser/remove/${financeUser!.id}`),
      })
    }
    if (createdTemplateId) {
      steps.push({
        label: `清理未发布模板 ${createdTemplateId}`,
        run: async () => {
          const record = await findTemplateRecord(oracle, templateName).catch(() => undefined)
          if (!record || record.status === 1) return
          await oracle.call('admin', 'delete', `/admin/process/processTemplate/remove/${record.id}`)
        },
      })
    }
    await runCleanup(testError, steps)
  }
})

test.describe('历史兼容', () => {
  test('旧包模板重启后按冻结产物恢复：原 ID 与在途审批仍有效可处理', async ({ page, oracle }) => {
    await oracle.ensureAliceInDemoDept()
    const admin = 'admin'
    const templateName = marker('旧包重启')
    const reason = marker('旧包在途')
    const typeId = await oracle.processTypeId(admin, '演示审批')
    const templateId = await oracle.publishTemplateWithRules(
      admin,
      templateName,
      `stk${runId()}rs`,
      [{ taskDefinitionKey: 'review', sourceType: 'DEPT_LEADER' }],
    )
    const before = await oracle.getTemplate(admin, templateId)
    const processId = await oracle.startApproval(
      'alice',
      { id: templateId, processTypeId: typeId },
      reason,
    )
    expect((await oracle.pendingRow('bob', processId))?.taskId).toBeTruthy()

    composeService('restart')
    const apiBase = (
      process.env.API_BASE_URL ||
      `${(process.env.DEMO_ORIGIN || 'http://localhost:9530').replace(/\/$/, '')}/dev-api`
    ).replace(/\/$/, '')
    await expect
      .poll(
        async () => {
          try {
            const response = await fetch(`${apiBase}/actuator/health/readiness`)
            if (!response.ok) return 'DOWN'
            const body = (await response.json()) as { status?: string }
            return body.status || 'UNKNOWN'
          } catch {
            return 'DOWN'
          }
        },
        { timeout: 90_000 },
      )
      .toBe('UP')

    const restored = await oracle.getTemplate(admin, templateId)
    expect(restored.id, '重启后原模板 ID 保留').toBe(templateId)
    expect(restored.status, '重启后模板仍为已发布').toBe(1)
    expect(restored.processDefinitionPath, '重启后仍指向原冻结产物').toBe(
      before.processDefinitionPath,
    )
    expect(
      (await oracle.pendingRow('bob', processId))?.taskId,
      '重启后在途审批任务仍可处理',
    ).toBeTruthy()

    await uiLoginByApiExpectWork(page, 'bob')
    await clickWorkItem(page, reason)
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    await decide(page, '通过')
    const finished = await poll(20_000, 500, async () => {
      const record = await oracle.findMarked('alice', 'started', reason)
      return record?.status === 2 ? record : undefined
    })
    expect(finished, '重启后在途审批应能继续处理并收口').toBeTruthy()
  })
})

test.describe('手机端', () => {
  test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })

  test('手机端抽屉编辑范例 → 模拟 → 发布通用审批 → 发起并由部门负责人通过', async ({
    page,
    oracle,
  }) => {
    await oracle.ensureAliceInDemoDept()
    const templateName = marker('手机设计器')
    let testError: unknown
    try {
      // ---------------- admin 手机端：范例创建 + 抽屉绑定审批人并保存 ----------------
      await uiLoginByApiExpectWork(page, 'admin')
      await page.goto('/system/processSet/templateSet')
      await page.locator('#template-name').fill(templateName)
      await openSelectById(page, '#template-type')
      await page.getByRole('option', { name: '演示审批', exact: true }).click()
      await page.getByRole('button', { name: '下一步', exact: true }).click()
      await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
      await page.getByRole('button', { name: '下一步', exact: true }).click()
      await expect(page.locator('.flow-canvas')).toBeVisible()
      await expect(
        page.getByText('提示：流程设计画布较宽，建议在桌面端操作；手机端可在抽屉中编辑节点属性。'),
      ).toBeVisible()

      await page.getByRole('button', { name: '从范例创建：单级审批', exact: true }).click()
      await page.locator('.flow-node[data-node-id="node_1"]').click()
      const drawer = page.getByRole('dialog', { name: '节点属性' })
      await expect(drawer).toBeVisible()
      await drawer.locator('#design-node-name').fill('手机端负责人审批')
      await bindApproverIn(page, drawer, '部门负责人')
      await drawer.getByRole('button', { name: '关闭此对话框' }).click()
      await expect(drawer).toBeHidden()

      await page.getByRole('button', { name: '下一步', exact: true }).click()
      await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
      await page.getByRole('button', { name: '提交保存', exact: true }).click()
      await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=/)
      await expect(page.getByText('保存状态：已保存', { exact: false })).toBeVisible()

      const saved = await findTemplateRecord(oracle, templateName)
      expect(saved.status).toBe(0)

      // 重新进入发布检查：手机端运行模拟并发布。
      await page.goto(`/system/processSet/templateSet?id=${saved.id}&step=3`)
      await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
      await expect(
        page.getByText('审批节点 1 个 · 最长审批路径 1 步 · 分支 0 个', { exact: false }),
      ).toBeVisible()
      await openSelectById(page, '#simulation-applicant')
      await page.locator('.el-select-dropdown__item:visible', { hasText: 'alice' }).first().click()
      await page.getByRole('button', { name: '运行模拟', exact: true }).click()
      const result = page.locator('.simulation-result')
      await expect(result).toBeVisible()
      await expect(result).toContainText('模拟成功')
      await expect(result).toContainText('预计审批人：鲍勃')
      await page.locator('#publish-release-note').fill('手机端验收发布：单级通用审批')
      const publishButton = page.getByRole('button', { name: '发布', exact: true })
      await expect(publishButton).toBeEnabled()
      await publishButton.click()
      await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)

      const published = await findTemplateRecord(oracle, templateName)
      expect(published.status).toBe(1)

      // 手机端无横向溢出（发布检查与列表两处关键页）。
      const viewport = await page.evaluate(() => ({
        width: window.innerWidth,
        documentWidth: document.documentElement.scrollWidth,
      }))
      expect(viewport.documentWidth).toBeLessThanOrEqual(viewport.width)

      // ---------------- alice 手机端：从通用入口发起 ----------------
      await uiLogout(page)
      await uiLoginByApiExpectWork(page, 'alice')
      await page.goto('/work/start')
      await expect(page.getByRole('heading', { name: '发起审批', level: 2 })).toBeVisible()
      await page.locator('.template-card', { hasText: templateName }).click()
      await expect(page.getByRole('heading', { name: templateName, level: 2 })).toBeVisible()
      await page.getByRole('button', { name: '提交', exact: true }).click()
      await expect(page.getByRole('heading', { name: '已发起', level: 2 })).toBeVisible()

      const started = await poll(20_000, 500, async () => {
        const record = await findStartedByTemplate(oracle, 'alice', templateName).catch(
          () => undefined,
        )
        return record ? record : undefined
      })
      expect(started, '手机端提交后应生成真实审批').toBeTruthy()

      // ---------------- bob 手机端：待处理通过 ----------------
      await uiLogout(page)
      await uiLoginByApiExpectWork(page, 'bob')
      await clickWorkItem(page, templateName)
      await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
      await decide(page, '通过')

      const finished = await poll(20_000, 500, async () => {
        const record = await findStartedByTemplate(oracle, 'alice', templateName).catch(
          () => undefined,
        )
        return record?.status === 2 ? record : undefined
      })
      expect(finished, '部门负责人通过后审批应已通过').toBeTruthy()
    } catch (error) {
      testError = error
      throw error
    } finally {
      await runCleanup(testError, [
        {
          label: `清理未发布模板 ${templateName}`,
          run: async () => {
            const record = await findTemplateRecord(oracle, templateName).catch(() => undefined)
            if (!record || record.status === 1) return
            await oracle.call(
              'admin',
              'delete',
              `/admin/process/processTemplate/remove/${record.id}`,
            )
          },
        },
      ])
    }
  })
})
