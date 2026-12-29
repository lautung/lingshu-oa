<template>
  <div class="ls-page process-template-page">
    <PageHeader title="审批模板" subtitle="设计审批表单、部署 BPMN 流程并发布上线供全员发起">
      <template #actions>
        <el-button v-hasPermi="permissions.add" type="primary" @click="openCreate">新建</el-button>
      </template>
    </PageHeader>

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
          <el-table-column prop="name" label="审批名称" min-width="140" />
          <el-table-column label="版本" width="80" align="center">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.versionLabel || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="用途" min-width="120">
            <template #default="scope">
              <div>{{ scope.row.purposeLabel || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="启停" width="90" align="center">
            <template #default="scope">
              <el-tag
                v-if="scope.row.templateEnabledLabel"
                :type="scope.row.templateEnabled ? 'success' : 'info'"
                size="small"
              >
                {{ scope.row.templateEnabledLabel }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="流程来源" width="110">
            <template #default="scope">
              {{ scope.row.processSourceLabel || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="图标" width="80" align="center">
            <template #default="scope">
              <img v-if="scope.row.iconUrl" :src="scope.row.iconUrl" class="template-icon" alt="" />
            </template>
          </el-table-column>
          <el-table-column prop="processTypeName" label="审批类型" min-width="120" />
          <el-table-column prop="description" label="描述" min-width="160" />
          <el-table-column label="状态" width="220">
            <template #default="scope">
              <div>
                {{ scope.row.statusLabel }}
                <span v-if="scope.row.currentVersion" class="current-version-tag">当前生效</span>
              </div>
              <small v-if="scope.row.availabilityMessage" class="availability-message">
                {{ scope.row.availabilityMessage }}
              </small>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.createTime }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="updateTime" label="更新时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.updateTime }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="380" align="center">
            <template #default="scope">
              <el-button link @click="show(scope.row)">查看</el-button>
              <el-button
                v-if="scope.row.canEdit"
                v-hasPermi="permissions.edit"
                link
                @click="openEdit(scope.row.id)"
              >
                编辑
              </el-button>
              <el-button
                v-if="scope.row.canToggleEnabled"
                v-hasPermi="permissions.edit"
                link
                @click="toggleEnabled(scope.row)"
              >
                {{ enabledToggleLabel(scope.row) }}
              </el-button>
              <el-button
                v-if="canSetPurpose(scope.row)"
                v-hasPermi="permissions.edit"
                link
                @click="openPurpose(scope.row)"
              >
                设置用途
              </el-button>
              <el-button
                v-if="canBindBusiness(scope.row)"
                v-hasPermi="permissions.edit"
                link
                @click="bindBusiness(scope.row)"
              >
                设为业务绑定
              </el-button>
              <el-button
                v-if="scope.row.canDelete"
                v-hasPermi="permissions.remove"
                link
                @click="remove(scope.row)"
                >删除</el-button
              >
              <el-button
                v-if="scope.row.canPublish"
                v-hasPermi="permissions.publish"
                link
                @click="openPublish(scope.row)"
              >
                发布
              </el-button>
              <el-button
                v-if="scope.row.canCreateRevision"
                v-hasPermi="permissions.edit"
                link
                @click="createRevision(scope.row)"
              >
                创建新版本
              </el-button>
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

    <el-dialog v-model="previewVisible" title="查看审批模板" width="720px">
      <div class="preview-section">
        <h3 class="ls-section-title">模板信息</h3>
        <el-alert
          v-if="preview.purposeReviewMessage"
          :title="preview.purposeReviewMessage"
          type="warning"
          :closable="false"
          show-icon
          class="preview-alert"
        />
        <div class="ls-kv-grid">
          <div class="ls-kv-item">
            <span class="ls-kv-label">审批类型</span>
            <span class="ls-kv-value">{{ preview.processTypeName || '—' }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">模板名称</span>
            <span class="ls-kv-value">{{ preview.name || '—' }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">模板用途</span>
            <span class="ls-kv-value">{{ previewPurposeLabel }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">启用状态</span>
            <span class="ls-kv-value">{{ previewEnabledLabel }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">当前生效版本</span>
            <span class="ls-kv-value ls-tnum">{{ previewCurrentVersionLabel }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">未发布版本</span>
            <span class="ls-kv-value ls-tnum">{{ previewUnpublishedVersionLabel }}</span>
          </div>
        </div>
      </div>

      <div class="preview-section">
        <h3 class="ls-section-title">模板版本</h3>
        <el-table :data="previewVersions" size="small">
          <el-table-column label="版本" width="70">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.versionLabel || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="versionStateLabel" label="状态" width="100" />
          <el-table-column label="当前生效" width="90">
            <template #default="scope">
              {{ scope.row.currentVersion ? '是' : '—' }}
            </template>
          </el-table-column>
          <el-table-column label="流程来源" width="100">
            <template #default="scope">
              {{ scope.row.processSourceLabel || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="恢复来源" width="110">
            <template #default="scope">
              {{ scope.row.restoredFromVersionLabel || '—' }}
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" />
          <el-table-column label="操作" width="190">
            <template #default="scope">
              <el-button link @click="selectVersion(scope.row)">查看</el-button>
              <el-button
                v-if="canRestoreFromVersion(scope.row)"
                v-hasPermi="permissions.edit"
                link
                @click="restoreFromVersion(scope.row)"
              >
                从此版本恢复
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div v-if="previewVersionDetail" class="preview-section">
        <h3 class="ls-section-title">
          版本详情 {{ previewVersionDetail.versionLabel || '' }}
          <span class="preview-version-state">{{ previewVersionDetail.versionStateLabel }}</span>
        </h3>
        <div class="ls-kv-grid">
          <div class="ls-kv-item">
            <span class="ls-kv-label">流程来源</span>
            <span class="ls-kv-value">{{ previewVersionDetail.processSourceLabel || '—' }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">恢复来源</span>
            <span class="ls-kv-value">{{
              previewVersionDetail.restoredFromVersionLabel || '—'
            }}</span>
          </div>
        </div>
        <div class="preview-form-wrap">
          <form-create v-if="previewVisible" :rule="previewRule" :option="previewOption" />
        </div>
      </div>

      <div v-if="previewVersionDetail" class="preview-section">
        <h3 class="ls-section-title">版本流程步骤</h3>
        <ul v-if="previewVersionDetail.steps.length" class="version-step-list">
          <li v-for="step in previewVersionDetail.steps" :key="step.key">
            <span class="version-step-key ls-tnum">{{ step.key }}</span>
            <span class="version-step-name">{{ step.name }}</span>
            <span class="version-step-kind">{{ step.kindLabel }}</span>
            <span class="version-step-approver">{{ step.approverLabel }}</span>
          </li>
        </ul>
        <p v-else class="preview-placeholder">该版本没有可展示的流程步骤。</p>
      </div>

      <div v-if="previewVersionDetail" class="preview-section">
        <h3 class="ls-section-title">版本审批人规则</h3>
        <el-table
          v-if="previewVersionDetail.approverRules.length"
          :data="previewVersionDetail.approverRules"
          size="small"
        >
          <el-table-column label="节点" min-width="140">
            <template #default="scope">
              {{ scope.row.nodeName || scope.row.nodeKey }}
            </template>
          </el-table-column>
          <el-table-column prop="sourceLabel" label="审批人来源" width="120" />
          <el-table-column prop="targetLabel" label="目标" min-width="160" />
        </el-table>
        <p v-else class="preview-placeholder">该版本没有审批人规则记录。</p>
      </div>
      <template #footer>
        <el-button @click="previewVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="purposeVisible" title="设置模板用途" width="480px">
      <el-alert
        v-if="purposeForm.locked"
        title="首次发布后模板用途固定，不能修改"
        type="info"
        :closable="false"
        show-icon
        class="preview-alert"
      />
      <el-form label-width="96px">
        <el-form-item label="模板用途">
          <el-select
            v-model="purposeForm.purpose"
            :disabled="purposeForm.locked"
            placeholder="请选择模板用途"
            aria-label="模板用途"
          >
            <el-option
              v-for="item in TEMPLATE_PURPOSE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="purposeForm.purpose === 'BUSINESS'" label="业务类型">
          <el-select
            v-model="purposeForm.businessType"
            :disabled="purposeForm.locked"
            placeholder="请选择业务类型"
            aria-label="业务类型"
          >
            <el-option
              v-for="item in BUSINESS_TYPE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="purposeVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="purposeSaving"
          :disabled="
            purposeForm.locked ||
            !purposeForm.purpose ||
            (purposeForm.purpose === 'BUSINESS' && !purposeForm.businessType)
          "
          @click="savePurpose"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="publishVisible" title="发布审批模板" width="520px">
      <p class="publish-dialog-hint">
        发布前需由服务端核验修订、模拟依据与风险警告确认；可视化版本请先在发布检查中完成模拟与警告确认。发布成功后立即切换当前生效版本。
      </p>
      <el-form label-width="88px">
        <el-form-item label="发布说明" required>
          <el-input
            v-model="publishNote"
            type="textarea"
            :rows="4"
            :maxlength="publishNoteMaxLength"
            show-word-limit
            placeholder="请填写本次发布的制度变化说明（必填，最多 500 字）"
            aria-label="发布说明"
          />
        </el-form-item>
      </el-form>
      <p v-if="publishNoteHint" class="publish-dialog-hint" role="status">{{ publishNoteHint }}</p>
      <p v-if="publishError" class="zip-error" role="alert">{{ publishError }}</p>
      <template #footer>
        <el-button @click="goPublishCheck(publishTarget)">前往发布检查</el-button>
        <el-button @click="publishVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="publishSaving"
          :disabled="!!publishNoteError || publishSaving"
          @click="submitPublish"
        >
          确认发布
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'

import request from '@/request/request'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  BUSINESS_TYPE_OPTIONS,
  CREATE_REVISION_CONFIRM_MESSAGE,
  PROCESS_TEMPLATE_PERMISSIONS,
  TEMPLATE_PURPOSE_OPTIONS,
  bindBusinessTemplate,
  canRestoreVersion,
  createRevision,
  enabledToggleConfirmMessage,
  enabledToggleLabel,
  enabledToggleSuccessMessage,
  listRequest,
  presentListRecord,
  presentVersion,
  presentVersionDetail,
  TEMPLATE_CONFLICT_MESSAGE,
  publish,
  publishConfirmMessage,
  publishSuccessMessage,
  removeUnpublished,
  restoreVersion,
  restoreVersionConfirmMessage,
  setTemplateEnabled,
  setTemplatePurpose,
  templatePurposeLabel,
  versionLabel,
} from '@/config/process-template'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import type { NoListQuery } from '@/list/list-read'
import { RELEASE_NOTE_MAX_LENGTH, releaseNoteError } from '@/config/process-publish'
import { templateSetPath } from '@/router/paths'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type {
  FormDesignerOption,
  FormRule,
  ProcessTemplateListItem,
  ProcessTemplateRecord,
  ProcessTemplateVersionDetail,
  ProcessTemplateVersionItem,
} from '@/types/domain'
import { failureMessage } from '@/request/request-failure'
import { ElMessage } from 'element-plus'

export default defineComponent({
  name: 'ProcessTemplateList',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<ProcessTemplateRecord, ProcessTemplateListItem, NoListQuery>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size }) => listRequest(page, size),
      present: presentListRecord,
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      permissions: PROCESS_TEMPLATE_PERMISSIONS,
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      enabledToggleLabel,
    }
  },
  data() {
    return {
      TEMPLATE_PURPOSE_OPTIONS,
      BUSINESS_TYPE_OPTIONS,
      previewVisible: false,
      preview: {} as ProcessTemplateRecord,
      previewVersions: [] as ProcessTemplateVersionItem[],
      previewSelectedVersion: null as ProcessTemplateVersionItem | null,
      previewVersionDetail: null as ProcessTemplateVersionDetail | null,
      previewPurposeLabel: '—',
      previewEnabledLabel: '—',
      previewCurrentVersionLabel: '—',
      previewUnpublishedVersionLabel: '—',
      previewRule: [] as FormRule[],
      previewOption: { submitBtn: false } as FormDesignerOption,
      purposeVisible: false,
      purposeSaving: false,
      publishVisible: false,
      publishSaving: false,
      publishTarget: null as ProcessTemplateRecord | null,
      publishNote: '',
      publishNoteMaxLength: RELEASE_NOTE_MAX_LENGTH,
      publishError: '',
      purposeForm: {
        templateId: '' as string | number,
        purpose: 'GENERAL',
        businessType: '',
        locked: false,
      },
    }
  },
  computed: {
    publishNoteError(): string {
      return releaseNoteError(this.publishNote)
    },
    publishNoteHint(): string {
      if (!this.publishNote.trim()) return '发布说明为必填项，填写后才能发布。'
      return this.publishNoteError
    },
  },
  methods: {
    canSetPurpose(row: ProcessTemplateRecord): boolean {
      return row.purposeLocked === false || !!row.purposeReviewRequired
    },
    canBindBusiness(row: ProcessTemplateRecord): boolean {
      return row.templatePurpose === 'BUSINESS' && row.currentVersion === true
    },
    openPurpose(row: ProcessTemplateRecord) {
      this.purposeForm = {
        templateId: row.templateId ?? row.id ?? '',
        purpose:
          row.templatePurpose === 'BUSINESS'
            ? 'BUSINESS'
            : row.templatePurpose === 'GENERAL'
              ? 'GENERAL'
              : '',
        businessType: row.templateBusinessType || '',
        locked: row.purposeLocked === true,
      }
      this.purposeVisible = true
    },
    async savePurpose() {
      if (this.purposeSaving || this.purposeForm.locked || !this.purposeForm.purpose) return
      if (this.purposeForm.purpose === 'BUSINESS' && !this.purposeForm.businessType) return
      this.purposeSaving = true
      try {
        const ok = await this.list.runWrite(
          () =>
            setTemplatePurpose(
              this.purposeForm.templateId,
              {
                purpose: this.purposeForm.purpose,
                businessType:
                  this.purposeForm.purpose === 'BUSINESS' ? this.purposeForm.businessType : '',
              },
              request,
            ),
          '模板用途已保存',
        )
        if (ok) this.purposeVisible = false
      } finally {
        this.purposeSaving = false
      }
    },
    bindBusiness(row: ProcessTemplateRecord) {
      if (!row.templateBusinessType) return Promise.resolve(false)
      const templateId = row.templateId ?? row.id
      if (templateId == null || templateId === '') return Promise.resolve(false)
      return this.list.confirmWrite(
        `确认将业务类型「${row.templateBusinessType}」绑定到此模板？`,
        () => bindBusinessTemplate(row.templateBusinessType || '', templateId, request),
        '业务绑定已更新',
      )
    },
    toggleEnabled(template: ProcessTemplateRecord) {
      const templateId = template.templateId ?? template.id
      if (templateId == null || templateId === '') return Promise.resolve(false)
      return this.list.confirmWrite(
        enabledToggleConfirmMessage(template),
        () => setTemplateEnabled(templateId, template.templateEnabled === false, request),
        enabledToggleSuccessMessage(template),
      )
    },
    openCreate() {
      this.$router.push(templateSetPath())
    },
    openEdit(id: string | number | undefined) {
      if (id == null) return
      this.$router.push(templateSetPath(id))
    },
    show(row: ProcessTemplateRecord) {
      this.preview = row
      const versions = (
        Array.isArray(row.versions) && row.versions.length > 0 ? row.versions : [row]
      ).map((version) => presentVersion(version as ProcessTemplateRecord))
      this.previewVersions = versions
      this.previewPurposeLabel = templatePurposeLabel(row) || '—'
      this.previewEnabledLabel =
        row.templateEnabled == null ? '—' : row.templateEnabled ? '启用' : '停用'
      this.previewCurrentVersionLabel =
        versions.find((version) => version.currentVersion)?.versionLabel ||
        (row.status === 1 ? versionLabel(row.versionNo) : undefined) ||
        '—'
      this.previewUnpublishedVersionLabel =
        versions.find((version) => version.status !== 1)?.versionLabel ||
        (row.status !== 1 ? versionLabel(row.versionNo) : undefined) ||
        '—'
      const initialVersion =
        versions.find((version) => version.currentVersion) || versions[0] || null
      if (initialVersion) this.selectVersion(initialVersion)
      else {
        this.previewSelectedVersion = null
        this.previewVersionDetail = null
      }
      this.previewVisible = true
    },
    selectVersion(version: ProcessTemplateVersionItem | Record<string, unknown>) {
      const item = version as ProcessTemplateVersionItem
      this.previewSelectedVersion = item
      const detail = presentVersionDetail(item as ProcessTemplateRecord)
      this.previewVersionDetail = detail
      this.previewRule = detail.formRule
      this.previewOption = Object.assign({}, detail.formOption, { submitBtn: false })
    },
    canRestoreFromVersion(version: ProcessTemplateVersionItem | Record<string, unknown>): boolean {
      return canRestoreVersion(this.preview, version as ProcessTemplateVersionItem)
    },
    async restoreFromVersion(version: ProcessTemplateVersionItem | Record<string, unknown>) {
      const item = version as ProcessTemplateVersionItem
      if (!canRestoreVersion(this.preview, item)) return false
      const templateId = this.preview.templateId ?? this.preview.id
      if (templateId == null || templateId === '' || !item.id) return false
      let createdId: ProcessTemplateRecord['id'] = ''
      const ok = await this.list.confirmWrite(
        restoreVersionConfirmMessage(item),
        async () => {
          try {
            const response = await restoreVersion(templateId, item.id, request)
            createdId = response?.data?.id ?? ''
            return response
          } catch (error: unknown) {
            ElMessage.error(
              failureMessage(error) ||
                (error instanceof Error && error.message ? error.message : '') ||
                '恢复失败，请重试',
            )
            throw error
          }
        },
        '已恢复为新的未发布版本',
      )
      if (ok && createdId != null && createdId !== '') {
        await this.$router.push(templateSetPath(createdId))
      }
      return ok
    },
    publishTemplate(template: ProcessTemplateRecord, releaseNote = '') {
      return this.list.confirmWrite(
        publishConfirmMessage(template),
        async () => {
          try {
            return await publish(template, request, [], releaseNote)
          } catch (error: unknown) {
            const message = failureMessage(error) || '发布失败，请重试'
            ElMessage.error(message)
            if (message === TEMPLATE_CONFLICT_MESSAGE) this.list.refresh()
            throw error
          }
        },
        publishSuccessMessage(template),
      )
    },
    openPublish(template: ProcessTemplateRecord) {
      this.publishTarget = template
      this.publishNote = ''
      this.publishError = ''
      this.publishVisible = true
    },
    goPublishCheck(template: ProcessTemplateRecord | null) {
      const id = template?.id
      if (id == null || id === '') return
      this.publishVisible = false
      void this.$router.push(templateSetPath(id, 3))
    },
    async submitPublish() {
      if (!this.publishTarget || this.publishSaving || this.publishNoteError) return
      this.publishSaving = true
      this.publishError = ''
      try {
        const response = await publish(this.publishTarget, request, [], this.publishNote)
        if (response?.code !== 200) {
          throw new Error(response?.message || '发布失败，请重试')
        }
        ElMessage.success(publishSuccessMessage(this.publishTarget))
        this.publishVisible = false
        this.list.refresh()
      } catch (error: unknown) {
        const message =
          failureMessage(error) ||
          (error instanceof Error && error.message ? error.message : '') ||
          '发布失败，请重试'
        this.publishError = message
        ElMessage.error(message)
        if (message === TEMPLATE_CONFLICT_MESSAGE) this.list.refresh()
      } finally {
        this.publishSaving = false
      }
    },
    async createRevision(row: ProcessTemplateRecord) {
      const templateId = row.templateId
      if (templateId == null || templateId === '') return false
      let createdId: ProcessTemplateRecord['id']
      const ok = await this.list.confirmWrite(
        CREATE_REVISION_CONFIRM_MESSAGE,
        async () => {
          const response = await createRevision(templateId, request)
          createdId = response?.data?.id
          return response
        },
        '已创建新版本',
      )
      if (ok && createdId != null && createdId !== '') {
        await this.$router.push(templateSetPath(createdId))
      }
      return ok
    },
    remove(template: ProcessTemplateRecord) {
      return this.list.confirmRemove(
        '此操作将永久删除该审批模板, 是否继续?',
        () => removeUnpublished(template, request),
        '删除成功',
      )
    },
  },
})
</script>

<style lang="scss" scoped>
.publish-dialog-hint {
  margin: 0 0 12px;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.zip-error {
  margin: 8px 0 0;
  color: var(--ls-danger);
  font-size: 13px;
}

.template-icon {
  width: 30px;
  height: 30px;
  vertical-align: middle;
  border-radius: 6px;
}

.availability-message {
  color: var(--ls-warning);
}

.current-version-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 0 6px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-size: 12px;
}

.preview-alert {
  margin-bottom: 12px;
}

.preview-section + .preview-section {
  margin-top: 20px;
}

.preview-form-wrap {
  margin-top: 12px;
  padding: 14px;
  border-radius: var(--ls-radius-md, 10px);
  border: 1px solid var(--ls-border);
  background: var(--ls-surface-subtle);
}

.preview-version-state {
  margin-left: 8px;
  padding: 0 6px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-size: 12px;
  font-weight: 400;
}

.version-step-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.version-step-list li {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: baseline;
  padding: 8px 10px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface-subtle);
  font-size: 13px;
}

.version-step-key {
  color: var(--ls-text-muted);
}

.version-step-name {
  color: var(--ls-text-primary);
  font-weight: 600;
}

.version-step-kind,
.version-step-approver {
  color: var(--ls-text-secondary);
}

.preview-placeholder {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}
</style>
