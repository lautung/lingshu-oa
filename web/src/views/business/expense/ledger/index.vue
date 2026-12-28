<template>
  <div class="ls-page expense-ledger-page">
    <PageHeader title="报销台账" subtitle="只读已提交的报销单；付款登记只作用于已通过单据" />

    <DataCard>
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable class="filter-status">
          <el-option
            v-for="option in statusOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-select
          v-model="filters.expenseType"
          placeholder="费用类型"
          clearable
          class="filter-type"
        >
          <el-option
            v-for="type in typeOptions"
            :key="type.value"
            :label="type.label"
            :value="type.value"
          />
        </el-select>
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="明细起"
          end-placeholder="明细止"
          class="filter-date"
        />
        <el-select v-model="filters.payStatus" placeholder="付款状态" clearable class="filter-pay">
          <el-option label="未付款" :value="0" />
          <el-option label="已付款" :value="1" />
        </el-select>
        <el-select v-model="filters.deptId" placeholder="部门" clearable class="filter-dept">
          <el-option
            v-for="dept in deptOptions"
            :key="dept.id"
            :label="dept.name"
            :value="dept.id as EntityId"
          />
        </el-select>
        <el-input-number
          v-model="filters.applicantId"
          :controls="false"
          :min="1"
          :value-on-clear="null"
          placeholder="申请人 id"
          class="filter-applicant"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <ListLoadError :status="view.status" :error="view.error" @retry="retry" />
      <el-empty
        v-if="view.status === 'ready' && rows.length === 0"
        description="没有符合条件的报销单"
      />

      <el-table v-else :data="rows" row-key="id">
        <el-table-column prop="id" label="单号" width="90" />
        <el-table-column prop="applicantName" label="申请人" width="110" />
        <el-table-column prop="deptName" label="部门" width="120" />
        <el-table-column label="事由" min-width="150" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.reason || '—' }}</template>
        </el-table-column>
        <el-table-column label="合计" width="120" align="right">
          <template #default="scope"
            ><span class="ls-tnum">¥{{ scope.row.totalText }}</span></template
          >
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="scope">
            <el-tag size="small" :type="scope.row.statusTagType">{{
              scope.row.statusLabel
            }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="付款" width="100">
          <template #default="scope">
            <el-tag size="small" :type="scope.row.payStatus === 1 ? 'success' : 'info'">
              {{ scope.row.payStatusLabel }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="220" align="right">
          <template #default="scope">
            <el-button link type="primary" @click="openDetail(scope.row as ExpenseLedgerRow)"
              >详情</el-button
            >
            <el-button
              v-if="scope.row.status === 2 && scope.row.payStatus !== 1"
              v-hasPermi="EXPENSE_PERMISSIONS.pay"
              link
              type="primary"
              @click="pay(scope.row as ExpenseLedgerRow)"
            >
              付款登记
            </el-button>
            <el-button
              v-if="scope.row.payStatus === 1"
              v-hasPermi="EXPENSE_PERMISSIONS.pay"
              link
              type="warning"
              @click="unpay(scope.row as ExpenseLedgerRow)"
            >
              撤销付款
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <ListPagination
        :page="view.page"
        :size="view.size"
        :total="view.total"
        @page-change="handlePageChange"
        @size-change="handleSizeChange"
      />
    </DataCard>

    <el-drawer v-model="detailVisible" title="报销单详情" size="640px">
      <template v-if="detail">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="单号">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{
            expenseStatusOf(detail.status).label
          }}</el-descriptions-item>
          <el-descriptions-item label="事由" :span="2">{{
            detail.reason || '—'
          }}</el-descriptions-item>
          <el-descriptions-item label="报销合计"
            >¥{{ formatAmount(detail.totalAmount) }}</el-descriptions-item
          >
          <el-descriptions-item label="发票合计"
            >¥{{ formatAmount(detail.invoiceTotal) }}</el-descriptions-item
          >
        </el-descriptions>
        <el-table :data="detail.items || []" size="small" class="detail-table">
          <el-table-column prop="expenseDate" label="发生日期" width="120" />
          <el-table-column prop="expenseTypeLabel" label="类型" width="100" />
          <el-table-column label="金额" width="100" align="right">
            <template #default="scope">¥{{ formatAmount(scope.row.amount) }}</template>
          </el-table-column>
          <el-table-column prop="description" label="说明" />
        </el-table>
        <div class="invoice-block">
          <div v-for="invoice in detail.invoices || []" :key="invoice.id" class="invoice-line">
            <span class="ls-tnum">
              {{ invoice.invoiceNo || '无发票号' }} · ¥{{ formatAmount(invoice.amount) }}
            </span>
            <span v-if="invoice.attachments?.length" class="invoice-files">
              <el-link
                v-for="file in invoice.attachments"
                :key="file.id"
                type="primary"
                @click="downloadAttachment(invoice.id, file.id)"
              >
                {{ file.fileName }}
              </el-link>
            </span>
            <span v-else class="no-attachment">未上传文件</span>
          </div>
        </div>

        <div class="section-title"><span>审批历史</span></div>
        <el-empty
          v-if="!detail.approvalHistory?.length"
          description="该单还没有审批记录"
          :image-size="60"
        />
        <el-timeline v-else>
          <el-timeline-item
            v-for="history in detail.approvalHistory"
            :key="history.processId"
            :timestamp="history.startTime || ''"
          >
            <span>审批 #{{ history.processId }}</span>
            <span class="history-text"> · {{ history.description || '—' }}</span>
            <span v-if="history.currentApprover" class="history-text">
              · 当前处理人 {{ history.currentApprover }}
            </span>
            <!-- 只读链接：审批详情仍按成员资格 gate 打开（ADR 0072），后台页不代开。 -->
            <el-link type="primary" class="history-link" @click="openApproval(history.processId)">
              查看审批
            </el-link>
          </el-timeline-item>
        </el-timeline>
      </template>
    </el-drawer>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import {
  EXPENSE_PERMISSIONS,
  EXPENSE_STATUS_OPTIONS,
  EXPENSE_TYPE_DICT,
  expenseStatusOf,
  formatAmount,
  ledgerListRequest,
  ledgerDeptsRequest,
  presentLedgerRow,
  ledgerGetRequest,
  ledgerPayRequest,
  ledgerUnpayRequest,
} from '@/config/expense'
import request from '@/request/request'
import { INVALID_DOWNLOAD_URL_MESSAGE, openSafeDownloadUrl } from '@/utils/safe-url'
import { downloadInvoiceAttachment } from '@/api/expense'
import { WORK_LIST_KINDS, workDetailPath } from '@/router/paths'
import { useDict } from '@/dict/use-dict'
import type { ExpenseLedgerRow } from '@/config/expense'
import type {
  DeptRecord,
  DictOption,
  EntityId,
  ExpenseClaimRecord,
  ExpenseLedgerRecord,
} from '@/types/domain'

export default defineComponent({
  name: 'ExpenseLedgerPage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<
      ExpenseLedgerRecord,
      ExpenseLedgerRow,
      Record<string, string | number>
    >({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => ledgerListRequest(page, size, query),
      present: (record) => presentLedgerRow(record),
      ...listPageEffects(),
    })
    const dict = useDict(EXPENSE_TYPE_DICT)
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      dict,
      retry: () => list.retry(),
      handlePageChange: (page: number) => list.handlePageChange(page),
      handleSizeChange: (size: number) => list.handleSizeChange(size),
      statusOptions: EXPENSE_STATUS_OPTIONS.filter((option) => option.value !== 0),
      EXPENSE_PERMISSIONS,
      expenseStatusOf,
      formatAmount,
    }
  },
  data() {
    return {
      filters: {
        // 首屏默认「已通过」（ADR 0072）；清空后省略该参数即「全部」，不再由服务端兜底成 2。
        status: 2 as '' | number,
        expenseType: '' as string,
        payStatus: '' as '' | number,
        deptId: '' as EntityId | '',
        applicantId: null as number | null,
      },
      deptOptions: [] as DeptRecord[],
      dateRange: [] as string[],
      detailVisible: false,
      detail: null as ExpenseClaimRecord | null,
    }
  },
  computed: {
    typeOptions(): { label: string; value: string }[] {
      const options = (this.dict.optionsOf(EXPENSE_TYPE_DICT) || []) as DictOption[]
      return options.map((option) => ({ label: option.dictLabel, value: option.dictValue }))
    },
  },
  mounted() {
    this.search()
    void this.loadDepts()
  },
  methods: {
    async loadDepts(): Promise<void> {
      const response = await this.list.settle(request<DeptRecord[]>(ledgerDeptsRequest()))
      this.deptOptions = response?.data || []
    },
    queryParams(): Record<string, string | number> {
      const params: Record<string, string | number> = {}
      if (this.filters.status !== '' && this.filters.status !== undefined)
        params.status = this.filters.status
      if (this.filters.expenseType) params.expenseType = this.filters.expenseType
      if (this.filters.payStatus !== '' && this.filters.payStatus !== undefined)
        params.payStatus = this.filters.payStatus
      if (this.filters.deptId !== '' && this.filters.deptId !== undefined)
        params.deptId = this.filters.deptId
      if (this.filters.applicantId) params.applicantId = this.filters.applicantId
      const [beginDate, endDate] = this.dateRange || []
      if (beginDate) params.beginDate = beginDate
      if (endDate) params.endDate = endDate
      return params
    },
    search(): void {
      this.list.search(this.queryParams())
    },
    reset(): void {
      this.filters.status = 2
      this.filters.expenseType = ''
      this.filters.payStatus = ''
      this.filters.deptId = ''
      this.filters.applicantId = null
      this.dateRange = []
      this.search()
    },
    openApproval(processId: EntityId): void {
      // 与办事面同一跳法（#398）：台账读只判页面授予，财务角色未必被授后台审批查询页，
      // 跳到成员资格页（/work/started/:id）对两者都成立。
      void this.$router.push(workDetailPath(WORK_LIST_KINDS.STARTED, { id: processId }))
    },
    async downloadAttachment(invoiceId: EntityId, attachmentId: EntityId): Promise<void> {
      // 后台下载同样走业务附件端口：本人或「台账/统计页面授予 + 五档范围」才签发凭证。
      const response = await this.list.settle(downloadInvoiceAttachment(invoiceId, attachmentId))
      openSafeDownloadUrl(
        response?.data?.downloadUrl,
        (url) => window.open(url, '_blank', 'noopener'),
        () => ElMessage.error(INVALID_DOWNLOAD_URL_MESSAGE),
      )
    },
    async openDetail(row: ExpenseLedgerRow): Promise<void> {
      const response = await this.list.settle(request<ExpenseClaimRecord>(ledgerGetRequest(row.id)))
      if (response?.data) {
        this.detail = response.data
        this.detailVisible = true
      }
    },
    async pay(row: ExpenseLedgerRow): Promise<void> {
      const done = await this.list.confirmRemove(
        `确认登记报销单 #${row.id} 的付款？`,
        () =>
          request<ExpenseClaimRecord>(ledgerPayRequest(row.id)) as Promise<{ message?: string }>,
        '已登记付款',
      )
      if (done) this.search()
    },
    async unpay(row: ExpenseLedgerRow): Promise<void> {
      const done = await this.list.confirmRemove(
        `确认撤销报销单 #${row.id} 的付款登记？`,
        () =>
          request<ExpenseClaimRecord>(ledgerUnpayRequest(row.id)) as Promise<{ message?: string }>,
        '已撤销付款',
      )
      if (done) this.search()
    },
  },
})
</script>

<style scoped lang="scss">
.expense-ledger-page {
  .filter-bar {
    display: flex;
    gap: 10px;
    align-items: center;
    flex-wrap: wrap;
    margin-bottom: 12px;
  }

  .detail-table {
    margin-top: 12px;
  }

  .invoice-line {
    margin: 4px 0;
    color: var(--ls-text-secondary);
  }
}
</style>
