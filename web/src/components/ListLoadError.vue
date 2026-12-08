<script setup lang="ts">
import { translate as t } from '@/i18n'
import type { ListReadStatus } from '@/list/list-read'

const { status, error = '' } = defineProps<{
  status: ListReadStatus
  error?: string
}>()

defineEmits<{
  (event: 'retry'): void
}>()
</script>

<template>
  <el-alert
    v-if="status === 'failed'"
    class="list-load-error"
    type="error"
    :closable="false"
    :title="error || t('common.loadFailed')"
  >
    <el-button link @click="$emit('retry')">{{ t('common.retry') }}</el-button>
  </el-alert>
</template>

<style lang="scss" scoped>
.list-load-error {
  margin-bottom: 12px;
  border-radius: var(--ls-radius-md);
}
</style>
