/**
 * 分页列表响应识别（#527）：后台列表既有路径式 `/admin/.../<page>/<size>`，
 * 也有查询串式 `?page=1&size=10` / `?current=1&pageSize=10` 等写法。
 * 翻页等待必须同时识别两者，且能取出页码以区分「旧页重放」与「下一页响应」。
 */
export interface PagedRequestInfo {
  kind: 'path' | 'query'
  page: number
  size: number | null
}

const PATH_PAGE_PATTERN = /\/admin\/[^?]*\/(\d+)\/(\d+)$/
const PAGE_QUERY_KEYS = new Set(['page', 'current', 'pagenum', 'pageno', 'pageindex', 'pn'])
const SIZE_QUERY_KEYS = new Set([
  'size',
  'limit',
  'pagesize',
  'page-size',
  'perpage',
  'per_page',
  'pagelimit',
])

function parsePositiveInteger(value: string | null): number | null {
  if (!value || !/^\d+$/.test(value)) return null
  const parsed = Number(value)
  return parsed > 0 ? parsed : null
}

export function pagedRequestInfo(rawUrl: string): PagedRequestInfo | null {
  let url: URL
  try {
    url = new URL(rawUrl, 'http://localhost')
  } catch {
    return null
  }
  if (!url.pathname.includes('/admin/')) return null
  const pathMatch = PATH_PAGE_PATTERN.exec(url.pathname)
  if (pathMatch) {
    return {
      kind: 'path',
      page: Number(pathMatch[1]),
      size: Number(pathMatch[2]),
    }
  }
  let pageValue: string | null = null
  let sizeValue: string | null = null
  for (const [key, value] of url.searchParams) {
    const normalized = key.toLowerCase()
    if (pageValue === null && PAGE_QUERY_KEYS.has(normalized)) pageValue = value
    if (sizeValue === null && SIZE_QUERY_KEYS.has(normalized)) sizeValue = value
  }
  const page = parsePositiveInteger(pageValue)
  if (page === null) return null
  return { kind: 'query', page, size: parsePositiveInteger(sizeValue) }
}

export function isNextPageRequest(
  currentUrl: string,
  previousPage: number | null,
): PagedRequestInfo | null {
  const info = pagedRequestInfo(currentUrl)
  if (!info) return null
  if (previousPage !== null && info.page === previousPage) return null
  return info
}
