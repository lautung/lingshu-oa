<template>
  <div class="ls-page pending-detail" :aria-busy="state?.loading">
    <!-- 顶部粘性动作页头 -->
    <header class="detail-top-card">
      <div class="detail-top-left">
        <div class="detail-toolbar">
          <el-button size="small" @click="opening?.back()">返回</el-button>
          <el-button size="small" :disabled="state?.loading" @click="opening?.reload()">
            刷新详情
          </el-button>
        </div>

        <div v-if="detail" class="header">
          <div class="header-title-row">
            <h2>{{ detail.title }}</h2>
            <el-tag :type="detail.statusTagType">{{ detail.statusLabel }}</el-tag>
            <!-- 待处理行状态（#288，ADR 0068）：挂起行/候选人行/催办标记在详情头部呈现。 -->
            <el-tag v-if="selectedTask?.suspended" type="warning" effect="plain">
              等待加签人处理
            </el-tag>
            <el-tag v-else-if="selectedTask?.actionKind === 'CANDIDATE'" type="info" effect="plain">
              候选人之一，处理即认领
            </el-tag>
            <el-tag v-if="selectedTask?.overdue" type="danger" effect="plain">已超时</el-tag>
            <el-tag
              v-if="detail.pendingRow?.urged || selectedTask?.autoUrged"
              type="warning"
              effect="plain"
            >
              已催办
            </el-tag>
          </div>
          <div class="header-meta ls-tnum">
            <span class="time">{{ detail.createTime }}</span>
            <span v-if="detail.progressLabel" class="meta-sep">·</span>
            <span v-if="detail.progressLabel" class="progress">{{ detail.progressLabel }}</span>
          </div>
          <p v-if="state?.urgeDone" class="urge-hint" role="status">
            已提醒当前处理人；同一审批 24 小时内仅可催办一次。
          </p>
          <!-- 同人多项职责（#597）：在详情中明确选择要处理的任务，动作按选中任务 ID 提交。 -->
          <div
            v-if="state?.pendingTasks && state.pendingTasks.length > 1"
            class="task-selector"
            role="group"
            aria-label="选择要处理的任务"
          >
            <span class="task-selector-label">选择要处理的任务：</span>
            <button
              v-for="task in state.pendingTasks"
              :key="task.taskId"
              type="button"
              class="task-option"
              :class="{ 'is-selected': String(task.taskId) === String(state.selectedTaskId) }"
              :aria-pressed="String(task.taskId) === String(state.selectedTaskId)"
              @click="opening?.selectTask(task.taskId)"
            >
              {{ task.label }}
              <span v-if="task.suspended" class="task-option-state">等待加签人处理</span>
              <span v-if="task.overdue" class="task-option-state">已超时</span>
              <span v-if="task.autoUrged" class="task-option-state">已催办</span>
            </button>
          </div>
        </div>
      </div>

      <div
        v-if="detail && (detail.canApprove || state?.showWithdraw || state?.showUrge)"
        class="detail-top-actions"
      >
        <!-- 申请人动作（#287，ADR 0068）：只在已发起视角的审批中出现，不进待处理动作主格。 -->
        <div v-if="state?.showWithdraw || state?.showUrge" class="applicant-actions">
          <el-button
            v-if="state?.showWithdraw"
            :disabled="!state?.canWithdraw"
            @click="opening?.withdraw()"
          >
            撤回审批
          </el-button>
          <el-button v-if="state?.showUrge" :disabled="!state?.canUrge" @click="opening?.urge()">
            催办
          </el-button>
        </div>

        <div v-if="detail.canApprove" class="action-bar">
          <el-button :disabled="!state?.canSubmit" @click="opening?.decide(-1)">拒绝</el-button>
          <!-- 转办/加签（#288，ADR 0068）：当前处理人且未挂起；挂起行与加签行不出现。 -->
          <el-button
            v-if="state?.showTransfer"
            :disabled="!state?.canTransfer"
            @click="openTransferDialog"
          >
            转办
          </el-button>
          <el-button
            v-if="state?.showAddSign"
            :disabled="!state?.canAddSign"
            @click="openAddSignDialog"
          >
            加签
          </el-button>
          <el-button type="primary" :disabled="!state?.canSubmit" @click="opening?.decide(1)">
            通过
          </el-button>
        </div>
      </div>
    </header>

    <div v-if="state?.loading" class="ls-card ls-card--padded" role="status">
      <p class="loading-text">正在读取详情…</p>
    </div>

    <el-alert
      v-if="state?.error"
      type="error"
      :closable="false"
      :title="state.stale ? '详情尚未更新' : '详情读取失败'"
      :description="state.error"
      show-icon
    />
    <el-alert
      v-if="state?.recordError"
      type="error"
      :closable="false"
      title="处理恢复记录故障，已暂停新的处理"
      :description="state.recordError"
      show-icon
    />
    <el-alert
      v-if="state?.submitting || state?.transferring || state?.addingSign"
      type="info"
      :closable="false"
      title="正在提交处理"
      description="可以直接离开；离开不会撤销已提交的处理。"
    />

    <section
      v-if="
        state?.recoveries.length && !state.submitting && !state.transferring && !state.addingSign
      "
      class="recovery-panel"
      aria-label="处理结果待确认"
    >
      <h3>处理结果待确认</h3>
      <p>尚不能确定原处理是否生效。请核实详情或已处理信息；系统不会自动重发。</p>
      <div v-for="record in state.recoveries" :key="record.operationId" class="recovery-row">
        <p>
          所选动作：{{
            record.action === 'withdraw'
              ? '撤回'
              : record.action === 'transfer'
                ? '转办'
                : record.action === 'addSign'
                  ? '加签'
                  : record.status === 1
                    ? '通过'
                    : '拒绝'
          }}
        </p>
        <el-button
          v-if="opening?.canEndRecovery(record.operationId)"
          @click="opening?.endRecovery(record.operationId)"
        >
          我已核实，结束本次记录
        </el-button>
      </div>
      <div class="recovery-actions">
        <el-button @click="opening?.viewProcessed()">查看已处理</el-button>
        <el-button @click="opening?.returnPending()">返回待处理</el-button>
      </div>
    </section>

    <el-alert
      v-if="state?.ended"
      type="info"
      :closable="false"
      title="本次记录已结束"
      :description="
        detail?.perspective?.kind === 'pending'
          ? '这不表示原请求失败。如仍需处理，请返回最新待处理重新进入并主动选择。'
          : '这不表示原请求失败。请刷新详情或返回列表核实当前状态。'
      "
    />
    <div v-if="state?.ended && detail?.perspective?.kind === 'pending'" class="ended-action">
      <el-button @click="opening?.returnPending()">返回最新待处理</el-button>
    </div>

    <el-alert
      v-if="state?.actionError && !state.recoveries.length"
      type="warning"
      :closable="false"
      :title="state.actionError"
    />

    <!-- 主体 62/38 双栏布局 -->
    <div v-if="detail" class="detail-card ls-split-62-38">
      <div class="detail-left">
        <template v-for="section in detailSections" :key="section">
          <DataCard v-if="section === 'form'" title="表单信息" class="form-section">
            <div v-if="detail.formFields.length === 0" class="empty-hint">暂无表单字段</div>
            <div v-else class="ls-kv-grid">
              <div
                v-for="field in detail.formFields"
                :key="field.key"
                class="form-field ls-kv-item"
              >
                <h4 class="ls-kv-label">{{ field.key }}</h4>
                <p class="ls-kv-value">{{ field.value }}</p>
              </div>
            </div>
          </DataCard>
        </template>

        <DataCard
          v-if="state"
          title="附件"
          subtitle="附件独立于表单内容保存。"
          class="attachment-section"
          aria-label="附件"
        >
          <template #header-extra>
            <label
              v-if="state.attachmentUploadAllowed"
              class="attachment-picker"
              :class="{ 'is-disabled': !state.canAddAttachments }"
              :aria-disabled="!state.canAddAttachments"
            >
              {{ state.attachmentBusy ? '附件补传中…' : '添加附件' }}
              <input type="file" multiple :disabled="!state.canAddAttachments" @change="addFiles" />
            </label>
            <el-button
              size="small"
              :disabled="state.attachmentLoading"
              @click="opening?.reloadAttachments()"
            >
              重新读取附件
            </el-button>
          </template>

          <p v-if="state.submitting || state.recoveries.length" class="attachment-note">
            处理在途或结果待确认期间暂停新增补传，附件仍可读取和下载。
          </p>
          <p v-if="state.attachmentLoading" role="status" class="attachment-status">
            正在读取附件…
          </p>
          <p v-if="state.attachmentError" role="alert" class="attachment-error">
            {{ state.attachmentError }}
          </p>
          <p v-if="!state.attachmentLoading && !state.attachments.length" class="empty-hint">
            暂无附件
          </p>
          <ul v-if="state.attachments.length" class="attachment-list">
            <li v-for="attachment in state.attachments" :key="attachment.id">
              <span class="attachment-name">{{ attachment.fileName }}</span>
              <el-button
                link
                type="primary"
                :disabled="state.downloadingId === attachment.id"
                @click="opening?.downloadAttachment(attachment)"
              >
                下载
              </el-button>
            </li>
          </ul>
        </DataCard>
      </div>

      <div class="detail-right">
        <template v-for="section in detailSections" :key="`side-${section}`">
          <DataCard v-if="section === 'records'" title="审批流转记录" class="record-section">
            <el-timeline v-if="detail.records.length">
              <el-timeline-item
                v-for="(record, index) in detail.records"
                :key="`${record.createTime}-${index}`"
                :timestamp="record.createTime"
                placement="top"
              >
                <div class="timeline-entry">
                  <strong class="timeline-user">{{ record.operateUser }}</strong>
                  <span class="timeline-desc">{{ record.description }}</span>
                </div>
              </el-timeline-item>
            </el-timeline>
            <div v-else class="empty-hint">暂无流转记录</div>
          </DataCard>
        </template>

        <DataCard
          v-if="detail"
          title="条件判断记录"
          subtitle="按当时适用的模板版本与实际参与判断的值解释审批路径；历史记录不随模板修改重算。"
          class="condition-record-section"
          aria-label="条件判断记录"
        >
          <div v-if="!conditionRecords.length" class="empty-hint">
            无判断记录：该审批未经过条件分流，或为历史审批，不推算判断依据。
          </div>
          <ol v-else class="condition-record-list">
            <li
              v-for="record in conditionRecords"
              :key="record.id || `${record.conditionNodeId}-${record.decidedAt}`"
              class="condition-record"
            >
              <div class="condition-record-head">
                <strong class="condition-node">{{ record.conditionNodeName }}</strong>
                <el-tag v-if="record.versionLabel" size="small" effect="plain">
                  {{ record.versionLabel }}
                </el-tag>
                <el-tag v-if="record.versionStateLabel" size="small" effect="plain">
                  {{ record.versionStateLabel }}
                </el-tag>
                <span class="condition-time ls-tnum">{{ record.decidedAt }}</span>
              </div>
              <p v-if="record.templateName" class="condition-meta">
                适用模板：{{ record.templateName }}
              </p>
              <p class="condition-hit">
                命中分支：<strong>{{ record.hitBranchLabel }}</strong>
              </p>
              <ul v-if="record.evaluations.length" class="condition-evaluations">
                <li v-for="branch in record.evaluations" :key="branch.branchId">
                  {{ branch.branchName }}：{{ branch.matchedLabel }}
                </li>
              </ul>
              <div v-if="record.fields.length" class="condition-fields">
                <div v-for="field in record.fields" :key="field.field" class="condition-field">
                  <span class="condition-field-label">
                    {{ field.label
                    }}<span v-if="field.masked" class="condition-masked">（已脱敏）</span>
                  </span>
                  <span class="condition-field-value">{{ field.value }}</span>
                </div>
              </div>
              <p v-else class="empty-hint">本次判断未记录字段值</p>
            </li>
          </ol>
        </DataCard>
      </div>
    </div>

    <el-dialog v-model="transferVisible" title="转办审批" width="420px">
      <p class="dialog-hint">
        转办后审批永久交给目标用户；你将成为转办经手人，只读可见（不能处理、不能补传）。
      </p>
      <el-select
        v-model="transferTargetId"
        filterable
        placeholder="选择转办目标"
        class="dialog-select"
        :loading="state?.actionTargetsLoading"
      >
        <el-option
          v-for="target in targetOptions"
          :key="target.id"
          :label="target.name"
          :value="target.id"
        />
      </el-select>
      <p v-if="state?.actionTargetsError" role="alert">{{ state.actionTargetsError }}</p>
      <template #footer>
        <el-button @click="transferVisible = false">取消</el-button>
        <el-button
          type="primary"
          :disabled="!transferTargetId || !state?.canTransfer || state?.transferring"
          @click="confirmTransfer"
        >
          {{ state?.transferring ? '转办提交中…' : '确认转办' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="addSignVisible" title="加签" width="480px">
      <el-radio-group v-model="addSignType" class="dialog-radio">
        <el-radio :value="1">前加签：先由加签人处理，全部通过后回到我</el-radio>
        <el-radio :value="2">后加签：我的通过先记录，加签人全部通过后进入下一节点</el-radio>
      </el-radio-group>
      <el-select
        v-model="addSignAssigneeIds"
        multiple
        filterable
        collapse-tags
        collapse-tags-tooltip
        placeholder="选择加签人（可多选，全部通过才算通过）"
        class="dialog-select"
        :loading="state?.actionTargetsLoading"
      >
        <el-option
          v-for="target in targetOptions"
          :key="target.id"
          :label="target.name"
          :value="target.id"
        />
      </el-select>
      <p v-if="state?.actionTargetsError" role="alert">{{ state.actionTargetsError }}</p>
      <template #footer>
        <el-button @click="addSignVisible = false">取消</el-button>
        <el-button
          type="primary"
          :disabled="!addSignAssigneeIds.length || !state?.canAddSign || state?.addingSign"
          @click="confirmAddSign"
        >
          {{ state?.addingSign ? '加签提交中…' : '确认加签' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import DataCard from '@/components/DataCard.vue'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type { EntityId } from '@/types/domain'
import {
  createApprovalDetail,
  type ActionTarget,
  type ApprovalDetailOpening,
} from '@/work/approval-detail'
import { createHttpDetailAdapter } from '@/work/approval-detail-http'
import { availableActionTargets } from '@/work/pending-flow'
import { workListPerspectiveFromRoute } from '@/work/work-list'

defineOptions({ name: 'PendingDetail' })

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const recognition = user.recognition
if (!recognition) throw new Error('认出 module 尚未接入')
const module = createApprovalDetail(
  createHttpDetailAdapter({
    openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
    entryId: () => recognition.capture().entryId,
    storage: {
      getItem: (key) => localStorage.getItem(key),
      setItem: (key, value) => localStorage.setItem(key, value),
    },
    navigate: (path) => {
      void router.push(path)
    },
    openDownload(url, fileName) {
      const link = document.createElement('a')
      link.href = url
      link.rel = 'noopener'
      link.download = fileName
      document.body.appendChild(link)
      link.click()
      link.remove()
    },
  }),
)
const opening = shallowRef<ApprovalDetailOpening>()
const state = computed(() => opening.value?.state)
const detail = computed(() => state.value?.detail)
const selectedTask = computed(() => state.value?.selectedTask || detail.value?.pendingRow)
const detailSections = computed(() =>
  detail.value?.recordsFirst ? ['records', 'form'] : ['form', 'records'],
)
const conditionRecords = computed(() => detail.value?.conditionRecords || [])
watch(
  [() => route.fullPath, () => (user.token ? recognition.capture().entryId : '')],
  () => {
    opening.value?.release()
    const processId = route.params.id
    if (typeof processId !== 'string' || !user.token) {
      opening.value = undefined
      return
    }
    const perspective = workListPerspectiveFromRoute(route)
    opening.value = module.open({
      processId,
      taskId: typeof route.params.taskId === 'string' ? route.params.taskId : undefined,
      perspective,
    })
  },
  { immediate: true },
)
onBeforeUnmount(() => opening.value?.release())
function addFiles(event: Event) {
  const input = event.currentTarget as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  void opening.value?.addAttachments(files)
}
// 转办/加签弹层（#288）：服务端已排除申请人；排除本人按 userId 本地过滤（写前校验兜底）。
const transferVisible = ref(false)
const transferTargetId = ref<EntityId | ''>('')
const addSignVisible = ref(false)
const addSignType = ref<1 | 2>(1)
const addSignAssigneeIds = ref<EntityId[]>([])
const targetOptions = computed<ActionTarget[]>(() =>
  availableActionTargets(state.value?.actionTargets || [], user.userId),
)
function openTransferDialog() {
  transferTargetId.value = ''
  transferVisible.value = true
  void opening.value?.loadActionTargets()
}
function openAddSignDialog() {
  addSignType.value = 1
  addSignAssigneeIds.value = []
  addSignVisible.value = true
  void opening.value?.loadActionTargets()
}
function confirmTransfer() {
  if (!transferTargetId.value) return
  opening.value?.transfer(transferTargetId.value)
  transferVisible.value = false
}
function confirmAddSign() {
  if (!addSignAssigneeIds.value.length) return
  opening.value?.addSign(addSignType.value, addSignAssigneeIds.value)
  addSignVisible.value = false
}
</script>

<style lang="scss" scoped>
.pending-detail {
  padding-bottom: 24px;
}

.detail-top-card {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px 18px;
  padding: 16px 20px;
  background: var(--ls-surface);
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md);
  box-shadow: var(--ls-shadow-xs);
}

.detail-top-left {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  flex: 1 1 320px;
}

.detail-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.header-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;

  h2 {
    margin: 0;
    font-size: 18px;
    font-weight: 700;
    line-height: 1.35;
    color: var(--ls-text-primary);
  }
}

.task-selector {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.task-selector-label {
  color: var(--ls-text-muted);
}

.task-option {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 10px;
  border: 1px solid var(--ls-border-strong);
  border-radius: var(--ls-radius-pill);
  background: var(--ls-surface);
  color: var(--ls-text-primary);
  font-size: 12px;
  cursor: pointer;

  &:hover,
  &:focus-visible {
    background: var(--ls-surface-hover);
    outline: none;
  }

  &.is-selected {
    border-color: var(--ls-primary);
    background: var(--ls-primary-tint);
    color: var(--ls-primary);
    font-weight: 600;
  }
}

.task-option-state {
  color: var(--ls-warning);
}

.header-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 6px;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.meta-sep {
  color: var(--ls-border-strong);
}

.progress {
  color: var(--ls-text-secondary);
}

.urge-hint {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.detail-top-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.applicant-actions,
.action-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.loading-text {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.recovery-panel {
  padding: 16px 20px;
  background: var(--ls-warning-tint);
  border: 1px solid var(--ls-warning);
  border-radius: var(--ls-radius-md);
  overflow-wrap: anywhere;

  h3 {
    margin: 0 0 6px;
    font-size: 15px;
    font-weight: 600;
    color: var(--ls-text-primary);
  }

  p {
    margin: 0 0 10px;
    font-size: 13px;
    color: var(--ls-text-secondary);
  }
}

.recovery-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 0;
  border-top: 1px dashed var(--ls-border);

  p {
    margin: 0;
    font-weight: 500;
    color: var(--ls-text-primary);
  }
}

.recovery-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.ended-action {
  display: flex;
}

.detail-left,
.detail-right {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.form-field {
  h4 {
    margin: 0;
  }

  p {
    margin: 0;
  }
}

.timeline-entry {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.timeline-user {
  font-size: 13px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.timeline-desc {
  font-size: 13px;
  color: var(--ls-text-secondary);
  line-height: 1.5;
}

.condition-record-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.condition-record {
  padding: 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
  overflow-wrap: anywhere;
}

.condition-record-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.condition-node {
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.condition-time {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.condition-meta,
.condition-hit {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.condition-hit strong {
  color: var(--ls-text-primary);
}

.condition-evaluations {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.condition-fields {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
}

.condition-field {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 4px 12px;
  font-size: 13px;
}

.condition-field-label {
  color: var(--ls-text-muted);
}

.condition-field-value {
  color: var(--ls-text-primary);
  font-weight: 500;
}

.condition-masked {
  color: var(--ls-text-muted);
}

.attachment-picker {
  position: relative;
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 0 12px;
  overflow: hidden;
  color: var(--ls-primary);
  background: var(--ls-primary-tint);
  border: 1px solid var(--ls-primary-border);
  border-radius: var(--ls-radius-sm);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;

  &:focus-within {
    outline: 2px solid var(--ls-primary);
    outline-offset: 2px;
  }

  &.is-disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }

  input {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    opacity: 0;
    cursor: inherit;
  }
}

.attachment-note,
.attachment-status {
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.attachment-error {
  margin: 0 0 10px;
  font-size: 12px;
  color: var(--ls-danger);
}

.attachment-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;

  li {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 8px 12px;
    background: var(--ls-surface-subtle);
    border: 1px solid var(--ls-border-subtle);
    border-radius: var(--ls-radius-sm);
  }
}

.attachment-name {
  font-size: 13px;
  color: var(--ls-text-primary);
  overflow-wrap: anywhere;
}

.empty-hint {
  font-size: 13px;
  color: var(--ls-text-muted);
}

.dialog-hint {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.dialog-select {
  width: 100%;
}

.dialog-radio {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 12px;
}

@media (max-width: 899px) {
  .pending-detail {
    padding-bottom: 76px;
  }

  .detail-top-card {
    padding: 14px;
  }

  .action-bar {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    justify-content: flex-end;
    padding: 10px 16px;
    background: var(--ls-surface);
    border-top: 1px solid var(--ls-border);
    box-shadow: var(--ls-shadow-sm);
    z-index: 40;
  }
}
</style>
