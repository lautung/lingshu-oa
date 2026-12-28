import { request, type APIRequestContext } from '@playwright/test'

import { apiBaseURL } from './helpers/env'

/**
 * 干净栈前置检查（2026-10-30 复盘，#533 补多信号）：
 *
 * 若干用例依赖干净演示栈的数据态（D1 断言 alice 的已发起列表只有本轮记录、
 * E5 按标记翻页查找）。在压测造数卷（`perf/seed.mjs` 的 1 万实例）上跑会以数据态
 * 失败并指向错误方向——先在入口拒绝，给出恢复命令。
 *
 * 信号（不靠单端口/固定 sleep）：后端 readiness=UP、前端入口返回应用页（经 nginx 时）、
 * alice 可登录、已发起总数未达压测造数阈值、演示审批模板可发起。失败信息都带修复命令。
 */

const demoOrigin = (process.env.DEMO_ORIGIN || 'http://localhost:9530').replace(/\/$/, '')
const usesDemoProxy = !process.env.API_BASE_URL || apiBaseURL === `${demoOrigin}/dev-api`
const BUILD_HINT = 'docker compose up -d --build --wait'
const CLEAN_HINT =
  'docker compose down --volumes --remove-orphans && docker compose up -d --build --wait'

async function jsonBody<T>(response: { json(): Promise<unknown> }): Promise<T | undefined> {
  try {
    return (await response.json()) as T
  } catch {
    return undefined
  }
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}

export default async function globalSetup(): Promise<void> {
  // 与 helpers/api.ts 的 Api.url 同一约定：完整 URL 拼接。baseURL + 以 '/' 开头的相对路径
  // 会按 URL 解析丢掉入口前缀（如 /dev-api），请求会打到错误路径。
  const context: APIRequestContext = await request.newContext({ timeout: 15_000 })
  try {
    // 1. 后端 readiness：Spring Boot 就绪（Flyway/Flowable/演示种子完成）才回 UP。
    let readiness: Awaited<ReturnType<APIRequestContext['get']>>
    try {
      readiness = await context.get(`${apiBaseURL}/actuator/health/readiness`)
    } catch (error) {
      throw new Error(
        `接口套件前置检查失败：无法连接后端 readiness（${apiBaseURL}/actuator/health/readiness）：` +
          `${errorMessage(error)}。确认 Compose 栈已启动且端口未冲突；改了服务端代码必须重建镜像：${BUILD_HINT}。`,
        { cause: error },
      )
    }
    if (!readiness.ok()) {
      const detail = await readiness.text().catch(() => '')
      throw new Error(
        `接口套件前置检查失败：后端 readiness 返回 HTTP ${readiness.status()} ` +
          `（${detail.slice(0, 200) || '无响应体'}）。服务可能仍在迁移/播种或启动失败，` +
          `先看 docker compose logs lingshu-oa-server；改了服务端代码必须重建镜像：${BUILD_HINT}。`,
      )
    }
    const readinessBody = await jsonBody<{ status?: string }>(readiness)
    if (readinessBody?.status !== 'UP') {
      throw new Error(
        `接口套件前置检查失败：后端 readiness 状态是 ${readinessBody?.status ?? '未知'}（期望 UP）。` +
          `等待服务启动完成后重试；仍失败看 docker compose logs lingshu-oa-server，` +
          `改了服务端代码必须重建镜像：${BUILD_HINT}。`,
      )
    }

    // 2. 经 nginx 跑接口套件时，前端入口也必须真的能返回应用页（不是旧镜像/半起状态）。
    if (usesDemoProxy) {
      let entry: Awaited<ReturnType<APIRequestContext['get']>>
      try {
        entry = await context.get(`${demoOrigin}/login`)
      } catch (error) {
        throw new Error(
          `接口套件前置检查失败：无法连接前端入口 ${demoOrigin}/login：${errorMessage(error)}。` +
            `确认 client 容器已启动；改了前端代码必须重建镜像：${BUILD_HINT}。`,
          { cause: error },
        )
      }
      const html = await entry.text().catch(() => '')
      if (!entry.ok() || !html.includes('id="app"')) {
        throw new Error(
          `接口套件前置检查失败：前端入口 ${demoOrigin}/login 返回 HTTP ${entry.status()}，` +
            `但不是可用的应用页。确认 client 已构建且 nginx 指向当前产物：${BUILD_HINT}。`,
        )
      }
    }

    // 3. 演示种子账号可登录（同时验证账号/配置/Redis 链路）。
    let login: Awaited<ReturnType<APIRequestContext['post']>>
    try {
      login = await context.post(`${apiBaseURL}/admin/system/index/login`, {
        data: { username: 'alice', password: '111111' },
      })
    } catch (error) {
      throw new Error(
        `接口套件前置检查失败：登录 alice 请求失败（${apiBaseURL}）：${errorMessage(error)}。` +
          `确认 Compose 栈已起且演示种子已播种；改了服务端代码必须重建镜像：${BUILD_HINT}。`,
        { cause: error },
      )
    }
    const loginBody = await jsonBody<{
      code?: number
      message?: string
      data?: { token?: string }
    }>(login)
    if (!login.ok() || loginBody?.code !== 200 || !loginBody?.data?.token) {
      throw new Error(
        `接口套件前置检查失败：登录 alice 失败（HTTP ${login.status()}，code=${loginBody?.code ?? '?'}，` +
          `message=${loginBody?.message ?? '?'}）。确认演示种子已播种、alice 未被前次失败登录锁定；` +
          `若卷已脏或镜像过期：${CLEAN_HINT}（仅构建重建可先试 ${BUILD_HINT}）。`,
      )
    }
    const token = loginBody.data.token

    // 4. 压测造数卷检测：alice 的已发起总数。干净栈是 1–2 条，压测造数上千；
    // 阈值取 2000，相当于上千轮接口套件残留才会误报。
    let started: Awaited<ReturnType<APIRequestContext['get']>>
    try {
      started = await context.get(`${apiBaseURL}/admin/process/findStarted/1/1`, {
        headers: { token },
      })
    } catch (error) {
      throw new Error(
        `接口套件前置检查失败：读取 alice 已发起列表失败：${errorMessage(error)}。` +
          `确认后端健康后重试；${BUILD_HINT}。`,
        { cause: error },
      )
    }
    const startedBody = await jsonBody<{
      code?: number
      message?: string
      data?: { total?: number }
    }>(started)
    if (!started.ok() || startedBody?.code !== 200) {
      throw new Error(
        `接口套件前置检查失败：读取 alice 已发起列表失败（HTTP ${started.status()}，` +
          `code=${startedBody?.code ?? '?'}，message=${startedBody?.message ?? '?'}）。` +
          `确认服务端镜像为当前源码：${BUILD_HINT}。`,
      )
    }
    const total = Number(startedBody.data?.total ?? 0)
    if (total > 2000) {
      throw new Error(
        `接口套件前置检查失败：alice 的已发起记录 ${total} 条，疑似压测造数卷。` +
          `接口套件需要干净演示栈：${CLEAN_HINT}。`,
      )
    }

    // 5. 演示审批模板必须真的可发起（DemoApprovalPublisher 已发布当前产物）。
    let startable: Awaited<ReturnType<APIRequestContext['get']>>
    try {
      startable = await context.get(`${apiBaseURL}/admin/process/findStartable`, {
        headers: { token },
      })
    } catch (error) {
      throw new Error(
        `接口套件前置检查失败：读取可发起模板失败：${errorMessage(error)}。${BUILD_HINT}。`,
        { cause: error },
      )
    }
    const startableBody = await jsonBody<{
      code?: number
      message?: string
      data?: {
        processTemplateList?: { name?: string; availableForInitiation?: boolean }[]
      }[]
    }>(startable)
    const demoStartable =
      startable.ok() &&
      startableBody?.code === 200 &&
      Array.isArray(startableBody.data) &&
      startableBody.data.some((group) =>
        (group.processTemplateList ?? []).some(
          (template) =>
            template.name === '演示请假申请' && template.availableForInitiation !== false,
        ),
      )
    if (!demoStartable) {
      throw new Error(
        `接口套件前置检查失败：演示审批模板「演示请假申请」不可发起（HTTP ${startable.status()}，` +
          `code=${startableBody?.code ?? '?'}）。确认服务端为当前源码构建（演示模板在启动时自动发布），` +
          `改了服务端代码必须重建镜像：${BUILD_HINT}；若卷数据损坏：${CLEAN_HINT}。`,
      )
    }
  } finally {
    await context.dispose()
  }
}
