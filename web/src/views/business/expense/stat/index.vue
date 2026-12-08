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
        <el-select v-model="deptId" placeholder="部门" clearable class="filter-dept">
          <el-option
            v-for="dept in deptOptions"
            :key="dept.id"
            :label="dept.name"
            :value="dept.id as EntityId"
          />
        </el-select>
        <el-button type="primary" @click="reload">查询</el-button>
      </div>

      <ListLoadError :status="read.status.value" :error="read.error.value" @retry="reload" />
      <el-empty
        v-if="read.status.value === 'ready' && rows.length === 0"
        description="没有统计数据"
      />

      <el-table v-else :data="rows" row-key="rowKey">
        <el-table-column prop="expenseMonth" label="月份" width="120" />
        <el-table-column prop="expenseTypeLabel" label="费用类型" width="120" />
        <el-table-column label="金额" width="160" align="right">
          <template #default="slotProps"
            ><span class="ls-tnum">¥{{ formatAmount(slotProps.row.amount) }}</span></template
          >
        </el-table-column>
        <el-table-column prop="itemCount" label="笔数" width="100" align="right" />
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
  ledgerDeptsRequest,
  presentSummary,
  statMonthlyRequest,
  statSummaryRequest,
} from '@/config/expense'
import type {
  DeptRecord,
  EntityId,
  ExpenseStatRowRecord,
  ExpenseStatSummaryRecord,
} from '@/types/domain'

/**
 * 统计页一次读取的视图：合计卡与月份矩阵同一次快照，任一失败都不覆盖上一次成功结果。
 */
interface ExpenseStatView {
  summary: ExpenseStatSummaryRecord | null
  rows: (ExpenseStatRowRecord & { rowKey: string })[]
}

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
    const read = createSnapshotRead<ExpenseStatView>(scope)
    onBeforeUnmount(() => read.release())
    return { read, scope }
  },
  data() {
    return {
      dateRange: [] as string[],
      deptId: '' as EntityId | '',
      deptOptions: [] as DeptRecord[],
    }
  },
  computed: {
    summaryText(): { monthText: string; yearText: string; unpaidText: string } {
      return presentSummary(this.read.value.value?.summary ?? null)
    },
    rows(): (ExpenseStatRowRecord & { rowKey: string })[] {
      return this.read.value.value?.rows ?? []
    },
  },
  mounted() {
    void this.reload()
    void this.loadDepts()
  },
  methods: {
    formatAmount,
    async loadDepts(): Promise<void> {
      const response = await this.scope.request<DeptRecord[]>(ledgerDeptsRequest())
      this.deptOptions = response.data || []
    },
    params(): Record<string, string | number> {
      const params: Record<string, string | number> = {}
      const [beginDate, endDate] = this.dateRange || []
      if (beginDate) params.beginDate = beginDate
      if (endDate) params.endDate = endDate
      if (this.deptId !== '' && this.deptId !== undefined) params.deptId = this.deptId
      return params
    },
    /**
     * 两个读都走 `createSnapshotRead`（#245）：`scope.request` 直调时，重复点「查询」
     * 会让先发的慢响应覆盖后发的快响应。`read.load` 自带序列号、status 与 error。
     */
    reload(): Promise<void> {
      return this.read.load(async (requestScope) => {
        const [summaryResponse, monthlyResponse] = await Promise.all([
          requestScope.request<ExpenseStatSummaryRecord>(statSummaryRequest(this.params())),
          requestScope.request<ExpenseStatRowRecord[]>(statMonthlyRequest(this.params())),
        ])
        return {
          summary: summaryResponse.data || null,
          rows: (monthlyResponse.data || []).map((row) => ({
            ...row,
            rowKey: `${row.expenseMonth}-${row.expenseType}`,
          })),
        } as ExpenseStatView
      })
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
