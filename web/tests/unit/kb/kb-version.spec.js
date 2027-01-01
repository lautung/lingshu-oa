import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  KB_VERSION_STALE_NOTICE,
  createKbVersionHistory,
  resolveStaleVersionOpen,
} from '@/config/kb-version'
import { BusinessRequestFailure, PermissionRequestFailure } from '@/request/request-failure'

const version = (versionNo, extra = {}) => ({
  id: 100 + versionNo,
  versionNo,
  title: `V${versionNo} 标题`,
  editorId: 1,
  editorName: '张三',
  publishTime: `2026-12-0${versionNo} 10:00:00`,
  changeNote: null,
  hasDigest: true,
  ...extra,
})

const detail = (versionNo, extra = {}) => ({
  id: 100 + versionNo,
  versionNo,
  docId: 7,
  title: `V${versionNo} 标题`,
  content: `<p>V${versionNo} 正文</p>`,
  imageIds: [],
  attachments: [],
  editorId: 1,
  editorName: '张三',
  publishTime: `2026-12-0${versionNo} 10:00:00`,
  changeNote: null,
  ...extra,
})

const fileDiff = (added, removed, unchanged) => ({ added, removed, unchanged })
const emptyFileDiff = () => fileDiff([], [], [])

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

function harness(options = {}) {
  const openedUrls = []
  const notices = []
  const adapter = {
    listVersions: vi.fn(async () => [version(3), version(2), version(1)]),
    getVersion: vi.fn(async (_docId, versionNo) => detail(versionNo)),
    diffVersions: vi.fn(async (_docId, from, to) => ({
      fromVersionNo: from,
      toVersionNo: to,
      titleChanged: false,
      fromTitle: `V${from} 标题`,
      toTitle: `V${to} 标题`,
      ops: [{ type: 'equal', blocks: ['公共段'] }],
      imageDiff: emptyFileDiff(),
      attachmentDiff: emptyFileDiff(),
    })),
    getAttachmentDownloadUrl: vi.fn(async () => 'http://localhost/download/x'),
    notify: vi.fn((type, message) => notices.push({ type, message })),
    openUrl: vi.fn((url) => openedUrls.push(url)),
    getCurrentRevision: vi.fn(async () => 8),
    ...options,
  }
  const history = createKbVersionHistory(adapter)
  return { history, adapter, openedUrls, notices }
}

afterEach(() => {
  vi.clearAllMocks()
})

describe('kb version history state machine', () => {
  it('does not retain a preview when a subsequent version read is denied', async () => {
    const { history } = harness({
      getRestoreDraft: async () => ({
        draftId: 'old',
        baseRevision: 3,
        currentVersion: 3,
        source: detail(1),
      }),
      getVersion: vi.fn().mockRejectedValue(new PermissionRequestFailure('没有操作权限')),
    })
    await history.open(7, 3, 3)
    await history.viewVersion(2)
    expect(history.draft.value).toBeNull()
    expect(history.versions.value).toEqual([])
  })

  it('refreshes live attachment differences on conflict even at the same version', async () => {
    const draft = { draftId: 'same', baseRevision: 8, currentVersion: 3, source: detail(3) }
    const attachmentDiff = {
      added: [{ id: 9, fileName: 'concurrent.pdf' }],
      removed: [{ id: 8, fileName: 'old.pdf' }],
      unchanged: [],
    }
    const { history } = harness({
      getRestoreDraft: vi
        .fn()
        .mockResolvedValueOnce(draft)
        .mockResolvedValue({ ...draft, attachmentDiff }),
      publishRestore: vi
        .fn()
        .mockRejectedValue(new BusinessRequestFailure('retryable', '文档已被他人修改', 201)),
    })
    await history.open(7, 3, 8)
    history.previewRestore()
    await history.publishRestore()
    expect(history.previewing.value).toBe(true)
    expect(history.restoreAttachmentDiff.value).toEqual(attachmentDiff)
    history.backToList()
    expect(history.previewing.value).toBe(false)
    history.close()
    expect(history.restoreAttachmentDiff.value).toBeNull()
  })

  it('keeps a conflicted preview for comparison and clears it on permission loss', async () => {
    const draft = { draftId: 'abc', baseRevision: 8, currentVersion: 4, source: detail(1) }
    const { history } = harness({
      getRestoreDraft: vi.fn(async () => draft),
      publishRestore: vi
        .fn()
        .mockRejectedValue(new BusinessRequestFailure('retryable', '文档已被他人修改', 201)),
      cancelRestore: vi.fn().mockRejectedValue(new PermissionRequestFailure('没有操作权限')),
    })
    await history.open(7, 3, 8)
    history.previewRestore()
    await history.publishRestore()
    expect(history.restoreError.value).toContain('文档已被他人修改')
    expect(history.draft.value.source.versionNo).toBe(1)
    expect(history.currentVersionNo.value).toBe(4)
    await history.cancelRestore()
    expect(history.selected.value).toBeNull()
    expect(history.draft.value).toBeNull()
    expect(history.isOpen.value).toBe(false)
  })

  it('drops a late restore after switching documents', async () => {
    const pending = deferred()
    const { history } = harness({
      getRestoreDraft: vi.fn(async () => null),
      restoreVersion: () => pending.promise,
    })
    await history.open(7, 3, 8)
    await history.viewVersion(1)
    const creating = history.restoreVersion()
    await history.open(9, 2, 5)
    pending.resolve({ draftId: 'old', source: detail(1) })
    await creating
    expect(history.draft.value).toBeNull()
    expect(history.selected.value).toBeNull()
  })

  it('previews, cancels and publishes only the confirmed draft with its original revision', async () => {
    const draft = { draftId: 'abc', baseRevision: 8, currentVersion: 3, source: detail(1) }
    const { history, adapter } = harness({
      getRestoreDraft: vi.fn(async () => null),
      restoreVersion: vi.fn(async () => draft),
      cancelRestore: vi.fn(),
      publishRestore: vi.fn(),
      restored: vi.fn(),
    })
    await history.open(7, 3, 8)
    await history.viewVersion(1)
    await history.restoreVersion()
    expect(adapter.restoreVersion).toHaveBeenCalledWith(7, 1, 8)
    expect(history.draft.value.source.title).toBe('V1 标题')
    expect(adapter.publishRestore).not.toHaveBeenCalled()
    await history.cancelRestore()
    expect(adapter.cancelRestore).toHaveBeenCalledWith(7, 'abc')
    expect(history.draft.value).toBeNull()
    await history.restoreVersion()
    await history.publishRestore()
    expect(adapter.publishRestore).toHaveBeenCalledWith(7, 'abc', 8)
    expect(adapter.restored).toHaveBeenCalledWith(7)
    expect(history.isOpen.value).toBe(false)
  })

  it('uses a refreshed document revision when recreating after a publish conflict and cancel', async () => {
    const draft = { draftId: 'abc', baseRevision: 8, currentVersion: 3, source: detail(1) }
    let currentRevision = 8
    const { history, adapter } = harness({
      getCurrentRevision: vi.fn(async () => currentRevision),
      getRestoreDraft: vi.fn(async () => draft),
      restoreVersion: vi.fn(async (_id, versionNo, baseRevision) => ({
        ...draft,
        baseRevision,
        source: detail(versionNo),
      })),
      cancelRestore: vi.fn(),
      publishRestore: vi
        .fn()
        .mockRejectedValue(
          new BusinessRequestFailure('retryable', '文档已被他人修改，请对比后再保存', 201),
        ),
    })
    await history.open(7, 3, 8)
    await history.viewVersion(1)
    await history.restoreVersion()

    currentRevision = 9
    await history.publishRestore()
    expect(history.restoreError.value).toContain('文档已被他人修改')
    expect(history.draft.value).not.toBeNull()

    await history.cancelRestore()
    expect(history.draft.value).toBeNull()
    await history.restoreVersion()

    expect(adapter.restoreVersion).toHaveBeenLastCalledWith(7, 1, 9)
    expect(history.draft.value.baseRevision).toBe(9)
  })

  it('loads the version list for the doc and exposes it newest first', async () => {
    const h = harness()
    expect(await h.history.open(7, 3)).toBe(true)
    expect(h.adapter.listVersions).toHaveBeenCalledTimes(1)
    expect(h.adapter.listVersions).toHaveBeenCalledWith(7)
    expect(h.history.isOpen.value).toBe(true)
    expect(h.history.currentVersionNo.value).toBe(3)
    expect(h.history.versions.value.map((item) => item.versionNo)).toEqual([3, 2, 1])
    expect(h.history.view.value).toBe('list')
    expect(h.history.versionsError.value).toBe('')
  })

  it('surfaces a 205 from the list read as the drawer error line without touching the drawer', async () => {
    const h = harness({
      listVersions: vi.fn(async () => {
        throw new PermissionRequestFailure('没有操作权限')
      }),
    })
    expect(await h.history.open(7, 3)).toBe(false)
    expect(h.history.isOpen.value).toBe(true)
    expect(h.history.versionsError.value).toBe('没有操作权限')
    expect(h.history.versions.value).toEqual([])
  })

  it('retries the list after a failure and clears the error', async () => {
    let fail = true
    const h = harness({
      listVersions: vi.fn(async () => {
        if (fail) {
          fail = false
          throw new Error('版本读取失败')
        }
        return [version(1)]
      }),
    })
    await h.history.open(7, 1)
    expect(h.history.versionsError.value).toBe('版本读取失败')
    expect(await h.history.reload()).toBe(true)
    expect(h.history.versionsError.value).toBe('')
    expect(h.history.versions.value.map((item) => item.versionNo)).toEqual([1])
  })

  it('loads a version detail on view and marks it historical against the current version', async () => {
    const h = harness()
    await h.history.open(7, 3)
    expect(await h.history.viewVersion(2)).toBe(true)
    expect(h.adapter.getVersion).toHaveBeenCalledWith(7, 2)
    expect(h.history.view.value).toBe('view')
    expect(h.history.selected.value?.versionNo).toBe(2)
    expect(h.history.isHistorical.value).toBe(true)
    expect(await h.history.viewVersion(3)).toBe(true)
    expect(h.history.isHistorical.value).toBe(false)
  })

  it('surfaces a 205 from the version detail and stays out of the historical view', async () => {
    const h = harness({
      getVersion: vi.fn(async () => {
        throw new PermissionRequestFailure('没有操作权限')
      }),
    })
    await h.history.open(7, 3)
    expect(await h.history.viewVersion(2)).toBe(false)
    expect(h.history.view.value).toBe('list')
    expect(h.history.selected.value).toBe(null)
    expect(h.history.selectedError.value).toBe('没有操作权限')
  })

  it('loads both versions and the diff for a comparison', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.setCompareRange(1, 3)
    expect(await h.history.loadCompare()).toBe(true)
    expect(h.adapter.diffVersions).toHaveBeenCalledWith(7, 1, 3)
    expect(h.adapter.getVersion).toHaveBeenCalledWith(7, 1)
    expect(h.adapter.getVersion).toHaveBeenCalledWith(7, 3)
    const compare = h.history.compare.value
    expect(compare.fromVersionNo).toBe(1)
    expect(compare.toVersionNo).toBe(3)
    expect(compare.diff?.fromVersionNo).toBe(1)
    expect(compare.fromDetail?.versionNo).toBe(1)
    expect(compare.toDetail?.versionNo).toBe(3)
    expect(h.history.view.value).toBe('compare')
    expect(compare.error).toBe('')
  })

  it('switches between inline and side-by-side without reloading', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.setCompareRange(1, 2)
    await h.history.loadCompare()
    expect(h.history.compareMode.value).toBe('side-by-side')
    h.history.setCompareMode('inline')
    expect(h.history.compareMode.value).toBe('inline')
    expect(h.adapter.diffVersions).toHaveBeenCalledTimes(1)
  })

  it('refuses to compare the same version with itself', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.setCompareRange(2, 2)
    expect(h.history.canCompare.value).toBe(false)
    expect(await h.history.loadCompare()).toBe(false)
    expect(h.adapter.diffVersions).not.toHaveBeenCalled()
  })

  it('drops a late version detail that resolves after another version was selected', async () => {
    const slow = deferred()
    const fast = deferred()
    const h = harness({
      getVersion: vi.fn().mockReturnValueOnce(slow.promise).mockReturnValueOnce(fast.promise),
    })
    await h.history.open(7, 3)
    const first = h.history.viewVersion(1)
    const second = h.history.viewVersion(2)
    fast.resolve(detail(2))
    slow.resolve(detail(1))
    expect(await first).toBe(false)
    expect(await second).toBe(true)
    expect(h.history.selected.value?.versionNo).toBe(2)
  })

  it('drops a late compare that resolves after the drawer was closed or the doc changed', async () => {
    const slow = deferred()
    const h = harness({ diffVersions: vi.fn().mockReturnValueOnce(slow.promise) })
    await h.history.open(7, 3)
    await h.history.setCompareRange(1, 2)
    const pending = h.history.loadCompare()
    h.history.close()
    slow.resolve({
      fromVersionNo: 1,
      toVersionNo: 2,
      titleChanged: false,
      fromTitle: 'a',
      toTitle: 'b',
      ops: [],
      imageDiff: emptyFileDiff(),
      attachmentDiff: emptyFileDiff(),
    })
    expect(await pending).toBe(false)
    expect(h.history.compare.value.diff).toBe(null)

    await h.history.open(8, 1)
    expect(h.history.currentVersionNo.value).toBe(1)
    expect(h.history.versions.value.map((item) => item.versionNo)).toEqual([3, 2, 1])
  })

  it('surfaces a 205 from the diff as the compare error and keeps the view on compare', async () => {
    const h = harness({
      diffVersions: vi.fn(async () => {
        throw new PermissionRequestFailure('没有操作权限')
      }),
    })
    await h.history.open(7, 3)
    await h.history.setCompareRange(1, 2)
    expect(await h.history.loadCompare()).toBe(false)
    expect(h.history.view.value).toBe('compare')
    expect(h.history.compare.value.error).toBe('没有操作权限')
    expect(h.history.compare.value.diff).toBe(null)
  })

  it('downloads removed files from the source and retained or added files from the destination', async () => {
    const h = harness()
    await h.history.open(7, 3)
    h.history.setCompareRange(3, 1)
    await h.history.loadCompare()
    await h.history.download({ id: 42 }, 'removed')
    await h.history.download({ id: 43 }, 'added')
    await h.history.download({ id: 44 }, 'unchanged')
    expect(h.adapter.getAttachmentDownloadUrl.mock.calls).toEqual([
      [103, 42],
      [101, 43],
      [101, 44],
    ])
  })

  it('downloads a historical attachment with the version-row business key and validates the url', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.viewVersion(2)
    const attachment = {
      id: 55,
      fileName: 'old.pdf',
      contentType: 'application/pdf',
      sizeBytes: 10,
    }
    h.history.selected.value.attachments = [attachment]
    expect(await h.history.download(attachment)).toBe(true)
    expect(h.adapter.getAttachmentDownloadUrl).toHaveBeenCalledTimes(1)
    expect(h.adapter.getAttachmentDownloadUrl).toHaveBeenCalledWith(102, 55)
    expect(h.openedUrls).toEqual(['http://localhost/download/x'])
  })

  it('shows a download permission failure inside the current panel', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.viewVersion(2)
    h.adapter.getAttachmentDownloadUrl.mockRejectedValueOnce(
      new PermissionRequestFailure('没有操作权限'),
    )
    expect(await h.history.download({ id: 33 })).toBe(false)
    expect(h.history.downloadError.value).toBe('没有操作权限')
    h.history.backToList()
    expect(h.history.downloadError.value).toBe('')
  })

  it('refuses to open an unsafe historical attachment url', async () => {
    const h = harness({ getAttachmentDownloadUrl: vi.fn(async () => 'javascript:alert(1)') })
    await h.history.open(7, 3)
    await h.history.viewVersion(2)
    expect(await h.history.download({ id: 55, fileName: 'x', sizeBytes: 1 })).toBe(false)
    expect(h.openedUrls).toEqual([])
    expect(h.notices[0].type).toBe('error')
  })

  it('does not open a late download after the selected version changed', async () => {
    const slow = deferred()
    const h = harness({ getAttachmentDownloadUrl: vi.fn().mockReturnValueOnce(slow.promise) })
    await h.history.open(7, 3)
    await h.history.viewVersion(2)
    const pending = h.history.download({ id: 55, fileName: 'x', sizeBytes: 1 })
    h.history.backToList()
    slow.resolve('http://localhost/download/late')
    expect(await pending).toBe(false)
    expect(h.openedUrls).toEqual([])
  })

  it('back to list clears the selected version and its error', async () => {
    const h = harness()
    await h.history.open(7, 3)
    await h.history.viewVersion(2)
    h.history.backToList()
    expect(h.history.view.value).toBe('list')
    expect(h.history.selected.value).toBe(null)
    expect(h.history.selectedError.value).toBe('')
  })
})

describe('stale version deep link (D17)', () => {
  const detailFor = (extra = {}) => ({
    id: 7,
    spaceId: 1,
    title: '当前标题',
    content: '<p>当前正文</p>',
    status: 1,
    currentVersion: 3,
    revision: 2,
    canEdit: true,
    ...extra,
  })

  it('opens normally when the requested version is the current one', () => {
    const result = resolveStaleVersionOpen(detailFor({ currentVersion: 2 }), 2)
    expect(result).toEqual({ kind: 'current' })
  })

  it('opens the historical view for editors when the requested version is not current', () => {
    const result = resolveStaleVersionOpen(detailFor(), 2)
    expect(result).toEqual({ kind: 'history', requestedVersionNo: 2, currentVersionNo: 3 })
  })

  it('only tells readers that the version was updated and never requests history', () => {
    const result = resolveStaleVersionOpen(detailFor({ canEdit: false }), 2)
    expect(result).toEqual({
      kind: 'stale',
      requestedVersionNo: 2,
      currentVersionNo: 3,
      notice: KB_VERSION_STALE_NOTICE(3),
    })
    expect(resolveStaleVersionOpen(detailFor({ currentVersion: 0, canEdit: false }), 1).kind).toBe(
      'stale',
    )
  })

  it('treats a missing or malformed version parameter as no request', () => {
    expect(resolveStaleVersionOpen(detailFor(), null)).toEqual({ kind: 'current' })
    expect(resolveStaleVersionOpen(detailFor(), 0)).toEqual({ kind: 'current' })
    expect(resolveStaleVersionOpen(detailFor(), 'abc')).toEqual({ kind: 'current' })
  })

  it('recognizes a business 201 as a named version failure', () => {
    const failure = new BusinessRequestFailure('retryable', '文档版本不存在', 201)
    expect(failure.businessCode).toBe(201)
  })
})
