import { createConnection } from 'node:net'

import { expect, type Page } from '@playwright/test'

/** 安全用例共用的入口清单与登录动作（#113 / #139）。 */
export const PASSWORD = '111111'

/** HTML 入口：根、登录、办事列表、SPA 回退；安全响应头在这些响应上都必须成立。 */
export const CLIENT_PAGES = ['/', '/login', '/work/pending', '/nonexistent-sec-hdr']

export async function uiLogin(page: Page, username: string): Promise<void> {
  await page.goto('/login')
  await page.getByPlaceholder('用户名').fill(username)
  await page.getByPlaceholder('密码').fill(PASSWORD)
  await page.getByRole('button', { name: '登录' }).click()
  // 登录落点是工作台（#229）；安全用例仍从待处理开始，显式切过去。
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/workbench$/)
  await page.getByRole('button', { name: '处理待办', exact: true }).click()
  await expect(page.getByRole('heading', { name: '待处理' })).toBeVisible()
}

export interface CspViolation {
  directive: string
  blockedURI: string
}

/**
 * 等页面到达可断言的稳定点：load 完成、同源 img 的 load/error 已结算、两帧渲染完成。
 * 替代固定毫秒 sleep：负向断言（XSS 未执行 / CSP 无违规）在事件信号结算后再读。
 * 模板设计器里的审批图标来自外部 CDN（gw.alicdn.com），偶发慢响应不应阻塞安全断言；
 * 外部图片是否被 CSP 拦截仍由 securitypolicyviolation 事件记录，不依赖加载完成。
 */
export async function waitForPageSettled(page: Page): Promise<void> {
  await page.waitForLoadState('load')
  await page.waitForFunction(() => {
    if (document.readyState !== 'complete') return false
    return Array.from(document.images)
      .filter((image) => {
        try {
          return new URL(image.src, location.href).origin === location.origin
        } catch {
          return false
        }
      })
      .every((image) => image.complete)
  })
  await page.evaluate(
    () =>
      new Promise<void>((resolve) => {
        requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
      }),
  )
}

/** 在浏览器侧同步记录 securitypolicyviolation，读到的是事件派发后的确定结果而非 RPC 竞态。 */
export async function installCspRecorder(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const store = window as unknown as { __cspViolations?: CspViolation[] }
    store.__cspViolations = []
    document.addEventListener('securitypolicyviolation', (event) => {
      store.__cspViolations!.push({
        directive: event.violatedDirective,
        blockedURI: event.blockedURI,
      })
    })
  })
}

export async function readCspViolations(page: Page): Promise<CspViolation[]> {
  return page.evaluate(
    () => (window as unknown as { __cspViolations?: CspViolation[] }).__cspViolations ?? [],
  )
}

// 注册限流键只有来源地址（register:attempt:<source>），同一宿主跨用例/跨轮共用同一个桶；
// 测试前后直接清掉这个独立前缀，避免桶残留把「第 6 次限流」变成一行就假绿。
const REDIS_HOST = process.env.REDIS_HOST || '127.0.0.1'
const REDIS_PORT = Number(process.env.REDIS_PORT || 6379)
const REDIS_PASSWORD = process.env.REDIS_PASSWORD || ''
const CLEAR_REGISTER_SCRIPT =
  "local keys = redis.call('keys','register:attempt:*') " +
  "for i = 1, #keys do redis.call('del', keys[i]) end " +
  'return #keys'

function respCommand(args: string[]): string {
  return (
    `*${args.length}\r\n` + args.map((arg) => `$${Buffer.byteLength(arg)}\r\n${arg}\r\n`).join('')
  )
}

export async function clearRegisterAttempts(): Promise<void> {
  await new Promise<void>((resolve, reject) => {
    const socket = createConnection({ host: REDIS_HOST, port: REDIS_PORT })
    let buffer = ''
    let replies = 0
    const expected = REDIS_PASSWORD ? 2 : 1
    let settled = false
    function finish(error?: Error): void {
      if (settled) return
      settled = true
      socket.destroy()
      if (error) reject(error)
      else resolve()
    }
    socket.setTimeout(3_000, () =>
      finish(new Error(`清理注册限流桶超时（${REDIS_HOST}:${REDIS_PORT}）`)),
    )
    socket.setEncoding('utf8')
    socket.on('error', (error) =>
      finish(new Error(`清理注册限流桶失败（${REDIS_HOST}:${REDIS_PORT}）：${error.message}`)),
    )
    socket.on('connect', () => {
      if (REDIS_PASSWORD) socket.write(respCommand(['AUTH', REDIS_PASSWORD]))
      socket.write(respCommand(['EVAL', CLEAR_REGISTER_SCRIPT, '0']))
    })
    socket.on('data', (chunk: string) => {
      buffer += chunk
      while (buffer.includes('\r\n')) {
        const end = buffer.indexOf('\r\n')
        const line = buffer.slice(0, end)
        buffer = buffer.slice(end + 2)
        if (line.startsWith('-')) {
          finish(new Error(`清理注册限流桶失败：${line.slice(1)}`))
          return
        }
        replies += 1
        if (replies >= expected) finish()
      }
    })
  })
}
