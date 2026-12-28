import { afterEach, describe, expect, it, vi } from 'vitest'
import { AxiosError } from 'axios'
import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'

import {
  KB_IMAGE_MAX_BYTES,
  canEditInSpace,
  canManageSpaceMembers,
  createKbWork,
  findTreeNode,
  flattenFolderOptions,
  roleLabel,
  spaceStatusLabel,
  visibilityLabel,
} from '@/config/kb'
import { AttachmentUploadError } from '@/utils/attachments'
import { hasPermi } from '@/permission'
import KbSpacesView from '@/views/business/kb/spaces/index.vue'
import KbWorkView from '@/views/work/kb/index.vue'
import { createTestRouter, ensureDomApis, installHttp, ok, setupSession } from '../support/harness'

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return {
    ...actual,
    ElMessage: {
      success: vi.fn(),
      warning: vi.fn(),
      error: vi.fn(),
    },
    ElMessageBox: {
      confirm: vi.fn().mockResolvedValue('confirm'),
    },
  }
})

let http = null

afterEach(() => {
  if (http) {
    http.restore()
    http = null
  }
  vi.clearAllMocks()
})

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}

const kbSpace = (id, extra = {}) => ({
  id,
  name: `空间${id}`,
  visibility: 'ALL_EDIT',
  ownerId: 1,
  status: 1,
  sortNo: id,
  myRole: 'ADMIN',
  ...extra,
})

const kbNode = (id, extra = {}) => ({
  id,
  spaceId: 1,
  parentId: 0,
  ancestors: ',0,',
  nodeType: 'DOC',
  title: `文档${id}`,
  status: 1,
  sortNo: 1,
  createdBy: 1,
  createdByName: '张三',
  updatedBy: 1,
  updatedByName: '李四',
  canEdit: true,
  canDelete: true,
  canShare: true,
  children: [],
  ...extra,
})

const kbDetail = (id, extra = {}) => ({
  ...kbNode(id),
  content: `<p>正文${id}</p>`,
  myRole: 'ADMIN',
  canWithdraw: true,
  attachments: [],
  ...extra,
})

function kbHarness(options = {}) {
  const notices = []
  const openedUrls = []
  const insertedImages = []
  const confirmations = []
  let confirmResult = true
  const adapter = {
    listSpaces: vi.fn(async () => options.spaces ?? [kbSpace(1)]),
    getTree: vi.fn(async (spaceId) => {
      if (options.tree) return options.tree(spaceId)
      return [kbNode(200, { spaceId }), kbNode(201, { spaceId })]
    }),
    searchNodes: vi.fn(async () => []),
    getDocDetail: vi.fn(async (docId) => kbDetail(docId)),
    createDoc: vi.fn(async (payload) => kbDetail(301, payload)),
    updateDoc: vi.fn(async (payload) => kbDetail(payload.id, payload)),
    publishDoc: vi.fn(async (docId) => kbDetail(docId, { status: 1 })),
    withdrawDoc: vi.fn(async (docId) => kbDetail(docId, { status: 0, canWithdraw: false })),
    removeDoc: vi.fn(async () => undefined),
    uploadKbImage: vi.fn(async () => ({ id: 9, url: '/admin/kb/images/9' })),
    uploadDocAttachment: vi.fn(async (docId, file) => ({
      id: 901,
      fileName: file?.name || 'a.txt',
      contentType: 'text/plain',
      sizeBytes: file?.size || 1,
    })),
    getDocAttachmentDownloadUrl: vi.fn(async () => 'http://localhost/download/901'),
    removeDocAttachment: vi.fn(async () => undefined),
    confirm: vi.fn(async (message, title) => {
      confirmations.push({ message, title })
      return confirmResult
    }),
    notify: vi.fn((type, message) => notices.push({ type, message })),
    openUrl: vi.fn((url) => openedUrls.push(url)),
    insertImage: vi.fn((url) => insertedImages.push(url)),
  }
  const kb = createKbWork(adapter)
  return {
    kb,
    adapter,
    notices,
    openedUrls,
    insertedImages,
    confirmations,
    setConfirm(value) {
      confirmResult = value
    },
    async ready() {
      await kb.init()
      await flushPromises()
    },
  }
}

describe('kb work controller', () => {
  it('clears the previous document detail immediately when selecting another doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.docDetail.value?.id).toBe(200)

    const slow = deferred()
    h.adapter.getDocDetail.mockReturnValueOnce(slow.promise)
    const pending = h.kb.selectNode(kbNode(201))
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.loadingDoc.value).toBe(true)

    slow.resolve(kbDetail(201))
    await pending
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.loadingDoc.value).toBe(false)
  })

  it('clears the document detail when selecting a folder', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.docDetail.value?.id).toBe(200)

    await h.kb.selectNode(kbNode(210, { nodeType: 'FOLDER', title: '目录节点' }))
    expect(h.kb.selectedNode.value?.id).toBe(210)
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.loadingDoc.value).toBe(false)
  })

  it('ignores a late detail response after switching documents', async () => {
    const h = kbHarness()
    await h.ready()
    const first = deferred()
    const second = deferred()
    h.adapter.getDocDetail.mockReturnValueOnce(first.promise).mockReturnValueOnce(second.promise)

    const loadingFirst = h.kb.selectNode(kbNode(200))
    const loadingSecond = h.kb.selectNode(kbNode(201))

    second.resolve(kbDetail(201))
    await loadingSecond
    expect(h.kb.docDetail.value?.id).toBe(201)

    first.resolve(kbDetail(200))
    await loadingFirst
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.content).toContain('201')
    expect(h.kb.loadingDoc.value).toBe(false)
  })

  it('ignores a late detail response after selecting a folder', async () => {
    const h = kbHarness()
    await h.ready()
    const slow = deferred()
    h.adapter.getDocDetail.mockReturnValueOnce(slow.promise)
    const pending = h.kb.selectNode(kbNode(200))
    await h.kb.selectNode(kbNode(210, { nodeType: 'FOLDER', title: '目录节点' }))

    slow.resolve(kbDetail(200))
    await pending
    expect(h.kb.selectedNode.value?.id).toBe(210)
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.loadingDoc.value).toBe(false)
  })

  it('ignores a late query doc response when another doc is selected', async () => {
    const h = kbHarness({ tree: () => [kbNode(200), kbNode(201), kbNode(300)] })
    const slow = deferred()
    h.adapter.getDocDetail.mockImplementation((docId) =>
      docId === 300 ? slow.promise : Promise.resolve(kbDetail(docId)),
    )
    await h.ready()

    const querying = h.kb.openDocByQuery(300)
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.docDetail.value?.id).toBe(200)

    slow.resolve(kbDetail(300))
    await querying
    expect(h.kb.selectedNode.value?.id).toBe(200)
    expect(h.kb.docDetail.value?.id).toBe(200)
  })

  it('keeps the latest query doc when an older query resolves late', async () => {
    const h = kbHarness({ tree: () => [kbNode(200), kbNode(300), kbNode(301)] })
    const older = deferred()
    const latest = deferred()
    h.adapter.getDocDetail.mockImplementation((docId) =>
      docId === 300 ? older.promise : latest.promise,
    )
    await h.ready()

    const queryingOlder = h.kb.openDocByQuery(300)
    const queryingLatest = h.kb.openDocByQuery(301)
    latest.resolve(kbDetail(301))
    await queryingLatest
    expect(h.kb.docDetail.value?.id).toBe(301)

    older.resolve(kbDetail(300))
    await queryingOlder
    expect(h.kb.selectedNode.value?.id).toBe(301)
    expect(h.kb.docDetail.value?.id).toBe(301)
  })

  it('opens a query doc in its own space and selects it in the loaded tree', async () => {
    const h = kbHarness({
      spaces: [kbSpace(1), kbSpace(2)],
      tree: (spaceId) =>
        spaceId === 2 ? [kbNode(300, { spaceId: 2 })] : [kbNode(200, { spaceId: 1 })],
    })
    h.adapter.getDocDetail.mockImplementation(async (docId) => kbDetail(docId, { spaceId: 2 }))
    await h.ready()

    await h.kb.openDocByQuery(300)
    expect(h.kb.currentSpaceId.value).toBe(2)
    expect(h.kb.selectedNode.value?.id).toBe(300)
    expect(h.kb.docDetail.value?.id).toBe(300)
  })

  it('clears the old detail and tree when switching spaces', async () => {
    const h = kbHarness({
      spaces: [kbSpace(1), kbSpace(2)],
      tree: (spaceId) =>
        spaceId === 2 ? [kbNode(220, { spaceId: 2 })] : [kbNode(200, { spaceId: 1 })],
    })
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.docDetail.value?.id).toBe(200)

    const changed = await h.kb.changeSpace(2)
    expect(changed).toBe(true)
    expect(h.kb.currentSpaceId.value).toBe(2)
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.treeNodes.value.map((node) => node.id)).toEqual([220])
  })

  it('ignores a late tree response from the previous space', async () => {
    const slow = deferred()
    const h = kbHarness({
      spaces: [kbSpace(1), kbSpace(2)],
      tree: (spaceId) =>
        spaceId === 2 ? [kbNode(220, { spaceId: 2 })] : [kbNode(200, { spaceId: 1 })],
    })
    await h.ready()
    h.adapter.getTree.mockReturnValueOnce(slow.promise)
    const reloading = h.kb.loadTree()
    await h.kb.changeSpace(2)
    slow.resolve([kbNode(999, { spaceId: 1 })])

    await reloading
    expect(h.kb.currentSpaceId.value).toBe(2)
    expect(h.kb.treeNodes.value.map((node) => node.id)).toEqual([220])
  })

  it('does not apply a late save response to a newly selected doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '已修改标题'
    const save = deferred()
    h.adapter.updateDoc.mockReturnValueOnce(save.promise)
    const saving = h.kb.submitDoc(1)

    await h.kb.selectNode(kbNode(201))
    expect(h.kb.docDetail.value?.id).toBe(201)

    save.resolve(kbDetail(200, { title: '已修改标题' }))
    await saving
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.title).toBe('文档201')
    expect(
      h.notices.some((notice) => notice.type === 'success' && notice.message === '文档已发布'),
    ).toBe(false)
  })

  it('applies a save response when the initiating doc is still selected', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '新标题'

    await h.kb.submitDoc(1)
    await flushPromises()
    expect(h.kb.docDetail.value?.title).toBe('新标题')
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.selectedNode.value?.id).toBe(200)
    expect(h.notices).toContainEqual({ type: 'success', message: '文档已发布' })
  })

  it('does not write a late publish response into the current doc', async () => {
    const h = kbHarness()
    await h.ready()
    h.adapter.getDocDetail.mockImplementation(async (docId) =>
      docId === 201 ? kbDetail(201, { status: 0 }) : kbDetail(docId),
    )
    await h.kb.selectNode(kbNode(200))
    const publish = deferred()
    h.adapter.publishDoc.mockReturnValueOnce(publish.promise)
    const pending = h.kb.publishDoc()

    await h.kb.selectNode(kbNode(201))
    expect(h.kb.docDetail.value?.status).toBe(0)

    publish.resolve(kbDetail(200, { status: 1 }))
    await pending
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.status).toBe(0)
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(
      h.notices.some((notice) => notice.type === 'success' && notice.message === '文档已发布'),
    ).toBe(false)
  })

  it('publishes the selected doc and updates the detail', async () => {
    const h = kbHarness()
    await h.ready()
    h.adapter.getDocDetail.mockImplementation(async (docId) => kbDetail(docId, { status: 0 }))
    await h.kb.selectNode(kbNode(200))

    await h.kb.publishDoc()
    expect(h.adapter.publishDoc).toHaveBeenCalledWith(200)
    expect(h.kb.docDetail.value?.status).toBe(1)
    expect(h.notices).toContainEqual({ type: 'success', message: '文档已发布' })
  })

  it('does not apply a late withdraw response to another doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    const withdraw = deferred()
    h.adapter.withdrawDoc.mockReturnValueOnce(withdraw.promise)
    const pending = h.kb.withdrawDoc()
    await flushPromises()
    expect(h.adapter.withdrawDoc).toHaveBeenCalledWith(200)

    await h.kb.selectNode(kbNode(201))
    withdraw.resolve(kbDetail(200, { status: 0 }))
    await pending
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.title).toBe('文档201')
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(
      h.notices.some((notice) => notice.type === 'success' && notice.message === '已撤回为草稿'),
    ).toBe(false)
  })

  it('does not clear the newly selected doc when a late delete completes', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    const removal = deferred()
    h.adapter.removeDoc.mockReturnValueOnce(removal.promise)
    const pending = h.kb.deleteDoc()
    await flushPromises()
    expect(h.adapter.removeDoc).toHaveBeenCalledWith(200)

    await h.kb.selectNode(kbNode(201))
    removal.resolve()
    await pending
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(
      h.notices.some((notice) => notice.type === 'success' && notice.message === '文档已删除'),
    ).toBe(false)
  })

  it('deletes the current doc and clears the selection', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))

    await h.kb.deleteDoc()
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.notices).toContainEqual({ type: 'success', message: '文档已删除' })
  })

  it('ignores a late image upload after leaving the edit session', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.content = '<p>编辑中</p>'
    const upload = deferred()
    h.adapter.uploadKbImage.mockReturnValueOnce(upload.promise)
    const pending = h.kb.uploadImage(new File(['x'], 'a.png', { type: 'image/png' }))
    expect(h.kb.uploadingImage.value).toBe(true)
    expect(h.adapter.uploadKbImage).toHaveBeenCalledWith(expect.anything(), {
      spaceId: 1,
      docId: 200,
    })

    await h.kb.selectNode(kbNode(201))
    expect(h.kb.uploadingImage.value).toBe(false)
    upload.resolve({ id: 9, url: '/admin/kb/images/9' })
    await pending
    expect(h.insertedImages).toEqual([])
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.editingDoc.value).toBe(false)
  })

  it('inserts an uploaded image into the active editor', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)

    await h.kb.uploadImage(new File(['x'], 'a.png', { type: 'image/png' }))
    expect(h.insertedImages).toEqual(['/admin/kb/images/9'])
    expect(h.kb.uploadingImage.value).toBe(false)
  })

  it('rejects an oversized image without uploading', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)

    const uploaded = await h.kb.uploadImage({ size: KB_IMAGE_MAX_BYTES + 1 })
    expect(uploaded).toBe(false)
    expect(h.adapter.uploadKbImage).not.toHaveBeenCalled()
    expect(h.notices).toContainEqual({ type: 'error', message: '图片不能超过 5MB' })
  })

  it('does not append a late attachment upload into the current doc', async () => {
    const h = kbHarness()
    await h.ready()
    h.adapter.getDocDetail.mockImplementation(async (docId) =>
      docId === 201
        ? kbDetail(201, {
            attachments: [
              { id: 702, fileName: 'b.pdf', contentType: 'application/pdf', sizeBytes: 1 },
            ],
          })
        : kbDetail(200),
    )
    await h.kb.selectNode(kbNode(200))
    const upload = deferred()
    h.adapter.uploadDocAttachment.mockReturnValueOnce(upload.promise)
    const pending = h.kb.uploadAttachment(new File(['x'], 'new.txt', { type: 'text/plain' }))
    expect(h.kb.uploadingAttachment.value).toBe(true)

    await h.kb.selectNode(kbNode(201))
    expect(h.kb.uploadingAttachment.value).toBe(false)
    upload.resolve({ id: 999, fileName: 'new.txt', contentType: 'text/plain', sizeBytes: 1 })
    await pending
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.attachments.map((att) => att.id)).toEqual([702])
    expect(h.notices.some((notice) => notice.message === '附件上传成功')).toBe(false)
  })

  it('shows a direct PUT upload failure and releases the attachment busy state', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    h.adapter.uploadDocAttachment.mockRejectedValueOnce(
      new AttachmentUploadError('附件上传失败，请重试'),
    )

    const uploaded = await h.kb.uploadAttachment(new File(['x'], 'bad.txt', { type: 'text/plain' }))

    expect(uploaded).toBe(false)
    expect(h.kb.uploadingAttachment.value).toBe(false)
    expect(h.notices).toContainEqual({ type: 'error', message: '附件上传失败，请重试' })
  })

  it('appends an uploaded attachment to the current doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))

    await h.kb.uploadAttachment(new File(['x'], 'new.txt', { type: 'text/plain' }))
    expect(h.kb.docDetail.value?.attachments).toHaveLength(1)
    expect(h.kb.docDetail.value?.attachments[0].fileName).toBe('new.txt')
    expect(h.notices).toContainEqual({ type: 'success', message: '附件上传成功' })
  })

  it('does not open a late attachment download url after switching docs', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    const download = deferred()
    h.adapter.getDocAttachmentDownloadUrl.mockReturnValueOnce(download.promise)
    const pending = h.kb.downloadAttachment({ id: 901, fileName: 'a.pdf', sizeBytes: 1 })

    await h.kb.selectNode(kbNode(201))
    download.resolve('http://localhost/download/901')
    await pending
    expect(h.openedUrls).toEqual([])
  })

  it('rejects an unsafe attachment download url with a visible prompt', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    h.adapter.getDocAttachmentDownloadUrl.mockResolvedValueOnce('javascript:alert(1)')

    const opened = await h.kb.downloadAttachment({ id: 901, fileName: 'a.pdf', sizeBytes: 1 })

    expect(opened).toBe(false)
    expect(h.openedUrls).toEqual([])
    expect(h.notices).toContainEqual({ type: 'error', message: '下载地址无效' })
  })

  it('opens the attachment download url for the current doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))

    await h.kb.downloadAttachment({ id: 901, fileName: 'a.pdf', sizeBytes: 1 })
    expect(h.openedUrls).toEqual(['http://localhost/download/901'])
  })

  it('does not remove an attachment from another doc after a late response', async () => {
    const h = kbHarness()
    await h.ready()
    h.adapter.getDocDetail.mockImplementation(async (docId) =>
      kbDetail(docId, {
        attachments: [
          {
            id: docId === 200 ? 901 : 702,
            fileName: docId === 200 ? 'a.pdf' : 'b.pdf',
            contentType: 'application/pdf',
            sizeBytes: 1,
          },
        ],
      }),
    )
    await h.kb.selectNode(kbNode(200))
    const removal = deferred()
    h.adapter.removeDocAttachment.mockReturnValueOnce(removal.promise)
    const pending = h.kb.removeAttachment({ id: 901, fileName: 'a.pdf', sizeBytes: 1 })
    await flushPromises()
    expect(h.adapter.removeDocAttachment).toHaveBeenCalledWith(200, 901)

    await h.kb.selectNode(kbNode(201))
    removal.resolve()
    await pending
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.attachments.map((att) => att.id)).toEqual([702])
    expect(h.notices.some((notice) => notice.message === '附件已移除')).toBe(false)
  })

  it('removes the attachment from the current doc', async () => {
    const h = kbHarness()
    await h.ready()
    h.adapter.getDocDetail.mockImplementation(async (docId) =>
      kbDetail(docId, {
        attachments: [{ id: 901, fileName: 'a.pdf', contentType: 'application/pdf', sizeBytes: 1 }],
      }),
    )
    await h.kb.selectNode(kbNode(200))

    await h.kb.removeAttachment({ id: 901, fileName: 'a.pdf', sizeBytes: 1 })
    expect(h.kb.docDetail.value?.attachments).toEqual([])
    expect(h.notices).toContainEqual({ type: 'success', message: '附件已移除' })
  })

  it('confirms before switching nodes with a dirty edit and keeps editing on cancel', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '未保存标题'
    expect(h.kb.isDirty.value).toBe(true)
    h.setConfirm(false)

    const cancelled = await h.kb.selectNode(kbNode(201))
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.kb.selectedNode.value?.id).toBe(200)
    expect(h.kb.docDetail.value?.id).toBe(200)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.title).toBe('未保存标题')
    expect(h.adapter.getDocDetail).toHaveBeenCalledTimes(1)

    h.setConfirm(true)
    const switched = await h.kb.selectNode(kbNode(201))
    expect(switched).toBe(true)
    expect(h.confirmations).toHaveLength(2)
    expect(h.kb.selectedNode.value?.id).toBe(201)
    expect(h.kb.docDetail.value?.id).toBe(201)
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.docForm.title).toBe('')
  })

  it('does not prompt when switching nodes with a clean edit', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)

    const switched = await h.kb.selectNode(kbNode(201))
    expect(switched).toBe(true)
    expect(h.confirmations).toEqual([])
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.docDetail.value?.id).toBe(201)
  })

  it('confirms before switching spaces with a dirty edit and keeps the doc on cancel', async () => {
    const h = kbHarness({ spaces: [kbSpace(1), kbSpace(2)] })
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.content = '<p>未保存正文</p>'
    h.setConfirm(false)

    const cancelled = await h.kb.changeSpace(2)
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.kb.currentSpaceId.value).toBe(1)
    expect(h.kb.selectedNode.value?.id).toBe(200)
    expect(h.kb.docDetail.value?.id).toBe(200)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.content).toBe('<p>未保存正文</p>')

    h.setConfirm(true)
    const changed = await h.kb.changeSpace(2)
    expect(changed).toBe(true)
    expect(h.kb.currentSpaceId.value).toBe(2)
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.docForm.content).toBe('')
  })

  it('invalidates pending detail loads and clears the selection when opening a new doc', async () => {
    const h = kbHarness()
    await h.ready()
    const slow = deferred()
    h.adapter.getDocDetail.mockReturnValueOnce(slow.promise)
    const pending = h.kb.selectNode(kbNode(200))
    expect(h.kb.selectedNode.value?.id).toBe(200)
    expect(h.kb.loadingDoc.value).toBe(true)

    await h.kb.openCreateDoc(0)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.loadingDoc.value).toBe(false)

    slow.resolve(kbDetail(200))
    await pending
    await flushPromises()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.loadingDoc.value).toBe(false)
    expect(h.kb.docLoadError.value).toBe('')
  })

  it('clears an already loaded selection and detail when opening a new doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.docDetail.value?.id).toBe(200)

    await h.kb.openCreateDoc(0)
    expect(h.kb.selectedNode.value).toBeNull()
    expect(h.kb.docDetail.value).toBeNull()
    expect(h.kb.docForm.parentId).toBe(0)
  })

  it('confirms before creating a doc with a dirty edit and keeps the form on cancel', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '改过的标题'
    h.setConfirm(false)

    const cancelled = await h.kb.openCreateDoc(0)
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.id).toBe(200)
    expect(h.kb.docForm.title).toBe('改过的标题')

    h.setConfirm(true)
    const opened = await h.kb.openCreateDoc(0)
    expect(opened).toBe(true)
    expect(h.confirmations).toHaveLength(2)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.id).toBeNull()
    expect(h.kb.docForm.title).toBe('')
    expect(h.kb.docForm.parentId).toBe(0)
  })

  it('confirms before cancelling a dirty edit and keeps editing on cancel', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.content = '<p>未保存正文</p>'
    h.setConfirm(false)

    const cancelled = await h.kb.cancelEditDoc()
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.content).toBe('<p>未保存正文</p>')

    h.setConfirm(true)
    const closed = await h.kb.cancelEditDoc()
    expect(closed).toBe(true)
    expect(h.confirmations).toHaveLength(2)
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.docForm.content).toBe('')
    expect(h.kb.docDetail.value?.id).toBe(200)
  })

  it('confirms before opening another query doc with a dirty edit', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '未保存标题'
    h.setConfirm(false)

    const cancelled = await h.kb.openDocByQuery(201)
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.kb.editingDoc.value).toBe(true)
    expect(h.kb.docForm.title).toBe('未保存标题')
    expect(h.adapter.getDocDetail).toHaveBeenCalledTimes(1)

    h.setConfirm(true)
    const opened = await h.kb.openDocByQuery(201)
    expect(opened).toBe(true)
    expect(h.kb.editingDoc.value).toBe(false)
    expect(h.kb.docDetail.value?.id).toBe(201)
  })

  it('tracks dirty state from title, content and inserted images', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    expect(h.kb.isDirty.value).toBe(false)

    h.kb.docForm.title = '新标题'
    expect(h.kb.isDirty.value).toBe(true)
    h.kb.docForm.title = '文档200'
    expect(h.kb.isDirty.value).toBe(false)

    h.kb.docForm.content = '<p>正文200</p><img src="/admin/kb/images/9">'
    expect(h.kb.isDirty.value).toBe(true)

    expect(await h.kb.cancelEditDoc()).toBe(true)
    expect(h.kb.isDirty.value).toBe(false)
  })

  it('refuses to save when the space is missing and warns explicitly', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '新标题'
    h.kb.currentSpaceId.value = undefined

    const saved = await h.kb.submitDoc(1)
    expect(saved).toBe(false)
    expect(h.adapter.updateDoc).not.toHaveBeenCalled()
    expect(h.notices).toContainEqual({ type: 'warning', message: '请先选择知识空间' })
  })

  it('refuses to save after the current space changed', async () => {
    const h = kbHarness({ spaces: [kbSpace(1), kbSpace(2)] })
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '新标题'
    h.kb.currentSpaceId.value = 2

    const saved = await h.kb.submitDoc(1)
    expect(saved).toBe(false)
    expect(h.adapter.updateDoc).not.toHaveBeenCalled()
    expect(h.notices).toContainEqual({
      type: 'warning',
      message: '当前选择已变更，请重新打开文档后再保存',
    })
  })

  it('refuses to save when the selected node no longer matches the edited doc', async () => {
    const h = kbHarness()
    await h.ready()
    await h.kb.selectNode(kbNode(200))
    expect(h.kb.startEditDoc()).toBe(true)
    h.kb.docForm.title = '新标题'
    h.kb.selectedNode.value = kbNode(201)

    const saved = await h.kb.submitDoc(1)
    expect(saved).toBe(false)
    expect(h.adapter.updateDoc).not.toHaveBeenCalled()
    expect(h.notices).toContainEqual({
      type: 'warning',
      message: '当前选择已变更，请重新打开文档后再保存',
    })
  })

  it('refuses to create a doc when the target space changed', async () => {
    const h = kbHarness({ spaces: [kbSpace(1), kbSpace(2)] })
    await h.ready()
    expect(h.kb.openCreateDoc(0)).toBeTruthy()
    await flushPromises()
    expect(h.kb.editingDoc.value).toBe(true)
    h.kb.docForm.title = '新建文档'
    h.kb.currentSpaceId.value = 2

    const saved = await h.kb.submitDoc(0)
    expect(saved).toBe(false)
    expect(h.adapter.createDoc).not.toHaveBeenCalled()
    expect(h.notices).toContainEqual({
      type: 'warning',
      message: '当前选择已变更，请重新打开文档后再保存',
    })
  })
})

describe('kb load errors', () => {
  it('exposes the spaces load error and recovers on retry', async () => {
    const h = kbHarness()
    h.adapter.listSpaces.mockRejectedValueOnce(new Error('空间加载失败'))
    await h.kb.init()
    expect(h.kb.loadingSpaces.value).toBe(false)
    expect(h.kb.spacesError.value).toBe('空间加载失败')
    expect(h.kb.spaces.value).toEqual([])

    await h.kb.loadSpaces()
    expect(h.kb.spacesError.value).toBe('')
    expect(h.kb.spaces.value.map((space) => space.id)).toEqual([1])
    expect(h.adapter.getTree).toHaveBeenCalledWith(1)
  })

  it('exposes the tree load error and recovers on retry', async () => {
    const h = kbHarness()
    h.adapter.getTree.mockRejectedValueOnce(new Error('目录加载失败'))
    await h.kb.init()
    expect(h.kb.treeError.value).toBe('目录加载失败')
    expect(h.kb.treeNodes.value).toEqual([])

    await h.kb.loadTree()
    expect(h.kb.treeError.value).toBe('')
    expect(h.kb.treeNodes.value.map((node) => node.id)).toEqual([200, 201])
  })

  it('ignores a late tree failure from the previous space', async () => {
    const slow = deferred()
    const h = kbHarness({
      spaces: [kbSpace(1), kbSpace(2)],
      tree: (spaceId) =>
        spaceId === 2 ? [kbNode(220, { spaceId: 2 })] : [kbNode(200, { spaceId: 1 })],
    })
    await h.ready()
    h.adapter.getTree.mockReturnValueOnce(slow.promise)
    const reloading = h.kb.loadTree()
    await h.kb.changeSpace(2)
    slow.reject(new Error('旧空间目录失败'))
    await reloading
    expect(h.kb.currentSpaceId.value).toBe(2)
    expect(h.kb.treeError.value).toBe('')
    expect(h.kb.treeNodes.value.map((node) => node.id)).toEqual([220])
  })
})

describe('kb config helpers', () => {
  it('maps visibility, space status and role labels', () => {
    expect(visibilityLabel('ALL_READ')).toBe('全员只读')
    expect(visibilityLabel('ALL_EDIT')).toBe('全员可编辑')
    expect(visibilityLabel('RESTRICTED')).toBe('指定范围')
    expect(visibilityLabel('PRIVATE')).toBe('私有空间')

    expect(spaceStatusLabel(1)).toBe('正常')
    expect(spaceStatusLabel(0)).toBe('已归档')

    expect(roleLabel('ADMIN')).toBe('管理员')
    expect(roleLabel(null)).toBe('单篇分享')
  })

  it('evaluates space edit and member management capabilities', () => {
    expect(canEditInSpace({ status: 1, myRole: 'EDIT' })).toBe(true)
    expect(canEditInSpace({ status: 1, myRole: 'READ' })).toBe(false)
    expect(canEditInSpace({ status: 0, myRole: 'ADMIN' })).toBe(false)
    expect(canManageSpaceMembers({ status: 0, myRole: 'ADMIN' })).toBe(true)
    expect(canManageSpaceMembers({ status: 1, myRole: 'EDIT' })).toBe(false)
  })

  it('flattens folder options excluding target node and its subtree', () => {
    const tree = [
      {
        id: 10,
        spaceId: 1,
        parentId: 0,
        ancestors: ',0,',
        nodeType: 'FOLDER',
        title: '研发部',
        status: 1,
        sortNo: 1,
        createdBy: 1,
        updatedBy: 1,
        canEdit: true,
        canDelete: true,
        canShare: false,
        children: [
          {
            id: 11,
            spaceId: 1,
            parentId: 10,
            ancestors: ',0,10,',
            nodeType: 'FOLDER',
            title: '子目录',
            status: 1,
            sortNo: 1,
            createdBy: 1,
            updatedBy: 1,
            canEdit: true,
            canDelete: true,
            canShare: false,
            children: [],
          },
          {
            id: 12,
            spaceId: 1,
            parentId: 10,
            ancestors: ',0,10,',
            nodeType: 'DOC',
            title: '规范文档',
            status: 1,
            sortNo: 2,
            createdBy: 1,
            updatedBy: 1,
            canEdit: true,
            canDelete: true,
            canShare: true,
            children: [],
          },
        ],
      },
      {
        id: 20,
        spaceId: 1,
        parentId: 0,
        ancestors: ',0,',
        nodeType: 'FOLDER',
        title: '产品部',
        status: 1,
        sortNo: 2,
        createdBy: 1,
        updatedBy: 1,
        canEdit: true,
        canDelete: true,
        canShare: false,
        children: [],
      },
    ]

    const opts = flattenFolderOptions(tree, 10)
    expect(opts.map((o) => o.id)).toEqual([0, 20])
    expect(findTreeNode(tree, 11)?.title).toBe('子目录')
  })
})

describe('kb views', () => {
  it('mounts backoffice spaces view and renders loaded spaces', async () => {
    ensureDomApis()
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/spaces')) {
        return ok([
          {
            id: 1,
            name: '工程知识库',
            description: '架构与规范',
            visibility: 'ALL_READ',
            ownerId: 1,
            ownerName: '管理员',
            status: 1,
            sortNo: 1,
            empty: true,
          },
        ])
      }
      return ok([])
    })

    const { pinia } = setupSession({
      permissions: ['kb:space:add', 'kb:space:edit', 'kb:space:archive', 'kb:space:remove'],
    })
    const router = createTestRouter([{ path: '/business/kb/spaces', component: KbSpacesView }])
    await router.push('/business/kb/spaces')
    await router.isReady()

    const wrapper = mount(KbSpacesView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.text()).toContain('知识空间管理')
    expect(wrapper.text()).toContain('工程知识库')
    expect(wrapper.text()).toContain('全员只读')
  })

  it('mounts work kb view, loads space tree and shows admin member button', async () => {
    ensureDomApis()
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([
          {
            id: 1,
            name: '研发百科',
            visibility: 'RESTRICTED',
            ownerId: 1,
            status: 1,
            sortNo: 1,
            myRole: 'ADMIN',
          },
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([
          {
            id: 100,
            spaceId: 1,
            parentId: 0,
            ancestors: ',0,',
            nodeType: 'FOLDER',
            title: '后端架构',
            status: 1,
            sortNo: 1,
            createdBy: 1,
            createdByName: '管理员',
            updatedBy: 1,
            updatedByName: '管理员',
            canEdit: true,
            canDelete: true,
            canShare: false,
            children: [],
          },
        ])
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.text()).toContain('空间成员与权限')
    expect(wrapper.text()).toContain('后端架构')
  })

  it('loads doc detail with SafeRichText & attachments, creates draft, and confirms delete', async () => {
    ensureDomApis()
    const requests = []
    http = installHttp((config) => {
      requests.push({ method: config.method, url: config.url, data: config.data })
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([
          {
            id: 1,
            name: '研发百科',
            visibility: 'ALL_EDIT',
            ownerId: 1,
            status: 1,
            sortNo: 1,
            myRole: 'ADMIN',
          },
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([
          {
            id: 200,
            spaceId: 1,
            parentId: 0,
            ancestors: ',0,',
            nodeType: 'DOC',
            title: '接口规范',
            status: 1,
            sortNo: 1,
            createdBy: 1,
            createdByName: '张三',
            updatedBy: 2,
            updatedByName: '李四',
            canEdit: true,
            canDelete: true,
            canShare: true,
            children: [],
          },
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/docs/200') && config.method === 'get') {
        return ok({
          id: 200,
          spaceId: 1,
          parentId: 0,
          ancestors: ',0,',
          nodeType: 'DOC',
          title: '接口规范',
          content: '<p>正文内容</p>',
          status: 1,
          sortNo: 1,
          createdBy: 1,
          createdByName: '张三',
          updatedBy: 2,
          updatedByName: '李四',
          publishTime: '2026-12-08 10:00:00',
          updateTime: '2026-12-08 10:05:00',
          myRole: 'ADMIN',
          canEdit: true,
          canDelete: true,
          canShare: true,
          canWithdraw: true,
          attachments: [
            { id: 901, fileName: 'spec.pdf', contentType: 'application/pdf', sizeBytes: 2048 },
          ],
        })
      }
      if (config.url?.endsWith('/admin/kb/work/docs') && config.method === 'post') {
        const body = typeof config.data === 'string' ? JSON.parse(config.data) : config.data
        return ok({
          id: 201,
          spaceId: 1,
          parentId: 0,
          ancestors: ',0,',
          nodeType: 'DOC',
          title: body.title,
          content: body.content,
          status: body.status,
          sortNo: 0,
          createdBy: 1,
          createdByName: '张三',
          updatedBy: 1,
          updatedByName: '张三',
          myRole: 'ADMIN',
          canEdit: true,
          canDelete: true,
          canShare: true,
          canWithdraw: false,
          attachments: [],
        })
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    // 1. 点击文档节点读取详情
    await wrapper.find('.el-tree-node__content').trigger('click')
    await flushPromises()
    await nextTick()

    expect(wrapper.text()).toContain('正文内容')
    expect(wrapper.text()).toContain('李四')
    expect(wrapper.text()).toContain('spec.pdf')
    expect(wrapper.text()).toContain('2.0 KB')
    expect(wrapper.text()).toContain('撤回为草稿')

    // 2. 删除文档走二次确认
    const deleteBtn = wrapper.findAll('button').find((b) => b.text().includes('删除文档'))
    expect(deleteBtn).toBeTruthy()
    await deleteBtn.trigger('click')
    await flushPromises()
    expect(
      requests.some((r) => r.method === 'delete' && r.url?.endsWith('/admin/kb/work/docs/200')),
    ).toBe(true)

    // 3. 新建文档草稿
    const newDocBtn = wrapper.findAll('button').find((b) => b.text().includes('+ 新建文档'))
    expect(newDocBtn).toBeTruthy()
    await newDocBtn.trigger('click')
    await nextTick()

    const titleInput = wrapper.find('input[placeholder="请输入文档标题"]')
    await titleInput.setValue('新草稿')
    const saveDraftBtn = wrapper.findAll('button').find((b) => b.text().includes('保存草稿'))
    expect(saveDraftBtn).toBeTruthy()
    await saveDraftBtn.trigger('click')
    await flushPromises()

    const postDoc = requests.find(
      (r) => r.method === 'post' && r.url?.endsWith('/admin/kb/work/docs'),
    )
    expect(postDoc).toBeTruthy()
    const payload = typeof postDoc.data === 'string' ? JSON.parse(postDoc.data) : postDoc.data
    expect(payload.title).toBe('新草稿')
    expect(payload.status).toBe(0)
  })

  it('auto-loads document and space when ?docId= is present in route query', async () => {
    ensureDomApis()
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([
          {
            id: 1,
            name: '公共空间',
            visibility: 'ALL_READ',
            ownerId: 1,
            status: 1,
            sortNo: 1,
            myRole: 'READ',
          },
          {
            id: 2,
            name: '项目空间',
            visibility: 'RESTRICTED',
            ownerId: 1,
            status: 1,
            sortNo: 2,
            myRole: 'EDIT',
          },
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/docs/300') && config.method === 'get') {
        return ok({
          id: 300,
          spaceId: 2,
          parentId: 0,
          ancestors: ',0,',
          nodeType: 'DOC',
          title: '会议纪要关联文档',
          content: '<p>纪要正文内容</p>',
          status: 1,
          sortNo: 1,
          createdBy: 1,
          createdByName: '张三',
          updatedBy: 1,
          updatedByName: '张三',
          myRole: 'EDIT',
          canEdit: true,
          canDelete: true,
          canShare: false,
          canWithdraw: true,
          attachments: [],
        })
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/2/tree')) {
        return ok([
          {
            id: 300,
            spaceId: 2,
            parentId: 0,
            ancestors: ',0,',
            nodeType: 'DOC',
            title: '会议纪要关联文档',
            status: 1,
            sortNo: 1,
            createdBy: 1,
            updatedBy: 1,
            canEdit: true,
            canDelete: true,
            canShare: false,
            children: [],
          },
        ])
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb?docId=300')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.text()).toContain('会议纪要关联文档')
    expect(wrapper.text()).toContain('纪要正文内容')
  })

  it('shows clear prompt when ?docId= is unauthorized or missing without breaking space load', async () => {
    ensureDomApis()
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([
          {
            id: 1,
            name: '公共空间',
            visibility: 'ALL_READ',
            ownerId: 1,
            status: 1,
            sortNo: 1,
            myRole: 'READ',
          },
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([])
      }
      if (config.url?.endsWith('/admin/kb/work/docs/999') && config.method === 'get') {
        return { code: 205, message: '没有操作权限', data: null }
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb?docId=999')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.text()).toContain('没有操作权限')
    expect(wrapper.text()).toContain('公共空间')
  })

  it('clears the old detail immediately and ignores a late response when switching docs', async () => {
    ensureDomApis()
    const slowSecond = deferred()
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([kbSpace(1)])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([
          kbNode(200, { title: '接口规范' }),
          kbNode(201, { title: '发布流程' }),
          kbNode(202, { title: '部署手册' }),
        ])
      }
      if (config.url?.endsWith('/admin/kb/work/docs/200') && config.method === 'get') {
        return ok(
          kbDetail(200, {
            title: '接口规范',
            content: '<p>旧文档正文</p>',
            attachments: [
              { id: 901, fileName: 'old.pdf', contentType: 'application/pdf', sizeBytes: 10 },
            ],
          }),
        )
      }
      if (config.url?.endsWith('/admin/kb/work/docs/201') && config.method === 'get') {
        return slowSecond.promise
      }
      if (config.url?.endsWith('/admin/kb/work/docs/202') && config.method === 'get') {
        return ok(
          kbDetail(202, {
            title: '部署手册',
            content: '<p>新文档正文</p>',
          }),
        )
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    const nodes = wrapper.findAll('.el-tree-node__content')
    expect(nodes.length).toBe(3)

    await nodes[0].trigger('click')
    await flushPromises()
    await nextTick()
    expect(wrapper.text()).toContain('旧文档正文')
    expect(wrapper.text()).toContain('old.pdf')

    await nodes[1].trigger('click')
    await nextTick()
    expect(wrapper.text()).not.toContain('旧文档正文')
    expect(wrapper.text()).not.toContain('old.pdf')

    await nodes[2].trigger('click')
    await flushPromises()
    await nextTick()
    expect(wrapper.text()).toContain('新文档正文')

    slowSecond.resolve(ok(kbDetail(201, { title: '发布流程', content: '<p>迟到正文</p>' })))
    await flushPromises()
    await nextTick()
    expect(wrapper.text()).toContain('新文档正文')
    expect(wrapper.text()).not.toContain('迟到正文')
  })

  it('asks for confirmation before leaving a dirty edit and keeps the form on cancel', async () => {
    ensureDomApis()
    const requests = []
    http = installHttp((config) => {
      requests.push({ method: config.method, url: config.url })
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([kbSpace(1)])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([kbNode(200, { title: '接口规范' }), kbNode(201, { title: '发布流程' })])
      }
      if (config.url?.endsWith('/admin/kb/work/docs/200') && config.method === 'get') {
        return ok(
          kbDetail(200, {
            title: '接口规范',
            content: '<p>旧文档正文</p>',
          }),
        )
      }
      if (config.url?.endsWith('/admin/kb/work/docs/201') && config.method === 'get') {
        return ok(
          kbDetail(201, {
            title: '发布流程',
            content: '<p>新文档正文</p>',
          }),
        )
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    const nodes = wrapper.findAll('.el-tree-node__content')
    await nodes[0].trigger('click')
    await flushPromises()
    await nextTick()

    const editButton = wrapper.findAll('button').find((button) => button.text() === '编辑')
    expect(editButton).toBeTruthy()
    await editButton.trigger('click')
    await nextTick()

    const titleInput = wrapper.find('input[placeholder="请输入文档标题"]')
    expect(titleInput.exists()).toBe(true)
    await titleInput.setValue('改过的标题')
    await nextTick()

    ElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await nodes[1].trigger('click')
    await flushPromises()
    await nextTick()

    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(1)
    expect(requests.some((request) => request.url?.endsWith('/admin/kb/work/docs/201'))).toBe(false)
    expect(wrapper.find('input[placeholder="请输入文档标题"]').element.value).toBe('改过的标题')

    await nodes[1].trigger('click')
    await flushPromises()
    await nextTick()
    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(2)
    expect(requests.some((request) => request.url?.endsWith('/admin/kb/work/docs/201'))).toBe(true)
    expect(wrapper.text()).toContain('新文档正文')
  })

  it('shows a spaces error with retry instead of an empty state', async () => {
    ensureDomApis()
    let failing = true
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        if (failing) throw new AxiosError('空间加载失败')
        return ok([kbSpace(1)])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        return ok([kbNode(200, { title: '接口规范' })])
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.find('.list-load-error').exists()).toBe(true)
    expect(wrapper.text()).toContain('空间加载失败')
    expect(wrapper.text()).not.toContain('暂无有权限的知识空间')

    failing = false
    await wrapper.find('.list-load-error button').trigger('click')
    await flushPromises()
    await nextTick()
    await flushPromises()
    expect(wrapper.find('.list-load-error').exists()).toBe(false)
    expect(wrapper.text()).toContain('空间1')
  })

  it('shows a tree error with retry and recovers', async () => {
    ensureDomApis()
    let failing = true
    http = installHttp((config) => {
      if (config.url?.endsWith('/admin/kb/work/spaces')) {
        return ok([kbSpace(1)])
      }
      if (config.url?.endsWith('/admin/kb/work/spaces/1/tree')) {
        if (failing) throw new AxiosError('目录加载失败')
        return ok([kbNode(200, { title: '接口规范' })])
      }
      return ok([])
    })

    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/work/kb', component: KbWorkView }])
    await router.push('/work/kb')
    await router.isReady()

    const wrapper = mount(KbWorkView, {
      global: {
        plugins: [pinia, router, ElementPlus],
        directives: { loading: {}, hasPermi },
      },
    })
    await flushPromises()
    await nextTick()
    await flushPromises()

    expect(wrapper.find('.kb-tree-body .list-load-error').exists()).toBe(true)
    expect(wrapper.find('.kb-tree-body .list-load-error').text()).toContain('目录加载失败')

    failing = false
    await wrapper.find('.kb-tree-body .list-load-error button').trigger('click')
    await flushPromises()
    await nextTick()
    await flushPromises()
    expect(wrapper.find('.kb-tree-body .list-load-error').exists()).toBe(false)
    expect(wrapper.text()).toContain('接口规范')
  })
})
