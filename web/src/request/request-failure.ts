import axios from 'axios'
import { translate as t } from '@/i18n'
import { RecognitionFailure, type Recognition, type RequestContext } from '@/recognition'
import type { ApiResponse } from '@/types/domain'

/** Transport-only scope fields stamped onto axios configs; produce them through request-scope, never from domain code. */
export interface TransportScopeFields {
  _recognition?: RequestContext
  _isRelevant?: () => boolean
  _notifyNormalErrors?: boolean
  _authRefreshRetried?: boolean
  /** 二级认证重放标记（#415）：openSafe 之后已重放过一次，再遇 210 直接抛出不循环。 */
  _safeAuthRetried?: boolean
}

export type AuthFailureReason =
  | 'INVALID_TOKEN'
  | 'TOKEN_TIMEOUT'
  | 'BE_REPLACED'
  | 'KICK_OUT'
  | 'ACCOUNT_DISABLED'
  | 'ACCOUNT_BANNED'
  | 'SAFE_AUTH_REQUIRED'

export interface RequestFailureDetail {
  source: 'business' | 'http' | 'timeout' | 'network' | 'unexpected'
  operation: 'request' | 'refresh'
  businessCode?: number
  httpStatus?: number
  originalBusinessCode?: number
  reason?: AuthFailureReason | string
  safeService?: string
}

export class RequestFailure extends RecognitionFailure {
  constructor(
    kind: ConstructorParameters<typeof RecognitionFailure>[0],
    message: string,
    readonly detail: RequestFailureDetail,
  ) {
    super(kind, message)
    this.name = 'RequestFailure'
  }
}

export class BusinessRequestFailure extends RequestFailure {
  constructor(
    kind: ConstructorParameters<typeof RecognitionFailure>[0],
    message: string,
    readonly businessCode?: number,
    detail: RequestFailureDetail = {
      source: businessCode === undefined ? 'unexpected' : 'business',
      operation: 'request',
      businessCode,
    },
  ) {
    super(kind, message, detail)
  }
}

/** 页面/按钮点拒绝（ADR 0052）：即使作用域关闭普通错误提示，也要把服务端文案提示一次。 */
export class PermissionRequestFailure extends BusinessRequestFailure {
  constructor(message = t('request.forbidden')) {
    super('forbidden', message, 205)
  }
}

/** 二级认证拒绝（#354）：不清除登录态，由业务层或引导弹窗完成 openSafe 后重试。 */
export class SafeAuthRequestFailure extends BusinessRequestFailure {
  constructor(
    message = t('request.safeAuthRequired'),
    readonly safeService = 'default',
    operation: 'request' | 'refresh' = 'request',
  ) {
    super('retryable', message, 210, {
      source: 'business',
      operation,
      businessCode: 210,
      reason: 'SAFE_AUTH_REQUIRED',
      safeService,
    })
    this.name = 'SafeAuthRequestFailure'
  }
}

function asRecord(value: unknown): Record<string, unknown> | undefined {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : undefined
}

const AUTH_208_REASONS = new Set<AuthFailureReason>([
  'BE_REPLACED',
  'KICK_OUT',
  'TOKEN_TIMEOUT',
  'INVALID_TOKEN',
])

const AUTH_209_REASONS = new Set<AuthFailureReason>(['ACCOUNT_BANNED', 'ACCOUNT_DISABLED'])

const AUTH_208_MESSAGE_HINTS: ReadonlyArray<[string, AuthFailureReason]> = [
  ['顶下线', 'BE_REPLACED'],
  ['强制下线', 'KICK_OUT'],
  ['踢下线', 'KICK_OUT'],
]

function resolveAuthReason(response: Partial<ApiResponse<unknown>>): AuthFailureReason | undefined {
  const data = asRecord(response.data)
  const rawReason =
    typeof data?.reason === 'string' ? (data.reason.trim() as AuthFailureReason) : ''
  if (response.code === 208) {
    if (rawReason && AUTH_208_REASONS.has(rawReason)) return rawReason
    const msg = response.message || ''
    return AUTH_208_MESSAGE_HINTS.find(([hint]) => msg.includes(hint))?.[1] ?? 'INVALID_TOKEN'
  }
  if (response.code === 209) {
    if (rawReason && AUTH_209_REASONS.has(rawReason)) return rawReason
    return (response.message || '').includes('封禁') ? 'ACCOUNT_BANNED' : 'ACCOUNT_DISABLED'
  }
  if (response.code === 210) {
    return 'SAFE_AUTH_REQUIRED'
  }
  return undefined
}

/** 顶号与强退会话的 refresh token 已被服务端同步销毁，客户端不应再发 /refresh。 */
export function isNonRenewableAuthFailure(
  response: Partial<ApiResponse<unknown>> | undefined,
): boolean {
  if (!response || response.code !== 208) return false
  const reason = resolveAuthReason(response)
  return reason === 'BE_REPLACED' || reason === 'KICK_OUT'
}

/** 页面把未知失败投影成一行文案：只认非空字符串 message，其余由调用方兜底。 */
export function failureMessage(failure: unknown): string {
  if (!failure || typeof failure !== 'object' || !('message' in failure)) return ''
  const message = (failure as { message?: unknown }).message
  return typeof message === 'string' ? message : ''
}

export function businessFailure(
  response: Partial<ApiResponse<unknown>>,
  operation: 'request' | 'refresh' = 'request',
): RequestFailure {
  if (response.code === 205) {
    return new PermissionRequestFailure(response.message || t('request.forbidden'))
  }
  if (response.code === 210) {
    const data = asRecord(response.data)
    const service =
      typeof data?.service === 'string' && data.service.trim() ? data.service.trim() : 'default'
    return new SafeAuthRequestFailure(
      response.message || t('request.safeAuthRequired'),
      service,
      operation,
    )
  }
  const reason = resolveAuthReason(response)
  const kind =
    response.code === 208
      ? 'invalid'
      : response.code === 209
        ? 'disabled'
        : response.code === 403
          ? 'forbidden'
          : 'retryable'
  const fallbackMessage =
    reason === 'BE_REPLACED'
      ? t('request.sessionReplaced')
      : reason === 'KICK_OUT'
        ? t('request.sessionKickedOut')
        : reason === 'ACCOUNT_BANNED'
          ? t('request.accountBanned')
          : reason === 'ACCOUNT_DISABLED'
            ? t('request.accountDisabled')
            : t('request.failed')
  return new BusinessRequestFailure(
    kind,
    response.message || fallbackMessage,
    [201, 208, 209, 403].includes(response.code || 0) ? response.code : undefined,
    {
      source: typeof response.code === 'number' ? 'business' : 'unexpected',
      operation,
      businessCode: response.code,
      ...(reason ? { reason } : {}),
    },
  )
}

function transportMessage(error: unknown, status: number | undefined): string {
  if (axios.isAxiosError(error)) {
    if (['ECONNABORTED', 'ETIMEDOUT'].includes(error.code || '')) return t('request.timeout')
    // 已有中文业务/测试文案原样保留；原始英文 Axios 文案一律换成统一的本地化文案。
    const raw = typeof error.message === 'string' ? error.message.trim() : ''
    if (/[\u4e00-\u9fff]/.test(raw)) return raw
    if (status !== undefined) {
      return status >= 500 ? t('request.serverError') : t('request.failed')
    }
    return t('request.network')
  }
  return error instanceof Error && error.message ? error.message : t('request.failed')
}

export function transportFailure(
  error: unknown,
  operation: 'request' | 'refresh' = 'request',
): RecognitionFailure {
  if (error instanceof RecognitionFailure) return error
  const status = axios.isAxiosError(error) ? error.response?.status : undefined
  const timeout =
    axios.isAxiosError(error) && ['ECONNABORTED', 'ETIMEDOUT'].includes(error.code || '')
  return new RequestFailure(
    'retryable',
    transportMessage(error, status),
    {
      source: status
        ? 'http'
        : timeout
          ? 'timeout'
          : axios.isAxiosError(error)
            ? 'network'
            : 'unexpected',
      operation,
      httpStatus: status,
    },
  )
}

/**
 * 4xx 错误响应若带着业务信封，按业务失败而不是传输损失处理（#145）；refresh 的
 * 401+208/209 加入契约后（#155），两个入口共用这一个判定。
 */
export function businessEnvelope(error: unknown): ApiResponse<unknown> | undefined {
  if (!axios.isAxiosError(error) || !error.response) return undefined
  const { status, data } = error.response
  return status >= 400 &&
    status < 500 &&
    data &&
    typeof (data as ApiResponse<unknown>).code === 'number'
    ? (data as ApiResponse<unknown>)
    : undefined
}

/** 请求失败上报 recognition 的统一接线：按次相关性与错误策略从请求配置读取。 */
export function rejectRequest(
  recognition: Pick<Recognition, 'reject'>,
  config: Pick<TransportScopeFields, '_isRelevant' | '_notifyNormalErrors'>,
  context: RequestContext,
  error: unknown,
): RecognitionFailure {
  const silent = context.silent || config._isRelevant?.() === false
  const notifyNormal =
    config._notifyNormalErrors !== false || error instanceof PermissionRequestFailure
  return recognition.reject({ ...context, silent }, error, notifyNormal)
}

/** #155：refresh 失败以「原业务请求被明确拒绝」的形状上报，统一带上原始业务码。 */
export function refreshRefusal(error: RequestFailure, code = 208): RequestFailure {
  return new RequestFailure(error.kind, error.message, {
    ...error.detail,
    originalBusinessCode: code,
  })
}
