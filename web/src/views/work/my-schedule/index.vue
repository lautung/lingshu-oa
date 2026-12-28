<template>
  <div class="ls-page my-schedule-page">
    <PageHeader
      title="我的日程"
      subtitle="个人与受邀日程：待确认邀请在顶部先处理，全天/跨天的会议可同时预约会议室"
    >
      <template #actions>
        <div class="actions">
          <el-radio-group v-model="viewMode" size="small" aria-label="日程视图切换">
            <el-radio-button value="week">本周</el-radio-button>
            <el-radio-button value="today">今天</el-radio-button>
            <el-radio-button value="month">本月</el-radio-button>
          </el-radio-group>
          <el-button type="primary" @click="openCreate">新建日程</el-button>
        </div>
      </template>
    </PageHeader>

    <ListLoadError :status="todayStatus" :error="todayError" @retry="loadToday" />

    <DataCard
      v-if="pendingInvites.length > 0"
      title="待确认邀请"
      subtitle="接受后才会锁住同事忙闲；拒绝的邀请不再提醒"
      no-padding
    >
      <div class="pending-list">
        <div v-for="invite in pendingInvites" :key="invite.id" class="pending-row">
          <div class="pending-main">
            <span class="pending-title">{{ invite.title }}</span>
            <span class="pending-meta ls-tnum">
              {{ invite.timeText }} · {{ invite.organizerName || '—' }}
            </span>
          </div>
          <div class="pending-actions">
            <el-button
              size="small"
              type="primary"
              :loading="respondingId === invite.id"
              :disabled="respondingId !== null"
              @click="respond(invite, 1)"
            >
              接受
            </el-button>
            <el-button
              size="small"
              :loading="respondingId === invite.id"
              :disabled="respondingId !== null"
              @click="respond(invite, 2)"
            >
              拒绝
            </el-button>
          </div>
        </div>
      </div>
    </DataCard>

    <ListLoadError :status="eventsStatus" :error="eventsError" @retry="loadEvents" />
    <ListLoadError :status="roomsStatus" :error="roomsError" @retry="loadRooms" />
    <ListLoadError :status="colleaguesStatus" :error="colleaguesError" @retry="loadColleagues" />

    <DataCard :title="rangeTitle" subtitle="按开始时间排序；私有日程只有本人看得到" no-padding>
      <div class="event-list">
        <el-table :data="rows" :empty-text="emptyText" stripe>
          <el-table-column prop="title" label="主题" min-width="160" show-overflow-tooltip />
          <el-table-column label="时间" min-width="220">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.timeText }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="organizerName" label="组织者" width="110">
            <template #default="scope">{{ scope.row.organizerName || '—' }}</template>
          </el-table-column>
          <el-table-column label="可见性" width="110" align="center">
            <template #default="scope">{{ scope.row.visibilityText }}</template>
          </el-table-column>
          <el-table-column label="我的响应" width="110" align="center">
            <template #default="scope">
              <el-tag
                v-if="scope.row.myResponse !== null && scope.row.myResponse !== undefined"
                size="small"
                :type="scope.row.responseTagType"
              >
                {{ scope.row.responseLabel }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="会议室" min-width="150" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.linkedBookingText || '—' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="210" align="center">
            <template #default="scope">
              <el-button v-if="scope.row.canEdit" link type="primary" @click="openEdit(scope.row)">
                编辑
              </el-button>
              <el-button
                v-if="scope.row.canEditMinutes"
                link
                type="primary"
                @click="openMinutes(scope.row)"
              >
                纪要
              </el-button>
              <el-button
                v-if="scope.row.minutesDocId"
                link
                type="primary"
                @click="openMinutesDoc(scope.row.minutesDocId)"
              >
                纪要文档
              </el-button>
              <el-button
                v-if="scope.row.canEdit"
                link
                type="danger"
                :loading="cancelingId === scope.row.id"
                :disabled="cancelingId !== null"
                @click="cancel(scope.row)"
              >
                取消
              </el-button>
              <el-button
                v-if="scope.row.isPendingInvite"
                link
                type="success"
                :loading="respondingId === scope.row.id"
                :disabled="respondingId !== null"
                @click="respond(scope.row, 1)"
              >
                接受
              </el-button>
              <span
                v-if="!scope.row.canEdit && !scope.row.canEditMinutes && !scope.row.isPendingInvite"
              >
                —
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataCard>

    <DataCard title="同事忙闲" subtitle="只看「忙」的时段；私有日程完全隐身，仅参与者日程不给标题">
      <ListLoadError :status="busyStatus" :error="busyError" @retry="loadBusy" />
      <div class="busy-bar">
        <el-select
          v-model="busyUserId"
          filterable
          clearable
          :value-on-clear="null"
          placeholder="选择同事"
          style="width: 220px"
        >
          <el-option
            v-for="option in colleagueOptions"
            :key="option.id"
            :label="option.label"
            :value="option.id"
          />
        </el-select>
        <el-date-picker
          v-model="busyDate"
          type="date"
          value-format="YYYY-MM-DD"
          :clearable="false"
          style="width: 150px"
        />
        <el-button type="primary" @click="loadBusy">查看忙闲</el-button>
      </div>
      <div v-if="busy" class="busy-result">
        <span class="busy-name">{{ busy.displayName || '—' }}</span>
        <span v-if="(busy.busy || []).length === 0" class="busy-empty">当天没有忙碌时段</span>
        <span v-for="slot in busy.busy || []" :key="slot.eventId" class="busy-slot ls-tnum">
          {{ busySlotText(slot) }}
          <span v-if="slot.title" class="busy-title">{{ slot.title }}</span>
        </span>
      </div>
      <p v-else class="busy-empty">选择同事与日期后查看忙闲</p>
    </DataCard>

    <el-dialog
      v-model="dialogVisible"
      :title="form.id ? '编辑日程' : '新建日程'"
      width="600px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="主题" prop="title">
          <el-input v-model="form.title" maxlength="100" placeholder="例如：季度评审" />
        </el-form-item>
        <el-form-item label="全天" prop="allDay">
          <el-switch
            :model-value="form.allDay === 1"
            active-text="全天/跨天"
            inactive-text="指定时段"
            @update:model-value="form.allDay = $event ? 1 : 0"
          />
        </el-form-item>
        <el-form-item label="开始时间" prop="startTime">
          <el-date-picker
            v-model="form.startTime"
            :type="form.allDay === 1 ? 'date' : 'datetime'"
            :format="form.allDay === 1 ? 'YYYY-MM-DD' : 'YYYY-MM-DD HH:mm'"
            :value-format="form.allDay === 1 ? 'YYYY-MM-DDT00:00' : 'YYYY-MM-DDTHH:mm'"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束时间" prop="endTime">
          <el-date-picker
            v-model="form.endTime"
            :type="form.allDay === 1 ? 'date' : 'datetime'"
            :format="form.allDay === 1 ? 'YYYY-MM-DD' : 'YYYY-MM-DD HH:mm'"
            :value-format="form.allDay === 1 ? 'YYYY-MM-DDT00:00' : 'YYYY-MM-DDTHH:mm'"
            style="width: 100%"
          />
          <span v-if="form.allDay === 1" class="ls-field-hint"
            >全天日程的结束日期是「用到哪天」</span
          >
        </el-form-item>
        <el-form-item label="可见性" prop="visibility">
          <el-select v-model="form.visibility" style="width: 100%">
            <el-option
              v-for="option in visibilityOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="受邀人" prop="attendeeUserIds">
          <el-select
            v-model="form.attendeeUserIds"
            multiple
            filterable
            placeholder="选择同事"
            style="width: 100%"
          >
            <el-option
              v-for="option in colleagueOptions"
              :key="option.id"
              :label="option.label"
              :value="option.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="会议室">
          <el-select v-model="form.roomId" clearable placeholder="不预约会议室" style="width: 100%">
            <el-option
              v-for="room in roomOptions"
              :key="room.id"
              :label="roomOptionLabel(room)"
              :value="room.id"
            />
          </el-select>
          <span class="ls-field-hint">需审批的会议室在审批期间已占住时段</span>
        </el-form-item>
        <el-form-item label="地点" prop="location">
          <el-input v-model="form.location" maxlength="100" placeholder="例如：3 层东侧" />
        </el-form-item>
        <el-form-item label="说明" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submit">确定</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog v-model="minutesVisible" title="会议纪要" width="520px" destroy-on-close>
      <p class="ls-dialog-hint">{{ minutesTarget ? minutesTarget.title : '' }}</p>
      <el-input v-model="minutesText" type="textarea" :rows="8" maxlength="2000" show-word-limit />
      <div style="margin-top: 12px; display: flex; align-items: center; gap: 8px">
        <el-input-number
          v-model="minutesDocId"
          :min="1"
          :controls="false"
          placeholder="关联知识库文档 ID（可选）"
          style="flex: 1"
        />
        <el-button v-if="minutesDocId" link type="primary" @click="openMinutesDoc(minutesDocId)">
          前往知识库查看
        </el-button>
      </div>
      <template #footer>
        <div>
          <el-button @click="minutesVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submitMinutes">保存</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { computed, defineComponent, onBeforeUnmount, shallowRef, watch } from 'vue'
import type { FormInstance } from 'element-plus'
import { ElMessage, ElMessageBox } from 'element-plus'
import { PATHS } from '@/router/paths'

import { createEvent, updateEvent } from '@/api/schedule'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  VISIBILITY_OPTIONS,
  emptyEventForm,
  eventCancelRequest,
  eventFormError,
  eventMinutesRequest,
  eventRespondRequest,
  eventWindow,
  minutesFormError,
  eventFormRules,
  eventToForm,
  eventTimeText,
  colleaguesRequest,
  freeBusyRequest,
  myEventsRequest,
  newEventKey,
  presentEventRow,
  shiftDays,
  todayScheduleRequest,
  todayText,
  workRoomOptionsRequest,
  type BusySlotRecord,
  type EventForm,
  type EventRecord,
  type EventRow,
  type FreeBusyRecord,
  type MeetingRoomRecord,
  type ScheduleUserRefRecord,
  type TodayScheduleRecord,
} from '@/config/schedule'
import { failureMessage } from '@/request/request-failure'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { useUserStore } from '@/store/modules/user'
import type { ApiRequestConfig, ApiResponse, EntityId } from '@/types/domain'

/** 模板里的 `scope.row` 是 DefaultRow（全可选），因此方法签名用宽松行类型。 */
type EventTableRow = EventRecord & {
  id?: EntityId
  timeText?: string
  responseLabel?: string
  responseTagType?: 'success' | 'info' | 'danger' | 'primary'
  isPendingInvite?: boolean
  visibilityText?: string
  linkedBookingText?: string
  organizerName?: string | null
}

/** 同事下拉：日程域只按 id 与展示名用，形状最小化（`sysDept/userOptions` 的读面）。 */
interface ColleagueOption {
  id: EntityId
  label: string
}

/**
 * 办事「我的日程」（#390，ADR 0080 §2/§5/§6）：登录即有、构造上只读本人。
 *
 * 三段读：今日卡片（待确认邀请）、区间日程列表、同事忙闲。写动作只发本人能做的：
 * 组织者编辑/取消/记纪要，受邀人响应。全天日程的结束日期按「用到哪天」输入，
 * 由服务端规范成 `[起日 00:00, 止日次日 00:00)`。
 */
export default defineComponent({
  name: 'WorkMySchedule',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const today = createSnapshotRead<TodayScheduleRecord>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const events = createSnapshotRead<EventRecord[]>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const busyOpening = createSnapshotRead<FreeBusyRecord>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const rooms = createSnapshotRead<MeetingRoomRecord[]>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )
    const colleagues = createSnapshotRead<ColleagueOption[]>(
      openRequestScope(recognition, { notifyNormalErrors: false }),
    )

    const actionScope = openRequestScope(recognition, { notifyNormalErrors: false })
    function requestAction<TData>(config: ApiRequestConfig): Promise<ApiResponse<TData>> {
      return actionScope.request<TData>(config)
    }

    const viewMode = shallowRef<'week' | 'today' | 'month'>('week')
    const busyUserId = shallowRef<EntityId | null | undefined>(null)
    const busyDate = shallowRef(todayText())

    const pendingInvites = computed<EventRow[]>(() =>
      (today.value.value?.pendingInvites || []).map(presentEventRow),
    )
    const rows = computed<EventRow[]>(() => (events.value.value || []).map(presentEventRow))
    const busy = computed(() => busyOpening.value.value)
    const roomOptions = computed(() =>
      (rooms.value.value || [])
        .filter((room) => room.id !== undefined)
        .map((room) => ({ ...room, id: room.id as EntityId })),
    )
    const colleagueOptions = computed(() => colleagues.value.value || [])
    const emptyText = computed(() => (events.status.value === 'ready' ? '暂无日程' : ''))
    const rangeTitle = computed(() => {
      const label =
        viewMode.value === 'today' ? '今天' : viewMode.value === 'month' ? '本月' : '本周'
      return `${label}日程`
    })

    async function loadToday(): Promise<void> {
      await today.load(async (scope) => {
        const response = await scope.request<TodayScheduleRecord>(todayScheduleRequest())
        return response.data || { events: [], pendingInvites: [] }
      })
    }

    async function loadEvents(): Promise<void> {
      const window = eventWindow(viewMode.value)
      await events.load(async (scope) => {
        const response = await scope.request<EventRecord[]>(myEventsRequest(window))
        return response.data || []
      })
    }

    function selectedBusyUserId(): EntityId | null {
      const value = busyUserId.value
      if (value === null || value === undefined) return null
      if (typeof value === 'number') {
        return Number.isFinite(value) && value > 0 ? value : null
      }
      const trimmed = String(value).trim()
      return trimmed && trimmed !== '0' ? (value as EntityId) : null
    }

    async function loadBusy(): Promise<void> {
      const userId = selectedBusyUserId()
      if (userId === null) {
        busyOpening.reset()
        return
      }
      const date = busyDate.value
      await busyOpening.load(async (scope) => {
        const response = await scope.request<FreeBusyRecord>(freeBusyRequest(userId, date))
        return response.data || { busy: [] }
      })
    }

    async function loadRooms(): Promise<void> {
      await rooms.load(async (scope) => {
        const response = await scope.request<MeetingRoomRecord[]>(workRoomOptionsRequest())
        return response.data || []
      })
    }

    async function loadColleagues(): Promise<void> {
      await colleagues.load(async (scope) => {
        const response = await scope.request<ScheduleUserRefRecord[]>(colleaguesRequest())
        return (response.data || [])
          .filter((option) => option.id !== undefined)
          .map((option) => ({
            id: option.id as EntityId,
            label: option.displayName || String(option.id),
          }))
      })
    }

    async function loadAll(): Promise<void> {
      await Promise.all([loadToday(), loadEvents(), loadColleagues()])
    }

    watch(viewMode, () => void loadEvents())
    onBeforeUnmount(() => {
      today.release()
      events.release()
      busyOpening.release()
      rooms.release()
      colleagues.release()
    })

    return {
      viewMode,
      busyUserId,
      busyDate,
      pendingInvites,
      rows,
      busy,
      roomOptions,
      colleagueOptions,
      emptyText,
      rangeTitle,
      todayStatus: today.status,
      todayError: today.error,
      eventsStatus: events.status,
      eventsError: events.error,
      busyStatus: busyOpening.status,
      busyError: busyOpening.error,
      roomsStatus: rooms.status,
      roomsError: rooms.error,
      colleaguesStatus: colleagues.status,
      colleaguesError: colleagues.error,
      requestAction,
      visibilityOptions: VISIBILITY_OPTIONS,
      loadToday,
      loadEvents,
      loadBusy,
      loadRooms,
      loadColleagues,
      loadAll,
    }
  },
  data() {
    return {
      dialogVisible: false,
      minutesVisible: false,
      saving: false,
      form: emptyEventForm(),
      minutesTarget: null as EventTableRow | null,
      minutesText: '',
      minutesDocId: null as number | null,
      respondingId: null as EntityId | null,
      cancelingId: null as EntityId | null,
    }
  },
  computed: {
    rules() {
      return eventFormRules()
    },
  },
  created() {
    void this.loadAll()
    void this.loadRooms()
  },
  methods: {
    busySlotText(slot: BusySlotRecord): string {
      return eventTimeText(slot.startTime, slot.endTime, slot.allDay)
    },
    roomOptionLabel(room: MeetingRoomRecord): string {
      const parts = [room.location || '—', `${room.capacity} 人`]
      if (room.needApproval === 1) parts.push('需审批')
      return `${room.name}（${parts.join(' · ')}）`
    },
    openCreate(): void {
      this.form = emptyEventForm()
      this.dialogVisible = true
    },
    openEdit(row: EventTableRow): void {
      this.form = eventToForm(row)
      this.dialogVisible = true
    },
    openMinutes(row: EventTableRow): void {
      this.minutesTarget = row
      this.minutesText = row.summary || ''
      this.minutesDocId = row.minutesDocId != null ? Number(row.minutesDocId) : null
      this.minutesVisible = true
    },
    openMinutesDoc(docId: number | string): void {
      this.minutesVisible = false
      void this.$router.push({ path: PATHS.WORK_KB, query: { docId: String(docId) } })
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
      const error = eventFormError(this.form, room)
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
            await updateEvent(this.form as EventForm, newEventKey())
          } else {
            await createEvent(this.form as EventForm, newEventKey())
          }
        } catch {
          // 请求层已上屏服务端命名 201（时段冲突、审批中拦截等），保持弹窗可改。
          return
        }
        ElMessage({
          message: editing ? '日程已更新' : '日程已创建',
          type: 'success',
          duration: 3000,
        })
        this.dialogVisible = false
        void this.loadAll()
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
    async cancel(row: EventTableRow): Promise<void> {
      if (row.id === undefined) return
      if (this.cancelingId !== null) return
      const id = row.id
      this.cancelingId = id
      try {
        const confirmed = await this.confirmAction(
          `确定取消日程「${row.title || '该日程'}」？取消后不可恢复。`,
          '取消日程',
        )
        if (!confirmed) return
        await this.requestAction(eventCancelRequest(id))
      } catch (error) {
        ElMessage({
          message: failureMessage(error) || '取消日程失败',
          type: 'error',
          duration: 3000,
        })
        return
      } finally {
        this.cancelingId = null
      }
      ElMessage({ message: '日程已取消', type: 'success', duration: 3000 })
      void this.loadAll()
    },
    async respond(row: EventTableRow, responseStatus: number): Promise<void> {
      if (row.id === undefined) return
      if (this.respondingId !== null) return
      const id = row.id
      this.respondingId = id
      try {
        const action = responseStatus === 1 ? '接受' : '拒绝'
        const confirmed = await this.confirmAction(
          `确定${action}日程邀请「${row.title || '（无主题）'}」？`,
          `${action}邀请`,
        )
        if (!confirmed) return
        await this.requestAction(eventRespondRequest(id, responseStatus))
      } catch (error) {
        ElMessage({
          message: failureMessage(error) || '处理邀请失败',
          type: 'error',
          duration: 3000,
        })
        return
      } finally {
        this.respondingId = null
      }
      ElMessage({
        message: responseStatus === 1 ? '已接受邀请' : '已拒绝邀请',
        type: 'success',
        duration: 3000,
      })
      void this.loadAll()
    },
    async submitMinutes(): Promise<void> {
      const target = this.minutesTarget
      if (!target || target.id === undefined) return
      if (this.saving) return
      const problem = minutesFormError(this.minutesText, this.minutesDocId)
      if (problem) {
        ElMessage({ message: problem, type: 'error', duration: 3000 })
        return
      }
      this.saving = true
      try {
        const confirmed = await this.confirmAction(
          '确定保存会议纪要？保存后将覆盖原有纪要内容。',
          '保存纪要',
        )
        if (!confirmed) return
        await this.requestAction(
          eventMinutesRequest(target.id, this.minutesText, this.minutesDocId),
        )
      } catch (error) {
        ElMessage({
          message: failureMessage(error) || '保存纪要失败',
          type: 'error',
          duration: 3000,
        })
        return
      } finally {
        this.saving = false
      }
      ElMessage({ message: '纪要已保存', type: 'success', duration: 3000 })
      this.minutesVisible = false
      void this.loadAll()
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

.pending-list {
  display: flex;
  flex-direction: column;
}

.pending-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 16px;
  border-bottom: 1px solid var(--ls-border-subtle);
}

.pending-row:last-child {
  border-bottom: none;
}

.pending-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.pending-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.pending-meta {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.pending-actions {
  display: flex;
  flex: none;
  gap: 8px;
}

.event-list,
.busy-bar {
  overflow-x: auto;
}

.busy-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}

.busy-result {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px 14px;
  font-size: 13px;
}

.busy-name {
  font-weight: 600;
  color: var(--ls-text-primary);
}

.busy-slot {
  padding: 4px 10px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  color: var(--ls-text-secondary);
}

.busy-title {
  margin-left: 6px;
  color: var(--ls-text-primary);
}

.busy-empty {
  color: var(--ls-text-muted);
  font-size: 13px;
}

@media (max-width: 880px) {
  .actions {
    flex-wrap: wrap;
  }

  .pending-row {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
