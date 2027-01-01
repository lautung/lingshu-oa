import type { Locator, Page } from '@playwright/test'

import { businessDayText } from '../helpers/business-date'
import { test, expect } from './helpers/fixtures'
import { ApiFailure, poll, type Oracle } from './helpers/oracle'
import { runCleanup } from '../helpers/cleanup'
import { randomToken } from './helpers/stack'
import { rowAcrossPages, uiLoginByApiExpectWork, uiLogout } from './helpers/ui'

/**
 * P0-14（#392）：W5 日程会议主路径的桌面闭环（ADR 0080）。
 *
 * alice 在「我的日程」新建带需审批会议室的日程并邀请 bob → 同室同时段再建被 201 拦下 →
 * bob 在工作台「今日日程」卡片就地接受邀请 → bob 审批该会议室的预约 → 管理员在预约台账
 * 核对并测试强制取消边界（审批中一律 201）→ 同事忙闲与时间轴脱敏。
 *
 * 演示种子（V148 + DemoScheduleSeeder）给出两间会议室与今日/明日日程，本用例自己造会议室、
 * 日程与预约，不依赖种子里的具体行；fresh volume 由整轮脚本保证。
 */

interface BookingRecord {
  id: number
  roomId: number
  roomName?: string | null
  eventId?: number | null
  subject?: string
  startTime: string
  endTime: string
  status: number
  finished?: boolean
  cancelReason?: string | null
}

interface RoomRecord {
  id: number
  name: string
  capacity: number
  needApproval: number
  status: number
}

interface EventRecord {
  id: number
  title: string
  startTime: string
  endTime: string
  allDay: number
  visibility: number
  status: number
  linkedBooking?: { id: number; roomId: number; roomName?: string; status: number } | null
}

interface PageResult<T> {
  records: T[]
  total: number
}

interface TimelineRecord {
  date: string
  rooms: {
    roomId: number
    roomName: string
    status: number
    slots: { id: number; subject?: string; mine?: boolean; applicantName?: string }[]
  }[]
}

interface FreeBusyRecord {
  userId: number
  displayName?: string
  busy: { eventId: number; startTime: string; endTime: string; title?: string | null }[]
}

const PASSWORD = '111111'

/** 按标签精确取一个 el-form-item（hasText 会被提示文案里的同名单词误命中）。 */
function field(scope: Locator, label: string): Locator {
  return scope.locator(`.el-form-item:has(.el-form-item__label:text-is("${label}"))`)
}

/** 在指定 el-form-item 的日期/时间选择器里填值并确认。 */
async function fillPicker(item: Locator, value: string): Promise<void> {
  const input = item.locator('input').first()
  await input.click()
  await input.fill(value)
  await input.press('Enter')
}

async function createApprovalRoom(oracle: Oracle, name: string): Promise<RoomRecord> {
  await oracle.call('admin', 'post', '/admin/schedule/rooms/save', {
    name,
    capacity: 8,
    needApproval: 1,
    openStart: '09:00',
    openEnd: '18:00',
  })
  const rooms = await oracle.call<RoomRecord[]>('admin', 'get', '/admin/schedule/rooms')
  const found = rooms.find((room) => room.name === name)
  if (!found) throw new Error(`创建后会议室列表里找不到 ${name}`)
  return found
}

/** 清理带审批中预约的日程前先撤回预约审批：服务端拒绝直接取消「关联预约审批中」的日程。 */
async function withdrawPendingBooking(oracle: Oracle, bookingId: number): Promise<void> {
  for (let page = 1; page <= 20; page += 1) {
    const result = await oracle.call<
      PageResult<{ id: number; taskId?: string; formValues?: string }>
    >('bob', 'get', `/admin/process/findPending/${page}/100`)
    const pattern = new RegExp(`预约单号：${bookingId}(?!\\d)`)
    const row = result.records.find((record) => pattern.test(record.formValues ?? ''))
    if (row) {
      await oracle.call('alice', 'post', `/admin/process/withdraw/${row.id}`)
      return
    }
    if (page * 100 >= result.total) break
  }
}

/** 在「我的日程」页用弹窗新建一条带会议室的日程。 */
async function createEventViaUi(
  page: Page,
  fields: {
    title: string
    roomName: string
    attendee: string
    start: string
    end: string
  },
): Promise<void> {
  await page.goto('/work/my-schedule')
  await expect(page.getByRole('heading', { name: '我的日程' })).toBeVisible()
  await page.getByRole('button', { name: '新建日程' }).click()

  const dialog = page.locator('.el-dialog', { hasText: '新建日程' })
  await expect(dialog).toBeVisible()
  await field(dialog, '主题').locator('input').fill(fields.title)
  await fillPicker(field(dialog, '开始时间'), fields.start)
  await fillPicker(field(dialog, '结束时间'), fields.end)

  // 受邀人：多选下拉里点这位同事。
  await field(dialog, '受邀人').locator('.el-select').click()
  await page
    .locator('.el-select-dropdown__item:visible', { hasText: fields.attendee })
    .first()
    .click()
  // 多选下拉点完不自动收起；点标题区关掉它（Esc 会把整个弹窗一起关掉）。
  await dialog.locator('.el-dialog__title').click()

  // 会议室：下拉里点需审批的那间。
  await field(dialog, '会议室').locator('.el-select').click()
  await page
    .locator('.el-select-dropdown__item:visible', { hasText: fields.roomName })
    .first()
    .click()

  await dialog.getByRole('button', { name: '确定' }).click()
  await expect(dialog).toBeHidden()
}

test('W5 日程会议主路径：日程+预约 → 撞车 201 → 工作台接受 → 审批 → 台账强取边界', async ({
  page,
  oracle,
}) => {
  const roomName = `主路径会议室${randomToken(6)}`
  const title = `主路径日程${randomToken(6)}`
  // 未来日期，避免撞上「开始时间不能早于当前时间」。
  const startDate = businessDayText(5)

  const room = await createApprovalRoom(oracle, roomName)
  let eventId: number | undefined
  let secondEventId: number | undefined
  let testError: unknown
  try {
    const bobId = await oracle.userId('admin', 'bob')

    // ---- alice：UI 新建带需审批会议室的日程，邀请 bob ----
    await uiLoginByApiExpectWork(page, 'alice')
    await page.goto('/work/my-schedule')
    await createEventViaUi(page, {
      title,
      roomName,
      attendee: '鲍勃',
      start: `${startDate} 10:00`,
      end: `${startDate} 11:00`,
    })

    const event = await poll(20_000, 500, async () => {
      const rows = await oracle.call<EventRecord[]>(
        'alice',
        'get',
        `/admin/schedule/my/events?beginDate=${startDate}&endDate=${startDate}`,
      )
      return rows.find((row) => row.title === title)
    })
    expect(event, 'UI 建档后日程应能在我的日程里找到').toBeTruthy()
    expect(event!.linkedBooking?.status, '需审批会议室提交即入审批中').toBe(1)
    eventId = event!.id
    const bookingId = event!.linkedBooking!.id

    // 同室同时段再建：服务端 201「该时段已被占用」，UI 上出现错误提示。
    await page.getByRole('button', { name: '新建日程' }).click()
    const clashDialog = page.locator('.el-dialog', { hasText: '新建日程' })
    await expect(clashDialog).toBeVisible()
    await field(clashDialog, '主题').locator('input').fill(`${title}撞车`)
    await fillPicker(field(clashDialog, '开始时间'), `${startDate} 10:30`)
    await fillPicker(field(clashDialog, '结束时间'), `${startDate} 11:30`)
    await field(clashDialog, '会议室').locator('.el-select').click()
    await page.locator('.el-select-dropdown__item:visible', { hasText: roomName }).first().click()
    await clashDialog.getByRole('button', { name: '确定' }).click()
    await expect(page.locator('.el-message', { hasText: '已被占用' })).toBeVisible()
    await expect(clashDialog, '失败时弹窗保持打开').toBeVisible()
    await clashDialog.getByRole('button', { name: '取消' }).click()

    // 时间轴里 bob（非本人）看到的是脱敏占位。
    const timeline = await oracle.call<TimelineRecord>(
      'bob',
      'get',
      `/admin/schedule/my/timeline?date=${startDate}`,
    )
    const slot = timeline.rooms
      .find((line) => line.roomId === room.id)
      ?.slots.find((item) => item.id === bookingId)
    expect(slot?.subject, '时间轴对他人脱敏').toBe('已占用')

    await uiLogout(page)

    // ---- bob：工作台「今日日程」卡片 + 待确认邀请 ----
    await page.goto('/login')
    await page.getByPlaceholder('用户名').fill('bob')
    await page.getByPlaceholder('密码').fill(PASSWORD)
    await page.getByRole('button', { name: '登录' }).click()
    await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()

    const shelf = page.locator('.schedule-card')
    await expect(shelf).toBeVisible()
    await expect(shelf.locator('.schedule-subtitle')).toHaveText('待确认邀请')
    const inviteRow = shelf.locator('.schedule-row', { hasText: title })
    await expect(inviteRow).toBeVisible()
    await inviteRow.getByRole('button', { name: '接受' }).click()
    await expect(page.locator('.el-message', { hasText: '已接受邀请' })).toBeVisible()

    // 接受后该邀请从待确认区消失（卡片重读）。
    await expect(shelf.locator('.schedule-row', { hasText: title })).toHaveCount(0)

    const accepted = await poll(20_000, 500, async () => {
      const rows = await oracle.call<EventRecord[]>(
        'bob',
        'get',
        `/admin/schedule/my/events?beginDate=${startDate}&endDate=${startDate}`,
      )
      return rows.find((row) => row.title === title && row.status === 1)
    })
    expect(accepted, '接受后 bob 的日程列表里出现这条').toBeTruthy()

    // 同事忙闲：bob 已接受，carol 看 bob 的忙闲有这条（仅参与者 → 不带标题）。
    const carolBusy = await oracle.call<FreeBusyRecord>(
      'carol',
      'get',
      `/admin/schedule/my/free-busy?userId=${bobId}&date=${startDate}`,
    )
    const busySlot = carolBusy.busy.find((item) => item.eventId === event!.id)
    expect(busySlot, '已接受计入忙闲').toBeTruthy()
    expect(busySlot?.title, '仅参与者日程不暴露标题').toBeFalsy()

    // ---- bob 审批该会议室的预约 ----
    const pending = await poll(20_000, 500, async () => {
      const page1 = await oracle.call<
        PageResult<{ id: number; taskId?: string; formValues?: string }>
      >('bob', 'get', '/admin/process/findPending/1/100')
      // formValues 是 JSON 串，摘要里的换行被转义成 `\n` 两个字符；用正则并加「后面不是数字」
      // 的边界，避免 `31` 命中 `310`。
      const pattern = new RegExp(`预约单号：${bookingId}(?!\\d)`)
      return page1.records.find((record) => pattern.test(record.formValues ?? ''))
    })
    expect(pending, 'bob 的待处理里要有这条预约审批').toBeTruthy()
    await oracle.approve('bob', pending!.id, 1)

    const active = await poll(20_000, 500, async () => {
      const ledger = await oracle.call<PageResult<BookingRecord>>(
        'admin',
        'get',
        '/admin/schedule/bookings/1/100',
      )
      return ledger.records.find((row) => row.id === bookingId && row.status === 2)
    })
    expect(active, '审批通过后预约已生效').toBeTruthy()

    // ---- 管理员：预约台账核对 + 强制取消边界 ----
    await uiLogout(page)
    await page.goto('/login')
    await page.getByPlaceholder('用户名').fill('admin')
    await page.getByPlaceholder('密码').fill(PASSWORD)
    await page.getByRole('button', { name: '登录' }).click()
    await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()

    await page.goto('/business/meeting/booking')
    await expect(page.getByRole('heading', { name: '预约台账' })).toBeVisible()
    // 台账按提交时间倒序、默认 10 条/页；多轮造数后本轮预约可能落在第 2 页之后
    // （`API_ROUNDS=2` 时稳定复现，不是 flaky）。走 rowAcrossPages 翻页定位。
    const ledgerRow = await rowAcrossPages(page, title)
    expect(ledgerRow, `预约台账里找不到 ${title}`).not.toBeNull()
    await expect(ledgerRow!).toBeVisible()
    await expect(ledgerRow!).toContainText('已生效')

    // 审批中的预约不得强制取消：强取一条审批中的（再建一条需审批预约，不经处理）。
    // 页面只对「未开始的已生效」给按钮，故这里直接用 API 验 201，UI 只验按钮只出现在已生效行。
    const secondTitle = `${title}二次`
    await oracle.call('alice', 'post', '/admin/schedule/my/events', {
      title: secondTitle,
      startTime: `${businessDayText(6)}T10:00:00`,
      endTime: `${businessDayText(6)}T11:00:00`,
      allDay: 0,
      visibility: 1,
      roomId: room.id,
      clientRequestId: `p0-14-${randomToken(10)}`,
    })
    const secondEvent = await poll(20_000, 500, async () => {
      const rows = await oracle.call<EventRecord[]>(
        'alice',
        'get',
        `/admin/schedule/my/events?beginDate=${businessDayText(6)}&endDate=${businessDayText(6)}`,
      )
      return rows.find((row) => row.title === secondTitle)
    })
    secondEventId = secondEvent!.id
    const pendingBookingId = secondEvent!.linkedBooking!.id
    const forcedCode = await oracle.codeOf(
      'admin',
      'post',
      `/admin/schedule/bookings/${pendingBookingId}/cancel`,
      { reason: '主路径强取' },
    )
    expect(forcedCode, '审批中的预约不能强制取消').toBe(201)

    // 已生效那条可以强取：UI 上点「强制取消」并确认。
    await page.reload()
    await expect(page.getByRole('heading', { name: '预约台账' })).toBeVisible()
    // 必须限定「已生效」：secondTitle 是 title 的前缀延伸，hasText: title 会同时命中审批中的
    // 第二条（新行 id 更大、台账按 id 倒序在前），就落到没有强制取消按钮的那行（#398）。
    // 同时不能假设它在第 1 页：多轮造数后要翻页找，故走 rowAcrossPages 的 narrow。
    const activeRow = await rowAcrossPages(page, title, 10, (rows) =>
      rows
        .filter({ has: page.getByRole('button', { name: '强制取消' }) })
        .filter({ hasNotText: secondTitle }),
    )
    expect(activeRow, `预约台账里找不到已生效的 ${title}`).not.toBeNull()
    await expect(activeRow!).toContainText('已生效')
    await activeRow!.getByRole('button', { name: '强制取消' }).click()
    const box = page.locator('.el-message-box')
    await expect(box).toContainText(title)
    await box.getByRole('button', { name: '确定' }).click()
    await expect(page.locator('.el-message', { hasText: '已强制取消' })).toBeVisible()

    const canceled = await poll(20_000, 500, async () => {
      const ledger = await oracle.call<PageResult<BookingRecord>>(
        'admin',
        'get',
        '/admin/schedule/bookings/1/100',
      )
      return ledger.records.find((row) => row.id === bookingId && row.status === -3)
    })
    expect(canceled, '强制取消置 -3').toBeTruthy()
    expect(canceled?.cancelReason, '强制取消记录原因').toContain('管理员强制取消')
  } catch (error) {
    testError = error
    throw error
  } finally {
    // 取消本轮造的两条日程（DELETE 是取消，已取消状态幂等跳过）；会议室有历史预约不能物理删，
    // 按服务端命名拒绝回退为停用避免继续占用；其余清理失败一律暴露，不静默吞掉。
    const steps = []
    if (eventId !== undefined) {
      steps.push({
        label: `取消测试日程 ${eventId}`,
        run: async () => {
          const detail = await oracle.call<{
            status: number
            linkedBooking?: { id: number; status: number } | null
          }>('alice', 'get', `/admin/schedule/my/events/${eventId}`)
          if (detail.status !== 1) return
          if (detail.linkedBooking?.status === 1) {
            await withdrawPendingBooking(oracle, detail.linkedBooking.id)
          }
          await oracle.call('alice', 'delete', `/admin/schedule/my/events/${eventId}`)
        },
      })
    }
    if (secondEventId !== undefined) {
      steps.push({
        label: `取消测试日程 ${secondEventId}`,
        run: async () => {
          const detail = await oracle.call<{
            status: number
            linkedBooking?: { id: number; status: number } | null
          }>('alice', 'get', `/admin/schedule/my/events/${secondEventId}`)
          if (detail.status !== 1) return
          if (detail.linkedBooking?.status === 1) {
            await withdrawPendingBooking(oracle, detail.linkedBooking.id)
          }
          await oracle.call('alice', 'delete', `/admin/schedule/my/events/${secondEventId}`)
        },
      })
    }
    steps.push({
      label: `清理测试会议室 ${room.id}`,
      run: async () => {
        try {
          await oracle.call('admin', 'delete', `/admin/schedule/rooms/remove/${room.id}`)
        } catch (error) {
          if (!(
            error instanceof ApiFailure &&
            error.code === 201 &&
            error.message.includes('已有预约记录')
          )) {
            throw error
          }
          await oracle.call('admin', 'post', `/admin/schedule/rooms/${room.id}/status/0`)
        }
      },
    })
    await runCleanup(testError, steps)
  }
})
