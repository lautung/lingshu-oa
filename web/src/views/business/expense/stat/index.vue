<template>
  <div class="ls-page expense-stat-page">
    <PageHeader
      title="报销统计"
      subtitle="只统计已通过的报销单；付款与否不影响统计，归月按费用发生日期"
    />

    <div class="summary-cards">
      <DataCard class="summary-card">
        <p class="summary-label">本月已通过</p>
        <p class="summary-value ls-tnum">¥{{ summaryText.monthText }}</p>
      </DataCard>
      <DataCard class="summary-card">
        <p class="summary-label">本年已通过</p>
        <p class="summary-value ls-tnum">¥{{ summaryText.yearText }}</p>
      </DataCard>
      <DataCard class="summary-card">
        <p class="summary-label">已通过待付款</p>
        <p class="summary-value ls-tnum">¥{{ summaryText.unpaidText }}</p>
      </DataCard>
    </div>

    <DataCard>
      <div class="filter-bar">
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="明细起"
          end-placeholder="明细止"
        />
        <el-button type="primary" @click="load">查询</el-button>
      </div>

      <ListLoadError :status="status" :error="error" @retry="load" />
      <el-empty v-if="status === 'ready' && rows.length === 0" description="没有统计数据" />

      <el-table v-else :data="rows" row-key="rowKey">
        <el-table-column prop="expenseMonth" label="月份" width="120" />
        <el-table-column prop="expenseTypeLabel" label="费用类型" width="120" />
        <el-table-column label="金额" width="160" align="right">
          <template #default="slotProps"
            ><span class="ls-tnum">¥{{ formatAmount(slotProps.row.amount) }}</span></template
          >
        </el-table-column>
        <el-table-column prop="claimCount" label="笔数" width="100" align="right" />
      </el-table>
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { useUserStore } from '@/store/modules/user'
import {
  formatAmount,
  presentSummary,
  statMonthlyRequest,
  statSummaryRequest,
} from '@/config/expense'
import type { ExpenseStatRowRecord, ExpenseStatSummaryRecord } from '@/types/domain'

/**
 * 报销统计（#386，ADR 0072）：三张合计卡 + 月份 × 费用类型表格。
 * 只判页面授予（无按钮点），全部派生查询、只计已通过。
 */
export default defineComponent({
  name: 'ExpenseStatPage',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const scope = openRequestScope(recognition, { notifyNormalErrors: false })
    const read = createSnapshotRead(scope)
    onBeforeUnmount(() => read.release())
    return { read, scope }
  },
  data() {
    return {
      dateRange: [] as string[],
      summary: null as ExpenseStatSummaryRecord | null,
      rows: [] as (ExpenseStatRowRecord & { rowKey: string })[],
      status: 'loading' as 'loading' | 'ready' | 'failed',
      error: '',
    }
  },
  computed: {
    summaryText(): { monthText: string; yearText: string; unpaidText: string } {
      return presentSummary(this.summary)
    },
  },
  mounted() {
    void this.load()
  },
  methods: {
    formatAmount,
    params(): Record<string, string | number> {
      const params: Record<string, string | number> = {}
      const [beginDate, endDate] = this.dateRange || []
      if (beginDate) params.beginDate = beginDate
      if (endDate) params.endDate = endDate
      return params
    },
    async load(): Promise<void> {
      this.status = 'loading'
      this.error = ''
      try {
        const [summaryResponse, monthlyResponse] = await Promise.all([
          this.scope.request<ExpenseStatSummaryRecord>(statSummaryRequest(this.params())),
          this.scope.request<ExpenseStatRowRecord[]>(statMonthlyRequest(this.params())),
        ])
        this.summary = summaryResponse.data
        this.rows = (monthlyResponse.data || []).map((row) => ({
          ...row,
          rowKey: `${row.expenseMonth}-${row.expenseType}`,
        }))
        this.status = 'ready'
      } catch (failure) {
        this.error = failure instanceof Error ? failure.message : ''
        this.status = 'failed'
      }
    },
  },
})
</script>

<style scoped lang="scss">
.expense-stat-page {
  .summary-cards {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
    margin-bottom: 12px;
  }

  .summary-label {
    margin: 0;
    color: var(--ls-text-muted);
    font-size: 12px;
  }

  .summary-value {
    margin: 6px 0 0;
    font-size: 24px;
    font-weight: 600;
  }

  .filter-bar {
    display: flex;
    gap: 10px;
    align-items: center;
    flex-wrap: wrap;
    margin-bottom: 12px;
  }

  @media (max-width: 900px) {
    .summary-cards {
      grid-template-columns: 1fr;
    }
  }
}
</style>
