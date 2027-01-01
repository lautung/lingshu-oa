import { expect, type Locator, type Page, type Response } from '@playwright/test'

import { isNextPageRequest, pagedRequestInfo } from '../../helpers/pagination'
import { PASSWORD } from './oracle'
import { stackOrigin } from './origin'

/**
 * UI 主路径操作（#121 §6）：真实浏览器操作灵枢办公 Web 前端，断言交给各 spec 里的 oracle。
 * 选择器与 mock e2e（tests/e2e）保持一致——同一套 UI，同一套文案。
 */

export async function uiLogin(page: Page, username: string, password = PASSWORD): Promise<void> {
  await page.goto('/login')
  await page.getByPlaceholder('用户名').fill(username)
  await page.getByPlaceholder('密码').fill(password)
  await page.getByRole('button', { name: '登录' }).click()
}

/**
 * 登录后先确认落点是工作台（#229），再显式进待处理。
 * 既有用例都以待处理为起点；落点由 p0-1/p1-9 单独断言，避免所有 spec 重写。
 */
export async function uiLoginExpectWork(page: Page, username: string): Promise<void> {
  await uiLogin(page, username)
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/workbench$/)

  await page.getByRole('button', { name: '处理待办', exact: true }).click()
  await expect(page.getByRole('heading', { name: '待处理', exact: true })).toBeVisible()
}

/**
 * 与 {@link uiLoginExpectWork} 相同落点，但走真实后端登录接口 + 会话 cookie，跳过登录表单
 * 逐个输入的 UI 交互（#613 T13：60 个功能用例共 114 次登录，登录 UI 由 p0-1-auth / p1-9-workbench
 * 单独覆盖）。后端登录、会话 cookie 与外壳初始化仍是真栈行为，不 mock。
 */
export async function uiLoginByApiExpectWork(page: Page, username: string): Promise<void> {
  const origin = stackOrigin()
  const response = await page.request.post(`${origin}/dev-api/admin/system/index/login`, {
    data: { username, password: PASSWORD },
  })
  if (!response.ok()) throw new Error(`登录接口失败：HTTP ${response.status()}`)
  const payload = (await response.json()) as {
    code: number
    message?: string
    data?: { token?: string }
  }
  if (payload.code !== 200 || !payload.data?.token) {
    throw new Error(`登录失败 ${username}: code=${payload.code} ${payload.message ?? ''}`)
  }
  await page
    .context()
    .addCookies([{ name: 'lingshu_oa_client_token', value: payload.data.token, url: `${origin}/` }])
  await page.goto('/workbench')
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/workbench$/)

  await page.getByRole('button', { name: '处理待办', exact: true }).click()
  await expect(page.getByRole('heading', { name: '待处理', exact: true })).toBeVisible()
}

// 办事列表的定位/等待/翻页收在共享 helper（#226）：这里只 re-export，
// 避免 security 套件再出现一份没跟上 #169 的副本。
export {
  clickWorkItem,
  expectWorkItemVisible,
  expectWorkListLoaded,
  nextWorkListPage,
  walkWorkList,
  workItem,
  workListItems,
} from '../../helpers/work-list'

export async function openWorkList(page: Page, title: string): Promise<void> {
  // 侧栏链接与面包屑都叫「待处理」：列表入口固定在侧栏，面包屑只用于回到列表。
  await page.locator('.app-sidebar').getByRole('link', { name: title }).click()
  await expect(page.getByRole('heading', { name: title, level: 2 })).toBeVisible()
}

export function topModules(page: Page): Locator {
  return page.locator('.rail-nav-item')
}

export async function uiSwitchModule(page: Page, title: string): Promise<void> {
  await page.locator('.rail-nav-item', { hasText: title }).click()
}

export async function uiLogout(page: Page): Promise<void> {
  await page.locator('.user-trigger').click()
  await page.locator('.logout-btn').click()
  await expect(page.getByPlaceholder('用户名')).toBeVisible()
}

/** 灵枢办公发起页的演示表单：请假原因 + 请假天数（演示模板 formProps）。 */
export async function fillDemoForm(
  page: Page,
  fields: { reason: string; days?: string },
): Promise<void> {
  const reasonItem = page.locator('.el-form-item', { hasText: '请假原因' })
  await reasonItem.locator('input').first().fill(fields.reason)
  const daysItem = page.locator('.el-form-item', { hasText: '请假天数' })
  await daysItem
    .locator('input')
    .first()
    .fill(fields.days ?? '1')
}

// 提交成功即跳已发起；行存在性由调用方的 oracle 断言（该列表随轮次增长，不靠翻页找新行）。
export async function submitStart(page: Page): Promise<void> {
  await page.getByRole('button', { name: '提交', exact: true }).click()
  await expect(page.getByRole('heading', { name: '已发起', level: 2 })).toBeVisible()
}

/** 发起页上传附件并等它确认进入附件列表。 */
export async function uploadStartAttachment(
  page: Page,
  file: { name: string; contentType: string; body: Buffer },
): Promise<void> {
  await page.locator('.attachment-section input[type="file"]').setInputFiles({
    name: file.name,
    mimeType: file.contentType,
    buffer: file.body,
  })
  // 文件名在上传开始即乐观渲染（未确认行也会出现，#192）；提交会撞 busy 守卫被静默拒绝，
  // 必须等确认态正信号——行内出现「删除」按钮（未确认/中断行只有重新选择或继续未完成文件）。
  const row = page.locator('.attachment-section li', { hasText: file.name })
  await expect(row).toBeVisible()
  await expect(row.getByRole('button', { name: '删除', exact: true })).toBeVisible()
}

/** 在详情页点「通过 / 拒绝」，等待跳转到已处理列表并出现结果文案。 */
export async function decide(page: Page, action: '通过' | '拒绝'): Promise<void> {
  await page.getByRole('button', { name: action, exact: true }).click()
  await expect(page.getByRole('heading', { name: '已处理', level: 2 })).toBeVisible()
  await expect(page.getByText(action === '通过' ? '审批通过' : '审批拒绝').first()).toBeVisible()
}

/** Element Plus 确认框（删除等写操作的 confirm）。 */
export async function confirmMessageBox(page: Page): Promise<void> {
  const box = page.locator('.el-message-box')
  await expect(box).toBeVisible()
  await box.getByRole('button', { name: '确定' }).click()
  await expect(box).toBeHidden()
}

/**
 * 表格行：当前页找不到就翻页（el-pagination），最多 maxPages 页，返回命中的行（未命中 null）。
 *
 * `text` 是行的粗筛文本；同一文本能命中多行时（如 `A` 与 `A二次`）传 `narrow` 收窄到
 * 真正要的那行——它作用在**每页**的候选上，所以翻页语义不变。
 *
 * 断言「本轮新建的行」一律走这里，别假设它在第 1 页：列表默认 10 条/页，
 * 接口套件多轮造数后新行会落到第 2 页之后（`API_ROUNDS=2` 时稳定复现）。
 */
function pagedResponseInfo(response: Response) {
  if (response.request().method() !== 'GET') return null
  if (response.status() < 200 || response.status() >= 300) return null
  return pagedRequestInfo(response.url())
}

function activePageNumber(page: Page): Promise<number | null> {
  return page
    .locator(
      '.el-pagination .el-pager li.is-active, .el-pagination .el-pager li[aria-current="true"]',
    )
    .first()
    .textContent({ timeout: 2_000 })
    .then((text) => {
      const value = (text ?? '').trim()
      return /^\d+$/.test(value) ? Number(value) : null
    })
    .catch(() => null)
}

async function nextAnimationFrames(page: Page): Promise<void> {
  await page.evaluate(
    () =>
      new Promise<void>((resolve) => {
        requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
      }),
  )
}

export async function rowAcrossPages(
  page: Page,
  text: string,
  maxPages = 10,
  narrow: (rows: Locator) => Locator = (rows) => rows.first(),
): Promise<Locator | null> {
  const table = page.locator('.el-table').first()
  await table.waitFor({ state: 'visible' })
  await page
    .locator('.el-table .el-loading-mask')
    .first()
    .waitFor({ state: 'hidden', timeout: 15_000 })
  // 首次加载完成前列表可能先渲染空表（el-table 的 empty-text 不是就绪信号），不能把空态
  // 当加载完成提前返回 null；等第一行出现。真正空的表等超时后仍按空态继续返回 null。
  await page
    .locator('.el-table__row')
    .first()
    .waitFor({ state: 'visible', timeout: 15_000 })
    .catch(() => {})
  for (let visited = 1; ; visited++) {
    const narrowed = narrow(page.locator('.el-table__row', { hasText: text }))
    if ((await narrowed.count()) > 0) return narrowed.first()
    if (visited >= maxPages) return null
    const next = page.locator('.el-pagination .btn-next')
    if ((await next.count()) === 0 || (await next.isDisabled())) return null
    const beforePage = await activePageNumber(page)
    const responsePromise = page.waitForResponse(
      (response) => {
        if (!pagedResponseInfo(response)) return false
        return beforePage === null || isNextPageRequest(response.url(), beforePage) !== null
      },
      { timeout: 15_000 },
    )
    await next.click()
    const response = await responsePromise
    const responseInfo = pagedResponseInfo(response)
    // 等 Vue 把 loading 状态收掉（响应已被列表消费），再等分页器页码真正切到下一页；
    // 不再比较行文本是否变化——重复文本的连续两页是合法数据，旧实现会在这里超时。
    await page
      .locator('.el-table .el-loading-mask')
      .first()
      .waitFor({ state: 'hidden', timeout: 15_000 })
    if (beforePage !== null) {
      await expect.poll(() => activePageNumber(page), { timeout: 15_000 }).toBe(beforePage + 1)
    } else if (responseInfo) {
      await expect
        .poll(
          async () => {
            const pageNo = await activePageNumber(page)
            return pageNo === null ? responseInfo.page : pageNo
          },
          { timeout: 15_000 },
        )
        .toBe(responseInfo.page)
    }
    await nextAnimationFrames(page)
  }
}
