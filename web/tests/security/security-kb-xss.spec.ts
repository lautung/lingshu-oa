import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

import { runCleanup } from '../helpers/cleanup'
import {
  installCspRecorder,
  PASSWORD,
  readCspViolations,
  uiLogin,
  waitForPageSettled,
  type CspViolation,
} from './helpers'

/**
 * SEC-XSS 知识库变体（#416，ADR 0081/0055/0028）：存储型载荷经知识文档正文进入唯一渲染面
 * （`SafeRichText` → `v-html`）。
 *
 * 管理员（也是空间 ADMIN）在专属空间里写一篇含 `onerror`/`<script>` 的文档并直接发布；
 * 另一个账号打开 `/work/kb`、切到该空间、点开文档。断言：脚本不执行、
 * 危险节点被服务端消毒剥掉、载荷作为文本可见（消毒不是整段吞掉）、CSP 无新增放行源。
 *
 * 公告变体（`security-notice-xss.spec.ts`）覆盖的是通知渲染面；这一份覆盖办事侧知识库，
 * 两者共用服务端 `HtmlSanitizer`，但装配路径不同（`KbContentSanitizer` 用 `/admin/kb/images/{id}`）。
 */

const PAYLOAD = '<img src=x onerror="window.__kbXss=1">'
const ESCAPED_PAYLOAD = '&lt;img src=x onerror="window.__kbXss=1"&gt;'

function runId(): string {
  return process.env.SEC_RUN_ID || Date.now().toString(36)
}

async function login(
  request: APIRequestContext,
  username: string,
): Promise<{ token: string; userId: number }> {
  const response = await request.post('/dev-api/admin/system/index/login', {
    data: { username, password: PASSWORD },
  })
  const body = (await response.json()) as { code: number; data?: { token?: string } }
  expect(body.code, `登录 ${username}`).toBe(200)
  const token = body.data?.token
  expect(token, `登录 ${username} 返回 token`).toBeTruthy()

  const info = await request.get('/dev-api/admin/system/index/info', {
    headers: { token: token as string },
  })
  const infoBody = (await info.json()) as { code: number; data?: { sessionId?: string } }
  expect(infoBody.code, `${username} /info`).toBe(200)
  // 用户 id 从用户列表按用户名反查（/info 不回 id），空间创建需要至少一名 ADMIN。
  const users = await request.get(
    `/dev-api/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
    { headers: { token: token as string } },
  )
  const usersBody = (await users.json()) as {
    code: number
    data?: { records?: { id: number; username: string }[] }
  }
  expect(usersBody.code, `${username} 用户查询`).toBe(200)
  const userId = usersBody.data?.records?.find((record) => record.username === username)?.id
  expect(userId, `找到 ${username} 的 id`).toBeTruthy()
  return { token: token as string, userId: userId as number }
}

async function createPublishedDoc(
  request: APIRequestContext,
  token: string,
  adminUserId: number,
  title: string,
): Promise<{ spaceId: number; docId: number }> {
  const spaceResponse = await request.post('/dev-api/admin/kb/spaces/save', {
    headers: { token },
    data: {
      name: title,
      visibility: 'PRIVATE',
      adminUserIds: [adminUserId],
    },
  })
  const spaceBody = (await spaceResponse.json()) as {
    code: number
    message?: string
    data?: { id: number }
  }
  expect(spaceBody.code, `创建知识空间：${spaceBody.message ?? ''}`).toBe(200)
  const spaceId = spaceBody.data?.id as number
  expect(spaceId, '创建知识空间返回 id').toBeTruthy()

  const docResponse = await request.post('/dev-api/admin/kb/work/docs', {
    headers: { token },
    data: {
      spaceId,
      title,
      content: `<p>${title} ${ESCAPED_PAYLOAD}</p>${PAYLOAD}<script>window.__kbXss=1</script>`,
      status: 1,
    },
  })
  const docBody = (await docResponse.json()) as {
    code: number
    message?: string
    data?: { id: number }
  }
  expect(docBody.code, `创建知识文档：${docBody.message ?? ''}`).toBe(200)
  const docId = docBody.data?.id as number
  expect(docId, '创建知识文档返回 id').toBeTruthy()
  return { spaceId, docId }
}

async function kbXssFlag(page: Page): Promise<number | null> {
  return page.evaluate(() => (window as { __kbXss?: number }).__kbXss ?? null)
}

test('知识文档正文的存储型 XSS 不执行且载荷文本保留', async ({ page, request }, testInfo) => {
  const title = `seckb-${runId()}`
  await installCspRecorder(page)

  // 管理员既是空间 ADMIN 又是文档作者：PRIVATE 空间对 alice/bob 都不可见，隔离干净。
  const admin = await login(request, 'admin')
  let spaceId: number | undefined
  let docId: number | undefined
  let testError: unknown
  try {
    ;({ spaceId, docId } = await createPublishedDoc(request, admin.token, admin.userId, title))

    await uiLogin(page, 'admin')
    const preKbViolations = await readCspViolations(page)
    // uiLogin 落在待处理；知识库是办事面的一页，登录即有。
    await page.goto('/work/kb')
    await expect(page.getByRole('heading', { name: '知识库', exact: true })).toBeVisible()

    // 切到本用例的空间（下拉按名称）。
    await page.locator('.kb-space-bar .el-select').click()
    await page.locator('.el-select-dropdown__item', { hasText: title }).click()

    // 打开文末文档节点；正文由 SafeRichText 渲染。
    await page.locator('.kb-node-title', { hasText: title }).click()
    const body = page.locator('.kb-doc-body')
    await expect(body).toBeVisible()
    await expect(body).toContainText(title)

    // 1. 脚本不执行。
    await waitForPageSettled(page)
    const executed = await kbXssFlag(page)
    await testInfo.attach('kb-xss-flag', {
      body: JSON.stringify({ title, executed }),
      contentType: 'application/json',
    })
    expect.soft(executed, '知识文档正文执行了脚本').toBeNull()

    // 2. 危险节点被服务端消毒剥掉：没有事件处理器属性、没有 script 元素、没有外链图。
    const img = body.locator('img')
    await expect(img).toHaveCount(0)
    await expect(body.locator('script')).toHaveCount(0)

    // 3. 消毒不是「整段吞掉」：载荷作为**文本**可见。写入时故意用了转义实体，消毒后
    //    浏览器把实体解码成字符显示，所以这里按解码后的片段断言，不钉某一种编码形态。
    await expect(body).toContainText('onerror="window.__kbXss=1"')

    // 4. CSP 没有新增放行源。
    //
    //    唯一允许的噪音是 Quill 2.0.3 打包运行时的 `new Function("return this")` 全局探测
    //    （`node_modules/quill/dist/quill.js` 的 globalThis 兜底，包在 try/catch 里）：
    //    知识库页面在模块级 `import Quill`，所以连同读视图一起触发。CSP **拦住了它**——
    //    这正是期望行为，不是放行。其余任何指令/源被拦都算失败。
    const violations: CspViolation[] = [...preKbViolations, ...(await readCspViolations(page))]
    const knownQuillProbe = (violation: CspViolation) =>
      violation.directive === 'script-src' && violation.blockedURI === 'eval'
    const unexpected = violations.filter((violation) => !knownQuillProbe(violation))
    await testInfo.attach('kb-csp-violations', {
      body: JSON.stringify({ total: violations.length, unexpected }),
      contentType: 'application/json',
    })
    expect(unexpected, `CSP 拦截了知识库页资源：${JSON.stringify(unexpected)}`).toEqual([])
  } catch (error) {
    testError = error
    throw error
  } finally {
    // 先删文档再删空间（空间内仍有节点时服务端拒绝删除）；两步独立尝试，失败必须可见。
    const createdDocId = docId
    const createdSpaceId = spaceId
    const steps = []
    if (createdDocId !== undefined) {
      steps.push({
        label: `删除测试文档 ${createdDocId}`,
        run: async () => {
          const response = await request.delete(`/dev-api/admin/kb/work/docs/${createdDocId}`, {
            headers: { token: admin.token },
          })
          const body = (await response.json()) as { code?: number; message?: string }
          if (!response.ok() || body.code !== 200) {
            throw new Error(
              `HTTP ${response.status()} code=${body.code ?? '(缺失)'} ${body.message ?? ''}`,
            )
          }
        },
      })
    }
    if (createdSpaceId !== undefined) {
      steps.push({
        label: `删除测试知识空间 ${createdSpaceId}`,
        run: async () => {
          const response = await request.delete(
            `/dev-api/admin/kb/spaces/remove/${createdSpaceId}`,
            { headers: { token: admin.token } },
          )
          const body = (await response.json()) as { code?: number; message?: string }
          if (!response.ok() || body.code !== 200) {
            throw new Error(
              `HTTP ${response.status()} code=${body.code ?? '(缺失)'} ${body.message ?? ''}`,
            )
          }
        },
      })
    }
    await runCleanup(testError, steps)
  }
})
