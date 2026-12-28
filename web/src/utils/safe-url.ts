/**
 * 下载链接与头像路径的安全校验（#523）：
 * - 相对路径按当前源解析，必须仍落在同源 http(s)；
 * - 可见 scheme 只接受 http/https（预签名下载直链），拒绝 javascript:/data:/blob: 等；
 * - 拒绝协议相对地址 `//host` 与控制字符，避免通过 URL 注入跳出当前源。
 */
export const INVALID_DOWNLOAD_URL_MESSAGE = '下载地址无效'

const SCHEME = /^[a-zA-Z][a-zA-Z0-9+.-]*:/

function baseOrigin(): string {
  if (
    typeof window !== 'undefined' &&
    window.location?.origin &&
    window.location.origin !== 'null'
  ) {
    return window.location.origin
  }
  return 'http://localhost'
}

function isHttpUrl(value: URL): boolean {
  return value.protocol === 'http:' || value.protocol === 'https:'
}

export interface SafeUrlOptions {
  /** 允许跨源 http/https（预签名下载直链需要）；默认 true。 */
  allowExternal?: boolean
}

function hasControlChars(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code < 0x20 || code === 0x7f) return true
  }
  return false
}

export function isSafeUrl(url: unknown, options: SafeUrlOptions = {}): boolean {
  if (typeof url !== 'string') return false
  const raw = url.trim()
  if (!raw || hasControlChars(raw)) return false
  if (raw.startsWith('//') || raw.startsWith('/\\') || raw.startsWith('\\')) return false
  const origin = baseOrigin()
  if (SCHEME.test(raw)) {
    let parsed: URL
    try {
      parsed = new URL(raw)
    } catch {
      return false
    }
    if (!isHttpUrl(parsed)) return false
    return options.allowExternal === false ? parsed.origin === origin : true
  }
  try {
    const parsed = new URL(raw, origin)
    return isHttpUrl(parsed) && parsed.origin === origin
  } catch {
    return false
  }
}

/** 头像等只应指向本站端点：只允许同源（相对路径或同源绝对地址）。 */
export function isSafeSameOriginUrl(url: unknown): boolean {
  return isSafeUrl(url, { allowExternal: false })
}

/** 服务端签发的预签名下载链接允许跨源，但 scheme 必须是 http/https。 */
export function isSafeDownloadUrl(url: unknown): boolean {
  return isSafeUrl(url, { allowExternal: true })
}

/** 校验下载地址后再执行打开动作；非法地址调用 onInvalid 提示且绝不打开。 */
export function openSafeDownloadUrl(
  url: string | undefined,
  open: (url: string) => void,
  onInvalid: () => void,
): boolean {
  if (!url) return false
  if (!isSafeDownloadUrl(url)) {
    onInvalid()
    return false
  }
  open(url)
  return true
}
