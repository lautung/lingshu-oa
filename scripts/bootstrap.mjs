#!/usr/bin/env node
// 首次初始化与依赖补齐（#613 T07）：检查 Node 版本、根/Web 依赖、Maven 与浏览器，
// 缺失或过期时修复，未变化时不强制 npm ci、Maven install 或浏览器下载。
//
// 用法：
//   node scripts/bootstrap.mjs                 # 检查并修复
//   node scripts/bootstrap.mjs --check         # 只检查（有任何缺失/过期时退出非零）
//   node scripts/bootstrap.mjs --skip-browsers # 跳过浏览器检查（dev-server 使用）
//   node scripts/bootstrap.mjs --root <dir>    # 对指定目录执行（离线自测）
//   node scripts/bootstrap.mjs --force         # 忽略 stamp 强制重装
//   node scripts/bootstrap.mjs --json
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function parseArgs(argv) {
  const flags = {}
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (!arg.startsWith('--')) continue
    const eq = arg.indexOf('=')
    if (eq > 0) {
      flags[arg.slice(2, eq)] = arg.slice(eq + 1)
    } else {
      const key = arg.slice(2)
      if (['check', 'skip-browsers', 'force', 'json', 'help'].includes(key)) flags[key] = true
      else flags[key] = argv[++index]
    }
  }
  return flags
}

function readJson(path) {
  try {
    return JSON.parse(readFileSync(path, 'utf8'))
  } catch {
    return null
  }
}

function caretSatisfies(currentVersion, engineRange) {
  const range = /^\^(\d+)\.(\d+)\.(\d+)$/.exec(engineRange ?? '')
  const current = /^(\d+)\.(\d+)\.(\d+)/.exec(currentVersion)
  if (!range || !current) return false
  const [, major, minor, patch] = range.map(Number)
  const [curMajor, curMinor, curPatch] = current.slice(1).map(Number)
  return curMajor === major && (curMinor > minor || (curMinor === minor && curPatch >= patch))
}

function readRequirement(root) {
  const nvmrcPath = join(root, '.nvmrc')
  if (!existsSync(nvmrcPath)) return { error: '.nvmrc 缺失' }
  const pinned = readFileSync(nvmrcPath, 'utf8').trim()
  if (!/^\d+\.\d+\.\d+$/.test(pinned)) return { error: `.nvmrc 不是精确三段版本：${pinned}` }
  const rootEngine = readJson(join(root, 'package.json'))?.engines?.node
  const webEngine = readJson(join(root, 'web/package.json'))?.engines?.node
  const expected = `^${pinned}`
  if (rootEngine !== expected || webEngine !== expected) {
    return {
      error:
        `Node 版本声明不一致：.nvmrc=${pinned}，根 engines=${rootEngine ?? '（缺失）'}，` +
        `web engines=${webEngine ?? '（缺失）'}`,
    }
  }
  return { pinned, expected }
}

function run(command, args, { cwd, env }) {
  const result = spawnSync(command, args, {
    cwd,
    env,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  return {
    status: result.status,
    output: `${result.stdout ?? ''}${result.stderr ?? ''}`.trim(),
  }
}

function findChromium(browsersPath) {
  if (!existsSync(browsersPath)) return null
  const entries = readdirSync(browsersPath)
  return entries.find((name) => /^chromium(_headless_shell)?-\d+$/.test(name)) ?? null
}

function defaultBrowsersPath() {
  if (process.env.PLAYWRIGHT_BROWSERS_PATH) return process.env.PLAYWRIGHT_BROWSERS_PATH
  if (process.platform === 'darwin') return join(homedir(), 'Library/Caches/ms-playwright')
  return join(homedir(), '.cache/ms-playwright')
}

function pomFiles(root) {
  const serverRoot = join(root, 'server')
  const rootPom = join(serverRoot, 'pom.xml')
  if (!existsSync(rootPom)) return []
  const files = ['server/pom.xml']
  for (const entry of readdirSync(serverRoot, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue
    const candidate = `server/${entry.name}/pom.xml`
    if (existsSync(join(root, candidate))) files.push(candidate)
  }
  return files.sort()
}

function fingerprint(root, relativeFiles, extra = '') {
  const hash = createHash('sha256')
  hash.update(extra)
  for (const file of relativeFiles) {
    const absolute = join(root, file)
    hash.update(file)
    hash.update(existsSync(absolute) ? readFileSync(absolute) : '')
  }
  hash.update(process.versions.node)
  hash.update(`${process.platform}-${process.arch}`)
  return hash.digest('hex')
}

function main() {
  const flags = parseArgs(process.argv.slice(2))
  if (flags.help) {
    console.log(
      [
        '用法：node scripts/bootstrap.mjs [--check] [--skip-browsers] [--force] [--json] [--root <dir>]',
        '  检查 Node 版本、根/Web 依赖、Maven 与浏览器；缺失或过期时修复，未变化时跳过。',
      ].join('\n'),
    )
    return 0
  }
  const root = flags.root ? resolve(flags.root) : scriptRoot
  const checkOnly = Boolean(flags.check)
  const force = Boolean(flags.force)
  const stampDir = join(root, '.cache', 'bootstrap')
  const steps = []
  const record = (name, status, detail) => steps.push({ name, status, detail })

  const stampPath = (name) => join(stampDir, `${name}.sha256`)
  const readStamp = (name) => {
    const path = stampPath(name)
    return existsSync(path) ? readFileSync(path, 'utf8').trim() : null
  }
  const writeStamp = (name, value) => {
    mkdirSync(stampDir, { recursive: true })
    writeFileSync(stampPath(name), `${value}\n`)
  }

  const finish = (exitCode) => {
    const summary = steps.map((step) => `${step.name}: ${step.status}`).join('；')
    if (flags.json) {
      console.log(JSON.stringify({ ok: exitCode === 0, root, steps }, null, 2))
    } else if (exitCode === 0) {
      console.log(`bootstrap ok（${summary}）`)
      for (const step of steps) {
        if (step.detail) console.log(`  - ${step.name} [${step.status}] ${step.detail}`)
      }
    } else {
      console.error('bootstrap 失败：')
      for (const step of steps) {
        if (step.status === 'failed' || step.status === 'needed') {
          console.error(`  - ${step.name}: ${step.detail}`)
        }
      }
    }
    return exitCode
  }

  // 1. Node 版本
  const requirement = readRequirement(root)
  if (requirement.error) {
    record('node', 'failed', requirement.error)
    return finish(1)
  }
  if (!caretSatisfies(process.versions.node, requirement.expected)) {
    record(
      'node',
      'failed',
      `当前 Node v${process.versions.node} 不满足 ${requirement.expected}（.nvmrc=${requirement.pinned}），` +
        `请切换到 Node ${requirement.pinned} 后重试`,
    )
    return finish(1)
  }
  record('node', 'ok', `v${process.versions.node} 满足 ${requirement.expected}`)

  // 2. 根依赖
  if (existsSync(join(root, 'package.json'))) {
    const files = ['package.json']
    if (existsSync(join(root, 'package-lock.json'))) files.push('package-lock.json')
    const hash = fingerprint(root, files)
    const upToDate =
      !force &&
      existsSync(join(root, 'node_modules')) &&
      existsSync(join(root, 'node_modules', '.bin', 'nx')) &&
      readStamp('root-deps') === hash
    if (upToDate) {
      record('root-deps', 'skipped', 'package-lock 未变化')
    } else if (checkOnly) {
      record('root-deps', 'needed', '缺少或过期：需 npm ci（根目录）')
    } else {
      const result = run('npm', ['ci', '--no-audit', '--no-fund'], { cwd: root })
      if (result.status !== 0) {
        record(
          'root-deps',
          'failed',
          `npm ci 失败（exit ${result.status}）：${result.output.slice(-300)}`,
        )
        return finish(1)
      }
      writeStamp('root-deps', hash)
      record('root-deps', 'fixed', 'npm ci 完成')
    }
  } else {
    record('root-deps', 'skipped', '无根 package.json')
  }

  // 3. Web 依赖
  if (existsSync(join(root, 'web', 'package.json'))) {
    const files = ['web/package.json']
    if (existsSync(join(root, 'web', 'package-lock.json'))) files.push('web/package-lock.json')
    const hash = fingerprint(root, files)
    const upToDate =
      !force &&
      existsSync(join(root, 'web', 'node_modules')) &&
      existsSync(join(root, 'web', 'node_modules', '.bin', 'vite')) &&
      readStamp('web-deps') === hash
    if (upToDate) {
      record('web-deps', 'skipped', 'package-lock 未变化')
    } else if (checkOnly) {
      record('web-deps', 'needed', '缺少或过期：需 npm ci（web）')
    } else {
      const result = run('npm', ['--prefix', 'web', 'ci', '--no-audit', '--no-fund'], { cwd: root })
      if (result.status !== 0) {
        record(
          'web-deps',
          'failed',
          `web npm ci 失败（exit ${result.status}）：${result.output.slice(-300)}`,
        )
        return finish(1)
      }
      writeStamp('web-deps', hash)
      record('web-deps', 'fixed', 'web npm ci 完成')
    }
  } else {
    record('web-deps', 'skipped', '无 web/package.json')
  }

  // 4. Maven / Java
  const poms = pomFiles(root)
  if (poms.length > 0) {
    const hash = fingerprint(root, poms)
    const installedMarker = join(stampDir, 'server-installed.ok')
    const upToDate = !force && readStamp('server-poms') === hash && existsSync(installedMarker)
    if (upToDate) {
      record('maven', 'skipped', 'POM 未变化')
    } else if (checkOnly) {
      record('maven', 'needed', '缺少或过期：需 mvn install（server）')
    } else {
      const mvnCheck = run('mvn', ['-v'], { cwd: root })
      const javaCheck = run('java', ['-version'], { cwd: root })
      if (mvnCheck.status !== 0 || javaCheck.status !== 0) {
        record(
          'maven',
          'failed',
          `缺少 Maven 或 JDK：${mvnCheck.output.split('\n')[0] || 'mvn 不可用'} / ` +
            `${javaCheck.output.split('\n')[0] || 'java 不可用'}`,
        )
        return finish(1)
      }
      const pomText = readFileSync(join(root, 'server/pom.xml'), 'utf8')
      const requiredJava = /<java\.version>\s*(\d+)\s*<\/java\.version>/.exec(pomText)?.[1]
      const runtimeJava = /version "(\d+)/.exec(javaCheck.output)?.[1]
      if (requiredJava && runtimeJava && requiredJava !== runtimeJava) {
        record('maven', 'failed', `JDK 主版本不符：pom 要求 ${requiredJava}，当前 ${runtimeJava}`)
        return finish(1)
      }
      const result = run('mvn', ['-B', '-ntp', '-DskipTests', 'install'], {
        cwd: join(root, 'server'),
      })
      if (result.status !== 0) {
        record(
          'maven',
          'failed',
          `mvn install 失败（exit ${result.status}）：${result.output.slice(-300)}`,
        )
        return finish(1)
      }
      writeStamp('server-poms', hash)
      mkdirSync(stampDir, { recursive: true })
      writeFileSync(installedMarker, 'ok\n')
      record('maven', 'fixed', 'mvn install 完成')
    }
  } else {
    record('maven', 'skipped', '无 server/pom.xml')
  }

  // 5. 浏览器
  if (flags['skip-browsers']) {
    record('browsers', 'skipped', '--skip-browsers')
  } else {
    const browsersPath = defaultBrowsersPath()
    const chromium = findChromium(browsersPath)
    if (chromium) {
      record('browsers', 'ok', `${browsersPath} 已有 ${chromium}`)
    } else if (checkOnly) {
      record('browsers', 'needed', `缺少 Chromium 浏览器（${browsersPath}）`)
    } else {
      const playwrightBin = join(root, 'web', 'node_modules', '.bin', 'playwright')
      if (!existsSync(playwrightBin)) {
        record('browsers', 'skipped', '无 web/node_modules/.bin/playwright（未安装前端依赖）')
      } else {
        const result = run(playwrightBin, ['install', 'chromium'], {
          cwd: join(root, 'web'),
          env: { ...process.env, PLAYWRIGHT_BROWSERS_PATH: browsersPath },
        })
        if (result.status !== 0) {
          record(
            'browsers',
            'failed',
            `playwright install chromium 失败：${result.output.slice(-300)}`,
          )
          return finish(1)
        }
        record('browsers', 'fixed', 'playwright install chromium 完成')
      }
    }
  }

  // 6. 开发配置
  if (existsSync(join(root, 'server/lingshu-oa-server/src/main/resources/application-dev.yml'))) {
    record(
      'dev-config',
      'ok',
      existsSync(join(root, '.env'))
        ? '使用 .env + application-dev.yml'
        : '使用 application-dev.yml 默认配置（如需覆盖可复制 .env.example）',
    )
  } else {
    record('dev-config', 'skipped', '未找到 application-dev.yml')
  }

  if (checkOnly && steps.some((step) => step.status === 'needed' || step.status === 'failed')) {
    return finish(1)
  }
  return finish(0)
}

process.exitCode = main()
