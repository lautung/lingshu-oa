<template>
  <div class="ls-page config-page">
    <PageHeader
      title="劳动合同"
      subtitle="一合同一行：续签保留旧行并置「已续签」；到期与 30 天内到期由结束日期派生，不落状态"
    >
      <template #actions>
        <el-button v-hasPermi="permissions.contractAdd" type="primary" @click="openCreate">
          新增合同
        </el-button>
      </template>
    </PageHeader>

    <section class="ls-filter-card">
      <el-form :inline="true" class="ls-filter-form filter-form" @submit.prevent="search">
        <el-form-item label="关键字">
          <el-input v-model="keyword" placeholder="工号 / 姓名 / 手机" clearable />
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
            placeholder="全部部门"
            style="width: 180px"
          />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="contractTypeFilter" clearable placeholder="全部" style="width: 140px">
            <el-option
              v-for="option in typeOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="statusFilter" clearable placeholder="全部" style="width: 160px">
            <el-option
              v-for="option in statusOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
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
          <el-table-column prop="deptName" label="部门" min-width="120" show-overflow-tooltip />
          <el-table-column label="类型" width="110" align="center">
            <template #default="scope">{{ scope.row.contractTypeLabel }}</template>
          </el-table-column>
          <el-table-column prop="startDate" label="开始日期" width="115">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.startDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="结束日期" width="150">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.endDate || '无固定期限' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="150" align="center">
            <template #default="scope">
              <el-tag :type="statusTagType(scope.row)" size="small">
                {{ scope.row.statusLabel }}
              </el-tag>
              <span v-if="remainingText(scope.row)" class="field-hint">
                {{ remainingText(scope.row) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="200" align="center">
            <template #default="scope">
              <el-button
                v-if="scope.row.status === 1"
                v-hasPermi="permissions.contractRenew"
                link
                type="primary"
                @click="openRenew(scope.row)"
              >
                续签
              </el-button>
              <el-button
                v-if="scope.row.status === 1"
                v-hasPermi="permissions.contractTerminate"
                link
                type="danger"
                @click="terminate(scope.row)"
              >
                终止
              </el-button>
              <span v-if="scope.row.status !== 1">—</span>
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

    <!-- 新增合同 -->
    <el-dialog v-model="dialogVisible" title="新增劳动合同" width="560px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="110px">
        <el-form-item label="员工" prop="employeeId">
          <el-select
            v-model="form.employeeId"
            filterable
            placeholder="选择员工档案"
            style="width: 100%"
          >
            <el-option
              v-for="option in employeeOptions"
              :key="option.id"
              :label="option.label"
              :value="option.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="合同类型" prop="contractType">
          <el-select v-model="form.contractType" style="width: 100%">
            <el-option
              v-for="option in typeOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="开始日期" prop="startDate">
          <el-date-picker
            v-model="form.startDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束日期" prop="endDate">
          <el-date-picker
            v-model="form.endDate"
            type="date"
            value-format="YYYY-MM-DD"
            :disabled="form.contractType === 2"
            :placeholder="form.contractType === 2 ? '无固定期限无需填写' : '选择日期'"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="签订日期">
          <el-date-picker
            v-model="form.signedDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="save">确定</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 续签 -->
    <el-dialog v-model="renewVisible" title="续签劳动合同" width="560px" destroy-on-close>
      <p class="renew-hint">
        续签会保留原合同并置为「已续签」，同时新增一条生效合同；不写人事异动。
      </p>
      <el-form ref="renewFormRef" :model="renewForm" :rules="renewRules" label-width="110px">
        <el-form-item label="员工">
          <el-input :model-value="renewTargetLabel" disabled />
        </el-form-item>
        <el-form-item label="合同类型" prop="contractType">
          <el-select v-model="renewForm.contractType" style="width: 100%">
            <el-option
              v-for="option in typeOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="开始日期" prop="startDate">
          <el-date-picker
            v-model="renewForm.startDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束日期" prop="endDate">
          <el-date-picker
            v-model="renewForm.endDate"
            type="date"
            value-format="YYYY-MM-DD"
            :disabled="renewForm.contractType === 2"
            :placeholder="renewForm.contractType === 2 ? '无固定期限无需填写' : '选择日期'"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="签订日期">
          <el-date-picker
            v-model="renewForm.signedDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="renewForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="renewVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submitRenew">确定</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'

import {
  fetchContractEmployeeOptions,
  fetchEmployeeDepts,
  renewContract,
  saveContract,
  terminateContract,
} from '@/api/hr'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  CONTRACT_STATUS_OPTIONS,
  CONTRACT_TYPE_OPTIONS,
  HR_PERMISSIONS,
  contractFormRules,
  contractListRequest,
  contractQueryOf,
  contractRenewFormRules,
  emptyContractForm,
  emptyRenewForm,
  presentContractEmployeeOptions,
  presentContractRecord,
} from '@/config/hr'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type {
  DeptRecord,
  EntityId,
  HrContractEmployeeOption,
  HrContractForm,
  HrContractListItem,
  HrContractRecord,
  HrContractRenewForm,
} from '@/types/domain'

/**
 * 表格行在模板里是 Element Plus 的 {@code DefaultRow}（全可选），所以方法签名用宽松行类型，
 * 不用投影后的强类型 ListItem（其派生字段是必填）。
 */
type ContractRow = HrContractRecord & {
  contractTypeLabel?: string
  statusLabel?: string
  expiring?: boolean
  expired?: boolean
  remainingDays?: number | null
}

/**
 * 劳动合同（#378，ADR 0071 §劳动合同）：关键字/部门/类型/状态筛选 + 列表（到期标签与剩余天数）
 * + 新增弹窗 + 续签弹窗 + 提前终止二次确认。读端点只判页面 `/business/hr/contract`；
 * 写动作分别挂 hr:contract:add|renew|terminate。数据范围由服务端五档过滤。
 */
export default defineComponent({
  name: 'HrContractPage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<
      HrContractRecord,
      HrContractListItem,
      Record<string, string | number>
    >({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => contractListRequest(page, size, query),
      present: (record) => presentContractRecord(record),
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      permissions: HR_PERMISSIONS,
      typeOptions: CONTRACT_TYPE_OPTIONS,
      statusOptions: CONTRACT_STATUS_OPTIONS,
    }
  },
  data() {
    return {
      keyword: '',
      deptId: '' as EntityId | '',
      contractTypeFilter: '' as '' | number,
      statusFilter: '' as '' | number,
      deptTree: [] as DeptRecord[],
      employeeOptions: [] as (HrContractEmployeeOption & { label: string })[],
      dialogVisible: false,
      saving: false,
      form: emptyContractForm(),
      renewVisible: false,
      renewTarget: null as HrContractListItem | null,
      renewForm: emptyRenewForm(),
    }
  },
  computed: {
    formRules() {
      return contractFormRules(() => this.form)
    },
    renewRules() {
      return contractRenewFormRules(() => this.renewForm)
    },
    renewTargetLabel(): string {
      const target = this.renewTarget
      if (!target) return ''
      return `${target.employeeName}（${target.employeeNo}）`
    },
  },
  mounted() {
    void this.loadOptions()
  },
  methods: {
    statusTagType(row: ContractRow): 'success' | 'warning' | 'danger' | 'info' {
      if (row.status === 3) return 'info'
      if (row.status === 2) return 'info'
      if (row.expired) return 'danger'
      if (row.expiring) return 'warning'
      return 'success'
    },
    /** 剩余天数只在生效合同上展示；负数按「已到期」表达。 */
    remainingText(row: ContractRow): string {
      if (row.status !== 1 || row.remainingDays == null) return ''
      if (row.remainingDays < 0) return `已过期 ${Math.abs(row.remainingDays)} 天`
      return `剩 ${row.remainingDays} 天`
    },
    async loadOptions(): Promise<void> {
      const [depts, employees] = await Promise.all([
        this.list.settle(fetchEmployeeDepts()),
        this.list.settle(fetchContractEmployeeOptions()),
      ])
      this.deptTree = depts?.data || []
      this.employeeOptions = presentContractEmployeeOptions(employees?.data || [])
    },
    search(): void {
      this.list.search(
        contractQueryOf({
          keyword: this.keyword,
          deptId: this.deptId,
          contractType: this.contractTypeFilter,
          status: this.statusFilter,
        }),
      )
    },
    reset(): void {
      this.keyword = ''
      this.deptId = ''
      this.contractTypeFilter = ''
      this.statusFilter = ''
      this.search()
    },
    async openCreate(): Promise<void> {
      this.form = emptyContractForm()
      this.dialogVisible = true
      const employees = await this.list.settle(fetchContractEmployeeOptions())
      this.employeeOptions = presentContractEmployeeOptions(employees?.data || [])
    },
    validateForm(refName: string): Promise<boolean> {
      const form = this.$refs[refName] as FormInstance | undefined
      if (!form) return Promise.resolve(false)
      return form
        .validate()
        .then(() => true)
        .catch(() => false)
    },
    async save(): Promise<void> {
      if (!(await this.validateForm('formRef'))) return
      this.saving = true
      try {
        const saved = await this.list.runWrite(
          () => saveContract(this.form as HrContractForm),
          '合同已保存',
        )
        if (saved) this.dialogVisible = false
      } finally {
        this.saving = false
      }
    },
    openRenew(row: ContractRow): void {
      this.renewTarget = row as HrContractListItem
      this.renewForm = emptyRenewForm(row)
      this.renewVisible = true
    },
    async submitRenew(): Promise<void> {
      const target = this.renewTarget
      if (!target) return
      if (!(await this.validateForm('renewFormRef'))) return
      this.saving = true
      try {
        const saved = await this.list.runWrite(
          () => renewContract(target.id, this.renewForm as HrContractRenewForm),
          '续签成功',
        )
        if (saved) {
          this.renewVisible = false
          this.renewTarget = null
        }
      } finally {
        this.saving = false
      }
    },
    terminate(row: ContractRow) {
      return this.list.confirmRemove(
        `确认提前终止 ${row.employeeName}（${row.employeeNo}）的这条合同?终止后不可恢复。`,
        () => terminateContract(row.id as EntityId),
        '合同已终止',
      )
    },
  },
})
</script>

<style lang="scss" scoped>
.field-hint {
  margin-left: 6px;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.renew-hint {
  margin: 0 0 12px;
  color: var(--ls-text-muted);
  font-size: 12px;
}

@media (max-width: 720px) {
  :deep(.el-dialog) {
    width: 92vw !important;
  }
}
</style>
