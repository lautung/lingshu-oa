import { describe, expect, it } from 'vitest'

import {
  ATTENDANCE_TEST_USER_PREFIX,
  createDisposableAttendanceUser,
  findFreeWorkday,
  pickFreeWorkday,
  type AttendanceApiClient,
} from '../../helpers/attendance-fixture'

/**
 * 考勤 e2e/API 共享夹具（#531）的无栈单测：空闲工作日选择与一次性测试用户生命周期
 * 不依赖真实 Compose 栈即可验证，避免只有真栈跑起来才能发现造数逻辑退化。
 */

const DAYS = [
  { date: '2026-12-01', workday: true },
  { date: '2026-12-02', workday: true },
  { date: '2026-12-03', workday: true },
  { date: '2026-12-04', workday: false },
  { date: '2026-12-05', workday: true },
]

describe('考勤测试数据生命周期', () => {
  it('选空闲工作日时跳过非工作日、有效请假与 excludeDate', () => {
    const leaves = [
      { startDate: '2026-12-01', endDate: '2026-12-01', status: 2 },
      { startDate: '2026-12-02', endDate: '2026-12-02', status: 1 },
      // 已撤回/已拒绝不算覆盖，不能把日期误判为占用。
      { startDate: '2026-12-03', endDate: '2026-12-03', status: 3 },
    ]

    expect(
      pickFreeWorkday(DAYS, leaves, {
        viewer: 'alice',
        month: '2026-12',
        excludeDate: '2026-12-03',
      }),
    ).toBe('2026-12-05')
    expect(
      pickFreeWorkday(DAYS, leaves, {
        viewer: 'alice',
        month: '2026-12',
        excludeDate: '2026-12-05',
      }),
    ).toBe('2026-12-03')
  })

  it('空闲工作日耗尽时给出明确可恢复路径而不是隐式失败', () => {
    const leaves = DAYS.filter((day) => day.workday).map((day) => ({
      startDate: day.date,
      endDate: day.date,
      status: 2,
    }))

    expect(() =>
      pickFreeWorkday(DAYS, leaves, {
        viewer: 'alice',
        month: '2026-12',
        excludeDate: '2026-12-05',
      }),
    ).toThrow(/当月（2026-12）没有空闲工作日可用：alice/)
    expect(() =>
      pickFreeWorkday(DAYS, leaves, {
        viewer: 'alice',
        month: '2026-12',
        excludeDate: '2026-12-05',
      }),
    ).toThrow(/\.\/scripts\/test-round\.sh fast/)
    expect(() =>
      pickFreeWorkday(DAYS, leaves, {
        viewer: 'alice',
        month: '2026-12',
        excludeDate: '2026-12-05',
      }),
    ).toThrow(/docker compose down --volumes --remove-orphans/)
  })

  it('findFreeWorkday 从当月记录与本人请假接口取数', async () => {
    const calls: string[] = []
    const client: AttendanceApiClient = {
      async call<T>(_user: string, method: string, path: string): Promise<T> {
        calls.push(`${method} ${path}`)
        if (path === '/admin/attendance/my/today') {
          return { date: '2026-12-05' } as T
        }
        if (path === '/admin/attendance/my/records?month=2026-12') {
          return { days: DAYS } as T
        }
        if (path === '/admin/attendance/my/leave/1/200') {
          return {
            records: [{ startDate: '2026-12-01', endDate: '2026-12-01', status: 2 }],
          } as T
        }
        throw new Error(`unexpected ${method} ${path}`)
      },
    }

    expect(await findFreeWorkday(client, 'alice', '2026-12-05')).toBe('2026-12-02')
    expect(calls).toEqual([
      'get /admin/attendance/my/today',
      'get /admin/attendance/my/records?month=2026-12',
      'get /admin/attendance/my/leave/1/200',
    ])
  })

  it('一次性测试用户带部门入组、清理时恢复成员并软删账号', async () => {
    const fake = createFakeApi()

    const fixture = await createDisposableAttendanceUser(fake.api)

    expect(fixture.username.startsWith(ATTENDANCE_TEST_USER_PREFIX)).toBe(true)
    expect(fixture.username.length).toBeLessThanOrEqual(20)
    expect(fixture.deptId).toBe(7)
    expect(fake.state.members.map((member) => member.userId)).toEqual([11, fixture.userId])
    expect(fake.state.users.find((user) => user.id === fixture.userId)?.deptId).toBe(7)

    await fixture.cleanup()
    expect(fake.state.members.map((member) => member.userId)).toEqual([11])
    expect(fake.state.users.find((user) => user.id === fixture.userId)?.isDeleted).toBe(true)

    // 幂等：重复清理不重复发请求、不因已删除账号翻红。
    const callsBefore = fake.calls.length
    await fixture.cleanup()
    expect(fake.calls.length).toBe(callsBefore)
  })

  it('入组失败时清理已创建的临时账号', async () => {
    const fake = createFakeApi({ failGroupUpdate: true })

    await expect(createDisposableAttendanceUser(fake.api)).rejects.toThrow('入组失败')
    expect(fake.state.users).toHaveLength(1)
    expect(fake.state.users[0].isDeleted).toBe(true)
    expect(fake.state.members.map((member) => member.userId)).toEqual([11])
  })
})

interface FakeState {
  members: { userId: number; username: string }[]
  users: { id: number; username: string; deptId?: number; isDeleted?: boolean }[]
}

function createFakeApi(options: { failGroupUpdate?: boolean } = {}) {
  const state: FakeState = {
    members: [{ userId: 11, username: 'alice' }],
    users: [],
  }
  let nextUserId = 100
  let groupUpdateAttempts = 0
  const calls: { user: string; method: string; path: string; data?: unknown }[] = []

  const api: AttendanceApiClient = {
    async call<T>(
      user: string,
      method: 'get' | 'post' | 'put' | 'delete',
      path: string,
      data?: unknown,
    ): Promise<T> {
      calls.push({ user, method, path, data })
      if (method === 'get' && path === '/admin/system/sysDept/findTree') {
        return [{ id: 7, name: '演示部门', children: [] }] as T
      }
      if (method === 'get' && path.startsWith('/admin/attendance/group/1/50')) {
        return {
          records: [{ id: 3, name: '演示考勤组' }],
          total: 1,
        } as T
      }
      if (method === 'get' && path === '/admin/attendance/group/3/members') {
        return state.members.map((member, index) => ({
          id: index + 1,
          ...member,
        })) as T
      }
      if (method === 'post' && path === '/admin/system/sysUser/save') {
        const body = data as { username: string; deptId?: number }
        state.users.push({
          id: nextUserId++,
          username: body.username,
          deptId: body.deptId,
        })
        return undefined as T
      }
      if (method === 'get' && path.startsWith('/admin/system/sysUser/1/50')) {
        const keyword = decodeURIComponent(
          new URL(path, 'http://localhost').searchParams.get('keyword') ?? '',
        )
        return {
          records: state.users
            .filter((user) => !user.isDeleted && user.username.includes(keyword))
            .map((user) => ({ id: user.id, username: user.username })),
        } as T
      }
      if (method === 'put' && path === '/admin/attendance/group/update') {
        groupUpdateAttempts += 1
        if (options.failGroupUpdate && groupUpdateAttempts === 1) {
          throw new Error('入组失败')
        }
        const body = data as { id: number; memberUserIds: number[] }
        state.members = body.memberUserIds.map((userId) => ({
          userId,
          username: userId === 11 ? 'alice' : `att-${userId}`,
        }))
        return undefined as T
      }
      if (method === 'delete' && path.startsWith('/admin/system/sysUser/remove/')) {
        const id = Number(path.split('/').pop())
        const user = state.users.find((candidate) => candidate.id === id)
        if (user) {
          user.isDeleted = true
          user.username = ''
        }
        return undefined as T
      }
      throw new Error(`unexpected ${method} ${path}`)
    },
  }

  return { api, state, calls }
}
