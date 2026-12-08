import { test, expect } from '@playwright/test'

import { randomToken } from '../e2e-stack/helpers/stack'
import { ADMIN, ALICE, Api, BOB, expectCode, expectCodeAndMessage, unique } from './helpers/api'
import { apiBaseURL } from './helpers/env'

/**
 * L 文档知识库（#395，ADR 0081）：知识空间、目录树、文档读写、富文本消毒、内嵌图片、
 * 文末业务附件（kb.doc）与日程纪要松耦合跳转的接口契约。
 *
 * 造数全部用 `unique()`/`randomToken()` 命名，并在测试末尾清理，保证可重复执行。
 */

interface SpaceRecord {
  id: number
  name: string
  description?: string | null
  visibility: 'ALL_READ' | 'ALL_EDIT' | 'RESTRICTED' | 'PRIVATE'
  ownerId: number
  status: number
  sortNo: number
  myRole?: 'READ' | 'EDIT' | 'ADMIN' | null
}

interface TreeNodeRecord {
  id: number
  spaceId: number
  parentId: number
  ancestors: string
  nodeType: 'FOLDER' | 'DOC'
  title: string
  status: number
  sortNo: number
  createdBy: number
  canEdit?: boolean
  canDelete?: boolean
  canShare?: boolean
  children: TreeNodeRecord[]
}

interface DocAttachmentRecord {
  id: number
  fileName: string
  contentType: string
  sizeBytes: number
}

interface DocDetailRecord {
  id: number
  spaceId: number
  parentId: number
  ancestors: string
  nodeType: 'DOC'
  title: string
  content: string
  status: number
  sortNo: number
  createdBy: number
  myRole?: 'READ' | 'EDIT' | 'ADMIN' | null
  canEdit?: boolean
  canDelete?: boolean
  canShare?: boolean
  canWithdraw?: boolean
  attachments: DocAttachmentRecord[]
}

interface MemberRecord {
  id: number
  targetType: 'USER' | 'DEPT'
  targetId: number
  role: 'READ' | 'EDIT' | 'ADMIN'
}

interface UserRefRecord {
  id: number
  username: string
  name?: string
}

async function resolveDemoUserIds(api: Api): Promise<{ adminId: number; aliceId: number }> {
  const page = await api.call<{ records: UserRefRecord[] }>(
    ADMIN,
    'get',
    '/admin/system/sysUser/1/100',
  )
  const adminUser = page.records.find((u) => u.username === 'admin')
  const aliceUser = page.records.find((u) => u.username === 'alice')
  if (!adminUser || !aliceUser) {
    throw new Error('缺少演示用户 admin 或 alice')
  }
  return { adminId: adminUser.id, aliceId: aliceUser.id }
}

interface DeptRefRecord {
  id: number
  name: string
}

interface UploadRequestResult {
  id?: number
  attachmentId?: number
  uploadUrl: string
}

const PNG_BYTES = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64',
)

function findNodeInTree(nodes: TreeNodeRecord[], id: number): TreeNodeRecord | null {
  for (const node of nodes) {
    if (node.id === id) return node
    const found = findNodeInTree(node.children || [], id)
    if (found) return found
  }
  return null
}

async function cleanupSpace(api: Api, spaceId: number): Promise<void> {
  const token = await api.token(ADMIN)
  await api.raw('post', `/admin/kb/spaces/${spaceId}/status/1`, { token })
  for (let round = 0; round < 10; round += 1) {
    const treeRes = await api.raw<TreeNodeRecord[]>(
      'get',
      `/admin/kb/work/spaces/${spaceId}/tree`,
      {
        token,
      },
    )
    if (treeRes.body.code !== 200 || !treeRes.body.data || treeRes.body.data.length === 0) {
      break
    }
    const leaves: TreeNodeRecord[] = []
    const walk = (nodes: TreeNodeRecord[]) => {
      for (const n of nodes) {
        if (!n.children || n.children.length === 0) {
          leaves.push(n)
        } else {
          walk(n.children)
        }
      }
    }
    walk(treeRes.body.data)
    if (leaves.length === 0) break
    for (const leaf of leaves) {
      if (leaf.nodeType === 'DOC') {
        await api.raw('delete', `/admin/kb/work/docs/${leaf.id}`, { token })
      } else {
        await api.raw('delete', `/admin/kb/work/folders/${leaf.id}`, { token })
      }
    }
  }
  await api.raw('delete', `/admin/kb/spaces/remove/${spaceId}`, { token })
}

async function uploadDocAttachmentViaPresign(
  api: Api,
  user: string,
  docId: number,
  fileName: string,
  payload = Buffer.from(`kb-attachment-${randomToken()}`),
): Promise<number> {
  const grant = await api.call<UploadRequestResult>(user, 'post', '/admin/attachments/uploads', {
    businessType: 'kb.doc',
    businessId: docId,
    fileName,
    contentType: 'text/plain',
    sizeBytes: payload.length,
  })
  const attachmentId = grant.attachmentId ?? grant.id!
  const { uploadUrl } = grant

  await api.putObject(uploadUrl, { 'Content-Type': 'text/plain' }, payload)

  await api.call(user, 'post', `/admin/attachments/${attachmentId}/complete`)
  return attachmentId
}

test.describe('L 文档知识库 API 回归（#395）', () => {
  test('演示种子幂等就绪：公共空间目录文档与受限空间草稿隔离/单篇分享可见', async ({ request }) => {
    const api = new Api(request)
    const aliceToken = await api.token(ALICE)

    const adminSpaces = await api.call<SpaceRecord[]>(ADMIN, 'get', '/admin/kb/work/spaces')
    const publicSpace = adminSpaces.find((s) => s.name === '团队公共空间')
    const restrictedSpace = adminSpaces.find((s) => s.name === '研发项目空间')
    expect(publicSpace).toBeTruthy()
    expect(restrictedSpace).toBeTruthy()
    expect(publicSpace!.visibility).toBe('ALL_READ')
    expect(restrictedSpace!.visibility).toBe('RESTRICTED')

    const publicTree = await api.call<TreeNodeRecord[]>(
      ALICE,
      'get',
      `/admin/kb/work/spaces/${publicSpace!.id}/tree`,
    )
    expect(publicTree.some((n) => n.nodeType === 'FOLDER' && n.title === '入职指南')).toBe(true)
    expect(publicTree.some((n) => n.nodeType === 'FOLDER' && n.title === '制度规范')).toBe(true)

    const adminRestrictedTree = await api.call<TreeNodeRecord[]>(
      ADMIN,
      'get',
      `/admin/kb/work/spaces/${restrictedSpace!.id}/tree`,
    )
    const aliceRestrictedTree = await api.call<TreeNodeRecord[]>(
      ALICE,
      'get',
      `/admin/kb/work/spaces/${restrictedSpace!.id}/tree`,
    )
    const draftNode = adminRestrictedTree.find((n) => n.title === '项目周报草稿')
    expect(draftNode).toBeTruthy()
    expect(aliceRestrictedTree.some((n) => n.title === '项目周报草稿')).toBe(false)
    expect(aliceRestrictedTree.some((n) => n.title === '项目里程碑与接口约定')).toBe(true)

    const sharedDocNode = aliceRestrictedTree.find((n) => n.title === '项目里程碑与接口约定')!
    const aliceSharedDetail = await api.call<DocDetailRecord>(
      ALICE,
      'get',
      `/admin/kb/work/docs/${sharedDocNode.id}`,
    )
    expect(aliceSharedDetail.myRole).toBe('EDIT')
    expect(aliceSharedDetail.canEdit).toBe(true)

    // alice 直接 GET admin 的草稿被 205 拦截
    expectCode(
      (await api.raw('get', `/admin/kb/work/docs/${draftNode!.id}`, { token: aliceToken })).body,
      205,
    )
  })

  test('空间 CRUD、归档只读、非空禁删与 205/201 门禁', async ({ request }) => {
    const api = new Api(request)
    const adminToken = await api.token(ADMIN)
    const aliceToken = await api.token(ALICE)

    // 普通用户无权调用后台空间管理接口（205）
    expectCode((await api.raw('get', '/admin/kb/spaces', { token: aliceToken })).body, 205)
    expectCode(
      (
        await api.raw('post', '/admin/kb/spaces/save', {
          token: aliceToken,
          data: {
            name: unique('forbidden'),
            visibility: 'ALL_READ',
            adminUserIds: [1],
          },
        })
      ).body,
      205,
    )

    // 未指定管理员 -> 201
    expectCodeAndMessage(
      (
        await api.raw('post', '/admin/kb/spaces/save', {
          token: adminToken,
          data: {
            name: unique('no-admin'),
            visibility: 'ALL_READ',
            adminUserIds: [],
          },
        })
      ).body,
      201,
      '请至少指定一名空间管理员',
    )

    const { adminId } = await resolveDemoUserIds(api)

    const spaceName = unique('api-space')
    const created = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: spaceName,
      description: '测试空间',
      visibility: 'ALL_READ',
      sortNo: 10,
      adminUserIds: [adminId],
    })
    expect(created.id).toBeGreaterThan(0)

    try {
      // 更新空间名称
      const updatedName = `${spaceName}-upd`
      const updated = await api.call<SpaceRecord>(ADMIN, 'put', '/admin/kb/spaces/update', {
        id: created.id,
        name: updatedName,
        description: '更新描述',
        visibility: 'ALL_READ',
        sortNo: 11,
      })
      expect(updated.name).toBe(updatedName)

      // 建一篇文档，校验非空禁删
      const doc = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: created.id,
        parentId: 0,
        title: unique('non-empty-doc'),
        content: '<p>hello</p>',
        status: 1,
        sortNo: 1,
      })
      expectCodeAndMessage(
        (await api.raw('delete', `/admin/kb/spaces/remove/${created.id}`, { token: adminToken }))
          .body,
        201,
        '空间内仍有目录或文档，无法删除',
      )

      // 归档空间 -> 办事端读仍可用，写操作 201 拒绝
      await api.call(ADMIN, 'post', `/admin/kb/spaces/${created.id}/status/0`)
      await api.call<DocDetailRecord>(ADMIN, 'get', `/admin/kb/work/docs/${doc.id}`)
      expectCodeAndMessage(
        (
          await api.raw('post', '/admin/kb/work/folders', {
            token: adminToken,
            data: {
              spaceId: created.id,
              parentId: 0,
              title: '归档禁建目录',
              sortNo: 1,
            },
          })
        ).body,
        201,
        '归档',
      )

      // 恢复空间
      await api.call(ADMIN, 'post', `/admin/kb/spaces/${created.id}/status/1`)
    } finally {
      await cleanupSpace(api, created.id)
    }
  })

  test('四档可见性、部门协作者、草稿隔离与单篇扩权分享', async ({ request }) => {
    const api = new Api(request)
    const aliceToken = await api.token(ALICE)
    const bobToken = await api.token(BOB)

    const { adminId, aliceId } = await resolveDemoUserIds(api)
    const depts = await api.call<DeptRefRecord[]>(ADMIN, 'get', '/admin/kb/work/depts')
    const demoDept = depts.find((d) => d.name === '演示部门')!
    expect(demoDept).toBeTruthy()

    // 1. PRIVATE 空间：只有 owner 可见；单篇分享给 alice 后 alice 可读不可见空间内其他文档
    const privateSpace = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: unique('private-space'),
      visibility: 'PRIVATE',
      adminUserIds: [adminId],
    })

    // 2. RESTRICTED 空间：部门协作者（演示部门 READ）+ 草稿隔离
    const restrictedSpace = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: unique('restricted-space'),
      visibility: 'RESTRICTED',
      adminUserIds: [adminId],
    })

    try {
      const privDocShared = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: privateSpace.id,
        parentId: 0,
        title: unique('priv-shared'),
        content: '<p>shared</p>',
        status: 1,
      })
      const privDocSecret = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: privateSpace.id,
        parentId: 0,
        title: unique('priv-secret'),
        content: '<p>secret</p>',
        status: 1,
      })

      // 分享前 alice 无法访问私有空间文档
      expectCode(
        (await api.raw('get', `/admin/kb/work/docs/${privDocShared.id}`, { token: aliceToken }))
          .body,
        205,
      )

      // 单篇扩权给 alice EDIT
      await api.call<MemberRecord>(
        ADMIN,
        'put',
        `/admin/kb/work/docs/${privDocShared.id}/members`,
        {
          targetType: 'USER',
          targetId: aliceId,
          role: 'EDIT',
        },
      )
      const alicePrivDetail = await api.call<DocDetailRecord>(
        ALICE,
        'get',
        `/admin/kb/work/docs/${privDocShared.id}`,
      )
      expect(alicePrivDetail.canEdit).toBe(true)
      // 空间内另一篇未分享的文档仍然 205
      expectCode(
        (await api.raw('get', `/admin/kb/work/docs/${privDocSecret.id}`, { token: aliceToken }))
          .body,
        205,
      )

      // RESTRICTED 空间添加部门协作者（演示部门 READ）
      await api.call<MemberRecord>(
        ADMIN,
        'put',
        `/admin/kb/work/spaces/${restrictedSpace.id}/members`,
        {
          targetType: 'DEPT',
          targetId: demoDept.id,
          role: 'READ',
        },
      )
      const draftDoc = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: restrictedSpace.id,
        parentId: 0,
        title: unique('draft-isolated'),
        content: '<p>draft</p>',
        status: 0,
      })
      // bob 在演示部门但看不到 admin 的草稿
      expectCode(
        (await api.raw('get', `/admin/kb/work/docs/${draftDoc.id}`, { token: bobToken })).body,
        205,
      )
      // 发布后 bob 可读，但因空间角色是 READ 不可改
      await api.call(ADMIN, 'post', `/admin/kb/work/docs/${draftDoc.id}/publish`)
      const bobRead = await api.call<DocDetailRecord>(
        BOB,
        'get',
        `/admin/kb/work/docs/${draftDoc.id}`,
      )
      expect(bobRead.canEdit).toBe(false)
      expectCode(
        (
          await api.raw('put', '/admin/kb/work/docs', {
            token: bobToken,
            data: { id: draftDoc.id, title: 'tamper', content: '<p>x</p>' },
          })
        ).body,
        205,
      )
    } finally {
      await cleanupSpace(api, privateSpace.id)
      await cleanupSpace(api, restrictedSpace.id)
    }
  })

  test('目录树 8 级深度上限、移动防环、子树 ancestors 更新与非空禁删', async ({ request }) => {
    const api = new Api(request)
    const adminToken = await api.token(ADMIN)
    const { adminId } = await resolveDemoUserIds(api)

    const space = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: unique('tree-space'),
      visibility: 'ALL_EDIT',
      adminUserIds: [adminId],
    })

    try {
      // 建到第 8 级目录
      let parentId = 0
      const folderIds: number[] = []
      for (let level = 1; level <= 8; level += 1) {
        const folder = await api.call<TreeNodeRecord>(ADMIN, 'post', '/admin/kb/work/folders', {
          spaceId: space.id,
          parentId,
          title: `L${level}`,
          sortNo: level,
        })
        folderIds.push(folder.id)
        parentId = folder.id
      }

      // 第 9 级目录被拒绝
      expectCodeAndMessage(
        (
          await api.raw('post', '/admin/kb/work/folders', {
            token: adminToken,
            data: { spaceId: space.id, parentId, title: 'L9', sortNo: 1 },
          })
        ).body,
        201,
        '目录树深度不能超过 8 级',
      )

      // 移动到自身 -> 201；移动到子目录 -> 201
      expectCodeAndMessage(
        (
          await api.raw('put', `/admin/kb/work/nodes/${folderIds[0]}/move`, {
            token: adminToken,
            data: { targetParentId: folderIds[0], sortNo: 0 },
          })
        ).body,
        201,
        '不能将节点移动到自身下',
      )
      expectCodeAndMessage(
        (
          await api.raw('put', `/admin/kb/work/nodes/${folderIds[0]}/move`, {
            token: adminToken,
            data: { targetParentId: folderIds[2], sortNo: 0 },
          })
        ).body,
        201,
        '不能将目录移动到自身或子目录下',
      )

      // 非空目录禁删
      expectCodeAndMessage(
        (await api.raw('delete', `/admin/kb/work/folders/${folderIds[0]}`, { token: adminToken }))
          .body,
        201,
        '目录下仍有子节点，无法删除',
      )

      // 合法移动：把 L7 移到根下（L7+L8 深度=2）
      const moved = await api.call<TreeNodeRecord>(
        ADMIN,
        'put',
        `/admin/kb/work/nodes/${folderIds[6]}/move`,
        { targetParentId: 0, sortNo: 2 },
      )
      expect(moved.parentId).toBe(0)
      expect(moved.ancestors).toBe(',0,')

      const tree = await api.call<TreeNodeRecord[]>(
        ADMIN,
        'get',
        `/admin/kb/work/spaces/${space.id}/tree`,
      )
      const l8Node = findNodeInTree(tree, folderIds[7])
      expect(l8Node).toBeTruthy()
      expect(l8Node!.ancestors).toBe(`,0,${folderIds[6]},`)
    } finally {
      await cleanupSpace(api, space.id)
    }
  })

  test('富文本消毒、内嵌图片鉴权与跨文档图片 ID 防越权、kb.doc 业务附件与 20 上限', async ({
    request,
  }) => {
    const api = new Api(request)
    const adminToken = await api.token(ADMIN)
    const aliceToken = await api.token(ALICE)
    const { adminId } = await resolveDemoUserIds(api)

    const space = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: unique('media-space'),
      visibility: 'PRIVATE',
      adminUserIds: [adminId],
    })

    try {
      // 1. 非法图片类型（SVG）被拒绝
      const svgRes = await request.fetch(`${apiBaseURL}/admin/kb/images`, {
        method: 'post',
        headers: { token: adminToken },
        multipart: {
          spaceId: String(space.id),
          file: {
            name: 'evil.svg',
            mimeType: 'image/svg+xml',
            buffer: Buffer.from('<svg xmlns="http://www.w3.org/2000/svg"></svg>'),
          },
        },
      })
      expectCodeAndMessage(await svgRes.json(), 201, '图片类型不支持')

      // 2. 上传合法 PNG
      const imgUploadRes = await request.fetch(`${apiBaseURL}/admin/kb/images`, {
        method: 'post',
        headers: { token: adminToken },
        multipart: {
          spaceId: String(space.id),
          file: {
            name: 'pixel.png',
            mimeType: 'image/png',
            buffer: PNG_BYTES,
          },
        },
      })
      const imgEnvelope = (await imgUploadRes.json()) as {
        code: number
        data: { id: number; url: string }
      }
      expect(imgEnvelope.code).toBe(200)
      const imgUploaded = imgEnvelope.data
      expect(imgUploaded.url).toBe(`/admin/kb/images/${imgUploaded.id}`)

      // 3. 创建文档 A：含 XSS 载荷与图片 URL，验证消毒剥离脚本与事件属性
      const docA = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: space.id,
        parentId: 0,
        title: unique('doc-a'),
        content: `<p onclick="alert(1)">安全正文</p><script>alert(2)</script><img src="${imgUploaded.url}" alt="ok" />`,
        status: 1,
      })
      expect(docA.content).not.toContain('<script')
      expect(docA.content).not.toContain('onclick')
      expect(docA.content).toContain(imgUploaded.url)

      // 图片读侧：admin 可读且带 nosniff；alice 在 PRIVATE 空间下 205
      const adminImgRes = await request.fetch(`${apiBaseURL}${imgUploaded.url}`, {
        method: 'get',
        headers: { token: adminToken },
      })
      expect(adminImgRes.status()).toBe(200)
      expect(adminImgRes.headers()['x-content-type-options']).toContain('nosniff')

      expectCode((await api.raw('get', imgUploaded.url, { token: aliceToken })).body, 205)

      // 4. 跨文档图片 ID 防越权：文档 B 引用文档 A 的图片被拒绝
      expectCodeAndMessage(
        (
          await api.raw('post', '/admin/kb/work/docs', {
            token: adminToken,
            data: {
              spaceId: space.id,
              parentId: 0,
              title: unique('doc-b'),
              content: `<p>hijack</p><img src="${imgUploaded.url}" />`,
              status: 1,
            },
          })
        ).body,
        201,
        '知识库图片已被其他文档使用',
      )

      // 5. kb.doc 业务附件上传/下载/删除与 20 上限
      const attIds: number[] = []
      for (let i = 1; i <= 20; i += 1) {
        const attId = await uploadDocAttachmentViaPresign(api, ADMIN, docA.id, `file-${i}.txt`)
        attIds.push(attId)
      }

      const detailWithAtts = await api.call<DocDetailRecord>(
        ADMIN,
        'get',
        `/admin/kb/work/docs/${docA.id}`,
      )
      expect(detailWithAtts.attachments.length).toBe(20)

      // 第 21 个附件被拒绝
      expectCodeAndMessage(
        (
          await api.raw('post', '/admin/attachments/uploads', {
            token: adminToken,
            data: {
              businessType: 'kb.doc',
              businessId: docA.id,
              fileName: 'file-21.txt',
              contentType: 'text/plain',
              sizeBytes: 12,
            },
          })
        ).body,
        201,
        '单文档附件数量不能超过 20 个',
      )

      // 下载 URL 与移除
      const { downloadUrl } = await api.call<{ downloadUrl: string }>(
        ADMIN,
        'post',
        `/admin/attachments/businesses/kb.doc/${docA.id}/${attIds[0]}/download-url`,
      )
      const dlRes = await request.get(downloadUrl)
      expect(dlRes.status()).toBe(200)

      await api.call(
        ADMIN,
        'delete',
        `/admin/attachments/businesses/kb.doc/${docA.id}/${attIds[0]}`,
      )
    } finally {
      await cleanupSpace(api, space.id)
    }
  })

  test('HTTP 401/404/405 语义与日程 minutes_doc_id 松耦合联动', async ({ request }) => {
    const api = new Api(request)
    const adminToken = await api.token(ADMIN)
    const aliceToken = await api.token(ALICE)

    // 401 + 208
    const unauth = await api.anonymous('get', '/admin/kb/work/spaces')
    expect(unauth.status).toBe(401)
    expect(unauth.body.code).toBe(208)

    // 404 / 405
    const notFound = await api.raw('get', '/admin/kb/work/not-such-endpoint', { token: adminToken })
    expect(notFound.status).toBe(404)
    const wrongMethod = await api.raw('delete', '/admin/kb/work/spaces', { token: adminToken })
    expect(wrongMethod.status).toBe(405)

    // 日程 minutes_doc_id 松耦合校验：在私有空间建文档，挂到日程纪要，admin 可读，alice 205
    const { adminId } = await resolveDemoUserIds(api)
    const space = await api.call<SpaceRecord>(ADMIN, 'post', '/admin/kb/spaces/save', {
      name: unique('minutes-space'),
      visibility: 'PRIVATE',
      adminUserIds: [adminId],
    })
    let eventId: number | null = null
    try {
      const doc = await api.call<DocDetailRecord>(ADMIN, 'post', '/admin/kb/work/docs', {
        spaceId: space.id,
        parentId: 0,
        title: unique('meeting-minutes-doc'),
        content: '<p>会议纪要详情</p>',
        status: 1,
      })
      const now = new Date()
      const pad = (n: number) => String(n).padStart(2, '0')
      const day = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
      const event = await api.call<{ id: number; minutesDocId?: number | null }>(
        ADMIN,
        'post',
        '/admin/schedule/my/events',
        {
          title: unique('kb-linked-event'),
          startTime: `${day}T10:00:00`,
          endTime: `${day}T11:00:00`,
          allDay: 0,
          visibility: 1,
        },
      )
      eventId = event.id
      const savedMinutes = await api.call<{ id: number; minutesDocId?: number | null }>(
        ADMIN,
        'put',
        `/admin/schedule/my/events/${eventId}/minutes`,
        {
          summary: '关联知识库纪要',
          minutesDocId: doc.id,
        },
      )
      expect(savedMinutes.minutesDocId).toBe(doc.id)
      await api.call<DocDetailRecord>(ADMIN, 'get', `/admin/kb/work/docs/${doc.id}`)
      expectCode(
        (await api.raw('get', `/admin/kb/work/docs/${doc.id}`, { token: aliceToken })).body,
        205,
      )
    } finally {
      if (eventId != null) {
        await api.raw('delete', `/admin/schedule/my/events/${eventId}`, { token: adminToken })
      }
      await cleanupSpace(api, space.id)
    }
  })
})
