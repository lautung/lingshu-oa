<template>
  <div class="ls-page">
    <PageHeader title="审批实例查询" subtitle="检索全员已提交审批单号、流转状态与明细记录" />

    <div class="ls-filter-card">
      <el-form :inline="true" class="filter-form ls-filter-form" @submit.prevent="search">
        <el-form-item label="关键字">
          <el-input v-model="query.keyword" placeholder="审批编号/标题" clearable />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="请选状态" clearable style="width: 140px">
            <el-option
              v-for="item in statusOptions"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="创建时间">
          <el-date-picker
            v-model="createTimes"
            type="datetimerange"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            value-format="yyyy-MM-dd HH:mm:ss"
          />
        </el-form-item>
        <el-form-item class="ls-filter-actions">
          <el-button type="primary" @click="search">搜索</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="view.status === 'loading'" :data="rows" :empty-text="emptyText" stripe>
          <el-table-column
            type="index"
            label="序号"
            width="70"
            align="center"
            :index="list.rowIndex"
          />
          <el-table-column prop="processCode" label="审批编号" min-width="160">
            <template #default="scope">
              <span class="ls-mono">{{ scope.row.processCode }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="title" label="标题" min-width="180" />
          <el-table-column prop="name" label="用户" min-width="100" />
          <el-table-column prop="processTypeName" label="审批类型" min-width="110" />
          <el-table-column prop="processTemplateName" label="审批模板" min-width="120" />
          <el-table-column prop="statusLabel" label="状态" width="100" align="center" />
          <el-table-column prop="createTime" label="创建时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.createTime }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" align="center">
            <template #default="scope">
              <el-button link @click="openDetail(scope.row.detailPath)">查看</el-button>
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

import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  emptyQuery,
  listRequest,
  presentListRecord,
  STATUS_OPTIONS,
} from '@/config/process-instance'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type { ProcessInstanceListItem, ProcessInstanceRecord } from '@/types/domain'

export default defineComponent({
  name: 'ProcessInstanceList',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<
      ProcessInstanceRecord,
      ProcessInstanceListItem,
      Record<string, string | number>
    >({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => listRequest(page, size, query),
      present: presentListRecord,
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
    }
  },
  data() {
    return {
      query: emptyQuery(),
      createTimes: [] as string[],
      statusOptions: STATUS_OPTIONS,
    }
  },
  methods: {
    currentQuery(): Record<string, string | number> {
      const query: Record<string, string | number> = { ...this.query }
      if (this.createTimes && this.createTimes.length === 2) {
        query.createTimeBegin = this.createTimes[0]
        query.createTimeEnd = this.createTimes[1]
      } else {
        query.createTimeBegin = ''
        query.createTimeEnd = ''
      }
      return query
    },
    search() {
      this.list.search(this.currentQuery())
    },
    reset() {
      this.query = emptyQuery()
      this.createTimes = []
      this.search()
    },
    openDetail(detailPath: string) {
      if (!detailPath) return
      void this.$router.push(detailPath)
    },
  },
})
</script>
