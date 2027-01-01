import { test, expect } from './helpers/fixtures'
import { poll } from './helpers/oracle'
import { uiLoginByApiExpectWork } from './helpers/ui'

/**
 * P1-14（#242，ADR 0060）：定时任务页的真实栈验收。
 *
 * admin（super_admin 全授予）登录后：任务表由启动登记产生（demo 任务
 * demoLogMonitorJob 种成 disabled 行），页面无新增/删除入口；disabled 任务允许
 * 手动执行一次（#238 明确语义），异步触发后执行记录出现在抽屉里（触发方式
 * 「手动执行」）；cron 编辑非法值吃服务端 201 文案，合法值保存后行上刷新。
 * user（无监控授予）直达回落工作台。
 */

const DEMO_JOB = '演示：示例日志任务'

test('授予后定时任务页打开并渲染启动登记的任务行', async ({ page }) => {
  await uiLoginByApiExpectWork(page, 'admin')

  await page.goto('/monitor/job')
  await expect(page).toHaveURL(/\/monitor\/job$/)
  await expect(page.getByRole('heading', { name: '定时任务', exact: true })).toBeVisible()
  await expect(page.locator('.shell-breadcrumb')).toContainText('系统监控')
  await expect(page.locator('.app-sidebar').getByText('定时任务', { exact: true })).toBeVisible()

  // demo 任务行可见：bean 存活（无「异常」标签），默认停用（开关关着但可操作）。
  const demoRow = page.locator('.el-table__row', { hasText: DEMO_JOB })
  await expect(demoRow).toBeVisible()
  await expect(demoRow.locator('.broken-tag')).toHaveCount(0)
  await expect(demoRow.locator('.el-switch:not(.is-disabled)')).toBeVisible()
  await expect(demoRow).toContainText('demoLogMonitorJob')
  await expect(demoRow).toContainText('禁止')

  // 任务行由启动登记产生：页面不提供新增与删除（ADR 0060）。
  await expect(page.getByRole('button', { name: '新增' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '删除' })).toHaveCount(0)
})

test('disabled 的 demo 任务手动执行一次后记录出现在抽屉', async ({ page, oracle }) => {
  await uiLoginByApiExpectWork(page, 'admin')

  await page.goto('/monitor/job')
  const demoRow = page.locator('.el-table__row', { hasText: DEMO_JOB })
  await expect(demoRow).toBeVisible()

  // 二次确认 → 异步触发 → 「已触发」提示。
  await demoRow.getByRole('button', { name: '执行一次' }).click()
  await expect(page.locator('.el-message-box')).toContainText(DEMO_JOB)
  await page.locator('.el-message-box').getByRole('button', { name: '确定' }).click()
  await expect(page.locator('.el-message')).toContainText('已触发')

  // 执行是异步落库的：先轮询执行记录接口确认记录已写入，再打开抽屉重读。
  const jobs = await oracle.call<{ id: number; beanName: string }[]>(
    'admin',
    'get',
    '/admin/monitor/jobs',
  )
  const demoId = jobs.find((job) => job.beanName === 'demoLogMonitorJob')?.id
  expect(demoId, '启动登记应包含 demoLogMonitorJob').toBeTruthy()
  const executed = await poll(20_000, 500, async () => {
    const logs = await oracle.call<{ triggerType?: number; status?: number }[]>(
      'admin',
      'get',
      `/admin/monitor/jobs/${demoId}/logs?limit=20`,
    )
    return logs.find((log) => log.triggerType === 2 && log.status === 1)
  })
  expect(executed, '手动执行记录应落库').toBeTruthy()

  await demoRow.getByRole('button', { name: '执行记录' }).click()
  const drawer = page.locator('.el-drawer')
  await expect(drawer).toBeVisible()
  const drawerRecord = drawer
    .locator('.el-table__row', { hasText: '手动执行' })
    .filter({ hasText: '成功' })
  await expect(drawerRecord.first()).toBeVisible()
  await expect(drawer).toContainText(DEMO_JOB)

  // 抽屉列齐：触发方式 / 状态 / 开始时间 / 耗时。
  await expect(page.locator('.el-drawer')).toContainText('触发方式')
  await expect(page.locator('.el-drawer')).toContainText('开始时间')
  await expect(page.locator('.el-drawer')).toContainText('耗时')
})

test('编辑弹窗：非法 cron 吃服务端 201 文案，合法保存后行上刷新', async ({ page, oracle }) => {
  await uiLoginByApiExpectWork(page, 'admin')

  await page.goto('/monitor/job')
  const demoRow = page.locator('.el-table__row', { hasText: DEMO_JOB })
  await expect(demoRow).toBeVisible()

  await demoRow.getByRole('button', { name: '编辑' }).click()
  const dialog = page.locator('.el-dialog')
  await expect(dialog).toContainText(DEMO_JOB)
  await expect(dialog.locator('.cron-hints')).toBeVisible()

  const cronInput = dialog.locator('.cron-input input')
  // 初始值即登记的默认 cron（表单从行回读）；收尾按这个原值还原。
  const originalCron = await cronInput.inputValue()

  // 收尾（finally）：直接走 oracle 还原 demo 任务的 cron（服务端「有行不覆盖用户改过的
  // cron」，不还原会永久漂移），并回读确认业务码与 cron 都真的恢复。
  const jobs = await oracle.call<{ id: number; beanName: string }[]>(
    'admin',
    'get',
    '/admin/monitor/jobs',
  )
  const demoId = jobs.find((job) => job.beanName === 'demoLogMonitorJob')?.id
  expect(demoId).toBeTruthy()

  try {
    // 非法 cron：服务端 201 文案回显在弹窗内，弹窗不关。
    await cronInput.fill('not a cron')
    await dialog.getByRole('button', { name: '保存' }).click()
    await expect(dialog).toContainText('cron 表达式不合法')
    await expect(dialog).toBeVisible()

    // 合法值保存成功：提示已保存（失败分支的请求层 toast 可能还在屏上，按文案过滤），
    // 行上 cron 刷新为输入值。
    await cronInput.fill('0 0 * * * ?')
    await dialog.getByRole('button', { name: '保存' }).click()
    await expect(page.locator('.el-message', { hasText: '已保存' })).toBeVisible()
    await expect(demoRow).toContainText('0 0 * * * ?')
  } finally {
    await oracle.call('admin', 'put', `/admin/monitor/jobs/${demoId}`, { cron: originalCron })
    const restored = await oracle.call<{ id: number; cron: string }[]>(
      'admin',
      'get',
      '/admin/monitor/jobs',
    )
    expect(restored.find((job) => job.id === demoId)?.cron, '收尾应还原 demo 任务 cron').toBe(
      originalCron,
    )
  }
})

test('没有监控授予的 user 直达定时任务页回落工作台', async ({ page }) => {
  await uiLoginByApiExpectWork(page, 'user')

  await page.goto('/monitor/job')
  await expect(page).toHaveURL(/\/workbench$/)
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
})
