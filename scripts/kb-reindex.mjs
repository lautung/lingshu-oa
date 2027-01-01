#!/usr/bin/env node
// 手动重建知识库全文检索索引（#640 T11 / #651，ADR 0112 / 编排 D13）。
//
// 流程：登录（默认 admin / 111111，可用 KB_REINDEX_USERNAME / KB_REINDEX_PASSWORD 覆盖）→
// POST /admin/kb/admin/reindex 入队整文档重建任务 → 轮询 GET /admin/kb/admin/reindex/status
// 直到 pending + processing 归零；有 failed 或超时非零退出。真实任务不缓存（Nx 目标 cache:false）。
//
// 环境变量：DEMO_ORIGIN（默认 http://localhost:9530，沿用 compose-demo-smoke 口径）、
// KB_REINDEX_POLL_MS（默认 1000）、KB_REINDEX_TIMEOUT_MS（默认 300000）。

const origin = (process.env.DEMO_ORIGIN || 'http://localhost:9530').replace(/\/$/, '')
const username = process.env.KB_REINDEX_USERNAME || 'admin'
const password = process.env.KB_REINDEX_PASSWORD || '111111'
const pollMs = Math.max(50, Number(process.env.KB_REINDEX_POLL_MS || 1000))
const timeoutMs = Math.max(1000, Number(process.env.KB_REINDEX_TIMEOUT_MS || 300000))

async function sleep(ms) {
  await new Promise((resolve) => setTimeout(resolve, ms))
}

async function call(method, path, token, body) {
  const headers = { Accept: 'application/json' }
  if (token) headers.token = token
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  const response = await fetch(`${origin}/dev-api${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!response.ok) {
    throw new Error(`${path} returned HTTP ${response.status}`)
  }
  const payload = await response.json()
  if (payload.code !== 200) {
    throw new Error(`${path} returned API code ${payload.code}: ${payload.message || ''}`)
  }
  return payload.data
}

async function login() {
  const data = await call('POST', '/admin/system/index/login', null, { username, password })
  if (!data?.token) throw new Error('login returned no token')
  return data.token
}

function summarize(status) {
  return `pending=${status.pending} processing=${status.processing} done=${status.done} failed=${status.failed}`
}

async function main() {
  const token = await login()
  let status = await call('POST', '/admin/kb/admin/reindex', token)
  console.log(`kb reindex enqueued: ${summarize(status)}`)

  const deadline = Date.now() + timeoutMs
  while ((status.pending || 0) + (status.processing || 0) > 0) {
    if (Date.now() > deadline) {
      throw new Error(`timed out after ${timeoutMs}ms: ${summarize(status)}`)
    }
    await sleep(pollMs)
    status = await call('GET', '/admin/kb/admin/reindex/status', token)
  }

  if ((status.failed || 0) > 0) {
    console.error(`kb reindex finished with failures: ${summarize(status)}`)
    process.exitCode = 1
    return
  }
  console.log(`kb reindex complete: ${summarize(status)} total=${status.total}`)
}

main().catch((error) => {
  console.error(`kb reindex failed: ${error.message}`)
  process.exit(1)
})
