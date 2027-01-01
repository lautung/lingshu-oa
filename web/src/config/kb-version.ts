import { INVALID_DOWNLOAD_URL_MESSAGE, isSafeDownloadUrl } from '@/utils/safe-url'
import { computed, ref, type Ref } from 'vue'

import { failureMessage, PermissionRequestFailure } from '@/request/request-failure'
import type {
  KbDocAttachmentRecord,
  KbDocFileDiff,
  KbDocVersionDetail,
  KbDocVersionDiff,
  KbDocVersionRecord,
} from '@/config/kb'

/**
 * 知识文档版本历史状态机（#640 T09 / #649，ADR 0110「历史查阅、对比与过期引用」）。
 *
 * <p>负责抽屉里的全部状态与异步归属：版本列表、单版查看、任意两版对比（并排 / 行内两种视图）、
 * 历史附件下载、过期引用（D17）的打开决策。`.vue` 只做绑定。
 *
 * <ul>
 *   <li><b>每次请求按当前权限</b>：205 由请求层统一上屏，这里只把文案落到对应错误行，不吞掉、不重试。</li>
 *   <li><b>迟到丢弃</b>：列表 / 详情 / diff / 下载都按「抽屉会话序号 + 请求序号」归属，关抽屉、
 *       换文档、换版本后到达的旧响应一律丢弃。</li>
 *   <li><b>只读用户不出现历史</b>：入口由视图按 `docDetail.canEdit` 隐藏；本模块不替服务端判权，
 *       直接请求时由服务端 205 兜底。</li>
 * </ul>
 */

export type KbVersionView = 'list' | 'view' | 'compare'
export type KbVersionCompareMode = 'inline' | 'side-by-side'

export interface KbVersionCompareState {
  fromVersionNo: number | null
  toVersionNo: number | null
  diff: KbDocVersionDiff | null
  fromDetail: KbDocVersionDetail | null
  toDetail: KbDocVersionDetail | null
  loading: boolean
  error: string
}

export interface KbRestoreDraft {
  draftId: string
  baseRevision: number
  currentVersion: number
  source: KbDocVersionDetail
  attachmentDiff: KbDocFileDiff<KbDocAttachmentRecord>
}

export interface KbRestoreAdapter {
  getRestoreDraft(id: number): Promise<KbRestoreDraft | null>
  restoreVersion(id: number, version: number, baseRevision: number): Promise<KbRestoreDraft>
  cancelRestore(id: number, draftId: string): Promise<void>
  publishRestore(id: number, draftId: string, baseRevision: number): Promise<void>
}

export interface KbVersionHistoryAdapter extends KbRestoreAdapter {
  getCurrentRevision(id: number): Promise<number | undefined>
  restored(id: number): Promise<void>
  /** 版本列表（最新在前）；服务端要求可读且有效角色 ≥ EDIT。 */
  listVersions(docId: number): Promise<KbDocVersionRecord[]>
  getVersion(docId: number, versionNo: number): Promise<KbDocVersionDetail>
  diffVersions(docId: number, fromVersionNo: number, toVersionNo: number): Promise<KbDocVersionDiff>
  /** 历史附件下载凭证：业务键 `kb.doc.version` + 版本行 id；服务端每次重新鉴权。 */
  getAttachmentDownloadUrl(versionRowId: number, attachmentId: number): Promise<string>
  notify(type: 'success' | 'warning' | 'error', message: string): void
  openUrl(url: string): void
}

/** 过期引用提示（D17）：只给「已更新」事实与当前版本号，不带历史标题 / 正文。 */
export function kbVersionStaleNotice(currentVersionNo: number): string {
  return `版本已更新，已为你打开当前版本 V${currentVersionNo}`
}

/**
 * `?docId=X&version=N` 的打开决策（D17）：
 * - N 等于当前版本 → 正常打开（`current`）；
 * - N ≠ 当前且可编辑（有效角色 ≥ EDIT）→ 打开文档并自动进该历史版本视图（`history`）；
 * - 其余（只读用户）→ 打开当前文档并提示「版本已更新」（`stale`），**不请求**历史标题 / 正文。
 * 版本参数缺失 / 非法按「无版本参数」处理。
 */
export function resolveStaleVersionOpen(
  detail: { currentVersion?: number; canEdit?: boolean } | null,
  requestedVersionNo: number | null,
):
  | { kind: 'current' }
  | { kind: 'history'; requestedVersionNo: number; currentVersionNo: number }
  | {
      kind: 'stale'
      requestedVersionNo: number
      currentVersionNo: number
      notice: string
    } {
  const current = detail?.currentVersion ?? 0
  if (
    requestedVersionNo == null ||
    !Number.isSafeInteger(requestedVersionNo) ||
    requestedVersionNo <= 0 ||
    requestedVersionNo === current
  ) {
    return { kind: 'current' }
  }
  if (detail?.canEdit) {
    return { kind: 'history', requestedVersionNo: requestedVersionNo, currentVersionNo: current }
  }
  return {
    kind: 'stale',
    requestedVersionNo: requestedVersionNo,
    currentVersionNo: current,
    notice: kbVersionStaleNotice(current),
  }
}

export function createKbVersionHistory(adapter: KbVersionHistoryAdapter) {
  const isOpen = ref(false)
  const docId = ref<number | null>(null)
  const currentVersionNo = ref(0)
  const view = ref<KbVersionView>('list')
  const versions = ref<KbDocVersionRecord[]>([])
  const loadingVersions = ref(false)
  const versionsError = ref('')
  const selected = ref<KbDocVersionDetail | null>(null)
  const loadingSelected = ref(false)
  const selectedError = ref('')
  const compareMode = ref<KbVersionCompareMode>('side-by-side')
  const compare = ref<KbVersionCompareState>(emptyCompare())
  const downloading = ref<number | null>(null)
  const downloadError = ref('')
  const draft = ref<KbRestoreDraft | null>(null)
  const restoring = ref(false)
  const restoreError = ref('')
  const revision = ref<number | undefined>()

  let session = 0
  let listSequence = 0
  let selectedSequence = 0
  let compareSequence = 0
  let downloadSequence = 0

  const previewing = computed(
    () => !!draft.value && selected.value?.versionNo === draft.value.source.versionNo,
  )
  const restoreAttachmentDiff = computed(() => draft.value?.attachmentDiff ?? null)
  const canCompareRestore = computed(
    () => !!draft.value && draft.value.source.versionNo !== currentVersionNo.value,
  )
  const isHistorical = computed(
    () =>
      (selected.value?.versionNo ?? 0) !== currentVersionNo.value || currentVersionNo.value === 0,
  )
  const canCompare = computed(() => {
    const { fromVersionNo, toVersionNo } = compare.value
    return fromVersionNo != null && toVersionNo != null && fromVersionNo !== toVersionNo
  })

  function emptyCompare(): KbVersionCompareState {
    return {
      fromVersionNo: null,
      toVersionNo: null,
      diff: null,
      fromDetail: null,
      toDetail: null,
      loading: false,
      error: '',
    }
  }

  function cancelDownload(): void {
    downloadSequence += 1
    downloading.value = null
    downloadError.value = ''
  }

  function invalidate(): void {
    draft.value = null
    restoring.value = false
    restoreError.value = ''
    session += 1
    listSequence += 1
    selectedSequence += 1
    compareSequence += 1
    cancelDownload()
  }

  /** 打开抽屉并读取版本列表；每次打开都是新会话，之前在途的请求全部作废。 */
  async function open(id: number, currentVersion: number, baseRevision?: number): Promise<boolean> {
    invalidate()
    revision.value = baseRevision
    const ownSession = session
    docId.value = id
    versions.value = []
    loadingSelected.value = false
    currentVersionNo.value = currentVersion ?? 0
    view.value = 'list'
    selected.value = null
    selectedError.value = ''
    compare.value = emptyCompare()
    compareMode.value = 'side-by-side'
    downloading.value = null
    isOpen.value = true
    return reload(ownSession)
  }

  async function reload(ownSession: number = session): Promise<boolean> {
    const id = docId.value
    if (id == null) return false
    const sequence = ++listSequence
    loadingVersions.value = true
    versionsError.value = ''
    try {
      const [list, active] = await Promise.all([
        adapter.listVersions(id),
        revision.value == null ? null : adapter.getRestoreDraft(id),
      ])
      if (sequence !== listSequence || ownSession !== session) return false
      versions.value = list || []
      draft.value = active
      if (active) currentVersionNo.value = active.currentVersion
      return true
    } catch (error) {
      if (sequence === listSequence && ownSession === session) {
        if (hideRevokedDraft(error)) return false
        versions.value = []
        versionsError.value = failureMessage(error) || '版本历史加载失败'
      }
      return false
    } finally {
      if (sequence === listSequence) loadingVersions.value = false
    }
  }

  function close(): void {
    invalidate()
    isOpen.value = false
    docId.value = null
    versions.value = []
    versionsError.value = ''
    loadingVersions.value = false
    backToList()
  }

  function hideRevokedDraft(error: unknown, creating = false) {
    if (!draft.value && !creating) return false
    if (!(error instanceof PermissionRequestFailure) && failureMessage(error) !== '文档不存在')
      return false
    close()
    return true
  }

  async function compareRestore() {
    if (!draft.value || !canCompareRestore.value) return
    setCompareRange(draft.value.source.versionNo, currentVersionNo.value)
    await loadCompare()
  }

  function previewRestore() {
    if (!draft.value) return
    backToList()
    selected.value = draft.value.source
    view.value = 'view'
  }

  async function changeRestore(action: 'create' | 'cancel' | 'publish') {
    const id = docId.value
    const active = draft.value
    const ownSession = session
    if (id == null || restoring.value || loadingVersions.value) return
    restoring.value = true
    restoreError.value = ''
    try {
      if (action === 'create') {
        if (active || !selected.value || revision.value == null) return
        const currentRevision = await adapter.getCurrentRevision(id)
        if (ownSession !== session || currentRevision == null) return
        revision.value = currentRevision
        const created = await adapter.restoreVersion(id, selected.value.versionNo, currentRevision)
        if (ownSession !== session) return
        draft.value = created
        previewRestore()
      } else if (active && action === 'cancel') {
        await adapter.cancelRestore(id, active.draftId)
        if (ownSession === session) draft.value = null
      } else if (active && previewing.value) {
        await adapter.publishRestore(id, active.draftId, active.baseRevision)
        if (ownSession !== session) return
        close()
        adapter.notify('success', '恢复草稿已发布')
        await adapter.restored(id)
      }
    } catch (error) {
      if (ownSession !== session) return
      if (hideRevokedDraft(error, action === 'create')) return
      restoreError.value = failureMessage(error) || '恢复操作失败'
      await reload()
    } finally {
      if (ownSession === session) restoring.value = false
    }
  }

  /** 查看某一版：读详情并进入单版视图（历史版本顶部提示「这是历史版本」）。 */
  async function viewVersion(versionNo: number): Promise<boolean> {
    const id = docId.value
    if (id == null || !isOpen.value) return false
    const sequence = ++selectedSequence
    cancelDownload()
    const ownSession = session
    selected.value = null
    selectedError.value = ''
    loadingSelected.value = true
    try {
      const detail = await adapter.getVersion(id, versionNo)
      if (sequence !== selectedSequence || ownSession !== session) return false
      selected.value = detail
      view.value = 'view'
      return true
    } catch (error) {
      if (sequence === selectedSequence && ownSession === session) {
        if (hideRevokedDraft(error)) return false
        selectedError.value = failureMessage(error) || '版本读取失败'
      }
      return false
    } finally {
      if (sequence === selectedSequence) loadingSelected.value = false
    }
  }

  function backToList(): void {
    compareSequence += 1
    compare.value = emptyCompare()
    cancelDownload()
    selectedSequence += 1
    selected.value = null
    selectedError.value = ''
    loadingSelected.value = false
    view.value = 'list'
  }

  function setCompareRange(fromVersionNo: number | null, toVersionNo: number | null): void {
    cancelDownload()
    selectedSequence += 1
    loadingSelected.value = false
    selectedError.value = ''
    selected.value = null
    compareSequence += 1
    compare.value = {
      ...emptyCompare(),
      fromVersionNo,
      toVersionNo,
    }
    view.value = 'compare'
  }

  /** 读两版详情与 diff；两版任一不可读即整体失败（错误行显示服务端文案）。 */
  async function loadCompare(): Promise<boolean> {
    const id = docId.value
    const { fromVersionNo, toVersionNo } = compare.value
    if (id == null || fromVersionNo == null || toVersionNo == null) return false
    if (fromVersionNo === toVersionNo) return false
    const sequence = ++compareSequence
    cancelDownload()
    const ownSession = session
    compare.value = {
      ...compare.value,
      diff: null,
      fromDetail: null,
      toDetail: null,
      loading: true,
      error: '',
    }
    try {
      const [diff, fromDetail, toDetail] = await Promise.all([
        adapter.diffVersions(id, fromVersionNo, toVersionNo),
        adapter.getVersion(id, fromVersionNo),
        adapter.getVersion(id, toVersionNo),
      ])
      if (sequence !== compareSequence || ownSession !== session) return false
      compare.value = { ...compare.value, diff, fromDetail, toDetail, loading: false, error: '' }
      return true
    } catch (error) {
      if (sequence === compareSequence && ownSession === session) {
        if (hideRevokedDraft(error)) return false
        compare.value = {
          ...compare.value,
          loading: false,
          error: failureMessage(error) || '版本对比失败',
        }
      }
      return false
    }
  }

  function setCompareMode(mode: KbVersionCompareMode): void {
    compareMode.value = mode
  }

  /** 下载历史附件：业务键是「当前查看的那一版」的版本行 id；预签名直链经 safe-url 校验后才打开。 */
  async function download(
    attachment: KbDocAttachmentRecord,
    group?: 'added' | 'removed' | 'unchanged',
  ): Promise<boolean> {
    const detail = group
      ? group === 'removed'
        ? compare.value.fromDetail
        : compare.value.toDetail
      : selected.value
    if (!detail || !isOpen.value) return false
    const sequence = ++downloadSequence
    const ownSession = session
    downloading.value = attachment.id
    downloadError.value = ''
    try {
      const url = await adapter.getAttachmentDownloadUrl(detail.id, attachment.id)
      if (sequence !== downloadSequence || ownSession !== session) return false
      if (
        group
          ? ![compare.value.fromDetail, compare.value.toDetail].includes(detail)
          : selected.value !== detail
      )
        return false
      if (!url || !isSafeDownloadUrl(url)) {
        adapter.notify('error', INVALID_DOWNLOAD_URL_MESSAGE)
        return false
      }
      adapter.openUrl(url)
      return true
    } catch (error) {
      if (sequence === downloadSequence && ownSession === session) {
        if (hideRevokedDraft(error)) return false
        downloadError.value = failureMessage(error) || '历史附件下载失败'
      }
      return false
    } finally {
      if (sequence === downloadSequence) downloading.value = null
    }
  }

  function release(): void {
    invalidate()
  }

  return {
    isOpen,
    draft,
    previewing,
    restoreAttachmentDiff,
    canCompareRestore,
    compareRestore,
    restoring,
    restoreError,
    revision,
    previewRestore,
    restoreVersion: () => changeRestore('create'),
    cancelRestore: () => changeRestore('cancel'),
    publishRestore: () => changeRestore('publish'),
    open,
    docId: docId as Ref<number | null>,
    currentVersionNo,
    view,
    versions,
    loadingVersions,
    versionsError,
    selected: selected as Ref<KbDocVersionDetail | null>,
    loadingSelected,
    selectedError,
    compareMode,
    compare: compare as Ref<KbVersionCompareState>,
    downloading,
    downloadError,
    isHistorical,
    canCompare,
    reload,
    close,
    viewVersion,
    backToList,
    setCompareRange,
    loadCompare,
    setCompareMode,
    download,
    release,
  }
}

/** 兼容别名：票面用词「过期引用提示」。 */
export const KB_VERSION_STALE_NOTICE = kbVersionStaleNotice
