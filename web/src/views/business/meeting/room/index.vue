<template>
  <div class="ls-page config-page">
    <PageHeader
      title="会议室管理"
      subtitle="会议室资源、开放时段与是否需要审批；有过预约记录的会议室只能停用，不能删除"
    >
      <template #actions>
        <el-button v-hasPermi="permissions.roomAdd" type="primary" @click="openCreate">
          新增会议室
        </el-button>
      </template>
    </PageHeader>

    <ListLoadError :status="status" :error="error" @retry="reload" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="status === 'loading'" :data="rows" :empty-text="emptyText" stripe>
          <el-table-column prop="name" label="会议室" min-width="150" show-overflow-tooltip />
          <el-table-column prop="location" label="位置" min-width="130" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.location || '—' }}</template>
          </el-table-column>
          <el-table-column label="容纳" width="90" align="center">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.capacity }} 人</span>
            </template>
          </el-table-column>
          <el-table-column label="开放时段" width="150" align="center">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.openText }}</span>
            </template>
          </el-table-column>
          <el-table-column label="审批" width="100" align="center">
            <template #default="scope">
              <el-tag :type="scope.row.needApproval === 1 ? 'warning' : 'info'" size="small">
                {{ scope.row.approvalLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90" align="center">
            <template #default="scope">
              <el-tag :type="scope.row.statusTagType" size="small">
                {{ scope.row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="equipment" label="设备" min-width="140" show-overflow-tooltip>
            <template #default="scope">{{ scope.row.equipment || '—' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="220" align="center">
            <template #default="scope">
              <el-button
                v-hasPermi="permissions.roomEdit"
                link
                type="primary"
                @click="openEdit(scope.row)"
              >
                编辑
              </el-button>
              <el-button
                v-hasPermi="permissions.roomStatus"
                link
                :type="scope.row.status === 1 ? 'warning' : 'success'"
                @click="toggleStatus(scope.row)"
              >
                {{ scope.row.status === 1 ? '停用' : '启用' }}
              </el-button>
              <el-button
                v-hasPermi="permissions.roomRemove"
                link
                type="danger"
                @click="remove(scope.row)"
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
      :title="form.id ? '编辑会议室' : '新增会议室'"
      width="560px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item label="名称" prop="name">
          <el-input v-model="form.name" maxlength="60" placeholder="例如：第一会议室" />
        </el-form-item>
        <el-form-item label="位置" prop="location">
          <el-input v-model="form.location" maxlength="100" placeholder="例如：3 层东侧" />
        </el-form-item>
        <el-form-item label="容纳人数" prop="capacity">
          <el-input-number v-model="form.capacity" :min="1" :step="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="开放时段">
          <div class="open-range">
            <el-time-picker
              v-model="form.openStart"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="开始"
              class="open-picker"
            />
            <span class="open-sep">至</span>
            <el-time-picker
              v-model="form.openEnd"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="结束"
              class="open-picker"
            />
          </div>
          <span class="ls-field-hint">都留空表示全天开放；成对填写时结束时刻必须晚于开始时刻</span>
        </el-form-item>
        <el-form-item label="需要审批" prop="needApproval">
          <el-switch
            :model-value="form.needApproval === 1"
            active-text="需审批"
            inactive-text="免审直接生效"
            @update:model-value="form.needApproval = $event ? 1 : 0"
          />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="0" :step="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="设备" prop="equipment">
          <el-input v-model="form.equipment" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submit">确定</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { computed, defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'

import { changeRoomStatus, removeRoom, saveRoom, updateRoom } from '@/api/schedule'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  MEETING_PERMISSIONS,
  emptyRoomForm,
  presentRoomRow,
  roomFormError,
  roomFormRules,
  roomListRequest,
  roomToForm,
  type MeetingRoomForm,
  type MeetingRoomRecord,
  type MeetingRoomRow,
} from '@/config/schedule'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { createSnapshotRead } from '@/request/snapshot-read'
import { useUserStore } from '@/store/modules/user'
import type { EntityId } from '@/types/domain'

/**
 * 模板里的 `scope.row` 是 Element Plus 的 DefaultRow（全可选），
 * 所以方法签名用宽松行类型，不用投影后的强类型 MeetingRoomRow。
 */
type MeetingRoomTableRow = MeetingRoomRecord & {
  statusLabel?: string
  statusTagType?: 'success' | 'info'
  approvalLabel?: string
  openText?: string
}

/**
 * 后台「会议室管理」（#389，ADR 0080 §3/§6）：资源配置不套数据范围——能进这一页的人读全部；
 * 写动作分别挂 meeting:room:add|edit|remove|status。名称唯一与开放时段成对由服务端命名 201 兜底，
 * 前端只镜像同口径的必填与成对校验，省一次往返。
 *
 * 删除有保护：服务端对「有过预约记录」直接 201 拒绝，页面把失败文案原样上屏。
 */
export default defineComponent({
  name: 'MeetingRoomPage',
  components: { DataCard, ListLoadError, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const scope = openRequestScope(recognition, { notifyNormalErrors: false })
    const opening = createSnapshotRead<MeetingRoomRecord[]>(scope)
    const effects = listPageEffects()
    const rows = computed<MeetingRoomRow[]>(() => (opening.value.value || []).map(presentRoomRow))

    async function load(): Promise<void> {
      await opening.load(async (requestScope) => {
        const response = await requestScope.request<MeetingRoomRecord[]>(roomListRequest())
        return response.data || []
      })
    }

    onBeforeUnmount(() => opening.release())

    return {
      permissions: MEETING_PERMISSIONS,
      rows,
      emptyText: computed(() => (opening.status.value === 'ready' ? '暂无会议室' : '')),
      status: opening.status,
      error: opening.error,
      reload: () => void load(),
      notify: effects.notify,
      confirm: effects.confirm,
      load,
    }
  },
  data() {
    return {
      dialogVisible: false,
      saving: false,
      form: emptyRoomForm(),
    }
  },
  computed: {
    rules() {
      return roomFormRules()
    },
  },
  created() {
    void this.load()
  },
  methods: {
    openCreate(): void {
      this.form = emptyRoomForm()
      this.dialogVisible = true
    },
    openEdit(row: MeetingRoomTableRow): void {
      this.form = roomToForm(row)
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
    async submit(): Promise<void> {
      const error = roomFormError(this.form)
      if (error) {
        this.notify(error, 'error')
        return
      }
      if (!(await this.validateForm())) return
      this.saving = true
      try {
        const editing = Boolean(this.form.id)
        try {
          if (editing) {
            await updateRoom(this.form as MeetingRoomForm)
          } else {
            await saveRoom(this.form as MeetingRoomForm)
          }
        } catch {
          // 请求层已上屏失败文案（含服务端命名 201），保持弹窗可改。
          return
        }
        this.notify(editing ? '会议室已更新' : '会议室已保存', 'success')
        this.dialogVisible = false
        this.load()
      } finally {
        this.saving = false
      }
    },
    async toggleStatus(row: MeetingRoomTableRow): Promise<void> {
      const next = row.status === 1 ? 0 : 1
      try {
        await changeRoomStatus(row.id as EntityId, next)
      } catch {
        return
      }
      this.notify(next === 1 ? '会议室已启用' : '会议室已停用', 'success')
      this.load()
    },
    async remove(row: MeetingRoomTableRow): Promise<void> {
      const confirmed = await this.confirm(
        `确定删除会议室「${row.name}」？有过预约记录的会议室只能停用。`,
      )
      if (!confirmed) return
      try {
        await removeRoom(row.id as EntityId)
      } catch {
        return
      }
      this.notify('会议室已删除', 'success')
      this.load()
    },
  },
})
</script>

<style lang="scss" scoped>
.open-range {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.open-picker {
  flex: 1 1 0;
  min-width: 0;
}

.open-sep {
  color: var(--ls-text-muted);
  font-size: 12px;
}
</style>
