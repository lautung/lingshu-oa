import { INVALID_DOWNLOAD_URL_MESSAGE, isSafeDownloadUrl } from '@/utils/safe-url'
import { AttachmentUploadError } from '@/utils/attachments'
import { computed, reactive, ref } from 'vue'

import { failureMessage } from '@/request/request-failure'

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

export interface KbWorkAdapter {
  listSpaces(): Promise<KbSpaceRecord[]>
  getTree(spaceId: number): Promise<KbDocTreeNode[]>
  searchNodes(spaceId: number, keyword: string): Promise<KbDocTreeNode[]>
  getDocDetail(docId: number): Promise<KbDocDetail>
  createDoc(payload: KbDocSavePayload): Promise<KbDocDetail>
  updateDoc(payload: KbDocUpdatePayload): Promise<KbDocDetail>
  publishDoc(docId: number): Promise<KbDocDetail>
  withdrawDoc(docId: number): Promise<KbDocDetail>
  removeDoc(docId: number): Promise<void>
  uploadKbImage(
    file: File,
    options: { spaceId?: number; docId?: number },
  ): Promise<KbImageUploadResult>
  uploadDocAttachment(docId: number, file: File): Promise<KbDocAttachmentRecord>
  getDocAttachmentDownloadUrl(docId: number, attachmentId: number): Promise<string>
  removeDocAttachment(docId: number, attachmentId: number): Promise<void>
  confirm(message: string, title: string): Promise<boolean>
  notify(type: 'success' | 'warning' | 'error', message: string): void
  openUrl(url: string): void
  insertImage(url: string): void
}

export interface KbDocFormState {
  id: number | null
  parentId: number
  title: string
  content: string
  status: number
}

interface KbEditTarget {
  spaceId: number
  docId: number | null
  parentId: number
}

interface KbDocTarget {
  spaceId: number
  docId: number
}

/**
 * 知识库工作台控制器（#516）：空间与目录树切换、文档详情与编辑会话的唯一状态机。
 *
 * <p>切换节点或空间时立刻清空旧详情与编辑态，并作废在途请求；详情读取、保存、发布、
 * 撤回、删除、图片上传、附件上传/下载/移除都按发起时的空间与文档目标及请求序号归属，
 * 只有仍属于当前选择且序号最新的结果才回写到界面。
 */
export function createKbWork(adapter: KbWorkAdapter) {
  const spaces = ref<KbSpaceRecord[]>([])
  const currentSpaceId = ref<number | undefined>(undefined)
  const loadingSpaces = ref(false)
  const spacesError = ref('')
  const treeNodes = ref<KbDocTreeNode[]>([])
  const loadingTree = ref(false)
  const treeError = ref('')
  const selectedNode = ref<KbDocTreeNode | null>(null)
  const docDetail = ref<KbDocDetail | null>(null)
  const docLoadError = ref('')
  const loadingDoc = ref(false)
  const editingDoc = ref(false)
  const savingDoc = ref(false)
  const uploadingImage = ref(false)
  const uploadingAttachment = ref(false)
  const docForm = reactive<KbDocFormState>({
    id: null,
    parentId: 0,
    title: '',
    content: '',
    status: 0,
  })
  const baseline = ref({ title: '', content: '' })
  const searchKeyword = ref('')
  const searchActive = ref(false)
  const searchResults = ref<KbDocTreeNode[]>([])

  const currentSpace = computed(
    () => spaces.value.find((space) => space.id === currentSpaceId.value) ?? null,
  )
  const canEditSpace = computed(() => canEditInSpace(currentSpace.value))
  const canManageMembers = computed(() => canManageSpaceMembers(currentSpace.value))
  const isDirty = computed(
    () =>
      editingDoc.value &&
      (docForm.title !== baseline.value.title || docForm.content !== baseline.value.content),
  )

  let detailSequence = 0
  let spacesSequence = 0
  let treeSequence = 0
  let searchSequence = 0
  let saveSequence = 0
  let publishSequence = 0
  let withdrawSequence = 0
  let deleteSequence = 0
  let imageSequence = 0
  let attachmentUploadSequence = 0
  let attachmentDownloadSequence = 0
  let attachmentRemoveSequence = 0
  let selectionEpoch = 0
  let editRevision = 0
  let editTarget: KbEditTarget | null = null

  function invalidatePending(): void {
    selectionEpoch += 1
    detailSequence += 1
    treeSequence += 1
    searchSequence += 1
    saveSequence += 1
    publishSequence += 1
    withdrawSequence += 1
    deleteSequence += 1
    imageSequence += 1
    attachmentUploadSequence += 1
    attachmentDownloadSequence += 1
    attachmentRemoveSequence += 1
    loadingTree.value = false
    loadingDoc.value = false
    savingDoc.value = false
    uploadingImage.value = false
    uploadingAttachment.value = false
  }

  function clearSelectionState(): void {
    selectedNode.value = null
    docDetail.value = null
    docLoadError.value = ''
  }

  function resetEditForm(): void {
    docForm.id = null
    docForm.parentId = 0
    docForm.title = ''
    docForm.content = ''
    docForm.status = 0
    baseline.value = { title: '', content: '' }
    editTarget = null
    editRevision += 1
  }

  function exitEdit(): void {
    editingDoc.value = false
    savingDoc.value = false
    uploadingImage.value = false
    imageSequence += 1
    resetEditForm()
  }

  function currentDocumentTarget(): KbDocTarget | null {
    const detail = docDetail.value
    const spaceId = currentSpaceId.value
    if (!detail || spaceId == null || selectedNode.value?.id !== detail.id) return null
    return { spaceId, docId: detail.id }
  }

  function matchesDocumentTarget(target: KbDocTarget): boolean {
    return (
      currentSpaceId.value === target.spaceId &&
      docDetail.value?.id === target.docId &&
      selectedNode.value?.id === target.docId
    )
  }

  function clearSearch(): void {
    searchKeyword.value = ''
    searchActive.value = false
    searchResults.value = []
  }

  async function loadSpaces(): Promise<void> {
    const sequence = ++spacesSequence
    loadingSpaces.value = true
    spacesError.value = ''
    try {
      const list = (await adapter.listSpaces()) || []
      if (sequence !== spacesSequence) return
      spaces.value = list
      if (list.length > 0 && currentSpaceId.value == null) {
        currentSpaceId.value = list[0].id
        await loadTree()
      }
    } catch (error) {
      if (sequence === spacesSequence) {
        spacesError.value = failureMessage(error) || '知识空间加载失败'
      }
    } finally {
      if (sequence === spacesSequence) loadingSpaces.value = false
    }
  }

  async function loadTree(): Promise<boolean> {
    const spaceId = currentSpaceId.value
    if (spaceId == null) return false
    const sequence = ++treeSequence
    const previousSelectedId = selectedNode.value?.id ?? null
    loadingTree.value = true
    treeError.value = ''
    try {
      const nodes = (await adapter.getTree(spaceId)) || []
      if (sequence !== treeSequence || currentSpaceId.value !== spaceId) return false
      treeNodes.value = nodes
      if ((selectedNode.value?.id ?? null) === previousSelectedId) {
        selectedNode.value = findTreeNode(nodes, previousSelectedId)
      }
      return true
    } catch (error) {
      if (sequence === treeSequence && currentSpaceId.value === spaceId) {
        treeError.value = failureMessage(error) || '目录加载失败'
      }
      return false
    } finally {
      if (sequence === treeSequence) loadingTree.value = false
    }
  }

  async function runSearch(): Promise<void> {
    const spaceId = currentSpaceId.value
    if (spaceId == null) return
    const keyword = searchKeyword.value.trim()
    if (!keyword) {
      clearSearch()
      return
    }
    searchActive.value = true
    const sequence = ++searchSequence
    loadingTree.value = true
    try {
      const results = (await adapter.searchNodes(spaceId, keyword)) || []
      if (sequence !== searchSequence || currentSpaceId.value !== spaceId) return
      searchResults.value = results
    } catch {
      if (sequence === searchSequence && currentSpaceId.value === spaceId) {
        searchResults.value = []
      }
    } finally {
      if (sequence === searchSequence) loadingTree.value = false
    }
  }

  async function changeSpace(nextSpaceId: number | undefined): Promise<boolean> {
    const previousSpaceId = currentSpaceId.value
    if (nextSpaceId == null || nextSpaceId === previousSpaceId) return false
    if (editingDoc.value && isDirty.value) {
      const epoch = selectionEpoch
      const confirmed = await adapter.confirm(
        '当前文档有未保存修改，切换空间将丢弃本次编辑，确认切换？',
        '放弃编辑',
      )
      if (!confirmed || epoch !== selectionEpoch || currentSpaceId.value !== previousSpaceId) {
        return false
      }
    }
    invalidatePending()
    exitEdit()
    clearSearch()
    clearSelectionState()
    treeNodes.value = []
    currentSpaceId.value = nextSpaceId
    await loadTree()
    return true
  }

  async function loadDocDetail(docId: number): Promise<boolean> {
    const spaceId = currentSpaceId.value
    if (spaceId == null) return false
    const epoch = selectionEpoch
    const sequence = ++detailSequence
    docDetail.value = null
    docLoadError.value = ''
    loadingDoc.value = true
    try {
      const detail = await adapter.getDocDetail(docId)
      if (
        sequence !== detailSequence ||
        epoch !== selectionEpoch ||
        currentSpaceId.value !== spaceId ||
        selectedNode.value?.id !== docId ||
        selectedNode.value?.nodeType !== 'DOC'
      ) {
        return false
      }
      docDetail.value = detail
      return true
    } catch (error) {
      if (
        sequence === detailSequence &&
        epoch === selectionEpoch &&
        currentSpaceId.value === spaceId &&
        selectedNode.value?.id === docId
      ) {
        docLoadError.value = failureMessage(error) || '暂无权限查看该文档或文档不存在'
      }
      return false
    } finally {
      if (sequence === detailSequence) loadingDoc.value = false
    }
  }

  async function selectNode(node: KbDocTreeNode): Promise<boolean> {
    if (editingDoc.value && isDirty.value) {
      const epoch = selectionEpoch
      const confirmed = await adapter.confirm(
        '当前文档有未保存修改，切换将丢弃本次编辑，确认继续？',
        '放弃编辑',
      )
      if (!confirmed || epoch !== selectionEpoch) return false
    }
    invalidatePending()
    exitEdit()
    clearSelectionState()
    selectedNode.value = node
    if (node.nodeType === 'DOC') {
      return loadDocDetail(node.id)
    }
    return true
  }

  async function openDocByQuery(docId: number): Promise<boolean> {
    if (editingDoc.value && isDirty.value) {
      const epoch = selectionEpoch
      const revision = editRevision
      const confirmed = await adapter.confirm(
        '当前文档有未保存修改，打开其他文档将丢弃本次编辑，确认继续？',
        '放弃编辑',
      )
      if (!confirmed || epoch !== selectionEpoch || revision !== editRevision) return false
    }
    invalidatePending()
    exitEdit()
    clearSelectionState()
    const spaceId = currentSpaceId.value ?? null
    const epoch = selectionEpoch
    const sequence = ++detailSequence
    loadingDoc.value = true
    try {
      const detail = await adapter.getDocDetail(docId)
      if (
        sequence !== detailSequence ||
        epoch !== selectionEpoch ||
        (currentSpaceId.value ?? null) !== spaceId ||
        selectedNode.value !== null
      ) {
        return false
      }
      docDetail.value = detail
      if (currentSpaceId.value !== detail.spaceId) {
        currentSpaceId.value = detail.spaceId
        clearSearch()
        await loadTree()
        if (
          sequence !== detailSequence ||
          epoch !== selectionEpoch ||
          currentSpaceId.value !== detail.spaceId
        ) {
          return false
        }
      }
      selectedNode.value = findTreeNode(treeNodes.value, detail.id)
      return true
    } catch (error) {
      if (sequence === detailSequence && epoch === selectionEpoch) {
        selectedNode.value = null
        docDetail.value = null
        docLoadError.value = failureMessage(error) || '暂无权限查看该文档或文档不存在'
      }
      return false
    } finally {
      if (sequence === detailSequence) loadingDoc.value = false
    }
  }

  function startEditDoc(): boolean {
    const detail = docDetail.value
    const spaceId = currentSpaceId.value
    if (!detail || spaceId == null || detail.spaceId !== spaceId) return false
    if (selectedNode.value?.id !== detail.id) return false
    editingDoc.value = true
    docForm.id = detail.id
    docForm.parentId = detail.parentId
    docForm.title = detail.title
    docForm.content = detail.content || ''
    docForm.status = detail.status
    baseline.value = { title: docForm.title, content: docForm.content }
    editTarget = { spaceId, docId: detail.id, parentId: detail.parentId }
    editRevision += 1
    return true
  }

  async function openCreateDoc(parentId: number): Promise<boolean> {
    if (editingDoc.value && isDirty.value) {
      const epoch = selectionEpoch
      const revision = editRevision
      const confirmed = await adapter.confirm(
        '当前文档有未保存修改，新建文档将丢弃本次编辑，确认继续？',
        '放弃编辑',
      )
      if (!confirmed || epoch !== selectionEpoch || revision !== editRevision) return false
    }
    const spaceId = currentSpaceId.value
    if (spaceId == null) return false
    // 打开新建先作废在途读取/列表请求并清掉选中与旧详情，防止迟到响应回写到新文档态。
    invalidatePending()
    exitEdit()
    clearSelectionState()
    editingDoc.value = true
    docForm.id = null
    docForm.parentId = parentId
    docForm.title = ''
    docForm.content = ''
    docForm.status = 0
    baseline.value = { title: '', content: '' }
    editTarget = { spaceId, docId: null, parentId }
    editRevision += 1
    return true
  }

  async function cancelEditDoc(): Promise<boolean> {
    if (editingDoc.value && isDirty.value) {
      const revision = editRevision
      const confirmed = await adapter.confirm(
        '当前有未保存修改，取消将丢弃本次编辑，确认取消？',
        '放弃修改',
      )
      if (!confirmed || revision !== editRevision) return false
    }
    exitEdit()
    return true
  }

  async function submitDoc(targetStatus: number): Promise<boolean> {
    if (savingDoc.value) return false
    const spaceId = currentSpaceId.value
    if (spaceId == null) {
      adapter.notify('warning', '请先选择知识空间')
      return false
    }
    const target = editTarget
    if (!editingDoc.value || !target) {
      adapter.notify('warning', '当前选择已变更，请重新打开文档后再保存')
      return false
    }
    if (spaceId !== target.spaceId) {
      adapter.notify('warning', '当前选择已变更，请重新打开文档后再保存')
      return false
    }
    if (target.docId != null) {
      if (
        docForm.id !== target.docId ||
        selectedNode.value?.id !== target.docId ||
        docDetail.value?.id !== target.docId ||
        docDetail.value?.spaceId !== target.spaceId
      ) {
        adapter.notify('warning', '当前选择已变更，请重新打开文档后再保存')
        return false
      }
    } else if (docForm.id != null) {
      adapter.notify('warning', '当前选择已变更，请重新打开文档后再保存')
      return false
    }
    const errorMessage = validateDocForm(docForm.title, docForm.content || '')
    if (errorMessage) {
      adapter.notify('warning', errorMessage)
      return false
    }
    const title = docForm.title.trim()
    const content = docForm.content || ''
    const revision = editRevision
    const sequence = ++saveSequence
    const targetDocId = target.docId
    const parentId = target.parentId
    savingDoc.value = true
    try {
      const saved =
        targetDocId == null
          ? await adapter.createDoc({
              spaceId: target.spaceId,
              parentId,
              title,
              content,
              status: targetStatus,
            })
          : await adapter.updateDoc({
              id: targetDocId,
              title,
              content,
              status: targetStatus,
            })
      if (
        sequence !== saveSequence ||
        revision !== editRevision ||
        currentSpaceId.value !== target.spaceId ||
        (targetDocId == null
          ? docForm.id != null
          : selectedNode.value?.id !== targetDocId || docDetail.value?.id !== targetDocId)
      ) {
        return false
      }
      docDetail.value = saved
      selectedNode.value = saved
      exitEdit()
      adapter.notify('success', targetStatus === 1 ? '文档已发布' : '草稿已保存')
      await loadTree()
      if (sequence === saveSequence && currentSpaceId.value === target.spaceId) {
        const node = findTreeNode(treeNodes.value, saved.id)
        if (node) selectedNode.value = node
      }
      return true
    } catch {
      return false
    } finally {
      if (sequence === saveSequence) savingDoc.value = false
    }
  }

  async function publishDoc(): Promise<boolean> {
    const target = currentDocumentTarget()
    if (!target) return false
    const sequence = ++publishSequence
    try {
      const updated = await adapter.publishDoc(target.docId)
      if (sequence !== publishSequence || !matchesDocumentTarget(target)) return false
      docDetail.value = updated
      adapter.notify('success', '文档已发布')
      await loadTree()
      return true
    } catch {
      return false
    }
  }

  async function withdrawDoc(): Promise<boolean> {
    const target = currentDocumentTarget()
    if (!target) return false
    const epoch = selectionEpoch
    const confirmed = await adapter.confirm('确认将已发布文档撤回为草稿吗？', '撤回确认')
    if (!confirmed || epoch !== selectionEpoch || !matchesDocumentTarget(target)) return false
    const sequence = ++withdrawSequence
    try {
      const updated = await adapter.withdrawDoc(target.docId)
      if (sequence !== withdrawSequence || !matchesDocumentTarget(target)) return false
      docDetail.value = updated
      adapter.notify('success', '已撤回为草稿')
      await loadTree()
      return true
    } catch {
      return false
    }
  }

  async function deleteDoc(): Promise<boolean> {
    const detail = docDetail.value
    const target = currentDocumentTarget()
    if (!detail || !target) return false
    const epoch = selectionEpoch
    const confirmed = await adapter.confirm(
      `确认删除文档「${detail.title}」吗？删除后不可恢复。`,
      '删除确认',
    )
    if (!confirmed || epoch !== selectionEpoch || !matchesDocumentTarget(target)) return false
    const sequence = ++deleteSequence
    try {
      await adapter.removeDoc(target.docId)
      if (sequence !== deleteSequence || !matchesDocumentTarget(target)) return false
      adapter.notify('success', '文档已删除')
      invalidatePending()
      exitEdit()
      clearSelectionState()
      await loadTree()
      return true
    } catch {
      return false
    }
  }

  async function uploadImage(file: File): Promise<boolean> {
    if (!editingDoc.value || !editTarget) return false
    if (file.size > KB_IMAGE_MAX_BYTES) {
      adapter.notify('error', '图片不能超过 5MB')
      return false
    }
    const target = editTarget
    const revision = editRevision
    const sequence = ++imageSequence
    uploadingImage.value = true
    try {
      const result = await adapter.uploadKbImage(file, {
        spaceId: target.spaceId,
        docId: target.docId ?? undefined,
      })
      if (
        sequence !== imageSequence ||
        revision !== editRevision ||
        !editingDoc.value ||
        currentSpaceId.value !== target.spaceId ||
        docForm.id !== target.docId
      ) {
        return false
      }
      if (result?.url) adapter.insertImage(result.url)
      return true
    } catch {
      return false
    } finally {
      if (sequence === imageSequence) uploadingImage.value = false
    }
  }

  async function uploadAttachment(file: File): Promise<boolean> {
    const target = currentDocumentTarget()
    const detail = docDetail.value
    if (!target || !detail) return false
    if ((detail.attachments?.length ?? 0) >= KB_DOC_MAX_ATTACHMENTS) {
      adapter.notify('warning', `单文档附件数量不能超过 ${KB_DOC_MAX_ATTACHMENTS} 个`)
      return false
    }
    const sequence = ++attachmentUploadSequence
    uploadingAttachment.value = true
    try {
      const attachment = await adapter.uploadDocAttachment(target.docId, file)
      if (sequence !== attachmentUploadSequence || !matchesDocumentTarget(target)) return false
      const current = docDetail.value
      if (!current || current.id !== target.docId) return false
      current.attachments = [...(current.attachments ?? []), attachment]
      adapter.notify('success', '附件上传成功')
      return true
    } catch (error) {
      if (error instanceof AttachmentUploadError) adapter.notify('error', error.message)
      return false
    } finally {
      if (sequence === attachmentUploadSequence) uploadingAttachment.value = false
    }
  }

  async function downloadAttachment(attachment: KbDocAttachmentRecord): Promise<boolean> {
    const target = currentDocumentTarget()
    if (!target) return false
    const sequence = ++attachmentDownloadSequence
    try {
      const url = await adapter.getDocAttachmentDownloadUrl(target.docId, attachment.id)
      if (sequence !== attachmentDownloadSequence || !matchesDocumentTarget(target)) return false
      if (!url) return false
      if (!isSafeDownloadUrl(url)) {
        adapter.notify('error', INVALID_DOWNLOAD_URL_MESSAGE)
        return false
      }
      adapter.openUrl(url)
      return true
    } catch {
      return false
    }
  }

  async function removeAttachment(attachment: KbDocAttachmentRecord): Promise<boolean> {
    const target = currentDocumentTarget()
    if (!target) return false
    const epoch = selectionEpoch
    const confirmed = await adapter.confirm(
      `确认移除附件「${attachment.fileName}」吗？`,
      '移除确认',
    )
    if (!confirmed || epoch !== selectionEpoch || !matchesDocumentTarget(target)) return false
    const sequence = ++attachmentRemoveSequence
    try {
      await adapter.removeDocAttachment(target.docId, attachment.id)
      if (sequence !== attachmentRemoveSequence || !matchesDocumentTarget(target)) return false
      const current = docDetail.value
      if (current && current.id === target.docId) {
        current.attachments = (current.attachments ?? []).filter(
          (item) => item.id !== attachment.id,
        )
      }
      adapter.notify('success', '附件已移除')
      return true
    } catch {
      return false
    }
  }

  async function init(queryDocId: number | null = null): Promise<void> {
    await loadSpaces()
    if (queryDocId != null) {
      await openDocByQuery(queryDocId)
    }
  }

  return {
    spaces,
    currentSpaceId,
    loadingSpaces,
    spacesError,
    treeNodes,
    loadingTree,
    treeError,
    selectedNode,
    docDetail,
    docLoadError,
    loadingDoc,
    editingDoc,
    savingDoc,
    uploadingImage,
    uploadingAttachment,
    docForm,
    searchKeyword,
    searchActive,
    searchResults,
    currentSpace,
    canEditSpace,
    canManageMembers,
    isDirty,
    loadSpaces,
    loadTree,
    runSearch,
    clearSearch,
    changeSpace,
    selectNode,
    loadDocDetail,
    openDocByQuery,
    startEditDoc,
    openCreateDoc,
    cancelEditDoc,
    submitDoc,
    publishDoc,
    withdrawDoc,
    deleteDoc,
    uploadImage,
    uploadAttachment,
    downloadAttachment,
    removeAttachment,
    init,
  }
}
