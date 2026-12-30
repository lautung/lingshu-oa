import { classifySubmissionFailure } from '@/request/submission-outcome'
import { INVALID_DOWNLOAD_URL_MESSAGE, isSafeDownloadUrl } from '@/utils/safe-url'
import type { RequestScope } from '@/request/request-scope'
import type {
  ApiRequestConfig,
  AttachmentRecord,
  ProcessAttachmentList,
  ProcessDetailPayload,
  AttachmentUploadGrant,
} from '@/types/domain'
import type { ActionTarget, DetailAdapter } from './approval-detail'
import { uploadAttachment } from '@/utils/attachments'

interface HttpDetailOptions {
  openScope: () => RequestScope
  entryId(): string
  storage: Pick<Storage, 'getItem' | 'setItem'>
  navigate(path: string): void
  openDownload(url: string, fileName: string): void
}

export function createHttpDetailAdapter(options: HttpDetailOptions): DetailAdapter {
  function scoped(isCurrent: () => boolean): DetailAdapter {
    const scope = options.openScope()
    const request = <TData = unknown>(config: ApiRequestConfig) =>
      scope.request<TData>(config, isCurrent)
    return {
      forOpening: scoped,
      entryId: () => options.entryId(),
      read: async (processId) =>
        (
          await request<ProcessDetailPayload>({
            method: 'get',
            url: `/admin/process/show/${encodeURIComponent(String(processId))}`,
          })
        ).data,
      async submit(decision) {
        try {
          await request({ method: 'post', url: '/admin/process/approve', data: decision })
          return { kind: 'success' }
        } catch (error: unknown) {
          return {
            kind:
              classifySubmissionFailure(error, 'process-approval') === 'refused'
                ? 'rejected'
                : 'uncertain',
            message: error instanceof Error ? error.message : '无法确认处理结果',
          }
        }
      },
      // 撤回/催办（#287，ADR 0068）：失败一律 classifySubmissionFailure 二分，
      // refused 是服务端命名拒绝（确定未提交），uncertain 才进待确认。
      async withdraw(processId) {
        try {
          await request({
            method: 'post',
            url: `/admin/process/withdraw/${encodeURIComponent(String(processId))}`,
          })
          return { kind: 'success' }
        } catch (error: unknown) {
          return {
            kind:
              classifySubmissionFailure(error, 'process-approval') === 'refused'
                ? 'rejected'
                : 'uncertain',
            message: error instanceof Error ? error.message : '无法确认撤回结果',
          }
        }
      },
      async urge(processId) {
        try {
          await request({
            method: 'post',
            url: `/admin/process/urge/${encodeURIComponent(String(processId))}`,
          })
          return { kind: 'success' }
        } catch (error: unknown) {
          return {
            kind:
              classifySubmissionFailure(error, 'process-approval') === 'refused'
                ? 'rejected'
                : 'uncertain',
            message: error instanceof Error ? error.message : '无法确认催办结果',
          }
        }
      },
      // 转办/加签（#288，ADR 0068）：失败一律 classifySubmissionFailure 二分，
      // refused 是服务端命名拒绝（目标合法性等写前校验，确定未提交），uncertain 才进待确认。
      async actionTargets(processId) {
        return (
          await request<ActionTarget[]>({
            method: 'get',
            url: `/admin/process/actionTargets/${encodeURIComponent(String(processId))}`,
          })
        ).data
      },
      async transfer(processId, taskId, targetUserId) {
        try {
          await request({
            method: 'post',
            url: `/admin/process/transfer/${encodeURIComponent(String(processId))}`,
            data: { taskId, targetUserId },
          })
          return { kind: 'success' }
        } catch (error: unknown) {
          return {
            kind:
              classifySubmissionFailure(error, 'process-approval') === 'refused'
                ? 'rejected'
                : 'uncertain',
            message: error instanceof Error ? error.message : '无法确认转办结果',
          }
        }
      },
      async addSign(processId, taskId, signType, assigneeIds) {
        try {
          await request({
            method: 'post',
            url: `/admin/process/addSign/${encodeURIComponent(String(processId))}`,
            data: { taskId, signType, assigneeIds },
          })
          return { kind: 'success' }
        } catch (error: unknown) {
          return {
            kind:
              classifySubmissionFailure(error, 'process-approval') === 'refused'
                ? 'rejected'
                : 'uncertain',
            message: error instanceof Error ? error.message : '无法确认加签结果',
          }
        }
      },
      listAttachments: async (processId) =>
        (
          await request<ProcessAttachmentList>({
            method: 'get',
            url: `/admin/attachments/processes/${encodeURIComponent(String(processId))}`,
          })
        ).data,
      upload: (processId, file) =>
        uploadAttachment(file, {
          draftId: '',
          processId,
          createUpload: (data) =>
            request<AttachmentUploadGrant>({
              method: 'post',
              url: '/admin/attachments/uploads',
              data,
            }),
          put: (url, init) => fetch(url, init),
          completeUpload: (attachmentId) =>
            request<AttachmentRecord>({
              method: 'post',
              url: `/admin/attachments/${encodeURIComponent(String(attachmentId))}/complete`,
            }),
        }),
      async download(processId, attachment) {
        const response = await request<{ downloadUrl: string }>({
          method: 'post',
          url: `/admin/attachments/processes/${encodeURIComponent(String(processId))}/${encodeURIComponent(String(attachment.id))}/download-url`,
        })
        const downloadUrl = response.data?.downloadUrl
        if (!isSafeDownloadUrl(downloadUrl)) throw new Error(INVALID_DOWNLOAD_URL_MESSAGE)
        if (isCurrent()) options.openDownload(downloadUrl, attachment.fileName)
      },
      loadRecords: (key) => {
        const saved = options.storage.getItem(key)
        if (saved === null) return []
        try {
          return JSON.parse(saved)
        } catch {
          // 本地恢复记录 JSON 损坏时回退空记录，不让解析异常把详情页卡在故障态。
          return []
        }
      },
      saveRecords: (key, records) => options.storage.setItem(key, JSON.stringify(records)),
      navigate: options.navigate,
    }
  }
  return scoped(() => false)
}
