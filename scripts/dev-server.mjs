#!/usr/bin/env node
// 后端开发启动（#613 T07）：按需 bootstrap（跳过浏览器），仅在源码比 jar 新时增量重建，
// 然后以 dev profile 前台运行 jar；保留 IDE 与直接 java -jar 回退。
//
// 多模块 Spring Boot 原生启动评估结论：`mvn -pl lingshu-oa-server -am spring-boot:run`
// 会在上游非 Boot 模块上执行 spring-boot:run 而失败；只在 server 模块跑又要求上游先
// install 且源码变更不自动生效。因此保留 Reactor `package`（-am 带上游增量编译）→
// `java -jar` 作为默认路径，生产打包语义不变。
import { spawn, spawnSync } from 'node:child_process'
import { existsSync, readdirSync, statSync } from 'node:fs'
import { constants as osConstants } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const serverDir = join(root, 'server')
const jarPath = join(serverDir, 'lingshu-oa-server', 'target', 'lingshu-oa-server.jar')

function newestMtime(path) {
  if (!existsSync(path)) return 0
  const stat = statSync(path)
  if (!stat.isDirectory()) return stat.mtimeMs
  let newest = 0
  for (const entry of readdirSync(path, { withFileTypes: true })) {
    if (entry.name === 'target' || entry.name === 'node_modules' || entry.name === '.git') continue
    newest = Math.max(newest, newestMtime(join(path, entry.name)))
  }
  return newest
}

function jarIsFresh() {
  if (!existsSync(jarPath)) return false
  const jarMtime = statSync(jarPath).mtimeMs
  const poms = [join(serverDir, 'pom.xml')].filter((pom) => existsSync(pom))
  if (existsSync(serverDir)) {
    for (const entry of readdirSync(serverDir, { withFileTypes: true })) {
      if (entry.isDirectory() && existsSync(join(serverDir, entry.name, 'pom.xml'))) {
        poms.push(join(serverDir, entry.name, 'pom.xml'))
      }
    }
  }
  let newest = 0
  for (const pom of poms) newest = Math.max(newest, statSync(pom).mtimeMs)
  if (existsSync(serverDir)) {
    for (const entry of readdirSync(serverDir, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue
      const mainDir = join(serverDir, entry.name, 'src', 'main')
      if (existsSync(mainDir)) newest = Math.max(newest, newestMtime(mainDir))
    }
  }
  return jarMtime >= newest
}

function exitCodeFromSignal(signal) {
  const number = osConstants.signals[signal]
  return number ? 128 + number : 1
}

function main() {
  if (process.argv.includes('--help')) {
    console.log(
      '用法：node scripts/dev-server.mjs   # 按需 bootstrap（跳过浏览器）→ 源码比 jar 新时增量 package → java -jar dev profile',
    )
    return 0
  }
  if (process.env.DEV_SERVER_SKIP_BOOTSTRAP !== '1') {
    const bootstrap = spawnSync(
      process.execPath,
      [join(root, 'scripts', 'bootstrap.mjs'), '--skip-browsers'],
      { cwd: root, stdio: 'inherit', env: process.env },
    )
    if (bootstrap.status !== 0) return bootstrap.status ?? 1
  }

  if (!jarIsFresh()) {
    const build = spawnSync(
      'mvn',
      ['-B', '-q', '-DskipTests', '-pl', 'lingshu-oa-server', '-am', 'package'],
      { cwd: serverDir, stdio: 'inherit', env: process.env },
    )
    if (build.status !== 0) {
      console.error(`dev-server：服务端构建失败（exit ${build.status}）`)
      return build.status ?? 1
    }
  } else {
    console.log('dev-server：服务端 jar 已是最新，跳过 Maven 构建')
  }

  const child = spawn(
    'java',
    ['-jar', 'lingshu-oa-server/target/lingshu-oa-server.jar', '--spring.profiles.active=dev'],
    { cwd: serverDir, stdio: 'inherit', env: process.env },
  )
  let exiting = false
  const forward = (signal) => {
    if (exiting) return
    exiting = true
    if (child.pid) {
      try {
        child.kill(signal)
      } catch {
        // 子进程已退出
      }
    }
  }
  for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => forward(signal))

  return new Promise((resolvePromise) => {
    child.on('error', (error) => {
      console.error(`dev-server：无法启动 java：${error.message}`)
      resolvePromise(1)
    })
    child.on('exit', (code, signal) => {
      resolvePromise(code ?? (signal ? exitCodeFromSignal(signal) : 1))
    })
  })
}

Promise.resolve(main())
  .then((code) => {
    process.exitCode = code
  })
  .catch((error) => {
    console.error(`ERROR: ${error.message}`)
    process.exitCode = 1
  })
