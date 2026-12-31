<template>
  <div class="ls-page process-exception-page">
    <PageHeader
      title="审批异常清单"
      subtitle="查看数据范围内的阻塞原因并改派失去处理资格的任务，默认不展示审批正文与附件"
    />

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table
          v-loading="view.status === 'loading'"
          :data="rows"
          :empty-text="emptyText"
          row-key="rowKey"
          stripe
        >
          <el-table-column
            type="index"
            label="序号"
            width="70"
            align="center"
            :index="list.rowIndex"
          />
          <el-table-column label="审批" min-width="190">
            <template #default="scope">
              <div class="ls-mono">{{ scope.row.processLabel }}</div>
              <div>{{ scope.row.title || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="applicantName" label="申请人" min-width="100" />
          <el-table-column prop="processTemplateName" label="审批模板" min-width="120" />
          <el-table-column label="异常类型" min-width="130">
            <template #default="scope">
              <el-tag :type="scope.row.reassignable ? 'warning' : 'danger'" size="small">
                {{ scope.row.exceptionTypeLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="phaseLabel" label="阶段" width="100" align="center" />
          <el-table-column label="节点" min-width="120">
            <template #default="scope">{{ scope.row.nodeName || '—' }}</template>
          </el-table-column>
          <el-table-column prop="taskSummary" label="任务" min-width="150" />
          <el-table-column prop="handlerLabel" label="处理人" min-width="100" />
          <el-table-column prop="reason" label="原因" min-width="200" />
          <el-table-column label="发生时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.occurredAtText }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100" align="center">
            <template #default="scope">
              <el-button
                v-if="scope.row.reassignable"
                v-hasPermi="permissions.reassign"
                link
                type="primary"
                @click="openReassign(scope.row)"
              >
                改派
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

    <DataCard
      title="改派留痕"
      subtitle="记录原处理人、新处理人、操作者、时间与必填原因"
      class="reassign-trail-card"
    >
      <div class="ls-table-scroll">
        <el-table
          v-loading="trailView.status === 'loading'"
          :data="trailRows"
          :empty-text="trailEmptyText"
          row-key="id"
          stripe
        >
          <el-table-column label="审批" min-width="190">
            <template #default="scope">
              <div class="ls-mono">{{ scope.row.processLabel }}</div>
              <div>{{ scope.row.title || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="applicantName" label="申请人" min-width="100" />
          <el-table-column prop="previousUserLabel" label="原处理人" min-width="100" />
          <el-table-column prop="targetUserLabel" label="新处理人" min-width="100" />
          <el-table-column prop="operateUser" label="操作者" min-width="100" />
          <el-table-column prop="reason" label="原因" min-width="200" />
          <el-table-column label="时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.createTimeText }}</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <ListPagination
          :page="trailView.page"
          :size="trailView.size"
          :total="trailView.total"
          @page-change="trailList.handlePageChange"
          @size-change="trailList.handleSizeChange"
        />
      </template>
    </DataCard>

    <el-dialog v-model="reassignVisible" title="异常改派" width="520px" destroy-on-close>
      <p class="dialog-hint">
        仅在人员不存在、账号停用等可核实异常时允许改派；正常处理人请沿用转办。
        改派只更换未完成任务的处理人，不重置已完成决定。
      </p>
      <div v-if="currentRow" class="ls-kv-grid">
        <div class="ls-kv-item">
          <span class="ls-kv-label">审批</span>
          <span class="ls-kv-value">{{ currentRow.title || currentRow.processLabel }}</span>
        </div>
        <div class="ls-kv-item">
          <span class="ls-kv-label">原处理人</span>
          <span class="ls-kv-value">{{ currentRow.handlerLabel }}</span>
        </div>
        <div class="ls-kv-item">
          <span class="ls-kv-label">异常原因</span>
          <span class="ls-kv-value">{{ currentRow.reason || '—' }}</span>
        </div>
      </div>
      <el-form ref="reassignFormRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="改派目标" prop="targetUserId">
          <el-select
            v-model="form.targetUserId"
            filterable
            placeholder="选择新处理人"
            :loading="targetLoading"
            class="dialog-select"
          >
            <el-option
              v-for="target in targets"
              :key="target.id"
              :label="target.name || String(target.id)"
              :value="target.id"
            />
          </el-select>
          <p v-if="targetError" role="alert" class="target-error">{{ targetError }}</p>
        </el-form-item>
        <el-form-item label="改派原因" prop="reason">
          <el-input
            v-model="form.reason"
            type="textarea"
            :rows="3"
            maxlength="200"
            show-word-limit
            placeholder="必填，说明可核实异常与改派原因"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="reassignVisible = false">取消</el-button>
          <el-button type="primary" :disabled="reassigning" @click="confirmReassign">
            {{ reassigning ? '改派提交中…' : '确认改派' }}
          </el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'

import { listReassignTargets, reassignException } from '@/api/process-exception'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  emptyReassignForm,
  formRules,
  listRequest,
  presentExceptionRecord,
  presentReassignRecord,
  PROCESS_EXCEPTION_PERMISSIONS,
  reassignConfirmMessage,
  reassignmentsRequest,
} from '@/config/process-exception'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import type { NoListQuery } from '@/list/list-read'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type {
  ProcessExceptionListItem,
  ProcessExceptionRecord,
  ProcessReassignListItem,
  ProcessReassignRecord,
  ProcessReassignTarget,
} from '@/types/domain'

export default defineComponent({
  name: 'ProcessExceptionList',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<ProcessExceptionRecord, ProcessExceptionListItem, NoListQuery>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size }) => listRequest(page, size),
      present: presentExceptionRecord,
      ...listPageEffects(),
    })
    const trailList = createListPage<ProcessReassignRecord, ProcessReassignListItem, NoListQuery>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size }) => reassignmentsRequest(page, size),
      present: presentReassignRecord,
      ...listPageEffects(),
    })
    onBeforeUnmount(() => {
      list.release()
      trailList.release()
    })
    return {
      permissions: PROCESS_EXCEPTION_PERMISSIONS,
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      trailList,
      trailView: trailList.view,
      trailRows: trailList.rows,
      trailEmptyText: trailList.emptyText,
      rules: formRules(),
    }
  },
  data() {
    return {
      reassignVisible: false,
      reassigning: false,
      targetLoading: false,
      targetError: '',
      targets: [] as ProcessReassignTarget[],
      currentRow: null as ProcessExceptionListItem | null,
      form: emptyReassignForm(),
    }
  },
  methods: {
    async openReassign(row: ProcessExceptionRecord) {
      const item = row as ProcessExceptionListItem
      if (!item.reassignable || item.processId == null || item.taskId == null) return
      this.currentRow = item
      this.form = {
        processId: item.processId,
        taskId: String(item.taskId),
        targetUserId: '',
        reason: '',
      }
      this.targets = []
      this.targetError = ''
      this.reassignVisible = true
      this.targetLoading = true
      try {
        const response = await this.list.settle(listReassignTargets(item.processId))
        if (response && Array.isArray(response.data)) {
          this.targets = response.data
        } else {
          this.targetError = '改派目标加载失败，请重试'
        }
      } finally {
        this.targetLoading = false
      }
    },
    async confirmReassign() {
      const formRef = this.$refs.reassignFormRef as FormInstance | undefined
      if (!formRef || !this.currentRow) return
      const valid = await formRef
        .validate()
        .then(() => true)
        .catch(() => false)
      if (!valid) return
      if (this.form.targetUserId === '' || this.form.targetUserId == null) return
      const target = this.targets.find((item) => String(item.id) === String(this.form.targetUserId))
      this.reassigning = true
      try {
        const ok = await this.list.confirmWrite(
          reassignConfirmMessage(this.currentRow, target?.name || String(this.form.targetUserId)),
          () =>
            reassignException({
              processId: this.form.processId,
              taskId: this.form.taskId,
              targetUserId: this.form.targetUserId as string | number,
              reason: this.form.reason,
            }),
          '改派成功',
        )
        if (ok) {
          this.reassignVisible = false
          this.trailList.refresh()
        }
      } finally {
        this.reassigning = false
      }
    },
  },
})
</script>
