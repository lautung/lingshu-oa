#!/usr/bin/env node
// perf/mixed.js 离线自测（#537）：
// 通过替换 k6 模块导入为内存 stub，在 Node 中直接执行真实脚本的 doApprove，验证：
// - approve 最终失败不得降级记为成功：按业务错误记录 business_error_rate=true / business_error_count，
//   同时保留 startUp 降级与 approve_exhausted_count，且不抛异常
// - approve 首次失败后重试成功：不算业务错误、不触发降级
// - approve 成功：记录成功、不触发降级
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const mixedPath = join(repoRoot, 'perf/mixed.js')

const metricCalls = []
const requests = []
const checks = []

class CounterStub {
  constructor(name) {
    this.name = name
  }

  add(value, tags = {}) {
    metricCalls.push({ kind: 'counter', name: this.name, value, tags })
  }
}

class RateStub {
  constructor(name) {
    this.name = name
  }

  add(value, tags = {}) {
    metricCalls.push({ kind: 'rate', name: this.name, value, tags })
  }
}

function response(status, envelope) {
  return {
    status,
    body: JSON.stringify(envelope),
    json() {
      return envelope
    },
  }
}

let routeHandler = () => response(200, { code: 200, data: null })

const httpStub = {
  request(method, url, body, params = {}) {
    const action = params.tags?.action ?? 'unknown'
    requests.push({ method: String(method).toUpperCase(), url, body, action })
    return routeHandler({ method: String(method).toUpperCase(), url, body, params, action })
  },
  get(url, params = {}) {
    return this.request('GET', url, undefined, params)
  },
  post(url, body, params = {}) {
    return this.request('POST', url, body, params)
  },
}

function transformMixed(source) {
  const transformed = source
    .replace(/^import http from 'k6\/http'\s*$/m, 'const http = globalThis.__k6http')
    .replace(/^import \{ check \} from 'k6'\s*$/m, 'const check = globalThis.__k6check')
    .replace(
      /^import \{ Counter, Rate \} from 'k6\/metrics'\s*$/m,
      'const Counter = globalThis.__k6Counter\nconst Rate = globalThis.__k6Rate',
    )
  if (/from ['"]k6/.test(transformed)) {
    throw new Error('perf/mixed.js 的 k6 导入形态已变化，自测的替换规则需要同步更新')
  }
  return `const __ENV = globalThis.__PERF_ENV ?? {}\nconst __VU = 1\nconst __ITER = 1\n${transformed}`
}

const sandbox = mkdtempSync(join(tmpdir(), 'perf-mixed-selftest-'))
let mixed
try {
  const transformedPath = join(sandbox, 'mixed-under-test.mjs')
  writeFileSync(transformedPath, transformMixed(readFileSync(mixedPath, 'utf8')))
  globalThis.__PERF_ENV = { PERF_BASE: 'http://perf.test', TIER: 'smoke', SUMMARY_NAME: 'selftest' }
  globalThis.__k6http = httpStub
  globalThis.__k6check = (value, conditionMap) => {
    for (const [name, predicate] of Object.entries(conditionMap)) {
      checks.push({ name, ok: Boolean(predicate(value)) })
    }
    return true
  }
  globalThis.__k6Counter = CounterStub
  globalThis.__k6Rate = RateStub
  mixed = await import(pathToFileURL(transformedPath).href)
} finally {
  rmSync(sandbox, { recursive: true, force: true })
}

function fixture() {
  return {
    tokens: { alice: 'alice-token', bob: 'bob-token', admin: 'admin-token' },
    template: { id: 1, processTypeId: 2 },
    pool: [{ id: 10, taskId: 20 }],
  }
}

function reset() {
  metricCalls.length = 0
  requests.length = 0
  checks.length = 0
}

function rateCalls(name, action) {
  return metricCalls.filter(
    (call) => call.kind === 'rate' && call.name === name && call.tags.action === action,
  )
}

function counterCalls(name, action) {
  return metricCalls.filter(
    (call) =>
      call.kind === 'counter' && call.name === name && (!action || call.tags.action === action),
  )
}

function assert(condition, message) {
  if (!condition) throw new Error(message)
}

let passed = 0
const failures = []

function test(name, fn) {
  reset()
  try {
    fn()
    passed += 1
  } catch (error) {
    failures.push(`✗ ${name}：${error.message}`)
  }
}

test('approve 成功：记录成功且不触发降级', () => {
  routeHandler = () => response(200, { code: 200, data: null })
  mixed.doApprove(fixture())
  const rates = rateCalls('business_error_rate', 'approve')
  assert(rates.length === 1, `应记录一次 approve 成功率：${JSON.stringify(rates)}`)
  assert(rates[0].value === false, `成功应记录 false：${JSON.stringify(rates[0])}`)
  assert(counterCalls('approve_exhausted_count').length === 0, '成功不应计耗尽')
  assert(counterCalls('business_error_count', 'approve').length === 0, '成功不应计业务错误')
  assert(
    requests.every((request) => request.action !== 'startUp'),
    '成功不应降级为 startUp',
  )
})

test('approve 池耗尽最终失败：按业务错误统计并降级 startUp，不抛异常', () => {
  routeHandler = ({ method, action }) => {
    if (action === 'approve' && method === 'GET') {
      return response(200, { code: 200, data: { records: [] } })
    }
    if (action === 'startUp') return response(200, { code: 200, data: null })
    return response(200, { code: 403, message: '无权访问' })
  }
  let thrown = null
  try {
    mixed.doApprove(fixture())
  } catch (error) {
    thrown = error
  }
  assert(!thrown, `approve 失败应走统计与降级而非抛异常：${thrown}`)
  const rates = rateCalls('business_error_rate', 'approve')
  assert(rates.length >= 1, 'approve 失败应写入 business_error_rate')
  assert(
    rates.every((call) => call.value === true),
    `approve 最终失败不得记为成功（false）：${JSON.stringify(rates)}`,
  )
  const errors = counterCalls('business_error_count', 'approve')
  assert(
    errors.length === 1,
    `approve 失败应计入 business_error_count 一次：${JSON.stringify(errors)}`,
  )
  assert(errors[0].value === 1, `business_error_count 增量应为 1：${JSON.stringify(errors[0])}`)
  const exhausted = counterCalls('approve_exhausted_count')
  assert(exhausted.length === 1, `应计一次 approve_exhausted_count：${JSON.stringify(exhausted)}`)
  assert(
    requests.some((request) => request.action === 'startUp'),
    '池耗尽仍应降级执行一次 startUp 维持写配比',
  )
  assert(
    checks.every((entry) => !entry.name.includes('降级为 startUp') || entry.ok),
    `不应保留恒真的降级成功断言：${JSON.stringify(checks)}`,
  )
})

test('approve 首次失败后重试成功：不算业务错误也不降级', () => {
  let approvePost = 0
  routeHandler = ({ method, action }) => {
    if (action === 'startUp') return response(200, { code: 200, data: null })
    if (action === 'approve' && method === 'GET') {
      return response(200, { code: 200, data: { records: [{ id: 11, taskId: 21 }] } })
    }
    approvePost += 1
    return approvePost === 1
      ? response(200, { code: 403, message: '无权访问' })
      : response(200, { code: 200, data: null })
  }
  mixed.doApprove(fixture())
  const rates = rateCalls('business_error_rate', 'approve')
  assert(
    rates.length === 1 && rates[0].value === false,
    `重试成功后 approve 应只记录成功：${JSON.stringify(rates)}`,
  )
  assert(counterCalls('business_error_count', 'approve').length === 0, '重试成功不应计业务错误')
  assert(counterCalls('approve_exhausted_count').length === 0, '重试成功不应计耗尽')
  assert(counterCalls('approve_retry_count').length >= 1, '首次失败应计 approve_retry_count')
  assert(
    requests.every((request) => request.action !== 'startUp'),
    '重试成功不应降级 startUp',
  )
})

if (failures.length) {
  console.error('perf/mixed.js 离线自测失败：')
  for (const failure of failures) console.error(`  - ${failure}`)
  process.exit(1)
}

console.log(`perf/mixed.js self-test ok (${passed} cases)`)
