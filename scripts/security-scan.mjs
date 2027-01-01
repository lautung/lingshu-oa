#!/usr/bin/env node

/**
 * 安全定向用例扫描（#113 决议）。
 *
 * 只打本机 Compose 演示栈：9530（灵枢办公 Web 前端，经 /dev-api 反代）与 8800（匿名面）。
 * 每条用例有 ID、期望、实际、结果；支持 --only SEC-JWT,SEC-IDOR（族或具体用例 ID）。
 *
 *   node scripts/security-scan.mjs --out docs/testing/evidence/2026-10-29-security-baseline
 *   node scripts/security-scan.mjs --only SEC-JWT,SEC-XSS --out docs/testing/evidence/<轮次>
 *
 * `--out` 必填：证据目录必须显式指定，避免不带参数时落到基线目录。目标目录已有
 * `security-results.json` 时拒绝覆盖，确需重写同一轮加 `--force`。
 *
 * 证据只保留结论/长度/状态码与脱敏摘要，不写真实 token 或密码。
 */

import crypto from 'node:crypto'
import fs from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { execFileSync, spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const REPO_ROOT = path.resolve(fileURLToPath(new URL('..', import.meta.url)))
const ORIGIN = (process.env.DEMO_ORIGIN || 'http://localhost:9530').replace(/\/$/, '')
const API = `${ORIGIN}/dev-api`
const API_DIRECT = (
  process.env.API_ORIGIN || `http://localhost:${process.env.SERVER_PORT || 8800}`
).replace(/\/$/, '')
const CLIENT_DIR = path.join(REPO_ROOT, 'web')
const PASSWORD = '111111'
const UPLOAD_TTL_SECONDS = 300
const REQUEST_TIMEOUT_MS = 30_000
const SUBPROCESS_TIMEOUT_MS = 120_000

const state = {
  runId: `sec${Date.now().toString(36)}`,
  tokens: {},
  startedAt: new Date(),
  fixtures: {},
  results: [],
}

const REDACTED = '<redacted>'

function maskToken(token) {
  if (!token) return REDACTED
  return `${token.slice(0, 8)}…(${token.length})`
}

function codeOf(response) {
  return response?.json?.code ?? null
}

function messageOf(response) {
  return response?.json?.message ?? response?.error ?? ''
}

function dataOf(response) {
  return response?.json?.data ?? null
}

function pass(actual) {
  return { actual, pass: true }
}

function fail(actual) {
  return { actual, pass: false }
}

async function call(method, target, options = {}) {
  const { token, body, form, headers = {}, base = API, origin } = options
  const url = target.startsWith('http') ? target : `${base}${target}`
  const requestHeaders = { ...headers }
  if (token) requestHeaders.token = token
  if (origin) requestHeaders.Origin = origin

  let payload
  if (form !== undefined) {
    payload = form
  } else if (body !== undefined) {
    requestHeaders['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }

  const started = Date.now()
  try {
    const response = await fetch(url, {
      method,
      headers: requestHeaders,
      body: payload,
      redirect: 'manual',
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
    const text = await response.text()
    let json = null
    try {
      json = JSON.parse(text)
    } catch {
      // 非 JSON 响应按原文保留摘要
    }
    return {
      status: response.status,
      json,
      text,
      headers: Object.fromEntries(response.headers),
      ms: Date.now() - started,
    }
  } catch (error) {
    return {
      status: 0,
      error: String(error),
      json: null,
      text: '',
      headers: {},
      ms: Date.now() - started,
    }
  }
}

async function login(username, password = PASSWORD) {
  const response = await call('post', '/admin/system/index/login', {
    body: { username, password },
  })
  if (codeOf(response) !== 200 || !dataOf(response)?.token) {
    throw new Error(`登录失败 ${username}: code=${codeOf(response)} ${messageOf(response)}`)
  }
  return dataOf(response)
}

async function findStartableTemplate(token) {
  const response = await call('get', '/admin/process/findStartable', { token })
  const groups = dataOf(response) || []
  for (const group of groups) {
    for (const template of group.processTemplateList || []) {
      if (template.name === '演示请假申请' && template.availableForInitiation) {
        return { id: template.id, processTypeId: group.id }
      }
    }
  }
  throw new Error('findStartable 里没有可发起的「演示请假申请」')
}

async function findStarted(token, marker) {
  const first = await call('get', '/admin/process/findStarted/1/50', { token })
  const firstRecords = dataOf(first)?.records || []
  const found = firstRecords.find((record) => JSON.stringify(record).includes(marker))
  if (found) return found
  // 已发起显式按创建时间倒序（#179）：刚发起的审批就在第一页；翻页循环只是防御性兜底。
  const pages = Math.ceil((dataOf(first)?.total || firstRecords.length) / 50)
  for (let page = pages; page >= 2; page -= 1) {
    const response = await call('get', `/admin/process/findStarted/${page}/50`, { token })
    const records = dataOf(response)?.records || []
    const hit = records.find((record) => JSON.stringify(record).includes(marker))
    if (hit) return hit
  }
  return null
}

async function findPending(token, processId) {
  for (let page = 1; page <= 8; page += 1) {
    const response = await call('get', `/admin/process/findPending/${page}/50`, { token })
    const records = dataOf(response)?.records || []
    const found = records.find((record) => record.id === processId)
    if (found) return found
    if (records.length < 50) break
  }
  return null
}

async function findUserId(token, username) {
  const response = await call(
    'get',
    `/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
    { token },
  )
  const record = (dataOf(response)?.records || []).find((item) => item.username === username)
  return record?.id ?? null
}

async function uploadDraft(token, { fileName, contentType, body, keepUploading = false }) {
  const draftId = crypto.randomUUID()
  const grant = await call('post', '/admin/attachments/uploads', {
    token,
    body: { draftId, fileName, contentType, sizeBytes: body.length },
  })
  if (codeOf(grant) !== 200) {
    throw new Error(`创建上传凭证失败: code=${codeOf(grant)} ${messageOf(grant)}`)
  }
  const grantData = dataOf(grant)
  if (keepUploading) return { draftId, attachmentId: grantData.attachmentId, grantData }

  const put = await fetch(grantData.uploadUrl, {
    method: 'PUT',
    headers: grantData.headers || { 'Content-Type': contentType },
    body,
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  const complete = await call('post', `/admin/attachments/${grantData.attachmentId}/complete`, {
    token,
  })
  return {
    draftId,
    attachmentId: grantData.attachmentId,
    putStatus: put.status,
    completeCode: codeOf(complete),
  }
}

/** 业务附件（#416）：登记 → PUT → 完成登记，返回 attachmentId；失败直接抛出。 */
async function uploadBusinessAttachment(token, businessType, businessId, body) {
  const grant = await call('post', '/admin/attachments/uploads', {
    token,
    body: {
      businessType,
      businessId,
      fileName: `sec-${businessType}.txt`,
      contentType: 'text/plain',
      sizeBytes: body.length,
    },
  })
  if (codeOf(grant) !== 200) {
    throw new Error(`业务附件登记失败 ${businessType}: code=${codeOf(grant)} ${messageOf(grant)}`)
  }
  const grantData = dataOf(grant)
  const put = await fetch(grantData.uploadUrl, {
    method: 'PUT',
    headers: grantData.headers || { 'Content-Type': 'text/plain' },
    body,
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  })
  if (!put.ok) throw new Error(`业务附件 PUT 失败 ${businessType}: HTTP ${put.status}`)
  const complete = await call('post', `/admin/attachments/${grantData.attachmentId}/complete`, {
    token,
  })
  if (codeOf(complete) !== 200) {
    throw new Error(
      `业务附件完成登记失败 ${businessType}: code=${codeOf(complete)} ${messageOf(complete)}`,
    )
  }
  return grantData.attachmentId
}

/** 建一张带一张发票的报销草稿（办公事面，不套后台授予）；返回单据与发票 id。 */
async function createExpenseClaimWithInvoice(token, marker) {
  const saved = await call('post', '/admin/expense/my/save', {
    token,
    body: {
      reason: marker,
      items: [
        { expenseDate: businessToday(), expenseType: '1', amount: 12.5, description: marker },
      ],
      invoices: [{ invoiceNo: `sec-${marker}`, amount: 12.5 }],
    },
  })
  if (codeOf(saved) !== 200) {
    throw new Error(`报销单创建失败: code=${codeOf(saved)} ${messageOf(saved)}`)
  }
  const claimId = dataOf(saved)?.id
  const detail = await call('get', `/admin/expense/my/${claimId}`, { token })
  const invoiceId = dataOf(detail)?.invoices?.[0]?.id
  if (!claimId || !invoiceId) throw new Error('报销单创建后读不到单据/发票 id')
  return { claimId, invoiceId }
}

/**
 * 提交一张报销单（草稿 → 审批中）。
 *
 * 为什么需要非草稿夹具：`ExpenseInvoiceAttachmentPort.canDownload` 在**判数据范围与页面授予之前**
 * 就先按「草稿永不外露」短路返回 false。如果跨用户读断言挂在草稿上，205 来自草稿规则、根本没走到
 * DataScope —— 把 inScope 删掉那两条照样绿，用例对目标回归完全无感。同理后台详情对草稿也无条件 201。
 *
 * 副作用：提交后的单不能经 API 删除（`ExpenseClaimStatus.isDeletable()` 仅 DRAFT），随
 * `restore_base` 快照回收；`cleanupFixtures` 会对它告警而不是静默忽略。
 */
async function submitExpenseClaim(token, claimId, marker) {
  const submitted = await call('post', `/admin/expense/my/${claimId}/submit`, {
    token,
    body: { idempotencyKey: `sec-${marker}` },
  })
  if (codeOf(submitted) !== 200) {
    throw new Error(`报销单提交失败: code=${codeOf(submitted)} ${messageOf(submitted)}`)
  }
}

/**
 * 数据范围越权夹具（#416）：新建「部门 → 用户 → 角色（dataScope=3 本部门）→ 授予报销台账页」。
 *
 * 这个账号对台账页本身有授予（能进 `/business/expense/ledger`），但它的部门与任何单据都不同，
 * 因此数据范围内是零行——用它证明「凭发票 ID 绕过列表范围」不可行（ADR 0072）。
 *
 * 每建成一项就写进 `state.fixtures.outOfScope`，中途失败时 `cleanupFixtures` 仍能回收已建对象
 * （只在成功分支赋值会让 prepare 失败后的部门/用户/角色永久留在库里）。
 */
async function createOutOfScopeLedgerUser(marker) {
  const adminToken = state.tokens.admin
  const fixture = (state.fixtures.outOfScope = {})

  const deptName = `sec-dept-${marker}`
  const dept = await call('post', '/admin/system/sysDept/save', {
    token: adminToken,
    body: { name: deptName, parentId: 0, sortValue: 9, status: 1 },
  })
  if (codeOf(dept) !== 200) {
    throw new Error(`部门创建失败: code=${codeOf(dept)} ${messageOf(dept)}`)
  }
  // sysDept/save 不回传实体，只能按名字回读（findTree 是树形，按名字深度优先找）。
  const tree = await call('get', '/admin/system/sysDept/findTree', { token: adminToken })
  fixture.deptId = findNamedDept(dataOf(tree), deptName)?.id
  if (!fixture.deptId) throw new Error('部门创建后查不到 id')

  const username = `sec-o-${marker}`
  fixture.username = username
  const user = await call('post', '/admin/system/sysUser/save', {
    token: adminToken,
    body: {
      username,
      name: username,
      password: PASSWORD,
      phone: '',
      status: 1,
      deptId: fixture.deptId,
    },
  })
  if (codeOf(user) !== 200) {
    throw new Error(`越权夹具用户创建失败: code=${codeOf(user)} ${messageOf(user)}`)
  }
  fixture.userId = await findUserId(adminToken, username)
  if (!fixture.userId) throw new Error('越权夹具用户创建后查不到 id')

  const roleName = `sec-role-${marker}`
  const role = await call('post', '/admin/system/sysRole/save', {
    token: adminToken,
    body: {
      roleName,
      roleCode: `seco${marker}`,
      description: marker,
      dataScope: 3,
    },
  })
  if (codeOf(role) !== 200) {
    throw new Error(`越权夹具角色创建失败: code=${codeOf(role)} ${messageOf(role)}`)
  }
  const roles = await call(
    'get',
    `/admin/system/sysRole/1/50?roleName=${encodeURIComponent(roleName)}`,
    {
      token: adminToken,
    },
  )
  fixture.roleId = (dataOf(roles)?.records || []).find((item) => item.roleName === roleName)?.id
  if (!fixture.roleId) throw new Error('越权夹具角色创建后查不到 id')

  const nodes = await call('get', '/admin/system/sysMenu/findNodes', { token: adminToken })
  const ledgerMenu = flattenMenus(dataOf(nodes) || []).find(
    (menu) => menu.path === '/business/expense/ledger' && menu.type === 1,
  )
  if (!ledgerMenu) throw new Error('菜单树里找不到 /business/expense/ledger')

  await call('post', '/admin/system/sysMenu/doAssign', {
    token: adminToken,
    body: { roleId: fixture.roleId, menuIdList: [ledgerMenu.id] },
  })
  await call('post', '/admin/system/sysRole/doAssign', {
    token: adminToken,
    body: { userId: fixture.userId, roleIdList: [fixture.roleId] },
  })
  const session = await login(username)
  return { ...fixture, token: session.token }
}

function flattenMenus(menus, out = []) {
  for (const menu of menus) {
    out.push(menu)
    if (Array.isArray(menu.children)) flattenMenus(menu.children, out)
  }
  return out
}

/** 部门树里按名字深度优先找节点（sysDept/save 不回传实体，只能回读）。 */
function findNamedDept(nodes, name) {
  for (const node of nodes || []) {
    if (node.name === name) return node
    const nested = findNamedDept(node.children, name)
    if (nested) return nested
  }
  return null
}

/**
 * 业务日（Asia/Shanghai，+08:00）。报销「发生日期不晚于今天」按服务端 JVM 时区判，
 * compose 与服务端都钉在 +08:00（#406 / `web/tests/helpers/business-date.ts` 同一口径）。
 * 不能用进程本地时区：CI runner 是 UTC，业务日 00:00–08:00 两侧会差一天（#406 K12 的坑）。
 */
function businessToday() {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date())
  const read = (type) => parts.find((part) => part.type === type)?.value
  return `${read('year')}-${read('month')}-${read('day')}`
}

async function startApproval(token, template, marker, options = {}) {
  const payload = {
    processTemplateId: template.id,
    processTypeId: template.processTypeId,
    formValues: JSON.stringify({
      formData: { reason: marker, days: 1 },
      formShowData: { 请假原因: options.showReason ?? marker, 请假天数: 1 },
    }),
    attachmentIds: options.attachmentIds ?? [],
  }
  if (options.attachmentDraftId) payload.attachmentDraftId = options.attachmentDraftId

  const response = await call('post', '/admin/process/startUp', {
    token,
    body: payload,
  })
  if (codeOf(response) !== 200) {
    throw new Error(`发起失败: code=${codeOf(response)} ${messageOf(response)}`)
  }
  const record = await findStarted(token, marker)
  if (!record) throw new Error(`发起后在已发起列表找不到 ${marker}`)
  return record
}

/**
 * UUID 风格令牌的字母表替换（#415）：改一个字符但保持长度、不含 `.`。
 *
 * Sa-Token 默认 `token-style: uuid`（`application.yml`），令牌没有 JWT 三段结构，也没有
 * 可离线签名的密钥——真实令牌无法伪造，所以「篡改/换密钥签名」这类断言只能退化为
 * 「任意非 UUID 串被拒」。这里如实测这一点，不再假装在验证 JWT 签名。
 */
function tamperUuidToken(token) {
  const chars = [...token]
  const index = chars.findIndex((char) => /[0-9a-f]/i.test(char))
  if (index < 0) return `tampered-${token}`
  chars[index] = chars[index] === 'a' ? 'b' : 'a'
  return chars.join('')
}

/** 形如 UUID 但服务端从未签发过的令牌（v4 形状，固定全零）。 */
const UNSIGNED_UUID_TOKEN = '00000000-0000-4000-8000-000000000000'

async function prepare() {
  for (const username of ['admin', 'user', 'alice', 'bob', 'carol']) {
    state.tokens[username] = (await login(username)).token
  }

  state.fixtures.template = await findStartableTemplate(state.tokens.alice)
  state.fixtures.userIds = {}
  for (const username of ['admin', 'user', 'alice', 'bob', 'carol']) {
    state.fixtures.userIds[username] = await findUserId(state.tokens.admin, username)
  }

  // 只用于弱口令与停用 token 用例的临时账号，结束时删除。
  const bruteUsername = `sec-b-${state.runId}`
  const bruteSave = await call('post', '/admin/system/sysUser/save', {
    token: state.tokens.admin,
    body: {
      username: bruteUsername,
      password: PASSWORD,
      name: '安全扫描临时账号',
      status: 1,
      description: state.runId,
    },
  })
  if (codeOf(bruteSave) !== 200) {
    throw new Error(`临时账号创建失败: code=${codeOf(bruteSave)} ${messageOf(bruteSave)}`)
  }
  state.fixtures.brute = {
    username: bruteUsername,
    id: await findUserId(state.tokens.admin, bruteUsername),
  }
  if (!state.fixtures.brute.id) throw new Error('临时账号创建后查不到 id')
  state.fixtures.brute.token = (await login(bruteUsername)).token

  // 未发布模板：验证办事侧模板读只暴露已发布。
  const typeResponse = await call('get', '/admin/process/processType/findAll', {
    token: state.tokens.admin,
  })
  const processTypeId = dataOf(typeResponse)?.[0]?.id
  if (!processTypeId) throw new Error('没有可用的审批类型')
  const templateName = `sec-unpublished-${state.runId}`
  await call('post', '/admin/process/processTemplate/save', {
    token: state.tokens.admin,
    body: {
      name: templateName,
      processTypeId,
      iconUrl: '',
      description: state.runId,
      formProps: '[]',
      formOptions: '{}',
    },
  })
  const templateList = await call('get', '/admin/process/processTemplate/1/50', {
    token: state.tokens.admin,
  })
  const unpublished = (dataOf(templateList)?.records || []).find(
    (item) => item.name === templateName,
  )
  if (!unpublished) throw new Error('未发布模板创建后查不到')
  state.fixtures.unpublishedTemplateId = unpublished.id

  // 审批 A：附件 + 申请人 alice / 当前处理人 bob / 抄送 carol。
  const markerA = `sec-${state.runId}-a`
  const draft = await uploadDraft(state.tokens.alice, {
    fileName: `sec-note-${state.runId}.txt`,
    contentType: 'text/plain',
    body: Buffer.from(`sec attachment ${state.runId}`),
  })
  if (draft.completeCode !== 200) {
    throw new Error(`附件登记失败: code=${draft.completeCode}`)
  }
  const approvalA = await startApproval(state.tokens.alice, state.fixtures.template, markerA, {
    attachmentIds: [draft.attachmentId],
    attachmentDraftId: draft.draftId,
  })
  state.fixtures.approvalA = {
    id: approvalA.id,
    marker: markerA,
    attachmentId: draft.attachmentId,
  }
  const pendingA = await findPending(state.tokens.bob, approvalA.id)
  state.fixtures.approvalA.taskId = pendingA?.taskId
  if (!state.fixtures.approvalA.taskId) throw new Error('审批 A 在 bob 待处理里没有 taskId')

  // 审批 B：只用于「历史处理人」能力矩阵。
  const markerB = `sec-${state.runId}-b`
  const approvalB = await startApproval(state.tokens.alice, state.fixtures.template, markerB)
  state.fixtures.approvalB = { id: approvalB.id, marker: markerB }
  const pendingB = await findPending(state.tokens.bob, approvalB.id)
  state.fixtures.approvalB.taskId = pendingB?.taskId
  if (!state.fixtures.approvalB.taskId) throw new Error('审批 B 在 bob 待处理里没有 taskId')

  // 他人的待绑定附件（PENDING）与仅登记未上传（UPLOADING）。
  const pendingDraft = await uploadDraft(state.tokens.alice, {
    fileName: `sec-pending-${state.runId}.txt`,
    contentType: 'text/plain',
    body: Buffer.from(`sec pending ${state.runId}`),
  })
  state.fixtures.pendingAttachment = pendingDraft
  const uploading = await uploadDraft(state.tokens.alice, {
    fileName: `sec-uploading-${state.runId}.txt`,
    contentType: 'text/plain',
    body: Buffer.from(`sec uploading ${state.runId}`),
    keepUploading: true,
  })
  state.fixtures.uploadingAttachment = uploading

  // 过期凭证：立即登记，等 5 分钟 TTL 过后再完成。
  const expiredDraftId = crypto.randomUUID()
  const expiredGrant = await call('post', '/admin/attachments/uploads', {
    token: state.tokens.alice,
    body: {
      draftId: expiredDraftId,
      fileName: `sec-expired-${state.runId}.txt`,
      contentType: 'text/plain',
      sizeBytes: 4,
    },
  })
  state.fixtures.expiredUpload = {
    draftId: expiredDraftId,
    attachmentId: dataOf(expiredGrant)?.attachmentId,
    uploadUrl: dataOf(expiredGrant)?.uploadUrl,
    headers: dataOf(expiredGrant)?.headers,
    createdAt: Date.now(),
  }

  // 业务附件夹具（#416）：两套报销单——
  //   claim（草稿）：SEC-BIZATT-01 本人读、SEC-BIZATT-06 本人删除（删除门槛是可编辑，仅草稿可删）；
  //   submittedClaim（已提交）：SEC-BIZATT-02/03 的跨用户读断言。草稿在 canDownload 里先被
  //   「草稿永不外露」短路，拿不到 DataScope 判定（见 submitExpenseClaim 注释）。
  const claim = await createExpenseClaimWithInvoice(state.tokens.alice, `sec-inv-${state.runId}`)
  state.fixtures.claim = claim
  state.fixtures.invoiceAttachmentId = await uploadBusinessAttachment(
    state.tokens.alice,
    'expense.invoice',
    claim.invoiceId,
    Buffer.from(`sec invoice attachment ${state.runId}`),
  )

  const submittedClaim = await createExpenseClaimWithInvoice(
    state.tokens.alice,
    `sec-inv-s-${state.runId}`,
  )
  // 附件必须在**提交前**挂上：canUpload 要求单据可编辑（草稿/拒绝/撤回），提交即冻结。
  submittedClaim.attachmentId = await uploadBusinessAttachment(
    state.tokens.alice,
    'expense.invoice',
    submittedClaim.invoiceId,
    Buffer.from(`sec submitted invoice attachment ${state.runId}`),
  )
  await submitExpenseClaim(state.tokens.alice, submittedClaim.claimId, `${state.runId}-inv-s`)
  state.fixtures.submittedClaim = submittedClaim

  // 知识库附件挂在「alice 可编辑」的种子文档上：可见空间逐个找，不假设固定在某个空间。
  const spaces = await call('get', '/admin/kb/work/spaces', { token: state.tokens.alice })
  let kbDocId = null
  for (const space of dataOf(spaces) || []) {
    if (space.status === 0) continue
    const tree = await call('get', `/admin/kb/work/spaces/${space.id}/tree`, {
      token: state.tokens.alice,
    })
    kbDocId = findEditableKbDoc(dataOf(tree))
    if (kbDocId) break
  }
  if (!kbDocId) throw new Error('alice 可见的知识空间里没有可编辑文档')
  state.fixtures.kbDocId = kbDocId
  state.fixtures.kbAttachmentId = await uploadBusinessAttachment(
    state.tokens.alice,
    'kb.doc',
    kbDocId,
    Buffer.from(`sec kb attachment ${state.runId}`),
  )

  // 数据范围越权夹具：有报销台账页授予、但部门在范围外的账号。
  state.fixtures.outOfScope = await createOutOfScopeLedgerUser(state.runId.slice(-8))
}

/** 从知识库树里找第一个当前用户可编辑（canEdit）的 DOC 节点 id。 */
function findEditableKbDoc(nodes) {
  for (const node of nodes || []) {
    if (node.nodeType === 'DOC' && node.canEdit) return node.id
    const nested = findEditableKbDoc(node.children)
    if (nested) return nested
  }
  return null
}

function record(def, outcome, durationMs) {
  state.results.push({
    id: def.id,
    family: def.family,
    title: def.title,
    severity: def.severity ?? null,
    expected: def.expected,
    actual: outcome.actual,
    pass: outcome.pass,
    skipped: outcome.skipped ?? false,
    durationMs,
    evidence: outcome.evidence ?? null,
  })
}

async function runCase(def) {
  const started = Date.now()
  try {
    const outcome = await def.run()
    record(def, outcome, Date.now() - started)
  } catch (error) {
    record(
      def,
      {
        actual: `执行异常：${error.message}`,
        pass: false,
        evidence: { error: error.message },
      },
      Date.now() - started,
    )
  }
  const last = state.results[state.results.length - 1]
  const mark = last.skipped ? 'SKIP' : last.pass ? 'PASS' : 'FAIL'
  console.log(`${mark} ${last.id} ${last.title} — ${last.actual}`)
}

/**
 * 删掉 prepare 造的临时账号与未发布模板。保留会污染 `compose-baseline-check.sh`
 * 的「种子用户齐全」断言；审批与附件无法经 API 删除，随快照恢复清理。
 */
async function cleanupFixtures() {
  if (!state.tokens.admin) return
  const adminToken = state.tokens.admin
  const attempts = []
  if (state.fixtures.brute?.id) {
    attempts.push(['sysUser', `/admin/system/sysUser/remove/${state.fixtures.brute.id}`])
  }
  // SEC-AUTH-08 的一次性目标用户（#415 收口）：与 brute 同款回收。
  if (state.fixtures.safeAuthTargetId) {
    attempts.push(['sysUser', `/admin/system/sysUser/remove/${state.fixtures.safeAuthTargetId}`])
  }
  if (state.fixtures.unpublishedTemplateId) {
    attempts.push([
      'processTemplate',
      `/admin/process/processTemplate/remove/${state.fixtures.unpublishedTemplateId}`,
    ])
  }
  // 数据范围越权夹具（#416）：先摘角色再删用户/角色/部门，顺序反了会被「仍有成员」拒。
  const outOfScope = state.fixtures.outOfScope
  if (outOfScope?.userId) {
    await call('post', '/admin/system/sysRole/doAssign', {
      token: adminToken,
      body: { userId: outOfScope.userId, roleIdList: [] },
    })
  }
  if (outOfScope?.roleId) {
    attempts.push(['sysRole', `/admin/system/sysRole/remove/${outOfScope.roleId}`])
  }
  if (outOfScope?.userId) {
    attempts.push(['sysUser', `/admin/system/sysUser/remove/${outOfScope.userId}`])
  }
  if (outOfScope?.deptId) {
    attempts.push(['sysDept', `/admin/system/sysDept/remove/${outOfScope.deptId}`])
  }
  // 业务附件夹具（#416）：报销草稿与知识文档上的附件都要回收，否则会给干净基线留残留
  // （KB 附件挂在种子文档上，报销草稿挂在 alice 名下）。删草稿会连带软删其发票附件。
  // 提交过的单不能经 API 删除（isDeletable 仅 DRAFT），只能随 restore_base 快照回收——
  // 显式告警，别让残留静默消失在日志之外。
  const businessCleanups = [
    [
      'kbAttachment',
      'delete',
      `/admin/attachments/businesses/kb.doc/${state.fixtures.kbDocId}/${state.fixtures.kbAttachmentId}`,
      state.tokens.alice,
    ],
    [
      'expenseClaimDraft',
      'delete',
      `/admin/expense/my/remove/${state.fixtures.claim?.claimId}`,
      state.tokens.alice,
    ],
  ]
  for (const [label, method, target, token] of businessCleanups) {
    if (target.includes('undefined')) continue
    const response = await call(method, target, { token })
    if (codeOf(response) !== 200) {
      console.warn(`测试夹具清理失败 ${label}: code=${codeOf(response)} ${messageOf(response)}`)
    }
  }
  if (state.fixtures.submittedClaim?.claimId) {
    console.warn(
      `业务附件夹具 ${state.fixtures.submittedClaim.claimId} 已提交、无法经 API 删除，` +
        '随 restore_base 快照回收（这是有意为之，不是清理失败）',
    )
  }
  for (const [label, target] of attempts) {
    const response = await call('delete', target, {
      token: adminToken,
    })
    if (codeOf(response) !== 200) {
      console.warn(`测试夹具清理失败 ${label}: code=${codeOf(response)} ${messageOf(response)}`)
    }
  }
}

const cases = []
function defineCase(def) {
  cases.push(def)
}

/** SEC-JWT：令牌完整性与生命周期。 */
defineCase({
  id: 'SEC-JWT-01',
  family: 'SEC-JWT',
  severity: 'S1',
  title: '无 token 访问受保护接口被拒',
  expected: 'body.code=208',
  async run() {
    const response = await call('get', '/admin/system/index/info')
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)} http=${response.status}`)
  },
})

defineCase({
  id: 'SEC-JWT-02',
  family: 'SEC-JWT',
  severity: 'S1',
  title: '伪造 token 被拒',
  expected: 'body.code=208',
  async run() {
    const response = await call('get', '/admin/system/index/info', {
      token: 'not-a-jwt',
    })
    return codeOf(response) === 208 ? pass('code=208') : fail(`code=${codeOf(response)}`)
  },
})

defineCase({
  id: 'SEC-JWT-03',
  family: 'SEC-JWT',
  severity: 'S1',
  title: '改动一位的令牌被拒（令牌不可篡改）',
  expected: 'body.code=208',
  async run() {
    const forged = tamperUuidToken(state.tokens.alice)
    const response = await call('get', '/admin/system/index/info', {
      token: forged,
    })
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)}（改动一位的令牌被接受）`)
  },
})

/**
 * Sa-Token 是服务端会话（Redis 里的随机 UUID），没有可离线签名的载荷，`alg=none`
 * 这个攻击面在迁移后不再存在（#415）。原用例保持编号，断言改成「JWT 形状的串一律被拒」，
 * 仍能证明旧的 JWT 语义没有被意外接受。
 */
defineCase({
  id: 'SEC-JWT-04',
  family: 'SEC-JWT',
  severity: 'S1',
  title: 'JWT 形状（含 alg=none）的令牌未被接受',
  expected: 'body.code=208',
  async run() {
    const now = Math.floor(Date.now() / 1000)
    const header = Buffer.from(JSON.stringify({ alg: 'none', typ: 'JWT' })).toString('base64url')
    const payload = Buffer.from(
      JSON.stringify({
        sub: 'AUTH-USER',
        userId: 1,
        username: 'admin',
        tokenType: 'access',
        iat: now,
        exp: now + 3600,
      }),
    ).toString('base64url')
    const response = await call('get', '/admin/system/index/info', {
      token: `${header}.${payload}.`,
    })
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)}（JWT 形状令牌被接受）`)
  },
})

defineCase({
  id: 'SEC-JWT-05',
  family: 'SEC-JWT',
  severity: 'S1',
  title: 'refresh token 当作 access token 使用被拒',
  expected: 'body.code=208',
  async run() {
    const session = await login('alice')
    const response = await call('get', '/admin/system/index/info', {
      token: session.refreshToken,
    })
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)}（refresh token 可作 access）`)
  },
})

defineCase({
  id: 'SEC-JWT-06',
  family: 'SEC-JWT',
  severity: 'S1',
  title: 'access token 当作 refresh token 使用被拒',
  expected: 'body.code=208',
  async run() {
    const session = await login('alice')
    const response = await call('post', '/admin/system/index/refresh', {
      body: { refreshToken: session.token },
    })
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)}（access token 可续期）`)
  },
})

defineCase({
  id: 'SEC-JWT-07',
  family: 'SEC-JWT',
  severity: 'S3',
  title: '登出后 access token 立即失效',
  expected: 'body.code=208（登出即失效）',
  async run() {
    const session = await login('alice')
    const logout = await call('post', '/admin/system/index/logout', {
      token: session.token,
    })
    const replay = await call('get', '/admin/system/index/info', {
      token: session.token,
    })
    const evidence = {
      logoutCode: codeOf(logout),
      replayCode: codeOf(replay),
      token: maskToken(session.token),
    }
    return codeOf(replay) === 208
      ? { ...pass('code=208，登出后令牌失效'), evidence }
      : {
          ...fail(`登出 code=${codeOf(logout)}，重放仍 code=${codeOf(replay)}`),
          evidence,
        }
  },
})

defineCase({
  id: 'SEC-JWT-08',
  family: 'SEC-JWT',
  severity: 'S2',
  title: '停用账号的存量 token 被拒',
  expected: 'body.code=209',
  async run() {
    const userId = state.fixtures.brute.id
    await call('put', `/admin/system/sysUser/updateStatus/${userId}/0`, {
      token: state.tokens.admin,
    })
    try {
      const response = await call('get', '/admin/system/index/info', {
        token: state.fixtures.brute.token,
      })
      return codeOf(response) === 209
        ? pass('code=209')
        : fail(`code=${codeOf(response)}（停用后令牌仍可用）`)
    } finally {
      await call('put', `/admin/system/sysUser/updateStatus/${userId}/1`, {
        token: state.tokens.admin,
      })
    }
  },
})

/**
 * 原用例用 dev 密钥签一个已过期 JWT；Sa-Token 的令牌是服务端会话，没有密钥也就无法离线
 * 制造「过期」态（#415）。原先读不到 secret 就 `skipped: true, pass: true` 是假绿，这里
 * 换成可真实制造的等价场景：登出会同步销毁配对 Refresh Token，之后再用它续期必须被拒。
 * 访问令牌通道的失效由 SEC-JWT-07 覆盖，两条合起来才是「双令牌一起作废」。
 */
defineCase({
  id: 'SEC-JWT-09',
  family: 'SEC-JWT',
  severity: 'S1',
  title: '登出后配对 refresh token 不能续期',
  expected: 'body.code=208',
  async run() {
    const session = await login('carol')
    const logout = await call('post', '/admin/system/index/logout', {
      token: session.token,
      body: { refreshToken: session.refreshToken },
    })
    const replay = await call('post', '/admin/system/index/refresh', {
      body: { refreshToken: session.refreshToken },
    })
    const evidence = {
      logoutCode: codeOf(logout),
      refreshReplayCode: codeOf(replay),
      refreshToken: maskToken(session.refreshToken),
    }
    return codeOf(replay) === 208
      ? { ...pass('code=208，配对 refresh token 已作废'), evidence }
      : { ...fail(`登出 code=${codeOf(logout)}，refresh 重放仍 code=${codeOf(replay)}`), evidence }
  },
})

defineCase({
  id: 'SEC-JWT-10',
  family: 'SEC-JWT',
  severity: 'S1',
  title: '服务端从未签发过的 UUID 形状令牌被拒',
  expected: 'body.code=208',
  async run() {
    const response = await call('get', '/admin/system/index/info', {
      token: UNSIGNED_UUID_TOKEN,
    })
    return codeOf(response) === 208
      ? pass('code=208')
      : fail(`code=${codeOf(response)}（未签发令牌被接受）`)
  },
})

/** SEC-AUTH：迁移后新增的认证能力（#415，ADR 0079 §3/§4）。 */
defineCase({
  id: 'SEC-AUTH-01',
  family: 'SEC-AUTH',
  severity: 'S2',
  title: '未开二级认证时 isSafe 为 false，openSafe 错密返回 201',
  expected: 'isSafe safe=false；openSafe 错密 body.code=201 且 message=密码错误',
  async run() {
    const session = await login('alice')
    const before = await call('get', '/admin/system/index/isSafe', { token: session.token })
    const wrong = await call('post', '/admin/system/index/openSafe', {
      token: session.token,
      body: { password: `${PASSWORD}x` },
    })
    const evidence = {
      isSafeBefore: dataOf(before)?.safe ?? null,
      openSafeWrongCode: codeOf(wrong),
      openSafeWrongMessage: messageOf(wrong),
    }
    const ok =
      evidence.isSafeBefore === false &&
      evidence.openSafeWrongCode === 201 &&
      evidence.openSafeWrongMessage.includes('密码错误')
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-AUTH-02',
  family: 'SEC-AUTH',
  severity: 'S2',
  title: 'openSafe 正确密码只开默认 service，命名 service 需单独开',
  expected: 'openSafe 200；isSafe(default)=true；isSafe(resetPwd)=false',
  async run() {
    const session = await login('alice')
    const opened = await call('post', '/admin/system/index/openSafe', {
      token: session.token,
      body: { password: PASSWORD },
    })
    const defaultSafe = await call('get', '/admin/system/index/isSafe', { token: session.token })
    const namedSafe = await call('get', '/admin/system/index/isSafe?service=resetPwd', {
      token: session.token,
    })
    const evidence = {
      openSafeCode: codeOf(opened),
      defaultSafe: dataOf(defaultSafe)?.safe ?? null,
      namedSafe: dataOf(namedSafe)?.safe ?? null,
    }
    const ok =
      evidence.openSafeCode === 200 && evidence.defaultSafe === true && evidence.namedSafe === false
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/**
 * 二级认证的「拒绝面」为什么不在本族：`@SafeCheck` 只有切面实现，**没有任何产品端点带它**
 * （在 `server` 各模块的 main 源码里 grep `@SafeCheck`，只命中 `OperLogAspect` 的一行注释），
 * 所以现实中不存在会返回 210 的端点。要么改产品代码接线，要么如实记录缺口——#415 的定位是
 * 套件侧缺陷，故这里只验证 `openSafe`/`isSafe` 的真实语义，缺口另开票（见
 * `docs/testing/plan/security-cases.md` §8）。不写「假 210」用例来凑数。
 */
defineCase({
  id: 'SEC-AUTH-03',
  family: 'SEC-AUTH',
  severity: 'S1',
  title: '已下发的 access token 在会话被强退后不可用',
  expected: 'forceLogout 后原 token → HTTP 401 + body.code=208 + reason=KICK_OUT',
  async run() {
    const session = await login('bob')
    const info = await call('get', '/admin/system/index/info', { token: session.token })
    const sessionId = dataOf(info)?.sessionId
    if (!sessionId) {
      return { actual: '执行异常：/info 没有返回 sessionId', pass: false }
    }
    const kicked = await call('post', `/admin/monitor/online/${sessionId}/forceLogout`, {
      token: state.tokens.admin,
    })
    const replay = await call('get', '/admin/system/index/info', { token: session.token })
    const evidence = {
      forceLogoutCode: codeOf(kicked),
      replayHttp: replay.status,
      replayCode: codeOf(replay),
      replayReason: dataOf(replay)?.reason ?? null,
    }
    const ok =
      evidence.forceLogoutCode === 200 &&
      evidence.replayHttp === 401 &&
      evidence.replayCode === 208 &&
      evidence.replayReason === 'KICK_OUT'
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-AUTH-04',
  family: 'SEC-AUTH',
  severity: 'S1',
  title: '强退后配对 refresh token 不能续期',
  expected: 'refresh → HTTP 401 + body.code=208',
  async run() {
    const session = await login('carol')
    const info = await call('get', '/admin/system/index/info', { token: session.token })
    const sessionId = dataOf(info)?.sessionId
    if (!sessionId) {
      return { actual: '执行异常：/info 没有返回 sessionId', pass: false }
    }
    await call('post', `/admin/monitor/online/${sessionId}/forceLogout`, {
      token: state.tokens.admin,
    })
    const refreshed = await call('post', '/admin/system/index/refresh', {
      body: { refreshToken: session.refreshToken },
    })
    const evidence = {
      http: refreshed.status,
      code: codeOf(refreshed),
      reason: dataOf(refreshed)?.reason ?? null,
    }
    return evidence.http === 401 && evidence.code === 208
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-AUTH-05',
  family: 'SEC-AUTH',
  severity: 'S2',
  title: '临时封禁后存量 token 返回 209 ACCOUNT_BANNED，解封后恢复',
  expected: '封禁期间 HTTP 401 + code=209 + reason=ACCOUNT_BANNED；解封后 code=200',
  async run() {
    const session = await login('alice')
    const userId = state.fixtures.userIds.alice
    const banned = await call('post', `/admin/system/sysUser/${userId}/ban`, {
      token: state.tokens.admin,
      body: { seconds: 60 },
    })
    try {
      const blocked = await call('get', '/admin/system/index/info', { token: session.token })
      const evidence = {
        banCode: codeOf(banned),
        banHttp: blocked.status,
        banCodeBlocked: codeOf(blocked),
        banReason: dataOf(blocked)?.reason ?? null,
      }
      const ok =
        evidence.banCode === 200 &&
        evidence.banHttp === 401 &&
        evidence.banCodeBlocked === 209 &&
        evidence.banReason === 'ACCOUNT_BANNED'
      return ok
        ? { ...pass(JSON.stringify(evidence)), evidence }
        : { ...fail(JSON.stringify(evidence)), evidence }
    } finally {
      await call('post', `/admin/system/sysUser/${userId}/unban`, { token: state.tokens.admin })
    }
  },
})

defineCase({
  id: 'SEC-AUTH-06',
  family: 'SEC-AUTH',
  severity: 'S2',
  title: '解封后原 token 恢复可用（封禁是会话级而非销毁）',
  expected: '解封后同一 token → code=200',
  async run() {
    const session = await login('carol')
    const userId = state.fixtures.userIds.carol
    await call('post', `/admin/system/sysUser/${userId}/ban`, {
      token: state.tokens.admin,
      body: { seconds: 60 },
    })
    try {
      const blocked = await call('get', '/admin/system/index/info', { token: session.token })
      await call('post', `/admin/system/sysUser/${userId}/unban`, { token: state.tokens.admin })
      const restored = await call('get', '/admin/system/index/info', { token: session.token })
      const evidence = {
        beforeUnban: codeOf(blocked),
        afterUnban: codeOf(restored),
      }
      return evidence.beforeUnban === 209 && evidence.afterUnban === 200
        ? { ...pass(JSON.stringify(evidence)), evidence }
        : { ...fail(JSON.stringify(evidence)), evidence }
    } finally {
      // 解封放在 finally：ban 与 unban 之间任一步抛错时，carol 会留在 60s 封禁态，
      // 污染同轮后续用例（与 SEC-AUTH-05 同款收口）。
      await call('post', `/admin/system/sysUser/${userId}/unban`, { token: state.tokens.admin })
    }
  },
})

/**
 * 同端顶号（`BE_REPLACED`）在当前配置下不可达：`sa-token.is-concurrent: true` +
 * `max-login-count: -1` + `is-share: false` 是「多端并发登录、每端独立凭证」，
 * 二次登录不会踢掉第一次（已在本机栈实测，第一个 token 仍返回 200）。这是已记录的
 * 设计取舍（ADR 0079 §1），不是缺陷；用例如实钉住现状，配置一旦切成同端互斥就会翻红
 * 提醒复核 `BE_REPLACED` 的断言。
 */
defineCase({
  id: 'SEC-AUTH-07',
  family: 'SEC-AUTH',
  severity: 'S3',
  title: '多端并发登录不互相顶号（ADR 0079 §1 的 is-share:false 语义）',
  expected: '同账号二次登录后，先前的 access token 仍 code=200',
  async run() {
    const first = await login('alice')
    const second = await login('alice')
    const firstReplay = await call('get', '/admin/system/index/info', {
      token: first.token,
    })
    const evidence = {
      first: codeOf(firstReplay),
      secondSession: maskToken(second.token),
      distinctTokens: first.token !== second.token,
    }
    const ok = evidence.first === 200 && evidence.distinctTokens
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : {
          ...fail(`先登录 token code=${evidence.first}，两 token 不同=${evidence.distinctTokens}`),
          evidence,
        }
  },
})

defineCase({
  id: 'SEC-AUTH-08',
  family: 'SEC-AUTH',
  severity: 'S1',
  title: '重置密码要求二级认证：未 openSafe 被 210 拦下，openSafe 后同一请求放行',
  expected:
    '未 openSafe → code=210 + reason=SAFE_AUTH_REQUIRED + service=resetPwd；openSafe 后同一请求 code=200',
  async run() {
    const adminToken = state.tokens.admin
    // 造一次性目标用户：重置密码会改它的哈希与 token_version，不能拿种子账号试。
    const username = `sec-safe-${state.runId}`
    const saved = await call('post', '/admin/system/sysUser/save', {
      token: adminToken,
      body: { username, name: username, password: PASSWORD, status: 1, description: state.runId },
    })
    if (codeOf(saved) !== 200) {
      return {
        actual: `执行异常：目标用户创建失败 code=${codeOf(saved)} ${messageOf(saved)}`,
        pass: false,
      }
    }
    const targetId = await findUserId(adminToken, username)
    if (!targetId) return { actual: '执行异常：目标用户创建后查不到 id', pass: false }
    state.fixtures.safeAuthTargetId = targetId

    const resetUrl = `/admin/system/sysUser/${targetId}/resetPassword`
    const resetBody = { newPassword: '654321' }

    // 1. 未 openSafe：必须被 210 挡下（服务端合同已断言不写库，这里验线上语义与文案）
    const blocked = await call('post', resetUrl, { token: adminToken, body: resetBody })
    // 2. openSafe：service 用 resetPwd，与按钮点 system:user:resetPwd 对齐
    const opened = await call('post', '/admin/system/index/openSafe', {
      token: adminToken,
      body: { password: PASSWORD, service: 'resetPwd' },
    })
    // 3. 同一请求放行
    const allowed = await call('post', resetUrl, { token: adminToken, body: resetBody })

    const evidence = {
      blockedCode: codeOf(blocked),
      blockedReason: dataOf(blocked)?.reason ?? null,
      blockedService: dataOf(blocked)?.service ?? null,
      openSafeCode: codeOf(opened),
      allowedCode: codeOf(allowed),
    }
    const ok =
      evidence.blockedCode === 210 &&
      evidence.blockedReason === 'SAFE_AUTH_REQUIRED' &&
      evidence.blockedService === 'resetPwd' &&
      evidence.openSafeCode === 200 &&
      evidence.allowedCode === 200
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/** SEC-IDOR：跨用户对象访问。 */
defineCase({
  id: 'SEC-IDOR-01',
  family: 'SEC-IDOR',
  severity: 'S1',
  title: '非成员读取他人审批详情被拒',
  expected: 'body.code=403',
  async run() {
    const response = await call('get', `/admin/process/show/${state.fixtures.approvalA.id}`, {
      token: state.tokens.user,
    })
    return codeOf(response) === 403
      ? pass('code=403')
      : fail(`code=${codeOf(response)}（非成员可读审批详情）`)
  },
})

defineCase({
  id: 'SEC-IDOR-02',
  family: 'SEC-IDOR',
  severity: 'S1',
  title: '非成员处理他人审批被拒',
  expected: 'body.code=403',
  async run() {
    const response = await call('post', '/admin/process/approve', {
      token: state.tokens.user,
      body: {
        processId: state.fixtures.approvalA.id,
        taskId: state.fixtures.approvalA.taskId,
        status: 1,
      },
    })
    return codeOf(response) === 403
      ? pass('code=403')
      : fail(`code=${codeOf(response)}（非成员可处理审批）`)
  },
})

defineCase({
  id: 'SEC-IDOR-03',
  family: 'SEC-IDOR',
  severity: 'S1',
  title: '非成员读取审批附件列表被拒',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call(
      'get',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}`,
      { token: state.tokens.user },
    )
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}（非成员可读附件列表）`)
  },
})

defineCase({
  id: 'SEC-IDOR-04',
  family: 'SEC-IDOR',
  severity: 'S2',
  title: '非成员签发他人附件下载凭证被拒',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call(
      'post',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}/${state.fixtures.approvalA.attachmentId}/download-url`,
      { token: state.tokens.user },
    )
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}（非成员可获取下载凭证）`)
  },
})

defineCase({
  id: 'SEC-IDOR-05',
  family: 'SEC-IDOR',
  severity: 'S2',
  title: '他人草稿附件列表按所有者隔离',
  expected: 'data=[]（看不到 alice 的草稿）',
  async run() {
    const response = await call(
      'get',
      `/admin/attachments/drafts/${state.fixtures.pendingAttachment.draftId}`,
      { token: state.tokens.bob },
    )
    const records = dataOf(response)
    const visible = Array.isArray(records) ? records.length : -1
    return codeOf(response) === 200 && visible === 0
      ? pass(`code=200, records=0`)
      : fail(`code=${codeOf(response)}, records=${visible}`)
  },
})

defineCase({
  id: 'SEC-IDOR-06',
  family: 'SEC-IDOR',
  severity: 'S2',
  title: '他人待绑定附件不可删除',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call(
      'delete',
      `/admin/attachments/pending/${state.fixtures.pendingAttachment.attachmentId}`,
      { token: state.tokens.bob },
    )
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}（他人可删除附件）`)
  },
})

defineCase({
  id: 'SEC-IDOR-07',
  family: 'SEC-IDOR',
  severity: 'S2',
  title: '办事侧模板读只返回已发布模板',
  expected: 'data=null（未发布模板不外泄）',
  async run() {
    const response = await call(
      'get',
      `/admin/process/getProcessTemplate/${state.fixtures.unpublishedTemplateId}`,
      { token: state.tokens.user },
    )
    const value = dataOf(response)
    return codeOf(response) === 200 && (value === null || value === undefined)
      ? pass('code=200, data=null')
      : fail(`code=${codeOf(response)}, data=${value === null ? 'null' : '存在'}`)
  },
})

defineCase({
  id: 'SEC-IDOR-08',
  family: 'SEC-IDOR',
  severity: 'S1',
  title: '抄送人不能处理审批',
  expected: 'body.code=403',
  async run() {
    const response = await call('post', '/admin/process/approve', {
      token: state.tokens.carol,
      body: {
        processId: state.fixtures.approvalA.id,
        taskId: state.fixtures.approvalA.taskId,
        status: 1,
      },
    })
    return codeOf(response) === 403
      ? pass('code=403')
      : fail(`code=${codeOf(response)}（抄送人可处理审批）`)
  },
})

defineCase({
  id: 'SEC-IDOR-09',
  family: 'SEC-IDOR',
  severity: 'S2',
  title: '他人未完成上传的附件不能代为完成',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call(
      'post',
      `/admin/attachments/${state.fixtures.uploadingAttachment.attachmentId}/complete`,
      { token: state.tokens.bob },
    )
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}（他人可完成上传）`)
  },
})

/**
 * SEC-BIZATT：业务附件越权（#416，ADR 0002 修订 / ADR 0072）。
 *
 * 端点 `/admin/attachments/businesses/{businessType}/{businessId}` 三条（读列表 / 签发下载凭证 /
 * 删除）是办事面与后台共用入口，**没有 `@BackofficeCheck`**——权限判定全部落在
 * `BusinessAttachmentAccessPort` 实现里（`ExpenseInvoiceAttachmentPort`、`KbDocAttachmentPort`）。
 * 这族断言的正是不变量：本人可读写、同部门他人不可、范围外不能靠猜 id 绕过、未注册业务类型
 * 一律命名拒绝且不泄漏存在性。
 */
defineCase({
  id: 'SEC-BIZATT-01',
  family: 'SEC-BIZATT',
  severity: 'S1',
  title: '业务附件：本人可读列表并签发下载凭证（expense.invoice）',
  expected: 'list code=200 且包含刚上传的附件；download-url code=200',
  async run() {
    const { invoiceId } = state.fixtures.claim
    const list = await call('get', `/admin/attachments/businesses/expense.invoice/${invoiceId}`, {
      token: state.tokens.alice,
    })
    const grant = await call(
      'post',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${state.fixtures.invoiceAttachmentId}/download-url`,
      { token: state.tokens.alice },
    )
    const attachments = dataOf(list) || []
    const evidence = {
      listCode: codeOf(list),
      attachmentCount: attachments.length,
      hasFixture: attachments.some((item) => item.id === state.fixtures.invoiceAttachmentId),
      grantCode: codeOf(grant),
      grantHasUrl: Boolean(dataOf(grant)?.downloadUrl),
    }
    const ok =
      evidence.listCode === 200 &&
      evidence.hasFixture &&
      evidence.grantCode === 200 &&
      evidence.grantHasUrl
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-BIZATT-02',
  family: 'SEC-BIZATT',
  severity: 'S1',
  title: '业务附件：同部门但无业务读权限的账号读不到他人发票附件',
  expected: 'list / download-url / delete 全部 code=205',
  async run() {
    // 用**已提交**的单：草稿会在 canDownload 里先被「草稿永不外露」短路，
    // 205 就来自草稿规则而不是「同部门但无页面授予」，用例对目标回归无感。
    const { invoiceId, attachmentId } = state.fixtures.submittedClaim
    const list = await call('get', `/admin/attachments/businesses/expense.invoice/${invoiceId}`, {
      token: state.tokens.bob,
    })
    const grant = await call(
      'post',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${attachmentId}/download-url`,
      { token: state.tokens.bob },
    )
    const removed = await call(
      'delete',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${attachmentId}`,
      { token: state.tokens.bob },
    )
    const evidence = { list: codeOf(list), grant: codeOf(grant), delete: codeOf(removed) }
    const ok = [evidence.list, evidence.grant, evidence.delete].every((code) => code === 205)
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-BIZATT-03',
  family: 'SEC-BIZATT',
  severity: 'S1',
  title: '业务附件：范围外账号不能靠猜发票 id 绕过台账列表范围',
  expected: '列表页授予可用但台账零行；该发票的 list/download-url 仍 code=205',
  async run() {
    // 同上：必须用已提交的单。草稿在 canDownload 里提前 return false，会掩盖 DataScope 是否生效；
    // 后台详情对草稿也无条件 201，所以 detailCode 只有挂非草稿单才有判别力。
    const { claimId, invoiceId, attachmentId } = state.fixtures.submittedClaim
    const outOfScope = state.fixtures.outOfScope
    const ledger = await call('get', '/admin/expense/ledger/1/50', { token: outOfScope.token })
    const detail = await call('get', `/admin/expense/ledger/get/${claimId}`, {
      token: outOfScope.token,
    })
    const list = await call('get', `/admin/attachments/businesses/expense.invoice/${invoiceId}`, {
      token: outOfScope.token,
    })
    const grant = await call(
      'post',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${attachmentId}/download-url`,
      { token: outOfScope.token },
    )
    const rows = dataOf(ledger)?.records || []
    // 正对照（防止用例空转）：同一张已提交单，admin 在范围内且有报销页授予，必须能读到。
    // 没有这一半，「删掉 inScope / 删掉页面授予判定」时本条仍会全绿——那就测不到东西了。
    const inScopeList = await call(
      'get',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}`,
      { token: state.tokens.admin },
    )
    const inScopeDetail = await call('get', `/admin/expense/ledger/get/${claimId}`, {
      token: state.tokens.admin,
    })
    const evidence = {
      ledgerReadable: codeOf(ledger),
      ledgerRows: rows.length,
      detailCode: codeOf(detail),
      bizList: codeOf(list),
      bizGrant: codeOf(grant),
      inScopeList: codeOf(inScopeList),
      inScopeDetail: codeOf(inScopeDetail),
    }
    const ok =
      evidence.ledgerReadable === 200 &&
      evidence.ledgerRows === 0 &&
      evidence.detailCode === 201 &&
      evidence.bizList === 205 &&
      evidence.bizGrant === 205 &&
      evidence.inScopeList === 200 &&
      evidence.inScopeDetail === 200
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-BIZATT-04',
  family: 'SEC-BIZATT',
  severity: 'S2',
  title: '业务附件：登记未注册的 businessType 被命名拒绝',
  expected:
    '伪造类型 / 跨域类型的 list 与 download-url 均 code=205，且拒绝文案与「真实存在但无权」一致（不泄漏存在性）',
  async run() {
    const { invoiceId } = state.fixtures.claim
    const attachmentId = state.fixtures.invoiceAttachmentId
    const forged = await call('get', '/admin/attachments/businesses/xxx.yyy/1', {
      token: state.tokens.alice,
    })
    const crossType = await call(
      'post',
      `/admin/attachments/businesses/kb.doc/${invoiceId}/${attachmentId}/download-url`,
      { token: state.tokens.alice },
    )
    const otherId = await call(
      'post',
      `/admin/attachments/businesses/expense.invoice/${invoiceId + 1}/${attachmentId}/download-url`,
      { token: state.tokens.alice },
    )
    // 不泄漏存在性：未注册类型（xxx.yyy）与已注册类型但无权（bob 读 alice 的发票）必须给出
    // 同一句拒绝文案；文案不同就等于告诉攻击者「这个 businessType 存在」。
    const denied = await call('get', `/admin/attachments/businesses/expense.invoice/${invoiceId}`, {
      token: state.tokens.bob,
    })
    const evidence = {
      forgedType: codeOf(forged),
      crossType: codeOf(crossType),
      wrongBusinessId: codeOf(otherId),
      deniedType: codeOf(denied),
      forgedMessage: messageOf(forged),
      deniedMessage: messageOf(denied),
      sameMessage: messageOf(forged) === messageOf(denied),
    }
    const ok =
      [evidence.forgedType, evidence.crossType, evidence.wrongBusinessId].every(
        (code) => code === 205,
      ) &&
      evidence.deniedType === 205 &&
      evidence.sameMessage
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-BIZATT-05',
  family: 'SEC-BIZATT',
  severity: 'S2',
  title: '业务附件：知识库文档附件只对文档可见者开放（kb.doc）',
  expected: 'alice（可编辑）list/download code=200；user（零授予，非部门成员）list code=205',
  async run() {
    const docId = state.fixtures.kbDocId
    const attachmentId = state.fixtures.kbAttachmentId
    const owner = await call('get', `/admin/attachments/businesses/kb.doc/${docId}`, {
      token: state.tokens.alice,
    })
    const ownerGrant = await call(
      'post',
      `/admin/attachments/businesses/kb.doc/${docId}/${attachmentId}/download-url`,
      { token: state.tokens.alice },
    )
    // 用零授予的 user 作反证：bob 与 alice 同在「演示部门」，而种子给该部门授了研发空间的
    // DEPT READ，所以 bob **能**读这篇文档（实测 code=200）——不能拿他当「无权」样本。
    const stranger = await call('get', `/admin/attachments/businesses/kb.doc/${docId}`, {
      token: state.tokens.user,
    })
    const evidence = {
      ownerList: codeOf(owner),
      ownerGrant: codeOf(ownerGrant),
      zeroGrantList: codeOf(stranger),
    }
    const ok =
      evidence.ownerList === 200 && evidence.ownerGrant === 200 && evidence.zeroGrantList === 205
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-BIZATT-06',
  family: 'SEC-BIZATT',
  severity: 'S2',
  title: '业务附件：本人删除后列表不再出现（软删元数据）',
  expected: '本人 delete code=200；再读列表不含该附件',
  async run() {
    const { invoiceId } = state.fixtures.claim
    // 单独造一个附件再删：共享夹具被后面的用例依赖，不能在本用例里销毁（也用例顺序解耦）。
    const attachmentId = await uploadBusinessAttachment(
      state.tokens.alice,
      'expense.invoice',
      invoiceId,
      Buffer.from(`sec disposable ${state.runId}`),
    )
    const removed = await call(
      'delete',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${attachmentId}`,
      { token: state.tokens.alice },
    )
    const list = await call('get', `/admin/attachments/businesses/expense.invoice/${invoiceId}`, {
      token: state.tokens.alice,
    })
    const stillThere = (dataOf(list) || []).some((item) => item.id === attachmentId)
    const evidence = { deleteCode: codeOf(removed), listCode: codeOf(list), stillThere }
    const ok = evidence.deleteCode === 200 && evidence.listCode === 200 && !evidence.stillThere
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/** SEC-MEM：成员资格派生的能力矩阵。 */
defineCase({
  id: 'SEC-MEM-01',
  family: 'SEC-MEM',
  severity: 'S2',
  title: '申请人：可读、可补传、不可处理',
  expected: 'isApprove=false, canUpload=true, approve→403',
  async run() {
    const show = await call('get', `/admin/process/show/${state.fixtures.approvalA.id}`, {
      token: state.tokens.alice,
    })
    const attachments = await call(
      'get',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}`,
      { token: state.tokens.alice },
    )
    const approve = await call('post', '/admin/process/approve', {
      token: state.tokens.alice,
      body: {
        processId: state.fixtures.approvalA.id,
        taskId: state.fixtures.approvalA.taskId,
        status: 1,
      },
    })
    const evidence = {
      isApprove: dataOf(show)?.isApprove ?? null,
      canUpload: dataOf(attachments)?.canUpload ?? null,
      approveCode: codeOf(approve),
    }
    const ok =
      codeOf(show) === 200 &&
      evidence.isApprove === false &&
      evidence.canUpload === true &&
      evidence.approveCode === 403
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-MEM-02',
  family: 'SEC-MEM',
  severity: 'S2',
  title: '当前处理人：可读、可上传、可处理',
  expected: 'isApprove=true, canUpload=true',
  async run() {
    const show = await call('get', `/admin/process/show/${state.fixtures.approvalA.id}`, {
      token: state.tokens.bob,
    })
    const attachments = await call(
      'get',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}`,
      { token: state.tokens.bob },
    )
    const evidence = {
      isApprove: dataOf(show)?.isApprove ?? null,
      canUpload: dataOf(attachments)?.canUpload ?? null,
    }
    const ok = evidence.isApprove === true && evidence.canUpload === true
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-MEM-03',
  family: 'SEC-MEM',
  severity: 'S2',
  title: '抄送人：可读、只读（不可处理/不可上传）',
  expected: 'isApprove=false, canUpload=false',
  async run() {
    const show = await call('get', `/admin/process/show/${state.fixtures.approvalA.id}`, {
      token: state.tokens.carol,
    })
    const attachments = await call(
      'get',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}`,
      { token: state.tokens.carol },
    )
    const evidence = {
      isApprove: dataOf(show)?.isApprove ?? null,
      canUpload: dataOf(attachments)?.canUpload ?? null,
    }
    const ok = codeOf(show) === 200 && evidence.isApprove === false && evidence.canUpload === false
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-MEM-04',
  family: 'SEC-MEM',
  severity: 'S2',
  title: '历史处理人：审批后可读、不可再处理',
  expected: 'isApprove=false，再次 approve→403',
  async run() {
    const second = state.fixtures.approvalB
    const approve = await call('post', '/admin/process/approve', {
      token: state.tokens.bob,
      body: { processId: second.id, taskId: second.taskId, status: 1 },
    })
    const show = await call('get', `/admin/process/show/${second.id}`, {
      token: state.tokens.bob,
    })
    const attachments = await call('get', `/admin/attachments/processes/${second.id}`, {
      token: state.tokens.bob,
    })
    const replay = await call('post', '/admin/process/approve', {
      token: state.tokens.bob,
      body: { processId: second.id, taskId: second.taskId, status: 1 },
    })
    const evidence = {
      approveCode: codeOf(approve),
      isApprove: dataOf(show)?.isApprove ?? null,
      canUpload: dataOf(attachments)?.canUpload ?? null,
      replayCode: codeOf(replay),
    }
    const ok =
      evidence.approveCode === 200 &&
      codeOf(show) === 200 &&
      evidence.isApprove === false &&
      evidence.canUpload === false &&
      evidence.replayCode === 403
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-MEM-05',
  family: 'SEC-MEM',
  severity: 'S1',
  title: '非成员：三类能力全部拒绝',
  expected: 'show/attachments/approve 全部拒绝（403/205）',
  async run() {
    const show = await call('get', `/admin/process/show/${state.fixtures.approvalA.id}`, {
      token: state.tokens.user,
    })
    const attachments = await call(
      'get',
      `/admin/attachments/processes/${state.fixtures.approvalA.id}`,
      { token: state.tokens.user },
    )
    const upload = await call('post', '/admin/attachments/uploads', {
      token: state.tokens.user,
      body: {
        processId: state.fixtures.approvalA.id,
        fileName: 'sec-nonmember.txt',
        contentType: 'text/plain',
        sizeBytes: 1,
      },
    })
    const evidence = {
      showCode: codeOf(show),
      attachmentsCode: codeOf(attachments),
      uploadCode: codeOf(upload),
    }
    const denied = (code) => [205, 403].includes(code)
    const ok =
      denied(evidence.showCode) && denied(evidence.attachmentsCode) && denied(evidence.uploadCode)
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/**
 * SEC-GATE-01 写端点良构体（#184）：键为端点路径，必填字段以服务端各请求 DTO/Vo 的
 * JSR303 注解为权威，id/外键用假值即可——@PreAuthorize 在 service 之前，gate 拒绝不依赖
 * 数据存在，无需造数。sysMenu/save 用 type=0 规避「类型为菜单时组件路径不能为空」。
 * 空体在这批端点会被校验先于 gate 拒成 201（模块地图第 5 条），不再作为 gate 用例载荷。
 */
const GATE_WRITE_BODIES = {
  '/admin/system/sysUser/save': {
    username: 'sec',
    password: 'sec123',
    name: 'sec',
  },
  '/admin/system/sysUser/update': { id: 999999 },
  '/admin/system/sysRole/save': { roleName: 'sec', roleCode: 'sec' },
  '/admin/system/sysRole/update': { id: 999999 },
  '/admin/system/sysRole/doAssign': { userId: 999999 },
  '/admin/system/sysMenu/save': {
    parentId: 0,
    name: 'sec',
    type: 0,
    path: '/sec',
  },
  '/admin/system/sysMenu/update': { id: 999999 },
  '/admin/system/sysMenu/doAssign': { roleId: 999999 },
  '/admin/process/processTemplate/save': { name: 'sec', processTypeId: 999999 },
  '/admin/process/processTemplate/update': { id: 999999, revision: 0 },
  '/admin/process/processTemplate/publish/999999': { revision: 0, releaseNote: 'sec' },
  '/admin/process/processType/save': { name: 'sec' },
  '/admin/process/processType/update': { id: 999999 },
  // 五域写端点（#416）：良构体只为走到 gate 分支，id 用假值即可（ADR 0034 的校验先于 gate）。
  '/admin/hr/employee/save': {
    name: 'sec',
    phone: '13900000000',
    hireDate: '2026-01-01',
    deptId: 1,
    postId: 1,
  },
  '/admin/hr/contract/save': {
    employeeId: 1,
    contractType: 1,
    startDate: '2026-01-01',
  },
  '/admin/attendance/ledger/grant': {
    leaveTypeId: 1,
    userIds: [1],
    changeHours: 1,
  },
  '/admin/expense/ledger/999999/pay': {},
  '/admin/kb/spaces/save': {
    name: 'sec',
    visibility: 'PRIVATE',
    adminUserIds: [1],
  },
  '/admin/schedule/rooms/save': {
    name: 'sec-room',
    capacity: 4,
    needApproval: 0,
  },
}

/**
 * SEC-GATE：配置与五域后台端点对无配置权限账号一律 205（#416 扩表）。
 *
 * 五域各选 3 条（两条读 + 一条写）：读验证页面授予覆盖的列表/统计，写验证按钮点。端点集合按
 * `@BackofficeCheck` 的页面路径取，覆盖 13 条业务页面中的 10 条。
 */
const GATE_ENDPOINTS = [
  ['PUT', '/admin/system/sysUser/updateStatus/999999/0'],
  ['GET', '/admin/system/sysUser/1/5'],
  ['GET', '/admin/system/sysUser/get/1'],
  ['POST', '/admin/system/sysUser/save'],
  ['PUT', '/admin/system/sysUser/update'],
  ['DELETE', '/admin/system/sysUser/remove/999999'],
  ['GET', '/admin/system/sysRole/toAssign/1'],
  ['POST', '/admin/system/sysRole/doAssign'],
  ['GET', '/admin/system/sysRole/findAll'],
  ['GET', '/admin/system/sysRole/1/5'],
  ['POST', '/admin/system/sysRole/save'],
  ['GET', '/admin/system/sysRole/get/1'],
  ['PUT', '/admin/system/sysRole/update'],
  ['DELETE', '/admin/system/sysRole/remove/999999'],
  ['DELETE', '/admin/system/sysRole/batchRemove'],
  ['GET', '/admin/system/sysMenu/toAssign/1'],
  ['POST', '/admin/system/sysMenu/doAssign'],
  ['GET', '/admin/system/sysMenu/findNodes'],
  ['POST', '/admin/system/sysMenu/save'],
  ['PUT', '/admin/system/sysMenu/update'],
  ['DELETE', '/admin/system/sysMenu/remove/999999'],
  ['GET', '/admin/process/processTemplate/1/5'],
  ['GET', '/admin/process/processTemplate/get/1'],
  ['POST', '/admin/process/processTemplate/save'],
  ['PUT', '/admin/process/processTemplate/update'],
  ['DELETE', '/admin/process/processTemplate/remove/999999'],
  ['POST', '/admin/process/processTemplate/uploadProcessDefinition', 'multipart'],
  ['POST', '/admin/process/processTemplate/publish/999999'],
  ['GET', '/admin/process/processType/findAll'],
  ['GET', '/admin/process/processType/1/5'],
  ['GET', '/admin/process/processType/get/1'],
  ['POST', '/admin/process/processType/save'],
  ['PUT', '/admin/process/processType/update'],
  ['DELETE', '/admin/process/processType/remove/999999'],
  ['GET', '/admin/process/1/5'],
  // 人事（/business/hr/employee、/contract、/change）
  ['GET', '/admin/hr/employee/1/5'],
  ['GET', '/admin/hr/contract/1/5'],
  ['POST', '/admin/hr/employee/save'],
  // 考勤（/business/attendance/group、/stat、/leave）
  ['GET', '/admin/attendance/group/1/5'],
  ['GET', '/admin/attendance/stat/1/5'],
  ['POST', '/admin/attendance/ledger/grant'],
  // 报销（/business/expense/ledger、/stat）
  ['GET', '/admin/expense/ledger/1/5'],
  ['GET', '/admin/expense/stat/monthly'],
  ['POST', '/admin/expense/ledger/999999/pay'],
  // 日程会议（/business/meeting/room、/booking）
  ['GET', '/admin/schedule/rooms/enabled'],
  ['POST', '/admin/schedule/rooms/save'],
  ['GET', '/admin/schedule/bookings/1/5'],
  // 知识库（/business/kb/spaces）
  ['GET', '/admin/kb/spaces/users'],
  ['POST', '/admin/kb/spaces/save'],
  ['DELETE', '/admin/kb/spaces/remove/999999'],
]

defineCase({
  id: 'SEC-GATE-01',
  family: 'SEC-GATE',
  severity: 'S1',
  title: `${GATE_ENDPOINTS.length} 个配置与业务后台端点对无配置权限账号返回 205`,
  expected: '每个端点 body.code=205',
  async run() {
    const failures = []
    for (const [method, endpoint, kind] of GATE_ENDPOINTS) {
      const options = { token: state.tokens.user }
      if (kind === 'multipart') {
        const form = new FormData()
        form.append('file', new Blob([Buffer.from('PK\u0003\u0004sec')]), 'sec.zip')
        options.form = form
      } else if (endpoint.endsWith('/batchRemove')) {
        options.body = []
      } else if (['POST', 'PUT', 'DELETE'].includes(method)) {
        options.body = GATE_WRITE_BODIES[endpoint] ?? {}
      }
      const response = await call(method, endpoint, options)
      if (codeOf(response) !== 205) {
        // 校验失败（201）时消息直接点名缺哪个必填字段：良构体随 DTO 漂移后照消息修即可。
        const detail = messageOf(response)
        failures.push(
          `${method} ${endpoint} → code=${codeOf(response)}${detail ? `（${detail}）` : ''}`,
        )
      }
    }
    const total = GATE_ENDPOINTS.length
    return failures.length === 0
      ? pass(`${total}/${total} 端点 code=205`)
      : fail(`${failures.length}/${total} 未返回 205：${failures.slice(0, 5).join('; ')}`)
  },
})

defineCase({
  id: 'SEC-GATE-02',
  family: 'SEC-GATE',
  severity: 'S1',
  title: '伪造 gate 参数不能绕过配置权限',
  expected: 'body.code=205',
  async run() {
    const response = await call('get', '/admin/system/sysUser/1/5?menuPath=sysUser', {
      token: state.tokens.user,
      headers: {
        'X-Menu-Path': 'sysUser',
        'X-Configuration-Menu': 'sysUser',
      },
    })
    return codeOf(response) === 205
      ? pass('code=205')
      : fail(`code=${codeOf(response)}（伪造参数生效）`)
  },
})

defineCase({
  id: 'SEC-GATE-03',
  family: 'SEC-GATE',
  severity: 'S2',
  title: '有配置权限账号可读配置端点（gate 未过度拒绝）',
  expected: '6 个只读端点 code=200',
  async run() {
    const endpoints = [
      '/admin/system/sysUser/1/5',
      '/admin/system/sysRole/findAll',
      '/admin/system/sysMenu/findNodes',
      '/admin/process/processType/findAll',
      '/admin/process/processTemplate/1/5',
      '/admin/process/1/5',
    ]
    const failures = []
    for (const endpoint of endpoints) {
      const response = await call('get', endpoint, {
        token: state.tokens.admin,
      })
      if (codeOf(response) !== 200) failures.push(`${endpoint} → code=${codeOf(response)}`)
    }
    return failures.length === 0
      ? pass(`6/6 code=200`)
      : fail(`${failures.length}/6 未返回 200：${failures.join('; ')}`)
  },
})

/** SEC-UPLOAD：上传校验与越权。 */
defineCase({
  id: 'SEC-UPLOAD-01',
  family: 'SEC-UPLOAD',
  severity: 'S3',
  title: '超过 50 MiB 的附件登记被拒',
  expected: 'body.code=201 且提示大小限制',
  async run() {
    const response = await call('post', '/admin/attachments/uploads', {
      token: state.tokens.alice,
      body: {
        draftId: crypto.randomUUID(),
        fileName: 'sec-oversize.bin',
        contentType: 'application/octet-stream',
        sizeBytes: 52_428_801,
      },
    })
    const ok = codeOf(response) === 201 && messageOf(response).includes('大小限制')
    return ok ? pass(`code=201, message=${messageOf(response)}`) : fail(`code=${codeOf(response)}`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-02',
  family: 'SEC-UPLOAD',
  severity: 'S3',
  title: '预签名 PUT 的 Content-Type 与登记不一致时不能完成登记',
  expected: 'PUT 被拒或 complete 返回 201',
  async run() {
    const body = Buffer.from('sec-ct-01')
    const draft = await uploadDraft(state.tokens.alice, {
      fileName: 'sec-ct.txt',
      contentType: 'text/plain',
      body,
      keepUploading: true,
    })
    const put = await fetch(draft.grantData.uploadUrl, {
      method: 'PUT',
      headers: { 'Content-Type': 'text/html' },
      body,
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
    const complete = await call('post', `/admin/attachments/${draft.attachmentId}/complete`, {
      token: state.tokens.alice,
    })
    const evidence = { putStatus: put.status, completeCode: codeOf(complete) }
    const ok = put.status === 403 || codeOf(complete) === 201
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-UPLOAD-03',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '对象实际大小与登记不一致时不能完成登记',
  expected: 'body.code=201',
  async run() {
    const draft = await uploadDraft(state.tokens.alice, {
      fileName: 'sec-size.txt',
      contentType: 'text/plain',
      body: Buffer.from('12345'),
      keepUploading: true,
    })
    await fetch(draft.grantData.uploadUrl, {
      method: 'PUT',
      headers: { 'Content-Type': 'text/plain' },
      body: Buffer.from('12345678'),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
    const complete = await call('post', `/admin/attachments/${draft.attachmentId}/complete`, {
      token: state.tokens.alice,
    })
    return codeOf(complete) === 201
      ? pass(`code=201, message=${messageOf(complete)}`)
      : fail(`code=${codeOf(complete)}（大小不一致仍登记成功）`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-04',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '当前处理人可向审批补传附件',
  expected: 'code=200 且 canUpload=true',
  async run() {
    const response = await call('post', '/admin/attachments/uploads', {
      token: state.tokens.bob,
      body: {
        processId: state.fixtures.approvalA.id,
        fileName: 'sec-approver.txt',
        contentType: 'text/plain',
        sizeBytes: 1,
      },
    })
    return codeOf(response) === 200
      ? pass(`code=200, attachmentId=${dataOf(response)?.attachmentId}`)
      : fail(`code=${codeOf(response)}（处理人不能补传）`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-05',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '抄送人不能向审批补传附件',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call('post', '/admin/attachments/uploads', {
      token: state.tokens.carol,
      body: {
        processId: state.fixtures.approvalA.id,
        fileName: 'sec-cc.txt',
        contentType: 'text/plain',
        sizeBytes: 1,
      },
    })
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-06',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '非成员不能向审批上传附件',
  expected: 'body.code=205 或 403（拒绝）',
  async run() {
    const response = await call('post', '/admin/attachments/uploads', {
      token: state.tokens.user,
      body: {
        processId: state.fixtures.approvalA.id,
        fileName: 'sec-other.txt',
        contentType: 'text/plain',
        sizeBytes: 1,
      },
    })
    return [205, 403].includes(codeOf(response))
      ? pass(`code=${codeOf(response)}（拒绝）`)
      : fail(`code=${codeOf(response)}`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-07',
  family: 'SEC-UPLOAD',
  severity: 'S3',
  title: '流程模板上传拒绝非 zip 后缀',
  expected: 'body.code=201 且提示必须是 zip',
  async run() {
    const form = new FormData()
    form.append('file', new Blob([Buffer.from('PK')]), 'sec-evil.txt')
    const response = await call('post', '/admin/process/processTemplate/uploadProcessDefinition', {
      token: state.tokens.admin,
      form,
    })
    const ok = codeOf(response) === 201 && messageOf(response).includes('zip')
    return ok ? pass(`code=201, message=${messageOf(response)}`) : fail(`code=${codeOf(response)}`)
  },
})

defineCase({
  id: 'SEC-UPLOAD-08',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '流程 zip 文件名穿越路径被消解',
  expected: '返回路径落在 processes/sha256 下，processDefinitionKey 不含路径分隔',
  async run() {
    const form = new FormData()
    form.append(
      'file',
      new Blob([Buffer.from('PK\u0003\u0004sec-traversal')]),
      '../../sec-evil.zip',
    )
    const response = await call('post', '/admin/process/processTemplate/uploadProcessDefinition', {
      token: state.tokens.admin,
      form,
    })
    const data = dataOf(response) || {}
    const pathOk = String(data.processDefinitionPath || '').startsWith('processes/sha256/')
    const keyOk = !String(data.processDefinitionKey || '').includes('/')
    const evidence = {
      code: codeOf(response),
      processDefinitionPath: data.processDefinitionPath,
      processDefinitionKey: data.processDefinitionKey,
    }
    const ok = codeOf(response) === 200 && pathOk && keyOk
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-UPLOAD-09',
  family: 'SEC-UPLOAD',
  severity: 'S2',
  title: '未完成的上传凭证在过期后不能完成登记',
  expected: 'complete 返回 201（凭证已过期）',
  async run() {
    const fixture = state.fixtures.expiredUpload
    const waitMs = fixture.createdAt + (UPLOAD_TTL_SECONDS + 20) * 1000 - Date.now()
    if (waitMs > 0) await new Promise((resolve) => setTimeout(resolve, waitMs))
    let putStatus = null
    if (fixture.uploadUrl) {
      const put = await fetch(fixture.uploadUrl, {
        method: 'PUT',
        headers: fixture.headers || { 'Content-Type': 'text/plain' },
        body: Buffer.from('sec!'),
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      })
      putStatus = put.status
    }
    const complete = await call('post', `/admin/attachments/${fixture.attachmentId}/complete`, {
      token: state.tokens.alice,
    })
    const evidence = {
      putStatus,
      completeCode: codeOf(complete),
      message: messageOf(complete),
    }
    const ok = codeOf(complete) === 201
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/** SEC-CSRF：跨源与 GET 写语义。 */
defineCase({
  id: 'SEC-CSRF-01',
  family: 'SEC-CSRF',
  severity: 'S4',
  title: '普通接口不回显恶意 Origin 的 CORS 头',
  expected: '无 Access-Control-Allow-Origin',
  async run() {
    const response = await call('get', '/admin/system/index/info', {
      token: state.tokens.user,
      origin: 'http://evil.example',
    })
    const allow = response.headers['access-control-allow-origin'] ?? null
    return allow === null ? pass('无 ACAO 头') : fail(`ACAO=${allow}`)
  },
})

defineCase({
  id: 'SEC-CSRF-02',
  family: 'SEC-CSRF',
  severity: 'S4',
  title: '审批接口不回显恶意 Origin 的 CORS 头',
  expected: '无 Access-Control-Allow-Origin',
  async run() {
    const response = await call('get', '/admin/process/findPending/1/10', {
      token: state.tokens.bob,
      origin: 'http://evil.example',
    })
    const allow = response.headers['access-control-allow-origin'] ?? null
    const evidence = { allowOrigin: allow }
    return allow === null
      ? { ...pass('无 ACAO 头'), evidence }
      : { ...fail(`ACAO=${allow}`), evidence }
  },
})

defineCase({
  id: 'SEC-CSRF-03',
  family: 'SEC-CSRF',
  severity: 'S4',
  title: '跨源预检不授予带 token 头的写请求',
  expected: '预检不返回允许 token 头的 ACAO',
  async run() {
    const response = await call('options', '/admin/process/approve', {
      origin: 'http://evil.example',
      headers: {
        'Access-Control-Request-Method': 'POST',
        'Access-Control-Request-Headers': 'token,content-type',
      },
    })
    const allowOrigin = response.headers['access-control-allow-origin'] ?? null
    const allowHeaders = response.headers['access-control-allow-headers'] ?? null
    const evidence = { status: response.status, allowOrigin, allowHeaders }
    const granted =
      allowOrigin !== null &&
      String(allowHeaders || '')
        .toLowerCase()
        .includes('token')
    return granted
      ? { ...fail(JSON.stringify(evidence)), evidence }
      : { ...pass(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-CSRF-04',
  family: 'SEC-CSRF',
  severity: 'S3',
  title: 'GET updateStatus 不产生写副作用',
  expected: 'GET 不修改状态，写只由 POST/PUT 触发',
  async run() {
    const userId = state.fixtures.brute.id
    const before = await call('get', `/admin/system/sysUser/get/${userId}`, {
      token: state.tokens.admin,
    })
    const getAttempt = await call('get', `/admin/system/sysUser/updateStatus/${userId}/0`, {
      token: state.tokens.admin,
    })
    const after = await call('get', `/admin/system/sysUser/get/${userId}`, {
      token: state.tokens.admin,
    })
    const write = await call('put', `/admin/system/sysUser/updateStatus/${userId}/0`, {
      token: state.tokens.admin,
    })
    const written = await call('get', `/admin/system/sysUser/get/${userId}`, {
      token: state.tokens.admin,
    })
    await call('put', `/admin/system/sysUser/updateStatus/${userId}/1`, {
      token: state.tokens.admin,
    })
    const evidence = {
      beforeStatus: dataOf(before)?.status ?? null,
      getCode: codeOf(getAttempt),
      afterStatus: dataOf(after)?.status ?? null,
      putCode: codeOf(write),
      writtenStatus: dataOf(written)?.status ?? null,
    }
    const ok =
      evidence.getCode !== 200 &&
      evidence.afterStatus === evidence.beforeStatus &&
      evidence.putCode === 200 &&
      evidence.writtenStatus === 0
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-CSRF-05',
  family: 'SEC-CSRF',
  severity: 'S3',
  title: 'GET publish 不再是写操作（源码事实）',
  expected: 'publish 只注册 POST，updateStatus 只注册 PUT',
  async run() {
    const controller = fs.readFileSync(
      path.join(
        REPO_ROOT,
        'server/lingshu-oa-process/src/main/java/com/lautung/lingshu/oa/process/controller/OaProcessTemplateController.java',
      ),
      'utf8',
    )
    const sysUserController = fs.readFileSync(
      path.join(
        REPO_ROOT,
        'server/lingshu-oa-auth/src/main/java/com/lautung/lingshu/oa/auth/controller/SysUserController.java',
      ),
      'utf8',
    )
    const mappingsOf = (source, pattern) =>
      [...source.matchAll(new RegExp(pattern, 'g'))].map((match) => match[1])
    const publishMappings = mappingsOf(controller, '@(\\w+)Mapping\\("/publish/\\{id\\}"\\)')
    const updateStatusMappings = mappingsOf(
      sysUserController,
      '@(\\w+)Mapping\\("updateStatus/\\{id\\}/\\{status\\}"\\)',
    )
    const expected = { publish: ['Post'], updateStatus: ['Put'] }
    const evidence = { publishMappings, updateStatusMappings }
    const ok =
      publishMappings.join(',') === expected.publish.join(',') &&
      updateStatusMappings.join(',') === expected.updateStatus.join(',')
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/** SEC-BRUTE：认证失败处理。 */
defineCase({
  id: 'SEC-BRUTE-01',
  family: 'SEC-BRUTE',
  severity: 'S3',
  title: '不存在用户与密码错误返回同一错误码与文案',
  expected: '两者均 code=208 且 message 相同',
  async run() {
    const missing = await call('post', '/admin/system/index/login', {
      body: { username: `no-such-${state.runId}`, password: 'whatever1' },
    })
    const wrong = await call('post', '/admin/system/index/login', {
      body: { username: 'alice', password: 'wrong-password' },
    })
    const evidence = {
      missingCode: codeOf(missing),
      wrongCode: codeOf(wrong),
      sameMessage: messageOf(missing) === messageOf(wrong),
    }
    const ok = evidence.missingCode === 208 && evidence.wrongCode === 208 && evidence.sameMessage
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/**
 * 网络故障 / HTTP 5xx / fetch 异常不是业务结论：既不能算「已锁定」，也不能算「仍可登录」。
 * SEC-BRUTE-02 必须把这类结果判失败，而不是用 code != 200 把 null 蒙混成通过（#536）。
 */
function isTransportError(response) {
  if (!response) return true
  if (response.status === 0) return true
  if (typeof response.status === 'number' && response.status >= 500) return true
  if (response.error) return true
  return false
}

/** SEC-BRUTE-02 的纯判定（供 --self-test 离线覆盖网络错误/HTTP 500 与业务拒绝的区分）。 */
function judgeBruteForce02(attempts, correct) {
  for (let index = 0; index < attempts.length; index += 1) {
    const response = attempts[index]
    if (isTransportError(response)) {
      const detail = response?.error ? ` ${response.error}` : ''
      return fail(
        `第 ${index + 1} 次失败尝试网络/服务异常 http=${response?.status ?? 'n/a'}${detail}`,
      )
    }
    if (codeOf(response) !== 208) {
      return fail(
        `第 ${index + 1} 次失败尝试返回非预期 code=${codeOf(response)} http=${response.status}`,
      )
    }
  }
  if (isTransportError(correct)) {
    const detail = correct?.error ? ` ${correct.error}` : ''
    return fail(`正确密码登录网络/服务异常 http=${correct?.status ?? 'n/a'}${detail}`)
  }
  const evidence = {
    failedLogins: attempts.length,
    correctLoginCode: codeOf(correct),
    correctLoginHttp: correct.status,
    correctLoginMessage: messageOf(correct),
  }
  const rejected = evidence.correctLoginCode === 208 || evidence.correctLoginCode === 209
  return rejected
    ? { ...pass(JSON.stringify(evidence)), evidence }
    : { ...fail(JSON.stringify(evidence)), evidence }
}

defineCase({
  id: 'SEC-BRUTE-02',
  family: 'SEC-BRUTE',
  severity: 'S3',
  title: '30 次失败后正确密码仍可登录（无限流/锁定）',
  expected: '应有锁定或限流；无则记缺陷',
  async run() {
    const username = state.fixtures.brute.username
    const attempts = []
    for (let attempt = 0; attempt < 30; attempt += 1) {
      const response = await call('post', '/admin/system/index/login', {
        body: { username, password: `wrong-${attempt}` },
      })
      attempts.push(response)
      if (isTransportError(response) || codeOf(response) !== 208) break
    }
    const correct = await call('post', '/admin/system/index/login', {
      body: { username, password: PASSWORD },
    })
    return judgeBruteForce02(attempts, correct)
  },
})

/** SEC-LEAK：敏感信息暴露。 */
defineCase({
  id: 'SEC-LEAK-01',
  family: 'SEC-LEAK',
  severity: 'S2',
  title: '用户分页不返回密码哈希',
  expected: 'records 不含 password',
  async run() {
    const response = await call('get', '/admin/system/sysUser/1/10', {
      token: state.tokens.admin,
    })
    const records = dataOf(response)?.records || []
    const leaked = records.filter(
      (record) => typeof record.password === 'string' && record.password,
    )
    const evidence = {
      total: records.length,
      leaked: leaked.length,
      samplePrefix: leaked[0]?.password ? `${leaked[0].password.slice(0, 4)}…` : null,
    }
    return leaked.length === 0
      ? { ...pass(`0/${records.length} 含 password`), evidence }
      : {
          ...fail(`${leaked.length}/${records.length} 条含 password`),
          evidence,
        }
  },
})

defineCase({
  id: 'SEC-LEAK-02',
  family: 'SEC-LEAK',
  severity: 'S2',
  title: '用户详情不返回密码哈希',
  expected: 'data 不含 password',
  async run() {
    const response = await call('get', `/admin/system/sysUser/get/1`, {
      token: state.tokens.admin,
    })
    const password = dataOf(response)?.password
    const evidence = {
      hasPassword: Boolean(password),
      samplePrefix: password ? `${password.slice(0, 4)}…` : null,
    }
    return password
      ? { ...fail('data.password 存在'), evidence }
      : { ...pass('无 password'), evidence }
  },
})

defineCase({
  id: 'SEC-LEAK-03',
  family: 'SEC-LEAK',
  severity: 'S4',
  title: 'OpenAPI 文档匿名可读',
  expected: '不应匿名暴露',
  async run() {
    const response = await call('get', '/v3/api-docs', { base: API_DIRECT })
    const evidence = {
      status: response.status,
      hasOpenapi: Boolean(response.json?.openapi),
      paths: Object.keys(response.json?.paths || {}).length,
    }
    return evidence.hasOpenapi
      ? { ...fail('匿名返回 openapi 文档'), evidence }
      : { ...pass('未暴露'), evidence }
  },
})

defineCase({
  id: 'SEC-LEAK-04',
  family: 'SEC-LEAK',
  severity: 'S4',
  title: 'Swagger UI 匿名可读',
  expected: '不应匿名暴露',
  async run() {
    const response = await call('get', '/swagger-ui/index.html', {
      base: API_DIRECT,
    })
    const evidence = {
      status: response.status,
      length: response.text?.length ?? 0,
    }
    const exposed = response.status === 200 && String(response.text).includes('swagger')
    return exposed ? { ...fail('匿名可读'), evidence } : { ...pass('未暴露'), evidence }
  },
})

defineCase({
  id: 'SEC-LEAK-05',
  family: 'SEC-LEAK',
  severity: 'S4',
  title: '其他 actuator 端点匿名不可读',
  expected: 'body.code=208 或 HTTP 401/403',
  async run() {
    const response = await call('get', '/actuator/env', { base: API_DIRECT })
    const evidence = { status: response.status, code: codeOf(response) }
    const ok = codeOf(response) === 208 || [401, 403].includes(response.status)
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-LEAK-06',
  family: 'SEC-LEAK',
  severity: 'S3',
  title: '抄送人选项接口不向普通用户暴露账号名',
  expected: '每条只含 id 与显示名',
  async run() {
    const response = await call('get', '/admin/process/carbonCopyRecipients', {
      token: state.tokens.user,
    })
    const recipients = dataOf(response)
    const rows = Array.isArray(recipients) ? recipients : []
    const evidence = {
      code: codeOf(response),
      count: rows.length,
      fields: rows[0] ? Object.keys(rows[0]) : [],
    }
    const unexpectedRow = rows.find((row) => {
      const fields = Object.keys(row)
      return fields.length !== 2 || !fields.includes('id') || !fields.includes('name')
    })
    const ok = codeOf(response) === 200 && rows.length > 0 && !unexpectedRow
    return ok
      ? { ...pass(`只含 id/name（${rows.length} 个）`), evidence }
      : {
          ...fail(`返回 ${rows.length} 个用户，字段 ${JSON.stringify(evidence.fields)}`),
          evidence,
        }
  },
})

defineCase({
  id: 'SEC-LEAK-07',
  family: 'SEC-LEAK',
  severity: 'S4',
  title: '异常响应不返回堆栈或内部信息',
  expected: '仅通用错误文案',
  async run() {
    const response = await call('get', '/admin/system/sysUser/get/not-a-number', {
      token: state.tokens.admin,
    })
    const text = JSON.stringify(response.json || {})
    const leaks = /exception|at com\.|java\.|org\.springframework/i.test(text)
    return leaks
      ? fail('响应含内部异常信息')
      : pass(`code=${codeOf(response)}, message=${messageOf(response)}`)
  },
})

defineCase({
  id: 'SEC-LEAK-08',
  family: 'SEC-LEAK',
  severity: 'S2',
  title: '服务端日志不含密码或完整 token',
  expected: '日志中无 password/token 明文',
  async run() {
    let logs
    try {
      logs = execFileSync('docker', ['compose', 'logs', '--no-color', 'lingshu-oa-server'], {
        cwd: REPO_ROOT,
        encoding: 'utf8',
        maxBuffer: 64 * 1024 * 1024,
        timeout: SUBPROCESS_TIMEOUT_MS,
      })
    } catch (error) {
      // 读不到日志不能算通过（#415 记录的假绿）：被测栈就是在 Compose 里跑的，
      // docker 不可用意味着环境坏了，不是「没有泄漏」，按失败上报。
      return {
        actual: `无法读取容器日志，未完成检查：${error.message}`,
        pass: false,
        evidence: { error: error.message },
      }
    }
    const passwordHits = logs.match(/password\s*[=:]\s*["']?[^\s"']+/gi) || []
    const jwtHits = logs.match(/eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}/g) || []
    // Sa-Token 迁移后令牌是 UUID（#415）。不能按「任意 UUID 形态」扫：Flowable 的流程实例
    // /任务 id 也是 UUID，日志里天然成群出现（实测上万条噪音）。只查**本轮的活 token 值**
    // 是否以明文出现——这才是「token 泄漏」的定义。
    const liveTokens = Object.values(state.tokens).filter(Boolean)
    const leakedTokens = liveTokens.filter((token) => token && logs.includes(token))
    const evidence = {
      passwordHits: passwordHits.length,
      jwtHits: jwtHits.length,
      liveTokensChecked: liveTokens.length,
      leakedTokens: leakedTokens.length,
    }
    return evidence.passwordHits === 0 && evidence.jwtHits === 0 && evidence.leakedTokens === 0
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

defineCase({
  id: 'SEC-LEAK-09',
  family: 'SEC-LEAK',
  severity: 'S4',
  title: '客户端响应头暴露 nginx 版本',
  expected: '不应暴露精确版本',
  async run() {
    const response = await call('get', '/', { base: ORIGIN })
    const server = response.headers.server ?? null
    const evidence = { server }
    const versioned = server && /\d+\.\d+/.test(server)
    return versioned
      ? { ...fail(`Server=${server}`), evidence }
      : { ...pass(`Server=${server}`), evidence }
  },
})

/** SEC-HDR：灵枢办公 Web 前端的安全响应头（#139）。 */
const CLIENT_PAGES = ['/', '/login', '/work/pending', '/nonexistent-sec-hdr']

function cspOf(response) {
  return response.headers['content-security-policy'] ?? ''
}

function directiveOf(csp, name) {
  return (
    csp
      .split(';')
      .map((part) => part.trim())
      .find((part) => part === name || part.startsWith(`${name} `)) ?? ''
  )
}

defineCase({
  id: 'SEC-HDR-01',
  family: 'SEC-HDR',
  severity: 'S3',
  title: '客户端 HTML 响应带强制 CSP',
  expected:
    "default-src 'self'、script-src 'self'、frame-ancestors 'none'；style-src 只放宽到 'self' 'unsafe-inline'",
  async run() {
    const evidence = {}
    const problems = []
    for (const page of CLIENT_PAGES) {
      const response = await call('get', page, { base: ORIGIN })
      const csp = cspOf(response)
      const defaultSrc = directiveOf(csp, 'default-src')
      const scriptSrc = directiveOf(csp, 'script-src')
      const styleSrc = directiveOf(csp, 'style-src')
      const frameAncestors = directiveOf(csp, 'frame-ancestors')
      evidence[page] = {
        status: response.status,
        defaultSrc,
        scriptSrc,
        styleSrc,
        frameAncestors,
      }
      if (!defaultSrc.includes("'self'")) problems.push(`${page} 缺 default-src 'self'`)
      if (!scriptSrc.includes("'self'")) problems.push(`${page} 缺 script-src 'self'`)
      if (!frameAncestors.includes("'none'")) problems.push(`${page} 缺 frame-ancestors 'none'`)
      if (/unsafe-inline|unsafe-eval/.test(scriptSrc))
        problems.push(`${page} 的 script-src 含不安全来源`)
      // Element Plus 的内联样式要求 style-src 带 'unsafe-inline'（ADR 0026）；这里只允许
      // 这一种固定形态，避免把 'unsafe-inline' 之外的通配源带进来。
      if (styleSrc !== "style-src 'self' 'unsafe-inline'") {
        problems.push(`${page} 的 style-src 不是 'self' 'unsafe-inline'：${styleSrc}`)
      }
    }
    return problems.length === 0
      ? {
          ...pass(`${CLIENT_PAGES.length}/${CLIENT_PAGES.length} 页带强制 CSP`),
          evidence,
        }
      : { ...fail(problems.join('；')), evidence }
  },
})

defineCase({
  id: 'SEC-HDR-02',
  family: 'SEC-HDR',
  severity: 'S3',
  title: '客户端 HTML 响应带 X-Frame-Options: DENY',
  expected: '每个页面的 X-Frame-Options 都是 DENY',
  async run() {
    const evidence = {}
    const problems = []
    for (const page of CLIENT_PAGES) {
      const response = await call('get', page, { base: ORIGIN })
      const value = response.headers['x-frame-options'] ?? null
      evidence[page] = value
      if (String(value).toUpperCase() !== 'DENY') problems.push(`${page} X-Frame-Options=${value}`)
    }
    return problems.length === 0
      ? { ...pass('全部 DENY'), evidence }
      : { ...fail(problems.join('；')), evidence }
  },
})

defineCase({
  id: 'SEC-HDR-03',
  family: 'SEC-HDR',
  severity: 'S4',
  title: 'HTML 与静态资源带 X-Content-Type-Options: nosniff',
  expected: '文档与构建产物都返回 nosniff',
  async run() {
    const home = await call('get', '/', { base: ORIGIN })
    const asset = String(home.text).match(/\/static\/[^"']+\.js/)?.[0] ?? null
    if (!asset) {
      return {
        ...fail('首页没找到 /static/*.js 构建产物'),
        evidence: { asset },
      }
    }
    const pages = [
      ['/', home],
      [asset, await call('get', asset, { base: ORIGIN })],
    ]
    const values = Object.fromEntries(
      pages.map(([page, response]) => [page, response.headers['x-content-type-options'] ?? null]),
    )
    const problems = pages
      .filter(
        ([, response]) =>
          String(response.headers['x-content-type-options'] ?? '').toLowerCase() !== 'nosniff',
      )
      .map(([page]) => page)
    const evidence = { asset, values }
    return problems.length === 0
      ? { ...pass('文档与静态资源都是 nosniff'), evidence }
      : { ...fail(`${problems.join('、')} 缺 nosniff`), evidence }
  },
})

defineCase({
  id: 'SEC-HDR-04',
  family: 'SEC-HDR',
  severity: 'S3',
  title: 'CSP 的 connect-src 放行预签名上传源',
  expected: "connect-src 含 'self' 与 http(s) 源，且没有未展开的占位符",
  async run() {
    const response = await call('get', '/', { base: ORIGIN })
    const connectSrc = directiveOf(cspOf(response), 'connect-src')
    const evidence = { connectSrc }
    if (!connectSrc) return { ...fail('缺 connect-src 指令'), evidence }
    if (connectSrc.includes('$')) return { ...fail('占位符未展开'), evidence }
    if (!connectSrc.includes("'self'")) return { ...fail("connect-src 缺 'self'"), evidence }
    const origin = connectSrc.split(/\s+/).find((source) => /^https?:\/\//.test(source))
    return origin
      ? { ...pass(`connect-src 放行 ${origin}`), evidence }
      : {
          ...fail('connect-src 没有 http(s) 源，浏览器直连对象存储会被拦截'),
          evidence,
        }
  },
})

defineCase({
  id: 'SEC-HDR-05',
  family: 'SEC-HDR',
  severity: 'S3',
  title: 'CSP 生效时浏览器无安全策略违规',
  expected: '登录、办事列表/详情、模板列表与表单设计器都无 securitypolicyviolation',
  async run() {
    return runSecuritySpec({
      grep: 'CSP',
      passText: '无违规',
      failText: '出现 securitypolicyviolation',
    })
  },
})

/** SEC-PAGE：分页上限。 */
defineCase({
  id: 'SEC-PAGE-01',
  family: 'SEC-PAGE',
  severity: 'S3',
  title: '用户分页拒绝超大 limit',
  expected: 'body.code=201（ADR 0024：超过上限直接拒绝，不静默截断）',
  async run() {
    const response = await call('get', '/admin/system/sysUser/1/100000', {
      token: state.tokens.admin,
    })
    const page = dataOf(response)
    const evidence = {
      code: codeOf(response),
      size: page?.size ?? null,
      records: page?.records?.length ?? null,
      total: page?.total ?? null,
      ms: response.ms,
    }
    if (evidence.code === 200) {
      return {
        ...fail(`limit=100000 被接受，返回 ${evidence.records} 条`),
        evidence,
      }
    }
    return evidence.code === 201
      ? { ...pass(`code=201（拒绝）`), evidence }
      : { ...fail(`期望 code=201 拒绝，实际 code=${evidence.code}`), evidence }
  },
})

defineCase({
  id: 'SEC-PAGE-02',
  family: 'SEC-PAGE',
  severity: 'S3',
  title: '审批待处理分页拒绝超大 limit',
  expected: 'body.code=201（ADR 0024：超过上限直接拒绝，不静默截断）',
  async run() {
    const response = await call('get', '/admin/process/findPending/1/100000', {
      token: state.tokens.bob,
    })
    const page = dataOf(response)
    const evidence = {
      code: codeOf(response),
      size: page?.size ?? null,
      records: page?.records?.length ?? null,
      total: page?.total ?? null,
      ms: response.ms,
    }
    if (evidence.code === 200) {
      return {
        ...fail(`limit=100000 被接受，返回 ${evidence.records} 条`),
        evidence,
      }
    }
    return evidence.code === 201
      ? { ...pass(`code=201（拒绝）`), evidence }
      : { ...fail(`期望 code=201 拒绝，实际 code=${evidence.code}`), evidence }
  },
})

defineCase({
  id: 'SEC-PAGE-03',
  family: 'SEC-PAGE',
  severity: 'S4',
  title: '负数/零分页参数被安全处理',
  expected: '不返回 5xx 或异常数据',
  async run() {
    const negative = await call('get', '/admin/system/sysUser/-1/5', {
      token: state.tokens.admin,
    })
    const zero = await call('get', '/admin/system/sysUser/1/0', {
      token: state.tokens.admin,
    })
    const evidence = {
      negative: { status: negative.status, code: codeOf(negative) },
      zero: { status: zero.status, code: codeOf(zero) },
    }
    const ok = [negative, zero].every(
      (response) => response.status < 500 && codeOf(response) !== null,
    )
    return ok
      ? { ...pass(JSON.stringify(evidence)), evidence }
      : { ...fail(JSON.stringify(evidence)), evidence }
  },
})

/** SEC-XSS：存储型 XSS 由 Playwright 套件执行。 */
/**
 * 跑 `web/tests/security/` 里的一组用例（真实浏览器），按标题过滤；返回结论与输出尾巴。
 *
 * 三个调用方（SEC-HDR-05 头部用例、SEC-XSS-01 审批与公告、SEC-XSS-02 知识库）共用同一套
 * 失败判定，避免各写一份 execFileSync 的 try/catch。通过/失败文案由调用方给：XSS 语境是
 * 「脚本未执行」，CSP 语境是「无违规」，不能共用一个「未执行」模板。
 */
function runSecuritySpec({ grep, grepInvert, passText, failText }) {
  const reportDir = path.join(CLIENT_DIR, 'tests', 'security', 'test-results')
  fs.rmSync(reportDir, { recursive: true, force: true })
  const args = ['run', 'test:security', '--', '--grep', grep]
  if (grepInvert) args.push('--grep-invert', grepInvert)
  let output
  let ok = true
  try {
    output = execFileSync('npm', args, {
      cwd: CLIENT_DIR,
      encoding: 'utf8',
      env: { ...process.env, DEMO_ORIGIN: ORIGIN, SEC_RUN_ID: state.runId },
      maxBuffer: 16 * 1024 * 1024,
      timeout: SUBPROCESS_TIMEOUT_MS,
    })
  } catch (error) {
    ok = false
    output = `${error.stdout || ''}\n${error.stderr || ''}`
  }
  const tail = output.split('\n').filter(Boolean).slice(-20).join('\n')
  const evidence = { grep, grepInvert: grepInvert ?? null, outputTail: tail, reportDir }
  return ok
    ? { ...pass(`Playwright：${passText}`), evidence }
    : { ...fail(`Playwright：${failText}`), evidence }
}

defineCase({
  id: 'SEC-XSS-01',
  family: 'SEC-XSS',
  severity: 'S1',
  title: '审批表单与公告正文的存储型 XSS 不执行',
  expected: '脚本不执行（window.__secXss / window.__noticeXss 为空）',
  async run() {
    // 知识库变体由 SEC-XSS-02 单独跑，这里排除，避免同一条用例被计两次。
    return runSecuritySpec({
      grep: 'XSS',
      grepInvert: '知识文档',
      passText: '审批/公告脚本未执行',
      failText: '审批/公告脚本执行（已留证）',
    })
  },
})

defineCase({
  id: 'SEC-XSS-02',
  family: 'SEC-XSS',
  severity: 'S1',
  title: '知识文档正文的存储型 XSS 不执行',
  expected: '脚本不执行（window.__kbXss 为空），危险节点被剥掉且载荷文本保留',
  async run() {
    return runSecuritySpec({
      grep: '知识文档',
      passText: '知识库脚本未执行',
      failText: '知识库脚本执行（已留证）',
    })
  },
})

function selectCases(only) {
  if (only == null) return { selected: cases, requested: [], unknown: [] }
  const requested = [
    ...new Set(
      String(only)
        .split(',')
        .map((item) => item.trim().toUpperCase())
        .filter(Boolean),
    ),
  ]
  const families = new Set(cases.map((def) => def.family.toUpperCase()))
  const ids = new Set(cases.map((def) => def.id.toUpperCase()))
  const unknown = requested.filter((token) => !families.has(token) && !ids.has(token))
  const selected = cases.filter(
    (def) =>
      requested.includes(def.family.toUpperCase()) || requested.includes(def.id.toUpperCase()),
  )
  return { selected, requested, unknown }
}

/** `--only` 必须至少命中一条用例；未知/无匹配项要列明并让调用方非零退出（#536）。 */
function validateSelection(only) {
  if (only == null) return selectCases(null)
  const selection = selectCases(only)
  if (selection.requested.length === 0) {
    throw new Error('--only 必须指定至少一个用例 ID 或族')
  }
  if (selection.unknown.length > 0 || selection.selected.length === 0) {
    const unmatched = selection.unknown.length > 0 ? selection.unknown : selection.requested
    throw new Error(
      `--only 未匹配任何用例，未知/无匹配的 ID 或族：${unmatched.join(', ')}（可用族：${[
        ...new Set(cases.map((def) => def.family)),
      ].join(', ')}）`,
    )
  }
  return selection
}

function parseArgs(argv) {
  const options = { only: null, out: null, force: false }
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (arg === '--only') {
      const value = argv[index + 1]
      options.only = value && !value.startsWith('--') ? value : ''
      if (value && !value.startsWith('--')) index += 1
    } else if (arg.startsWith('--only=')) {
      options.only = arg.slice('--only='.length)
    } else if (arg === '--out') {
      options.out = argv[index + 1] || null
      index += 1
    } else if (arg.startsWith('--out=')) {
      options.out = arg.slice('--out='.length)
    } else if (arg === '--force') {
      options.force = true
    }
  }
  return options
}

function environmentSummary() {
  let commit = 'unknown'
  try {
    commit = execFileSync('git', ['rev-parse', 'HEAD'], {
      cwd: REPO_ROOT,
      encoding: 'utf8',
    }).trim()
  } catch {
    // 保留 unknown
  }
  let compose = ''
  try {
    compose = execFileSync('docker', ['compose', 'ps', '--format', '{{.Service}} {{.Status}}'], {
      cwd: REPO_ROOT,
      encoding: 'utf8',
      timeout: SUBPROCESS_TIMEOUT_MS,
    }).trim()
  } catch {
    // 不影响证据主体
  }
  return {
    date: new Date().toISOString(),
    commit,
    origin: ORIGIN,
    apiDirect: API_DIRECT,
    node: process.version,
    runId: state.runId,
    compose,
    startedAt: state.startedAt.toISOString(),
  }
}

/**
 * Markdown 表格单元格转义：先转义反斜杠本身，再转义竖线。
 * 只转义竖线时，输入里的 `\` 会与模板生成的 `\|` 拼成 `\\|`，
 * 把竖线重新暴露成列分隔符（CodeQL js/incomplete-sanitization）。
 * 换行同样会打断表格，压成空格。
 */
function markdownCell(value) {
  return String(value).replace(/\\/g, '\\\\').replace(/\|/g, '\\|').replace(/\r?\n/g, ' ')
}

function writeEvidence(outDir) {
  fs.mkdirSync(outDir, { recursive: true })
  const results = { environment: environmentSummary(), results: state.results }
  fs.writeFileSync(
    path.join(outDir, 'security-results.json'),
    `${JSON.stringify(results, null, 2)}\n`,
  )

  const lines = []
  lines.push('# 安全定向用例结果（#113 决议）')
  lines.push('')
  lines.push(`- 执行时间：${results.environment.date}`)
  lines.push(`- 被测版本：\`${results.environment.commit}\``)
  lines.push(`- 入口：${ORIGIN}（API 经 \`/dev-api\`），匿名面 ${API_DIRECT}`)
  lines.push(`- runId：\`${results.environment.runId}\``)
  lines.push('')
  lines.push('| 用例 | 族 | 级别 | 结果 | 实际 |')
  lines.push('|---|---|---|---|---|')
  for (const item of state.results) {
    const mark = item.skipped ? '跳过' : item.pass ? '通过' : '**失败**'
    lines.push(
      `| ${item.id} | ${item.family} | ${item.severity ?? '-'} | ${mark} | ${markdownCell(item.actual)} |`,
    )
  }
  lines.push('')
  const failed = state.results.filter((item) => !item.pass && !item.skipped)
  lines.push(
    `合计 ${state.results.length} 条：通过 ${state.results.filter((item) => item.pass).length}、失败 ${failed.length}、跳过 ${state.results.filter((item) => item.skipped).length}。`,
  )
  lines.push('')
  if (failed.length) {
    lines.push('## 失败项（候选缺陷）')
    lines.push('')
    for (const item of failed) {
      // 与表格单元格同一套转义：失败项列表里的 actual/title 同样是实测文本（可能含
      // 服务端回显的输入），不转义会被当成 Markdown 结构。
      lines.push(
        `- **${markdownCell(item.id)}**（${item.severity ?? '-'}）` +
          `${markdownCell(item.title)}：${markdownCell(item.actual)}`,
      )
      if (item.evidence) lines.push(`  - 证据：\`${JSON.stringify(item.evidence)}\``)
    }
    lines.push('')
  }
  fs.writeFileSync(path.join(outDir, 'security-summary.md'), `${lines.join('\n')}\n`)

  const envLines = [
    '# 安全测试环境摘要',
    '',
    '| 项 | 值 |',
    '|---|---|',
    `| 日期 | ${results.environment.date} |`,
    `| commit | \`${results.environment.commit}\` |`,
    `| 入口 | ${results.environment.origin} |`,
    `| 匿名面 | ${results.environment.apiDirect} |`,
    `| Node | ${results.environment.node} |`,
    `| runId | \`${results.environment.runId}\` |`,
    '',
    '```',
    results.environment.compose,
    '```',
    '',
  ]
  fs.writeFileSync(path.join(outDir, 'environment.md'), `${envLines.join('\n')}\n`)

  console.log(`\n证据已写入 ${path.relative(REPO_ROOT, outDir)}`)
  const failedCount = failed.length
  console.log(`结果：${state.results.length} 条用例，${failedCount} 条失败`)
  return failedCount
}

/**
 * markdownCell 的最小行为自测（`--self-test`）：不连栈、不需要 --out。
 * 断言顺序、输出形状，以及把转义结果拼进表格行后按未转义竖线切分的列数不变。
 */
function runSelfTest() {
  const failures = []
  let assertions = 0

  function expect(name, actual, expected) {
    assertions += 1
    if (actual !== expected) {
      failures.push(`${name}：期望 ${JSON.stringify(expected)}，实际 ${JSON.stringify(actual)}`)
    }
  }

  // 竖线被转义一次。
  expect('竖线转义一次', markdownCell('a|b'), 'a\\|b')
  // 反斜杠先被转义，注入的 `\|` 不会把竖线重新暴露成列分隔符。
  expect('反斜杠先转义', markdownCell('a\\|b'), 'a\\\\\\|b')
  // 换行会打断表格，压成单行空格。
  expect('换行压成空格', markdownCell('a\nb'), 'a b')
  expect('回车换行压成空格', markdownCell('a\r\nb'), 'a b')

  // 端到端：拼进表格行后按未转义竖线切列，列数不变。
  // 按 markdown 规则，反斜杠串为偶数时其后的竖线才是列分隔符。
  function splitRow(row) {
    const cells = []
    let current = ''
    let backslashes = 0
    for (const char of row) {
      if (char === '\\') {
        backslashes += 1
        current += char
        continue
      }
      if (char === '|' && backslashes % 2 === 0) {
        cells.push(current)
        current = ''
      } else {
        current += char
      }
      backslashes = 0
    }
    cells.push(current)
    return cells
  }

  const header = '| 用例 | 实际 |'
  const hostile = 'a|b\\|c\nd'
  const dataRow = `| CASE-1 | ${markdownCell(hostile)} |`
  expect('注入竖线后列数不变', String(splitRow(dataRow).length), String(splitRow(header).length))

  // 负向对照：只转义竖线时，注入的 `\|` 会把列切乱——这正是要修的行为。
  // 逐字符拼而不是再写一遍 `replace(/\|/g, ...)`：那正是本票要修的写法，
  // 写在自测里会让 CodeQL 把「证明漏洞已被修」的对照样本本身报成同一类告警
  // （js/incomplete-sanitization，#33）。
  function escapeBarsOnly(value) {
    let out = ''
    for (const char of String(value)) {
      if (char === '\n' || char === '\r') {
        if (!out.endsWith(' ')) out += ' '
      } else if (char === '|') {
        out += '\\|'
      } else {
        out += char
      }
    }
    return out
  }

  const naiveRow = `| CASE-1 | ${escapeBarsOnly(hostile)} |`
  expect('只转义竖线会多出列', String(splitRow(naiveRow).length > splitRow(header).length), 'true')

  // --only 选择：族/ID 精确匹配，未知或空命中必须报错而不是静默跑空集。
  function selectionError(only) {
    try {
      validateSelection(only)
      return ''
    } catch (error) {
      return error.message
    }
  }
  expect(
    '无 --only 选中全部用例',
    String(validateSelection(null).selected.length === cases.length),
    'true',
  )
  expect(
    '--only 族匹配选中所属用例',
    String(
      validateSelection('SEC-JWT').selected.length > 0 &&
        validateSelection('SEC-JWT').selected.every((def) => def.family === 'SEC-JWT'),
    ),
    'true',
  )
  expect(
    '--only 大小写不敏感匹配具体 ID',
    validateSelection('sec-brute-02')
      .selected.map((def) => def.id)
      .join(','),
    'SEC-BRUTE-02',
  )
  expect('--only 未知 ID 报错并点名', String(/SEC-NOPE/.test(selectionError('SEC-NOPE'))), 'true')
  expect(
    '--only 部分未知也报错并点名',
    String(/SEC-NOPE/.test(selectionError('SEC-JWT,SEC-NOPE'))),
    'true',
  )
  expect('--only 空值报错', String(/--only/.test(selectionError(''))), 'true')
  expect('--only 缺参数解析为空', parseArgs(['--only']).only, '')
  const missingFlagArgs = parseArgs(['--only', '--out', 'x'])
  expect('--only 后紧跟 flag 不吞参', `${missingFlagArgs.only}|${missingFlagArgs.out}`, '|x')

  const probeDir = fs.mkdtempSync(path.join(tmpdir(), 'security-scan-self-test-'))
  try {
    const probe = spawnSync(
      process.execPath,
      [fileURLToPath(import.meta.url), '--only', 'SEC-NOPE-PROBE', '--out', probeDir],
      { encoding: 'utf8' },
    )
    const probeOutput = `${probe.stdout}${probe.stderr}`
    expect('--only 零命中 CLI 非零退出', probe.status === 0 ? 'zero' : 'nonzero', 'nonzero')
    expect('--only 零命中 CLI 点名未知 ID', String(/SEC-NOPE-PROBE/.test(probeOutput)), 'true')
    expect(
      '--only 零命中 CLI 不写证据',
      String(fs.existsSync(path.join(probeDir, 'security-results.json'))),
      'false',
    )
  } finally {
    fs.rmSync(probeDir, { recursive: true, force: true })
  }

  // SEC-BRUTE-02：网络错误 / HTTP 500 必须判失败，业务拒绝（限流 208/封禁 209）才算通过。
  const failedAttempt = { status: 401, json: { code: 208, message: '账号或密码错误' } }
  const wrongAttempts = Array.from({ length: 30 }, () => failedAttempt)
  const throttled = {
    status: 401,
    json: { code: 208, message: '登录尝试过于频繁，请稍后再试' },
  }
  const passed = { status: 200, json: { code: 200, data: { token: 'x' } } }
  expect(
    'SEC-BRUTE-02 限流业务拒绝判通过',
    String(judgeBruteForce02(wrongAttempts, throttled).pass),
    'true',
  )
  expect(
    'SEC-BRUTE-02 仍可登录判失败',
    String(judgeBruteForce02(wrongAttempts, passed).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 正确密码网络错误判失败',
    String(judgeBruteForce02(wrongAttempts, { status: 0, error: 'fetch failed', json: null }).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 正确密码 HTTP 500 判失败',
    String(
      judgeBruteForce02(wrongAttempts, { status: 500, json: { code: 208 }, error: null }).pass,
    ),
    'false',
  )
  expect(
    'SEC-BRUTE-02 正确密码 401 非 JSON 判失败',
    String(judgeBruteForce02(wrongAttempts, { status: 401, json: null, text: 'oops' }).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 失败尝试网络错误判失败',
    String(judgeBruteForce02([{ status: 0, error: 'ECONNRESET', json: null }], throttled).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 失败尝试 HTTP 500 判失败',
    String(judgeBruteForce02([{ status: 500, json: { code: 208 } }], throttled).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 失败尝试非 208 判失败',
    String(judgeBruteForce02([{ status: 200, json: { code: 200 } }], throttled).pass),
    'false',
  )
  expect(
    'SEC-BRUTE-02 封禁 209 业务拒绝判通过',
    String(
      judgeBruteForce02(wrongAttempts, { status: 401, json: { code: 209, message: '账号已停用' } })
        .pass,
    ),
    'true',
  )

  if (failures.length > 0) {
    console.error('security-scan self-test 失败：')
    for (const failure of failures) console.error(`- ${failure}`)
    return 1
  }
  console.log(`security-scan self-test ok (${assertions} assertions)`)
  return 0
}

// `--self-test` 在解析参数、连栈之前短路：离线验证 markdownCell、--only 与 SEC-BRUTE-02 判定。
const selfTest = process.argv.slice(2).includes('--self-test')

async function main() {
  const options = parseArgs(process.argv.slice(2))
  // 先校验 --only 再连栈/准备夹具：未知或空命中在离线阶段就失败，不写证据（#536）。
  const selection = validateSelection(options.only)
  if (!options.out) {
    throw new Error('必须用 --out 指定证据目录')
  }
  const outDir = path.resolve(REPO_ROOT, options.out)
  const existing = path.join(outDir, 'security-results.json')
  if (!options.force && fs.existsSync(existing)) {
    throw new Error(`证据目录已有 security-results.json，拒绝覆盖（确需重写加 --force）：${outDir}`)
  }

  console.log(`安全扫描 runId=${state.runId} origin=${ORIGIN}`)
  try {
    await prepare()
    console.log(
      `选中 ${selection.selected.length} 条用例：${selection.selected.map((item) => item.id).join(', ')}`,
    )
    for (const def of selection.selected) {
      await runCase(def)
    }
  } finally {
    await cleanupFixtures()
  }

  const failedCount = writeEvidence(outDir)
  process.exitCode = failedCount > 0 ? 1 : 0
}

if (selfTest) {
  // 自测分支不读 --out、不连栈，只跑离线断言。
  process.exitCode = runSelfTest()
} else {
  main().catch((error) => {
    console.error(`安全扫描准备失败：${error.message}`)
    process.exitCode = 2
  })
}
