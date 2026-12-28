<script setup lang="ts">
import { computed, watch } from 'vue'

import { useDict } from '@/dict/use-dict'
import type { AuditTagType } from '@/types/domain'

/**
 * 字典标签（#251，ADR 0062）：按 `dictType` 取选项，命中渲染 `el-tag`。
 *
 * 值未命中（类型没种、数据停用/删除）时回退到原值文本，不做静默空白；
 * 空值显示 `emptyText`（默认「—」）。颜色仍是页面的视觉选择：`tagType` 只管样式，
 * 标签文字永远来自字典。
 */
const {
  dictType,
  value = null,
  tagType = 'info',
  size = 'small',
  emptyText = '—',
} = defineProps<{
  dictType: string
  value?: string | number | null
  tagType?: AuditTagType
  size?: 'large' | 'default' | 'small'
  emptyText?: string
}>()

const { dicts, loading, loaded, load } = useDict(dictType)

/** 单次挂载内自动重试一次：字典批量读可能只是瞬时网络抖动，成功后再失败重新计数。 */
let retriesLeft = 1
watch(loading, (isLoading) => {
  if (isLoading || loaded.value || dicts[dictType]) return
  if (retriesLeft <= 0) return
  retriesLeft -= 1
  void load()
})
watch(
  () => dicts[dictType],
  (options) => {
    if (options) retriesLeft = 1
  },
)

const option = computed(() =>
  (dicts[dictType] || []).find((item) => String(item.dictValue) === String(value)),
)

const fallback = computed(() => {
  if (value == null || value === '') return emptyText
  return String(value)
})
</script>

<template>
  <el-tag v-if="option" :type="tagType" :size="size" class="dict-tag">
    {{ option.dictLabel }}
  </el-tag>
  <span v-else class="dict-tag-fallback">{{ fallback }}</span>
</template>

<style lang="scss" scoped>
.dict-tag-fallback {
  color: var(--ls-text-secondary);
}
</style>
