<template>
  <div class="rich-quill notice-quill" :class="{ 'is-readonly': readonly }">
    <div ref="host" class="rich-quill-host notice-quill-host"></div>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import Quill from 'quill'
import 'quill/dist/quill.snow.css'

import { fetchNoticeImage } from '@/notice/api'
import {
  NOTICE_IMAGE_PATH,
  createRichImageHydrator,
  parseRichImageId,
} from '@/richtext/rich-images'
import { richQuillFormats, richQuillToolbar } from '@/richtext/quill'

/**
 * Quill 2 的公共包装（ADR 0055 / ADR 0081）。Quill 自己拥有 DOM，本组件不注入模板 HTML，
 * 正文渲染仍只经 `SafeRichText.vue`。工具栏能力由 `@/richtext/quill` 一处拥有。
 *
 * 图片按钮不弹 Quill 自带的 base64 对话框：把点击交给页面，由页面上传到服务端
 * 后调用 `insertImage(serverUrl)` 在光标处插入同源地址。
 *
 * 编辑器里的图片用与 `SafeRichText` 同一条认证取回路径预置成 `blob:`（原生 `<img>`
 * 带不上 `token` 头）；服务端地址留在 `originAttribute`（默认 `data-notice-src`），
 * 序列化时回写，所以保存载荷永远只有同源 URL，不会出现 `blob:`。
 */

defineOptions({ name: 'QuillEditor' })

const props = withDefaults(
  defineProps<{
    modelValue?: string
    readonly?: boolean
    showImage?: boolean
    placeholder?: string
    /** 允许的同源图片路径正则（第 1 捕获组为图片 id）；默认匹配公告图片路径。 */
    imagePathPattern?: RegExp
    /** 序列化回写时拼接的同源路径前缀（如 `/admin/notices/images/` 或 `/admin/kb/images/`）。 */
    imageUrlPrefix?: string
    /** 水合时保留服务端地址的属性名。 */
    originAttribute?: string
    /** 认证取回：页面传入对应域的图片入口，避免在编辑器里重复一套传输。 */
    loadImage?: (id: number) => Promise<Blob>
    createObjectUrl?: (blob: Blob) => string
    revokeObjectUrl?: (url: string) => void
  }>(),
  {
    modelValue: '',
    readonly: false,
    showImage: true,
    placeholder: '',
    imagePathPattern: () => NOTICE_IMAGE_PATH,
    imageUrlPrefix: '/admin/notices/images/',
    originAttribute: 'data-notice-src',
    loadImage: undefined,
    createObjectUrl: undefined,
    revokeObjectUrl: undefined,
  },
)

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void
  (event: 'image'): void
}>()

interface ToolbarModule {
  addHandler(name: string, handler: () => void): void
}

const host = ref<HTMLElement>()
let quill: Quill | null = null
let applyingExternalValue = false

const hydrator = createRichImageHydrator({
  loadImage: (id) => (props.loadImage || fetchNoticeImage)(id),
  createObjectUrl: (blob) => (props.createObjectUrl || URL.createObjectURL)(blob),
  revokeObjectUrl: (url) => (props.revokeObjectUrl || URL.revokeObjectURL)(url),
  imagePathPattern: props.imagePathPattern,
  originAttribute: props.originAttribute,
})

/**
 * 序列化必须用克隆：编辑器 DOM 里的 `src` 是 `blob:`，服务端只接受同源路径。
 * 克隆上从 `originAttribute` 回写 `src` 并去掉标记，原 DOM 保持 blob 预览。
 *
 * 回写前必须过 `parseRichImageId` 白名单：正文经 `dangerouslyPasteHTML` 进入 DOM，
 * 服务端内容里若有伪造的 `originAttribute`，不过白名单就会把任意地址写进 `src`
 * 并随保存载荷提交（CodeQL `js/xss-through-dom`）。不是同源图片路径的一律丢弃。
 */
function currentHtml(): string {
  if (!quill) return ''
  const clone = quill.root.cloneNode(true) as HTMLElement
  for (const image of clone.querySelectorAll(`img[${props.originAttribute}]`)) {
    const id = parseRichImageId(image.getAttribute(props.originAttribute), props.imagePathPattern)
    image.removeAttribute(props.originAttribute)
    // 用 id 重建地址而不是写回原字符串：白名单通过后仍由常量模板拼出 URL，
    // 数据流在 `id` 处断掉，静态分析不必信任自定义谓词（CodeQL js/xss-through-dom）。
    if (id != null) image.setAttribute('src', `${props.imageUrlPrefix}${id}`)
  }
  return clone.innerHTML
}

function hydrateImages() {
  if (!quill) return
  hydrator.hydrate(quill.root)
}

function applyValue(value: string) {
  if (!quill || value === currentHtml()) return
  // 旧内容的对象地址随 DOM 一起丢弃，先撤销再重新水合。
  hydrator.revokeAll()
  applyingExternalValue = true
  try {
    quill.clipboard.dangerouslyPasteHTML(value)
  } finally {
    applyingExternalValue = false
  }
  hydrateImages()
}

onMounted(() => {
  if (!host.value) return
  quill = new Quill(host.value, {
    theme: 'snow',
    readOnly: props.readonly,
    placeholder: props.placeholder,
    modules: { toolbar: richQuillToolbar({ image: props.showImage }) },
    formats: richQuillFormats({ image: props.showImage }),
  })
  applyValue(props.modelValue)
  quill.on('text-change', () => {
    if (applyingExternalValue || !quill) return
    emit('update:modelValue', currentHtml())
    // 粘贴/拖入的图片同样走认证取回；hydrate 幂等，已水合的元素不会重复取。
    hydrateImages()
  })
  const toolbar = quill.getModule('toolbar') as ToolbarModule | undefined
  toolbar?.addHandler('image', () => emit('image'))
  quill.enable(!props.readonly)
})

watch(
  () => props.modelValue,
  (value) => applyValue(value || ''),
)

watch(
  () => props.readonly,
  (value) => quill?.enable(!value),
)

onBeforeUnmount(() => {
  hydrator.dispose()
  quill = null
})

/** 在光标处插入服务端返回的同源图片地址；正文里只保存 URL，不保存 blob。 */
function insertImage(url: string) {
  if (!quill || props.readonly || !url) return
  const range = quill.getSelection(true)
  const index = range ? range.index : quill.getLength()
  quill.insertEmbed(index, 'image', url, 'user')
  quill.setSelection(index + 1, 0, 'silent')
  hydrateImages()
}

defineExpose({ insertImage })
</script>

<style lang="scss" scoped>
.rich-quill {
  width: 100%;
  background: var(--ls-surface);
}

.rich-quill-host {
  min-height: 320px;

  :deep(.ql-toolbar) {
    border-color: var(--ls-border);
    border-radius: var(--ls-radius-sm) var(--ls-radius-sm) 0 0;
    background: var(--ls-surface-subtle);
  }

  :deep(.ql-container) {
    min-height: 280px;
    border-color: var(--ls-border);
    border-radius: 0 0 var(--ls-radius-sm) var(--ls-radius-sm);
    font-family: var(--ls-font-sans);
    font-size: 15px;
    color: var(--ls-text-primary);
    background: var(--ls-surface);
  }

  :deep(.ql-editor) {
    min-height: 280px;
  }

  :deep(.ql-editor.ql-blank::before) {
    color: var(--ls-text-subtle);
  }

  :deep(.ql-stroke) {
    stroke: var(--ls-text-secondary);
  }

  :deep(.ql-fill) {
    fill: var(--ls-text-secondary);
  }

  :deep(.ql-picker-label) {
    color: var(--ls-text-secondary);
  }
}

.is-readonly :deep(.ql-toolbar) {
  display: none;
}

.is-readonly :deep(.ql-container) {
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface-subtle);
}

@media (max-width: 768px) {
  .rich-quill-host :deep(.ql-toolbar) {
    white-space: normal;
  }
}
</style>
