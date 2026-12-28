import { hasControlChar, isHttpProtocol } from './url-path'

/**
 * 下载链接与头像路径的安全校验（#523）：
 * - 相对路径按当前源解析，必须仍落在同源 http(s)；
 * - 可见 scheme 只接受 http/https，拒绝 javascript:/data:/blob: 等；
 * - 拒绝协议相对地址 `//host` 与控制字符，避免通过 URL 注入跳出当前源。
 *
 * 两种调用口的同源策略有意不同（#519）：
 * - 头像路径是服务端同源二进制端点，只允许同源（isSafeSameOriginUrl）；
 * - 下载链接可能是 S3/MinIO 等对象存储签发的**跨源**预签名直链，必须允许跨源
 *   http(s)（isSafeDownloadUrl），不要收紧成同源，否则真实下载会全部被拦。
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

export interface SafeUrlOptions {
  /** 允许跨源 http/https（预签名下载直链需要）；默认 true。 */
  allowExternal?: boolean
}

export function isSafeUrl(url: unknown, options: SafeUrlOptions = {}): boolean {
  if (typeof url !== 'string') return false
  const raw = url.trim()
  if (!raw || hasControlChar(raw)) return false
  if (raw.startsWith('//') || raw.startsWith('/\\') || raw.startsWith('\\')) return false
  const origin = baseOrigin()
  if (SCHEME.test(raw)) {
    let parsed: URL
    try {
      parsed = new URL(raw)
    } catch {
      return false
    }
    if (!isHttpProtocol(parsed.protocol)) return false
    return options.allowExternal === false ? parsed.origin === origin : true
  }
  try {
    const parsed = new URL(raw, origin)
    return isHttpProtocol(parsed.protocol) && parsed.origin === origin
  } catch {
    return false
  }
}

/** 头像等只应指向本站端点：只允许同源（相对路径或同源绝对地址；拒绝跨源头像）。 */
export function isSafeSameOriginUrl(url: unknown): boolean {
  return isSafeUrl(url, { allowExternal: false })
}

/**
 * 服务端签发的预签名下载链接允许跨源（S3/MinIO 与站点不同源），但 scheme 必须是 http/https；
 * 这是与头像同源策略的有意差异（#519）。
 */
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
