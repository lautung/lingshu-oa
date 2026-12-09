<template>
  <div class="ls-page kb-spaces-page">
    <PageHeader title="知识空间管理" subtitle="维护知识空间、可见范围与归档状态；仅空空间允许删除">
      <template #actions>
        <el-button v-hasPermi="KB_PERMISSIONS.spaceAdd" type="primary" @click="openCreate">
          新建空间
        </el-button>
      </template>
    </PageHeader>

    <el-alert
      v-if="loadError"
      :title="loadError"
      type="error"
      show-icon
      :closable="false"
      class="mb-12"
    />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="loading" :data="spaces" empty-text="暂无知识空间" stripe>
          <el-table-column prop="name" label="空间名称" min-width="160" show-overflow-tooltip />
          <el-table-column prop="description" label="简介" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ row.description || '—' }}</template>
          </el-table-column>
          <el-table-column label="可见范围" width="130" align="center">
            <template #default="{ row }">
              <el-tag :type="visibilityTagType(row.visibility)" size="small">
                {{ visibilityLabel(row.visibility) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="ownerName" label="所有者" width="120" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <el-tag :type="spaceStatusTagType(row.status)" size="small">
                {{ spaceStatusLabel(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="sortNo" label="排序" width="80" align="center" />
          <el-table-column label="操作" width="220" align="center">
            <template #default="{ row }">
              <el-button
                v-hasPermi="KB_PERMISSIONS.spaceEdit"
                link
                type="primary"
                @click="openEdit(row as KbSpaceRecord)"
              >
                编辑
              </el-button>
              <el-button
                v-hasPermi="KB_PERMISSIONS.spaceArchive"
                link
                :type="row.status === 1 ? 'warning' : 'success'"
                @click="toggleStatus(row as KbSpaceRecord)"
              >
                {{ row.status === 1 ? '归档' : '恢复' }}
              </el-button>
              <el-button
                v-hasPermi="KB_PERMISSIONS.spaceRemove"
                link
                type="danger"
                :disabled="row.empty === false"
                @click="handleRemove(row as KbSpaceRecord)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataCard>

    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? '编辑知识空间' : '新建知识空间'"
      width="540px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item label="空间名称" prop="name">
          <el-input v-model="form.name" maxlength="100" placeholder="例如：研发知识库" />
        </el-form-item>
        <el-form-item label="可见范围" prop="visibility">
          <el-select v-model="form.visibility" style="width: 100%">
            <el-option
              v-for="item in KB_VISIBILITY_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!editingId" label="空间管理员" prop="adminUserIds">
          <el-select
            v-model="form.adminUserIds"
            multiple
            filterable
            placeholder="请至少选择一名管理员"
            style="width: 100%"
          >
            <el-option
              v-for="user in userOptions"
              :key="user.id"
              :label="user.displayName"
              :value="user.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortNo" :min="0" :step="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="空间简介" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'

import {
  changeSpaceStatus,
  listBackofficeSpaces,
  listBackofficeSpaceUsers,
  removeSpace,
  saveSpace,
  updateSpace,
} from '@/api/kb'
import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  KB_PERMISSIONS,
  KB_VISIBILITY_OPTIONS,
  spaceStatusLabel,
  spaceStatusTagType,
  visibilityLabel,
  visibilityTagType,
  type KbSpaceRecord,
  type KbUserRef,
  type KbVisibility,
} from '@/config/kb'
defineOptions({ name: 'KbSpacesPage' })

const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const spaces = ref<KbSpaceRecord[]>([])
const userOptions = ref<KbUserRef[]>([])

const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const formRef = ref<FormInstance>()

const form = reactive({
  name: '',
  description: '',
  visibility: 'ALL_READ' as KbVisibility,
  sortNo: 0,
  adminUserIds: [] as number[],
})

const rules: FormRules = {
  name: [
    { required: true, message: '请输入空间名称', trigger: 'blur' },
    { max: 100, message: '空间名称不能超过 100 个字符', trigger: 'blur' },
  ],
  visibility: [{ required: true, message: '请选择可见范围', trigger: 'change' }],
  adminUserIds: [
    {
      validator: (_rule, value: number[], callback) => {
        if (!editingId.value && (!value || value.length === 0)) {
          callback(new Error('请至少指定一名空间管理员'))
          return
        }
        callback()
      },
      trigger: 'change',
    },
  ],
}

async function reload() {
  loading.value = true
  loadError.value = ''
  try {
    spaces.value = await listBackofficeSpaces()
  } catch (err) {
    loadError.value = err instanceof Error ? err.message : '加载知识空间失败'
  } finally {
    loading.value = false
  }
}

async function ensureUsersLoaded() {
  if (userOptions.value.length > 0) return
  try {
    userOptions.value = await listBackofficeSpaceUsers()
  } catch {
    userOptions.value = []
  }
}

async function openCreate() {
  editingId.value = null
  form.name = ''
  form.description = ''
  form.visibility = 'ALL_READ'
  form.sortNo = 0
  await ensureUsersLoaded()
  // 不按姓名猜「自己」：displayName 可以重名，猜错会把管理员绑到别人身上。
  // 管理员是必填项，让用户明确选一次。
  form.adminUserIds = []
  dialogVisible.value = true
}

function openEdit(row: KbSpaceRecord) {
  editingId.value = row.id
  form.name = row.name
  form.description = row.description ?? ''
  form.visibility = row.visibility
  form.sortNo = row.sortNo ?? 0
  form.adminUserIds = []
  dialogVisible.value = true
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (editingId.value == null) {
      await saveSpace({
        name: form.name.trim(),
        description: form.description.trim() || null,
        visibility: form.visibility,
        sortNo: form.sortNo,
        adminUserIds: form.adminUserIds,
      })
      ElMessage.success('新建知识空间成功')
    } else {
      await updateSpace({
        id: editingId.value,
        name: form.name.trim(),
        description: form.description.trim() || null,
        visibility: form.visibility,
        sortNo: form.sortNo,
      })
      ElMessage.success('更新知识空间成功')
    }
    dialogVisible.value = false
    await reload()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: KbSpaceRecord) {
  const nextStatus = row.status === 1 ? 0 : 1
  const actionLabel = nextStatus === 0 ? '归档' : '恢复启用'
  // 用户点「取消」时 confirm 会 reject；不捕获就是一个未处理的 promise 拒绝。
  const confirmed = await ElMessageBox.confirm(
    `确认${actionLabel}知识空间「${row.name}」吗？`,
    '提示',
    { type: 'warning' },
  ).catch(() => false)
  if (!confirmed) return
  await changeSpaceStatus(row.id, nextStatus)
  ElMessage.success(`已${actionLabel}`)
  await reload()
}

async function handleRemove(row: KbSpaceRecord) {
  const confirmed = await ElMessageBox.confirm(
    `确认删除空知识空间「${row.name}」吗？删除后不可恢复。`,
    '删除确认',
    { type: 'warning' },
  ).catch(() => false)
  if (!confirmed) return
  await removeSpace(row.id)
  ElMessage.success('删除成功')
  await reload()
}

onMounted(() => {
  reload()
})
</script>

<style lang="scss" scoped>
.mb-12 {
  margin-bottom: 12px;
}
</style>
