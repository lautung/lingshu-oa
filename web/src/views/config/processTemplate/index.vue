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
          <el-table-column label="状态" width="240">
            <template #default="scope">
              <div>
                {{ scope.row.statusLabel }}
                <span v-if="scope.row.currentVersion" class="current-version-tag">当前生效</span>
                <span
                  v-if="scope.row.publishSchedule"
                  class="schedule-tag"
                  :class="`is-${String(scope.row.publishSchedule.status || '').toLowerCase()}`"
                >
                  {{ publishScheduleStatusLabel(scope.row.publishSchedule.status) }}
                </span>
              </div>
              <small
                v-if="scope.row.publishSchedule?.status === 'PENDING'"
                class="schedule-message"
              >
                预约时间：{{ scope.row.publishSchedule.scheduledAt || '—' }}
              </small>
              <small
                v-if="scope.row.publishSchedule?.status === 'FAILED'"
                class="schedule-failure"
                role="alert"
              >
                预约发布失败：{{ scope.row.publishSchedule.failureReason || '请重新安排' }}
              </small>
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
          <el-table-column label="操作" width="470" align="center">
            <template #default="scope">
              <el-button link @click="show(scope.row)">查看</el-button>
              <el-button
                v-if="canOpenSimulation(scope.row)"
                v-hasPermi="permissions.simulate"
                link
                @click="openSimulation(scope.row)"
              >
                模拟运行
              </el-button>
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
                v-if="scope.row.canCancelSchedule"
                v-hasPermi="permissions.publish"
                link
                @click="cancelSchedule(scope.row)"
                >取消预约</el-button
              >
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

      <div class="preview-section version-compare-section">
        <h3 class="ls-section-title">版本比较</h3>
        <p class="preview-placeholder">
          选择同一模板的任意两个可视化版本核对变更；只读对比，不改动任何版本与在途申请。
        </p>
        <div class="version-compare-controls">
          <el-select
            v-model="versionCompareBaselineId"
            aria-label="基线版本"
            placeholder="基线版本"
            size="small"
          >
            <el-option
              v-for="version in versionCompareChoices"
              :key="`baseline-${version.id}`"
              :label="versionChoiceLabel(version)"
              :value="String(version.id)"
            />
          </el-select>
          <span class="version-compare-sep">对比</span>
          <el-select
            v-model="versionCompareCandidateId"
            aria-label="对比版本"
            placeholder="对比版本"
            size="small"
          >
            <el-option
              v-for="version in versionCompareChoices"
              :key="`candidate-${version.id}`"
              :label="versionChoiceLabel(version)"
              :value="String(version.id)"
            />
          </el-select>
          <el-button
            type="primary"
            size="small"
            :loading="versionCompareLoading"
            :disabled="!canCompareVersions"
            @click="compareSelectedVersions()"
          >
            比较版本
          </el-button>
        </div>
        <p v-if="versionCompareChoices.length < 2" class="preview-placeholder">
          当前模板少于两个可视化版本，暂无可比较的版本差异。
        </p>
        <p v-if="versionCompareError" role="alert" class="version-compare-error">
          {{ versionCompareError }}
        </p>
        <template v-if="versionCompareDiff">
          <p class="version-diff-summary" aria-label="版本对比摘要">
            {{ versionCompareDiff.summary }}
          </p>
          <p v-if="!versionCompareDiff.hasChanges" class="preview-placeholder">
            所选版本无业务差异。
          </p>
          <el-table v-else :data="versionCompareRows" size="small" aria-label="版本对比明细">
            <el-table-column prop="categoryLabel" label="分类" width="100" />
            <el-table-column prop="changeTypeLabel" label="变化" width="90" />
            <el-table-column prop="before" label="变更前" min-width="140" />
            <el-table-column prop="after" label="变更后" min-width="140" />
            <el-table-column prop="message" label="说明" min-width="220" />
          </el-table>
        </template>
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

      <div v-if="previewVersionDetail && previewSelectedVersion?.processSource === 'UPLOAD'">
        <PackageReportPanel
          :report="packageReport"
          :status="packageReportStatus"
          :error="packageReportError"
          @retry="retryPackageReport"
        />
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
        发布前需由服务端核验修订、模拟依据与风险警告确认；可视化版本请先在发布检查中完成模拟与警告确认。立即发布成功后切换当前生效版本；预约发布按
        UTC+8 到期复验通过才切换，预约期间锁定未发布版本，取消预约后才能编辑。
      </p>
      <p v-if="publishDisabledHint" class="publish-dialog-hint" role="status">
        {{ publishDisabledHint }}
      </p>
      <el-form label-width="88px">
        <el-form-item label="发布方式">
          <el-radio-group v-model="publishMode" aria-label="发布方式">
            <el-radio value="immediate">立即发布</el-radio>
            <el-radio value="scheduled">预约发布</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="publishMode === 'scheduled'" label="预约时间" required>
          <el-input
            v-model="publishScheduledAt"
            type="datetime-local"
            aria-label="预约发布时间"
            placeholder="请选择预约发布时间（UTC+8）"
          />
        </el-form-item>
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
      <p
        v-if="publishMode === 'scheduled' && publishScheduledAtError"
        class="zip-error"
        role="alert"
      >
        {{ publishScheduledAtError }}
      </p>
      <p v-if="publishNoteHint" class="publish-dialog-hint" role="status">{{ publishNoteHint }}</p>
      <p v-if="publishError" class="zip-error" role="alert">{{ publishError }}</p>
      <template #footer>
        <el-button @click="goPublishCheck(publishTarget)">前往发布检查</el-button>
        <el-button @click="publishVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="publishSaving"
          :disabled="publishSubmitDisabled"
          @click="submitPublish"
        >
          {{ publishMode === 'scheduled' ? '确认预约' : '确认发布' }}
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
import PackageReportPanel from './PackageReportPanel.vue'
import {
  packageReportRequest,
  parsePackageReport,
  type PackageReport,
} from '@/config/process-package-report'
import {
  BUSINESS_TYPE_OPTIONS,
  CREATE_REVISION_CONFIRM_MESSAGE,
  PROCESS_TEMPLATE_PERMISSIONS,
  TEMPLATE_PURPOSE_OPTIONS,
  bindBusinessTemplate,
  canBindBusiness,
  canOpenSimulation,
  canRestoreVersion,
  canSetPurpose,
  createRevision,
  defaultVersionCompareSelection,
  enabledToggleConfirmMessage,
  enabledToggleLabel,
  enabledToggleSuccessMessage,
  listRequest,
  presentListRecord,
  presentPurposeForm,
  presentTemplatePreview,
  presentVersionDetail,
  removeUnpublished,
  restoreVersion,
  restoreVersionConfirmMessage,
  setTemplateEnabled,
  setTemplatePurpose,
  publishDialogHint,
  submitTemplatePublish,
  submitTemplateSchedule,
  cancelPublishSchedule,
  versionChoiceLabel as formatVersionChoiceLabel,
  visualVersionChoices,
} from '@/config/process-template'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import type { NoListQuery } from '@/list/list-read'
import {
  RELEASE_NOTE_MAX_LENGTH,
  parseVersionDiff,
  presentVersionDiffRows,
  publishScheduleAtError,
  publishScheduleStatusLabel,
  releaseNoteHint,
  releaseNoteError,
  versionDiffRequest,
} from '@/config/process-publish'
import type { VersionDiff, VersionDiffRow } from '@/config/process-publish'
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
  components: { DataCard, ListLoadError, ListPagination, PageHeader, PackageReportPanel },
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
      canSetPurpose,
      canBindBusiness,
      canOpenSimulation,
      publishScheduleStatusLabel,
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
      packageReport: null as PackageReport | null,
      packageReportStatus: 'idle' as 'idle' | 'loading' | 'ready' | 'error',
      packageReportError: '',
      packageReportVersionId: '' as string | number,
      packageReportRequestNumber: 0,
      versionCompareBaselineId: '',
      versionCompareCandidateId: '',
      versionCompareLoading: false,
      versionCompareError: '',
      versionCompareDiff: null as VersionDiff | null,
      versionCompareRows: [] as VersionDiffRow[],
      versionCompareRequestNumber: 0,
      purposeVisible: false,
      purposeSaving: false,
      publishVisible: false,
      publishSaving: false,
      publishTarget: null as ProcessTemplateRecord | null,
      publishMode: 'immediate' as 'immediate' | 'scheduled',
      publishScheduledAt: '',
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
      return releaseNoteHint(this.publishNote)
    },
    publishDisabledHint(): string {
      return publishDialogHint(this.publishTarget)
    },
    publishScheduledAtError(): string {
      if (this.publishMode !== 'scheduled') return ''
      return publishScheduleAtError(this.publishScheduledAt)
    },
    publishSubmitDisabled(): boolean {
      return (
        !!this.publishNoteError ||
        this.publishSaving ||
        (this.publishMode === 'scheduled' && !!this.publishScheduledAtError)
      )
    },
    versionCompareChoices(): ProcessTemplateVersionItem[] {
      return visualVersionChoices(this.previewVersions)
    },
    canCompareVersions(): boolean {
      return (
        this.versionCompareChoices.length >= 2 &&
        this.versionCompareBaselineId !== '' &&
        this.versionCompareCandidateId !== '' &&
        !this.versionCompareLoading
      )
    },
  },
  methods: {
    openPurpose(row: ProcessTemplateRecord) {
      this.purposeForm = presentPurposeForm(row)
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
    openSimulation(row: ProcessTemplateRecord) {
      if (!canOpenSimulation(row) || row.id == null || row.id === '') return
      void this.$router.push(templateSetPath(row.id, 3))
    },
    show(row: ProcessTemplateRecord) {
      this.preview = row
      const preview = presentTemplatePreview(row)
      this.previewVersions = preview.versions
      this.previewPurposeLabel = preview.purposeLabel
      this.previewEnabledLabel = preview.enabledLabel
      this.previewCurrentVersionLabel = preview.currentVersionLabel
      this.previewUnpublishedVersionLabel = preview.unpublishedVersionLabel
      const compareSelection = defaultVersionCompareSelection(preview.versions)
      this.versionCompareBaselineId = compareSelection.baselineVersionId
      this.versionCompareCandidateId = compareSelection.candidateVersionId
      this.resetVersionCompare()
      if (preview.initialVersion) this.selectVersion(preview.initialVersion)
      else {
        this.previewSelectedVersion = null
        this.previewVersionDetail = null
        this.resetPackageReport()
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
      this.resetPackageReport()
      if (item.processSource === 'UPLOAD' && item.id != null && item.id !== '') {
        void this.loadPackageReport(item.id)
      }
    },
    resetPackageReport() {
      this.packageReportRequestNumber += 1
      this.packageReport = null
      this.packageReportStatus = 'idle'
      this.packageReportError = ''
      this.packageReportVersionId = ''
    },
    async loadPackageReport(versionId: string | number) {
      if (versionId == null || versionId === '') return
      const number = ++this.packageReportRequestNumber
      this.packageReportVersionId = versionId
      this.packageReport = null
      this.packageReportStatus = 'loading'
      this.packageReportError = ''
      try {
        const response = await request(packageReportRequest(versionId))
        if (number !== this.packageReportRequestNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '流程包结构分析读取失败，请重试')
        }
        this.packageReport = parsePackageReport(response.data)
        this.packageReportStatus = 'ready'
      } catch (error: unknown) {
        if (number !== this.packageReportRequestNumber) return
        this.packageReport = null
        this.packageReportStatus = 'error'
        this.packageReportError =
          failureMessage(error) ||
          (error instanceof Error && error.message ? error.message : '') ||
          '流程包结构分析读取失败，请重试'
      }
    },
    retryPackageReport() {
      if (this.packageReportStatus !== 'error' || this.packageReportVersionId === '') return
      return this.loadPackageReport(this.packageReportVersionId)
    },
    versionChoiceLabel(version: ProcessTemplateVersionItem): string {
      return formatVersionChoiceLabel(version)
    },
    resetVersionCompare() {
      this.versionCompareRequestNumber += 1
      this.versionCompareLoading = false
      this.versionCompareError = ''
      this.versionCompareDiff = null
      this.versionCompareRows = []
    },
    async compareSelectedVersions() {
      if (!this.canCompareVersions) return
      const templateId = this.preview.templateId ?? this.preview.id
      if (templateId == null || templateId === '') return
      const number = ++this.versionCompareRequestNumber
      this.versionCompareLoading = true
      this.versionCompareError = ''
      this.versionCompareDiff = null
      this.versionCompareRows = []
      try {
        const response = await request(
          versionDiffRequest(
            templateId,
            this.versionCompareBaselineId,
            this.versionCompareCandidateId,
          ),
        )
        if (number !== this.versionCompareRequestNumber) return
        if (response.code !== 200) {
          throw new Error(response.message || '版本比较失败，请重试')
        }
        const diff = parseVersionDiff(response.data)
        if (!diff) throw new Error('版本比较结果不完整，请重试')
        this.versionCompareDiff = diff
        this.versionCompareRows = presentVersionDiffRows(diff)
      } catch (error: unknown) {
        if (number !== this.versionCompareRequestNumber) return
        this.versionCompareDiff = null
        this.versionCompareRows = []
        this.versionCompareError =
          failureMessage(error) ||
          (error instanceof Error && error.message ? error.message : '') ||
          '版本比较失败，请重试'
      } finally {
        if (number === this.versionCompareRequestNumber) {
          this.versionCompareLoading = false
        }
      }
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
    openPublish(template: ProcessTemplateRecord) {
      this.publishTarget = template
      this.publishMode = 'immediate'
      this.publishScheduledAt = ''
      this.publishNote = ''
      this.publishError = ''
      this.publishVisible = true
    },
    cancelSchedule(template: ProcessTemplateListItem | Record<string, unknown>) {
      const item = template as ProcessTemplateListItem
      if (!item.canCancelSchedule || item.id == null || item.id === '') {
        return Promise.resolve(false)
      }
      return this.list.confirmWrite(
        '取消预约发布后未发布版本恢复可编辑，到期不会执行，确认取消？',
        () => cancelPublishSchedule(item.id as string | number, request),
        '已取消预约发布',
      )
    },
    goPublishCheck(template: ProcessTemplateRecord | null) {
      const id = template?.id
      if (id == null || id === '') return
      this.publishVisible = false
      void this.$router.push(templateSetPath(id, 3))
    },
    async submitPublish() {
      if (!this.publishTarget || this.publishSubmitDisabled) return
      this.publishSaving = true
      this.publishError = ''
      const outcome =
        this.publishMode === 'scheduled'
          ? await submitTemplateSchedule(
              this.publishTarget,
              this.publishScheduledAt,
              this.publishNote,
              request,
            )
          : await submitTemplatePublish(this.publishTarget, this.publishNote, request)
      this.publishSaving = false
      if (outcome.ok) {
        ElMessage.success(outcome.message)
        this.publishVisible = false
        this.list.refresh()
        return
      }
      this.publishError = outcome.message
      ElMessage.error(outcome.message)
      if (outcome.conflict) this.list.refresh()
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

.schedule-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 0 6px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface-subtle);
  color: var(--ls-text-secondary);
  font-size: 12px;
}

.schedule-tag.is-pending {
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
}

.schedule-tag.is-failed {
  background: var(--ls-danger-tint);
  color: var(--ls-danger);
}

.schedule-message {
  display: block;
  color: var(--ls-text-muted);
}

.schedule-failure {
  display: block;
  color: var(--ls-danger);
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

.version-compare-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin: 10px 0;
}

.version-compare-sep {
  color: var(--ls-text-secondary);
  font-size: 13px;
}

.version-compare-error {
  margin: 8px 0 0;
  color: var(--ls-danger);
  font-size: 13px;
}

.version-diff-summary {
  margin: 10px 0 8px;
  color: var(--ls-text-secondary);
  font-size: 13px;
  font-weight: 600;
}
</style>
