/**
 * URL 路径与协议判定共享 helper（#519）：
 * 统一路由比较与安全校验对「尾斜杠 / 大小写 / 控制字符 / http(s) 协议」的口径，
 * 避免 navigation、permission、safe-url 各自维护一份略有出入的实现。
 */

/** 控制字符（C0 与 DEL）会破坏 URL/响应头语义，任何安全判定都先拒绝。 */
export function hasControlChar(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code < 0x20 || code === 0x7f) return true
  }
  return false
}

/** 可见 scheme 只允许 http/https（预签名下载直链与站内路径同口径）。 */
export function isHttpProtocol(protocol: string): boolean {
  return protocol === 'http:' || protocol === 'https:'
}

/**
 * 路由路径规范化：丢弃 query/hash，补前导斜杠，去掉尾部斜杠并返回路径本体。
 * 空输入归一为根路径 `/`；大小写不在这里折叠（展示路径保留原始大小写）。
 */
export function normalizeRoutePath(path: string | undefined): string {
  const pathname = (path || '').split(/[?#]/)[0]
  const withLeadingSlash = pathname.startsWith('/') ? pathname : `/${pathname}`
  return withLeadingSlash.replace(/\/+$/, '') || '/'
}

/** 路由比较键：路径大小写不敏感，返回的路径仍保留声明/菜单里的原始大小写。 */
export function normalizeRoutePathKey(path: string | undefined): string {
  return normalizeRoutePath(path).toLowerCase()
}

const INTERNAL_ORIGIN = 'https://internal.invalid'

/**
 * 登录回跳等「站内路径」安全判定：必须以单个 `/` 开头，拒绝协议相对地址、
 * 反斜杠与控制字符，并确认按固定基准源解析后仍落在同一源（防开放重定向）。
 */
export function isSafeInternalPath(target: string): boolean {
  if (!target || !target.startsWith('/') || target.startsWith('//')) return false
  if (target.includes('\\')) return false
  if (hasControlChar(target)) return false
  try {
    const parsed = new URL(target, INTERNAL_ORIGIN)
    return isHttpProtocol(parsed.protocol) && parsed.origin === INTERNAL_ORIGIN
  } catch {
    return false
  }
}
