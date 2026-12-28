/**
 * 富文本正文图片的认证取回（#219 / ADR 0055 / ADR 0081）：
 * 正文里的同源图片路径是浏览器原生请求，带不上 axios 的 `token` 头；这里用同一套请求客户端取 Blob，
 * 再把 `src` 换成 `blob:` 对象地址（CSP 的 `img-src` 已放行 `blob:`，ADR 0026）。
 *
 * 只认调用方指定的同源路径正则（默认 `/admin/notices/images/{id}`）——与服务端消毒的白名单一致。
 * 外部图、`data:`、SVG 都不碰，保持原 `src`。取回失败保留原 `src`，不弹提示。
 *
 * 复用面：`SafeRichText.vue`（只读渲染）与 `QuillEditor.vue`（编辑器内的 blob 预览）。
 */

export const NOTICE_IMAGE_PATH = /^\/admin\/notices\/images\/(\d+)$/
export const KB_IMAGE_PATH = /^\/admin\/kb\/images\/(\d+)$/

export interface RichImageHydrationOptions {
  loadImage: (id: number) => Promise<Blob>
  createObjectUrl: (blob: Blob) => string
  revokeObjectUrl: (url: string) => void
  /** 允许的同源图片路径正则（第 1 捕获组为图片 id）；默认匹配公告图片路径。 */
  imagePathPattern?: RegExp
  /** 水合后把服务端地址写到该属性（Quill 编辑器序列化用）；默认不写。 */
  originAttribute?: string
}

export interface RichImageHydrator {
  /** 扫描根节点内的同源图片；已水合的复用对象地址，同一 id 只取一次。 */
  hydrate(root: ParentNode | null | undefined): void
  /** 内容变化时撤销本批对象地址；下一次 hydrate 会重新取回。 */
  revokeAll(): void
  /** 卸载：撤销并把在途结果作废。 */
  dispose(): void
}

/** 正文图片地址 → 图片 id；不匹配同源图片路径正则时返回 null。 */
export function parseRichImageId(
  src: string | null | undefined,
  pattern: RegExp = NOTICE_IMAGE_PATH,
): number | null {
  if (!src) return null
  const match = pattern.exec(src)
  if (!match) return null
  const id = Number(match[1])
  return Number.isSafeInteger(id) && id > 0 ? id : null
}

export function createRichImageHydrator(options: RichImageHydrationOptions): RichImageHydrator {
  const pattern = options.imagePathPattern ?? NOTICE_IMAGE_PATH
  const urls = new Map<number, string>()
  const pending = new Set<number>()
  let generation = 0
  let disposed = false

  function originOf(element: Element): string | null {
    const attribute = options.originAttribute
    return attribute ? element.getAttribute(attribute) : null
  }

  /** 当前元素指向的同源图片：优先 `src`，其次（编辑器）保留的服务端地址。 */
  function sourceOf(element: Element): { id: number | null; origin: string | null } {
    const src = element.getAttribute('src')
    const fromSrc = parseRichImageId(src, pattern)
    if (fromSrc != null) return { id: fromSrc, origin: src }
    const origin = originOf(element)
    return { id: parseRichImageId(origin, pattern), origin }
  }

  function apply(root: ParentNode): void {
    for (const element of root.querySelectorAll('img')) {
      const { id, origin } = sourceOf(element)
      if (id == null) continue
      const url = urls.get(id)
      if (!url) continue
      if (options.originAttribute && origin && !originOf(element)) {
        element.setAttribute(options.originAttribute, origin)
      }
      if (element.getAttribute('src') !== url) element.setAttribute('src', url)
    }
  }

  function hydrate(root: ParentNode | null | undefined): void {
    if (disposed || !root) return
    const current = generation
    apply(root)
    for (const element of root.querySelectorAll('img')) {
      const { id } = sourceOf(element)
      if (id == null || urls.has(id) || pending.has(id)) continue
      pending.add(id)
      options
        .loadImage(id)
        .then((blob) => {
          if (disposed || current !== generation) return
          pending.delete(id)
          const url = options.createObjectUrl(blob)
          urls.set(id, url)
          apply(root)
        })
        .catch(() => {
          if (!disposed && current === generation) pending.delete(id)
        })
    }
  }

  function revokeAll(): void {
    generation += 1
    pending.clear()
    for (const url of urls.values()) options.revokeObjectUrl(url)
    urls.clear()
  }

  return {
    hydrate,
    revokeAll,
    dispose() {
      disposed = true
      revokeAll()
    },
  }
}
