<template>
  <div v-if="edit" v-loading="state.phase === 'loading'" class="ls-page template-set-page">
    <PageHeader title="审批模板设置" subtitle="按三步向导配置基础信息、表单字段与 BPMN 流程部署">
      <template #actions>
        <div class="tools ls-toolbar-actions">
          <el-button
            v-if="state.step > 0"
            :disabled="!state.canNavigateSteps"
            @click="edit.previous()"
            >上一步</el-button
          >
          <el-button
            v-if="state.form.id"
            v-hasPermi="permissions.edit"
            type="primary"
            :disabled="state.step === 2 ? !state.canSave : !state.canNavigateSteps"
            @click="edit.next()"
          >
            {{ state.step === 2 ? '提交保存' : '下一步' }}
          </el-button>
          <el-button
            v-else
            v-hasPermi="permissions.add"
            type="primary"
            :disabled="state.step === 2 ? !state.canSave : !state.canNavigateSteps"
            @click="edit.next()"
          >
            {{ state.step === 2 ? '提交保存' : '下一步' }}
          </el-button>
          <el-button @click="edit.back()">返回</el-button>
        </div>
      </template>
    </PageHeader>

    <DataCard class="steps-card">
      <el-steps :active="state.step" finish-status="success" align-center>
        <el-step v-for="title in wizardSteps" :key="title" :title="title" />
      </el-steps>
    </DataCard>

    <div v-if="state.phase === 'uncertain'" class="result-panel" role="alert">
      <h2>模板保存结果待确认</h2>
      <p>{{ state.error }}。本次提交内容已保留，暂停修改与再次保存。</p>
      <p>原保存仍可能生效；列表暂未找到目标内容也不能证明保存失败。</p>
      <div class="result-panel__actions">
        <el-button @click="edit.openList()">另开模板列表核实</el-button>
        <el-button type="warning" @click="edit.endEditing()">结束本次编辑</el-button>
      </div>
    </div>
    <div v-else-if="state.error" class="result-panel" role="alert">
      <p>{{ state.error }}</p>
      <el-button v-if="state.phase === 'load-error'" @click="edit.reload()">重试读取</el-button>
      <el-button
        v-if="state.phase === 'design-error'"
        :disabled="state.capturing"
        @click="edit.retryDesigner()"
        >重试表单设计</el-button
      >
    </div>
    <p v-if="state.phase === 'saving'" role="status" class="saving-status">
      正在保存审批模板，本次提交内容已固定。离开不撤销已提交的保存。
    </p>

    <DataCard v-show="state.step === 0" class="step-pane" title="基本信息">
      <el-form
        label-width="100px"
        :disabled="!state.canEdit"
        :model="state.form"
        :rules="templateRules"
        class="basic-form"
      >
        <el-form-item label="审批类型" for="template-type" prop="processTypeId">
          <el-select
            id="template-type"
            :model-value="state.form.processTypeId"
            placeholder="请选择审批类型"
            @update:model-value="edit.updateBasic({ processTypeId: $event })"
          >
            <el-option
              v-for="item in state.types"
              :key="item.id"
              :label="item.name"
              :value="item.id ?? ''"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="审批名称" for="template-name" prop="name">
          <el-input
            id="template-name"
            :model-value="state.form.name"
            @update:model-value="edit.updateBasic({ name: $event })"
          />
        </el-form-item>
        <el-form-item label="模板用途" for="template-purpose" prop="purpose">
          <el-select
            id="template-purpose"
            :model-value="state.form.purpose"
            :disabled="!!state.form.purposeLocked"
            placeholder="请选择模板用途"
            @update:model-value="edit.updateBasic({ purpose: $event })"
          >
            <el-option
              v-for="item in TEMPLATE_PURPOSE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <p v-if="state.form.purposeLocked" class="field-hint">
            首次发布后模板用途固定，不能修改。
          </p>
        </el-form-item>
        <el-form-item
          v-if="state.form.purpose === 'BUSINESS'"
          label="业务类型"
          for="template-business-type"
          prop="businessType"
        >
          <el-select
            id="template-business-type"
            :model-value="state.form.businessType"
            :disabled="!!state.form.purposeLocked"
            placeholder="请选择业务类型"
            @update:model-value="edit.updateBasic({ businessType: $event })"
          >
            <el-option
              v-for="item in BUSINESS_TYPE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="审批图标" for="template-icon">
          <el-select
            id="template-icon"
            :model-value="state.form.iconUrl"
            placeholder="请选择审批图标"
            @update:model-value="edit.updateBasic({ iconUrl: $event })"
          >
            <el-option
              v-for="item in iconList"
              :key="item.tag + item.iconUrl"
              :label="item.tag"
              :value="item.iconUrl"
            >
              <img :src="item.iconUrl" class="template-icon" alt="" />
              <span>{{ item.tag }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="描述" for="template-description">
          <el-input
            id="template-description"
            :model-value="state.form.description"
            @update:model-value="edit.updateBasic({ description: $event })"
          />
        </el-form-item>
      </el-form>
    </DataCard>

    <DataCard v-show="state.step === 1" class="step-pane" title="表单设置">
      <div class="designer-mobile-hint">
        提示：可视化表单设计器画布较宽，建议在桌面端宽屏环境下拖拽编排字段。
      </div>
      <div v-show="!inspectionDesign" v-inert="!state.canEdit">
        <fc-designer ref="designer" height="520px" />
      </div>
      <div v-if="inspectionDesign" class="submitted-form-preview" aria-label="本次提交的表单设计">
        <h3>本次提交的表单设计</h3>
        <form-create :rule="inspectionDesign.rule" :option="inspectionDesign.option" />
      </div>
    </DataCard>

    <DataCard v-show="state.step === 2" class="step-pane" title="流程设置与节点审批人">
      <div class="zip-upload-panel">
        <label v-hasPermi="permissions.upload" class="zip-label" for="template-zip"
          >选择流程 zip</label
        >
        <input
          v-hasPermi="permissions.upload"
          id="template-zip"
          type="file"
          accept=".zip,application/zip"
          :disabled="!state.canEdit"
          @change="selectZip"
        />
        <p class="zip-hint">只能上传 zip 压缩文件，且不超过 2048kb。</p>
        <p v-if="state.zipStatus === 'uploading'" role="status" class="zip-status">
          流程 zip 正在上传，完成前暂停保存；可重新选择文件。
        </p>
        <div v-if="state.uploadError" class="zip-error" role="alert">
          <p>流程 zip 上传失败：{{ state.uploadError }}</p>
          <el-button
            v-hasPermi="permissions.upload"
            :disabled="!state.canEdit"
            @click="edit.retryUpload()"
            >重试上传</el-button
          >
        </div>
        <p v-if="state.zip" role="status" class="zip-adopted">
          当前采用的流程 zip：{{ state.zip.name }}（{{ state.zip.path }}）
        </p>
        <p v-else-if="state.zipStatus === 'empty'" class="zip-empty">
          尚未采用流程 zip，请上传或明确恢复旧 zip。
        </p>
        <div class="zip-actions">
          <el-button
            v-if="state.zip || state.zipStatus === 'uploading' || state.zipStatus === 'error'"
            v-hasPermi="permissions.upload"
            :disabled="!state.canEdit"
            @click="edit.removeZip()"
            >移除当前选择</el-button
          >
          <el-button
            v-if="state.canRestoreZip"
            v-hasPermi="permissions.upload"
            @click="edit.restoreZip()"
            >恢复旧 zip</el-button
          >
        </div>
        <p class="zip-hint">
          上传成功仅表示流程 zip 已存储。提交保存后模板仍为未发布，另行发布成功后才可发起审批。
        </p>
      </div>

      <div class="approver-section">
        <h3>节点审批人配置</h3>
        <p class="approver-hint">
          此处规则将覆盖流程 zip 中的 assignee：未配置规则的节点沿用 BPMN 写死的 assignee。
        </p>
        <template v-if="!state.form.id">
          <p class="approver-hint">新建模板先提交保存，再从模板列表打开编辑后配置审批人。</p>
        </template>
        <template v-else>
          <p v-if="state.approverStatus === 'loading'" role="status">正在读取审批人配置…</p>
          <div v-else-if="state.approverStatus === 'error'" role="alert" class="zip-error">
            <p>{{ state.approverError }}</p>
            <el-button :disabled="state.capturing" @click="edit.retryApprovers()"
              >重试读取</el-button
            >
          </div>
          <template v-else>
            <p v-if="state.zipStatus !== 'ready'" class="approver-hint">
              上传流程 zip 后可配置各节点审批人。
            </p>
            <p v-else-if="state.zipUnparsable" role="alert" class="approver-missing">
              流程 zip 解析不出 BPMN 节点，保存后模板不可发布。
            </p>
            <p v-else-if="state.staleApproverKeys.length" role="alert" class="approver-missing">
              已保存的审批人规则包含新流程 zip 里不存在的节点（{{
                state.staleApproverKeys.join('、')
              }}），保存审批人配置后将清除。
            </p>
            <p v-if="state.approverZipUnsaved" role="alert" class="approver-missing">
              当前流程 zip 尚未随模板提交保存，请先提交保存模板后再保存审批人配置。
            </p>
            <div
              v-for="row in state.approvers"
              v-show="state.zipStatus === 'ready'"
              :key="row.key"
              class="approver-row"
            >
              <span class="approver-node">{{ row.name }}</span>
              <el-select
                :model-value="row.sourceType"
                :disabled="!state.canEditApprovers"
                placeholder="请选择审批人来源"
                aria-label="审批人来源"
                @update:model-value="edit.updateApprover(row.key, { sourceType: $event })"
              >
                <el-option
                  v-for="option in approverSourceOptions"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                  :disabled="option.value === 'BPMN_ASSIGNEE' && !row.assignee"
                />
              </el-select>
              <span v-if="row.sourceType === 'BPMN_ASSIGNEE'" class="approver-target">
                写死审批人：{{ row.assignee || '（无）' }}
              </span>
              <el-select
                v-else-if="row.sourceType === 'ROLE'"
                :model-value="row.targetId"
                :disabled="!state.canEditApprovers"
                placeholder="请选择角色"
                aria-label="角色目标"
                @update:model-value="edit.updateApprover(row.key, { targetId: $event })"
              >
                <el-option
                  v-for="option in state.approverRoles"
                  :key="option.id"
                  :label="option.name || String(option.id)"
                  :value="option.id"
                />
              </el-select>
              <el-select
                v-else-if="row.sourceType === 'POST'"
                :model-value="row.targetId"
                :disabled="!state.canEditApprovers"
                placeholder="请选择岗位"
                aria-label="岗位目标"
                @update:model-value="edit.updateApprover(row.key, { targetId: $event })"
              >
                <el-option
                  v-for="option in state.approverPosts"
                  :key="option.id"
                  :label="option.name || String(option.id)"
                  :value="option.id"
                />
              </el-select>
              <span v-else-if="row.sourceType === 'DEPT_LEADER'" class="approver-target">
                按发起人所在部门的负责人解析
              </span>
              <span v-else class="approver-missing">缺少审批人来源，不可发布</span>
            </div>
            <p v-if="state.approverOptionsError" role="alert" class="zip-error">
              {{ state.approverOptionsError }}
            </p>
            <el-button
              v-hasPermi="permissions.edit"
              :disabled="!state.canSaveApprovers"
              @click="edit.saveApprovers()"
              >保存审批人配置</el-button
            >
            <p v-if="state.approverSaving" role="status">正在保存审批人配置…</p>
            <p v-if="state.approverSaveError" role="alert" class="zip-error">
              审批人配置保存失败：{{ state.approverSaveError }}
            </p>
          </template>
        </template>
      </div>
    </DataCard>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  APPROVER_SOURCE_OPTIONS,
  createTemplateEditor,
  formRules,
  type TemplateEditorOpening,
} from '@/config/template-editor'
import {
  BUSINESS_TYPE_OPTIONS,
  PROCESS_TEMPLATE_PERMISSIONS,
  TEMPLATE_ICONS,
  TEMPLATE_PURPOSE_OPTIONS,
} from '@/config/process-template'
import { templateSetPath } from '@/router/paths'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import { vInert } from '@/utils/inert'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const designer = ref()
const edit = shallowRef<TemplateEditorOpening>()
const state = computed(() => edit.value!.state)
const inspectionDesign = computed(() => edit.value?.state.inspectionDesign)
const wizardSteps = ['基本设置', '表单设置', '流程设置']
const permissions = PROCESS_TEMPLATE_PERMISSIONS
const iconList = TEMPLATE_ICONS
const templateRules = formRules()
const approverSourceOptions = APPROVER_SOURCE_OPTIONS
const recognition = userStore.recognition
if (!recognition) throw new Error('认出 module 尚未接入')
const editor = createTemplateEditor({
  openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
  entryId: () => recognition.capture().entryId,
  designer: async () => {
    await nextTick()
    if (!designer.value) throw new Error('表单设计器暂不可用，请重试或返回')
    return designer.value
  },
  confirm: async (message, kind) => {
    const copy = {
      leave: { title: '离开审批模板编辑', confirm: '确认离开', cancel: '继续编辑' },
      'end-editing': {
        title: '结束本次编辑',
        confirm: '结束本次编辑',
        cancel: '保留本次编辑',
      },
      'discard-approvers': {
        title: '提交保存审批模板',
        confirm: '仍要提交保存',
        cancel: '继续编辑',
      },
    }[kind]
    try {
      await ElMessageBox.confirm(message, copy.title, {
        type: 'warning',
        confirmButtonText: copy.confirm,
        cancelButtonText: copy.cancel,
      })
      return true
    } catch {
      return false
    }
  },
  dismissConfirm: () => {
    ElMessageBox.close()
  },
  notify: (message, level) => {
    ElMessage({ message, type: level })
  },
  navigate: (path) => {
    void router.push(path)
  },
  replace: (path) => {
    void router.replace(path)
  },
  openList: (path) => {
    window.open(router.resolve(path).href, '_blank', 'noopener,noreferrer')
  },
})
function open() {
  const raw = route.query.id
  const id = typeof raw === 'string' ? raw.trim() : ''
  edit.value = editor.open(id === '' ? undefined : id)
}
function selectZip(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) void edit.value?.selectZip(file)
}
function environmentChanged() {
  void edit.value?.environmentChanged()
}
onBeforeRouteLeave(() => edit.value?.requestLeave() ?? true)
onBeforeRouteUpdate(async (to, from) => {
  if (to.query.id === from.query.id) return true
  return (await edit.value?.requestLeave()) ?? true
})
watch(
  () => route.query.id,
  () => {
    if (route.path === templateSetPath()) open()
  },
)
watch(() => userStore.token, environmentChanged)
onMounted(() => {
  open()
  // 另一标签完成登录会让 entryId 变化，focus 是唯一不依赖 token watch 的察觉点。
  window.addEventListener('focus', environmentChanged)
})
onBeforeUnmount(() => {
  edit.value?.dispose()
  ElMessageBox.close()
  window.removeEventListener('focus', environmentChanged)
})
</script>

<style lang="scss" scoped>
.tools {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.basic-form {
  max-width: 560px;
}

.field-hint {
  margin: 4px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.saving-status {
  margin: 0;
  color: var(--ls-warning);
  font-size: 13px;
}

.result-panel {
  padding: 16px;
  border: 1px solid var(--ls-warning);
  border-radius: var(--ls-radius-lg, 12px);
  background: var(--ls-surface-subtle);
}

.result-panel h2 {
  font-size: 18px;
  margin-top: 0;
  color: var(--ls-text-primary);
}

.result-panel__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}

.designer-mobile-hint {
  display: none;
  margin-bottom: 12px;
  padding: 10px 14px;
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-warning-tint);
  color: var(--ls-warning);
  font-size: 13px;
}

.zip-upload-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.zip-label {
  display: block;
  font-weight: 500;
  color: var(--ls-text-primary);
}

.zip-hint,
.zip-empty,
.approver-hint {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.zip-status,
.zip-adopted {
  margin: 0;
  color: var(--ls-primary);
  font-size: 13px;
}

.zip-error {
  color: var(--ls-danger);
  font-size: 13px;
}

.zip-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.approver-section {
  margin-top: 24px;
  padding-top: 20px;
  border-top: 1px solid var(--ls-border);
}

.approver-section h3 {
  font-size: 15px;
  font-weight: 600;
  margin: 0 0 8px;
  color: var(--ls-text-primary);
}

.approver-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 12px 0;
  padding: 10px 12px;
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border);
}

.approver-node {
  min-width: 140px;
  font-weight: 500;
  color: var(--ls-text-primary);
}

.approver-target {
  color: var(--ls-text-secondary);
  font-size: 13px;
}

.approver-missing {
  color: var(--ls-warning);
  font-size: 13px;
}

.template-icon {
  width: 30px;
  height: 30px;
  vertical-align: middle;
  margin-right: 8px;
  border-radius: 6px;
}

@media (max-width: 900px) {
  .designer-mobile-hint {
    display: block;
  }
}
</style>
