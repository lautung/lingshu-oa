<template>
  <!--
    全仓唯一 v-html 渲染面（ADR 0028/0055/0081）：正文在服务端按同源白名单消毒一次，
    库里的就是干净 HTML，客户端不再二次消毒。模板在此集中，ESLint 只对本文件
    关闭 `vue/no-v-html`；`scripts/check-v-html.mjs` 守卫没有第二处。
  -->
  <div ref="root" class="rich-text-content" :class="contentClass" v-html="html"></div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, onUpdated, ref, watch } from 'vue'

import { fetchNoticeImage } from '@/notice/api'
import { createRichImageHydrator } from '@/richtext/rich-images'

defineOptions({ name: 'SafeRichText' })

const props = withDefaults(
  defineProps<{
    /** 已消毒正文，原样注入（唯一渲染面）。 */
    html?: string
    /** 附加内容容器类名（默认保留 `notice-content` 兼容既有公告样式与选择器）。 */
    contentClass?: string
    /** 允许的同源图片路径正则（第 1 捕获组为图片 id）；默认匹配公告图片路径。 */
    imagePathPattern?: RegExp
    /** 可注入的图片取回（预览、知识库与单测复用）；默认走公告认证取回。 */
    loadImage?: (id: number) => Promise<Blob>
    createObjectUrl?: (blob: Blob) => string
    revokeObjectUrl?: (url: string) => void
  }>(),
  {
    html: '',
    contentClass: 'notice-content',
    imagePathPattern: undefined,
    loadImage: undefined,
    createObjectUrl: undefined,
    revokeObjectUrl: undefined,
  },
)

const root = ref<HTMLElement>()
const hydrator = createRichImageHydrator({
  loadImage: (id) => (props.loadImage || fetchNoticeImage)(id),
  createObjectUrl: (blob) => (props.createObjectUrl || URL.createObjectURL)(blob),
  revokeObjectUrl: (url) => (props.revokeObjectUrl || URL.revokeObjectURL)(url),
  imagePathPattern: props.imagePathPattern,
})

function hydrate() {
  hydrator.hydrate(root.value)
}

onMounted(hydrate)
onUpdated(hydrate)
watch(
  () => props.html,
  () => hydrator.revokeAll(),
)
onBeforeUnmount(() => hydrator.dispose())
</script>

<style lang="scss" scoped>
.rich-text-content {
  color: var(--ls-text-primary);
  font-size: 15px;
  line-height: 1.75;
  overflow-wrap: anywhere;

  :deep(h1),
  :deep(h2),
  :deep(h3),
  :deep(h4) {
    margin: 18px 0 8px;
    color: var(--ls-text-primary);
    line-height: 1.35;
  }

  :deep(p) {
    margin: 0 0 12px;
  }

  :deep(ul),
  :deep(ol) {
    margin: 0 0 12px;
    padding-left: 22px;
  }

  :deep(blockquote) {
    margin: 0 0 12px;
    padding: 10px 14px;
    color: var(--ls-text-secondary);
    background: var(--ls-surface-subtle);
    border-left: 3px solid var(--ls-primary);
    border-radius: 0 var(--ls-radius-sm) var(--ls-radius-sm) 0;
  }

  :deep(pre) {
    margin: 0 0 12px;
    padding: 14px;
    background: var(--ls-surface-subtle);
    border: 1px solid var(--ls-border-subtle);
    border-radius: var(--ls-radius-sm);
    overflow-x: auto;
  }

  :deep(code) {
    font-family: var(--ls-font-mono);
    font-size: 13px;
  }

  :deep(a) {
    color: var(--ls-primary);
    text-decoration: none;
  }

  :deep(a:hover) {
    text-decoration: underline;
  }

  :deep(img) {
    max-width: 100%;
    height: auto;
    border-radius: var(--ls-radius-sm);
  }
}
</style>
