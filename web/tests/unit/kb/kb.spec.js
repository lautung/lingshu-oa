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
})
