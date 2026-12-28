<template>
  <div class="ls-page workbench-page">
    <header class="workbench-head">
      <div class="workbench-head-text">
        <div class="workbench-meta-top">
          <span class="workbench-date ls-tnum">{{ dateLabel }}</span>
          <span v-if="userStore.name" class="meta-sep">·</span>
          <span v-if="userStore.name" class="workbench-user">欢迎回来，{{ userStore.name }}</span>
        </div>
        <h2 class="workbench-title">工作台</h2>
        <p class="workbench-meta">
          <span class="pending-headline ls-tnum">{{ headline }}</span>
        </p>
      </div>
      <div class="workbench-actions">
        <el-button @click="go(PATHS.WORK_START)">
          <el-icon class="btn-icon"><component :is="shellIcon('Plus')" /></el-icon>
          发起审批
        </el-button>
        <el-button type="primary" @click="go(PATHS.WORK_PENDING)">
          <el-icon class="btn-icon"><component :is="shellIcon('CircleCheck')" /></el-icon>
          处理待办
        </el-button>
      </div>
    </header>

    <div
      v-if="status === 'loading'"
      class="ls-card workbench-skeleton"
      :data-rows="WORKBENCH_SKELETON_ROWS"
    >
      <el-skeleton :rows="WORKBENCH_SKELETON_ROWS" animated />
    </div>

    <ListLoadError v-else-if="status === 'failed'" status="failed" :error="error" @retry="load" />

    <template v-else>
      <div class="kpi-grid">
        <button
          v-for="kpi in kpis"
          :key="kpi.key"
          type="button"
          class="kpi-card"
          :class="{ 'is-primary': kpi.emphasis }"
          @click="go(kpi.path)"
        >
          <span class="kpi-top">
            <span class="kpi-label">{{ kpi.label }}</span>
            <span class="kpi-arrow">→</span>
          </span>
          <span class="kpi-bottom">
            <strong class="kpi-value ls-tnum">{{ kpi.value }}</strong>
            <span class="kpi-hint" :class="{ 'is-pill': kpi.emphasis }">
              <span v-if="kpi.emphasis" class="kpi-dot" />
              {{ kpi.hint }}
            </span>
          </span>
        </button>
      </div>

      <div class="workbench-grid">
        <DataCard title="今日日程" no-padding class="schedule-card">
          <template #header-extra>
            <el-button link size="small" class="card-link" @click="go(PATHS.WORK_MY_SCHEDULE)">
              我的日程 →
            </el-button>
          </template>

          <div class="schedule-body">
            <ListLoadError
              v-if="scheduleStatus === 'failed'"
              status="failed"
              :error="scheduleError"
              @retry="loadSchedule"
            />
            <div v-else-if="scheduleStatus === 'loading'" class="schedule-empty">
              正在读取今日日程…
            </div>
            <template v-else>
              <div v-if="schedule.events.length === 0" class="schedule-empty">今天没有日程</div>
              <ul v-else class="schedule-list">
                <li v-for="event in schedule.events" :key="event.id" class="schedule-row">
                  <span class="schedule-time ls-tnum">{{ scheduleTime(event) }}</span>
                  <span class="schedule-title">{{ event.title }}</span>
                  <el-tag v-if="event.myResponse === 0" size="small" type="info">待确认</el-tag>
                  <span v-if="event.linkedBookingText" class="schedule-meta">
                    {{ event.linkedBookingText }}
                  </span>
                </li>
              </ul>
              <p v-if="schedule.hasMoreEvents" class="schedule-more">
                还有更多日程，去「我的日程」查看全部
              </p>

              <template v-if="schedule.pendingInvites.length > 0">
                <h4 class="schedule-subtitle">待确认邀请</h4>
                <ul class="schedule-list">
                  <li
                    v-for="invite in schedule.pendingInvites"
                    :key="invite.id"
                    class="schedule-row"
                  >
                    <span class="schedule-time ls-tnum">{{ scheduleTime(invite) }}</span>
                    <span class="schedule-title">{{ invite.title }}</span>
                    <span class="schedule-meta">{{ invite.organizerName || '—' }}</span>
                    <span class="schedule-invite-actions">
                      <el-button
                        link
                        type="success"
                        size="small"
                        :loading="respondingInviteId === invite.id"
                        :disabled="respondingInviteId !== null"
                        @click="respondInvite(invite, 1)"
                      >
                        接受
                      </el-button>
                      <el-button
                        link
                        size="small"
                        :loading="respondingInviteId === invite.id"
                        :disabled="respondingInviteId !== null"
                        @click="respondInvite(invite, 2)"
                      >
                        拒绝
                      </el-button>
                    </span>
                  </li>
                </ul>
                <p v-if="schedule.hasMoreInvites" class="schedule-more">
                  还有更多待确认邀请，去「我的日程」处理
                </p>
              </template>
            </template>
          </div>
        </DataCard>

        <DataCard title="近期审批" no-padding class="recent-card">
          <template #header-extra>
            <el-button link size="small" class="card-link" @click="go(PATHS.WORK_PENDING)">
              查看全部 →
            </el-button>
          </template>

          <div v-if="recent.length === 0" class="workbench-empty">
            <el-empty description="当前没有待处理事项">
              <el-button type="primary" class="empty-start" @click="go(PATHS.WORK_START)">
                发起审批
              </el-button>
            </el-empty>
          </div>

          <div v-else class="ls-table-scroll">
            <el-table
              :data="recent"
              size="small"
              row-key="rowKey"
              class="recent-table"
              @row-click="openRecent"
            >
              <el-table-column prop="title" label="标题" min-width="170" show-overflow-tooltip />
              <el-table-column prop="processTypeName" label="类型" width="108" />
              <el-table-column prop="name" label="发起人" width="94" />
              <el-table-column label="状态" width="96">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.statusTagType">{{ row.statusLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="createTime" label="提交时间" width="160" />
            </el-table>
          </div>
        </DataCard>

        <aside class="workbench-side">
          <DataCard title="公告" no-padding class="notice-card">
            <template #header-extra>
              <span class="unread-count ls-tnum">{{ unreadLabel }}</span>
              <el-button link size="small" class="card-link" @click="go(PATHS.NOTICE)">
                全部
              </el-button>
            </template>

            <ul v-if="notices.length" class="notice-list">
              <li v-for="notice in notices" :key="notice.id">
                <button type="button" class="notice-item" @click="openNotice(notice)">
                  <span class="notice-dot" :class="{ unread: !notice.read }" />
                  <span class="notice-body">
                    <span class="notice-title">{{ notice.title }}</span>
                    <small class="notice-meta ls-tnum">
                      <DictTag :dict-type="DICT_TYPES.noticeType" :value="notice.type" />
                      <span>·</span>
                      <span>{{ notice.publishTime }}</span>
                    </small>
                  </span>
                </button>
              </li>
            </ul>
            <p v-else class="notice-empty">暂无未读公告</p>
          </DataCard>

          <DataCard title="快捷入口" class="quick-card">
            <div class="quick-grid">
              <button
                v-for="link in quickLinks"
                :key="link.key"
                type="button"
                class="quick-link"
                @click="go(link.path)"
              >
                <span class="quick-icon-wrap">
                  <el-icon class="quick-icon"><component :is="shellIcon(link.icon)" /></el-icon>
                </span>
                <span class="quick-title">{{ link.title }}</span>
              </button>
            </div>
          </DataCard>
        </aside>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, shallowRef } from 'vue'
import { useRouter } from 'vue-router'

import DataCard from '@/components/DataCard.vue'
import DictTag from '@/components/DictTag.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import { DICT_TYPES } from '@/config/dict'
import { eventRespondRequest, eventTimeText, type EventRecord } from '@/config/schedule'
import { createNoticeUnreadSource } from '@/notice/unread'
import { failureMessage } from '@/request/request-failure'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { PATHS, noticeDetailPath } from '@/router/paths'
import { shellIcon } from '@/shell/shell-icons'
import { useUserStore } from '@/store/modules/user'
import type {
  NoticeFeedItem,
  PageResult,
  PresentedWorkListRecord,
  ProcessInstanceRecord,
} from '@/types/domain'
import {
  WORKBENCH_SKELETON_ROWS,
  formatWorkbenchDate,
  presentWorkbench,
  workbenchRequests,
  workbenchSchedule,
  workbenchTotals,
  type WorkbenchView,
} from '@/work/workbench'
import { ElMessage } from 'element-plus'
import type { EventRow, TodayScheduleRecord } from '@/config/schedule'
import type { EntityId } from '@/types/domain'

defineOptions({ name: 'WorkbenchPage' })

const router = useRouter()
const userStore = useUserStore()
const recognition = userStore.recognition
if (!recognition) throw new Error('认出 module 尚未接入')

/** 一次页面打开一个请求作用域：身份变化后迟到的读取不再画到当前用户页面。 */
const scope = openRequestScope(recognition, { notifyNormalErrors: false })
const requests = workbenchRequests()
/**
 * 公告复用 #219 的读数源（类型/时间/读态投影也在那一处），只做首屏一次读取；
 * 60 秒轮询的唯一实例仍是顶栏铃铛，工作台不另起定时器。
 */
const noticeSource = createNoticeUnreadSource((config) => scope.request(config))

const workbenchRead = createSnapshotRead<WorkbenchView>(scope)
/** 今日日程是独立读（#390）：与四张 KPI/公告互不阻塞，失败也不连坐主卡。 */
const scheduleRead = createSnapshotRead<TodayScheduleRecord>(scope)
const { status, error, value: data } = workbenchRead
const { status: scheduleStatus, error: scheduleError } = scheduleRead
const respondingInviteId = shallowRef<EntityId | null>(null)
const today = shallowRef(new Date())

const dateLabel = computed(() => formatWorkbenchDate(today.value))
const headline = computed(() => {
  if (status.value === 'loading') return '正在读取待处理…'
  if (status.value === 'failed') return '工作台数据加载失败'
  return data.value?.pendingHeadline || '当前没有待处理事项'
})
const kpis = computed(() => data.value?.kpis || [])
const recent = computed(() => data.value?.recent || [])
const notices = computed(() => data.value?.notices || [])
const quickLinks = computed(() => data.value?.quickLinks || [])
const schedule = computed(() => workbenchSchedule(scheduleRead.value.value))
const unreadLabel = computed(() => {
  const count = data.value?.unreadCount || 0
  return count > 0 ? `${count} 条未读` : '暂无未读'
})

function loadSchedule(): Promise<void> {
  return scheduleRead.load(async (requestScope) => {
    const response = await requestScope.request<TodayScheduleRecord>(requests.schedule)
    return response.data || { events: [], pendingInvites: [] }
  })
}

/** 当日时段文案：全天给「全天」，否则只给 `HH:mm` 区间（卡面按日看，不重复日期）。 */
function scheduleTime(event: EventRow): string {
  if (event.allDay === 1) return '全天'
  const text = eventTimeText(event.startTime, event.endTime, event.allDay)
  return text.includes(' - ') ? text.slice(text.indexOf(' ') + 1) : text
}

async function respondInvite(invite: EventRow, responseStatus: number): Promise<void> {
  if (respondingInviteId.value !== null) return
  const id = invite.id as EntityId
  respondingInviteId.value = id
  try {
    // 走页面 scope：身份切换后迟到的响应不再上屏（respondEvent 直发会绕过这层）。
    await scope.request<EventRecord>(eventRespondRequest(id, responseStatus))
  } catch (error) {
    ElMessage({
      message: failureMessage(error) || '处理邀请失败',
      type: 'error',
      duration: 3000,
    })
    return
  } finally {
    respondingInviteId.value = null
  }
  ElMessage({
    message: responseStatus === 1 ? '已接受邀请' : '已拒绝邀请',
    type: 'success',
    duration: 3000,
  })
  await loadSchedule()
}

function load(): Promise<void> {
  return workbenchRead.load(async (requestScope) => {
    const [pending, processed, started, copied, recentPage, unread, unreadCount] =
      await Promise.all([
        requestScope.request<PageResult<ProcessInstanceRecord>>(requests.total.pending),
        requestScope.request<PageResult<ProcessInstanceRecord>>(requests.total.processed),
        requestScope.request<PageResult<ProcessInstanceRecord>>(requests.total.started),
        requestScope.request<PageResult<ProcessInstanceRecord>>(requests.total.copied),
        requestScope.request<PageResult<ProcessInstanceRecord>>(requests.recent),
        noticeSource.recent(),
        noticeSource.count(),
      ])

    return presentWorkbench({
      totals: workbenchTotals({
        pending: pending.data,
        processed: processed.data,
        started: started.data,
        copied: copied.data,
      }),
      recentPage: recentPage.data,
      notices: unread,
      unreadCount,
    })
  })
}

function go(path: string): void {
  void router.push(path)
}

function openRecent(row: PresentedWorkListRecord): void {
  if (row.detailPath) go(row.detailPath)
}

function openNotice(notice: NoticeFeedItem): void {
  if (notice.id === '' || notice.id == null) return
  go(noticeDetailPath(notice.id))
}

onMounted(() => {
  void load()
  void loadSchedule()
})
onBeforeUnmount(() => {
  workbenchRead.release()
  scheduleRead.release()
})
</script>

<style lang="scss" scoped>
.workbench-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px 16px;
  flex-wrap: wrap;
}

.workbench-head-text {
  min-width: 0;
}

.workbench-meta-top {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 500;
  color: var(--ls-text-muted);
}

.meta-sep {
  color: var(--ls-border-strong);
}

.workbench-title {
  margin: 4px 0 4px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--ls-text-primary);
}

.workbench-meta {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.workbench-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  flex-shrink: 0;
}

.btn-icon {
  margin-right: 4px;
}

.workbench-skeleton {
  padding: 20px;
}

.schedule-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px 16px;
}

.schedule-empty {
  color: var(--ls-text-muted);
  font-size: 13px;
}

.schedule-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.schedule-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border: 1px solid var(--ls-border-subtle);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  font-size: 13px;
}

.schedule-time {
  flex: none;
  font-weight: 600;
  color: var(--ls-text-secondary);
}

.schedule-title {
  min-width: 0;
  color: var(--ls-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.schedule-meta {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.schedule-invite-actions {
  display: flex;
  gap: 4px;
  margin-left: auto;
}

.schedule-subtitle {
  margin: 6px 0 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--ls-text-muted);
}

.schedule-more {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.kpi-card {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 14px;
  min-width: 0;
  padding: 16px 18px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md);
  background: var(--ls-surface);
  color: var(--ls-text-primary);
  text-align: left;
  cursor: pointer;
  box-shadow: var(--ls-shadow-xs);
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease,
    transform 0.15s ease;
}

.kpi-card:hover,
.kpi-card:focus-visible {
  border-color: var(--ls-primary-border);
  box-shadow: var(--ls-shadow-sm);
  transform: translateY(-1px);
  outline: none;
}

.kpi-card.is-primary {
  border-color: var(--ls-primary-border);
  background: linear-gradient(135deg, var(--ls-primary-tint) 0%, var(--ls-surface) 75%);
}

.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.kpi-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--ls-text-secondary);
}

.kpi-card.is-primary .kpi-label {
  color: var(--ls-primary);
}

.kpi-arrow {
  font-size: 13px;
  color: var(--ls-text-subtle);
  transition: transform 0.15s ease;
}

.kpi-card:hover .kpi-arrow {
  transform: translateX(2px);
  color: var(--ls-primary);
}

.kpi-bottom {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.kpi-value {
  font-size: 28px;
  line-height: 1.05;
  font-weight: 700;
  letter-spacing: -0.02em;
}

.kpi-card.is-primary .kpi-value {
  color: var(--ls-primary);
}

.kpi-hint {
  font-size: 11px;
  color: var(--ls-text-muted);
}

.kpi-hint.is-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: var(--ls-radius-pill);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-weight: 500;
}

.kpi-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
}

.workbench-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.65fr) minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}

.workbench-side {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.unread-count {
  padding: 2px 8px;
  border-radius: var(--ls-radius-pill);
  background: var(--ls-surface-subtle);
  font-size: 11px;
  font-weight: 500;
  color: var(--ls-text-secondary);
}

.recent-table {
  min-width: 620px;
}

.recent-table :deep(.el-table__row) {
  cursor: pointer;
}

.workbench-empty {
  padding: 28px 16px;
}

.notice-list {
  list-style: none;
  margin: 0;
  padding: 4px 16px 8px;
}

.notice-item {
  display: flex;
  gap: 10px;
  width: 100%;
  padding: 10px 0;
  border: 0;
  border-bottom: 1px solid var(--ls-border-subtle);
  background: transparent;
  color: var(--ls-text-primary);
  text-align: left;
  cursor: pointer;
}

.notice-list li:last-child .notice-item {
  border-bottom: 0;
}

.notice-item:hover .notice-title,
.notice-item:focus-visible .notice-title {
  color: var(--ls-primary);
}

.notice-item:focus-visible {
  outline: none;
}

.notice-dot {
  width: 7px;
  height: 7px;
  margin-top: 6px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--ls-border-strong);
}

.notice-dot.unread {
  background: var(--ls-danger);
}

.notice-body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.notice-title {
  overflow: hidden;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.45;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.notice-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  color: var(--ls-text-muted);
}

.notice-empty {
  margin: 0;
  padding: 24px 16px;
  font-size: 13px;
  color: var(--ls-text-muted);
  text-align: center;
}

.quick-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.quick-link {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  color: var(--ls-text-primary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    background-color 0.15s ease,
    color 0.15s ease;
}

.quick-link:hover,
.quick-link:focus-visible {
  border-color: var(--ls-primary-border);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  outline: none;
}

.quick-icon-wrap {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface);
  border: 1px solid var(--ls-border-subtle);
  color: var(--ls-primary);
  flex-shrink: 0;
}

.quick-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (max-width: 1180px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .workbench-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 720px) {
  .kpi-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .workbench-head {
    align-items: flex-start;
  }

  .workbench-actions {
    width: 100%;
  }
}
</style>
