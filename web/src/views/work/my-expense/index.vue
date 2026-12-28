<template>
  <div class="ls-page ls-page--narrow my-expense-page">
    <PageHeader
      title="我的报销单"
      subtitle="填写费用明细与发票后保存草稿；被拒或撤回可修改后重提，单号不变"
    />

    <DataCard>
      <div class="tab-toolbar">
        <el-select
          v-model="statusFilter"
          placeholder="全部状态"
          clearable
          class="status-filter"
          @change="search"
        >
          <el-option
            v-for="option in statusOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-button type="primary" @click="openCreate">新建报销</el-button>
      </div>

      <ListLoadError :status="view.status" :error="view.error" @retry="retry" />
      <el-empty v-if="view.status === 'ready' && rows.length === 0" description="还没有报销单" />

      <el-table v-else :data="rows" row-key="id">
        <el-table-column prop="id" label="单号" width="90" />
        <el-table-column label="事由" min-width="160" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.reason || '未填写事由' }}</template>
        </el-table-column>
        <el-table-column label="合计" width="120" align="right">
          <template #default="scope">
            <span class="ls-tnum">¥{{ scope.row.totalText }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="scope">
            <el-tag size="small" :type="scope.row.statusTagType">{{
              scope.row.statusLabel
            }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" align="right">
          <template #default="scope">
            <el-button
              link
              type="primary"
              :loading="detailLoadingId === scope.row.id"
              @click="openDetail(scope.row as ExpenseClaimListItem)"
              >详情</el-button
            >
            <el-button
              v-if="isExpenseEditable(scope.row.status)"
              link
              type="primary"
              :loading="editLoadingId === scope.row.id"
              @click="openEdit(scope.row as ExpenseClaimListItem)"
            >
              编辑
            </el-button>
            <el-button
              v-if="isExpenseSubmittable(scope.row.status)"
              link
              type="primary"
              :loading="submittingId === scope.row.id"
              @click="submitRow(scope.row as ExpenseClaimListItem)"
            >
              {{ scope.row.status === 0 ? '提交' : '重新提交' }}
            </el-button>
            <el-button
              v-if="isExpenseDeletable(scope.row.status)"
              link
              type="danger"
              @click="removeRow(scope.row as ExpenseClaimListItem)"
            >
              删除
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

    <el-dialog v-model="formVisible" :title="formTitle" width="760px">
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="80px">
        <el-form-item label="事由" prop="reason">
          <el-input
            v-model="form.reason"
            :maxlength="MAX_REASON_LENGTH"
            show-word-limit
            placeholder="提交审批时必填"
          />
        </el-form-item>

        <div class="section-title">
          <span>费用明细</span>
          <el-button link type="primary" :disabled="form.items.length >= MAX_ITEMS" @click="addItem"
            >添加明细</el-button
          >
        </div>
        <div v-for="(item, index) in form.items" :key="index" class="item-row">
          <el-date-picker
            v-model="item.expenseDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="发生日期"
          />
          <el-select v-model="item.expenseType" placeholder="费用类型">
            <el-option
              v-for="type in typeOptionsList"
              :key="type.value"
              :label="type.label"
              :value="type.value"
            />
          </el-select>
          <el-form-item class="row-field" :prop="`items.${index}.amount`" :rules="itemRules.amount">
            <el-input-number
              v-model="item.amount"
              :min="0"
              :max="MAX_AMOUNT"
              :precision="2"
              :controls="false"
              placeholder="金额"
            />
          </el-form-item>
          <el-form-item
            class="row-field"
            :prop="`items.${index}.description`"
            :rules="itemRules.description"
          >
            <el-input
              v-model="item.description"
              :maxlength="MAX_DESCRIPTION_LENGTH"
              placeholder="说明"
            />
          </el-form-item>
          <el-select v-model="item.invoiceRef" placeholder="关联发票" clearable>
            <el-option
              v-for="(invoice, ref) in form.invoices"
              :key="ref"
              :label="invoice.invoiceNo || `发票 ${ref + 1}`"
              :value="ref"
            />
          </el-select>
          <el-button link type="danger" @click="removeItem(index)">删除</el-button>
        </div>

        <div class="section-title">
          <span>发票</span>
          <el-button
            link
            type="primary"
            :disabled="form.invoices.length >= MAX_INVOICES"
            @click="addInvoice"
            >添加发票</el-button
          >
        </div>
        <div v-for="(invoice, index) in form.invoices" :key="index" class="invoice-row">
          <el-form-item
            class="row-field"
            :prop="`invoices.${index}.invoiceNo`"
            :rules="invoiceRules.invoiceNo"
          >
            <el-input
              v-model="invoice.invoiceNo"
              :maxlength="MAX_INVOICE_NO_LENGTH"
              placeholder="发票号"
            />
          </el-form-item>
          <el-form-item
            class="row-field"
            :prop="`invoices.${index}.invoiceCode`"
            :rules="invoiceRules.invoiceCode"
          >
            <el-input
              v-model="invoice.invoiceCode"
              :maxlength="MAX_INVOICE_CODE_LENGTH"
              placeholder="发票代码"
            />
          </el-form-item>
          <el-form-item
            class="row-field"
            :prop="`invoices.${index}.amount`"
            :rules="invoiceRules.amount"
          >
            <el-input-number
              v-model="invoice.amount"
              :min="0"
              :max="MAX_AMOUNT"
              :precision="2"
              :controls="false"
              placeholder="票面金额"
            />
          </el-form-item>
          <el-date-picker
            v-model="invoice.invoiceDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="开票日期"
          />
          <el-form-item
            class="row-field"
            :prop="`invoices.${index}.remark`"
            :rules="invoiceRules.remark"
          >
            <el-input
              v-model="invoice.remark"
              :maxlength="MAX_INVOICE_REMARK_LENGTH"
              placeholder="备注"
            />
          </el-form-item>
          <el-button link type="danger" @click="removeInvoice(index)">删除</el-button>
        </div>

        <p class="dialog-summary ls-tnum">
          报销合计 ¥{{ formatAmount(sumItems(form.items)) }} · 发票合计 ¥{{
            formatAmount(sumInvoices(form.invoices))
          }}
          · {{ invoiceDiffText(sumItems(form.items), sumInvoices(form.invoices)) }}
        </p>
        <p class="dialog-hint">
          金额以费用明细之和为准（服务端重算）；保存草稿后可继续上传发票文件。
        </p>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存草稿</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="报销单详情" width="720px">
      <template v-if="detail">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="单号">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag size="small" :type="expenseStatusOf(detail.status).tagType">
              {{ expenseStatusOf(detail.status).label }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="事由" :span="2">
            {{ detail.reason || '未填写' }}
          </el-descriptions-item>
          <el-descriptions-item label="报销合计">
            ¥{{ formatAmount(detail.totalAmount) }}
          </el-descriptions-item>
          <el-descriptions-item label="发票合计">
            ¥{{ formatAmount(detail.invoiceTotal) }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="section-title"><span>费用明细</span></div>
        <el-table :data="detail.items || []" size="small">
          <el-table-column prop="expenseDate" label="发生日期" width="120" />
          <el-table-column prop="expenseTypeLabel" label="费用类型" width="110" />
          <el-table-column label="金额" width="110" align="right">
            <template #default="scope">¥{{ formatAmount(scope.row.amount) }}</template>
          </el-table-column>
          <el-table-column prop="description" label="说明" min-width="140" />
        </el-table>

        <div class="section-title"><span>发票</span></div>
        <el-empty v-if="!detail.invoices?.length" description="没有发票" :image-size="60" />
        <div v-for="invoice in detail.invoices || []" :key="invoice.id" class="detail-invoice">
          <span class="ls-tnum">
            {{ invoice.invoiceNo || '无发票号' }} · ¥{{ formatAmount(invoice.amount) }}
          </span>
          <span v-if="invoice.attachments?.length" class="attachment-list">
            <el-link
              v-for="file in invoice.attachments"
              :key="file.id"
              type="primary"
              @click="downloadAttachment(invoice.id, file.id)"
            >
              {{ file.fileName }}
            </el-link>
            <template v-if="isExpenseEditable(detail.status)">
              <el-button
                v-for="file in invoice.attachments"
                :key="`remove-${file.id}`"
                link
                type="danger"
                @click="removeAttachment(invoice.id, file.id)"
              >
                删除 {{ file.fileName }}
              </el-button>
            </template>
          </span>
          <span v-else class="no-attachment">未上传文件</span>
          <label v-if="isExpenseEditable(detail.status)" class="select-file-button">
            {{ uploadingInvoiceId === invoice.id ? '上传中…' : '上传文件' }}
            <input
              type="file"
              :aria-label="`为发票 ${invoice.invoiceNo || invoice.id} 上传文件`"
              :disabled="uploadingInvoiceId !== null"
              @change="uploadAttachmentTo(invoice.id, $event)"
            />
          </label>
        </div>

        <div class="section-title"><span>审批</span></div>
        <el-descriptions v-if="detail.latestApproval" :column="1" border>
          <el-descriptions-item label="最近审批">
            审批 #{{ detail.latestApproval.processId }} ·
            {{ detail.latestApproval.description || '—' }}
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.latestApproval.currentApprover" label="当前处理人">
            {{ detail.latestApproval.currentApprover }}
          </el-descriptions-item>
        </el-descriptions>
        <el-empty v-else description="尚未提交审批" :image-size="60" />

        <!-- 审批历史（#384/#385）：一张单可因拒绝/撤回后重提积累多次审批，按最近在前列出，
             每条给只读链接（审批详情本身仍按成员资格 gate 打开）。 -->
        <el-timeline v-if="detail.approvalHistory?.length" class="approval-history">
          <el-timeline-item
            v-for="history in detail.approvalHistory"
            :key="history.processId"
            :timestamp="history.startTime || ''"
          >
            <span>审批 #{{ history.processId }}</span>
            <span class="history-text"> · {{ history.description || '—' }}</span>
            <el-link type="primary" class="history-link" @click="openApproval(history.processId)">
              查看审批
            </el-link>
          </el-timeline-item>
        </el-timeline>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { WORK_LIST_KINDS, workDetailPath } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import { ElMessage } from 'element-plus'
import {
  EXPENSE_STATUS_OPTIONS,
  EXPENSE_TYPE_DICT,
  MAX_AMOUNT,
  MAX_DESCRIPTION_LENGTH,
  MAX_INVOICE_CODE_LENGTH,
  MAX_INVOICE_NO_LENGTH,
  MAX_INVOICE_REMARK_LENGTH,
  MAX_INVOICES,
  MAX_ITEMS,
  MAX_REASON_LENGTH,
  claimCountLimitMessage,
  claimFormRules,
  claimToForm,
  claimTotalLimitMessage,
  emptyClaimForm,
  emptyClaimItem,
  expenseStatusOf,
  formatAmount,
  invoiceCountLimitMessage,
  invoiceDiffText,
  invoiceFormRules,
  isExpenseDeletable,
  isExpenseEditable,
  isExpenseSubmittable,
  itemCountLimitMessage,
  itemFormRules,
  newSubmitKey,
  myClaimListRequest,
  presentClaimRow,
  sumInvoices,
  sumItems,
} from '@/config/expense'
import { INVALID_DOWNLOAD_URL_MESSAGE, openSafeDownloadUrl } from '@/utils/safe-url'
import { AttachmentUploadError } from '@/utils/attachments'
import { createRequestGuard } from '@/utils/request-guard'
import {
  downloadInvoiceAttachment,
  getMyClaim,
  removeInvoiceAttachment,
  removeMyClaim,
  saveMyClaim,
  submitMyClaim,
  updateMyClaim,
  uploadInvoiceAttachment,
} from '@/api/expense'
import { useDict } from '@/dict/use-dict'
import type {
  DictOption,
  EntityId,
  ExpenseClaimForm,
  ExpenseClaimListItem,
  ExpenseClaimRecord,
} from '@/types/domain'

/**
 * 我的报销单（#384，ADR 0072）：列表走列表工厂（只读本人、按状态筛选），
 * 新建/编辑用全量明细与发票表单，详情展示单头、明细、发票附件与审批摘要。
 *
 * 明细的发生日期默认值由 `config/expense.ts` 的 `emptyClaimItem()` 提供（业务日，#409），
 * 页面只做模板绑定——默认值属于领域投影，不在这里拼（CODING_STANDARDS 逻辑与视图分离）。
 */
export default defineComponent({
  name: 'MyExpensePage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<
      ExpenseClaimRecord,
      ExpenseClaimListItem,
      Record<string, string | number>
    >({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => myClaimListRequest(page, size, query),
      present: (record) => presentClaimRow(record),
      ...listPageEffects(),
    })
    const dict = useDict(EXPENSE_TYPE_DICT)
    const editGuard = createRequestGuard<EntityId>()
    const detailGuard = createRequestGuard<EntityId>()
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      dict,
      editGuard,
      detailGuard,
      retry: () => list.retry(),
      handlePageChange: (page: number) => list.handlePageChange(page),
      handleSizeChange: (size: number) => list.handleSizeChange(size),
      statusOptions: EXPENSE_STATUS_OPTIONS,
      isExpenseEditable,
      isExpenseDeletable,
      isExpenseSubmittable,
      expenseStatusOf,
      formatAmount,
      invoiceDiffText,
      sumItems,
      sumInvoices,
      MAX_AMOUNT,
      MAX_DESCRIPTION_LENGTH,
      MAX_INVOICE_CODE_LENGTH,
      MAX_INVOICE_NO_LENGTH,
      MAX_INVOICE_REMARK_LENGTH,
      MAX_INVOICES,
      MAX_ITEMS,
      MAX_REASON_LENGTH,
    }
  },
  data() {
    return {
      statusFilter: '' as '' | number,
      formVisible: false,
      formTitle: '新建报销',
      saving: false,
      form: emptyClaimForm() as ExpenseClaimForm,
      detailVisible: false,
      detail: null as ExpenseClaimRecord | null,
      submittingId: '' as number | string,
      uploadingInvoiceId: null as number | string | null,
    }
  },
  computed: {
    editLoadingId(): EntityId | null {
      return this.editGuard.state.loadingId
    },
    detailLoadingId(): EntityId | null {
      return this.detailGuard.state.loadingId
    },
    typeOptionsList(): { label: string; value: string }[] {
      const options = (this.dict.optionsOf(EXPENSE_TYPE_DICT) || []) as DictOption[]
      return options.map((option) => ({ label: option.dictLabel, value: option.dictValue }))
    },
    formRules() {
      return claimFormRules()
    },
    itemRules() {
      return itemFormRules()
    },
    invoiceRules() {
      return invoiceFormRules()
    },
  },
  methods: {
    currentQuery(): Record<string, string | number> {
      if (this.statusFilter === '' || this.statusFilter === undefined) return {}
      return { status: this.statusFilter }
    },
    search(): void {
      this.list.search(this.currentQuery())
    },
    openCreate(): void {
      this.editGuard.invalidate()
      this.form = emptyClaimForm()
      this.formTitle = '新建报销'
      this.formVisible = true
    },
    async openEdit(row: ExpenseClaimListItem): Promise<void> {
      const targetId = row.id
      const token = this.editGuard.begin(targetId)
      if (token === null) return
      try {
        const response = await this.list.settle(getMyClaim(targetId))
        if (!this.editGuard.isCurrent(token)) return
        const data = response?.data
        if (!data) return
        if (data.id != null && String(data.id) !== String(targetId)) return
        this.form = claimToForm(data)
        this.formTitle = `编辑报销单 #${targetId}`
        this.formVisible = true
      } finally {
        this.editGuard.finish(token)
      }
    },
    async openDetail(row: ExpenseClaimListItem): Promise<void> {
      const targetId = row.id
      const token = this.detailGuard.begin(targetId)
      if (token === null) return
      try {
        const response = await this.list.settle(getMyClaim(targetId))
        if (!this.detailGuard.isCurrent(token)) return
        const data = response?.data
        if (!data) return
        if (data.id != null && String(data.id) !== String(targetId)) return
        this.detail = data
        this.detailVisible = true
      } finally {
        this.detailGuard.finish(token)
      }
    },
    addItem(): void {
      const limit = itemCountLimitMessage(this.form.items.length + 1)
      if (limit) {
        ElMessage.warning(limit)
        return
      }
      this.form.items.push(emptyClaimItem())
    },
    removeItem(index: number): void {
      // `invoiceRef` 指向发票数组下标，与明细下标无关：删明细不能挪动任何引用。
      this.form.items.splice(index, 1)
    },
    addInvoice(): void {
      const limit = invoiceCountLimitMessage(this.form.invoices.length + 1)
      if (limit) {
        ElMessage.warning(limit)
        return
      }
      this.form.invoices.push({
        invoiceNo: '',
        invoiceCode: '',
        amount: null,
        invoiceDate: null,
        remark: '',
      })
    },
    removeInvoice(index: number): void {
      this.form.invoices.splice(index, 1)
      this.form.items.forEach((item) => {
        if (item.invoiceRef == null) return
        if (item.invoiceRef === index) item.invoiceRef = null
        else if (item.invoiceRef > index) item.invoiceRef -= 1
      })
    },
    validateForm(): Promise<boolean> {
      const form = this.$refs.formRef as FormInstance | undefined
      if (!form) return Promise.resolve(false)
      return form
        .validate()
        .then(() => true)
        .catch(() => false)
    },
    async save(): Promise<void> {
      if (this.saving) return
      if (!this.form.items.length) {
        ElMessage.warning('至少需要一条费用明细')
        return
      }
      const countLimit = claimCountLimitMessage(this.form)
      if (countLimit) {
        ElMessage.warning(countLimit)
        return
      }
      if (!(await this.validateForm())) return
      const totalLimit = claimTotalLimitMessage(this.form)
      if (totalLimit) {
        ElMessage.warning(totalLimit)
        return
      }
      this.saving = true
      try {
        const saved = this.form.id ? updateMyClaim(this.form) : saveMyClaim(this.form)
        if (await saved) {
          ElMessage.success('已保存草稿')
          this.formVisible = false
          this.list.search(this.currentQuery())
        }
      } catch {
        // 201 命名拒绝已由请求层提示。
      } finally {
        this.saving = false
      }
    },
    async submitRow(row: ExpenseClaimListItem): Promise<void> {
      if (this.submittingId !== '') return
      const targetId = row.id
      this.submittingId = targetId
      try {
        const confirmed = await this.list.confirmRemove(
          '提交后将发起审批，审批期间不可修改。确认提交？',
          () => submitMyClaim(targetId, newSubmitKey()) as Promise<{ message?: string }>,
          '已提交审批',
        )
        if (confirmed) this.list.search(this.currentQuery())
      } finally {
        if (this.submittingId === targetId) this.submittingId = ''
      }
    },
    async removeRow(row: ExpenseClaimListItem): Promise<void> {
      const removed = await this.list.confirmRemove(
        '删除后不可恢复，确认删除这张报销单？',
        () => removeMyClaim(row.id) as Promise<{ message?: string }>,
        '已删除',
      )
      if (removed) this.list.search(this.currentQuery())
    },
    openApproval(processId: EntityId): void {
      // 办事面按 #385 跳「已发起」成员资格页（/work/started/:id）：普通员工没有后台
      // 审批查询页（/system/processMgr/process）的授予，跳过去会被路由守卫直接弹回工作台。
      void this.$router.push(workDetailPath(WORK_LIST_KINDS.STARTED, { id: processId }))
    },
    async downloadAttachment(
      invoiceId: number | string,
      attachmentId: number | string,
    ): Promise<void> {
      const response = await this.list.settle(downloadInvoiceAttachment(invoiceId, attachmentId))
      openSafeDownloadUrl(
        response?.data?.downloadUrl,
        (url) => window.open(url, '_blank', 'noopener'),
        () => ElMessage.error(INVALID_DOWNLOAD_URL_MESSAGE),
      )
    },
    /** 发票附件直传（ADR 0072）：上传成功后重读详情，附件行以服务端为准。 */
    async uploadAttachmentTo(invoiceId: number | string, event: Event): Promise<void> {
      const input = event.currentTarget as HTMLInputElement
      const file = input.files?.[0]
      input.value = ''
      if (!file) return
      this.uploadingInvoiceId = invoiceId
      try {
        await uploadInvoiceAttachment(invoiceId, file)
        ElMessage.success('附件已上传')
        if (this.detail) {
          const refreshed = await this.list.settle(getMyClaim(this.detail.id))
          if (refreshed?.data) this.detail = refreshed.data
        }
      } catch (error) {
        // 权限与大小限制的 201/205 已由请求层提示；直传 PUT 的失败由本页明确提示。
        if (error instanceof AttachmentUploadError) ElMessage.error(error.message)
      } finally {
        this.uploadingInvoiceId = null
      }
    },
    async removeAttachment(
      invoiceId: number | string,
      attachmentId: number | string,
    ): Promise<void> {
      const removed = await this.list.confirmRemove(
        '删除后不可恢复，确认删除这个发票附件？',
        () => removeInvoiceAttachment(invoiceId, attachmentId) as Promise<{ message?: string }>,
        '已删除附件',
      )
      if (removed && this.detail) {
        const refreshed = await this.list.settle(getMyClaim(this.detail.id))
        if (refreshed?.data) this.detail = refreshed.data
      }
    },
  },
})
</script>

<style scoped lang="scss">
.my-expense-page {
  .tab-toolbar {
    display: flex;
    gap: 12px;
    align-items: center;
    margin-bottom: 12px;
  }

  .status-filter {
    width: 160px;
  }

  .section-title {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin: 16px 0 8px;
    font-weight: 600;
  }

  .item-row,
  .invoice-row {
    display: flex;
    gap: 8px;
    align-items: center;
    margin-bottom: 8px;
    flex-wrap: wrap;
  }

  .row-field {
    margin-bottom: 0;
  }

  .dialog-summary {
    margin-top: 12px;
    color: var(--ls-text-secondary);
  }

  .dialog-hint {
    margin: 4px 0 0;
    color: var(--ls-text-muted);
    font-size: 12px;
  }

  .detail-invoice {
    display: flex;
    gap: 12px;
    align-items: center;
    padding: 4px 0;
  }

  .attachment-list {
    display: flex;
    gap: 8px;
  }

  .no-attachment {
    color: var(--ls-text-muted);
    font-size: 12px;
  }

  .select-file-button {
    position: relative;
    display: inline-flex;
    align-items: center;
    padding: 3px 10px;
    border: 1px solid var(--ls-primary-border);
    background: var(--ls-primary-tint);
    color: var(--ls-primary);
    border-radius: var(--ls-radius-sm);
    font-size: 12px;
    font-weight: 500;
    cursor: pointer;

    input {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      opacity: 0;
      cursor: inherit;
    }
  }

  @media (max-width: 900px) {
    .item-row,
    .invoice-row {
      flex-direction: column;
      align-items: stretch;
    }
  }
}
</style>
