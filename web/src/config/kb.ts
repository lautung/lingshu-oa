export type KbVisibility = 'ALL_READ' | 'ALL_EDIT' | 'RESTRICTED' | 'PRIVATE'
export type KbRole = 'READ' | 'EDIT' | 'ADMIN'
export type KbTargetType = 'USER' | 'DEPT'
export type KbNodeType = 'FOLDER' | 'DOC'

export interface KbSpaceRecord {
  id: number
  name: string
  description?: string | null
  visibility: KbVisibility
  ownerId: number
  ownerName?: string | null
  status: number
  sortNo: number
  myRole?: KbRole | null
  empty?: boolean
  createTime?: string
  updateTime?: string
}

export interface KbSpaceSavePayload {
  name: string
  description?: string | null
  visibility: KbVisibility
  sortNo?: number
  adminUserIds: number[]
}

export interface KbSpaceUpdatePayload {
  id: number
  name: string
  description?: string | null
  visibility: KbVisibility
  sortNo?: number
}

export interface KbMemberRecord {
  id: number
  targetType: KbTargetType
  targetId: number
  targetName?: string | null
  role: KbRole
  createTime?: string
  updateTime?: string
}

export interface KbMemberPayload {
  targetType: KbTargetType
  targetId: number
  role: KbRole
}

export interface KbDocTreeNode {
  id: number
  spaceId: number
  parentId: number
  ancestors: string
  nodeType: KbNodeType
  title: string
  status: number
  sortNo: number
  createdBy: number
  createdByName?: string | null
  updatedBy: number
  updatedByName?: string | null
  publishTime?: string | null
  createTime?: string
  updateTime?: string
  canEdit: boolean
  canDelete: boolean
  canShare: boolean
  children: KbDocTreeNode[]
}

export interface KbDocAttachmentRecord {
  id: number
  fileName: string
  contentType?: string | null
  sizeBytes: number
}

export interface KbDocDetail extends KbDocTreeNode {
  content?: string | null
  myRole?: KbRole | null
  canWithdraw: boolean
  attachments: KbDocAttachmentRecord[]
}

export interface KbDocSavePayload {
  spaceId: number
  parentId?: number
  title: string
  content?: string
  status?: number
  sortNo?: number
}

export interface KbDocUpdatePayload {
  id: number
  title: string
  content?: string
  status?: number
  sortNo?: number
}

export interface KbImageUploadResult {
  id: number
  url: string
}

export interface KbFolderSavePayload {
  spaceId: number
  parentId?: number
  title: string
  sortNo?: number
}

export interface KbFolderUpdatePayload {
  id: number
  title: string
  sortNo?: number
}

export interface KbNodeMovePayload {
  targetParentId: number
  sortNo?: number
}

export interface KbUserRef {
  id: number
  displayName: string
  deptId?: number | null
}

export interface KbDeptRef {
  id: number
  name: string
  parentId?: number | null
}

export const KB_DOC_ATTACHMENT_BUSINESS_TYPE = 'kb.doc'
export const KB_DOC_MAX_ATTACHMENTS = 20
export const KB_DOC_CONTENT_MAX_LENGTH = 100000
export const KB_IMAGE_MAX_BYTES = 5 * 1024 * 1024

export const KB_PERMISSIONS = {
  spaceAdd: 'kb:space:add',
  spaceEdit: 'kb:space:edit',
  spaceArchive: 'kb:space:archive',
  spaceRemove: 'kb:space:remove',
} as const

export const KB_VISIBILITY_OPTIONS: readonly { value: KbVisibility; label: string }[] = [
  { value: 'ALL_READ', label: '全员只读' },
  { value: 'ALL_EDIT', label: '全员可编辑' },
  { value: 'RESTRICTED', label: '指定范围' },
  { value: 'PRIVATE', label: '私有空间' },
]

export const KB_SPACE_ROLE_OPTIONS: readonly { value: KbRole; label: string }[] = [
  { value: 'READ', label: '只读' },
  { value: 'EDIT', label: '可编辑' },
  { value: 'ADMIN', label: '空间管理员' },
]

export const KB_DOC_ROLE_OPTIONS: readonly { value: Exclude<KbRole, 'ADMIN'>; label: string }[] = [
  { value: 'READ', label: '只读' },
  { value: 'EDIT', label: '可编辑' },
]

const VISIBILITY_LABELS: Record<KbVisibility, string> = {
  ALL_READ: '全员只读',
  ALL_EDIT: '全员可编辑',
  RESTRICTED: '指定范围',
  PRIVATE: '私有空间',
}

const VISIBILITY_TAG_TYPES: Record<KbVisibility, 'info' | 'success' | 'warning' | 'danger'> = {
  ALL_READ: 'info',
  ALL_EDIT: 'success',
  RESTRICTED: 'warning',
  PRIVATE: 'danger',
}

const ROLE_LABELS: Record<KbRole, string> = {
  READ: '只读',
  EDIT: '可编辑',
  ADMIN: '管理员',
}

const ROLE_TAG_TYPES: Record<KbRole, 'info' | 'primary' | 'warning'> = {
  READ: 'info',
  EDIT: 'primary',
  ADMIN: 'warning',
}

export function visibilityLabel(visibility: KbVisibility | string): string {
  return VISIBILITY_LABELS[visibility as KbVisibility] ?? visibility
}

export function visibilityTagType(
  visibility: KbVisibility | string,
): 'info' | 'success' | 'warning' | 'danger' {
  return VISIBILITY_TAG_TYPES[visibility as KbVisibility] ?? 'info'
}

export function spaceStatusLabel(status: number): string {
  return status === 1 ? '正常' : '已归档'
}

export function spaceStatusTagType(status: number): 'success' | 'info' {
  return status === 1 ? 'success' : 'info'
}

export function roleLabel(role: KbRole | string | null | undefined): string {
  if (!role) return '单篇分享'
  return ROLE_LABELS[role as KbRole] ?? role
}

export function roleTagType(
  role: KbRole | string | null | undefined,
): 'info' | 'primary' | 'warning' {
  if (!role) return 'info'
  return ROLE_TAG_TYPES[role as KbRole] ?? 'info'
}

export function isSpaceActive(space: Pick<KbSpaceRecord, 'status'> | null | undefined): boolean {
  return !!space && space.status === 1
}

export function canEditInSpace(
  space: Pick<KbSpaceRecord, 'status' | 'myRole'> | null | undefined,
): boolean {
  if (!space || space.status !== 1) return false
  return space.myRole === 'EDIT' || space.myRole === 'ADMIN'
}

export function canManageSpaceMembers(
  space: Pick<KbSpaceRecord, 'status' | 'myRole'> | null | undefined,
): boolean {
  return !!space && space.myRole === 'ADMIN'
}

export interface FolderOption {
  id: number
  label: string
  depth: number
}

/**
 * 扁平化目录选项，用于「移动到」弹窗；过滤掉自身及子孙节点防止成环。
 */
export function flattenFolderOptions(
  nodes: readonly KbDocTreeNode[],
  excludingNodeId?: number | null,
  depth = 0,
  out: FolderOption[] = [],
): FolderOption[] {
  if (depth === 0) {
    out.push({ id: 0, label: '根目录', depth: 0 })
  }
  for (const node of nodes) {
    if (node.nodeType !== 'FOLDER') continue
    if (excludingNodeId != null && node.id === excludingNodeId) continue
    const indent = '　'.repeat(depth + 1)
    out.push({ id: node.id, label: `${indent}${node.title}`, depth: depth + 1 })
    if (node.children?.length) {
      flattenFolderOptions(node.children, excludingNodeId, depth + 1, out)
    }
  }
  return out
}

export function findTreeNode(
  nodes: readonly KbDocTreeNode[],
  nodeId: number | null | undefined,
): KbDocTreeNode | null {
  if (nodeId == null) return null
  for (const node of nodes) {
    if (node.id === nodeId) return node
    if (node.children?.length) {
      const found = findTreeNode(node.children, nodeId)
      if (found) return found
    }
  }
  return null
}

export function parseQueryDocId(raw: unknown): number | null {
  const str = Array.isArray(raw) ? raw[0] : raw
  if (typeof str !== 'string' || !/^[1-9]\d*$/.test(str.trim())) {
    return null
  }
  const parsed = Number(str.trim())
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null
}

export function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export function validateDocForm(title: string, content: string): string | null {
  if (!title.trim()) {
    return '请输入文档标题'
  }
  if (content.length > KB_DOC_CONTENT_MAX_LENGTH) {
    return `文档正文不能超过 ${KB_DOC_CONTENT_MAX_LENGTH} 个字符`
  }
  return null
}

export function validateFolderForm(title: string): string | null {
  if (!title.trim()) {
    return '请输入目录名称'
  }
  return null
}
