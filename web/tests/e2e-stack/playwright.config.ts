import { defineConfig } from '@playwright/test'

import { stackOrigin } from './helpers/origin'

/**
 * 真实栈功能套件（#121 §2）：指向 Compose 前端，真实 lingshu-oa-server / PostgreSQL / Redis / MinIO。
 * 不启动 webServer——先按 docs/development/compose-demo.md 把栈跑起来再执行。
 *
 *     npm run test:e2e:stack
 *
 * 环境地址沿用 DEMO_ORIGIN（经 stackOrigin() 读取，与 scripts/compose-demo-smoke.mjs 同一约定）。
 */

const origin = stackOrigin()

export default defineConfig({
  testDir: '.',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  forbidOnly: !!process.env.CI,
  timeout: 90_000,
  reporter: [
    ['list'],
    ['json', { outputFile: 'test-results/e2e-stack/report.json' }],
    ['junit', { outputFile: 'test-results/e2e-stack/report.xml' }],
  ],
  use: {
    baseURL: origin,
    trace: 'retain-on-failure',
    actionTimeout: 15_000,
    navigationTimeout: 20_000,
  },
  // 20s：冷栈上浏览器直传 MinIO（预签名 → PUT → complete → 列表刷新）偶发超过 10s；
  // 0 重试口径下把等待上限放宽，而不是用重试掩盖。
  expect: { timeout: 20_000 },
  projects: [
    {
      name: 'stack-chromium',
      use: { browserName: 'chromium', viewport: { width: 1280, height: 900 } },
    },
    {
      // 兼容性矩阵（#114/#117）：真实后端 + 真实数据的手机审批链在 WebKit 上补一条 smoke。
      // 其余功能用例只在 Chromium 上跑，避免整条功能基线翻倍。
      name: 'stack-webkit-mobile',
      testMatch: /p0-7-mobile-approval\.spec\.ts/,
      use: { browserName: 'webkit' },
    },
  ],
})
