import { randomBytes } from 'node:crypto'

/**
 * 考勤 e2e/API 用例共享的数据生命周期夹具（#531）。
 *
 * 考勤用例每轮都会创建请假单并覆盖一个工作日：如果一直用演示账号 alice，
 * 当月空闲工作日会被多轮运行耗尽，余额也会被反复扣减。这里统一提供：
 *
 * 1. 空闲工作日选择（纯函数 + API 取数），耗尽时给出可恢复的明确报错；
 * 2. 按运行唯一标识创建一次性测试用户：放入演示部门、临时加入演示考勤组，
 *    用例结束后移出考勤组并软删账号，不占用 alice 的日期与余额。
 *
 * 放在共享目录供 p0-11 / p0-12 / i-attendance 共用，避免三处造数逻辑漂移。
 */

export const DEMO_ATTENDANCE_DEPT = '演示部门'
export const DEMO_ATTENDANCE_GROUP = '演示考勤组'
export const ATTENDANCE_TEST_USER_PREFIX = 'attst'
export const ATTENDANCE_TEST_PASSWORD = '111111'

export type AttendanceApiMethod = 'get' | 'post' | 'put' | 'delete'

/** Oracle 与 Api 的 call 签名一致，共享夹具只依赖这一条最小接口。 */
export interface AttendanceApiClient {
  call<T>(user: string, method: AttendanceApiMethod, path: string, data?: unknown): Promise<T>
}

export interface AttendanceDayLike {
  date: string
  workday: boolean
}

export interface AttendanceLeaveLike {
  startDate: string
  endDate: string
  status: number
}

export interface DisposableAttendanceUser {
  username: string
  name: string
  userId: number
  deptId: number
  groupId: number
  cleanup(): Promise<void>
}

interface DeptNode {
  id: number
  name: string
  children?: DeptNode[]
}

interface GroupRecord {
  id: number
  name: string
}

interface GroupMemberRecord {
  userId: number
  username?: string
  name?: string
}

interface UserRecord {
  id: number
  username: string
}

export function monthOf(date: string): string {
  return date.slice(0, 7)
}

/**
 * 从当月逐日记录中选一个未被本人有效请假（审批中/已通过）覆盖的工作日。
 * excludeDate 用于把「今天」留给打卡路径。选不到时抛出带恢复命令的明确错误，
 * 避免测试在后续提交时以「余额不足/日期重叠」等隐式失败收场。
 */
export function pickFreeWorkday(
  days: readonly AttendanceDayLike[],
  leaves: readonly AttendanceLeaveLike[],
  options: { viewer: string; month: string; excludeDate?: string },
): string {
  const active = leaves.filter((record) => record.status === 1 || record.status === 2)
  const covered = (date: string): boolean =>
    active.some((record) => record.startDate <= date && record.endDate >= date)
  const candidate = days.find(
    (day) => day.workday && day.date !== options.excludeDate && !covered(day.date),
  )
  if (!candidate) {
    throw new Error(
      `当月（${options.month}）没有空闲工作日可用：${options.viewer} 的工作日都已被请假覆盖` +
        '（多为多轮测试残留）。恢复方式：重跑 ./scripts/test-round.sh fast（复用卷前会重置考勤测试数据），' +
        '或彻底重置演示栈：docker compose down --volumes --remove-orphans && ' +
        'docker compose up -d --build --wait。',
    )
  }
  return candidate.date
}

/** 走本人考勤接口取当月记录与请假单，选出可用的空闲工作日。 */
export async function findFreeWorkday(
  client: AttendanceApiClient,
  viewer: string,
  excludeDate?: string,
): Promise<string> {
  const today = await client.call<{ date: string }>(viewer, 'get', '/admin/attendance/my/today')
  const month = monthOf(today.date)
  const records = await client.call<{ days: AttendanceDayLike[] }>(
    viewer,
    'get',
    `/admin/attendance/my/records?month=${month}`,
  )
  const leaves = await client.call<{ records: AttendanceLeaveLike[] }>(
    viewer,
    'get',
    '/admin/attendance/my/leave/1/200',
  )
  return pickFreeWorkday(records.days, leaves.records ?? [], {
    viewer,
    month,
    excludeDate,
  })
}

function disposableUsername(): string {
  // 用户名上限 20：attst + 时间戳(8) + 随机(6) 控制在 20 以内。
  // 用密码学随机源而不是 Math.random：用户名会落库，CodeQL 不区分测试与生产。
  const time = Date.now().toString(36).slice(-8)
  const random = randomBytes(3).toString('hex')
  return `${ATTENDANCE_TEST_USER_PREFIX}${time}${random}`.slice(0, 20)
}

function findDeptId(nodes: readonly DeptNode[]): number | undefined {
  for (const node of nodes) {
    if (node.name === DEMO_ATTENDANCE_DEPT) return node.id
    if (node.children?.length) {
      const nested = findDeptId(node.children)
      if (nested !== undefined) return nested
    }
  }
  return undefined
}

/**
 * 创建一次性考勤测试用户：按运行唯一标识命名、挂演示部门并临时加入演示考勤组。
 * 返回的 cleanup 会移出考勤组（保留其他成员）并软删账号；清理幂等。
 */
export async function createDisposableAttendanceUser(
  client: AttendanceApiClient,
  options: { admin?: string; password?: string; name?: string } = {},
): Promise<DisposableAttendanceUser> {
  const admin = options.admin ?? 'admin'
  const password = options.password ?? ATTENDANCE_TEST_PASSWORD
  const username = disposableUsername()
  const name = options.name ?? username

  const tree = await client.call<DeptNode[]>(admin, 'get', '/admin/system/sysDept/findTree')
  const deptId = findDeptId(tree)
  if (deptId === undefined) throw new Error('演示种子缺少演示部门')

  const groups = await client.call<{ records: GroupRecord[] }>(
    admin,
    'get',
    `/admin/attendance/group/1/50?name=${encodeURIComponent(DEMO_ATTENDANCE_GROUP)}`,
  )
  const group = groups.records.find((record) => record.name === DEMO_ATTENDANCE_GROUP)
  if (!group) throw new Error('演示种子缺少演示考勤组')
  const members = await client.call<GroupMemberRecord[]>(
    admin,
    'get',
    `/admin/attendance/group/${group.id}/members`,
  )
  const existingMemberIds = members.map((member) => member.userId)

  await client.call(admin, 'post', '/admin/system/sysUser/save', {
    username,
    name,
    password,
    phone: '',
    status: 1,
    deptId,
  })
  const page = await client.call<{ records: UserRecord[] }>(
    admin,
    'get',
    `/admin/system/sysUser/1/50?keyword=${encodeURIComponent(username)}`,
  )
  const created = page.records.find((record) => record.username === username)
  if (!created) throw new Error(`创建后列表里找不到考勤测试用户 ${username}`)

  try {
    await client.call(admin, 'put', '/admin/attendance/group/update', {
      id: group.id,
      memberUserIds: [...existingMemberIds, created.id],
    })
  } catch (error) {
    // 入组失败不留下半个临时账号。
    await client.call(admin, 'delete', `/admin/system/sysUser/remove/${created.id}`)
    throw error
  }

  let cleaned = false
  return {
    username,
    name,
    userId: created.id,
    deptId,
    groupId: group.id,
    async cleanup(): Promise<void> {
      if (cleaned) return
      cleaned = true
      try {
        const current = await client.call<GroupMemberRecord[]>(
          admin,
          'get',
          `/admin/attendance/group/${group.id}/members`,
        )
        if (current.some((member) => member.userId === created.id)) {
          const remaining = current
            .map((member) => member.userId)
            .filter((userId) => userId !== created.id)
          await client.call(admin, 'put', '/admin/attendance/group/update', {
            id: group.id,
            memberUserIds: remaining,
          })
        }
      } finally {
        await client.call(admin, 'delete', `/admin/system/sysUser/remove/${created.id}`)
      }
    },
  }
}
