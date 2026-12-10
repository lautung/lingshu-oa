<template>
  <div class="ls-page ls-page--narrow my-attendance-page">
    <PageHeader title="今日打卡">
      <template v-if="today" #subtitle>
        <div class="date-line ls-tnum">
          <span>{{ today.date }} {{ today.weekdayLabel }}</span>
          <el-tag size="small" :type="dayTypeTagType">{{ today.dayTypeLabel }}</el-tag>
          <span v-if="today.groupName" class="group-name">· {{ today.groupName }}</span>
        </div>
      </template>
      <template #actions>
        <div class="clock-chip ls-mono" aria-label="业务时区实时时钟">{{ clockText }}</div>
      </template>
    </PageHeader>

    <ListLoadError :status="status" :error="error" @retry="retry" />

    <template v-if="status === 'ready' && today">
      <DataCard v-if="!today.hasGroup">
        <el-empty description="未加入考勤组，暂不能打卡" />
      </DataCard>

      <template v-else>
        <section class="ls-card ls-card--padded shift-card">
          <div class="shift-head">
            <span class="ls-section-title">{{
              today.shift ? today.shift.name : '未绑定班次'
            }}</span>
            <span class="shift-server-note">打卡以服务器时间为准</span>
          </div>
          <div v-if="today.shift" class="shift-meta ls-tnum">
            <div class="shift-pill">
              <span class="shift-pill-label">工作时段</span>
              <strong class="shift-pill-val">{{ today.shift.timeRange }}</strong>
            </div>
            <div class="shift-pill">
              <span class="shift-pill-label">午休时段</span>
              <strong class="shift-pill-val">{{ today.shift.lunchText }}</strong>
            </div>
            <div class="shift-pill">
              <span class="shift-pill-label">宽限分钟</span>
              <strong class="shift-pill-val">{{ today.shift.graceMinutes }} 分钟</strong>
            </div>
          </div>
        </section>

        <div class="punch-grid">
          <section
            class="ls-card punch-card"
            :class="{ 'is-completed': Boolean(today.clockInTime) }"
          >
            <div class="punch-card-top">
              <h3 class="punch-title">上班卡</h3>
              <span
                class="ls-status-pill"
                :class="today.clockInTime ? 'ls-status-pill--success' : 'ls-status-pill--info'"
              >
                <span class="ls-status-pill__dot" />
                {{ today.clockInTime ? '已打卡' : '待打卡' }}
              </span>
            </div>
            <p class="punch-state ls-tnum" :class="{ 'is-done': today.clockInTime }">
              {{ today.clockInLabel }}
            </p>
            <el-button
              type="primary"
              size="large"
              class="punch-button"
              :disabled="!canPunch || punching"
              @click="punch(1)"
            >
              上班打卡
            </el-button>
          </section>

          <section
            class="ls-card punch-card"
            :class="{ 'is-completed': Boolean(today.clockOutTime) }"
          >
            <div class="punch-card-top">
              <h3 class="punch-title">下班卡</h3>
              <span
                class="ls-status-pill"
                :class="today.clockOutTime ? 'ls-status-pill--success' : 'ls-status-pill--info'"
              >
                <span class="ls-status-pill__dot" />
                {{ today.clockOutTime ? '已打卡' : '待打卡' }}
              </span>
            </div>
            <p class="punch-state ls-tnum" :class="{ 'is-done': today.clockOutTime }">
              {{ today.clockOutLabel }}
            </p>
            <el-button
              type="primary"
              size="large"
              class="punch-button"
              :disabled="!canPunch || punching"
              @click="punch(2)"
            >
              下班打卡
            </el-button>
          </section>
        </div>

        <p v-if="!today.workday" class="rest-hint">今日无排班，无需打卡</p>

        <nav class="quick-links" aria-label="考勤快捷导航">
          <a
            class="quick-link"
            :href="PATHS.WORK_MY_ATTENDANCE_RECORD"
            @click.prevent="goTo(PATHS.WORK_MY_ATTENDANCE_RECORD)"
          >
            查看本月考勤记录
          </a>
          <a
            class="quick-link"
            :href="PATHS.WORK_MY_APPLICATIONS"
            @click.prevent="goTo(PATHS.WORK_MY_APPLICATIONS)"
          >
            发起请假 / 加班申请
          </a>
        </nav>
      </template>
    </template>
  </div>
</template>

<script lang="ts">
import { computed, defineComponent, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

import { punchAttendance } from '@/api/attendance'
import { businessClock } from '@/config/business-date'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  PUNCH_SLOT_IN,
  PUNCH_SLOT_OUT,
  attendanceDayTypeTagType,
  canPunchToday,
  presentToday,
  presentTodayCard,
  todayRequest,
} from '@/config/attendance'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { PATHS } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import type { AttendanceTodayRecord } from '@/types/domain'

/**
 * 办事打卡（#279，ADR 0073）：登录即有，不套后台页面授予与数据范围。
 * 今日班次与两张卡状态来自服务器；打卡一律服务器时间，可重复打
 * （上班取最早、下班取最晚由服务端推导）。窄屏下卡片纵向堆叠。
 *
 * 页头钟面按业务时刻（`businessClock()`，#409）显示：打卡结果以服务端 +08:00 为准，
 * 钟面跟浏览器墙钟走会让异地用户看到「现在 10:00」而打卡记成 18:00。
 */
export default defineComponent({
  name: 'WorkMyAttendance',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const router = useRouter()
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const scope = openRequestScope(recognition, { notifyNormalErrors: false })
    const opening = createSnapshotRead<ReturnType<typeof presentToday>>(scope)
    const punching = ref(false)
    const clockText = shallowRef(businessClock())
    let clockTimer: ReturnType<typeof setInterval> | undefined

    async function load(): Promise<void> {
      await opening.load(async (requestScope) => {
        const response = await requestScope.request<AttendanceTodayRecord>(todayRequest())
        return presentToday(response.data || {})
      })
    }

    const today = computed(() => presentTodayCard(opening.value.value))
    const canPunch = computed(() => canPunchToday(today.value))
    const dayTypeTagType = computed(() => attendanceDayTypeTagType(today.value?.dayType))

    function goTo(path: string): void {
      if (router) {
        void router.push(path)
      }
    }

    async function punch(slot: number): Promise<void> {
      if (punching.value || !canPunch.value) return
      punching.value = true
      try {
        const response = await punchAttendance(slot)
        opening.reset(presentToday(response.data || {}))
        ElMessage.success(slot === PUNCH_SLOT_OUT ? '下班打卡成功' : '上班打卡成功')
      } catch {
        // 请求层已上屏失败文案；打卡状态保持原样，用户可重试。
      } finally {
        punching.value = false
      }
    }

    onMounted(() => {
      void load()
      clockTimer = setInterval(() => {
        clockText.value = businessClock()
      }, 1000)
    })
    onBeforeUnmount(() => {
      if (clockTimer) clearInterval(clockTimer)
      opening.release()
    })

    return {
      today,
      canPunch,
      punching,
      clockText,
      dayTypeTagType,
      status: opening.status,
      error: opening.error,
      retry: () => void load(),
      punch,
      goTo,
      PATHS,
      PUNCH_SLOT_IN,
      PUNCH_SLOT_OUT,
    }
  },
})
</script>

<style lang="scss" scoped>
.date-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.group-name {
  color: var(--ls-text-muted);
}

.clock-chip {
  padding: 6px 12px;
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border);
  font-size: 16px;
  font-weight: 700;
  color: var(--ls-text-primary);
  letter-spacing: 0.04em;
}

.shift-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}

.shift-server-note {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.shift-meta {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.shift-pill {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 10px 12px;
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border-subtle);
}

.shift-pill-label {
  font-size: 11px;
  color: var(--ls-text-muted);
}

.shift-pill-val {
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.punch-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.punch-card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px;
}

.punch-card.is-completed {
  border-color: var(--ls-success);
}

.punch-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.punch-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.punch-state {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: var(--ls-text-muted);
}

.punch-state.is-done {
  color: var(--ls-success);
}

.punch-button {
  width: 100%;
}

.rest-hint {
  margin: 0;
  padding: 12px 16px;
  border-radius: var(--ls-radius-md);
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border);
  font-size: 13px;
  color: var(--ls-text-secondary);
  text-align: center;
}

.quick-links {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 12px 24px;
}

.quick-link {
  font-size: 13px;
  font-weight: 500;
  color: var(--ls-primary);
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}

@media (max-width: 720px) {
  .shift-meta,
  .punch-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
