import { test, expect } from './helpers/fixtures'
import { runCleanup } from '../helpers/cleanup'
import { PASSWORD } from './helpers/oracle'
import { randomToken } from './helpers/stack'
import { uiLogin, uiLoginExpectWork, uiLogout } from './helpers/ui'

/**
 * P0-1（#121）：登录成功 / 失败（不区分用户不存在与密码错）+ 停用不能进入 + 退出后回到登录页、
 * 直达 URL 被拦。对应 GLOSSARY「登录」「停用」「退出」「灵枢办公」。
 */

test('登录成功落到工作台', async ({ page }) => {
  await uiLogin(page, 'alice')
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/workbench$/)
})

test('密码错误与用户不存在都提示认证失败（不区分）', async ({ page, oracle }) => {
  // 用独立一次性账号验错密码：共享 alice 的登录失败计数会被这一条打光并锁定。
  const username = `p01${randomToken(8)}`
  await oracle.call('admin', 'post', '/admin/system/sysUser/save', {
    username,
    name: username,
    password: PASSWORD,
    phone: '',
    status: 1,
  })
  const userId = await oracle.userId('admin', username)
  let testError: unknown
  try {
    const wrongResponse = page.waitForResponse(
      (response) =>
        response.url().endsWith('/admin/system/index/login') &&
        response.request().method() === 'POST',
    )
    await uiLogin(page, username, 'wrong-password')
    await expect(page.locator('.login-error', { hasText: '认证失败' })).toBeVisible()
    await expect(page).toHaveURL(/\/login(\?.*)?$/)
    const wrongResult = await wrongResponse
    expect(wrongResult.status(), '错误口令是认证失败').toBe(401)
    expect(((await wrongResult.json()) as { code: number }).code).toBe(208)

    await page.getByPlaceholder('用户名').fill('no-such-user')
    await page.getByPlaceholder('密码').fill('whatever1')
    const missingResponse = page.waitForResponse(
      (response) =>
        response.url().endsWith('/admin/system/index/login') &&
        response.request().method() === 'POST',
    )
    await page.getByRole('button', { name: '登录' }).click()
    await expect(page.locator('.login-error', { hasText: '认证失败' })).toBeVisible()
    await expect(page).toHaveURL(/\/login(\?.*)?$/)
    const missingResult = await missingResponse
    expect(missingResult.status(), '不存在用户同样是认证失败').toBe(401)
    expect(((await missingResult.json()) as { code: number }).code).toBe(208)
  } catch (error) {
    testError = error
    throw error
  } finally {
    // 成功登录清零该账号的失败计数，再清理临时账号。
    await runCleanup(testError, [
      {
        label: `清零 ${username} 的登录失败计数`,
        run: async () => {
          const result = await oracle.raw('post', '/admin/system/index/login', {
            username,
            password: PASSWORD,
          })
          if (result.code !== 200) {
            throw new Error(`登录返回 code=${result.code} ${result.message ?? ''}`)
          }
        },
      },
      {
        label: `删除临时用户 ${username}`,
        run: () => oracle.call('admin', 'delete', `/admin/system/sysUser/remove/${userId}`),
      },
    ])
  }
})

test('停用的用户不能登录，恢复后可以', async ({ page, oracle }) => {
  const userId = await oracle.userId('admin', 'user')
  try {
    await oracle.setUserStatus('admin', userId, 0)
    await uiLogin(page, 'user')
    await expect(page.locator('.login-error', { hasText: '账号已停用' })).toBeVisible()
    await expect(page).toHaveURL(/\/login(\?.*)?$/)
  } finally {
    await oracle.setUserStatus('admin', userId, 1)
  }
  await uiLoginExpectWork(page, 'user')
})

test('退出后回到登录页', async ({ page }) => {
  await uiLoginExpectWork(page, 'bob')
  await uiLogout(page)
  await expect(page).toHaveURL(/\/login(\?.*)?$/)
})

test('未登录直达办事 URL 被拦回登录页', async ({ page }) => {
  await page.goto('/work/pending')
  await expect(page).toHaveURL(/\/login(\?.*)?$/)
  await expect(page.getByPlaceholder('用户名')).toBeVisible()
})

test('退出后直达办事 URL 同样被拦', async ({ page }) => {
  await uiLoginExpectWork(page, 'bob')
  await uiLogout(page)
  await expect(page).toHaveURL(/\/login(\?.*)?$/)
  await page.goto('/work/pending')
  await expect(page).toHaveURL(/\/login(\?.*)?$/)
})
