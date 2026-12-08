import { afterEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'

import {
  canEditInSpace,
  canManageSpaceMembers,
  findTreeNode,
  flattenFolderOptions,
  roleLabel,
  spaceStatusLabel,
  visibilityLabel,
} from '@/config/kb'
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
})
