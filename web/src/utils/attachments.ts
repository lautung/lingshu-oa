import type { ApiResponse, AttachmentRecord, AttachmentUploadGrant, EntityId } from '@/types/domain'

/** 直传 PUT 的超时上限（毫秒）：避免慢网/断连时上传状态长期卡在忙。 */
export const ATTACHMENT_PUT_TIMEOUT_MS = 60_000

/** 直传 PUT 失败/超时/中止的可见错误；调用方据此提示，避免与请求层重复报错。 */
export class AttachmentUploadError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'AttachmentUploadError'
  }
}

export interface AttachmentUploadOptions {
  /** 发起页草稿 id；业务附件（#383）走 businessType/businessId，不传 draftId。 */
  draftId?: string
  processId?: EntityId
  /** 业务键（ADR 0072）：与 draftId/processId 互斥，权限由业务域端口回答。 */
  businessType?: string
  businessId?: EntityId
  createUpload: (data: {
    draftId?: string
    processId?: EntityId
    businessType?: string
    businessId?: EntityId
    fileName: string
    contentType: string
    sizeBytes: number
  }) => Promise<ApiResponse<AttachmentUploadGrant>>
  put: (url: string, options: RequestInit) => Promise<Response>
  completeUpload: (attachmentId: EntityId) => Promise<ApiResponse<AttachmentRecord>>
  assertCurrent?: () => void
  /** 仅测试/特殊场景覆盖直传 PUT 超时上限。 */
  timeoutMs?: number
}

export async function uploadAttachment(
  file: File,
  options: AttachmentUploadOptions,
): Promise<AttachmentRecord> {
  const contentType = file.type || 'application/octet-stream'
  options.assertCurrent?.()
  const grantResponse = await options.createUpload({
    draftId: options.draftId,
    processId: options.processId,
    businessType: options.businessType,
    businessId: options.businessId,
    fileName: file.name,
    contentType,
    sizeBytes: file.size,
  })
  const grant = grantResponse.data
  options.assertCurrent?.()
  await putWithTimeout(
    options.put,
    grant.uploadUrl,
    {
      method: 'PUT',
      headers: grant.headers,
      body: file,
    },
    options.timeoutMs ?? ATTACHMENT_PUT_TIMEOUT_MS,
  )
  options.assertCurrent?.()
  const completed = await options.completeUpload(grant.attachmentId)
  options.assertCurrent?.()
  return completed.data
}

async function putWithTimeout(
  put: (url: string, options: RequestInit) => Promise<Response>,
  url: string,
  init: RequestInit,
  timeoutMs: number,
): Promise<Response> {
  const controller = new AbortController()
  let timedOut = false
  let timer: ReturnType<typeof setTimeout> | undefined
  const timeout = new Promise<never>((_resolve, reject) => {
    timer = setTimeout(() => {
      timedOut = true
      controller.abort()
      reject(new AttachmentUploadError('附件上传超时，请重试'))
    }, timeoutMs)
  })
  try {
    const response = await Promise.race([
      Promise.resolve().then(() =>
        put(url, {
          ...init,
          signal: controller.signal,
        }),
      ),
      timeout,
    ])
    if (timedOut) throw new AttachmentUploadError('附件上传超时，请重试')
    if (!response.ok) throw new AttachmentUploadError('附件上传失败，请重试')
    return response
  } catch (error) {
    if (timedOut) throw new AttachmentUploadError('附件上传超时，请重试')
    if (error instanceof AttachmentUploadError) throw error
    if (error instanceof Error && error.name === 'AbortError') {
      throw new AttachmentUploadError('附件上传已中止，请重试')
    }
    throw new AttachmentUploadError('附件上传失败，请重试')
  } finally {
    if (timer !== undefined) clearTimeout(timer)
  }
}
