<template>
  <div class="ls-page meeting-booking-page">
    <PageHeader
      title="会议室预约"
      subtitle="按日查看占用、发起预约与撤销；需审批的会议室提交后即占住时段，等审批结论"
    >
      <template #actions>
        <div class="actions">
          <el-date-picker
            v-model="date"
            type="date"
            value-format="YYYY-MM-DD"
            :clearable="false"
            class="date-picker"
            @change="loadAll"
          />
          <el-button type="primary" @click="openCreate()">发起预约</el-button>
        </div>
      </template>
    </PageHeader>

    <ListLoadError :status="timelineStatus" :error="timelineError" @retry="loadAll" />

    <DataCard title="当日占用" :subtitle="dateSubtitle" no-padding>
      <div v-if="timelineStatus === 'ready' && roomLines.length === 0" class="empty-block">
        <el-empty description="暂无启用会议室，请联系管理员配置" />
      </div>
      <div v-else class="timeline">
        <div v-for="line in roomLines" :key="line.roomId" class="timeline-row">
          <div class="room-cell">
            <div class="room-name">
              {{ line.roomName }}
              <el-tag v-if="line.status !== 1" size="small" type="info">已停用</el-tag>
            </div>
            <div class="room-meta ls-tnum">
              {{ line.capacity }} 人 · {{ openText(line) }} ·
              {{ line.needApproval === 1 ? '需审批' : '免审' }}
            </div>
          </div>
          <div class="slot-cell">
            <span v-if="line.slots.length === 0" class="slot-empty">空闲</span>
            <span
              v-for="slot in line.slots"
              :key="slot.id"
              class="slot"
              :class="{ 'is-mine': slot.mine, 'is-pending': slot.status === 1 }"
            >
              <span class="slot-time ls-tnum">{{ slotTimeText(slot) }}</span>
              <span class="slot-subject">{{ slot.subject }}</span>
              <span class="slot-owner">{{ slot.applicantName || '—' }}</span>
              <!-- ADR 0080 §6：时间轴对外展示「已占用 + 姓名 + 起止 + 预约状态」，
                   状态不能只靠虚线样式区分。 -->
              <el-tag size="small" :type="slot.status === 1 ? 'warning' : 'success'">
                {{ bookingStatusLabel(slot.status) }}
              </el-tag>
            </span>
          </div>
        </div>
      </div>
    </DataCard>

    <ListLoadError :status="roomsStatus" :error="roomsError" @retry="loadRooms" />
    <ListLoadError :status="myStatus" :error="myError" @retry="loadMine" />

    <DataCard
      title="我的预约"
      subtitle="已生效可直接撤销；审批中请先撤回审批单；被拒绝或撤回后可改时段重提"
      no-padding
    >
      <div class="my-bookings">
        <el-table :data="myRows" :empty-text="myEmptyText" stripe>
          <el-table-column prop="roomName" label="会议室" min-width="130" show-overflow-tooltip />
          <el-table-column prop="subject" label="主题" min-width="150" show-overflow-tooltip />
          <el-table-column label="时段" min-width="290">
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
          <el-table-column label="操作" width="150" align="center">
            <template #default="scope">
              <el-button
                v-if="isBookingResubmittable(scope.row.status)"
                link
                type="primary"
                @click="openResubmit(scope.row)"
              >
                重提
              </el-button>
              <el-button
                v-if="isBookingCancelable(scope.row)"
                link
                type="danger"
                :loading="cancelingId === scope.row.id"
                :disabled="cancelingId !== null"
                @click="cancel(scope.row)"
              >
                撤销
              </el-button>
              <span
                v-if="!isBookingResubmittable(scope.row.status) && !isBookingCancelable(scope.row)"
              >
                —
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataCard>

    <el-dialog
      v-model="dialogVisible"
      :title="form.id ? '重提预约' : '发起预约'"
      width="560px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="会议室" prop="roomId">
          <el-select v-model="form.roomId" filterable placeholder="选择会议室" style="width: 100%">
            <el-option
              v-for="room in roomOptions"
              :key="room.id"
              :label="roomOptionLabel(room)"
              :value="room.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="主题" prop="subject">
          <el-input v-model="form.subject" maxlength="100" placeholder="例如：季度评审" />
        </el-form-item>
        <el-form-item label="开始时间" prop="startTime">
          <el-date-picker
            v-model="form.startTime"
            type="datetime"
            format="YYYY-MM-DD HH:mm"
            value-format="YYYY-MM-DDTHH:mm"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束时间" prop="endTime">
          <el-date-picker
            v-model="form.endTime"
            type="datetime"
            format="YYYY-MM-DD HH:mm"
            value-format="YYYY-MM-DDTHH:mm"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submit">确定</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { computed, defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'
import { ElMessage, ElMessageBox } from 'element-plus'

import { createBooking, resubmitBooking } from '@/api/schedule'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  bookingCancelRequest,
  bookingFormError,
  bookingFormRules,
  bookingStatusOf,
  emptyBookingForm,
  isBookingCancelable,
  isBookingResubmittable,
  myBookingsRequest,
  newBookingKey,
  nowLocalSeconds,
  presentBookingRow,
  slotTimeText,
  workRoomOptionsRequest,
  timelineRequest,
  todayText,
  type BookingRecord,
  type BookingRow,
  type BookingSaveForm,
  type DayTimelineRecord,
  type MeetingRoomRecord,
  type TimelineRoomLine,
} from '@/config/schedule'
import { failureMessage } from '@/request/request-failure'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { useUserStore } from '@/store/modules/user'
import type { ApiRequestConfig, ApiResponse, EntityId } from '@/types/domain'

/** 模板里的 `scope.row` 是 DefaultRow（全可选），因此方法签名用宽松行类型。 */
type BookingTableRow = BookingRecord & {
  statusLabel?: string
  statusTagType?: 'success' | 'warning' | 'info' | 'primary' | 'danger'
  timeText?: string
  subjectText?: string
}

/**
 * 办事「会议室预约」（#389，ADR 0080 §4/§6）：登录即有、构造上只读本人。
 *
 * 时间轴只展示「已占用 + 预约人 + 起止 + 状态」，主题脱敏由服务端决定；页面不做二次判断。
 * 提交即占坑：免审直入已生效，需审批入审批中并立即占住时段；被拒绝/撤回后同一单改时段重提。
 */
export default defineComponent({
  name: 'WorkMeetingBooking',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const timeline = createSnapshotRead<DayTimelineRecord>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const mine = createSnapshotRead<BookingRecord[]>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const rooms = createSnapshotRead<MeetingRoomRecord[]>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const actionScope = openRequestScope(recognition, { notifyNormalErrors: false })
    function requestAction<TData>(config: ApiRequestConfig): Promise<ApiResponse<TData>> {
      return actionScope.request<TData>(config)
    }

    const roomLines = computed<TimelineRoomLine[]>(() => timeline.value.value?.rooms || [])
    const enabledRooms = computed(() => rooms.value.value || [])
    const roomOptions = computed(() =>
      enabledRooms.value
        .filter((room) => room.id !== undefined)
        .map((room) => ({ ...room, id: room.id as EntityId })),
    )
    const myRows = computed<BookingRow[]>(() => (mine.value.value || []).map(presentBookingRow))
    const myEmptyText = computed(() => (mine.status.value === 'ready' ? '暂无预约' : ''))

    async function loadTimeline(date: string): Promise<void> {
      await timeline.load(async (scope) => {
        const response = await scope.request<DayTimelineRecord>(timelineRequest(date))
        return response.data || { date, rooms: [] }
      })
    }

    async function loadMine(): Promise<void> {
      await mine.load(async (scope) => {
        const response = await scope.request<BookingRecord[]>(myBookingsRequest())
        return response.data || []
      })
    }

    async function loadRooms(): Promise<void> {
      await rooms.load(async (scope) => {
        const response = await scope.request<MeetingRoomRecord[]>(workRoomOptionsRequest())
        return response.data || []
      })
    }

    onBeforeUnmount(() => {
      timeline.release()
      mine.release()
      rooms.release()
    })

    return {
      timelineStatus: timeline.status,
      timelineError: timeline.error,
      roomsStatus: rooms.status,
      roomsError: rooms.error,
      myStatus: mine.status,
      myError: mine.error,
      requestAction,
      roomLines,
      enabledRooms,
      roomOptions,
      myRows,
      myEmptyText,
      slotTimeText,
      bookingStatusLabel: (status: number | undefined) => bookingStatusOf(status).label,
      isBookingResubmittable,
      isBookingCancelable,
      loadTimeline,
      loadMine,
      loadRooms,
    }
  },
  data() {
    return {
      date: todayText(),
      dialogVisible: false,
      saving: false,
      cancelingId: null as EntityId | null,
      form: emptyBookingForm(),
    }
  },
  computed: {
    rules() {
      return bookingFormRules()
    },
    dateSubtitle(): string {
      const count = this.roomLines.reduce((sum, line) => sum + line.slots.length, 0)
      return `${this.date} 共 ${count} 段占用`
    },
  },
  created() {
    this.loadAll()
  },
  methods: {
    async loadAll(): Promise<void> {
      await Promise.all([this.loadTimeline(this.date), this.loadMine(), this.loadRooms()])
    },
    openText(line: TimelineRoomLine): string {
      return line.openStart && line.openEnd
        ? `${line.openStart.slice(0, 5)} - ${line.openEnd.slice(0, 5)}`
        : '全天开放'
    },
    roomOptionLabel(room: MeetingRoomRecord): string {
      const flags = [room.location || '—', `${room.capacity} 人`]
      if (room.needApproval === 1) flags.push('需审批')
      return `${room.name}（${flags.join(' · ')}）`
    },
    openCreate(roomId?: EntityId): void {
      this.form = emptyBookingForm(roomId)
      this.dialogVisible = true
    },
    openResubmit(row: BookingTableRow): void {
      if (!row.id || !row.roomId || !row.startTime || !row.endTime) return
      this.form = {
        id: row.id,
        roomId: row.roomId,
        eventId: row.eventId ?? null,
        subject: row.subject || '',
        startTime: row.startTime.slice(0, 16),
        endTime: row.endTime.slice(0, 16),
        remark: row.remark || '',
      }
      this.dialogVisible = true
    },
    validateForm(): Promise<boolean> {
      const form = this.$refs.formRef as FormInstance | undefined
      if (!form) return Promise.resolve(false)
      return form
        .validate()
        .then(() => true)
        .catch(() => false)
    },
    async submit(): Promise<void> {
      const room =
        (this.roomOptions || []).find(
          (candidate) => String(candidate.id) === String(this.form.roomId),
        ) || null
      const error = bookingFormError(this.form, nowLocalSeconds(), room)
      if (error) {
        ElMessage({ message: error, type: 'error', duration: 3000 })
        return
      }
      if (!(await this.validateForm())) return
      this.saving = true
      try {
        const editing = Boolean(this.form.id)
        try {
          if (editing) {
            await resubmitBooking(
              this.form.id as EntityId,
              this.form as BookingSaveForm,
              newBookingKey(),
            )
          } else {
            await createBooking(this.form as BookingSaveForm)
          }
        } catch {
          // 请求层已上屏服务端命名 201（时段冲突、会议室停用等），保持弹窗可改。
          return
        }
        ElMessage({
          message: editing ? '预约已重提' : '预约已提交',
          type: 'success',
          duration: 3000,
        })
        this.dialogVisible = false
        if (this.form.startTime) this.date = this.form.startTime.slice(0, 10)
        this.loadAll()
      } finally {
        this.saving = false
      }
    },
    async confirmAction(message: string, title: string): Promise<boolean> {
      try {
        await ElMessageBox.confirm(message, title, {
          confirmButtonText: '确定',
          cancelButtonText: '取消',
          type: 'warning',
        })
        return true
      } catch {
        return false
      }
    },
    async cancel(row: BookingTableRow): Promise<void> {
      if (row.id === undefined) return
      if (this.cancelingId !== null) return
      const id = row.id as EntityId
      this.cancelingId = id
      try {
        const confirmed = await this.confirmAction(
          `确定撤销预约「${row.subjectText || row.subject || '该预约'}」？撤销后时段将释放。`,
          '撤销预约',
        )
        if (!confirmed) return
        await this.requestAction(bookingCancelRequest(id))
      } catch (error) {
        ElMessage({
          message: failureMessage(error) || '撤销预约失败',
          type: 'error',
          duration: 3000,
        })
        return
      } finally {
        this.cancelingId = null
      }
      ElMessage({ message: '预约已撤销', type: 'success', duration: 3000 })
      this.loadAll()
    },
  },
})
</script>

<style lang="scss" scoped>
.actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.date-picker {
  width: 150px;
}

.timeline {
  display: flex;
  flex-direction: column;
}

.timeline-row {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--ls-border-subtle);
}

.timeline-row:last-child {
  border-bottom: none;
}

.room-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.room-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.room-meta {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.slot-cell {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.slot-empty {
  color: var(--ls-text-subtle);
  font-size: 12px;
}

.slot {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  padding: 6px 10px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.slot.is-mine {
  border-color: var(--ls-primary);
  background: var(--ls-primary-tint);
  color: var(--ls-text-primary);
}

.slot.is-pending {
  border-style: dashed;
}

.slot-time {
  font-weight: 600;
}

.slot-subject {
  color: var(--ls-text-primary);
}

.slot-owner {
  color: var(--ls-text-muted);
}

.my-bookings {
  overflow-x: auto;
}

.empty-block {
  padding: 12px 16px;
}

@media (max-width: 880px) {
  .actions {
    flex-wrap: wrap;
  }

  .timeline-row {
    grid-template-columns: minmax(0, 1fr);
  }

  .date-picker {
    width: 100%;
  }
}
</style>
