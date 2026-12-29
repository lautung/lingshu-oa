import { test, expect, type APIRequestContext } from '@playwright/test'

import { businessMonth, businessToday } from '../helpers/business-date'
import { randomToken } from '../e2e-stack/helpers/stack'
import {
  ADMIN,
  ALICE,
  Api,
  BOB,
  PLAIN_USER,
  assignMenus,
  assignRoles,
  createRole,
  createUser,
  deleteRole,
  deleteUser,
  expectCodeAndMessage,
  flattenMenus,
  unique,
  type MenuRecord,
  type PageResult,
  type ProcessRecord,
  type UploadGrant,
  type UserRecord,
} from './helpers/api'
import { runCleanup } from '../helpers/cleanup'

/**
 * K 报销（#387，ADR 0072）：W4 演示种子 + 报销全部新端点的接口契约。
 *
 * 覆盖：办事面「我的报销单」CRUD 与服务端重算/校验/草稿删；发票业务附件（`expense.invoice`）
 * 直传、清单、下载凭证与引用删；提交发起 + 幂等重放 + 附件快照复制到审批；三态回调
 * （通过/拒绝/撤回）与重提隔离；后台台账（永不出现草稿）、付款登记/撤销、月度统计；
 * 五档 `DataScope`（含空集零行）、`finance` 角色权限与 201/205 契约。
 *
 * 造数：演示种子给出「演示报销审批」模板（未发布 → 启动时由 DemoApprovalPublisher 发布）、
 * `expense.claim` 业务键映射、三条演示报销单（alice 已通过待付款 420 / alice 审批中 88 /
 * bob 已付款 120）与 `finance` 角色。审批链：alice 在演示部门，负责人是 bob。
 * 本套件自造的报销单全部带 runId 标记，两轮连跑不互相污染。
 */

interface ClaimRecord {
  id: number
  applicantId?: number
  deptId?: number
  reason?: string | null
  totalAmount: number
  invoiceTotal?: number
  status: number
  submitTime?: string | null
  finishTime?: string | null
  payStatus: number
  paidTime?: string | null
  paidBy?: number | null
  items?: ItemRecord[]
  invoices?: InvoiceRecord[]
  latestApproval?: ApprovalSummaryRecord | null
  approvalHistory?: ApprovalSummaryRecord[]
}

interface ItemRecord {
  id: number
  expenseDate: string
  expenseType: string
  expenseTypeLabel: string
  amount: number
  description?: string | null
  invoiceId?: number | null
}

interface InvoiceRecord {
  id: number
  invoiceNo?: string | null
  invoiceCode?: string | null
  amount?: number | null
  invoiceDate?: string | null
  remark?: string | null
  attachments?: AttachmentRecord[]
}

interface AttachmentRecord {
  id: number
  fileName: string
  contentType?: string
  sizeBytes: number
}

interface ApprovalSummaryRecord {
  processId: number
  status: number
  currentApprover?: string | null
  description?: string
}

interface LedgerRecord {
  id: number
  applicantId: number
  applicantName?: string
  deptId: number
  deptName?: string
  reason?: string | null
  totalAmount: number
  status: number
  payStatus: number
  submitTime?: string | null
}

interface StatSummaryRecord {
  monthApprovedAmount: number
  yearApprovedAmount: number
  unpaidApprovedAmount: number
}

interface StatRowRecord {
  expenseMonth: string
  expenseType: string
  expenseTypeLabel: string
  amount: number
  itemCount: number
}

const DRAFT = 0
const SUBMITTED = 1
const APPROVED = 2
const REJECTED = -1
const WITHDRAWN = -2

let api: Api
let context: APIRequestContext
let demoDeptId: number
let aliceId: number

function newKey(tag: string): string {
  return `${tag}-${Date.now()}-${randomToken(6)}`
}

/** 一条明细 + 单头的最小合法载荷（金额由服务端重算）。 */
function claimBody(options: {
  reason: string
  amount?: number
  expenseType?: string
  invoices?: Record<string, unknown>[]
  invoiceRef?: number
}): Record<string, unknown> {
  const item: Record<string, unknown> = {
    expenseDate: businessToday(),
    expenseType: options.expenseType ?? '1',
    amount: options.amount ?? 100,
    description: '接口套件明细',
  }
  if (options.invoiceRef !== undefined) item.invoiceRef = options.invoiceRef
  return { reason: options.reason, items: [item], invoices: options.invoices ?? [] }
}

async function createDraft(user: string, body: Record<string, unknown>): Promise<ClaimRecord> {
  return api.call<ClaimRecord>(user, 'post', '/admin/expense/my/save', body)
}

async function claimDetail(user: string, id: number): Promise<ClaimRecord> {
  return api.call<ClaimRecord>(user, 'get', `/admin/expense/my/${id}`)
}

/** 附件直传（业务键 expense.invoice）：登记 → PUT 对象 → 确认。 */
async function uploadInvoiceFile(
  user: string,
  invoiceId: number,
  fileName: string,
  body = 'expense-invoice-bytes',
): Promise<AttachmentRecord> {
  const grant = await api.call<UploadGrant>(user, 'post', '/admin/attachments/uploads', {
    businessType: 'expense.invoice',
    businessId: invoiceId,
    fileName,
    contentType: 'text/plain',
    sizeBytes: Buffer.byteLength(body),
  })
  await api.putObject(grant.uploadUrl, grant.headers, Buffer.from(body))
  return api.call<AttachmentRecord>(
    user,
    'post',
    `/admin/attachments/${grant.attachmentId}/complete`,
  )
}

async function pendingRow(processId: number): Promise<ProcessRecord | undefined> {
  for (let page = 1; page <= 20; page += 1) {
    const result = await api.call<PageResult<ProcessRecord>>(
      BOB,
      'get',
      `/admin/process/findPending/${page}/100`,
    )
    const found = result.records.find((record) => record.id === processId)
    if (found) return found
    if (page * 100 >= result.total) break
  }
  return undefined
}

async function decideAsBob(processId: number, status: 1 | -1): Promise<void> {
  const pending = await pendingRow(processId)
  if (!pending?.taskId) throw new Error(`bob 的待处理里找不到审批 ${processId}`)
  await api.call(BOB, 'post', '/admin/process/approve', {
    processId,
    taskId: pending.taskId,
    status,
    description: status === 1 ? '接口套件通过' : '接口套件拒绝',
  })
}

async function userIdOf(username: string): Promise<number> {
  const page = await api.call<PageResult<UserRecord>>(
    ADMIN,
    'get',
    `/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
  )
  const found = page.records.find((record) => record.username === username)
  if (!found) throw new Error(`找不到用户 ${username}`)
  return found.id
}

/**
 * 把 alice 放回演示部门：e2e 的部门负责人用例会把 alice 划到临时部门且不恢复，
 * 接口套件后跑时仍要保证「alice 提交 → 部门负责人 bob」这条链成立。
 */
async function ensureAliceInDemoDepartment(): Promise<void> {
  await api.call(ADMIN, 'put', '/admin/system/sysUser/update', {
    id: aliceId,
    deptId: demoDeptId,
  })
}

test.beforeAll(async ({ playwright }) => {
  context = await playwright.request.newContext()
  api = new Api(context)
  aliceId = await userIdOf(ALICE)

  const tree = await api.call<{ id: number; name: string; children?: unknown[] }[]>(
    ADMIN,
    'get',
    '/admin/system/sysDept/findTree',
  )
  const found: { id: number }[] = []
  const walk = (nodes: { id: number; name: string; children?: unknown[] }[]): void => {
    for (const node of nodes) {
      if (node.name === '演示部门') found.push(node)
      if (Array.isArray(node.children)) walk(node.children as typeof nodes)
    }
  }
  walk(tree)
  if (found.length === 0) throw new Error('演示种子缺少演示部门')
  demoDeptId = found[0].id
  await ensureAliceInDemoDepartment()
})

test.afterAll(async () => {
  await context.dispose()
})

test.describe.serial('K 报销', () => {
  test('K1 认证与容器语义：401 / 404 / 405 / 无授予 205', async () => {
    const anonymous = await api.anonymous('get', '/admin/expense/my/1/10')
    expect(anonymous.status).toBe(401)
    expect(anonymous.body.code).toBe(208)

    const anonymousSave = await api.anonymous('post', '/admin/expense/my/save', {})
    expect(anonymousSave.status).toBe(401)
    expect(anonymousSave.body.code).toBe(208)

    const missing = await api.envelope(ADMIN, 'get', '/admin/expense/no-such-endpoint')
    expect(missing.status, '未知路径是容器级 404').toBe(404)
    expect(missing.body.code).toBe(201)
    expect(missing.body.message).toContain('不存在')

    const wrongMethod = await api.envelope(ADMIN, 'get', '/admin/expense/my/save')
    expect(wrongMethod.status, 'POST-only 端点上的 GET 是容器级 405').toBe(405)

    // 办事面登录即有：普通账号可读自己的报销单列表。
    expect(await api.code(PLAIN_USER, 'get', '/admin/expense/my/1/5')).toBe(200)

    // 后台台账/统计要页面授予。
    expect(await api.code(PLAIN_USER, 'get', '/admin/expense/ledger/1/5')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', '/admin/expense/stat/summary')).toBe(205)
    expect(await api.code(ALICE, 'get', '/admin/expense/ledger/1/5')).toBe(205)
    expect(await api.code(ALICE, 'get', '/admin/expense/ledger/get/1')).toBe(205)
  })

  test('K2 演示种子：三条单据、模板映射与 finance 角色开箱可用', async () => {
    const demo = await api.call<PageResult<ClaimRecord>>(ALICE, 'get', '/admin/expense/my/1/50')
    const reasons = demo.records.map((record) => record.reason ?? '')
    expect(reasons.some((reason) => reason.includes('演示：差旅费报销'))).toBe(true)
    expect(reasons.some((reason) => reason.includes('演示：办公用品报销'))).toBe(true)
    const approvedDemo = demo.records.find((record) => (record.reason ?? '').includes('差旅费报销'))
    expect(approvedDemo?.status, '演示单「差旅费」已通过待付款').toBe(APPROVED)
    expect(approvedDemo?.payStatus).toBe(0)
    expect(Number(approvedDemo?.totalAmount)).toBe(420)

    const bobClaims = await api.call<PageResult<ClaimRecord>>(BOB, 'get', '/admin/expense/my/1/50')
    const bobPaid = bobClaims.records.find((record) => (record.reason ?? '').includes('通讯费报销'))
    expect(bobPaid?.status).toBe(APPROVED)
    expect(bobPaid?.payStatus, '演示单「通讯费」已付款').toBe(1)

    // 演示发票随单据一起给出。
    const detail = await claimDetail(ALICE, approvedDemo!.id)
    expect(detail.invoices?.some((invoice) => invoice.invoiceNo === 'DEMO-INV-001')).toBe(true)
    expect(detail.items?.length).toBeGreaterThanOrEqual(1)

    // finance 角色存在且带全部数据范围（不绑定账号）。
    const roles = await api.call<PageResult<{ id: number; roleName: string; roleCode?: string }>>(
      ADMIN,
      'get',
      '/admin/system/sysRole/1/100?roleName=财务',
    )
    const finance = roles.records.find((role) => role.roleCode === 'finance')
    expect(finance, '演示种子应种入 finance 角色').toBeTruthy()

    // 业务模板不出现在通用「发起审批」列表（ADR 0066）。
    const startable = await api.call<{ processTemplateList?: { name: string }[] }[]>(
      ADMIN,
      'get',
      '/admin/process/findStartable',
    )
    const names = startable.flatMap((group) =>
      (group.processTemplateList ?? []).map((template) => template.name),
    )
    expect(names, '报销业务模板不应出现在通用发起页').not.toContain('演示报销审批')
  })

  test('K3 草稿 CRUD：服务端重算合计 / 字典标签 / 全量替换 / 仅草稿可删', async () => {
    const reason = unique('api-expense-draft')
    const draft = await createDraft(ALICE, {
      reason,
      items: [
        { expenseDate: businessToday(), expenseType: '1', amount: 120.5, description: '打车' },
        { expenseDate: businessToday(), expenseType: '3', amount: 79.5, description: '住宿' },
      ],
      invoices: [{ invoiceNo: 'INV-A', amount: 200, remark: '两张明细' }],
    })
    expect(draft.status).toBe(DRAFT)
    expect(Number(draft.totalAmount), '合计由服务端按明细重算').toBe(200)
    expect(draft.deptId).toBe(demoDeptId)
    expect(draft.items).toHaveLength(2)
    expect(draft.items?.[0].expenseTypeLabel).toBe('交通')
    expect(draft.items?.[1].expenseTypeLabel).toBe('住宿')
    expect(Number(draft.invoiceTotal)).toBe(200)
    expect(draft.latestApproval ?? null, '草稿没有审批摘要').toBeNull()

    // 全量替换：改成一条明细 + 一张发票，单号不变。
    const updated = await api.call<ClaimRecord>(ALICE, 'put', '/admin/expense/my/update', {
      id: draft.id,
      reason: `${reason}-改`,
      items: [{ expenseDate: businessToday(), expenseType: '2', amount: 66, description: '午饭' }],
      invoices: [],
    })
    expect(updated.id).toBe(draft.id)
    expect(updated.reason).toBe(`${reason}-改`)
    expect(Number(updated.totalAmount)).toBe(66)
    expect(updated.items).toHaveLength(1)
    expect(updated.invoices, '移除的发票不再出现').toHaveLength(0)

    // 列表按状态筛选只读本人。
    const mine = await api.call<PageResult<ClaimRecord>>(
      ALICE,
      'get',
      '/admin/expense/my/1/50?status=0',
    )
    expect(mine.records.every((record) => record.status === DRAFT)).toBe(true)
    expect(mine.records.some((record) => record.id === draft.id)).toBe(true)

    // 草稿删除：删掉后详情 201。
    await api.call(ALICE, 'delete', `/admin/expense/my/remove/${draft.id}`)
    const gone = await api.envelope(ALICE, 'get', `/admin/expense/my/${draft.id}`)
    expectCodeAndMessage(gone.body, 201, '报销单不存在', 'K3 删除后读')
  })

  test('K4 校验：明细/金额/日期/类型/发票引用逐条 201，无部门拒绝', async () => {
    const reason = unique('api-expense-invalid')

    const noItems = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [],
    })
    expectCodeAndMessage(noItems.body, 201, '至少需要一条费用明细', 'K4 空明细')

    const badAmount = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 0 }],
    })
    expectCodeAndMessage(badAmount.body, 201, '费用金额必须大于 0', 'K4 零金额')

    const threeDecimals = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 1.005 }],
    })
    expectCodeAndMessage(threeDecimals.body, 201, '费用金额最多两位小数', 'K4 三位小数')

    const futureDate = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [{ expenseDate: '2099-01-01', expenseType: '1', amount: 10 }],
    })
    expectCodeAndMessage(futureDate.body, 201, '费用发生日期不能晚于今天', 'K4 未来日期')

    const badType = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [{ expenseDate: businessToday(), expenseType: 'no-such-type', amount: 10 }],
    })
    expectCodeAndMessage(badType.body, 201, '费用类型不合法', 'K4 字典外类型')

    const badRef = await api.envelope(ALICE, 'post', '/admin/expense/my/save', {
      reason,
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 10, invoiceRef: 3 }],
      invoices: [{ invoiceNo: 'INV-X', amount: 10 }],
    })
    expectCodeAndMessage(badRef.body, 201, '费用明细引用的发票不合法', 'K4 越界发票下标')

    // 无部门：保存即 201。
    const noDeptUser = await createUser(api, unique('api-expense-nodept'))
    try {
      await api.call(ADMIN, 'put', '/admin/system/sysUser/update', {
        id: noDeptUser.id,
        deptId: null,
      })
      const noDept = await api.envelope(
        noDeptUser.username,
        'post',
        '/admin/expense/my/save',
        claimBody({ reason }),
      )
      expectCodeAndMessage(noDept.body, 201, '申请人没有所属部门，不能保存报销单', 'K4 无部门保存')
    } finally {
      await deleteUser(api, noDeptUser.id)
    }
  })

  test('K5 本人隔离：他人单据不可读不可改不可删', async () => {
    const reason = unique('api-expense-isolation')
    const draft = await createDraft(ALICE, claimBody({ reason }))

    const read = await api.envelope(BOB, 'get', `/admin/expense/my/${draft.id}`)
    expectCodeAndMessage(read.body, 201, '报销单不存在', 'K5 读他人单据')

    const update = await api.envelope(BOB, 'put', '/admin/expense/my/update', {
      id: draft.id,
      ...claimBody({ reason: `${reason}-hijack` }),
    })
    expectCodeAndMessage(update.body, 201, '报销单不存在', 'K5 改他人单据')

    const remove = await api.envelope(BOB, 'delete', `/admin/expense/my/remove/${draft.id}`)
    expectCodeAndMessage(remove.body, 201, '报销单不存在', 'K5 删他人单据')

    // 本人仍可读，且内容未被改动。
    const mine = await claimDetail(ALICE, draft.id)
    expect(mine.reason).toBe(reason)

    await api.call(ALICE, 'delete', `/admin/expense/my/remove/${draft.id}`)
  })

  test('K6 发票业务附件：直传 / 清单 / 下载凭证 / 引用删 / 编辑保留', async () => {
    const reason = unique('api-expense-attachment')
    const draft = await createDraft(
      ALICE,
      claimBody({ reason, invoices: [{ invoiceNo: 'INV-ATT', amount: 100 }] }),
    )
    const invoiceId = draft.invoices?.[0].id as number
    expect(invoiceId).toBeTruthy()

    const uploaded = await uploadInvoiceFile(ALICE, invoiceId, `发票-${randomToken(4)}.txt`)
    expect(uploaded.id).toBeGreaterThan(0)

    // 清单与详情一致。
    const list = await api.call<AttachmentRecord[]>(
      ALICE,
      'get',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}`,
    )
    expect(list.map((item) => item.id)).toContain(uploaded.id)
    const withAttachment = await claimDetail(ALICE, draft.id)
    expect(withAttachment.invoices?.[0].attachments?.map((file) => file.id)).toContain(uploaded.id)

    // 下载凭证。
    const grant = await api.call<{ downloadUrl: string }>(
      ALICE,
      'post',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${uploaded.id}/download-url`,
    )
    expect(grant.downloadUrl).toContain('http')

    // 非本人上传：205（端口拒绝）。
    const otherGrant = await api.envelope(BOB, 'post', '/admin/attachments/uploads', {
      businessType: 'expense.invoice',
      businessId: invoiceId,
      fileName: 'hijack.txt',
      contentType: 'text/plain',
      sizeBytes: 5,
    })
    expect(otherGrant.body.code, 'K6 非本人上传发票附件').toBe(205)

    // 编辑单据（改金额、保留发票 id）不能让已上传的附件消失。
    await api.call(ALICE, 'put', '/admin/expense/my/update', {
      id: draft.id,
      reason,
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 100, invoiceRef: 0 }],
      invoices: [{ id: invoiceId, invoiceNo: 'INV-ATT-改', amount: 100 }],
    })
    const afterEdit = await claimDetail(ALICE, draft.id)
    expect(afterEdit.invoices?.[0].id, '编辑保留同一发票行').toBe(invoiceId)
    expect(
      afterEdit.invoices?.[0].attachments?.map((file) => file.id),
      '编辑后发票附件保留',
    ).toContain(uploaded.id)

    // 移除发票（请求里不带该 id）：附件行随发票一起软删。
    await api.call(ALICE, 'put', '/admin/expense/my/update', {
      id: draft.id,
      reason,
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 100 }],
      invoices: [],
    })
    const removedList = await api.envelope(
      ALICE,
      'get',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}`,
    )
    expect(removedList.body.code, 'K6 移除的发票不再可读附件').toBe(205)

    await api.call(ALICE, 'delete', `/admin/expense/my/remove/${draft.id}`)
  })

  test('K7 提交发起：幂等重放 / 附件快照复制 / 审批中冻结 / 快照独立', async () => {
    const reason = unique('api-expense-submit')
    const draft = await createDraft(
      ALICE,
      claimBody({ reason, invoices: [{ invoiceNo: 'INV-SNAP', amount: 100 }] }),
    )
    const invoiceId = draft.invoices?.[0].id as number
    const uploaded = await uploadInvoiceFile(ALICE, invoiceId, `快照-${randomToken(4)}.txt`)

    // 草稿缺事由能保存，但提交时复核拦下。
    const noReason = await createDraft(ALICE, {
      items: [{ expenseDate: businessToday(), expenseType: '1', amount: 10 }],
      invoices: [],
    })
    const missingReason = await api.envelope(
      ALICE,
      'post',
      `/admin/expense/my/${noReason.id}/submit`,
      {
        idempotencyKey: newKey('k7-noreason'),
      },
    )
    expectCodeAndMessage(missingReason.body, 201, '报销事由不能为空', 'K7 提交缺事由')
    expect((await claimDetail(ALICE, noReason.id)).status, '校验失败保留草稿').toBe(DRAFT)
    await api.call(ALICE, 'delete', `/admin/expense/my/remove/${noReason.id}`)

    // 正常提交。
    const key = newKey('k7-submit')
    const submitted = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: key },
    )
    expect(submitted.status).toBe(SUBMITTED)
    expect(submitted.submitTime).toBeTruthy()
    const processId = submitted.latestApproval?.processId as number
    expect(processId, '提交后带审批摘要').toBeTruthy()
    expect(submitted.latestApproval?.status).toBe(SUBMITTED)

    // 同键重放：返回同一张单与同一审批，不新建。
    const replay = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: key },
    )
    expect(replay.latestApproval?.processId).toBe(processId)

    // 不同键：单据已在审批中，201。
    const otherKey = await api.envelope(ALICE, 'post', `/admin/expense/my/${draft.id}/submit`, {
      idempotencyKey: newKey('k7-other'),
    })
    expectCodeAndMessage(otherKey.body, 201, '单据已在审批中', 'K7 异键提交')

    // 审批中：不能改、不能删。
    const frozenEdit = await api.envelope(ALICE, 'put', '/admin/expense/my/update', {
      id: draft.id,
      ...claimBody({ reason }),
    })
    expectCodeAndMessage(frozenEdit.body, 201, '报销单当前状态不能修改', 'K7 审批中改单')
    const frozenDelete = await api.envelope(ALICE, 'delete', `/admin/expense/my/remove/${draft.id}`)
    expectCodeAndMessage(frozenDelete.body, 201, '仅草稿状态的报销单允许删除', 'K7 审批中删单')

    // 审批中：业务附件的增删也被端口拒绝。
    const frozenUpload = await api.envelope(ALICE, 'post', '/admin/attachments/uploads', {
      businessType: 'expense.invoice',
      businessId: invoiceId,
      fileName: 'frozen.txt',
      contentType: 'text/plain',
      sizeBytes: 5,
    })
    expect(frozenUpload.body.code, 'K7 审批中禁止补传发票附件').toBe(205)
    const frozenRemove = await api.envelope(
      ALICE,
      'delete',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}/${uploaded.id}`,
    )
    expect(frozenRemove.body.code, 'K7 审批中禁止移除发票附件').toBe(205)

    // 快照：审批侧读到自己的副本，业务附件行原样保留（不同 object_key，互不影响）。
    const processAttachments = await api.call<{ attachments: AttachmentRecord[] }>(
      BOB,
      'get',
      `/admin/attachments/processes/${processId}`,
    )
    expect(
      processAttachments.attachments.map((file) => file.id),
      '审批不应复用业务附件 id（快照是新行）',
    ).not.toContain(uploaded.id)
    expect(processAttachments.attachments.length, '审批侧有一份附件快照').toBe(1)
    const stillOwned = await api.call<AttachmentRecord[]>(
      ALICE,
      'get',
      `/admin/attachments/businesses/expense.invoice/${invoiceId}`,
    )
    expect(
      stillOwned.map((file) => file.id),
      '提交后业务附件仍在原位',
    ).toContain(uploaded.id)

    // bob 通过 → 单据翻已通过、付款状态 0。
    await decideAsBob(processId, 1)
    const approved = await claimDetail(ALICE, draft.id)
    expect(approved.status).toBe(APPROVED)
    expect(approved.finishTime).toBeTruthy()
    expect(approved.payStatus).toBe(0)
    expect(approved.latestApproval?.status).toBe(APPROVED)

    // 已通过不能重提。
    const resubmit = await api.envelope(ALICE, 'post', `/admin/expense/my/${draft.id}/submit`, {
      idempotencyKey: newKey('k7-approved'),
    })
    expectCodeAndMessage(resubmit.body, 201, '单据已通过，不能重新提交', 'K7 已通过重提')
  })

  test('K8 拒绝与撤回：终态回写 + 改单重提 + 单号不变 + 历史累积', async () => {
    const reason = unique('api-expense-reject')
    const draft = await createDraft(ALICE, claimBody({ reason, amount: 150 }))

    const submitted = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: newKey('k8-reject') },
    )
    await decideAsBob(submitted.latestApproval?.processId as number, -1)
    const rejected = await claimDetail(ALICE, draft.id)
    expect(rejected.status).toBe(REJECTED)
    expect(rejected.latestApproval?.status).toBe(REJECTED)

    // 拒绝后可改（金额与事由），并重提同一单号。
    const edited = await api.call<ClaimRecord>(ALICE, 'put', '/admin/expense/my/update', {
      id: draft.id,
      reason: `${reason}-二版`,
      items: [{ expenseDate: businessToday(), expenseType: '4', amount: 99, description: '办公' }],
      invoices: [],
    })
    expect(edited.status).toBe(REJECTED)
    expect(Number(edited.totalAmount)).toBe(99)
    expect(edited.approvalHistory?.length, '拒绝审批留在历史里').toBeGreaterThanOrEqual(1)

    const resubmitted = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: newKey('k8-resubmit') },
    )
    expect(resubmitted.status).toBe(SUBMITTED)
    expect(resubmitted.id, '重提单号不变').toBe(draft.id)
    expect(resubmitted.latestApproval?.processId).not.toBe(submitted.latestApproval?.processId)

    // 撤回：申请人可撤，单据回 -2 并保留审批历史。
    const newProcessId = resubmitted.latestApproval?.processId as number
    await api.call(ALICE, 'post', `/admin/process/withdraw/${newProcessId}`)
    const withdrawn = await claimDetail(ALICE, draft.id)
    expect(withdrawn.status).toBe(WITHDRAWN)

    // 撤回后可改并第三次提交。
    const third = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: newKey('k8-third') },
    )
    expect(third.status).toBe(SUBMITTED)
    expect(third.id).toBe(draft.id)

    // 收拾：撤回后删除不了（仅草稿可删），bob 通过把它收尾。
    await decideAsBob(third.latestApproval?.processId as number, 1)
    expect((await claimDetail(ALICE, draft.id)).status).toBe(APPROVED)
  })

  test('K9 台账：永不出现草稿 / 默认已通过 / 筛选 / 后台详情按范围判权', async () => {
    // 「默认已通过」由页面首屏显式发 status=2 表达：服务端不给默认值，否则清空状态
    // 选「全部」会被兜底成 2，永远筛不出审批中/拒绝/撤回。
    const total = await api.call<PageResult<LedgerRecord>>(
      ADMIN,
      'get',
      '/admin/expense/ledger/1/100?status=2',
    )
    expect(total.records.length).toBeGreaterThan(0)
    expect(
      total.records.every((record) => record.status !== DRAFT),
      '台账永不出现草稿',
    ).toBe(true)
    expect(
      total.records.every((record) => record.status === APPROVED),
      '默认只看已通过',
    ).toBe(true)

    // 不传 status = 全部，且仍永不含草稿。
    const all = await api.call<PageResult<LedgerRecord>>(
      ADMIN,
      'get',
      '/admin/expense/ledger/1/100',
    )
    expect(
      all.records.every((record) => record.status !== DRAFT),
      '全部状态也永不出现草稿',
    ).toBe(true)
    expect(all.records.length).toBeGreaterThanOrEqual(total.records.length)

    // 筛选：审批中档。
    const submittedRows = await api.call<PageResult<LedgerRecord>>(
      ADMIN,
      'get',
      '/admin/expense/ledger/1/100?status=1',
    )
    expect(submittedRows.records.every((record) => record.status === SUBMITTED)).toBe(true)

    // 草稿状态是命名拒绝（不是静默全量）。
    const badStatus = await api.envelope(ADMIN, 'get', '/admin/expense/ledger/1/10?status=0')
    expectCodeAndMessage(badStatus.body, 201, '台账不展示草稿，状态筛选不合法', 'K9 草稿状态筛选')

    // 后台详情：范围内 200，不存在/范围外同文案 201。
    const demoApproved = total.records.find((record) => record.reason?.includes('差旅费报销'))
    expect(demoApproved, '演示已通过单应在台账里').toBeTruthy()
    const detail = await api.call<ClaimRecord>(
      ADMIN,
      'get',
      `/admin/expense/ledger/get/${demoApproved!.id}`,
    )
    expect(detail.id).toBe(demoApproved!.id)
    expect(detail.items?.length).toBeGreaterThanOrEqual(1)
    const ghost = await api.envelope(ADMIN, 'get', '/admin/expense/ledger/get/99999999')
    expectCodeAndMessage(ghost.body, 201, '报销单不存在', 'K9 台账详情不存在')

    // 草稿不进后台详情（ADR 0072：草稿只在本人办事面），与不存在同文案。
    const draft = await createDraft(ALICE, claimBody({ reason: unique('api-expense-k9-draft') }))
    const draftDetail = await api.envelope(ADMIN, 'get', `/admin/expense/ledger/get/${draft.id}`)
    expectCodeAndMessage(draftDetail.body, 201, '报销单不存在', 'K9 草稿不进后台详情')
  })

  test('K10 付款登记与撤销：只作用于已通过 / 权限点 / 幂等 / 统计联动', async () => {
    const beforeStat = await api.call<StatSummaryRecord>(
      ADMIN,
      'get',
      '/admin/expense/stat/summary',
    )
    const reason = unique('api-expense-pay')
    const draft = await createDraft(ALICE, claimBody({ reason, amount: 210 }))
    const submitted = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${draft.id}/submit`,
      { idempotencyKey: newKey('k10-pay') },
    )
    await decideAsBob(submitted.latestApproval?.processId as number, 1)

    // 本轮已通过 210 元应在本月汇总与待付款里各增 210（取增量，不靠演示种子阈值）。
    const approvedStat = await api.call<StatSummaryRecord>(
      ADMIN,
      'get',
      '/admin/expense/stat/summary',
    )
    expect(
      Number(approvedStat.monthApprovedAmount) - Number(beforeStat.monthApprovedAmount),
      '本轮 210 元已通过应计入本月已通过增量',
    ).toBe(210)
    expect(
      Number(approvedStat.unpaidApprovedAmount) - Number(beforeStat.unpaidApprovedAmount),
      '本轮 210 元已通过应计入待付款增量',
    ).toBe(210)

    // 无按钮点（只有页面授予的普通账号）：205。
    const menus = flattenMenus(
      await api.call<MenuRecord[]>(ADMIN, 'get', '/admin/system/sysMenu/findNodes'),
    )
    const ledgerPage = menus.find((menu) => menu.path === '/business/expense/ledger')
    const statPage = menus.find((menu) => menu.path === '/business/expense/stat')
    const payButton = menus.find((menu) => menu.perms === 'expense:claim:pay')
    expect(ledgerPage, '演示种子应有报销台账页').toBeTruthy()
    expect(statPage).toBeTruthy()
    expect(payButton).toBeTruthy()

    let pageOnly: UserRecord | undefined
    let pageRole: RoleRecord | undefined
    let financeUser: UserRecord | undefined
    let financeRole: RoleRecord | undefined
    let testError: unknown
    try {
      pageOnly = await createUser(api, unique('api-expense-pageonly'))
      pageRole = await createRole(api, unique('api-expense-pagerole'), 1)
      await assignMenus(api, pageRole.id, [(ledgerPage as MenuRecord).id])
      await assignRoles(api, pageOnly.id, [pageRole.id])
      const noButton = await api.envelope(
        pageOnly.username,
        'post',
        `/admin/expense/ledger/${draft.id}/pay`,
      )
      expect(noButton.body.code, 'K10 有页面无按钮点').toBe(205)

      // 财务岗（页面 + 按钮 + 全部范围）：登记付款、重复登记幂等、撤销。
      financeUser = await createUser(api, unique('api-expense-finance'))
      financeRole = await createRole(api, unique('api-expense-frole'), 1)
      await assignMenus(api, financeRole.id, [
        (ledgerPage as MenuRecord).id,
        (statPage as MenuRecord).id,
        (payButton as MenuRecord).id,
      ])
      await assignRoles(api, financeUser.id, [financeRole.id])

      const paid = await api.call<ClaimRecord>(
        financeUser.username,
        'post',
        `/admin/expense/ledger/${draft.id}/pay`,
      )
      expect(paid.payStatus).toBe(1)
      expect(paid.paidTime).toBeTruthy()
      expect(paid.status).toBe(APPROVED)

      const paidStat = await api.call<StatSummaryRecord>(
        ADMIN,
        'get',
        '/admin/expense/stat/summary',
      )
      expect(
        Number(paidStat.monthApprovedAmount) - Number(beforeStat.monthApprovedAmount),
        '付款不改变本月已通过金额',
      ).toBe(210)
      expect(
        Number(paidStat.unpaidApprovedAmount) - Number(beforeStat.unpaidApprovedAmount),
        '付款后待付款增量应回落为 0',
      ).toBe(0)

      const paidAgain = await api.call<ClaimRecord>(
        financeUser.username,
        'post',
        `/admin/expense/ledger/${draft.id}/pay`,
      )
      expect(paidAgain.payStatus, '重复登记幂等').toBe(1)

      const unpaid = await api.call<ClaimRecord>(
        financeUser.username,
        'post',
        `/admin/expense/ledger/${draft.id}/unpay`,
      )
      expect(unpaid.payStatus).toBe(0)
      expect(unpaid.paidTime ?? null).toBeNull()
      expect(unpaid.status, '撤销付款不改审批状态').toBe(APPROVED)

      const unpaidStat = await api.call<StatSummaryRecord>(
        ADMIN,
        'get',
        '/admin/expense/stat/summary',
      )
      expect(
        Number(unpaidStat.unpaidApprovedAmount) - Number(beforeStat.unpaidApprovedAmount),
        '撤销付款后待付款重新计入 210 元',
      ).toBe(210)

      // 再次撤销：已付款才可撤销，201。
      const unpayAgain = await api.envelope(
        financeUser.username,
        'post',
        `/admin/expense/ledger/${draft.id}/unpay`,
      )
      expectCodeAndMessage(unpayAgain.body, 201, '只有已付款的报销单可以撤销付款', 'K10 重复撤销')
    } catch (error) {
      testError = error
      throw error
    } finally {
      const users = [pageOnly, financeUser].filter((item): item is UserRecord => item !== undefined)
      const roles = [pageRole, financeRole].filter((item): item is RoleRecord => item !== undefined)
      await runCleanup(testError, [
        ...users.map((user) => ({
          label: `删除临时用户 ${user.username}`,
          run: () => deleteUser(api, user.id),
        })),
        ...roles.map((role) => ({
          label: `删除临时角色 ${role.roleName}`,
          run: () => deleteRole(api, role.id),
        })),
      ])
    }

    // 审批中的单不能登记付款（服务端状态校验，不靠权限点）。
    const inFlight = await createDraft(ALICE, claimBody({ reason: unique('api-expense-pay-1') }))
    const inFlightSubmitted = await api.call<ClaimRecord>(
      ALICE,
      'post',
      `/admin/expense/my/${inFlight.id}/submit`,
      { idempotencyKey: newKey('k10-inflight') },
    )
    const notApproved = await api.envelope(
      ADMIN,
      'post',
      `/admin/expense/ledger/${inFlight.id}/pay`,
    )
    expectCodeAndMessage(notApproved.body, 201, '只有已通过的报销单可以登记付款', 'K10 审批中付款')
    await api.call(
      ALICE,
      'post',
      `/admin/process/withdraw/${inFlightSubmitted.latestApproval?.processId}`,
    )
  })

  test('K11 统计：只计已通过 / 按明细归月 / 付款不影响 / 汇总卡', async () => {
    const summary = await api.call<StatSummaryRecord>(ADMIN, 'get', '/admin/expense/stat/summary')
    expect(summary.yearApprovedAmount, '演示种子应有已通过金额').toBeGreaterThan(0)
    expect(summary.unpaidApprovedAmount).toBeGreaterThanOrEqual(0)

    const monthly = await api.call<StatRowRecord[]>(ADMIN, 'get', '/admin/expense/stat/monthly')
    expect(monthly.length).toBeGreaterThan(0)
    const month = businessMonth()
    const currentMonth = monthly.filter((row) => row.expenseMonth === month)
    expect(currentMonth.length, '演示明细落在当月，应有本月行').toBeGreaterThan(0)
    expect(currentMonth.every((row) => row.amount > 0 && row.itemCount >= 1)).toBe(true)
    expect(currentMonth.every((row) => row.expenseTypeLabel.length > 0)).toBe(true)

    // 时间窗过滤：把窗口放在过去一年之外应得到空表与零汇总。
    const emptyMonthly = await api.call<StatRowRecord[]>(
      ADMIN,
      'get',
      '/admin/expense/stat/monthly?beginDate=1990-01-01&endDate=1990-12-31',
    )
    expect(emptyMonthly).toHaveLength(0)
    const emptySummary = await api.call<StatSummaryRecord>(
      ADMIN,
      'get',
      '/admin/expense/stat/summary?beginDate=1990-01-01&endDate=1990-12-31',
    )
    // 汇总卡的「本年」按 finish_time 取当年，与明细日期窗口无关；这里只断言形状与类型。
    expect(typeof emptySummary.yearApprovedAmount).toBe('number')
  })

  test('K12 五档数据范围：仅本人档只看到自己的、空集零行、不授权他部门', async () => {
    // alice 自己的已通过单。
    const mine = await api.call<PageResult<ClaimRecord>>(
      ALICE,
      'get',
      '/admin/expense/my/1/100?status=2',
    )
    const mineIds = mine.records.map((record) => record.id)
    expect(mineIds.length).toBeGreaterThan(0)

    const selfRole = await createRole(api, unique('api-expense-self'), 5)
    const selfUser = await createUser(api, unique('api-expense-selfu'))
    const emptyDeptRole = await createRole(api, unique('api-expense-emptyd'), 3)
    const emptyDeptUser = await createUser(api, unique('api-expense-emptyu'))
    const menus = flattenMenus(
      await api.call<MenuRecord[]>(ADMIN, 'get', '/admin/system/sysMenu/findNodes'),
    )
    const ledgerPage = menus.find((menu) => menu.path === '/business/expense/ledger')
    const statPage = menus.find((menu) => menu.path === '/business/expense/stat')
    const payButton = menus.find((menu) => menu.perms === 'expense:claim:pay')
    try {
      // 仅本人档且本人没有任何单据：零行。
      await assignMenus(api, selfRole.id, [
        (ledgerPage as MenuRecord).id,
        (statPage as MenuRecord).id,
        (payButton as MenuRecord).id,
      ])
      await assignRoles(api, selfUser.id, [selfRole.id])
      const selfRows = await api.call<PageResult<LedgerRecord>>(
        selfUser.username,
        'get',
        '/admin/expense/ledger/1/100',
      )
      expect(selfRows.records, '仅本人档看到的是自己作为申请人的已通过单').toHaveLength(0)
      const selfStat = await api.call<StatRowRecord[]>(
        selfUser.username,
        'get',
        '/admin/expense/stat/monthly',
      )
      expect(selfStat, '仅本人档统计零行').toHaveLength(0)

      // 本部门档但无部门：DataScope 解析为空集 → 零行（不是全部）。
      await api.call(ADMIN, 'put', '/admin/system/sysUser/update', {
        id: emptyDeptUser.id,
        deptId: null,
      })
      await assignMenus(api, emptyDeptRole.id, [(ledgerPage as MenuRecord).id])
      await assignRoles(api, emptyDeptUser.id, [emptyDeptRole.id])
      const emptyRows = await api.call<PageResult<LedgerRecord>>(
        emptyDeptUser.username,
        'get',
        '/admin/expense/ledger/1/100',
      )
      expect(emptyRows.records, '空范围得零行，不是全部').toHaveLength(0)

      // 空集时后台详情/付款也是 201（范围外与不存在同文案）。
      const outOfScope = await api.envelope(
        emptyDeptUser.username,
        'get',
        `/admin/expense/ledger/get/${mineIds[0]}`,
      )
      expectCodeAndMessage(outOfScope.body, 201, '报销单不存在', 'K12 空范围读详情')
    } finally {
      await deleteUser(api, selfUser.id)
      await deleteUser(api, emptyDeptUser.id)
      await deleteRole(api, selfRole.id)
      await deleteRole(api, emptyDeptRole.id)
    }
  })
})
