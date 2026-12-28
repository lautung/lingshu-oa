<template>
  <div class="ls-page">
    <PageHeader title="部门管理" subtitle="维护组织架构层级、部门负责人与启用状态">
      <template #actions>
        <el-button v-hasPermi="permissions.add" type="primary" @click="openCreate()">
          新建
        </el-button>
      </template>
    </PageHeader>

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table
          v-loading="view.status === 'loading'"
          :data="rows"
          :empty-text="emptyText"
          row-key="id"
          default-expand-all
          :tree-props="{ children: 'children' }"
        >
          <el-table-column prop="name" label="部门名称" min-width="200" />
          <el-table-column label="负责人" width="140">
            <template #default="scope">{{ leaderLabel(scope.row) || '—' }}</template>
          </el-table-column>
          <el-table-column prop="sortValue" label="排序" width="80" align="center">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.sortValue }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90" align="center">
            <template #default="scope">
              <el-tag :type="scope.row.status === 1 ? 'success' : 'info'">
                {{ statusLabel(scope.row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="180">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.createTime }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="250" align="center">
            <template #default="scope">
              <el-button v-hasPermi="permissions.add" link @click="openCreate(scope.row)">
                新增下级
              </el-button>
              <el-button v-hasPermi="permissions.edit" link @click="openEdit(scope.row)"
                >编辑</el-button
              >
              <el-button v-hasPermi="permissions.remove" link @click="remove(scope.row.id)">
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataCard>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="上级部门" prop="parentId">
          <el-select v-model="form.parentId" style="width: 100%">
            <el-option
              v-for="option in parentChoices"
              :key="option.id"
              :label="optionLabel(option)"
              :value="option.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="部门名称" prop="name">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="负责人">
          <el-select
            v-model="form.leaderUserId"
            filterable
            clearable
            placeholder="请选择负责人（仅启用用户）"
          >
            <el-option
              v-for="option in leaderChoices"
              :key="option.id"
              :label="option.label"
              :value="option.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortValue" :min="0" controls-position="right" />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="form.status">
            <el-radio v-for="option in statusOptions" :key="option.value" :value="option.value">
              {{ option.label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="save">确定</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'

import { fetchUserOptions, removeById, saveOrUpdate } from '@/api/sysDept'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  DEPT_PERMISSIONS,
  DEPT_STATUS_OPTIONS,
  emptyForm,
  findTreeRequest,
  formRules,
  leaderOptions,
  parentOptions,
  presentDeptNode,
  presentForm,
  presentUserOptions,
} from '@/config/sys-dept'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type {
  DeptForm,
  DeptParentOption,
  DeptRecord,
  DeptTreeNode,
  EntityId,
  UserOption,
} from '@/types/domain'
import type { FormInstance } from 'element-plus'

const effects = listPageEffects()

/**
 * 系统管理 > 部门管理（#247）：树表格、新增/编辑弹窗与删除确认。
 * 读是整表读（`fetchAll`）——服务端直接给根节点数组；写后刷新、失败策略与
 * 删除确认仍走 `createListPage`。写失败由请求层统一提示一次（含删除保护 201），
 * 本页不再二次回显。负责人是启用用户的引用（#286，ADR 0069）：选项挂在部门页
 * 自己的只读端点上，列表姓名由选项 join 出来，负责人不在选项里视为无负责人。
 */
export default defineComponent({
  name: 'SysDeptList',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<DeptRecord, DeptTreeNode>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: () => findTreeRequest(),
      present: presentDeptNode,
      fetchAll: true,
      ...effects,
    })
    onBeforeUnmount(() => list.release())
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      permissions: DEPT_PERMISSIONS,
    }
  },
  data() {
    return {
      dialogVisible: false,
      saving: false,
      form: emptyForm(),
      statusOptions: DEPT_STATUS_OPTIONS,
      userOptions: [] as UserOption[],
    }
  },
  computed: {
    dialogTitle(): string {
      return this.form.id ? '编辑部门' : '新建部门'
    },
    rules() {
      return formRules()
    },
    parentChoices(): DeptParentOption[] {
      return parentOptions(this.rows, this.form.id || undefined)
    },
    leaderChoices(): UserOption[] {
      return leaderOptions(this.userOptions, this.form.leaderUserId)
    },
  },
  mounted() {
    void this.loadUserOptions()
  },
  methods: {
    /** 选项读失败不阻塞部门树：请求层已提示，空选项只影响负责人的可选范围。 */
    async loadUserOptions() {
      const response = await this.list.settle(fetchUserOptions())
      if (response) this.userOptions = presentUserOptions(response.data || [])
    },
    statusLabel(status?: number): string {
      return DEPT_STATUS_OPTIONS.find((option) => option.value === status)?.label || ''
    },
    leaderLabel(row: DeptRecord): string {
      const found = this.userOptions.find(
        (option) => String(option.id) === String(row.leaderUserId),
      )
      return found ? found.name : ''
    },
    optionLabel(option: DeptParentOption): string {
      return `${'　'.repeat(option.depth)}${option.name}`
    },
    openCreate(parent?: unknown) {
      const row = parent as DeptTreeNode | undefined
      this.form = emptyForm(row?.id || 0)
      this.dialogVisible = true
    },
    openEdit(row: unknown) {
      this.form = presentForm(row as DeptRecord)
      this.dialogVisible = true
    },
    validateForm(): Promise<boolean> {
      const form = this.$refs.formRef as FormInstance | undefined
      if (!form) return Promise.resolve(false)
      return form
        .validate()
        .then(() => true)
        .catch(() => false)
    },
    async save() {
      if (!(await this.validateForm())) return
      this.saving = true
      try {
        if (await this.list.runWrite(() => saveOrUpdate(this.form as DeptForm), '操作成功'))
          this.dialogVisible = false
      } finally {
        this.saving = false
      }
    },
    remove(id: EntityId) {
      return this.list.confirmRemove(
        '此操作将永久删除该部门, 是否继续?',
        () => removeById(id),
        '删除成功',
      )
    },
  },
})
</script>
