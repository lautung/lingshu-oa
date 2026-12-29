import { expect, test, type Page, type Route } from '@playwright/test'

import { rowAcrossPages } from '../e2e-stack/helpers/ui'
import { e2eCookieURL } from './helpers/base-url'
import { fulfillCommonRequest } from './helpers/common-requests'
import { isKnownBrowserNoise } from './helpers/known-noise'
import { fulfillNoticeUnread } from './helpers/notice-mocks'

const json = (route: Route, data: unknown) =>
  route.fulfill({ contentType: 'application/json', body: JSON.stringify({ code: 200, data }) })

function operRow(id: number, title: string) {
  return {
    id,
    title,
    businessType: 1,
    operName: 'admin',
    status: 0,
    costTime: 1,
    createTime: '2026-01-01 10:00:00',
  }
}

async function setup(page: Page, page2Titles: string[]) {
  const errors: string[] = []
  page.on('pageerror', (error) => {
    if (!isKnownBrowserNoise(error.message)) errors.push(error.message)
  })
  await page.context().addCookies([
    { name: 'lingshu_oa_client_token', value: 'row-token', url: e2eCookieURL() },
    { name: 'lingshu_oa_client_refresh_token', value: 'row-refresh', url: e2eCookieURL() },
    { name: 'lingshu_oa_client_entry', value: 'row-entry', url: e2eCookieURL() },
  ])
  await page.context().route('**/dev-api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname.replace(/^\/dev-api/, '')
    if (await fulfillCommonRequest(route, path)) return
    if (path === '/admin/system/index/info') {
      return json(route, {
        name: 'Alice',
        roles: ['super_admin'],
        permissions: [],
        menus: [
          { path: '/system', title: '系统管理', type: 0, sort: 1 },
          { path: '/system/log', parentPath: '/system', title: '日志管理', type: 0, sort: 11 },
          {
            path: '/system/log/operLog',
            parentPath: '/system/log',
            title: '操作日志',
            type: 1,
            sort: 1,
          },
        ],
      })
    }
    const paged = /^\/admin\/system\/sysOperLog\/(\d+)\/(\d+)$/.exec(path)
    if (paged) {
      const pageNo = Number(paged[1])
      const records =
        pageNo === 1
          ? Array.from({ length: 10 }, (_, index) => operRow(index + 1, '重复行'))
          : page2Titles.map((title, index) => operRow(100 + index, title))
      return json(route, { records, total: 12, pages: 2 })
    }
    if (await fulfillNoticeUnread(route, path)) return
    throw new Error(`Unexpected request ${request.method()} ${path}`)
  })
  await page.goto('/system/log/operLog')
  await expect(page.getByRole('heading', { name: '操作日志', exact: true })).toBeVisible()
  await expect(page.locator('.el-table__row')).toHaveCount(10)
  return { errors }
}

test('重复文本页翻页不会超时，翻到末页后返回 null', async ({ page }) => {
  const state = await setup(page, ['重复行', '重复行'])

  const missing = await rowAcrossPages(page, '不存在的目标', 2)

  expect(missing).toBeNull()
  await expect(page.locator('.el-pagination .el-pager li.is-active')).toHaveText('2')
  expect(state.errors).toEqual([])
})

test('重复文本页后的目标行可在第 2 页找到', async ({ page }) => {
  await setup(page, ['目标行', '重复行'])

  const row = await rowAcrossPages(page, '目标行')

  expect(row).not.toBeNull()
  await expect(row!).toContainText('目标行')
  await expect(page.locator('.el-pagination .el-pager li.is-active')).toHaveText('2')
})
