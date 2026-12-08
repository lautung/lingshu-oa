<template>
  <div class="ls-page config-page">
    <PageHeader
      title="预约台账"
      subtitle="按提交时部门与申请人套五档数据范围；强制取消只作用于未开始的已生效预约，审批中须由申请人撤回或审批人拒绝"
    />

    <section class="ls-filter-card">
      <el-form :inline="true" class="ls-filter-form filter-form" @submit.prevent="search">
        <el-form-item label="会议室">
          <el-select v-model="roomFilter" clearable placeholder="全部" style="width: 170px">
            <el-option
              v-for="room in roomOptions"
              :key="room.id"
              :label="room.name"
              :value="room.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="statusFilter" clearable placeholder="全部" style="width: 130px">
            <el-option
              v-for="option in statusOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="开始时间">
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始"
            end-placeholder="结束"
            style="width: 240px"
          />
        </el-form-item>
        <el-form-item class="ls-filter-actions">
          <el-button type="primary" @click="search">搜索</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </section>

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="view.status === 'loading'" :data="rows" :empty-text="emptyText" stripe>
          <el-table-column prop="roomName" label="会议室" min-width="130" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.roomName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="subject" label="主题" min-width="160" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.subject || '—' }}</template>
          </el-table-column>
          <el-table-column prop="applicantName" label="预约人" width="110">
            <template #default="scope">{{ scope.row.applicantName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="deptName" label="部门" min-width="120" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.deptName || '—' }}</template>
          </el-table-column>
          <el-table-column label="时段" width="290">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.timeText }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="140" align="center">
            <template #default="scope">
              <el-tag :type="scope.row.statusTagType" size="small">
                {{ scope.row.statusLabel }}
              </el-tag>
              <span v-if="scope.row.finished" class="ls-field-hint">已结束</span>
            </template>
          </el-table-column>
          <el-table-column label="提交时间" width="160">
            <template #default="scope">
              <span class="ls-tnum">{{ minuteText(scope.row.submitTime) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" align="center">
            <template #default="scope">
              <el-button
                v-if="isBookingForceCancelable(scope.row)"
                v-hasPermi="permissions.bookingCancel"
                link
                type="danger"
                @click="forceCancel(scope.row)"
              >
                强制取消
              </el-button>
              <span v-else>—</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <ListPagination
          :page="view.page"
          :size="view.size"
          :total="view.total"
          @page-change="list.handlePageChange"
          @size-change="list.handleSizeChange"
        />
      </template>
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'

import { forceCancelBooking, listWorkRooms } from '@/api/schedule'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  BOOKING_STATUS_OPTIONS,
  MEETING_PERMISSIONS,
  bookingLedgerRequest,
  isBookingForceCancelable,
  presentBookingRow,
  type BookingRecord,
  type BookingRow,
  type MeetingRoomRecord,
} from '@/config/schedule'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type { EntityId } from '@/types/domain'

/** 模板里的 `scope.row` 是 DefaultRow（全可选），因此方法签名用宽松行类型。 */
type BookingTableRow = BookingRecord & {
  statusLabel?: string
  statusTagType?: 'success' | 'warning' | 'info' | 'primary' | 'danger'
  timeText?: string
  subjectText?: string
}

/**
 * 后台「预约台账」（#389，ADR 0080 §6）：只读分页套五档 DataScope（部门列是提交时 dept_id 快照），
 * 列表与详情都不可用 ID 绕过。强制取消挂 meeting:booking:cancel 且只对「未开始的已生效」开放；
 * 审批中（status = 1）前端不给按钮、后端也 201 拒绝（ADR 0066/0067）。
 */
export default defineComponent({
  name: 'MeetingBookingLedgerPage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<BookingRecord, BookingRow, Record<string, string | number>>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => bookingLedgerRequest(page, size, query),
      present: (record) => presentBookingRow(record),
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      permissions: MEETING_PERMISSIONS,
      statusOptions: BOOKING_STATUS_OPTIONS,
      isBookingForceCancelable,
    }
  },
  data() {
    return {
      rooms: [] as MeetingRoomRecord[],
      roomFilter: '' as EntityId | '',
      statusFilter: '' as '' | number,
      dateRange: [] as string[],
    }
  },
  computed: {
    roomOptions(): { id: EntityId; name: string }[] {
      return this.rooms
        .filter((room) => room.id !== undefined)
        .map((room) => ({ id: room.id as EntityId, name: room.name || '未命名会议室' }))
    },
  },
  mounted() {
    void this.loadRooms()
  },
  methods: {
    minuteText(value: string | null | undefined): string {
      return value ? value.replace('T', ' ').slice(0, 16) : '—'
    },
    async loadRooms(): Promise<void> {
      // 用办事面只读下拉（/admin/schedule/my/rooms）：台账页只授 /business/meeting/booking，
      // 调 /admin/schedule/rooms 需要 /business/meeting/room 页面授予，会被 205 挡住。
      const response = await this.list.settle(listWorkRooms())
      this.rooms = response?.data || []
    },
    search(): void {
      const [beginDate, endDate] = this.dateRange || []
      const query: Record<string, string | number> = {}
      if (this.roomFilter !== '') query.roomId = this.roomFilter
      if (this.statusFilter !== '') query.status = this.statusFilter
      // `MeetingBookingQueryVo` 的两个字段是 `LocalDateTime`，绑定时只认 ISO 的 `T` 分隔；
      // 传「YYYY-MM-DD HH:mm:ss」（空格）会让 Spring MVC 参数转换失败。
      if (beginDate) query.beginTime = `${beginDate}T00:00:00`
      if (endDate) query.endTime = `${endDate}T23:59:59`
      this.list.search(query)
    },
    reset(): void {
      this.roomFilter = ''
      this.statusFilter = ''
      this.dateRange = []
      this.search()
    },
    async forceCancel(row: BookingTableRow): Promise<void> {
      await this.list.confirmRemove(
        `确定强制取消「${row.subject || '该预约'}」（${row.timeText}）？` +
          '取消后时段立即释放，不可恢复；审批中的预约请走撤回或拒绝。',
        () => forceCancelBooking(row.id as EntityId, '管理员强制取消'),
        '预约已强制取消',
      )
    },
  },
})
</script>
