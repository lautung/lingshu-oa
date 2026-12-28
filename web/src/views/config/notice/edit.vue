<template>
  <div class="ls-page ls-page--narrow config-page notice-editor">
    <PageHeader :title="state.id === '' ? '新建公告' : '编辑公告'" show-back @back="back">
      <template #badge>
        <div class="notice-meta-row">
          <DictTag
            v-if="state.status !== null"
            :dict-type="DICT_TYPES.noticeStatus"
            :value="state.status"
            :tag-type="statusTagType"
          />
          <span v-if="state.readOnly" class="notice-readonly-hint">
            已撤回的公告只读，只能再次发布或删除。
          </span>
          <span v-else-if="state.dirty" class="notice-dirty-hint">有未保存修改</span>
        </div>
      </template>
      <template #actions>
        <div v-if="state.phase !== 'loading' && state.phase !== 'load-error'" class="action-row">
          <el-button
            v-if="state.canEdit && state.id === ''"
            v-hasPermi="permissions.add"
            type="primary"
            :loading="state.phase === 'saving'"
            @click="saveDraft"
          >
            保存草稿
          </el-button>
          <el-button
            v-else-if="state.canEdit"
            v-hasPermi="permissions.edit"
            type="primary"
            :loading="state.phase === 'saving'"
            @click="saveDraft"
          >
            {{ state.status === 1 ? '保存' : '保存草稿' }}
          </el-button>
          <el-button
            v-if="canPublishAction"
            v-hasPermi="permissions.publish"
            type="success"
            :loading="state.phase === 'saving'"
            @click="publish"
          >
            {{ state.status === 2 ? '再次发布' : '发布' }}
          </el-button>
          <el-button
            v-if="state.canWithdraw"
            v-hasPermi="permissions.publish"
            type="warning"
            :loading="state.phase === 'saving'"
            @click="withdraw"
          >
            撤回
          </el-button>
          <el-button
            v-if="state.id !== ''"
            v-hasPermi="permissions.remove"
            type="danger"
            plain
            :loading="state.phase === 'saving'"
            @click="remove"
          >
            删除
          </el-button>
        </div>
      </template>
    </PageHeader>

    <DataCard v-if="state.phase === 'loading'">
      <p role="status" class="notice-loading">正在读取公告…</p>
    </DataCard>

    <ListLoadError
      v-else-if="state.phase === 'load-error'"
      status="failed"
      :error="state.error"
      @retry="reload"
    />

    <template v-else>
      <el-alert
        v-if="state.error"
        class="notice-editor-error"
        type="error"
        :title="state.error"
        :closable="false"
      />

      <DataCard title="公告属性" class="notice-meta-card">
        <el-form label-position="top" class="notice-form">
          <div class="notice-meta-grid">
            <el-form-item label="标题">
              <el-input
                :model-value="state.form.title"
                :disabled="!state.canEdit"
                maxlength="100"
                show-word-limit
                placeholder="公告标题"
                @update:model-value="updateForm({ title: $event })"
              />
            </el-form-item>
            <el-form-item label="类型">
              <el-radio-group
                :model-value="state.form.type"
                :disabled="!state.canEdit"
                @update:model-value="updateForm({ type: Number($event) })"
              >
                <el-radio v-for="item in typeOptions" :key="item.value" :value="item.value">
                  {{ item.label }}
                </el-radio>
              </el-radio-group>
            </el-form-item>
          </div>
        </el-form>
      </DataCard>

      <DataCard no-padding>
        <div class="editor-tabs-wrap">
          <el-tabs v-model="tab" class="notice-editor-tabs">
            <el-tab-pane label="编辑" name="edit">
              <div class="editor-pane">
                <QuillEditor
                  ref="quillRef"
                  :model-value="state.form.content"
                  :readonly="!state.canEdit"
                  :show-image="canUploadImage"
                  :load-image="fetchNoticeImage"
                  placeholder="请输入公告正文"
                  @update:model-value="updateForm({ content: $event })"
                  @image="chooseImage"
                />
                <input
                  ref="fileInput"
                  class="notice-image-input"
                  type="file"
                  accept="image/jpeg,image/png,image/gif,image/webp"
                  hidden
                  @change="onFileChange"
                />
                <p v-if="uploading" role="status" class="notice-uploading">图片上传中…</p>
              </div>
            </el-tab-pane>
            <el-tab-pane label="预览" name="preview">
              <div class="preview-pane">
                <SafeRichText :html="state.form.content" />
              </div>
            </el-tab-pane>
          </el-tabs>
        </div>
      </DataCard>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

import DataCard from '@/components/DataCard.vue'
import DictTag from '@/components/DictTag.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import { DICT_TYPES } from '@/config/dict'
import { useDict } from '@/dict/use-dict'
import SafeRichText from '@/richtext/SafeRichText.vue'
import QuillEditor from '@/richtext/QuillEditor.vue'
import { createNoticeEditorPage } from '@/notice/admin-browser'
import { fetchNoticeImage, uploadNoticeImage } from '@/notice/api'
import { NOTICE_PERMISSIONS, noticeStatusTagType } from '@/notice/config'
import { hasPermission } from '@/permission'
import { failureMessage } from '@/request/request-failure'
import { PATHS } from '@/router/paths'

defineOptions({ name: 'SysNoticeEdit' })

/**
 * 公告编辑页（#220）：状态机与 dirty 在 `src/notice/admin.ts`，这里只做绑定。
 * 正文编辑用 Quill 2；预览走 `NoticeContent.vue` 的唯一正文渲染面并复用图片水合，
 * 保存载荷里只有服务端图片 URL，blob 地址不会写回正文。
 */

const route = useRoute()
const router = useRouter()
const editor = createNoticeEditorPage(router)
const state = editor.state
const permissions = NOTICE_PERMISSIONS
const dict = useDict(DICT_TYPES.noticeType, DICT_TYPES.noticeStatus)
const typeOptions = computed(() =>
  dict.optionsOf(DICT_TYPES.noticeType).map((option) => ({
    value: Number(option.dictValue),
    label: option.dictLabel,
  })),
)
const tab = ref('edit')
const uploading = ref(false)
const fileInput = ref<HTMLInputElement>()
const quillRef = ref<{ insertImage(url: string): void } | null>(null)

const canUploadImage = computed(
  () => hasPermission(permissions.add) || hasPermission(permissions.edit),
)
const canCreate = computed(() => state.id !== '' || hasPermission(permissions.add))
const canPublishAction = computed(
  () => state.canPublish && canCreate.value && hasPermission(permissions.publish),
)
const statusTagType = computed(() => noticeStatusTagType(state.status))

function routeId(): string | undefined {
  const value = route.params.id
  const raw = Array.isArray(value) ? value[0] : value
  return raw == null || raw === '' ? undefined : String(raw)
}

watch(
  () => route.params.id,
  () => {
    const id = routeId()
    // 新建成功后 replace 到编辑路径：状态机已经拿着同一个 id，不重新载入。
    if (id != null && String(state.id) === id) return
    void editor.open(id)
  },
  { immediate: true },
)

onBeforeRouteLeave(() => editor.requestLeave())
onBeforeRouteUpdate(async (to, from) => {
  if (to.params.id === from.params.id) return true
  return await editor.requestLeave()
})
onBeforeUnmount(() => editor.dispose())

function reload() {
  void editor.open(routeId())
}

function updateForm(change: { title?: string; type?: number; content?: string }) {
  editor.updateForm(change)
}

async function back() {
  if (await editor.requestLeave()) void router.push(PATHS.SYSTEM_NOTICE)
}

async function saveDraft() {
  await editor.saveDraft()
}

async function publish() {
  if (!hasPermission(permissions.publish)) return
  await editor.publish()
}

async function withdraw() {
  await editor.withdraw()
}

async function remove() {
  await editor.remove()
}

function chooseImage() {
  if (!canUploadImage.value) return
  fileInput.value?.click()
}

async function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !canUploadImage.value) return
  if (file.size > 5 * 1024 * 1024) {
    ElMessage({ message: '图片不能超过 5MB', type: 'error', duration: 3000 })
    return
  }
  uploading.value = true
  try {
    const response = await uploadNoticeImage(file)
    const url = response.data?.url
    if (!url) {
      ElMessage({ message: '图片上传结果不完整，请重试', type: 'error', duration: 3000 })
      return
    }
    quillRef.value?.insertImage(url)
  } catch (error) {
    // 上传请求已关闭全局提示：这里只提示一次，正文保持原样，不插入半截地址。
    ElMessage({
      message: failureMessage(error) || '图片上传失败，请重试',
      type: 'error',
      duration: 3000,
    })
  } finally {
    uploading.value = false
  }
}
</script>

<style lang="scss" scoped>
.notice-loading {
  margin: 8px 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.notice-meta-row {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.notice-readonly-hint {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.notice-dirty-hint {
  color: var(--ls-warning);
  font-size: 12px;
  font-weight: 500;
}

.action-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.notice-meta-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(0, 1fr);
  gap: 0 20px;
}

.notice-meta-grid :deep(.el-form-item) {
  margin-bottom: 0;
}

.editor-tabs-wrap {
  padding: 6px 16px 16px;
}

.editor-pane {
  padding-top: 4px;
}

.preview-pane {
  padding: 16px;
  min-height: 280px;
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border-subtle);
  border-radius: var(--ls-radius-sm);
}

.notice-uploading {
  margin: 8px 0 0;
  color: var(--ls-text-secondary);
  font-size: 13px;
}

@media (max-width: 720px) {
  .notice-meta-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }
}
</style>
