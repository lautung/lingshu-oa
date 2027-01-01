#!/usr/bin/env node
// #535：容器降权静态门禁。
//
// 为什么要门禁：`ci.yml` 不构建 Docker 镜像，只在 push 到 dev/main 的 Regression 与发版时
// 才真正 build/run；把 compose / Dockerfile / nginx 模板改回 root 或特权端口，CI 全绿，
// 缺陷只在部署宿主上暴露。这里把三条契约钉死：
//   - compose.yaml 与 compose.prod.yaml 的 minio 以非 root 运行，数据目录与命名卷挂载点一致；
//   - web/Dockerfile 运行阶段基于 nginx-unprivileged 且显式 USER 非 root，只暴露 8080；
//   - nginx 模板监听 8080，两个编排的 client 端口映射与 prod 健康检查都指向 8080。
//
// 用法：
//   node scripts/check-container-hardening.mjs
//   node scripts/check-container-hardening.mjs --root <临时目录>   # 自测用
//   node scripts/check-container-hardening.mjs --self-test
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const scriptPath = fileURLToPath(import.meta.url)
const defaultRoot = resolve(dirname(scriptPath), '..')

const COMPOSE_FILES = ['compose.yaml', 'compose.prod.yaml']
const MINIO_DATA_DIR = '/bitnami/minio/data'
const CLIENT_CONTAINER_PORT = 8080
const NGINX_UNPRIVILEGED_IMAGE =
  /^nginxinc\/nginx-unprivileged:\d+\.\d+(?:\.\d+)?-[A-Za-z0-9._-]+(?:@sha256:[0-9a-f]{64})?$/
const PINNED_BASE_SERVICES = ['postgres', 'redis']
const PINNED_TAG_DIGEST_IMAGE = /^[A-Za-z0-9][A-Za-z0-9._/-]*:[A-Za-z0-9._-]+@sha256:[0-9a-f]{64}$/

function lineOf(text, index) {
  return text.slice(0, index).split('\n').length
}

function read(root, relativePath) {
  return readFileSync(join(root, relativePath), 'utf8')
}

// 提取 services 下某个服务的完整 YAML 块（含 `  service:` 头）。只依赖缩进，不引第三方 YAML 库。
function serviceBlock(text, serviceName) {
  const lines = text.split('\n')
  let inServices = false
  let serviceIndent = -1
  let start = -1
  for (let index = 0; index < lines.length; index += 1) {
    const raw = lines[index]
    const trimmed = raw.trim()
    if (!trimmed || trimmed.startsWith('#')) continue
    const indent = raw.search(/\S/)
    if (indent === 0) {
      if (start >= 0 && lines[start].trim() === `${serviceName}:`) {
        return {
          text: lines.slice(start, index).join('\n'),
          startLine: start + 1,
        }
      }
      inServices = /^services:\s*$/.test(trimmed)
      serviceIndent = -1
      start = -1
      continue
    }
    if (!inServices) continue
    if (serviceIndent === -1) serviceIndent = indent
    if (indent < serviceIndent) continue
    if (indent === serviceIndent) {
      if (start >= 0) {
        const previous = lines[start].trim()
        if (previous === `${serviceName}:`) {
          return {
            text: lines.slice(start, index).join('\n'),
            startLine: start + 1,
          }
        }
      }
      const service = /^([A-Za-z0-9_.-]+):\s*$/.exec(trimmed)
      start = service && service[1] === serviceName ? index : -1
    }
  }
  if (start >= 0 && lines[start].trim() === `${serviceName}:`) {
    return { text: lines.slice(start).join('\n'), startLine: start + 1 }
  }
  return null
}

function serviceProperty(block, property) {
  const match = new RegExp(`^\\s{2,}${property}:\\s*(.*)$`, 'm').exec(block.text)
  if (!match) return null
  return {
    value: match[1].trim(),
    line: block.startLine + block.text.slice(0, match.index).split('\n').length - 1,
  }
}

// 解析 YAML 字符串列表：支持行内 `[a, "b"]` 与块列表 `- item` 两种写法。
function serviceList(block, property) {
  const lines = block.text.split('\n')
  const header = new RegExp(`^(\\s+)${property}:\\s*(.*)$`)
  for (let index = 0; index < lines.length; index += 1) {
    const match = header.exec(lines[index])
    if (!match) continue
    const inline = match[2].trim()
    if (inline && !inline.startsWith('#')) {
      const body = inline.startsWith('[') ? inline.slice(1, -1) : inline
      const items = [...body.matchAll(/"([^"]*)"|'([^']*)'|([^,\s][^,]*)/g)]
        .map((item) => (item[1] ?? item[2] ?? item[3] ?? '').trim())
        .filter(Boolean)
      return items.map((item, offset) => ({
        value: item,
        line: block.startLine + index + offset,
      }))
    }
    const items = []
    const headerIndent = match[1].length
    for (let cursor = index + 1; cursor < lines.length; cursor += 1) {
      const line = lines[cursor]
      const trimmed = line.trim()
      if (!trimmed || trimmed.startsWith('#')) continue
      const indent = line.search(/\S/)
      if (indent <= headerIndent) break
      const item = /^\s*-\s*(.*)$/.exec(line)
      if (!item) continue
      let value = item[1].trim()
      if (
        (value.startsWith('"') && value.endsWith('"')) ||
        (value.startsWith("'") && value.endsWith("'"))
      ) {
        value = value.slice(1, -1)
      }
      items.push({ value, line: block.startLine + cursor })
    }
    return items
  }
  return []
}

function checkMinio(root, file, errors) {
  const text = read(root, file)
  const block = serviceBlock(text, 'minio')
  if (!block) {
    errors.push(`${file} 缺少 minio 服务`)
    return
  }

  const user = serviceProperty(block, 'user')
  if (!user) {
    errors.push(`${file}:${block.startLine} minio 必须显式设置非 root 的 user（#535）`)
  } else {
    const raw = user.value
      .replace(/^["']|["']$/g, '')
      .split(/\s+#/)[0]
      .trim()
    const [userId, groupId] = raw.split(':')
    if (!raw || userId === 'root' || !/^\d+$/.test(userId) || Number(userId) === 0) {
      errors.push(
        `${file}:${user.line} minio 的 user=${user.value} 必须是数值非 root 用户（镜像默认 1001）`,
      )
    } else if (groupId !== undefined && groupId !== '0') {
      errors.push(
        `${file}:${user.line} minio 的 user=${user.value} 组必须是 0：镜像 /bitnami/minio/data 为 ` +
          '0:0 775，非 0 组无写权限（或用 init 容器 chown）',
      )
    }
  }

  const command = serviceList(block, 'command')
  const serverIndex = command.findIndex((item) => item.value === 'server')
  const dataIndex = serverIndex >= 0 ? serverIndex + 1 : -1
  const dataPath = dataIndex >= 0 ? command[dataIndex]?.value : undefined
  if (dataPath !== MINIO_DATA_DIR) {
    const line = dataIndex >= 0 ? command[dataIndex].line : block.startLine
    errors.push(
      `${file}:${line} minio server 数据目录必须是 ${MINIO_DATA_DIR}，实际为 ${dataPath ?? '(缺失)'}`,
    )
  }

  const volumes = serviceList(block, 'volumes')
  const dataMount = volumes
    .map((item) => ({
      ...item,
      target: item.value.split(':')[1]?.split(':')[0],
    }))
    .find((item) => item.value.startsWith('minio-data:'))
  if (!dataMount) {
    errors.push(`${file}:${block.startLine} minio 缺少 minio-data 卷挂载`)
  } else if (dataMount.target !== MINIO_DATA_DIR) {
    errors.push(
      `${file}:${dataMount.line} minio-data 卷必须挂到 ${MINIO_DATA_DIR}（镜像内 0:0 775，` +
        `非 root 1001:0 可写），实际为 ${dataMount.target}`,
    )
  }
}

function checkClientCompose(root, file, errors) {
  const text = read(root, file)
  const block = serviceBlock(text, 'client')
  if (!block) {
    errors.push(`${file} 缺少 client 服务`)
    return
  }

  const ports = serviceList(block, 'ports')
  if (ports.length === 0) {
    errors.push(`${file}:${block.startLine} client 缺少 ports 映射`)
  }
  let mapsToClientPort = false
  for (const port of ports) {
    const target = /:(\d+)$/.exec(port.value.replace(/^["']|["']$/g, ''))
    const containerPort = target ? Number(target[1]) : NaN
    if (containerPort === CLIENT_CONTAINER_PORT) mapsToClientPort = true
    if (!target || containerPort < 1024) {
      errors.push(
        `${file}:${port.line} client 端口映射 ${port.value} 的容器端口必须是 ${CLIENT_CONTAINER_PORT} ` +
          '（非 root nginx 不能绑定 <1024 特权端口）',
      )
    }
  }
  if (!mapsToClientPort) {
    errors.push(
      `${file}:${block.startLine} client 必须映射到容器端口 ${CLIENT_CONTAINER_PORT}（容器内 nginx 监听 8080）`,
    )
  }

  const healthcheck = block.text
    .split('\n')
    .map((line, index) => ({
      line: line.trim(),
      number: block.startLine + index,
    }))
    .filter((entry) => entry.line.startsWith('test:'))
    .map((entry) => entry.line)
    .join('\n')
  if (healthcheck) {
    const targets = [...healthcheck.matchAll(/http:\/\/127\.0\.0\.1(?::(\d+))?\//g)].map(
      (match) => match[1] ?? '80',
    )
    if (targets.length === 0) {
      errors.push(
        `${file}:${block.startLine} client healthcheck 必须访问 http://127.0.0.1:${CLIENT_CONTAINER_PORT}/`,
      )
    }
    for (const port of targets) {
      if (Number(port) !== CLIENT_CONTAINER_PORT) {
        errors.push(
          `${file}:${block.startLine} client healthcheck 访问了端口 ${port}，` +
            `应指向容器内 nginx 的 ${CLIENT_CONTAINER_PORT}`,
        )
      }
    }
  }
}

// #527/#646：postgres / redis 基础镜像必须固定 tag@sha256，不能用 ${POSTGRES_VERSION:-16} 这类环境变量插值——
// 否则改 env 里的 tag 不改 digest 会在拉取时失配。两个编排的同一服务也必须指向同一引用。
function checkPinnedBaseImages(root, errors) {
  const refs = new Map()
  for (const file of COMPOSE_FILES) {
    const text = read(root, file)
    for (const serviceName of PINNED_BASE_SERVICES) {
      const block = serviceBlock(text, serviceName)
      if (!block) {
        errors.push(`${file} 缺少 ${serviceName} 服务`)
        continue
      }
      const image = serviceProperty(block, 'image')
      if (!image) {
        errors.push(`${file}:${block.startLine} ${serviceName} 缺少 image`)
        continue
      }
      const raw = image.value
        .replace(/^["']|["']$/g, '')
        .split(/\s+#/)[0]
        .trim()
      if (raw.includes('$')) {
        errors.push(
          `${file}:${image.line} ${serviceName} 基础镜像必须固定 tag@sha256，不能用环境变量插值：${image.value}`,
        )
        continue
      }
      if (!PINNED_TAG_DIGEST_IMAGE.test(raw)) {
        errors.push(
          `${file}:${image.line} ${serviceName} 基础镜像必须固定 tag@sha256:<64位hex>，实际：${image.value}`,
        )
        continue
      }
      if (!refs.has(serviceName)) refs.set(serviceName, [])
      refs.get(serviceName).push({ file, line: image.line, raw })
    }
  }
  for (const [serviceName, entries] of refs) {
    if (entries.length < COMPOSE_FILES.length) continue
    if (new Set(entries.map((entry) => entry.raw)).size > 1) {
      errors.push(
        `compose.yaml 与 compose.prod.yaml 的 ${serviceName} 镜像必须一致：` +
          entries.map((entry) => `${entry.file}:${entry.line} ${entry.raw}`).join(' / '),
      )
    }
  }
}

function checkNginxTemplate(root, errors) {
  const file = 'web/nginx.conf.template'
  const text = read(root, file)
  const listens = [...text.matchAll(/^\s*listen\s+([^;]+);/gm)].map((match) => ({
    value: match[1].trim(),
    line: lineOf(text, match.index),
  }))
  if (listens.length === 0) {
    errors.push(`${file} 没有 listen 指令`)
    return
  }
  let listensOn8080 = false
  for (const listen of listens) {
    const portMatch = /(?:^|\]):?(\d+)/.exec(listen.value)
    const port = portMatch ? Number(portMatch[1]) : NaN
    if (port === CLIENT_CONTAINER_PORT) listensOn8080 = true
    if (!portMatch || port < 1024) {
      errors.push(
        `${file}:${listen.line} listen ${listen.value} 必须监听非特权端口 ${CLIENT_CONTAINER_PORT}`,
      )
    }
  }
  if (!listensOn8080) {
    errors.push(`${file} 必须监听 ${CLIENT_CONTAINER_PORT}（非 root nginx）`)
  }
}

function checkWebDockerfile(root, errors) {
  const file = 'web/Dockerfile'
  const text = read(root, file)
  const lines = text.split('\n')
  const fromLines = lines
    .map((line, index) => ({ line, index }))
    .filter((entry) => /^FROM\s+/.test(entry.line))
  if (fromLines.length < 2) {
    errors.push(`${file} 必须包含构建阶段与运行阶段（当前 ${fromLines.length} 个 FROM）`)
    return
  }
  const runtime = fromLines.at(-1)
  const image = /^FROM\s+(?:--platform=\S+\s+)?(\S+)/.exec(runtime.line)?.[1]
  if (!image || !NGINX_UNPRIVILEGED_IMAGE.test(image)) {
    errors.push(
      `${file}:${runtime.index + 1} 运行阶段必须是 nginxinc/nginx-unprivileged:<major>.<minor>-<variant>` +
        `（可带 @sha256 digest），实际为 ${image ?? '(缺失)'}`,
    )
  }

  const runtimeLines = lines
    .slice(runtime.index + 1)
    .map((line, offset) => ({ line, index: runtime.index + 1 + offset }))
  const exposes = runtimeLines.filter((entry) => /^EXPOSE\s+/.test(entry.line))
  if (exposes.length === 0) {
    errors.push(`${file} 运行阶段缺少 EXPOSE ${CLIENT_CONTAINER_PORT}`)
  }
  let exposes8080 = false
  for (const expose of exposes) {
    for (const token of expose.line.replace(/^EXPOSE\s+/, '').split(/\s+/)) {
      const port = Number(token.split('/')[0])
      if (port === CLIENT_CONTAINER_PORT) exposes8080 = true
      if (!Number.isInteger(port) || port < 1024) {
        errors.push(
          `${file}:${expose.index + 1} EXPOSE ${token} 必须是非特权端口 ${CLIENT_CONTAINER_PORT}`,
        )
      }
    }
  }
  if (!exposes8080) {
    errors.push(`${file} 运行阶段必须 EXPOSE ${CLIENT_CONTAINER_PORT}`)
  }

  const users = runtimeLines.filter((entry) => /^USER\s+/.test(entry.line))
  if (users.length === 0) {
    errors.push(`${file} 运行阶段必须显式 USER 非 root（#535）`)
  } else {
    const last = users.at(-1)
    const user = last.line.replace(/^USER\s+/, '').split(/\s+/)[0]
    const uid = user.split(':')[0]
    if (uid === 'root' || uid === '0') {
      errors.push(`${file}:${last.index + 1} 运行阶段 USER ${user} 不能是 root`)
    }
  }
}

function runChecks(root) {
  const errors = []
  for (const file of COMPOSE_FILES) checkMinio(root, file, errors)
  checkPinnedBaseImages(root, errors)
  for (const file of COMPOSE_FILES) checkClientCompose(root, file, errors)
  checkNginxTemplate(root, errors)
  checkWebDockerfile(root, errors)
  return errors
}

function runSelfTest() {
  const sandbox = mkdtempSync(join(tmpdir(), 'container-hardening-selftest-'))
  const files = ['compose.yaml', 'compose.prod.yaml', 'web/Dockerfile', 'web/nginx.conf.template']
  const copies = new Map(files.map((file) => [file, read(defaultRoot, file)]))
  const reset = () => {
    for (const file of files) {
      const target = join(sandbox, file)
      mkdirSync(dirname(target), { recursive: true })
      writeFileSync(target, copies.get(file))
    }
  }
  const run = () => {
    try {
      execFileSync(process.execPath, [scriptPath, '--root', sandbox], {
        encoding: 'utf8',
        stdio: 'pipe',
      })
      return { code: 0, output: '' }
    } catch (error) {
      return {
        code: error.status ?? 1,
        output: `${error.stdout ?? ''}${error.stderr ?? ''}`,
      }
    }
  }
  const cases = [
    {
      name: 'compose.yaml minio 回退 root',
      file: 'compose.yaml',
      mutate: (text) => text.replace(/^ {4}user: "1001:0"$/m, '    user: "0:0"'),
      expectPattern: /compose\.yaml:\d+ minio 的 user/,
    },
    {
      name: 'compose.prod.yaml minio 缺少 user',
      file: 'compose.prod.yaml',
      mutate: (text) => text.replace(/^ {4}user: "1001:0"\n/m, ''),
      expectPattern: /compose\.prod\.yaml:\d+ minio 必须显式设置非 root 的 user/,
    },
    {
      name: 'minio 卷挂回 /data',
      file: 'compose.yaml',
      mutate: (text) => text.replace('- minio-data:/bitnami/minio/data', '- minio-data:/data'),
      expectPattern: /compose\.yaml:\d+ minio-data 卷必须挂到 \/bitnami\/minio\/data/,
    },
    {
      name: 'compose.yaml client 容器端口回退 80',
      file: 'compose.yaml',
      mutate: (text) => text.replace('${CLIENT_PORT:-9530}:8080', '${CLIENT_PORT:-9530}:80'),
      expectPattern: /compose\.yaml:\d+ client 端口映射/,
    },
    {
      name: 'compose.prod.yaml client 健康检查漏端口',
      file: 'compose.prod.yaml',
      mutate: (text) => text.replace('http://127.0.0.1:8080/', 'http://127.0.0.1/'),
      expectPattern: /compose\.prod\.yaml:\d+ client healthcheck/,
    },
    {
      name: 'nginx 模板回退 listen 80',
      file: 'web/nginx.conf.template',
      mutate: (text) => text.replace('listen 8080;', 'listen 80;'),
      expectPattern: /web\/nginx\.conf\.template:\d+ listen 80/,
    },
    {
      name: 'web/Dockerfile 运行阶段回退 nginx:alpine',
      file: 'web/Dockerfile',
      mutate: (text) =>
        text.replace(/FROM nginxinc\/nginx-unprivileged:[^\s]+/, 'FROM nginx:alpine'),
      expectPattern: /web\/Dockerfile:\d+ 运行阶段必须是 nginxinc\/nginx-unprivileged/,
    },
    {
      name: 'web/Dockerfile 运行阶段回退 USER root',
      file: 'web/Dockerfile',
      mutate: (text) => text.replace(/^USER 101$/m, 'USER root'),
      expectPattern: /web\/Dockerfile:\d+ 运行阶段 USER root 不能是 root/,
    },
    {
      name: 'web/Dockerfile 运行阶段缺少 USER',
      file: 'web/Dockerfile',
      mutate: (text) => text.replace(/^USER 101\n/m, ''),
      expectPattern: /web\/Dockerfile 运行阶段必须显式 USER 非 root/,
    },
    {
      name: 'web/Dockerfile EXPOSE 回退 80',
      file: 'web/Dockerfile',
      mutate: (text) => text.replace('EXPOSE 8080', 'EXPOSE 80'),
      expectPattern: /web\/Dockerfile:\d+ EXPOSE 80/,
    },
    {
      name: 'compose.yaml postgres 镜像改回环境变量插值',
      file: 'compose.yaml',
      mutate: (text) => {
        const line =
          '    image: pgvector/pgvector:0.8.1-pg16@sha256:33198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337'
        return text.includes(line)
          ? text.replace(
              line,
              '    image: pgvector/pgvector:${POSTGRES_VERSION:-0.8.1-pg16}@sha256:33198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337',
            )
          : null
      },
      expectPattern: /compose\.yaml:\d+ postgres 基础镜像必须固定 tag@sha256/,
    },
    {
      name: 'compose.yaml redis 镜像漏 digest',
      file: 'compose.yaml',
      mutate: (text) => {
        const line =
          '    image: redis:7.4-alpine@sha256:7f7d30b7fdd09467bac58198a1f166dd69789d348d4fe859cccb20e0cf287fbe'
        return text.includes(line) ? text.replace(line, '    image: redis:7.4-alpine') : null
      },
      expectPattern: /compose\.yaml:\d+ redis 基础镜像必须固定 tag@sha256/,
    },
    {
      name: 'compose.prod.yaml postgres digest 与演示栈不一致',
      file: 'compose.prod.yaml',
      mutate: (text) => {
        const line =
          '    image: pgvector/pgvector:0.8.1-pg16@sha256:33198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337'
        return text.includes(line)
          ? text.replace(
              line,
              '    image: pgvector/pgvector:0.8.1-pg16@sha256:43198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337',
            )
          : null
      },
      expectPattern: /postgres 镜像必须一致/,
    },
  ]

  const failures = []
  try {
    reset()
    const baseline = run()
    if (baseline.code !== 0) {
      failures.push(`基线不是绿的，自测前提不成立：\n${baseline.output.slice(0, 400)}`)
    }
    for (const item of cases) {
      reset()
      const original = copies.get(item.file)
      const next = item.mutate(original)
      if (next == null || next === original) {
        failures.push(`✗ ${item.name}：fixture 未命中目标内容，用例已失效`)
        continue
      }
      writeFileSync(join(sandbox, item.file), next)
      const result = run()
      if (result.code === 0) {
        failures.push(`✗ ${item.name}：注入违规后仍然通过（门禁形同虚设）`)
      } else if (item.expectPattern && !item.expectPattern.test(result.output)) {
        failures.push(
          `✗ ${item.name}：变红但未指名注入点（期望匹配 ${item.expectPattern}）\n` +
            result.output.slice(0, 400),
        )
      }
    }
  } finally {
    rmSync(sandbox, { recursive: true, force: true })
  }

  if (failures.length > 0) {
    console.error('容器降权门禁自测失败：')
    for (const failure of failures) console.error(`  - ${failure}`)
    return 1
  }
  console.log(`container hardening self-test ok (${cases.length} injection cases)`)
  return 0
}

const args = process.argv.slice(2)
if (args.includes('--self-test')) {
  process.exitCode = runSelfTest()
} else {
  const rootIndex = args.indexOf('--root')
  const root = rootIndex >= 0 ? resolve(args[rootIndex + 1]) : defaultRoot
  const errors = runChecks(root)
  if (errors.length > 0) {
    console.error('容器降权检查失败（#535）：')
    for (const error of errors) console.error(`  - ${error}`)
    process.exit(1)
  }
  console.log(
    `container hardening ok (minio 非 root + ${MINIO_DATA_DIR}, ` +
      `postgres/redis 固定 tag@sha256 且两编排一致, ` +
      `nginx-unprivileged 容器端口 ${CLIENT_CONTAINER_PORT} 模板/映射/健康检查一致)`,
  )
}

export { runChecks }
