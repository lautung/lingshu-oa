<script setup lang="ts">
import { KB_DOC_MAX_ATTACHMENTS, formatFileSize, type KbDocAttachmentRecord } from '@/config/kb'

/**
 * 知识库文档的文末附件区（#394）。
 *
 * <p>编辑态与只读态的附件区原先各自复制了一份 38 行模板，改一处漏一处；
 * 这里收成一个组件，两个视图只传 `canEdit` 与上传/下载/移除的事件。
 *
 * <p>#398：改用 `<script setup>` + 响应式 `defineProps` 解构（`CODING_STANDARDS.md` 的共享
 * 组件约定，由 ESLint 的 `vue/block-order` 与 `vue/define-props-destructuring` 守卫）。
 */
const {
  attachments = [],
  canEdit = false,
  uploading = false,
  max = KB_DOC_MAX_ATTACHMENTS,
} = defineProps<{
  attachments?: KbDocAttachmentRecord[]
  canEdit?: boolean
  uploading?: boolean
  max?: number
}>()

const emit = defineEmits<{
  upload: []
  download: [attachment: KbDocAttachmentRecord]
  remove: [attachment: KbDocAttachmentRecord]
}>()
</script>

<template>
  <div class="kb-attachments-section">
    <div class="kb-attachments-header">
      <span class="kb-attachments-title"> 文末附件（{{ attachments.length }} / {{ max }}） </span>
      <el-button
        v-if="canEdit"
        size="small"
        :loading="uploading"
        :disabled="attachments.length >= max"
        @click="emit('upload')"
      >
        上传附件
      </el-button>
    </div>
    <div v-if="attachments.length === 0" class="kb-attachments-empty">暂无附件</div>
    <ul v-else class="kb-attachment-list">
      <li v-for="att in attachments" :key="att.id" class="kb-attachment-item">
        <span class="kb-attachment-name">{{ att.fileName }}</span>
        <span class="kb-attachment-size">{{ formatFileSize(att.sizeBytes) }}</span>
        <div class="kb-attachment-ops">
          <el-button
            link
            type="primary"
            :aria-label="`下载附件 ${att.fileName}`"
            @click="emit('download', att)"
          >
            下载
          </el-button>
          <el-button
            v-if="canEdit"
            link
            type="danger"
            :aria-label="`移除附件 ${att.fileName}`"
            @click="emit('remove', att)"
          >
            移除
          </el-button>
        </div>
      </li>
    </ul>
  </div>
</template>

<style lang="scss" scoped>
.kb-attachments-section {
  margin-top: 12px;
}

.kb-attachments-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.kb-attachments-title {
  font-size: 13px;
  color: var(--ls-text-muted);
}

.kb-attachments-empty {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.kb-attachment-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.kb-attachment-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.kb-attachment-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-attachment-size {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.kb-attachment-ops {
  display: flex;
  gap: 4px;
  flex-shrink: 0;
}
</style>
