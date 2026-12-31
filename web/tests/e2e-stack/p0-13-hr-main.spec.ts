import type { Locator, Page } from '@playwright/test'

import { test, expect } from './helpers/fixtures'
import { ApiFailure, poll, type Oracle } from './helpers/oracle'
import { runCleanup } from '../helpers/cleanup'
import { marker } from './helpers/stack'
import { clickWorkItem, decide, uiLoginByApiExpectWork, uiLogout } from './helpers/ui'

/**
 * P0-13（#380）：W2 人事主路径的桌面闭环（ADR 0071）。
 *
 * admin 在真实 UI 建档并绑定账号（组织同事务写回 sys_user）→ 劳动合同页新增并续签 →
 * 员工详情发起调岗（草稿 + 重提）→ bob（部门负责人）审批通过 → 异动台账出现调岗行 →
 * 再发起离职 → bob 审批通过 → 档案置离职、账号停用、原有令牌失效。
 *
 * 造数：演示种子给出岗位（演示专员/演示主管）、演示部门与四条不绑账号的示范档案；
 * 本用例用 oracle 先建一个临时账号（用户名带 runId 标记），再用 UI 建档并绑定它，
 * 从而不碰演示账号（演示档案未绑账号，既有 p0-9/p0-11 需要能改 alice 的账号部门）。
 * 所有持久化断言走 oracle，UI 只做操作与页面存在性；fresh volume 由整轮脚本保证。
 */

interface CreatedUser {
  id: number
}

interface PendingProcess {
  id: number
  taskId?: string
  status: number
}

interface EmployeeRecord {
  id: number
  employeeNo: string
  name: string
  userId?: number | null
  postId: number
  status: number
  leaveDate?: string | null
  transfers?: { id: number; status: number; approval?: { processId: number } | null }[]
  resigns?: { id: number; status: number; approval?: { processId: number } | null }[]
}

interface ChangeRecord {
  employeeId: number
  changeType: number
  businessType?: string | null
  reason?: string | null
}

async function createAccount(oracle: Oracle, username: string, name: string): Promise<CreatedUser> {
  await oracle.call('admin', 'post', '/admin/system/sysUser/save', {
    username,
    name,
    password: '111111',
    phone: '',
    status: 1,
  })
  const page = await oracle.call<{ records: { id: number; username: string }[] }>(
    'admin',
    'get',
    `/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
  )
  const found = page.records.find((record) => record.username === username)
  if (!found) throw new Error(`创建后用户列表里找不到 ${username}`)
  return { id: found.id }
}

/** 关掉员工详情抽屉：遮罩会挡住顶栏的用户菜单。 */
async function closeDrawer(page: Page): Promise<void> {
  const drawer = page.locator('.el-drawer')
  if ((await drawer.count()) > 0 && (await drawer.isVisible())) {
    await page.keyboard.press('Escape')
    await expect(drawer).toBeHidden()
  }
}

/** 按标签精确取一个 el-form-item（hasText 会被提示文案里的同名单词误命中）。 */
function field(scope: Locator, label: string): Locator {
  return scope.locator(`.el-form-item:has(.el-form-item__label:text-is("${label}"))`)
}

/** 在指定 el-form-item 的日期选择器里填 yyyy-MM-dd 并确认。 */
async function fillDate(page: Page, item: Locator, value: string): Promise<void> {
  const input = item.locator('input').first()
  await input.click()
  await input.fill(value)
  await input.press('Enter')
}

async function createArchiveViaUi(
  page: Page,
  fields: { name: string; phone: string; accountName: string },
): Promise<void> {
  await page.goto('/business/hr/employee')
  await expect(page.getByRole('heading', { name: '员工档案' })).toBeVisible()
  await page.getByRole('button', { name: '新建档案' }).click()

  const dialog = page.locator('.el-dialog', { hasText: '新建员工档案' })
  await expect(dialog).toBeVisible()
  await field(dialog, '姓名').locator('input').fill(fields.name)
  await field(dialog, '手机').locator('input').fill(fields.phone)
  await fillDate(page, field(dialog, '入职日期'), '2026-02-01')

  // 部门：树选择器在下拉里点演示部门节点。
  await field(dialog, '部门').locator('.el-select').click()
  await page.locator('.el-tree-node__content:visible', { hasText: '演示部门' }).first().click()

  // 主岗位：单选演示专员。
  await field(dialog, '主岗位').locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible', { hasText: '演示专员' }).first().click()

  // 绑定账号：候选标签「姓名（用户名）」。
  await field(dialog, '绑定账号').locator('.el-select').click()
  await page
    .locator('.el-select-dropdown__item:visible', { hasText: fields.accountName })
    .first()
    .click()

  await dialog.getByRole('button', { name: '确定' }).click()
  await expect(dialog).toBeHidden()
}

test('W2 人事主路径：建档写回组织 → 合同 → 调岗/离职审批 → 异动台账与账号失效', async ({
  page,
  oracle,
}) => {
  const tag = marker('人事主路径')
  const username = tag.replace(/[^a-zA-Z0-9]/g, '').slice(0, 16)
  const name = nameOf(username)
  const accountName = `${name}（${username}）`

  // 造一个临时账号（UI 建档时绑定它，验证组织写回）。
  const account = await createAccount(oracle, username, name)
  let testError: unknown
  try {
    await uiLoginByApiExpectWork(page, 'admin')
    await createArchiveViaUi(page, {
      name: name,
      phone: '13900001234',
      accountName,
    })

    // 档案经 oracle 读：工号生成、组织绑定、账号部门/岗位同事务写回。
    const created = await poll(20_000, 500, async () => {
      const pageResult = await oracle.call<{ records: EmployeeRecord[] }>(
        'admin',
        'get',
        `/admin/hr/employee/1/20?keyword=${encodeURIComponent(name)}`,
      )
      return pageResult.records.find((record) => record.name === name)
    })
    expect(created, '建档后档案列表应能按姓名找到').toBeTruthy()
    const employeeId = created!.id
    expect(created!.employeeNo).toMatch(/^EMP\d+$/)
    const account = await oracle.call<{ deptId?: number; postIds?: number[] }>(
      'admin',
      'get',
      `/admin/system/sysUser/get/${await accountIdOf(oracle, username)}`,
    )
    expect(account.deptId, '建档绑定账号后部门应写回').toBeTruthy()
    expect(account.postIds?.length, '建档绑定账号后主岗位应写回').toBe(1)

    // 劳动合同：新增 + 续签。
    await page.goto('/business/hr/contract')
    await expect(page.getByRole('heading', { name: '劳动合同' })).toBeVisible()
    await page.getByRole('button', { name: '新增合同' }).click()
    const addDialog = page.locator('.el-dialog', { hasText: '新增劳动合同' })
    await expect(addDialog).toBeVisible()
    await field(addDialog, '员工').locator('.el-select').click()
    await page
      .locator('.el-select-dropdown__item:visible', {
        hasText: `${name}（${created!.employeeNo}）`,
      })
      .first()
      .click()
    await fillDate(page, field(addDialog, '结束日期'), '2027-02-01')
    await addDialog.getByRole('button', { name: '确定' }).click()
    await expect(addDialog).toBeHidden()

    const contract = await poll(20_000, 500, async () => {
      const rows = await oracle.call<
        { id: number; employeeId: number; status: number; startDate: string }[]
      >('admin', 'get', `/admin/hr/contract/by-employee/${employeeId}`)
      return rows.find((row) => row.status === 1)
    })
    expect(contract, '新增合同后应有生效合同').toBeTruthy()

    // 续签：首行点「续签」，填新结束日期。
    const contractRow = page.locator('.el-table__row', { hasText: name }).first()
    await expect(contractRow).toBeVisible()
    await contractRow.getByRole('button', { name: '续签' }).click()
    const renewDialog = page.locator('.el-dialog', { hasText: '续签劳动合同' })
    await expect(renewDialog).toBeVisible()
    await fillDate(page, field(renewDialog, '结束日期'), '2029-02-01')
    await renewDialog.getByRole('button', { name: '确定' }).click()
    await expect(renewDialog).toBeHidden()

    const renewed = await poll(20_000, 500, async () => {
      const rows = await oracle.call<{ id: number; status: number }[]>(
        'admin',
        'get',
        `/admin/hr/contract/by-employee/${employeeId}`,
      )
      return rows.length === 2 && rows.some((row) => row.status === 2) ? rows : undefined
    })
    expect(renewed, '续签后旧合同置已续签、新合同生效').toBeTruthy()

    // 调岗：员工详情抽屉 → 发起调岗 → 保存草稿 → 重提（提交审批）。
    await page.goto('/business/hr/employee')
    const employeeRow = page.locator('.el-table__row', { hasText: name }).first()
    await expect(employeeRow).toBeVisible()
    await employeeRow.getByRole('button', { name: '详情' }).click()
    const drawer = page.locator('.el-drawer')
    await expect(drawer.getByText(`${name}（${created!.employeeNo}）`)).toBeVisible()

    await drawer.getByRole('button', { name: '发起调岗' }).click()
    const transferDialog = page.locator('.el-dialog', { hasText: '发起调岗' })
    await expect(transferDialog).toBeVisible()
    await field(transferDialog, '新部门').locator('.el-select').click()
    await page.locator('.el-tree-node__content:visible', { hasText: '演示部门' }).first().click()
    await field(transferDialog, '新岗位').locator('.el-select').click()
    await page.locator('.el-select-dropdown__item:visible', { hasText: '演示主管' }).first().click()
    await fillDate(page, field(transferDialog, '生效日期'), '2026-09-01')
    await transferDialog
      .locator('.el-form-item', { hasText: '原因' })
      .locator('textarea')
      .fill(marker('调岗reason'))
    await transferDialog.getByRole('button', { name: '保存草稿' }).click()
    await expect(transferDialog).toBeHidden()

    // 抽屉里的单据行出现草稿，点「重提」提交审批（提交标识由页面生成）。
    const transferRow = drawer.locator('.el-table__row', { hasText: '调岗' }).first()
    await expect(transferRow).toBeVisible()
    await transferRow.getByRole('button', { name: '重提' }).click()

    const submitted = await poll(20_000, 500, async () => {
      const detail = await oracle.call<EmployeeRecord>(
        'admin',
        'get',
        `/admin/hr/employee/get/${employeeId}`,
      )
      const transfer = detail.transfers?.find((item) => item.status === 1)
      return transfer?.approval?.processId ? transfer : undefined
    })
    expect(submitted, '调岗单应提交为审批中并带审批 id').toBeTruthy()
    await closeDrawer(page)

    // bob（发起人 admin 所在部门演示部门的负责人）收到待处理并经真实 UI 通过。
    const transferProcess = await poll(20_000, 500, () =>
      pendingOf(oracle, submitted!.approval!.processId),
    )
    expect(transferProcess, 'bob 应收到调岗待处理').toBeTruthy()

    // 审批标题是「<发起人姓名>发起<模板名>申请」，按模板名定位（调岗/离职两份模板不同）。
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'bob')
    await clickWorkItem(page, '演示调岗审批')
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    await decide(page, '通过')

    const transferred = await poll(20_000, 500, async () => {
      const detail = await oracle.call<EmployeeRecord>(
        'admin',
        'get',
        `/admin/hr/employee/get/${employeeId}`,
      )
      return detail.transfers?.find((item) => item.id === submitted!.id && item.status === 2)
    })
    expect(transferred, '调岗单应翻到通过').toBeTruthy()

    // 异动台账：调岗行出现且来源单据是 hr.transfer。
    const changes = await poll(20_000, 500, async () => {
      const rows = await oracle.call<{ records: ChangeRecord[] }>(
        'admin',
        'get',
        '/admin/hr/change/1/100',
      )
      const mine = rows.records.filter((record) => record.employeeId === employeeId)
      return mine.some((record) => record.businessType === 'hr.transfer') ? mine : undefined
    })
    expect(changes, '调岗通过后应写调岗异动').toBeTruthy()

    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'admin')
    await page.goto('/business/hr/change')
    await expect(page.getByRole('heading', { name: '异动记录' })).toBeVisible()
    await page.getByPlaceholder('工号 / 姓名').fill(name)
    await page.getByRole('button', { name: '搜索', exact: true }).click()
    await expect(page.locator('.el-table__row', { hasText: name }).first()).toBeVisible()
    await expect(page.locator('.el-table__row', { hasText: '调岗' }).first()).toBeVisible()

    // 离职：同一员工详情发起离职 → bob 审批 → 档案离职 + 账号停用 + 令牌失效。
    await page.goto('/business/hr/employee')
    const rowForResign = page.locator('.el-table__row', { hasText: name }).first()
    await rowForResign.getByRole('button', { name: '详情' }).click()
    const resignDrawer = page.locator('.el-drawer')
    await resignDrawer.getByRole('button', { name: '发起离职' }).click()
    const resignDialog = page.locator('.el-dialog', { hasText: '发起离职' })
    await expect(resignDialog).toBeVisible()
    await fillDate(page, field(resignDialog, '离职日期'), '2026-10-01')
    await field(resignDialog, '离职原因').locator('.el-select').click()
    await page.locator('.el-select-dropdown__item:visible', { hasText: '个人原因' }).first().click()
    await resignDialog.getByRole('button', { name: '保存草稿' }).click()
    await expect(resignDialog).toBeHidden()

    const resignRow = resignDrawer.locator('.el-table__row', { hasText: '离职' }).first()
    await expect(resignRow).toBeVisible()
    await resignRow.getByRole('button', { name: '重提' }).click()

    const resignSubmitted = await poll(20_000, 500, async () => {
      const detail = await oracle.call<EmployeeRecord>(
        'admin',
        'get',
        `/admin/hr/employee/get/${employeeId}`,
      )
      return detail.resigns?.find((item) => item.status === 1 && item.approval?.processId)
    })
    expect(resignSubmitted, '离职单应提交为审批中').toBeTruthy()
    await closeDrawer(page)

    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'bob')
    await clickWorkItem(page, '演示离职审批')
    await expect(page.getByRole('heading', { name: '审批流转记录' })).toBeVisible()
    await decide(page, '通过')

    const resigned = await poll(20_000, 500, async () => {
      const detail = await oracle.call<EmployeeRecord>(
        'admin',
        'get',
        `/admin/hr/employee/get/${employeeId}`,
      )
      return detail.status === 0 ? detail : undefined
    })
    expect(resigned?.leaveDate, '离职通过后档案置离职并记离职日期').toBe('2026-10-01')

    const resignChange = await poll(20_000, 500, async () => {
      const rows = await oracle.call<{ records: ChangeRecord[] }>(
        'admin',
        'get',
        '/admin/hr/change/1/100',
      )
      return rows.records.find(
        (record) => record.employeeId === employeeId && record.businessType === 'hr.resign',
      )
    })
    expect(resignChange, '离职通过后应写离职异动').toBeTruthy()
    // bob 无 /business/hr/change 菜单，切回 admin 后再打开异动台账核对「原因」显示字典标签（ADR 0071 §异动）。
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'admin')
    await page.goto('/business/hr/change')
    await expect(page.getByRole('heading', { name: '异动记录' })).toBeVisible()
    await page.getByPlaceholder('工号 / 姓名').fill(name)
    await page.getByRole('button', { name: '搜索', exact: true }).click()
    const ledgerRow = page
      .locator('.el-table__row', { hasText: name })
      .filter({ hasText: '离职' })
      .first()
    await expect(ledgerRow).toBeVisible()
    await expect(ledgerRow, '异动台账原因列显示字典标签').toContainText('个人原因')

    // 账号停用：原口令登录返回 209（账号已停用）。
    const loginAfterResign = await oracle.raw('post', '/admin/system/index/login', {
      username,
      password: '111111',
    })
    expect(loginAfterResign.code, '离职通过后账号已停用').toBe(209)
  } catch (error) {
    testError = error
    throw error
  } finally {
    // 档案一旦绑定账号就被服务端删除保护（201 该用户已绑定人事档案）：按设计保留档案绑定账号，
    // 其余删除失败一律暴露为清理失败，不再静默吞掉。
    await runCleanup(testError, [
      {
        label: `清理临时账号 ${username}`,
        run: async () => {
          try {
            await oracle.call('admin', 'delete', `/admin/system/sysUser/remove/${account.id}`)
          } catch (error) {
            if (
              error instanceof ApiFailure &&
              error.code === 201 &&
              error.message.includes('该用户已绑定人事档案')
            ) {
              return
            }
            throw error
          }
        },
      },
    ])
  }
})

/** 姓名 ≤20 字符且每轮唯一：取用户名尾 8 位。 */
function nameOf(username: string): string {
  return `人${username.slice(-8)}`
}

async function accountIdOf(oracle: Oracle, username: string): Promise<number> {
  const page = await oracle.call<{ records: { id: number; username: string }[] }>(
    'admin',
    'get',
    `/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
  )
  const found = page.records.find((record) => record.username === username)
  if (!found) throw new Error(`找不到账号 ${username}`)
  return found.id
}

async function pendingOf(oracle: Oracle, processId: number): Promise<PendingProcess | undefined> {
  for (let page = 1; page <= 20; page += 1) {
    const result = await oracle.workList('bob', 'pending', page, 100)
    const found = result.records.find((record) => record.id === processId)
    if (found) return found
    if (page * 100 >= result.total) break
  }
  return undefined
}
