<template>
  <div class="ls-page config-page">
    <PageHeader
      title="人事异动"
      subtitle="只读台账：入职、调岗与离职的生效记录；按生效后部门与员工账号快照套数据范围"
    />

    <section class="ls-filter-card">
      <el-form :inline="true" class="ls-filter-form filter-form" @submit.prevent="search">
        <el-form-item label="关键字">
          <el-input v-model="keyword" placeholder="工号 / 姓名" clearable />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="changeTypeFilter" clearable placeholder="全部" style="width: 120px">
            <el-option
              v-for="option in changeTypeOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="部门">
          <el-tree-select
            v-model="deptId"
            :data="deptTree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            check-strictly
            clearable
            default-expand-all
            placeholder="全部部门（生效后）"
            style="width: 200px"
          />
        </el-form-item>
        <el-form-item label="生效日期">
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
          <el-table-column prop="employeeNo" label="工号" width="110" />
          <el-table-column prop="employeeName" label="姓名" width="110" />
          <el-table-column label="类型" width="100" align="center">
            <template #default="scope">
              <el-tag :type="scope.row.changeTypeTagType" size="small">
                {{ scope.row.changeTypeLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="变更前" min-width="150" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.fromText || '—' }}</template>
          </el-table-column>
          <el-table-column label="变更后" min-width="150" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.toText || '—' }}</template>
          </el-table-column>
          <el-table-column label="生效日期" width="120">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.effectiveDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="来源单据" min-width="130" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.sourceText }}</template>
          </el-table-column>
          <el-table-column prop="operatorName" label="操作人" width="110">
            <template #default="scope">{{ scope.row.operatorName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="reason" label="原因" min-width="140" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.reason || '—' }}</template>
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

import { fetchEmployeeDepts } from '@/api/hr'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  CHANGE_TYPE_OPTIONS,
  changeListRequest,
  changeQueryOf,
  presentChangeRecord,
} from '@/config/hr'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type { DeptRecord, EntityId, HrChangeListItem, HrChangeRecord } from '@/types/domain'

/**
 * 人事异动台账（#379，ADR 0071 §异动）：只读分页，无新增/编辑/删除与按钮点。
 *
 * 读端点只判页面 `/business/hr/change`；数据范围落生效后部门快照与员工账号快照。
 */
export default defineComponent({
  name: 'HrChangePage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<HrChangeRecord, HrChangeListItem, Record<string, string | number>>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => changeListRequest(page, size, query),
      present: (record) => presentChangeRecord(record),
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      changeTypeOptions: CHANGE_TYPE_OPTIONS,
    }
  },
  data() {
    return {
      keyword: '',
      changeTypeFilter: '' as '' | number,
      deptId: '' as EntityId | '',
      dateRange: [] as string[],
      deptTree: [] as DeptRecord[],
    }
  },
  mounted() {
    void this.loadDepts()
  },
  methods: {
    async loadDepts(): Promise<void> {
      const response = await this.list.settle(fetchEmployeeDepts())
      this.deptTree = response?.data || []
    },
    search(): void {
      const [beginDate, endDate] = this.dateRange || []
      this.list.search(
        changeQueryOf({
          keyword: this.keyword,
          changeType: this.changeTypeFilter,
          deptId: this.deptId,
          beginDate: beginDate || '',
          endDate: endDate || '',
        }),
      )
    },
    reset(): void {
      this.keyword = ''
      this.changeTypeFilter = ''
      this.deptId = ''
      this.dateRange = []
      this.search()
    },
  },
})
</script>
