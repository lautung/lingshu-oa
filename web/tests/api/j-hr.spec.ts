import { test, expect, type APIRequestContext } from '@playwright/test'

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
} from './helpers/api'

/**
 * J 人事（#380，ADR 0071）：演示种子 + 人事五组端点的接口契约。
 *
 * 覆盖：档案 CRUD 与组织写回（档案保存同事务镜像 `sys_user.dept_id` /
 * `sys_user_post`）、用户页对有档案账号的组织只读 201、录入错误删除保护 201、
 * 合同新增/续签/终止与命名 201、调岗/离职草稿→提交→部门负责人审批回调→档案与
 * 异动台账回写、离职后账号停用与令牌失效、五档数据范围（仅本人档）、
 * 以及 401/404/405/205 容器语义。
 *
 * 造数：演示种子给出现成岗位（演示专员/演示主管）、演示部门与四条档案
 * （EMP0001–EMP0004，均不绑定账号）。需要的账号与档案在本套件里用
 * {@code unique()} 造（档案绑账号后按 ADR 0071 不可删除也不可改归属，故每轮
 * 各造一份，不碰演示档案；fresh volume 由整轮脚本保证）。
 * 审批链：人事单据的发起人是人事操作员 admin（演示种子把 admin 划入演示部门），
 * 部门负责人是 bob，因此提交后 bob 收到待处理。
 */

interface EmployeeRecord {
  id: number
  employeeNo: string
  userId?: number | null
  username?: string | null
  name: string
  phone?: string
  deptId: number
  deptName?: string
  postId: number
  postName?: string
  hireDate: string
  leaveDate?: string | null
  status: number
  contractExpiring?: boolean
  transfers?: TransferRecord[]
  resigns?: ResignRecord[]
}

interface ContractRecord {
  id: number
  employeeId: number
  contractType: number
  startDate: string
  endDate?: string | null
  status: number
  remark?: string
}

interface TransferRecord {
  id: number
  employeeId: number
  deptId: number
  postId?: number
  newDeptId: number
  newPostId: number
  status: number
  approval?: ApprovalSummaryRecord | null
}

interface ResignRecord {
  id: number
  employeeId: number
  leaveDate: string
  reasonCode?: string
  handoverNote?: string | null
  status: number
  approval?: ApprovalSummaryRecord | null
}

interface ChangeRecord {
  id: number
  employeeId: number
  changeType: number
  oldDeptId?: number | null
  deptId: number
  oldPostId?: number | null
  postId: number
  businessType?: string | null
  businessId?: number | null
  effectiveDate: string
  reason?: string | null
}

interface ApprovalSummaryRecord {
  processId: number
  status: number
}

interface EmployeeStatsRecord {
  onboard: number
  pendingOnboard: number
  contractExpiring: number
  contractExpired: number
}

interface DeptRecord {
  id: number
  name: string
  children?: DeptRecord[]
}

interface PostRecord {
  id: number
  name: string
  status: number
}

interface AccountOption {
  id: number
  username: string
  label?: string
}

interface UserDetail {
  id: number
  status?: number
  deptId?: number | null
  postIds?: number[]
  hasEmployeeArchive?: boolean
}

const APPROVED = 2
const DRAFT = 0
const SUBMITTED = 1
const ACTIVE_CONTRACT = 1
const RENEWED_CONTRACT = 2
const TERMINATED_CONTRACT = 3

let api: Api
let context: APIRequestContext
let demoDeptId: number
let primaryPostId: number
let nextPostId: number
let resignedEmployeeId: number
let resignedEmployeeName: string

function newKey(tag: string): string {
  return `${tag}-${Date.now()}-${randomToken(6)}`
}

async function userDetail(userId: number): Promise<UserDetail> {
  return api.call<UserDetail>(ADMIN, 'get', `/admin/system/sysUser/get/${userId}`)
}

/** 造一个启用账号 + 绑定它的在职档案，返回两者 id（不可清理：档案绑定后按 ADR 0071 保护）。 */
async function createBoundArchive(tag: string): Promise<{
  userId: number
  employeeId: number
  username: string
  name: string
}> {
  const account = await createUser(api, unique(tag))
  const name = unique(tag)
  await api.call(ADMIN, 'post', '/admin/hr/employee/save', {
    userId: account.id,
    name,
    phone: `13${Date.now().toString().slice(-9)}`,
    gender: 1,
    deptId: demoDeptId,
    postId: primaryPostId,
    hireDate: '2025-01-10',
    remark: '接口套件临时档案',
  })
  const page = await api.call<PageResult<EmployeeRecord>>(
    ADMIN,
    'get',
    `/admin/hr/employee/1/20?keyword=${encodeURIComponent(name)}`,
  )
  const found = page.records.find((record) => record.name === name)
  if (!found) throw new Error(`创建后档案列表里找不到 ${name}`)
  return {
    userId: account.id,
    employeeId: found.id,
    username: account.username,
    name,
  }
}

/** 造一条不绑定账号的在职档案（可删除，用于只验删除释放等场景）。 */
async function createLooseArchive(tag: string): Promise<{ employeeId: number; name: string }> {
  const name = unique(tag)
  await api.call(ADMIN, 'post', '/admin/hr/employee/save', {
    name,
    phone: `13${Date.now().toString().slice(-9)}`,
    gender: 0,
    deptId: demoDeptId,
    postId: primaryPostId,
    hireDate: '2025-01-10',
  })
  const page = await api.call<PageResult<EmployeeRecord>>(
    ADMIN,
    'get',
    `/admin/hr/employee/1/20?keyword=${encodeURIComponent(name)}`,
  )
  const found = page.records.find((record) => record.name === name)
  if (!found) throw new Error(`创建后档案列表里找不到 ${name}`)
  return { employeeId: found.id, name }
}

/** 在 bob 的待处理里按审批 id 找行并取 taskId。 */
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

async function approveAsBob(processId: number): Promise<void> {
  const pending = await pendingRow(processId)
  if (!pending?.taskId) throw new Error(`bob 的待处理里找不到审批 ${processId}`)
  await api.call(BOB, 'post', '/admin/process/approve', {
    processId,
    taskId: pending.taskId,
    status: 1,
  })
}

async function employeeDetail(id: number): Promise<EmployeeRecord> {
  return api.call<EmployeeRecord>(ADMIN, 'get', `/admin/hr/employee/get/${id}`)
}

async function changesOf(employeeId: number): Promise<ChangeRecord[]> {
  const page = await api.call<PageResult<ChangeRecord>>(ADMIN, 'get', '/admin/hr/change/1/100')
  return page.records.filter((record) => record.employeeId === employeeId)
}

test.beforeAll(async ({ playwright }) => {
  context = await playwright.request.newContext()
  api = new Api(context)

  const tree = await api.call<DeptRecord[]>(ADMIN, 'get', '/admin/hr/employee/depts')
  const found: DeptRecord[] = []
  const walk = (nodes: DeptRecord[]): void => {
    for (const node of nodes) {
      if (node.name === '演示部门') found.push(node)
      if (node.children?.length) walk(node.children)
    }
  }
  walk(tree)
  if (found.length === 0) throw new Error('演示种子缺少演示部门')
  demoDeptId = found[0].id

  const posts = await api.call<PostRecord[]>(ADMIN, 'get', '/admin/hr/employee/posts')
  const primary = posts.find((post) => post.name === '演示专员')
  const next = posts.find((post) => post.name === '演示主管')
  if (!primary || !next) throw new Error('演示种子缺少演示专员/演示主管岗位')
  primaryPostId = primary.id
  nextPostId = next.id
})

test.afterAll(async () => {
  await context.dispose()
})

test.describe.serial('J 人事', () => {
  test('J1 认证与容器语义：401 / 404 / 405 / 无授予 205', async () => {
    const anonymous = await api.anonymous('get', '/admin/hr/employee/1/10')
    expect(anonymous.status).toBe(401)
    expect(anonymous.body.code).toBe(208)

    const anonymousWrite = await api.anonymous('post', '/admin/hr/employee/save', {})
    expect(anonymousWrite.status).toBe(401)
    expect(anonymousWrite.body.code).toBe(208)

    const missing = await api.envelope(ADMIN, 'get', '/admin/hr/no-such-endpoint')
    expect(missing.status, '未知路径是容器级 404').toBe(404)
    expect(missing.body.code).toBe(201)
    expect(missing.body.message).toContain('不存在')

    const wrongMethod = await api.envelope(ADMIN, 'get', '/admin/hr/employee/save')
    expect(wrongMethod.status, 'POST-only 端点上的 GET 是容器级 405').toBe(405)
    const wrongSubmit = await api.envelope(ADMIN, 'get', '/admin/hr/transfer/1/submit')
    expect(wrongSubmit.status).toBe(405)

    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/employee/1/10')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/contract/1/10')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/change/1/10')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/transfer/get/1')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/resign/get/1')).toBe(205)
    expect(await api.code(ALICE, 'get', '/admin/hr/employee/1/10')).toBe(205)
  })

  test('J2 档案 CRUD：组织写回账号 / 用户页只读 201 / 删除保护 201', async () => {
    const bound = await createBoundArchive('api-hr-bind')

    // 组织写回：档案保存同事务镜像 sys_user.dept_id 与 sys_user_post（单值主岗位）。
    const mirrored = await userDetail(bound.userId)
    expect(mirrored.deptId).toBe(demoDeptId)
    expect(mirrored.postIds).toEqual([primaryPostId])
    expect(mirrored.hasEmployeeArchive).toBe(true)

    // 用户页改有档案账号的部门 → 201 命名拒绝（ADR 0071）。
    const deptChange = await api.envelope(ADMIN, 'put', '/admin/system/sysUser/update', {
      id: bound.userId,
      deptId: demoDeptId + 99999,
    })
    expectCodeAndMessage(
      deptChange.body,
      201,
      '该用户已绑定人事档案，部门与岗位由人事档案维护',
      'J2 用户页改部门',
    )

    // 有档案账号不可删除。
    const deleteUser = await api.envelope(
      ADMIN,
      'delete',
      `/admin/system/sysUser/remove/${bound.userId}`,
    )
    expectCodeAndMessage(
      deleteUser.body,
      201,
      '该用户已绑定人事档案，不允许删除',
      'J2 删除有档案账号',
    )

    // 绑定了账号的档案不可删除（录入错误删除只针对无账号档案）。
    const deleteBound = await api.envelope(
      ADMIN,
      'delete',
      `/admin/hr/employee/remove/${bound.employeeId}`,
    )
    expectCodeAndMessage(deleteBound.body, 201, '该员工已关联账号，不允许删除', 'J2 删除绑定档案')

    // 编辑档案改主岗位：账号岗位镜像整体替换为单值。
    const detail = await employeeDetail(bound.employeeId)
    await api.call(ADMIN, 'put', '/admin/hr/employee/update', {
      id: bound.employeeId,
      userId: bound.userId,
      name: detail.name,
      phone: detail.phone,
      gender: 1,
      deptId: detail.deptId,
      postId: nextPostId,
      hireDate: detail.hireDate,
      remark: '改主岗位',
    })
    const afterUpdate = await employeeDetail(bound.employeeId)
    expect(afterUpdate.postName).toBe('演示主管')
    expect((await userDetail(bound.userId)).postIds).toEqual([nextPostId])

    // 无账号且只有入职异动的档案：录入错误删除成功。
    const loose = await createLooseArchive('api-hr-loose')
    await api.call(ADMIN, 'delete', `/admin/hr/employee/remove/${loose.employeeId}`)
    const gone = await api.envelope(ADMIN, 'get', `/admin/hr/employee/get/${loose.employeeId}`)
    expectCodeAndMessage(gone.body, 201, '员工档案不存在', 'J2 删除后读')
  })

  test('J3 员工页只读面：统计卡 / 状态筛选 / 下拉只含启用组织', async () => {
    const stats = await api.call<EmployeeStatsRecord>(ADMIN, 'get', '/admin/hr/employee/stats')
    expect(stats.onboard).toBeGreaterThanOrEqual(3)
    expect(stats.pendingOnboard).toBeGreaterThanOrEqual(1)
    expect(stats.contractExpiring, '演示种子应有一条 30 天内到期合同').toBeGreaterThanOrEqual(1)

    const pending = await api.call<PageResult<EmployeeRecord>>(
      ADMIN,
      'get',
      '/admin/hr/employee/1/100?status=2',
    )
    expect(pending.records.some((record) => record.name === '演示待入职')).toBe(true)
    expect(
      pending.records.every((record) => record.status === 1 && record.hireDate > '2026-01-01'),
    ).toBe(true)

    const demo = await api.call<PageResult<EmployeeRecord>>(
      ADMIN,
      'get',
      `/admin/hr/employee/1/20?keyword=${encodeURIComponent('艾丽丝')}`,
    )
    const demoArchive = demo.records.find((record) => record.employeeNo === 'EMP0001')
    expect(demoArchive, '演示种子应有 EMP0001').toBeTruthy()
    expect(demoArchive?.deptName).toBe('演示部门')
    expect(demoArchive?.contractExpiring).toBe(true)

    const accounts = await api.call<AccountOption[]>(ADMIN, 'get', '/admin/hr/employee/accounts')
    expect(accounts.length).toBeGreaterThan(0)
    const leaders = await api.call<{ id: number; name: string }[]>(
      ADMIN,
      'get',
      `/admin/hr/employee/leaders?excludeId=${demoArchive?.id}`,
    )
    expect(leaders.some((leader) => leader.id === demoArchive?.id)).toBe(false)

    const depts = await api.call<DeptRecord[]>(ADMIN, 'get', '/admin/hr/employee/depts')
    const flat: DeptRecord[] = []
    const walk = (nodes: DeptRecord[]): void => {
      for (const node of nodes) {
        flat.push(node)
        if (node.children?.length) walk(node.children)
      }
    }
    walk(depts)
    expect(flat.some((dept) => dept.name === '演示部门')).toBe(true)
    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/employee/stats')).toBe(205)
  })

  test('J4 劳动合同：新增 / 续签 / 终止 / 命名 201', async () => {
    const loose = await createLooseArchive('api-hr-contract')

    await api.call(ADMIN, 'post', '/admin/hr/contract/save', {
      employeeId: loose.employeeId,
      contractType: 1,
      startDate: '2025-01-10',
      endDate: '2027-01-09',
      signedDate: '2025-01-10',
    })
    const opened = await api.call<ContractRecord[]>(
      ADMIN,
      'get',
      `/admin/hr/contract/by-employee/${loose.employeeId}`,
    )
    expect(opened).toHaveLength(1)
    const contractId = opened[0].id
    expect(opened[0].status).toBe(ACTIVE_CONTRACT)

    // 续签：旧行置「已续签」+ 新行生效。
    await api.call(ADMIN, 'post', `/admin/hr/contract/${contractId}/renew`, {
      contractType: 1,
      startDate: '2027-01-10',
      endDate: '2029-01-09',
      signedDate: '2026-12-01',
    })
    const renewed = await api.call<ContractRecord[]>(
      ADMIN,
      'get',
      `/admin/hr/contract/by-employee/${loose.employeeId}`,
    )
    expect(renewed).toHaveLength(2)
    expect(renewed.find((record) => record.id === contractId)?.status).toBe(RENEWED_CONTRACT)
    const replacement = renewed.find((record) => record.id !== contractId)
    expect(replacement?.status).toBe(ACTIVE_CONTRACT)

    // 终止仅生效合同：先终止新行，再对已续签的旧行再终止 → 201。
    await api.call(ADMIN, 'post', `/admin/hr/contract/${replacement?.id}/terminate`)
    const terminated = await api.call<ContractRecord[]>(
      ADMIN,
      'get',
      `/admin/hr/contract/by-employee/${loose.employeeId}`,
    )
    expect(terminated.find((record) => record.id === replacement?.id)?.status).toBe(
      TERMINATED_CONTRACT,
    )
    const reTerminate = await api.envelope(
      ADMIN,
      'post',
      `/admin/hr/contract/${contractId}/terminate`,
    )
    expectCodeAndMessage(reTerminate.body, 201, '仅生效合同可终止', 'J4 重复终止')

    // 命名 201：类型非法 / 结束日期缺失 / 结束日期早于开始 / 无固定期限强制清空结束日期。
    const badType = await api.envelope(ADMIN, 'post', '/admin/hr/contract/save', {
      employeeId: loose.employeeId,
      contractType: 9,
      startDate: '2026-01-01',
      endDate: '2027-01-01',
    })
    expectCodeAndMessage(badType.body, 201, '合同类型不正确', 'J4 类型非法')

    const noEnd = await api.envelope(ADMIN, 'post', '/admin/hr/contract/save', {
      employeeId: loose.employeeId,
      contractType: 1,
      startDate: '2026-01-01',
    })
    expectCodeAndMessage(noEnd.body, 201, '结束日期不能为空', 'J4 缺结束日期')

    const reversed = await api.envelope(ADMIN, 'post', '/admin/hr/contract/save', {
      employeeId: loose.employeeId,
      contractType: 1,
      startDate: '2026-06-01',
      endDate: '2026-01-01',
    })
    expectCodeAndMessage(reversed.body, 201, '结束日期不能早于开始日期', 'J4 日期倒置')

    await api.call(ADMIN, 'post', '/admin/hr/contract/save', {
      employeeId: loose.employeeId,
      contractType: 2,
      startDate: '2029-01-10',
      endDate: '2030-01-10',
    })
    const openEnded = await api.call<ContractRecord[]>(
      ADMIN,
      'get',
      `/admin/hr/contract/by-employee/${loose.employeeId}`,
    )
    const latest = openEnded.find((record) => record.startDate === '2029-01-10')
    expect(latest?.endDate, '无固定期限强制清空结束日期').toBeNull()

    // 有合同的档案不可删除。
    const deleteWithContract = await api.envelope(
      ADMIN,
      'delete',
      `/admin/hr/employee/remove/${loose.employeeId}`,
    )
    expectCodeAndMessage(
      deleteWithContract.body,
      201,
      '该员工存在劳动合同，不允许删除',
      'J4 删除有合同档案',
    )

    // 合同详情与员工候选两个只读端点。
    const contractDetail = await api.call<ContractRecord>(
      ADMIN,
      'get',
      `/admin/hr/contract/get/${latest?.id as number}`,
    )
    expect(contractDetail.id).toBe(latest?.id)
    expect(contractDetail.employeeId).toBe(loose.employeeId)
    const contractCandidates = await api.call<{ id: number; name: string }[]>(
      ADMIN,
      'get',
      '/admin/hr/contract/employees',
    )
    expect(contractCandidates.some((candidate) => candidate.id === loose.employeeId)).toBe(true)
  })

  test('J5 调岗：草稿 → 提交 → 部门负责人通过 → 档案与账号镜像 + 异动台账', async () => {
    const bound = await createBoundArchive('api-hr-transfer')

    const draft = await api.call<TransferRecord>(ADMIN, 'post', '/admin/hr/transfer/save', {
      employeeId: bound.employeeId,
      newDeptId: demoDeptId,
      newPostId: nextPostId,
      effectiveDate: '2026-06-01',
      reason: '接口套件调岗',
    })
    expect(draft.status).toBe(DRAFT)

    const submitted = await api.call<TransferRecord>(
      ADMIN,
      'post',
      `/admin/hr/transfer/${draft.id}/submit`,
      { idempotencyKey: newKey('j5-transfer') },
    )
    expect(submitted.status).toBe(SUBMITTED)
    expect(submitted.approval?.processId).toBeTruthy()

    const processId = submitted.approval?.processId as number
    await approveAsBob(processId)

    const approved = await api.call<TransferRecord>(
      ADMIN,
      'get',
      `/admin/hr/transfer/get/${draft.id}`,
    )
    expect(approved.status).toBe(APPROVED)

    const employee = await employeeDetail(bound.employeeId)
    expect(employee.postId, '通过后档案主岗位回写').toBe(nextPostId)
    expect((await userDetail(bound.userId)).postIds, '账号主岗位同事务镜像').toEqual([nextPostId])

    const changes = await changesOf(bound.employeeId)
    const transferChange = changes.find((change) => change.businessType === 'hr.transfer')
    expect(transferChange, '通过后写一条调岗异动').toBeTruthy()
    expect(transferChange?.changeType).toBe(2)
    expect(transferChange?.oldPostId).toBe(primaryPostId)
    expect(transferChange?.postId).toBe(nextPostId)
    expect(transferChange?.businessId).toBe(draft.id)

    // 已通过的单据不能再改（201 命名拒绝）。
    const editApproved = await api.envelope(ADMIN, 'put', '/admin/hr/transfer/update', {
      id: draft.id,
      employeeId: bound.employeeId,
      newDeptId: demoDeptId,
      newPostId: primaryPostId,
      effectiveDate: '2026-07-01',
    })
    expectCodeAndMessage(editApproved.body, 201, '调岗单当前状态不能修改', 'J5 改已通过单据')
  })

  test('J6 离职：提交 → 通过 → 档案置离职 + 账号停用 + 令牌失效 + 异动', async () => {
    const bound = await createBoundArchive('api-hr-resign')
    resignedEmployeeId = bound.employeeId
    resignedEmployeeName = bound.name
    // 先拿一对有效凭证，审批通过后同一对令牌必须失效。
    const pair = await api.login(bound.username)
    const token = pair.data?.token as string
    const refreshToken = pair.data?.refreshToken as string

    const draft = await api.call<ResignRecord>(ADMIN, 'post', '/admin/hr/resign/save', {
      employeeId: bound.employeeId,
      leaveDate: '2026-07-31',
      reasonCode: '1',
      handoverNote: '接口套件离职',
    })
    expect(draft.status).toBe(DRAFT)

    // 草稿可改（PUT），改完仍是同一张单。
    const edited = await api.call<ResignRecord>(ADMIN, 'put', '/admin/hr/resign/update', {
      id: draft.id,
      employeeId: bound.employeeId,
      leaveDate: '2026-07-31',
      reasonCode: '1',
      handoverNote: '接口套件离职（改过）',
    })
    expect(edited.id).toBe(draft.id)
    expect(edited.status).toBe(DRAFT)
    expect(edited.handoverNote).toBe('接口套件离职（改过）')

    const submitted = await api.call<ResignRecord>(
      ADMIN,
      'post',
      `/admin/hr/resign/${draft.id}/submit`,
      { idempotencyKey: newKey('j6-resign') },
    )
    expect(submitted.status).toBe(SUBMITTED)

    await approveAsBob(submitted.approval?.processId as number)

    const approved = await api.call<ResignRecord>(ADMIN, 'get', `/admin/hr/resign/get/${draft.id}`)
    expect(approved.status).toBe(APPROVED)

    const employee = await employeeDetail(bound.employeeId)
    expect(employee.status, '通过后档案置离职').toBe(0)
    expect(employee.leaveDate).toBe('2026-07-31')

    const disabled = await api.raw('get', '/admin/system/index/info', { token })
    expect(disabled.body.code, '离职通过后令牌失效').toBe(209)

    // 离职停用后（status=0 + disableUser）旧 refresh 在停用期内按 209 账号停用拒绝（ADR 0079）。
    const staleRefresh = await api.anonymous('post', '/admin/system/index/refresh', {
      refreshToken,
    })
    expect(staleRefresh.body.code, '离职通过后旧 refresh 失效').toBe(209)

    const changes = await changesOf(bound.employeeId)
    const resignChange = changes.find((change) => change.businessType === 'hr.resign')
    expect(resignChange, '通过后写一条离职异动').toBeTruthy()
    expect(resignChange?.changeType).toBe(3)
    expect(resignChange?.businessId).toBe(draft.id)
    // 台账「原因」写字典标签而不是值。
    expect(resignChange?.reason).toBe('个人原因')
  })

  test('J8 再入职：工号不变 / 档案回在职 / 账号不自动启用 / 入职异动追加', async () => {
    // 独立造一个已离职的绑定档案：J6 的那条要留给 J7 当「已离职员工」前提。
    const bound = await createBoundArchive('api-hr-rehire')
    const resign = await api.call<ResignRecord>(ADMIN, 'post', '/admin/hr/resign/save', {
      employeeId: bound.employeeId,
      leaveDate: '2026-07-31',
      reasonCode: '1',
      handoverNote: '接口套件离职（再入职用例）',
    })
    const submitted = await api.call<ResignRecord>(
      ADMIN,
      'post',
      `/admin/hr/resign/${resign.id}/submit`,
      { idempotencyKey: newKey('j8-resign') },
    )
    await approveAsBob(submitted.approval?.processId as number)
    const before = await employeeDetail(bound.employeeId)
    expect(before.status, '离职已生效').toBe(0)

    await api.call(ADMIN, 'post', `/admin/hr/employee/${bound.employeeId}/rehire`, {
      hireDate: '2026-09-01',
      deptId: demoDeptId,
      postId: primaryPostId,
      remark: '接口套件再入职',
    })
    const rehired = await employeeDetail(bound.employeeId)
    expect(rehired.status, '再入职后回在职').toBe(1)
    expect(rehired.employeeNo, '再入职沿用原工号').toBe(before.employeeNo)
    expect(rehired.hireDate).toBe('2026-09-01')
    expect(rehired.leaveDate ?? null, '再入职清空离职日期').toBeNull()
    const rehiredUser = await userDetail(bound.userId)
    expect(rehiredUser.status, '再入职不自动启用账号').toBe(0)

    const changes = await changesOf(bound.employeeId)
    expect(
      changes.filter((change) => change.changeType === 1).length,
      '建档一条入职异动 + 再入职一条',
    ).toBe(2)
  })

  test('J7 单据校验：非法状态筛选 / 离职员工不能再发起 / 原因字典 201', async () => {
    const badFilter = await api.envelope(
      ADMIN,
      'get',
      `/admin/hr/transfer/by-employee/${resignedEmployeeId}?status=9`,
    )
    expectCodeAndMessage(badFilter.body, 201, '单据状态不合法', 'J7 非法状态筛选')

    // 已离职员工再发起调岗：提交阶段 201 命名拒绝（草稿仍可保存）。
    const transferDraft = await api.call<TransferRecord>(ADMIN, 'post', '/admin/hr/transfer/save', {
      employeeId: resignedEmployeeId,
      newDeptId: demoDeptId,
      newPostId: primaryPostId,
      effectiveDate: '2026-08-01',
    })
    const notActive = await api.envelope(
      ADMIN,
      'post',
      `/admin/hr/transfer/${transferDraft.id}/submit`,
      { idempotencyKey: newKey('j7-inactive') },
    )
    expectCodeAndMessage(notActive.body, 201, '仅在在职员工上发起调岗单', 'J7 离职员工调岗')
    await api.call(ADMIN, 'delete', `/admin/hr/transfer/remove/${transferDraft.id}`)

    // 离职原因不存在或已停用：草稿可存，提交时 201。
    const loose = await createLooseArchive('api-hr-reason')
    const resignDraft = await api.call<ResignRecord>(ADMIN, 'post', '/admin/hr/resign/save', {
      employeeId: loose.employeeId,
      leaveDate: '2026-08-01',
      reasonCode: 'no-such-reason',
    })
    const badReason = await api.envelope(
      ADMIN,
      'post',
      `/admin/hr/resign/${resignDraft.id}/submit`,
      { idempotencyKey: newKey('j7-reason') },
    )
    expectCodeAndMessage(badReason.body, 201, '离职原因不存在或已停用', 'J7 原因字典')

    // 离职日期缺失由 Bean Validation 拦下。
    const noDate = await api.envelope(ADMIN, 'post', '/admin/hr/resign/save', {
      employeeId: loose.employeeId,
      reasonCode: '1',
    })
    expectCodeAndMessage(noDate.body, 201, '离职日期不能为空', 'J7 缺离职日期')

    await api.call(ADMIN, 'delete', `/admin/hr/resign/remove/${resignDraft.id}`)
    await api.call(ADMIN, 'delete', `/admin/hr/employee/remove/${loose.employeeId}`)
  })

  test('J8 五档数据范围：仅本人档看不到也不可写他人档案（201），列表空集', async () => {
    const menus = flattenMenus(
      await api.call<MenuRecord[]>(ADMIN, 'get', '/admin/system/sysMenu/findNodes'),
    )
    const employeePage = menus.find((menu) => menu.path === '/business/hr/employee')
    const contractPage = menus.find((menu) => menu.path === '/business/hr/contract')
    const changePage = menus.find((menu) => menu.path === '/business/hr/change')
    const transferButton = menus.find((menu) => menu.perms === 'hr:employee:transfer')
    expect(employeePage, '演示种子应有员工档案页').toBeTruthy()
    expect(contractPage).toBeTruthy()
    expect(changePage).toBeTruthy()
    expect(transferButton).toBeTruthy()

    const role = await createRole(api, unique('api-hr-scope'), 5)
    const scoped = await createUser(api, unique('api-hr-scoped'))
    try {
      await assignMenus(api, role.id, [
        (employeePage as MenuRecord).id,
        (contractPage as MenuRecord).id,
        (changePage as MenuRecord).id,
        (transferButton as MenuRecord).id,
      ])
      await assignRoles(api, scoped.id, [role.id])

      const list = await api.call<PageResult<EmployeeRecord>>(
        scoped.username,
        'get',
        '/admin/hr/employee/1/10',
      )
      expect(list.total, '仅本人范围且本人无档案 → 空列表').toBe(0)

      const read = await api.envelope(
        scoped.username,
        'get',
        `/admin/hr/employee/get/${resignedEmployeeId}`,
      )
      expectCodeAndMessage(read.body, 201, '员工档案不存在', 'J8 读他人档案')

      const write = await api.envelope(scoped.username, 'post', '/admin/hr/transfer/save', {
        employeeId: resignedEmployeeId,
        newDeptId: demoDeptId,
        newPostId: primaryPostId,
        effectiveDate: '2026-08-01',
      })
      expectCodeAndMessage(write.body, 201, '员工档案不存在', 'J8 写他人档案')

      const contracts = await api.call<PageResult<ContractRecord>>(
        scoped.username,
        'get',
        '/admin/hr/contract/1/10',
      )
      expect(contracts.total).toBe(0)

      const changes = await api.call<PageResult<ChangeRecord>>(
        scoped.username,
        'get',
        '/admin/hr/change/1/10',
      )
      expect(changes.total).toBe(0)
    } finally {
      await deleteUser(api, scoped.id)
      await deleteRole(api, role.id)
    }
  })

  test('J9 合同与台账筛选：派生状态 / 类型筛选 / 无授予 205', async () => {
    const expiring = await api.call<PageResult<ContractRecord>>(
      ADMIN,
      'get',
      '/admin/hr/contract/1/50?status=5',
    )
    expect(expiring.total).toBeGreaterThanOrEqual(1)

    const transferred = await api.call<PageResult<ChangeRecord>>(
      ADMIN,
      'get',
      '/admin/hr/change/1/50?changeType=2',
    )
    expect(transferred.records.every((record) => record.changeType === 2)).toBe(true)

    const byKeyword = await api.call<PageResult<ChangeRecord>>(
      ADMIN,
      'get',
      `/admin/hr/change/1/20?keyword=${encodeURIComponent(resignedEmployeeName)}`,
    )
    expect(byKeyword.records.some((record) => record.employeeId === resignedEmployeeId)).toBe(true)

    expect(await api.code(PLAIN_USER, 'get', '/admin/hr/contract/1/10')).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', `/admin/hr/transfer/by-employee/1`)).toBe(205)
    expect(await api.code(PLAIN_USER, 'get', `/admin/hr/resign/by-employee/1`)).toBe(205)

    // 业务模板不出现在通用「发起审批」列表（ADR 0066：业务单据请从业务页发起）。
    const startable = await api.call<{ processTemplateList?: { name: string }[] }[]>(
      ADMIN,
      'get',
      '/admin/process/findStartable',
    )
    const names = startable.flatMap((group) =>
      (group.processTemplateList ?? []).map((template) => template.name),
    )
    expect(names, '人事业务模板不应出现在通用发起页').not.toContain('演示调岗审批')
    expect(names).not.toContain('演示离职审批')
  })
})
