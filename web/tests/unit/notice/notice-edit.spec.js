import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock, confirmMock, noticeApi, insertImageMock } = vi.hoisted(() => ({
  messageMock: Object.assign(vi.fn(), { error: vi.fn(), success: vi.fn(), close: vi.fn() }),
  confirmMock: vi.fn(),
  insertImageMock: vi.fn(),
  noticeApi: {
    createNotice: vi.fn(),
    getNotice: vi.fn(),
    publishNotice: vi.fn(),
    removeNotice: vi.fn(),
    updateNotice: vi.fn(),
    withdrawNotice: vi.fn(),
    fetchNoticeImage: vi.fn(),
    uploadNoticeImage: vi.fn(),
  },
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return {
    ...actual,
    ElMessage: messageMock,
    ElMessageBox: { confirm: confirmMock, close: vi.fn() },
  }
})

vi.mock('@/notice/api', () => noticeApi)
vi.mock('@/dict/use-dict', () => ({
  useDict: () => ({
    dicts: {},
    loading: { value: false },
    loaded: { value: true },
    load: () => Promise.resolve([]),
    optionsOf: () => [],
  }),
}))

import ElementPlus from 'element-plus'
import { RouterView } from 'vue-router'
import NoticeEditPage from '@/views/config/notice/edit.vue'
import { hasPermi } from '@/permission'
import { PATHS } from '@/router/paths'
import { createTestRouter, ensureDomApis, setupSession } from '../support/harness'

ensureDomApis()

const quillStub = {
  name: 'QuillEditor',
  props: ['modelValue', 'readonly', 'showImage'],
  emits: ['update:modelValue', 'image'],
  methods: { insertImage: insertImageMock },
  template: '<div class="quill-stub" />',
}

const draftRecord = (id = 7, extra = {}) => ({
  id,
  title: '系统维护',
  type: 1,
  content: '<p>今晚维护</p>',
  status: 0,
  ...extra,
})

function editRouter() {
  return createTestRouter([
    { path: PATHS.SYSTEM_NOTICE, component: { template: '<div />' } },
    { path: '/system/notice/edit/:id?', component: NoticeEditPage },
    { path: '/', component: { template: '<div />' } },
  ])
}

async function mountEdit({ path = '/system/notice/edit/7', permissions = [] } = {}) {
  const { pinia } = setupSession({ permissions })
  const router = editRouter()
  await router.push(path)
  await router.isReady()
  const wrapper = mount(RouterView, {
    global: {
      plugins: [pinia, router, ElementPlus],
      directives: { hasPermi },
      stubs: {
        DictTag: true,
        SafeRichText: true,
        QuillEditor: quillStub,
      },
    },
  })
  await flushPromises()
  const page = wrapper.findComponent(NoticeEditPage)
  return { wrapper, page, router }
}

let wrapper

beforeEach(() => {
  vi.clearAllMocks()
  messageMock.mockReset()
  messageMock.error.mockReset()
  messageMock.success.mockReset()
  insertImageMock.mockReset()
  confirmMock.mockReset().mockResolvedValue('confirm')
  noticeApi.getNotice.mockImplementation(async (id) => ({
    code: 200,
    data: draftRecord(id),
  }))
  noticeApi.createNotice.mockResolvedValue({ code: 200, data: draftRecord(4) })
  noticeApi.updateNotice.mockResolvedValue({ code: 200, data: draftRecord(7) })
  noticeApi.publishNotice.mockResolvedValue({ code: 200, data: draftRecord(7, { status: 1 }) })
  noticeApi.withdrawNotice.mockResolvedValue({ code: 200, data: draftRecord(7, { status: 2 }) })
  noticeApi.removeNotice.mockResolvedValue({ code: 200, data: null })
  noticeApi.fetchNoticeImage.mockResolvedValue(new Blob(['png'], { type: 'image/png' }))
})

afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

describe('公告编辑页', () => {
  it('binds the publish action only to users holding the publish permission, including publish-only on drafts', async () => {
    const publishOnly = await mountEdit({
      path: '/system/notice/edit/7',
      permissions: ['system:notice:publish'],
    })
    const publishLabels = (view) => view.findAll('button').map((node) => node.text().trim())
    expect(publishLabels(publishOnly.wrapper)).toContain('发布')
    expect(publishLabels(publishOnly.wrapper)).not.toContain('保存草稿')
    publishOnly.wrapper.unmount()

    const editOnly = await mountEdit({
      path: '/system/notice/edit/7',
      permissions: ['system:notice:edit'],
    })
    expect(publishLabels(editOnly.wrapper)).not.toContain('发布')
    expect(publishLabels(editOnly.wrapper)).toContain('保存草稿')
    editOnly.wrapper.unmount()

    const newPublishOnly = await mountEdit({
      path: '/system/notice/edit',
      permissions: ['system:notice:publish'],
    })
    expect(publishLabels(newPublishOnly.wrapper)).not.toContain('发布')
    newPublishOnly.wrapper.unmount()
  })

  it('keeps publish unavailable without the publish permission even if invoked directly', async () => {
    const mounted = await mountEdit({
      path: '/system/notice/edit/7',
      permissions: ['system:notice:edit'],
    })
    await mounted.page.vm.publish()
    await flushPromises()
    expect(confirmMock).not.toHaveBeenCalled()
    expect(noticeApi.updateNotice).not.toHaveBeenCalled()
    expect(noticeApi.publishNotice).not.toHaveBeenCalled()
  })

  it('shows one upload failure message and keeps the editor content unchanged', async () => {
    const mounted = await mountEdit({
      path: '/system/notice/edit',
      permissions: ['system:notice:add', 'system:notice:edit'],
    })
    noticeApi.uploadNoticeImage.mockRejectedValueOnce(new Error('图片上传失败'))

    const file = new File(['png'], 'shot.png', { type: 'image/png' })
    await mounted.page.vm.onFileChange({ target: { files: [file], value: '' } })
    await flushPromises()

    expect(insertImageMock).not.toHaveBeenCalled()
    expect(messageMock).toHaveBeenCalledTimes(1)
    expect(messageMock).toHaveBeenCalledWith(
      expect.objectContaining({ message: '图片上传失败', type: 'error' }),
    )
    expect(mounted.page.vm.uploading).toBe(false)
  })

  it('asks for confirmation before route updates when the notice is dirty', async () => {
    const mounted = await mountEdit({
      path: '/system/notice/edit/7',
      permissions: [
        'system:notice:add',
        'system:notice:edit',
        'system:notice:remove',
        'system:notice:publish',
      ],
    })
    await mounted.wrapper.find('input[placeholder="公告标题"]').setValue('未保存的修改')
    await flushPromises()

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await mounted.router.push('/system/notice/edit/8')
    await flushPromises()
    expect(confirmMock).toHaveBeenCalledWith(
      expect.stringContaining('未保存修改'),
      expect.any(String),
      expect.objectContaining({ type: 'warning' }),
    )
    expect(mounted.router.currentRoute.value.path).toBe('/system/notice/edit/7')

    await mounted.router.push('/system/notice/edit/8')
    await flushPromises()
    expect(mounted.router.currentRoute.value.path).toBe('/system/notice/edit/8')
    expect(noticeApi.getNotice).toHaveBeenCalledWith('8')
  })
})
