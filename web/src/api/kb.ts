import request, { requestBinary } from '@/request/request'
import type { KbRestoreDraft } from '@/config/kb-version'
import type { AttachmentRecord, AttachmentUploadGrant } from '@/types/domain'
import { uploadAttachment } from '@/utils/attachments'
import {
  KB_DOC_ATTACHMENT_BUSINESS_TYPE,
  type KbDeptRef,
  type KbDocAttachmentRecord,
  type KbDocDetail,
  type KbDocSavePayload,
  type KbDocTreeNode,
  type KbDocUpdatePayload,
  type KbDocVersionComparePayload,
  type KbDocVersionDetail,
  type KbDocVersionDiff,
  type KbDocVersionRecord,
  type KbFolderSavePayload,
  type KbFolderUpdatePayload,
  type KbImageUploadResult,
  type KbMemberPayload,
  type KbMemberRecord,
  type KbNodeMovePayload,
  type KbSpaceRecord,
  type KbSpaceSavePayload,
  type KbSpaceUpdatePayload,
  type KbUserRef,
} from '@/config/kb'

const SPACE_ADMIN_BASE = '/admin/kb/spaces'
const WORK_BASE = '/admin/kb/work'

export function listBackofficeSpaces(): Promise<KbSpaceRecord[]> {
  return request<KbSpaceRecord[]>({ url: SPACE_ADMIN_BASE, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listBackofficeSpaceUsers(): Promise<KbUserRef[]> {
  return request<KbUserRef[]>({ url: `${SPACE_ADMIN_BASE}/users`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function saveSpace(data: KbSpaceSavePayload): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({ url: `${SPACE_ADMIN_BASE}/save`, method: 'post', data }).then(
    (res) => res.data,
  )
}

export function updateSpace(data: KbSpaceUpdatePayload): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({ url: `${SPACE_ADMIN_BASE}/update`, method: 'put', data }).then(
    (res) => res.data,
  )
}

export function changeSpaceStatus(id: number, status: number): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({
    url: `${SPACE_ADMIN_BASE}/${encodeURIComponent(String(id))}/status/${encodeURIComponent(String(status))}`,
    method: 'post',
  }).then((res) => res.data)
}

export function removeSpace(id: number): Promise<void> {
  return request({
    url: `${SPACE_ADMIN_BASE}/remove/${encodeURIComponent(String(id))}`,
    method: 'delete',
  }).then(() => undefined)
}

export function listWorkSpaces(): Promise<KbSpaceRecord[]> {
  return request<KbSpaceRecord[]>({ url: `${WORK_BASE}/spaces`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listWorkUsers(): Promise<KbUserRef[]> {
  return request<KbUserRef[]>({ url: `${WORK_BASE}/users`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listWorkDepts(): Promise<KbDeptRef[]> {
  return request<KbDeptRef[]>({ url: `${WORK_BASE}/depts`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listSpaceMembers(spaceId: number): Promise<KbMemberRecord[]> {
  return request<KbMemberRecord[]>({
    url: `${WORK_BASE}/spaces/${encodeURIComponent(String(spaceId))}/members`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function upsertSpaceMember(spaceId: number, data: KbMemberPayload): Promise<KbMemberRecord> {
  return request<KbMemberRecord>({
    url: `${WORK_BASE}/spaces/${encodeURIComponent(String(spaceId))}/members`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeSpaceMember(spaceId: number, memberId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/spaces/${encodeURIComponent(String(spaceId))}/members/${encodeURIComponent(String(memberId))}`,
    method: 'delete',
  }).then(() => undefined)
}

export function listDocMembers(docId: number): Promise<KbMemberRecord[]> {
  return request<KbMemberRecord[]>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/members`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function upsertDocMember(docId: number, data: KbMemberPayload): Promise<KbMemberRecord> {
  return request<KbMemberRecord>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/members`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeDocMember(docId: number, memberId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/members/${encodeURIComponent(String(memberId))}`,
    method: 'delete',
  }).then(() => undefined)
}

export function getSpaceTree(spaceId: number): Promise<KbDocTreeNode[]> {
  return request<KbDocTreeNode[]>({
    url: `${WORK_BASE}/spaces/${encodeURIComponent(String(spaceId))}/tree`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function searchSpaceNodes(spaceId: number, keyword: string): Promise<KbDocTreeNode[]> {
  return request<KbDocTreeNode[]>({
    url: `${WORK_BASE}/spaces/${encodeURIComponent(String(spaceId))}/search`,
    method: 'get',
    params: { keyword },
  }).then((res) => res.data ?? [])
}

export function createFolder(data: KbFolderSavePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({ url: `${WORK_BASE}/folders`, method: 'post', data }).then(
    (res) => res.data,
  )
}

export function updateFolder(data: KbFolderUpdatePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({ url: `${WORK_BASE}/folders`, method: 'put', data }).then(
    (res) => res.data,
  )
}

export function moveNode(nodeId: number, data: KbNodeMovePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({
    url: `${WORK_BASE}/nodes/${encodeURIComponent(String(nodeId))}/move`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeFolder(folderId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/folders/${encodeURIComponent(String(folderId))}`,
    method: 'delete',
  }).then(() => undefined)
}

export function getDocDetail(docId: number): Promise<KbDocDetail> {
  return request<KbDocDetail>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}`,
    method: 'get',
  }).then((res) => res.data)
}

export function createDoc(data: KbDocSavePayload): Promise<KbDocDetail> {
  return request<KbDocDetail>({ url: `${WORK_BASE}/docs`, method: 'post', data }).then(
    (res) => res.data,
  )
}

export function updateDoc(data: KbDocUpdatePayload): Promise<KbDocDetail> {
  return request<KbDocDetail>({ url: `${WORK_BASE}/docs`, method: 'put', data }).then(
    (res) => res.data,
  )
}

export function publishDoc(docId: number): Promise<KbDocDetail> {
  return request<KbDocDetail>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/publish`,
    method: 'post',
  }).then((res) => res.data)
}

export function withdrawDoc(docId: number): Promise<KbDocDetail> {
  return request<KbDocDetail>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/withdraw`,
    method: 'post',
  }).then((res) => res.data)
}

export function removeDoc(docId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}`,
    method: 'delete',
  }).then(() => undefined)
}

/** 文档版本列表（#648，ADR 0110，D7）：最新在前，不含正文。 */
export function listDocVersions(docId: number): Promise<KbDocVersionRecord[]> {
  return request<KbDocVersionRecord[]>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/versions`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function getRestoreDraft(id: number) {
  return request<KbRestoreDraft | null>({
    url: `${WORK_BASE}/docs/${id}/restore-draft`,
    method: 'get',
  }).then((res) => res.data)
}

export function restoreVersion(id: number, version: number, baseRevision: number) {
  return request<KbRestoreDraft>({
    url: `${WORK_BASE}/docs/${id}/versions/${version}/restore`,
    method: 'post',
    params: { baseRevision },
  }).then((res) => res.data)
}

export async function cancelRestore(id: number, draftId: string) {
  await request({
    url: `${WORK_BASE}/docs/${id}/restore-draft/cancel`,
    method: 'post',
    params: { draftId },
  })
}

export async function publishRestore(id: number, draftId: string, baseRevision: number) {
  await request({
    url: `${WORK_BASE}/docs/${id}/restore-draft/publish`,
    method: 'post',
    params: { draftId, baseRevision },
  })
}

/** 文档版本详情（#649，ADR 0110）：标题 / 已消毒正文 / 图片 id / 版本自有附件行；需可读且有效角色 ≥ EDIT。 */
export function getDocVersion(docId: number, versionNo: number): Promise<KbDocVersionDetail> {
  return request<KbDocVersionDetail>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/versions/${encodeURIComponent(String(versionNo))}`,
    method: 'get',
  }).then((res) => res.data)
}

/** 任意两版对比（#649，ADR 0110）：标题差异 + 正文块级 ops + 图片 / 附件差异；需可读且有效角色 ≥ EDIT。 */
export function diffDocVersions(
  docId: number,
  fromVersionNo: number,
  toVersionNo: number,
): Promise<KbDocVersionDiff> {
  return request<KbDocVersionDiff>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/versions/diff`,
    method: 'get',
    params: { from: fromVersionNo, to: toVersionNo },
  }).then((res) => res.data)
}

/** 版本快照自有附件行的业务键（ADR 0110「版本持有自己的行」）：business_id 是 kb_doc_version.id。 */
export const KB_DOC_VERSION_ATTACHMENT_BUSINESS_TYPE = 'kb.doc.version'

/**
 * 历史附件下载凭证（#649）：业务键 kb.doc.version + 版本行 id。服务端每次按当前权限重新鉴权
 * （撤权 / 归档 / 删除后 205），客户端不缓存、不复用当前文档附件的凭证。
 */
export function getVersionAttachmentDownloadUrl(
  versionRowId: number,
  attachmentId: number,
): Promise<string> {
  return request<{ downloadUrl: string }>({
    url: `/admin/attachments/businesses/${encodeURIComponent(KB_DOC_VERSION_ATTACHMENT_BUSINESS_TYPE)}/${encodeURIComponent(String(versionRowId))}/${encodeURIComponent(String(attachmentId))}/download-url`,
    method: 'post',
  }).then((res) => res.data.downloadUrl)
}

/** 「本地未保存草稿 vs 当前内容」差异（#648，ADR 0110，D7）：保存冲突后调用，不写任何数据。 */
export function diffDocAgainstCurrent(
  docId: number,
  data: KbDocVersionComparePayload,
): Promise<KbDocVersionDiff> {
  return request<KbDocVersionDiff>({
    url: `${WORK_BASE}/docs/${encodeURIComponent(String(docId))}/versions/diff-against-current`,
    method: 'post',
    data,
  }).then((res) => res.data)
}

export function uploadKbImage(
  file: File,
  options: { spaceId?: number; docId?: number } = {},
): Promise<KbImageUploadResult> {
  const form = new FormData()
  form.append('file', file)
  if (options.spaceId != null) form.append('spaceId', String(options.spaceId))
  if (options.docId != null) form.append('docId', String(options.docId))
  return request<KbImageUploadResult>({
    url: '/admin/kb/images',
    method: 'post',
    data: form,
  }).then((res) => res.data)
}

export function fetchKbImageBlob(id: number): Promise<Blob> {
  return requestBinary(
    {
      url: `/admin/kb/images/${encodeURIComponent(String(id))}`,
      method: 'get',
      responseType: 'blob',
    },
    { notifyNormalErrors: false },
  )
}

export function uploadDocAttachment(docId: number, file: File): Promise<KbDocAttachmentRecord> {
  return uploadAttachment(file, {
    businessType: KB_DOC_ATTACHMENT_BUSINESS_TYPE,
    businessId: docId,
    createUpload: (data) =>
      request<AttachmentUploadGrant>({
        url: '/admin/attachments/uploads',
        method: 'post',
        data: {
          businessType: KB_DOC_ATTACHMENT_BUSINESS_TYPE,
          businessId: docId,
          fileName: data.fileName,
          contentType: data.contentType,
          sizeBytes: data.sizeBytes,
        },
      }),
    completeUpload: (attachmentId) =>
      request<AttachmentRecord>({
        url: `/admin/attachments/${encodeURIComponent(String(attachmentId))}/complete`,
        method: 'post',
      }),
    put: (url, init) => fetch(url, init),
  }).then((record) => ({
    id: Number(record.id),
    fileName: record.fileName,
    contentType: record.contentType ?? '',
    sizeBytes: record.sizeBytes,
  }))
}

export function getDocAttachmentDownloadUrl(docId: number, attachmentId: number): Promise<string> {
  return request<{ downloadUrl: string }>({
    url: `/admin/attachments/businesses/${encodeURIComponent(KB_DOC_ATTACHMENT_BUSINESS_TYPE)}/${encodeURIComponent(String(docId))}/${encodeURIComponent(String(attachmentId))}/download-url`,
    method: 'post',
  }).then((res) => res.data.downloadUrl)
}

export function removeDocAttachment(docId: number, attachmentId: number): Promise<void> {
  return request({
    url: `/admin/attachments/businesses/${encodeURIComponent(KB_DOC_ATTACHMENT_BUSINESS_TYPE)}/${encodeURIComponent(String(docId))}/${encodeURIComponent(String(attachmentId))}`,
    method: 'delete',
  }).then(() => undefined)
}
