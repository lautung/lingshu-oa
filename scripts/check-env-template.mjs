import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

// #313：.env.example 必须与代码/compose 实际读取的变量名逐一对上（双向）。
// 反向检查会拦下「模板里列了但没人读」的变量，避免部署者以为它在起作用。
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')

const COMPOSE_FILES = ['compose.yaml', 'compose.prod.yaml']
const BACKEND_CONFIG_FILES = [
  'server/lingshu-oa-server/src/main/resources/application.yml',
  'server/lingshu-oa-server/src/main/resources/application-dev.yml',
  'server/lingshu-oa-server/src/main/resources/application-demo.yml',
  'server/lingshu-oa-server/src/main/resources/application-prod.yml',
  'server/lingshu-oa-server/src/test/resources/application-test.yml',
]

// 由构建工具读取、不进入运行期的变量。
const BUILD_ONLY = new Set(['MAVEN_MIRROR_URL', 'NPM_REGISTRY'])

const errors = []

function read(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8')
}

// compose 自己插值的变量；`$${VAR}` 是转义后交给容器运行期的，不参与。
function composeVariables(text) {
  const names = new Set()
  const uncommented = text
    .split('\n')
    .filter((line) => !line.trimStart().startsWith('#'))
    .join('\n')
  for (const match of uncommented.matchAll(/(?<!\$)\$\{([A-Za-z_][A-Za-z0-9_]*)(:[-?][^}]*)?\}/g)) {
    names.add(match[1])
  }
  return names
}

// environment 段里写死的键也是运行期输入（如 SPRING_DATASOURCE_URL）。值是 `$${...}` 转义
// 或完全由另一个变量插值（如 MINIO_ROOT_USER: ${S3_ACCESS_KEY:-...}）的键属于派生配置，
// 用户改 .env 里的另一个变量即可，不要求在这里重复出现。
function composeLiteralEnvironmentKeys(text) {
  const names = new Set()
  let inEnvironment = false
  let environmentIndent = -1
  for (const line of text.split('\n')) {
    if (/^\s*environment:\s*$/.test(line)) {
      inEnvironment = true
      environmentIndent = line.search(/\S/)
      continue
    }
    if (!inEnvironment) continue
    const indent = line.search(/\S/)
    if (!line.trim() || indent <= environmentIndent) {
      inEnvironment = false
      continue
    }
    const match = /^\s+([A-Z][A-Z0-9_]*):\s*(.*)$/.exec(line)
    if (!match) continue
    if (match[2].trim().startsWith('${')) continue
    names.add(match[1])
  }
  return names
}

// 解析某个 compose 服务 environment 的键值；只处理 `KEY: value` 映射写法（两个编排都是这种）。
function composeServiceEnvironment(text, serviceName) {
  const entries = new Map()
  let inServices = false
  let serviceIndent = -1
  let inService = false
  let envIndent = -1
  for (const raw of text.split('\n')) {
    const trimmed = raw.trim()
    if (!trimmed || trimmed.startsWith('#')) continue
    const indent = raw.search(/\S/)
    if (indent === 0) {
      inServices = /^services:\s*$/.test(trimmed)
      serviceIndent = -1
      inService = false
      envIndent = -1
      continue
    }
    if (!inServices) continue
    if (!inService) {
      const service = /^([A-Za-z0-9_.-]+):\s*$/.exec(trimmed)
      if (service && serviceIndent === -1) serviceIndent = indent
      if (service && indent === serviceIndent && service[1] === serviceName) inService = true
      continue
    }
    if (indent <= serviceIndent) break
    if (envIndent === -1) {
      if (/^environment:\s*$/.test(trimmed)) envIndent = indent
      continue
    }
    if (indent <= envIndent) {
      envIndent = -1
      continue
    }
    const entry = /^([A-Z][A-Z0-9_]*):\s*(.*)$/.exec(trimmed)
    if (entry) entries.set(entry[1], entry[2].trim())
  }
  return entries
}

function backendConfigVariables() {
  const names = new Set()
  for (const file of BACKEND_CONFIG_FILES) {
    for (const match of read(file).matchAll(/\$\{([A-Z][A-Z0-9_]*)(?::[^}]*)?\}/g)) {
      names.add(match[1])
    }
  }
  return names
}

// application*.yml 的完整属性路径（含子键），用来验证 Spring 宽松绑定式环境变量确有对应键，
// 例如 SPRING_JACKSON_DATE_FORMAT → spring.jackson.date-format。
function backendPropertyPaths() {
  const paths = new Set()
  for (const file of BACKEND_CONFIG_FILES) {
    const stack = []
    for (const line of read(file).split('\n')) {
      if (!line.trim() || line.trimStart().startsWith('#')) continue
      const match = /^(\s*)(?:-\s+)?([A-Za-z0-9_.-]+):(\s|$)/.exec(line)
      if (!match) continue
      const depth = Math.floor(match[1].length / 2)
      stack.length = depth
      stack[depth] = match[2]
      paths.add(stack.filter(Boolean).join('.').replaceAll('-', '.'))
    }
  }
  return paths
}

function templateValues() {
  const values = new Map()
  for (const line of read('.env.example').split('\n')) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('#')) continue
    const match = /^([A-Z][A-Z0-9_]*)=(.*)$/.exec(trimmed)
    if (match) values.set(match[1], match[2].trim())
  }
  return values
}

const composeTexts = COMPOSE_FILES.map(read)
const consumed = new Set([
  ...composeTexts.flatMap((text) => [...composeVariables(text)]),
  ...composeTexts.flatMap((text) => [...composeLiteralEnvironmentKeys(text)]),
  ...backendConfigVariables(),
])
const templateDefaults = templateValues()
const documented = new Set(templateDefaults.keys())
const propertyPaths = backendPropertyPaths()

for (const name of [...consumed].sort()) {
  if (!documented.has(name)) {
    errors.push(`.env.example 缺少变量 ${name}（compose/后端配置会读取它）`)
  }
}

for (const name of [...documented].sort()) {
  if (consumed.has(name) || BUILD_ONLY.has(name)) continue
  // Spring 宽松绑定：SPRING_JACKSON_DATE_FORMAT → spring.jackson.date.format（yml 里是 date-format）。
  const relaxedPath = name.toLowerCase().replaceAll('_', '.')
  if (propertyPaths.has(relaxedPath)) continue
  errors.push(`.env.example 列了 ${name}，但 compose/后端配置没有读取它`)
}

// 生产编排的敏感项必须是无默认的 :?，不能让弱默认值溜进生产。
const prodText = composeTexts[1]
const uncommentedProd = prodText
  .split('\n')
  .filter((line) => !line.trimStart().startsWith('#'))
  .join('\n')
const uncommentedDemo = composeTexts[0]
  .split('\n')
  .filter((line) => !line.trimStart().startsWith('#'))
  .join('\n')
function defaultIn(text, name) {
  const match = new RegExp(`\\$\\{${name}:-([^}]*)\\}`).exec(text)
  return match ? match[1] : undefined
}
for (const [index, text] of [uncommentedDemo, uncommentedProd].entries()) {
  if (!text.includes('pg_isready -h 127.0.0.1 ')) {
    errors.push(`${COMPOSE_FILES[index]} 必须等待 PostgreSQL 正式 TCP 实例就绪`)
  }
}
if (
  !/^\s*SPRING_DATASOURCE_USERNAME: lingshu_app\s*$/m.test(uncommentedProd) ||
  !uncommentedProd.includes('SPRING_DATASOURCE_PASSWORD: ${POSTGRES_APP_PASSWORD:?')
) {
  errors.push('生产数据源必须使用独立的 lingshu_app 账号与 POSTGRES_APP_PASSWORD')
}
const REQUIRED_IN_PROD = [
  'LINGSHU_OA_VERSION',
  'POSTGRES_PASSWORD',
  'POSTGRES_APP_PASSWORD',
  'REDIS_PASSWORD',
  'S3_ACCESS_KEY',
  'S3_SECRET_KEY',
  'S3_BUCKET',
  'S3_PUBLIC_ENDPOINT',
]
for (const name of REQUIRED_IN_PROD) {
  const required = new RegExp(`\\$\\{${name}:\\?[^}]*\\}`)
  const weak = new RegExp(`\\$\\{${name}:-[^}]*\\}`)
  if (!required.test(uncommentedProd)) {
    errors.push(`compose.prod.yaml 的 ${name} 必须写成 \${${name}:?...}`)
  }
  if (weak.test(uncommentedProd)) errors.push(`compose.prod.yaml 的 ${name} 不能有弱默认值`)
}

// #534：.env.example 会被直接复制成 .env 进演示栈/生产编排。模板默认值必须同时满足
// 「复制后不破坏演示栈」与「生产安全默认」：慢 SQL 默认关闭、日志保留与生产编排对齐，
// 对象存储端点写容器可解析的 compose 服务名（localhost 在容器里是容器自己）。
const PROD_ALIGNED_DEFAULTS = [
  ['LINGSHU_OA_SQL_SLOW_SQL_ENABLED', '慢 SQL 采集必须默认关闭（生产安全默认）'],
  ['LOG_MAX_SIZE', '日志单文件上限应与生产编排默认一致'],
  ['LOG_MAX_FILE', '日志保留份数应与生产编排默认一致'],
]
for (const [name, reason] of PROD_ALIGNED_DEFAULTS) {
  const prodDefault = defaultIn(uncommentedProd, name)
  const templateDefault = templateDefaults.get(name)
  if (prodDefault === undefined) {
    errors.push(`compose.prod.yaml 缺少 ${name} 的生产默认值（\${${name}:-...}）`)
    continue
  }
  if (templateDefault !== prodDefault) {
    errors.push(
      `.env.example 的 ${name}=${templateDefault ?? '(缺失)'} 与 compose.prod.yaml 的生产默认 ` +
        `${prodDefault} 不一致：${reason}`,
    )
  }
}
// #527：慢 SQL 采集在演示栈、生产编排与 .env.example 三处必须统一默认关闭；
// 否则复制 .env 与不复制 .env 的演示栈行为分叉，或生产默认悄悄打开。
const slowSqlDefaults = [
  ['compose.yaml', defaultIn(uncommentedDemo, 'LINGSHU_OA_SQL_SLOW_SQL_ENABLED')],
  ['compose.prod.yaml', defaultIn(uncommentedProd, 'LINGSHU_OA_SQL_SLOW_SQL_ENABLED')],
  ['.env.example', templateDefaults.get('LINGSHU_OA_SQL_SLOW_SQL_ENABLED')],
]
for (const [source, value] of slowSqlDefaults) {
  if (value !== 'false') {
    errors.push(
      `${source} 的 LINGSHU_OA_SQL_SLOW_SQL_ENABLED 默认值必须是 false（慢 SQL 采集默认关闭），当前：${value ?? '(缺失)'}`,
    )
  }
}
const containerS3Endpoint = defaultIn(uncommentedDemo, 'S3_ENDPOINT')
if (
  containerS3Endpoint === undefined ||
  !/^http:\/\/[a-z0-9.-]+:\d+$/.test(containerS3Endpoint) ||
  /(?:^|\/\/)(?:localhost|127\.0\.0\.1)(?::|$)/.test(containerS3Endpoint)
) {
  errors.push(
    `compose.yaml 的 S3_ENDPOINT 默认值必须是容器可达的 compose 服务名，当前：${containerS3Endpoint}`,
  )
}
if (templateDefaults.get('S3_ENDPOINT') !== containerS3Endpoint) {
  errors.push(
    `.env.example 的 S3_ENDPOINT=${templateDefaults.get('S3_ENDPOINT') ?? '(缺失)'} 必须等于容器内默认 ` +
      `${containerS3Endpoint}（localhost 只在宿主工具/java -jar 用，写进模板会让 compose 后端连不到 MinIO）`,
  )
}

// 模板里的取值形状检查：值类型错了 compose 能渲染，但容器启动时才报错。
const TEMPLATE_VALUE_RULES = [
  ['LINGSHU_OA_SQL_SLOW_SQL_ENABLED', /^(true|false)$/, '布尔值 true/false'],
  ['LINGSHU_OA_SQL_SLOW_SQL_THRESHOLD_MS', /^\d+$/, '非负整数毫秒'],
  ['HIKARI_MAXIMUM_POOL_SIZE', /^[1-9]\d*$/, '正整数'],
  ['ATTACHMENT_MAX_FILE_SIZE_BYTES', /^[1-9]\d*$/, '正整数（字节）'],
  ['LOG_MAX_FILE', /^[1-9]\d*$/, '正整数'],
  ['S3_UPLOAD_URL_TTL', /^P(?=\d|T\d)/, 'ISO-8601 Duration'],
  ['S3_DOWNLOAD_URL_TTL', /^P(?=\d|T\d)/, 'ISO-8601 Duration'],
  ['S3_PENDING_TTL', /^P(?=\d|T\d)/, 'ISO-8601 Duration'],
  ['S3_CLEANUP_INTERVAL', /^P(?=\d|T\d)/, 'ISO-8601 Duration'],
]
for (const [name, pattern, description] of TEMPLATE_VALUE_RULES) {
  const value = templateDefaults.get(name)
  if (value !== undefined && !pattern.test(value)) {
    errors.push(`.env.example 的 ${name}=${value} 不是合法的${description}`)
  }
}

// #534：.env 只用于 compose 插值，不会自动变成容器环境变量。文档化的后端变量必须真的写进
// 两个编排的 lingshu-oa-server.environment；只写在 .env.example / application*.yml 而编排
// 没透传的变量，部署者改了它容器里也不生效。
const backendRuntimeVars = new Set([
  ...backendConfigVariables(),
  ...[...documented].filter((name) => propertyPaths.has(name.toLowerCase().replaceAll('_', '.'))),
])
// 这些变量在编排里必须用 `${VAR...}` 从 .env 透传：写死容器内默认值会让 .env 覆盖静默失效。
// 由 compose 自己派生容器内地址/端口的键（SPRING_DATASOURCE_*、SPRING_DATA_REDIS_*、
// TRUSTED_PROXIES、LINGSHU_OA_PROCESS_DEFINITION_DIR、SERVER_PORT）不在此列。
const MUST_INTERPOLATE = new Set([
  'LINGSHU_OA_SQL_SLOW_SQL_ENABLED',
  'LINGSHU_OA_SQL_SLOW_SQL_THRESHOLD_MS',
  'HIKARI_MAXIMUM_POOL_SIZE',
  'ATTACHMENT_MAX_FILE_SIZE_BYTES',
  'FLOWABLE_DATABASE_SCHEMA_UPDATE',
  'SPRING_JACKSON_DATE_FORMAT',
  'SPRING_JACKSON_TIME_ZONE',
  'MYBATIS_PLUS_MAPPER_LOCATIONS',
  'S3_ENDPOINT',
  'S3_PUBLIC_ENDPOINT',
  'S3_REGION',
  'S3_BUCKET',
  'S3_ACCESS_KEY',
  'S3_SECRET_KEY',
  'S3_UPLOAD_URL_TTL',
  'S3_DOWNLOAD_URL_TTL',
  'S3_PENDING_TTL',
  'S3_CLEANUP_INTERVAL',
  'TZ',
])
for (const [index, file] of COMPOSE_FILES.entries()) {
  const serverEnv = composeServiceEnvironment(composeTexts[index], 'lingshu-oa-server')
  for (const name of [...backendRuntimeVars].sort()) {
    if (!documented.has(name)) continue
    if (!serverEnv.has(name)) {
      errors.push(
        `compose ${file} 的 lingshu-oa-server.environment 缺少后端变量 ${name}：` +
          `容器里改 .env 不会生效`,
      )
      continue
    }
    if (MUST_INTERPOLATE.has(name)) {
      const value = serverEnv.get(name)
      const expected = new RegExp(`\\$\\{${name}(?::[-?][^}]*)?\\}`)
      if (!expected.test(value)) {
        errors.push(
          `compose ${file} 的 lingshu-oa-server.environment.${name} 必须写成 \${${name}...} 从 .env 透传`,
        )
      }
    }
  }
}

// #313 回归守卫：prod 是独立 profile，不加载 dev/demo/test。如果一个变量只在这些非生产配置里
// 有 ${VAR} 占位、而 prod 的 application*.yml 与 compose.prod.yaml 都没读到它，那么部署者按
// .env.example 在 .env 里设它，生产进程根本不会绑定——静默无效。跨 profile 取并集的检查发现不了。
// 反向放行：base（application.yml 对所有 profile 生效）已声明的变量不需要在 prod 重复。
const PROD_CONFIG_FILES = [
  'server/lingshu-oa-server/src/main/resources/application.yml',
  'server/lingshu-oa-server/src/main/resources/application-prod.yml',
  'compose.prod.yaml',
]
const NON_PROD_CONFIG_FILES = [
  'server/lingshu-oa-server/src/main/resources/application-dev.yml',
  'server/lingshu-oa-server/src/main/resources/application-demo.yml',
  'server/lingshu-oa-server/src/test/resources/application-test.yml',
]
const placeholdersIn = (files) =>
  new Set(
    files.flatMap((file) =>
      [...read(file).matchAll(/\$\{([A-Za-z_][A-Za-z0-9_]*)(?::[^}]*)?\}/g)].map(
        (match) => match[1],
      ),
    ),
  )
const readByProd = placeholdersIn(PROD_CONFIG_FILES)
const readOnlyByNonProd = placeholdersIn(NON_PROD_CONFIG_FILES)
for (const name of [...readOnlyByNonProd].sort()) {
  if (readByProd.has(name) || BUILD_ONLY.has(name)) continue
  if (!documented.has(name)) continue
  errors.push(
    `.env.example 列了 ${name}，但它只在非生产配置（dev/demo/test）里被读取，` +
      `prod 的 application*.yml 与 compose.prod.yaml 都没有它——生产改它静默无效`,
  )
}

if (errors.length) {
  console.error('环境变量模板检查失败：')
  for (const error of errors) console.error(`  - ${error}`)
  process.exit(1)
}

console.log(`env template ok (${documented.size} variables documented, ${consumed.size} consumed)`)
