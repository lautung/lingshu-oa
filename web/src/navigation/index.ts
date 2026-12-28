import { configPermission } from '@/config/permission'
import { AUTH_WHITELIST, ROUTES, getDefaultPostLoginRoute } from './constants'
import type { BackofficeMenuEntry } from '@/types/domain'

type GuardDecision = { action: 'allow' } | { action: 'redirect'; to: string }

/**
 * 守卫比较用的路径规范化：只留路径本体（丢弃 query/hash），补前导斜杠、
 * 去尾斜杠并统一小写，使大小写变体与声明路由走同一套授予判定。
 */
export function normalizeAuthPath(path: string | undefined): string {
  const pathname = (path || '').split(/[?#]/)[0]
  const withLeadingSlash = pathname.startsWith('/') ? pathname : `/${pathname}`
  return (withLeadingSlash.replace(/\/+$/, '') || '/').toLowerCase()
}

function hasControlChar(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code < 0x20 || code === 0x7f) return true
  }
  return false
}

function isSafeInternalPath(target: string): boolean {
  if (!target.startsWith('/') || target.startsWith('//')) return false
  if (target.includes('\\')) return false
  if (hasControlChar(target)) return false
  try {
    return new URL(target, 'https://internal.invalid').origin === 'https://internal.invalid'
  } catch {
    return false
  }
}

export function buildLoginRedirectPath(intendedPath?: string): string {
  if (typeof intendedPath !== 'string' || !intendedPath) return getDefaultPostLoginRoute()
  return isSafeInternalPath(intendedPath) ? intendedPath : getDefaultPostLoginRoute()
}

export function resolveAuthGuard({
  path,
  fullPath,
  hasToken,
  menus = [],
}: {
  path: string
  fullPath?: string
  hasToken: boolean
  menus?: BackofficeMenuEntry[]
}): GuardDecision {
  const targetPath = fullPath || path
  const guardPath = normalizeAuthPath(path)

  if (hasToken) {
    const loginPath = normalizeAuthPath(ROUTES.LOGIN)
    const registerPath = normalizeAuthPath(ROUTES.REGISTER)
    if (guardPath === loginPath || guardPath === registerPath) {
      return { action: 'redirect', to: getDefaultPostLoginRoute() }
    }
    const permission = configPermission(menus)
    const entry = permission.entryOf(guardPath)
    // 后台页面授予守卫：config（系统管理/监控/工具）与 business（业务）同档，
    // 未授予回落工作台；work 组是登录即有的办事面，不套页面授予（蓝图 §2）。
    if (entry && entry.group !== 'work' && !permission.coversPage(guardPath)) {
      return { action: 'redirect', to: getDefaultPostLoginRoute() }
    }
    return { action: 'allow' }
  }

  if (AUTH_WHITELIST.some((whiteListedPath) => normalizeAuthPath(whiteListedPath) === guardPath)) {
    return { action: 'allow' }
  }

  return {
    action: 'redirect',
    to: `${ROUTES.LOGIN}?redirect=${encodeURIComponent(targetPath)}`,
  }
}
