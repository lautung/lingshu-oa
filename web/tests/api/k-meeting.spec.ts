import { test, expect, type APIRequestContext } from '@playwright/test'

import { businessDayText, businessToday } from '../helpers/business-date'
import { randomToken } from '../e2e-stack/helpers/stack'
import {
  ADMIN,
  ALICE,
  Api,
  BOB,
  CAROL,
  PLAIN_USER,
  assignMenus,
  assignRoles,
  createRole,
  createUser,
  deleteRole,
  deleteUser,
  expectCode,
  expectCodeAndMessage,
  flattenMenus,
  unique,
  type MenuRecord,
  type PageResult,
  type ProcessRecord,
} from './helpers/api'

/**
 * K 日程会议（#392，ADR 0080）：会议室、预约与日程三组端点的接口契约。
 *
 * 覆盖：会议室 CRUD 与命名 201（名称存活唯一、开放时段成对有序）、停用后拒绝新预约但保留既有预约、
 * 有历史预约禁删；预约时段校验与半开区间判重、免审直入已生效、需审审批中即占坑、审批三态回调与
 * 同单重提、主动取消、时间轴主题脱敏、台账五档 DataScope 与强制取消边界（审批中一律 201）；
 * 日程全天/跨天规范化、受邀三态与改期重置、三档可见性与同事忙闲脱敏、纪要写权、
 * 日程+预约同事务联动与审批中拦截改期；以及 401/404/405 容器语义与 205 无授予。
 *
 * 造数全部用 `unique()`/`randomToken()` 命名，不碰演示种子里的两间会议室（「有过预约只能停用」，
 * 删不掉会留在库里）；fresh volume 由整轮脚本保证。
 */

interface UserBrief {
  id: number
  username: string
  name?: string
}

interface RoomRecord {
  id: number
  name: string
  location?: string | null
  capacity: number
  equipment?: string | null
  openStart?: string | null
  openEnd?: string | null
  needApproval: number
  status: number
  hasBookings?: boolean
}

interface BookingRecord {
  id: number
  roomId: number
  roomName?: string | null
  eventId?: number | null
  applicantUserId: number
  applicantName?: string | null
  deptName?: string | null
  subject?: string
  displaySubject?: string
  startTime: string
  endTime: string
  status: number
  finished?: boolean
  cancelReason?: string | null
  latestApproval?: { processId: number; status: number } | null
}

interface SlotRecord {
  id: number
  applicantUserId: number
  applicantName?: string
  startTime: string
  endTime: string
  status: number
  subject?: string
  mine?: boolean
}

interface TimelineRecord {
  date: string
  rooms: {
    roomId: number
    roomName: string
    status: number
    capacity: number
    needApproval: number
    slots: SlotRecord[]
  }[]
}

interface EventRecord {
  id: number
  title: string
  organizerUserId: number
  organizerName?: string | null
  startTime: string
  endTime: string
  allDay: number
  visibility: number
  status: number
  summary?: string | null
  attendees?: { userId: number; displayName?: string; responseStatus: number }[]
  myResponse?: number | null
  canEdit?: boolean
  canEditMinutes?: boolean
  linkedBooking?: { id: number; roomId: number; roomName?: string; status: number } | null
}

interface FreeBusyRecord {
  userId: number
  displayName?: string
  busy: {
    eventId: number
    startTime: string
    endTime: string
    allDay: number
    title?: string | null
  }[]
}

interface TodayRecord {
  date: string
  events: EventRecord[]
  pendingInvites: EventRecord[]
}

let context: APIRequestContext
let api: Api
let aliceId = 0
let bobId = 0
let carolId = 0

interface RoomOptions {
  name?: string
  needApproval?: number
  openStart?: string
  openEnd?: string
}

/** 建一间测试会议室；名字由调用方给或随机生成，返回列表里的行（含 id 与派生字段）。 */
async function createRoom(options: RoomOptions = {}): Promise<RoomRecord> {
  const name = options.name ?? `测试会议室${randomToken(6)}`
  const body: Record<string, unknown> = {
    name,
    capacity: 8,
    needApproval: options.needApproval ?? 0,
  }
  if (options.openStart) body.openStart = options.openStart
  if (options.openEnd) body.openEnd = options.openEnd
  await api.call(ADMIN, 'post', '/admin/schedule/rooms/save', body)
  const rooms = await api.call<RoomRecord[]>(ADMIN, 'get', '/admin/schedule/rooms')
  const found = rooms.find((room) => room.name === name)
  if (!found) throw new Error(`创建后会议室列表里找不到 ${name}`)
  return found
}

interface BookingOptions {
  roomId: number
  subject: string
  startTime: string
  endTime: string
  eventId?: number
}

function bookingBody(options: BookingOptions): Record<string, unknown> {
  return {
    roomId: options.roomId,
    subject: options.subject,
    startTime: options.startTime,
    endTime: options.endTime,
    idempotencyKey: `k392-${randomToken(10)}`,
    ...(options.eventId === undefined ? {} : { eventId: options.eventId }),
  }
}

async function createBooking(user: string, options: BookingOptions): Promise<BookingRecord> {
  return api.call<BookingRecord>(user, 'post', '/admin/schedule/my/bookings', bookingBody(options))
}

/** 审批一条会议室预约：按摘要里的「预约单号」认出审批行，再由 bob 通过或拒绝。 */
async function decideBooking(bookingId: number, status: number): Promise<void> {
  let target: ProcessRecord | undefined
  for (let page = 1; page <= 20; page += 1) {
    const result = await api.call<PageResult<ProcessRecord>>(
      BOB,
      'get',
      `/admin/process/findPending/${page}/100`,
    )
    // formValues 是 JSON 串（换行已转义）；加「后面不是数字」的边界，避免 31 命中 310。
    const pattern = new RegExp(`预约单号：${bookingId}(?!\\d)`)
    target = result.records.find((record) => pattern.test(record.formValues ?? ''))
    if (target) break
    if (page * 100 >= result.total) break
  }
  if (!target?.taskId) throw new Error(`bob 的待处理里找不到预约 ${bookingId} 的审批`)
  await api.call(BOB, 'post', '/admin/process/approve', {
    processId: target.id,
    taskId: target.taskId,
    status,
    description: 'K392 审批',
  })
}

async function myBooking(id: number): Promise<BookingRecord | undefined> {
  const list = await api.call<BookingRecord[]>(ALICE, 'get', '/admin/schedule/my/bookings')
  return list.find((booking) => booking.id === id)
}

test.beforeAll(async ({ playwright }) => {
  context = await playwright.request.newContext()
  api = new Api(context)

  const page = await api.call<PageResult<UserBrief>>(ADMIN, 'get', '/admin/system/sysUser/1/100')
  const byUsername = new Map(page.records.map((record) => [record.username, record]))
  const alice = byUsername.get('alice')
  const bob = byUsername.get('bob')
  const carol = byUsername.get('carol')
  if (!alice || !bob || !carol) throw new Error('演示种子缺少 alice/bob/carol')
  aliceId = alice.id
  bobId = bob.id
  carolId = carol.id

  // 演示种子必须已经发布会议室预约模板：需审批的会议室要用它起审批。
  const rooms = await api.call<RoomRecord[]>(ADMIN, 'get', '/admin/schedule/rooms')
  if (!rooms.some((room) => room.name === '302 大会议室' && room.needApproval === 1)) {
    throw new Error('演示种子缺少需审批的「302 大会议室」：确认 V148 已执行且模板已发布')
  }
})

test.afterAll(async () => {
  await context.dispose()
})

test.describe.serial('K 日程会议', () => {
  test('K1 认证与容器语义：401 / 404 / 405 / 无授予 205', async () => {
    const anonymous = await api.anonymous('get', '/admin/schedule/my/bookings')
    expect(anonymous.status).toBe(401)
    expect(anonymous.body.code).toBe(208)

    const anonymousRoom = await api.anonymous('get', '/admin/schedule/rooms')
    expect(anonymousRoom.status).toBe(401)

    const missing = await api.envelope(ADMIN, 'get', '/admin/schedule/no-such-endpoint')
    expect(missing.status, '未知路径是容器级 404').toBe(404)
    expect(missing.body.code).toBe(201)

    const wrongMethod = await api.envelope(ADMIN, 'get', '/admin/schedule/rooms/save')
    expect(wrongMethod.status, 'POST-only 端点上的 GET 是容器级 405').toBe(405)

    // 无会议室页授予：读被 205 拒绝。
    const deniedRoom = await api.envelope(PLAIN_USER, 'get', '/admin/schedule/rooms')
    expectCode(deniedRoom.body, 205, '无授予读会议室')
    const deniedLedger = await api.envelope(PLAIN_USER, 'get', '/admin/schedule/bookings/1/10')
    expectCode(deniedLedger.body, 205, '无授予读预约台账')

    // 办事端点登录即有，不套后台授予。
    const myBookings = await api.envelope(PLAIN_USER, 'get', '/admin/schedule/my/bookings')
    expectCode(myBookings.body, 200, '办事我的预约登录即有')
  })

  test('K2 会议室：命名 201 / 编辑 / 未预约可删 / 有历史只能停用', async () => {
    const room = await createRoom()
    expect(room.needApproval).toBe(0)
    expect(room.status).toBe(1)

    // 名称存活唯一（trim 后比较）。
    await expectCodeAndMessage(
      (
        await api.envelope(ADMIN, 'post', '/admin/schedule/rooms/save', {
          name: ` ${room.name} `,
          capacity: 4,
          needApproval: 0,
        })
      ).body,
      201,
      '会议室名称已存在',
    )

    await expectCodeAndMessage(
      (
        await api.envelope(ADMIN, 'post', '/admin/schedule/rooms/save', {
          name: `测试半开放${randomToken(6)}`,
          capacity: 4,
          needApproval: 0,
          openStart: '09:00',
        })
      ).body,
      201,
      '开放时段必须成对填写或都留空',
    )

    await expectCodeAndMessage(
      (
        await api.envelope(ADMIN, 'post', '/admin/schedule/rooms/save', {
          name: `测试倒置${randomToken(6)}`,
          capacity: 4,
          needApproval: 0,
          openStart: '18:00',
          openEnd: '09:00',
        })
      ).body,
      201,
      '开放结束时刻必须晚于开始时刻',
    )

    // 容纳人数 @Positive（ADR 0034：校验先于 gate，201）。
    const badCapacity = await api.envelope(ADMIN, 'post', '/admin/schedule/rooms/save', {
      name: `测试零容量${randomToken(6)}`,
      capacity: 0,
      needApproval: 0,
    })
    expectCode(badCapacity.body, 201, '零容量')

    // 编辑：改名 + 开放时段 + 转需审批。
    const renamed = `${room.name}改`
    const updated = await api.call<RoomRecord>(ADMIN, 'put', '/admin/schedule/rooms/update', {
      id: room.id,
      name: renamed,
      capacity: 10,
      needApproval: 1,
      openStart: '08:30',
      openEnd: '19:00',
    })
    expect(updated).toMatchObject({
      name: renamed,
      capacity: 10,
      needApproval: 1,
      openStart: '08:30:00',
      openEnd: '19:00:00',
    })

    // 从未被预约过的会议室允许删除。
    const unused = await createRoom()
    await api.call(ADMIN, 'delete', `/admin/schedule/rooms/remove/${unused.id}`)
    const afterRemove = await api.call<RoomRecord[]>(ADMIN, 'get', '/admin/schedule/rooms')
    expect(
      afterRemove.some((item) => item.id === unused.id),
      '未预约过的会议室删掉了',
    ).toBe(false)

    // 有过预约：删除 201，只能停用；停用后拒绝新预约，但既有占用仍在时间轴。
    const used = await createRoom()
    await createBooking(ALICE, {
      roomId: used.id,
      subject: `K392历史${randomToken(6)}`,
      startTime: `${businessDayText(1)}T10:00:00`,
      endTime: `${businessDayText(1)}T11:00:00`,
    })
    await expectCodeAndMessage(
      (await api.envelope(ADMIN, 'delete', `/admin/schedule/rooms/remove/${used.id}`)).body,
      201,
      '该会议室已有预约记录，只能停用，不能删除',
    )
    const disabled = await api.call<RoomRecord>(
      ADMIN,
      'post',
      `/admin/schedule/rooms/${used.id}/status/0`,
    )
    expect(disabled.status).toBe(0)

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: used.id,
            subject: `K392停用后${randomToken(6)}`,
            startTime: `${businessDayText(2)}T10:00:00`,
            endTime: `${businessDayText(2)}T11:00:00`,
          }),
        })
      ).body,
      201,
      '会议室已停用，不能预约',
    )

    const timeline = await api.call<TimelineRecord>(
      ALICE,
      'get',
      `/admin/schedule/my/timeline?date=${businessDayText(1)}`,
    )
    const stoppedLine = timeline.rooms.find((line) => line.roomId === used.id)
    expect(stoppedLine, '停用会议室的既有占用仍展示').toBeTruthy()
    expect(stoppedLine?.status).toBe(0)
    expect(stoppedLine?.slots.length).toBeGreaterThan(0)

    // 启用下拉只给启用的会议室。
    const enabled = await api.call<RoomRecord[]>(ADMIN, 'get', '/admin/schedule/rooms/enabled')
    expect(
      enabled.some((item) => item.id === used.id),
      '停用会议室不在启用下拉里',
    ).toBe(false)
  })

  test('K3 预约时段校验：跨天 / 倒置 / 过去 / 超出开放时段 / 无提交标识', async () => {
    const room = await createRoom({ openStart: '09:00', openEnd: '18:00' })

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392跨天${randomToken(6)}`,
            startTime: `${businessDayText(1)}T22:00:00`,
            endTime: `${businessDayText(2)}T02:00:00`,
          }),
        })
      ).body,
      201,
      '单次预约必须在同一自然日内',
    )

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392倒置${randomToken(6)}`,
            startTime: `${businessDayText(1)}T11:00:00`,
            endTime: `${businessDayText(1)}T10:00:00`,
          }),
        })
      ).body,
      201,
      '结束时间必须晚于开始时间',
    )

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392过去${randomToken(6)}`,
            startTime: `${businessDayText(-1)}T10:00:00`,
            endTime: `${businessDayText(-1)}T11:00:00`,
          }),
        })
      ).body,
      201,
      '开始时间不能早于当前时间',
    )

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392超开放${randomToken(6)}`,
            startTime: `${businessDayText(1)}T08:00:00`,
            endTime: `${businessDayText(1)}T09:30:00`,
          }),
        })
      ).body,
      201,
      '预约时段必须落在会议室开放时段内',
    )

    // 业务单据的提交键必填（ADR 0067）。
    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings', {
          roomId: room.id,
          subject: `K392无键${randomToken(6)}`,
          startTime: `${businessDayText(1)}T10:00:00`,
          endTime: `${businessDayText(1)}T11:00:00`,
          idempotencyKey: '   ',
        })
      ).body,
      201,
      '提交标识不能为空',
    )
  })

  test('K4 半开区间判重：相邻不冲突，重叠 201，异室互不影响', async () => {
    const room = await createRoom()

    const first = await createBooking(ALICE, {
      roomId: room.id,
      subject: `K392首段${randomToken(6)}`,
      startTime: `${businessDayText(1)}T10:00:00`,
      endTime: `${businessDayText(1)}T11:00:00`,
    })
    expect(first.status).toBe(2)

    // [10:00, 11:00) 与 [11:00, 12:00) 不冲突。
    const adjacent = await createBooking(BOB, {
      roomId: room.id,
      subject: `K392相邻${randomToken(6)}`,
      startTime: `${businessDayText(1)}T11:00:00`,
      endTime: `${businessDayText(1)}T12:00:00`,
    })
    expect(adjacent.status).toBe(2)

    await expectCodeAndMessage(
      (
        await api.envelope(BOB, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392重叠${randomToken(6)}`,
            startTime: `${businessDayText(1)}T10:30:00`,
            endTime: `${businessDayText(1)}T11:30:00`,
          }),
        })
      ).body,
      201,
      '该时段已被占用',
    )

    const otherRoom = await createRoom()
    const elsewhere = await createBooking(BOB, {
      roomId: otherRoom.id,
      subject: `K392他室${randomToken(6)}`,
      startTime: `${businessDayText(1)}T10:00:00`,
      endTime: `${businessDayText(1)}T11:00:00`,
    })
    expect(elsewhere.status).toBe(2)
  })

  test('K5 审批闭环：审批中占坑 → 拒绝 → 同单重提 → 通过 → 主动取消后不可重提', async () => {
    const room = await createRoom({ name: `测试审批室${randomToken(6)}`, needApproval: 1 })

    const submitted = await createBooking(ALICE, {
      roomId: room.id,
      subject: `K392审批中${randomToken(6)}`,
      startTime: `${businessDayText(3)}T10:00:00`,
      endTime: `${businessDayText(3)}T11:00:00`,
    })
    expect(submitted.status, '需审批：提交即入审批中').toBe(1)

    // 审批中即计入占用集合。
    await expectCodeAndMessage(
      (
        await api.envelope(BOB, 'post', '/admin/schedule/my/bookings', {
          ...bookingBody({
            roomId: room.id,
            subject: `K392抢坑${randomToken(6)}`,
            startTime: `${businessDayText(3)}T10:30:00`,
            endTime: `${businessDayText(3)}T11:30:00`,
          }),
        })
      ).body,
      201,
      '该时段已被占用',
    )

    // 审批中不能由预约人主动取消，也不能被管理员强制取消。
    await expectCodeAndMessage(
      (await api.envelope(ALICE, 'delete', `/admin/schedule/my/bookings/${submitted.id}`)).body,
      201,
      '只有已生效的预约可以由预约人取消',
    )
    await expectCodeAndMessage(
      (
        await api.envelope(ADMIN, 'post', `/admin/schedule/bookings/${submitted.id}/cancel`, {
          reason: 'K392 强制',
        })
      ).body,
      201,
      '审批中的预约请由申请人撤回或审批人拒绝',
    )

    // 拒绝 → 释放时段。
    await decideBooking(submitted.id, -1)
    expect((await myBooking(submitted.id))?.status, '拒绝后 -1').toBe(-1)

    // 同单重提（改时段）。
    const resubmitted = await api.call<BookingRecord>(
      ALICE,
      'post',
      '/admin/schedule/my/bookings/resubmit',
      {
        id: submitted.id,
        roomId: room.id,
        subject: submitted.subject,
        startTime: `${businessDayText(4)}T14:00:00`,
        endTime: `${businessDayText(4)}T15:00:00`,
        idempotencyKey: `k392-resubmit-${randomToken(10)}`,
      },
    )
    expect(resubmitted.status, '重提后重新进入审批中').toBe(1)

    // 通过 → 已生效。
    await decideBooking(submitted.id, 1)
    expect((await myBooking(submitted.id))?.status, '通过后已生效').toBe(2)

    // 已生效可由预约人主动取消（未开始）。
    const canceled = await api.call<BookingRecord>(
      ALICE,
      'delete',
      `/admin/schedule/my/bookings/${submitted.id}`,
    )
    expect(canceled.status, '主动取消置 -3').toBe(-3)

    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/bookings/resubmit', {
          id: submitted.id,
          roomId: room.id,
          subject: submitted.subject,
          startTime: `${businessDayText(5)}T10:00:00`,
          endTime: `${businessDayText(5)}T11:00:00`,
          idempotencyKey: `k392-again-${randomToken(10)}`,
        })
      ).body,
      201,
      '预约当前状态不能重提',
    )
  })

  test('K6 时间轴脱敏：他人只见「已占用」，本人给真实主题', async () => {
    const room = await createRoom()

    const plain = await createBooking(ALICE, {
      roomId: room.id,
      subject: `K392私事${randomToken(6)}`,
      startTime: `${businessDayText(6)}T10:00:00`,
      endTime: `${businessDayText(6)}T11:00:00`,
    })

    const bobTimeline = await api.call<TimelineRecord>(
      BOB,
      'get',
      `/admin/schedule/my/timeline?date=${businessDayText(6)}`,
    )
    const bobSlot = bobTimeline.rooms
      .find((line) => line.roomId === room.id)
      ?.slots.find((slot) => slot.id === plain.id)
    expect(bobSlot?.subject, '他人视角只见占位文案').toBe('已占用')
    expect(bobSlot?.mine).toBe(false)
    expect(bobSlot?.applicantName, '他人视角给预约人姓名').toBeTruthy()

    const aliceTimeline = await api.call<TimelineRecord>(
      ALICE,
      'get',
      `/admin/schedule/my/timeline?date=${businessDayText(6)}`,
    )
    const aliceSlot = aliceTimeline.rooms
      .find((line) => line.roomId === room.id)
      ?.slots.find((slot) => slot.id === plain.id)
    expect(aliceSlot?.subject, '本人视角给真实主题').toBe(plain.subject)
    expect(aliceSlot?.mine).toBe(true)
  })

  test('K7 台账五档数据范围与强制取消边界', async () => {
    const room = await createRoom()
    const booking = await createBooking(ALICE, {
      roomId: room.id,
      subject: `K392台账${randomToken(6)}`,
      startTime: `${businessDayText(7)}T10:00:00`,
      endTime: `${businessDayText(7)}T11:00:00`,
    })

    // admin 是 super_admin（全部范围），能看到。
    const adminLedger = await api.call<PageResult<BookingRecord>>(
      ADMIN,
      'get',
      '/admin/schedule/bookings/1/100',
    )
    expect(adminLedger.records.some((row) => row.id === booking.id)).toBe(true)

    // 强制取消：未开始的已生效 → -3，记录原因。
    const forced = await api.call<BookingRecord>(
      ADMIN,
      'post',
      `/admin/schedule/bookings/${booking.id}/cancel`,
      { reason: 'K392 场地临时占用' },
    )
    expect(forced.status).toBe(-3)
    expect(forced.cancelReason).toContain('K392')

    await expectCodeAndMessage(
      (await api.envelope(ADMIN, 'post', `/admin/schedule/bookings/${booking.id}/cancel`, {})).body,
      201,
      '只有已生效的预约可以强制取消',
    )

    // 仅本人范围（dataScope=5）的角色看不到 alice 的预约，详情同一范围门。
    const roleName = unique('范围角色')
    const role = await createRole(api, roleName, 5)
    const user = await createUser(api, unique('k392scope'))
    const menus = await api.call<MenuRecord[]>(ADMIN, 'get', '/admin/system/sysMenu/findNodes')
    const all = flattenMenus(menus)
    const page = all.find((node) => node.path === '/business/meeting/booking')
    if (!page) throw new Error('菜单里缺少 /business/meeting/booking')
    const button = all.find((node) => node.perms === 'meeting:booking:cancel')
    await assignMenus(api, role.id, [page.id, ...(button ? [button.id] : [])])
    await assignRoles(api, user.id, [role.id])
    api.forget(user.username)

    const scoped = await api.call<PageResult<BookingRecord>>(
      user.username,
      'get',
      '/admin/schedule/bookings/1/100',
    )
    expect(
      scoped.records.some((row) => row.id === booking.id),
      '仅本人范围看不到他人预约',
    ).toBe(false)
    const detail = await api.envelope(
      user.username,
      'get',
      `/admin/schedule/bookings/get/${booking.id}`,
    )
    expectCode(detail.body, 201, '范围外详情')

    await deleteUser(api, user.id)
    await deleteRole(api, role.id)
  })

  test('K8 日程：全天规范化 / 跨天 / 改期重置受邀 / 仅组织者可改', async () => {
    // 全天给「止日」：起日 00:00 到 止日次日 00:00。
    const allDay = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392全天${randomToken(6)}`,
      startTime: `${businessDayText(10)}T09:30:00`,
      endTime: `${businessDayText(10)}T18:00:00`,
      allDay: 1,
      visibility: 1,
    })
    expect(allDay.startTime).toBe(`${businessDayText(10)}T00:00:00`)
    expect(allDay.endTime).toBe(`${businessDayText(11)}T00:00:00`)

    // 跨天全天：止日给次日 00:00 时不再 +1 天。
    const crossDay = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392跨天${randomToken(6)}`,
      startTime: `${businessDayText(10)}T00:00:00`,
      endTime: `${businessDayText(13)}T00:00:00`,
      allDay: 1,
      visibility: 1,
    })
    expect(crossDay.endTime).toBe(`${businessDayText(13)}T00:00:00`)

    // 非全天跨天允许；零时长拒绝。
    const overnight = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392过夜${randomToken(6)}`,
      startTime: `${businessDayText(10)}T22:00:00`,
      endTime: `${businessDayText(11)}T02:00:00`,
      allDay: 0,
      visibility: 1,
    })
    expect(overnight.endTime).toBe(`${businessDayText(11)}T02:00:00`)
    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/events', {
          title: `K392零时长${randomToken(6)}`,
          startTime: `${businessDayText(10)}T10:00:00`,
          endTime: `${businessDayText(10)}T10:00:00`,
          allDay: 0,
          visibility: 1,
        })
      ).body,
      201,
      '结束时间必须晚于开始时间',
    )

    // 受邀三态 + 仅组织者可改 + 改时间整批重置。
    const invite = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392邀请${randomToken(6)}`,
      startTime: `${businessDayText(20)}T10:00:00`,
      endTime: `${businessDayText(20)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      attendeeUserIds: [bobId, carolId],
    })
    expect(invite.attendees?.map((row) => row.responseStatus)).toEqual([0, 0])

    await api.call(BOB, 'post', `/admin/schedule/my/events/${invite.id}/response`, {
      responseStatus: 1,
    })
    await api.call(CAROL, 'post', `/admin/schedule/my/events/${invite.id}/response`, {
      responseStatus: 2,
    })
    let detail = await api.call<EventRecord>(ALICE, 'get', `/admin/schedule/my/events/${invite.id}`)
    expect(
      detail.attendees?.find((row) => row.userId === bobId)?.responseStatus,
      'bob 已接受',
    ).toBe(1)
    expect(
      detail.attendees?.find((row) => row.userId === carolId)?.responseStatus,
      'carol 已拒绝',
    ).toBe(2)

    await expectCodeAndMessage(
      (
        await api.envelope(BOB, 'put', '/admin/schedule/my/events/update', {
          id: invite.id,
          title: 'K392越权',
          startTime: `${businessDayText(20)}T10:00:00`,
          endTime: `${businessDayText(20)}T11:00:00`,
          allDay: 0,
          visibility: 1,
        })
      ).body,
      201,
      '只有组织者可以修改或取消日程',
    )
    // 不在受邀表的旁人不能响应。
    await expectCodeAndMessage(
      (
        await api.envelope(PLAIN_USER, 'post', `/admin/schedule/my/events/${invite.id}/response`, {
          responseStatus: 1,
        })
      ).body,
      201,
      '你不是该日程的受邀人',
    )

    await api.call(ALICE, 'put', '/admin/schedule/my/events/update', {
      id: invite.id,
      title: detail.title,
      startTime: `${businessDayText(21)}T14:00:00`,
      endTime: `${businessDayText(21)}T15:00:00`,
      allDay: 0,
      visibility: 1,
      attendeeUserIds: [bobId, carolId],
    })
    detail = await api.call<EventRecord>(ALICE, 'get', `/admin/schedule/my/events/${invite.id}`)
    expect(
      detail.attendees?.map((row) => row.responseStatus),
      '改时间后受邀人全部重置为待确认',
    ).toEqual([0, 0])
  })

  test('K9 三档可见性与同事忙闲脱敏', async () => {
    const privateEvent = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392私有${randomToken(6)}`,
      startTime: `${businessDayText(30)}T10:00:00`,
      endTime: `${businessDayText(30)}T11:00:00`,
      allDay: 0,
      visibility: 0,
    })
    // 私有：旁人详情按不存在处理。
    await expectCodeAndMessage(
      (await api.envelope(BOB, 'get', `/admin/schedule/my/events/${privateEvent.id}`)).body,
      201,
      '日程不存在',
    )

    // 仅参与者：bob 受邀且已接受；carol 只看时段不看标题。
    const participantEvent = await api.call<EventRecord>(
      ALICE,
      'post',
      '/admin/schedule/my/events',
      {
        title: `K392参与${randomToken(6)}`,
        startTime: `${businessDayText(30)}T13:00:00`,
        endTime: `${businessDayText(30)}T14:00:00`,
        allDay: 0,
        visibility: 1,
        attendeeUserIds: [bobId],
      },
    )
    await api.call(BOB, 'post', `/admin/schedule/my/events/${participantEvent.id}/response`, {
      responseStatus: 1,
    })

    // 全员公开：carol 见标题。
    const publicEvent = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392公开${randomToken(6)}`,
      startTime: `${businessDayText(30)}T15:00:00`,
      endTime: `${businessDayText(30)}T16:00:00`,
      allDay: 0,
      visibility: 2,
    })

    const aliceBusyForCarol = await api.call<FreeBusyRecord>(
      CAROL,
      'get',
      `/admin/schedule/my/free-busy?userId=${aliceId}&date=${businessDayText(30)}`,
    )
    expect(
      aliceBusyForCarol.busy.some((slot) => slot.eventId === privateEvent.id),
      '私有日程在他人忙闲里完全隐身',
    ).toBe(false)
    const participantSlot = aliceBusyForCarol.busy.find(
      (slot) => slot.eventId === participantEvent.id,
    )
    expect(participantSlot, '仅参与者日程给时段').toBeTruthy()
    expect(participantSlot?.title, '仅参与者日程不暴露标题').toBeFalsy()
    const publicSlot = aliceBusyForCarol.busy.find((slot) => slot.eventId === publicEvent.id)
    expect(publicSlot?.title, '全员公开给标题').toBe(publicEvent.title)

    // bob 已接受，所以他的忙闲里出现这条（仅参与者 → 旁人看不到标题）。
    const bobBusy = await api.call<FreeBusyRecord>(
      CAROL,
      'get',
      `/admin/schedule/my/free-busy?userId=${bobId}&date=${businessDayText(30)}`,
    )
    const bobSlot = bobBusy.busy.find((slot) => slot.eventId === participantEvent.id)
    expect(bobSlot, '已接受的受邀计入忙闲').toBeTruthy()
    expect(bobSlot?.title).toBeFalsy()

    // 本人查自己的忙闲能看到标题。
    const ownBusy = await api.call<FreeBusyRecord>(
      ALICE,
      'get',
      `/admin/schedule/my/free-busy?userId=${aliceId}&date=${businessDayText(30)}`,
    )
    expect(ownBusy.busy.find((slot) => slot.eventId === participantEvent.id)?.title).toBe(
      participantEvent.title,
    )
  })

  test('K10 会议纪要：组织者与已接受受邀人可写，待确认与已拒绝 201', async () => {
    const event = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392纪要${randomToken(6)}`,
      startTime: `${businessDayText(40)}T10:00:00`,
      endTime: `${businessDayText(40)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      attendeeUserIds: [bobId, carolId],
    })

    await expectCodeAndMessage(
      (
        await api.envelope(BOB, 'put', `/admin/schedule/my/events/${event.id}/minutes`, {
          summary: 'K392 待确认纪要',
        })
      ).body,
      201,
      '只有组织者或已接受的受邀人可以补纪要',
    )

    await api.call(BOB, 'post', `/admin/schedule/my/events/${event.id}/response`, {
      responseStatus: 1,
    })
    const saved = await api.call<EventRecord>(
      BOB,
      'put',
      `/admin/schedule/my/events/${event.id}/minutes`,
      { summary: 'K392 受邀人纪要' },
    )
    expect(saved.summary).toBe('K392 受邀人纪要')

    await api.call(CAROL, 'post', `/admin/schedule/my/events/${event.id}/response`, {
      responseStatus: 2,
    })
    await expectCodeAndMessage(
      (
        await api.envelope(CAROL, 'put', `/admin/schedule/my/events/${event.id}/minutes`, {
          summary: 'K392 拒绝后纪要',
        })
      ).body,
      201,
      '只有组织者或已接受的受邀人可以补纪要',
    )

    const organizer = await api.call<EventRecord>(
      ALICE,
      'put',
      `/admin/schedule/my/events/${event.id}/minutes`,
      { summary: 'K392 组织者纪要' },
    )
    expect(organizer.summary).toBe('K392 组织者纪要')
  })

  test('K11 日程与预约联动：同事务创建 / 拒留日程 / 审批中拦截 / 改期释放旧室', async () => {
    const freeRoom = await createRoom()
    const withFreeRoom = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: `K392联动免审${randomToken(6)}`,
      startTime: `${businessDayText(50)}T10:00:00`,
      endTime: `${businessDayText(50)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      roomId: freeRoom.id,
      clientRequestId: `k392-link-${randomToken(10)}`,
    })
    expect(withFreeRoom.linkedBooking?.status, '免审会议室直入已生效').toBe(2)

    // 同室同时段再建 → 判重 201，日程不入库。
    const clashTitle = `K392联动撞车${randomToken(6)}`
    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'post', '/admin/schedule/my/events', {
          title: clashTitle,
          startTime: `${businessDayText(50)}T10:30:00`,
          endTime: `${businessDayText(50)}T11:30:00`,
          allDay: 0,
          visibility: 1,
          roomId: freeRoom.id,
          clientRequestId: `k392-clash-${randomToken(10)}`,
        })
      ).body,
      201,
      '该时段已被占用',
    )
    const mine = await api.call<EventRecord[]>(
      ALICE,
      'get',
      `/admin/schedule/my/events?beginDate=${businessDayText(50)}&endDate=${businessDayText(50)}`,
    )
    expect(
      mine.some((row) => row.title === clashTitle),
      '撞车日程未入库',
    ).toBe(false)

    // 需审批会议室：日程与预约同事务创建，预约入审批中。
    const approvalRoom = await createRoom({
      name: `测试联动审批室${randomToken(6)}`,
      needApproval: 1,
    })
    const pendingTitle = `K392联动待审${randomToken(6)}`
    const withApproval = await api.call<EventRecord>(ALICE, 'post', '/admin/schedule/my/events', {
      title: pendingTitle,
      startTime: `${businessDayText(51)}T10:00:00`,
      endTime: `${businessDayText(51)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      roomId: approvalRoom.id,
      clientRequestId: `k392-approval-${randomToken(10)}`,
    })
    expect(withApproval.linkedBooking?.status, '需审批会议室入审批中').toBe(1)

    // 审批中：拦截改期与取消（单据不反写审批）。
    await expectCodeAndMessage(
      (
        await api.envelope(ALICE, 'put', '/admin/schedule/my/events/update', {
          id: withApproval.id,
          title: pendingTitle,
          startTime: `${businessDayText(51)}T14:00:00`,
          endTime: `${businessDayText(51)}T15:00:00`,
          allDay: 0,
          visibility: 1,
        })
      ).body,
      201,
      '关联预约审批中，请先撤回审批单',
    )
    await expectCodeAndMessage(
      (await api.envelope(ALICE, 'delete', `/admin/schedule/my/events/${withApproval.id}`)).body,
      201,
      '关联预约审批中，请先撤回审批单',
    )

    // 拒绝后日程保留，详情给出关联预约终态。
    await decideBooking(withApproval.linkedBooking?.id as number, -1)
    const afterReject = await api.call<EventRecord>(
      ALICE,
      'get',
      `/admin/schedule/my/events/${withApproval.id}`,
    )
    expect(afterReject.status, '预约被拒后日程保留').toBe(1)
    expect(afterReject.linkedBooking?.status, '关联预约显示已拒绝').toBe(-1)

    // 改期：审批中的旧占坑已释放，新时段重新入审批中。
    const rescheduled = await api.call<EventRecord>(
      ALICE,
      'put',
      '/admin/schedule/my/events/update',
      {
        id: withApproval.id,
        title: pendingTitle,
        startTime: `${businessDayText(52)}T14:00:00`,
        endTime: `${businessDayText(52)}T15:00:00`,
        allDay: 0,
        visibility: 1,
        roomId: approvalRoom.id,
        clientRequestId: `k392-reschedule-${randomToken(10)}`,
      },
    )
    expect(rescheduled.linkedBooking?.status, '需审批会议室改期重新入审批中').toBe(1)

    // 通过后取消日程 → 同事务释放已生效预约。
    await decideBooking(rescheduled.linkedBooking?.id as number, 1)
    await api.call(ALICE, 'delete', `/admin/schedule/my/events/${withApproval.id}`)
    const gone = await api.envelope(ALICE, 'get', `/admin/schedule/my/events/${withApproval.id}`)
    expectCode(gone.body, 201, '取消后详情按不存在处理')

    const ledger = await api.call<PageResult<BookingRecord>>(
      ADMIN,
      'get',
      '/admin/schedule/bookings/1/100',
    )
    const released = ledger.records.find((row) => row.id === rescheduled.linkedBooking?.id)
    expect(released?.status, '取消日程同事务释放已生效预约').toBe(-3)
  })

  test('K12 今日日程与待确认受邀', async () => {
    const today = businessToday()
    const todayTitle = `K392今日${randomToken(6)}`
    await api.call(ALICE, 'post', '/admin/schedule/my/events', {
      title: todayTitle,
      startTime: `${today}T00:00:00`,
      endTime: `${today}T23:59:00`,
      allDay: 0,
      visibility: 1,
      attendeeUserIds: [bobId],
    })
    const inviteTitle = `K392明日受邀${randomToken(6)}`
    await api.call(ALICE, 'post', '/admin/schedule/my/events', {
      title: inviteTitle,
      startTime: `${businessDayText(1)}T10:00:00`,
      endTime: `${businessDayText(1)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      attendeeUserIds: [bobId],
    })

    const aliceToday = await api.call<TodayRecord>(ALICE, 'get', '/admin/schedule/my/today')
    expect(aliceToday.date).toBe(today)
    expect(aliceToday.events.some((row) => row.title === todayTitle)).toBe(true)

    const bobToday = await api.call<TodayRecord>(BOB, 'get', '/admin/schedule/my/today')
    const myToday = bobToday.events.find((row) => row.title === todayTitle)
    expect(myToday?.myResponse, '受邀人看到自己的响应态').toBe(0)
    expect(myToday?.canEdit, '受邀人不可编辑').toBe(false)
    expect(myToday?.canEditMinutes, '待确认不能补纪要').toBe(false)
    expect(
      bobToday.pendingInvites.some((row) => row.title === inviteTitle),
      '待确认受邀包含未来日期',
    ).toBe(true)

    // 就地接受后待确认列表少一条，今日行变成已接受。
    const before = bobToday.pendingInvites.length
    await api.call(BOB, 'post', `/admin/schedule/my/events/${myToday?.id}/response`, {
      responseStatus: 1,
    })
    const after = await api.call<TodayRecord>(BOB, 'get', '/admin/schedule/my/today')
    expect(after.pendingInvites.length).toBe(before - 1)
    const accepted = after.events.find((row) => row.id === myToday?.id)
    expect(accepted?.myResponse, '接受后响应态 1').toBe(1)
    expect(accepted?.canEditMinutes, '已接受可补纪要').toBe(true)
  })
})
