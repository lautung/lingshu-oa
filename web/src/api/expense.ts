import request from '@/request/request'
import {
  invoiceAttachmentCompleteRequest,
  invoiceAttachmentListRequest,
  invoiceAttachmentRemoveRequest,
  invoiceAttachmentUploadRequest,
  myClaimDownloadRequest,
  myClaimGetRequest,
  myClaimRemoveRequest,
  myClaimSaveRequest,
  myClaimSubmitRequest,
  myClaimUpdateRequest,
} from '@/config/expense'
import { uploadAttachment } from '@/utils/attachments'
import type {
  ApiResponse,
  AttachmentRecord,
  AttachmentUploadGrant,
  EntityId,
  ExpenseAttachmentRecord,
  ExpenseClaimForm,
  ExpenseClaimRecord,
} from '@/types/domain'

/** 我的报销单写与详情读（#384，ADR 0072）：列表读由页面把 config 的请求交给列表工厂。 */
export function getMyClaim(id: EntityId): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimGetRequest(id))
}

export function saveMyClaim(form: ExpenseClaimForm): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimSaveRequest(form))
}

export function updateMyClaim(form: ExpenseClaimForm): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimUpdateRequest(form))
}

export function removeMyClaim(id: EntityId): Promise<ApiResponse<null>> {
  return request<null>(myClaimRemoveRequest(id))
}

export function submitMyClaim(
  id: EntityId,
  idempotencyKey: string,
): Promise<ApiResponse<ExpenseClaimRecord>> {
  return request<ExpenseClaimRecord>(myClaimSubmitRequest(id, idempotencyKey))
}

/** 发票行上已确认的附件。 */
export function listInvoiceAttachments(
  invoiceId: EntityId,
): Promise<ApiResponse<ExpenseAttachmentRecord[]>> {
  return request<ExpenseAttachmentRecord[]>(invoiceAttachmentListRequest(invoiceId))
}

export function removeInvoiceAttachment(
  invoiceId: EntityId,
  attachmentId: EntityId,
): Promise<ApiResponse<null>> {
  return request<null>(invoiceAttachmentRemoveRequest(invoiceId, attachmentId))
}

/** 发票附件下载凭证（预签名）。 */
export function downloadInvoiceAttachment(
  invoiceId: EntityId,
  attachmentId: EntityId,
): Promise<ApiResponse<{ downloadUrl: string }>> {
  return request<{ downloadUrl: string }>(myClaimDownloadRequest(invoiceId, attachmentId))
}

/**
 * 发票附件直传（ADR 0072）：登记业务键 → 预签名 PUT → 确认转永久对象。
 * 业务附件确认后直接 ATTACHED，权限由 {@code expense.invoice} 端口回答（本人 + 可编辑态）。
 */
export function uploadInvoiceAttachment(
  invoiceId: EntityId,
  file: File,
): Promise<ExpenseAttachmentRecord> {
  return uploadAttachment(file, {
    businessType: 'expense.invoice',
    businessId: invoiceId,
    createUpload: (data) =>
      request<AttachmentUploadGrant>(
        invoiceAttachmentUploadRequest({
          invoiceId,
          fileName: data.fileName,
          contentType: data.contentType,
          sizeBytes: data.sizeBytes,
        }),
      ),
    completeUpload: (attachmentId) =>
      request<AttachmentRecord>(invoiceAttachmentCompleteRequest(attachmentId)),
    put: (url, options) => fetch(url, options),
  }).then((record) => ({
    id: record.id,
    fileName: record.fileName,
    contentType: record.contentType ?? '',
    sizeBytes: record.sizeBytes,
  }))
}
