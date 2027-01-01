import { test, expect } from './helpers/fixtures'
import { cleanupAll, runCleanup } from '../helpers/cleanup'
import type { Oracle } from './helpers/oracle'
import { randomToken } from './helpers/stack'
import { uiLoginByApiExpectWork, uiLogout } from './helpers/ui'

/**
 * P0-15（#395）：W5 文档知识库主路径闭环（ADR 0081）。
 *
 * 管理员在 `/business/kb/spaces` 新建指定范围空间并指定管理员 → `/work/kb` 建目录、写富文本草稿、
 * 传文末附件并校验草稿隔离 → 发布并单篇分享给 `alice` → `alice` 通过 `/work/kb?docId=` 读取 →
 * 同空间移动目录 → 撤回为草稿并删除文档、目录与空间完成清理。
 */

const PASSWORD = '111111'

test('W5 文档知识库主路径：建空间 → 目录与图文草稿/附件/草稿隔离 → 发布分享 → 移动 → 撤回与清理', async ({
  page,
  oracle,
}) => {
  const token = randomToken()
  const spaceName = `e2e-kb-${token}`
  const folderAName = `目录A-${token}`
  const folderBName = `目录B-${token}`
  const docTitle = `项目文档-${token}`

  let testError: unknown
  try {
    // 1. 管理员登录，在 /business/kb/spaces 新建 RESTRICTED 空间并指定 admin 为管理员
    await uiLoginByApiExpectWork(page, 'admin', PASSWORD)
    await page.goto('/business/kb/spaces')
    await expect(page.getByRole('heading', { name: '知识空间管理' })).toBeVisible()

    await page.getByRole('button', { name: '新建空间' }).click()
    const spaceDialog = page.locator('.el-dialog:visible')
    await expect(spaceDialog).toBeVisible()
    await spaceDialog.getByPlaceholder('例如：研发知识库').fill(spaceName)

    // 可见范围选「指定范围」
    const visItem = spaceDialog.locator(
      '.el-form-item:has(.el-form-item__label:text-is("可见范围"))',
    )
    await visItem.locator('.el-select').click()
    await page
      .locator('.el-select-dropdown:visible .el-select-dropdown__item', { hasText: '指定范围' })
      .click()

    // 指定管理员：openCreate 刻意不预选（displayName 可重名，猜「自己」会绑错人），必须显式选一次。
    // 判据不能看 textContent 是否含「管理员」——占位文案「请至少选择一名管理员」也含这个词，
    // 会把「未选」误判成「已选」，点确定时被表单校验拦下、弹窗不关（#398 main 回归红）。
    const adminItem = spaceDialog.locator(
      '.el-form-item:has(.el-form-item__label:text-is("空间管理员"))',
    )
    await adminItem.locator('.el-select').click()
    const adminOption = page
      .locator('.el-select-dropdown:visible .el-select-dropdown__item', { hasText: '管理员' })
      .first()
    await expect(adminOption).toBeVisible()
    await adminOption.click()
    await page.keyboard.press('Escape')
    // 选中后回显为 tag，而不是仍显示占位文案。
    await expect(adminItem.locator('.el-tag')).toHaveCount(1)

    await spaceDialog.getByRole('button', { name: '确定' }).click()
    await expect(spaceDialog).toBeHidden()
    await expect(page.locator('.el-table__body')).toContainText(spaceName)

    // 2. 进入 /work/kb，切换至新建空间
    await page.goto('/work/kb')
    await expect(page.getByRole('heading', { name: '知识库' })).toBeVisible()

    await page.locator('.kb-space-bar .el-select').click()
    await page
      .locator('.el-select-dropdown:visible .el-select-dropdown__item', { hasText: spaceName })
      .click()

    // 建目录 A 与目录 B
    for (const fname of [folderAName, folderBName]) {
      await page.getByRole('button', { name: '+ 新建目录' }).click()
      const folderDialog = page.locator('.el-dialog:visible')
      await folderDialog.getByPlaceholder('请输入目录名称').fill(fname)
      await folderDialog.getByRole('button', { name: '确定' }).click()
      await expect(folderDialog).toBeHidden()
      await expect(page.locator('.el-tree')).toContainText(fname)
    }

    // 选中目录 A，新建富文本草稿
    await page.locator('.el-tree-node__content', { hasText: folderAName }).click()
    await page.getByRole('button', { name: '新建文档', exact: true }).click()
    await page.getByPlaceholder('请输入文档标题').fill(docTitle)
    const quillEditor = page.locator('.ql-editor')
    await quillEditor.click()
    await quillEditor.fill('W5 知识库正文内容')

    const createDocRespPromise = page.waitForResponse(
      (res) => res.url().includes('/admin/kb/work/docs') && res.request().method() === 'POST',
    )
    await page.getByRole('button', { name: '保存草稿' }).click()
    const createDocResp = await createDocRespPromise
    const createDocBody = (await createDocResp.json()) as { code: number; data: { id: number } }
    expect(createDocBody.code).toBe(200)
    const docId = createDocBody.data.id

    // 上传文末业务附件（kb.doc）并等确认态行出现
    const fileChooserPromise = page.waitForEvent('filechooser')
    await page.getByRole('button', { name: '上传附件' }).click()
    const fileChooser = await fileChooserPromise
    await fileChooser.setFiles({
      name: `spec-${token}.txt`,
      mimeType: 'text/plain',
      buffer: Buffer.from(`kb-e2e-attachment-${token}`),
    })
    await expect(page.locator('.kb-attachment-list')).toContainText(`spec-${token}.txt`)
    await expect(page.locator('.kb-attachment-list')).toContainText('移除')

    // 校验草稿隔离：alice 无权读取该草稿（205）
    const aliceDraftCode = await oracle.codeOf('alice', 'get', `/admin/kb/work/docs/${docId}`)
    expect(aliceDraftCode).toBe(205)

    // 3. 发布文档并单篇分享给 alice（EDIT）
    await page.getByRole('button', { name: '发布', exact: true }).click()
    await expect(page.getByRole('button', { name: '撤回为草稿' })).toBeVisible()

    await page.getByRole('button', { name: '文档分享' }).click()
    const drawer = page.locator('.el-drawer:visible')
    await expect(drawer).toBeVisible()
    await drawer.locator('.el-select').nth(1).click()
    await page
      .locator('.el-select-dropdown:visible .el-select-dropdown__item', { hasText: '艾丽丝' })
      .first()
      .click()
    await drawer.getByRole('button', { name: '添加/更新' }).click()
    await expect(drawer.locator('.el-table')).toContainText('艾丽丝')
    await drawer.locator('.el-drawer__close-btn').click()
    await expect(drawer).toBeHidden()

    // alice 登录并直接访问 /work/kb?docId=docId，核对已发布文档与附件可见
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'alice', PASSWORD)
    await page.goto(`/work/kb?docId=${docId}`)
    await expect(page.locator('.kb-detail-title')).toContainText(docTitle)
    await expect(page.locator('.kb-doc-body')).toContainText('W5 知识库正文内容')
    await expect(page.locator('.kb-attachment-list')).toContainText(`spec-${token}.txt`)

    // 4. admin 重新登录：同空间移动 目录A 到 目录B 下
    await uiLogout(page)
    await uiLoginByApiExpectWork(page, 'admin', PASSWORD)
    await page.goto(`/work/kb?docId=${docId}`)
    await expect(page.locator('.kb-detail-title')).toContainText(docTitle)

    await page.locator('.el-tree-node__content', { hasText: folderAName }).click()
    await page.getByRole('button', { name: '移动' }).click()
    const moveDialog = page.locator('.el-dialog:visible')
    await expect(moveDialog).toBeVisible()
    await moveDialog.locator('.el-select').click()
    await page
      .locator('.el-select-dropdown:visible .el-select-dropdown__item', { hasText: folderBName })
      .click()
    await moveDialog.getByRole('button', { name: '确定' }).click()
    await expect(moveDialog).toBeHidden()

    // 5. 撤回为草稿并删除文档、目录与空间清理
    await page.locator('.el-tree-node__content', { hasText: docTitle }).click()
    await expect(page.getByRole('button', { name: '撤回为草稿' })).toBeVisible()
    await page.getByRole('button', { name: '撤回为草稿' }).click()
    await page.locator('.el-message-box:visible .el-button--primary').click()
    await expect(page.locator('.kb-detail-header')).toContainText('草稿')

    await page.getByRole('button', { name: '删除文档' }).click()
    await page.locator('.el-message-box:visible .el-button--primary').click()
    await expect(page.locator('.el-tree')).not.toContainText(docTitle)

    // 删目录 A 再删目录 B
    for (const fname of [folderAName, folderBName]) {
      await page.locator('.el-tree-node__content', { hasText: fname }).click()
      await page.getByRole('button', { name: '删除目录' }).click()
      await page.locator('.el-message-box:visible .el-button--primary').click()
      await expect(page.locator('.el-tree')).not.toContainText(fname)
    }

    // 回到 /business/kb/spaces 删除空空间
    await page.goto('/business/kb/spaces')
    const row = page.locator('.el-table__row', { hasText: spaceName })
    await expect(row).toBeVisible()
    await row.getByRole('button', { name: '删除' }).click()
    await page.locator('.el-message-box:visible .el-button--primary').click()
    await expect(page.locator('.el-table__body')).not.toContainText(spaceName)
  } catch (error) {
    testError = error
    throw error
  } finally {
    await runCleanup(testError, [
      {
        label: `清理知识库空间 ${spaceName}`,
        run: () => cleanupKbArtifacts(oracle, spaceName, folderAName, folderBName, docTitle),
      },
    ])
  }
})

interface KbSpaceListItem {
  id: number
  name: string
}

interface KbTreeNode {
  id: number
  nodeType: string
  title: string
  children?: KbTreeNode[]
}

/** 失败中途兜底清理：按名称找回空间，先删文档、再删目录（由深到浅），最后删空间。 */
async function cleanupKbArtifacts(
  oracle: Oracle,
  spaceName: string,
  folderAName: string,
  folderBName: string,
  docTitle: string,
): Promise<void> {
  const spaces = await oracle.call<KbSpaceListItem[]>('admin', 'get', '/admin/kb/spaces')
  const space = spaces.find((item) => item.name === spaceName)
  if (!space) return
  const tree = await oracle.call<KbTreeNode[]>(
    'admin',
    'get',
    `/admin/kb/work/spaces/${space.id}/tree`,
  )
  const nodes: KbTreeNode[] = []
  const walk = (items: KbTreeNode[]): void => {
    for (const item of items) {
      nodes.push(item)
      if (item.children) walk(item.children)
    }
  }
  walk(tree)
  const docs = nodes.filter(
    (node) =>
      node.nodeType === 'DOC' && (node.title === docTitle || node.title.startsWith('项目文档-')),
  )
  const folders = nodes
    .filter(
      (node) =>
        node.nodeType === 'FOLDER' && (node.title === folderAName || node.title === folderBName),
    )
    .reverse()
  const failures = await cleanupAll([
    ...docs.map((node) => ({
      label: `删除文档 ${node.id}（${node.title}）`,
      run: () => oracle.call('admin', 'delete', `/admin/kb/work/docs/${node.id}`),
    })),
    ...folders.map((node) => ({
      label: `删除目录 ${node.id}（${node.title}）`,
      run: () => oracle.call('admin', 'delete', `/admin/kb/work/folders/${node.id}`),
    })),
    {
      label: `删除空间 ${space.id}（${spaceName}）`,
      run: () => oracle.call('admin', 'delete', `/admin/kb/spaces/remove/${space.id}`),
    },
  ])
  if (failures.length === 1) throw failures[0]
  if (failures.length > 1) {
    throw new AggregateError(
      failures,
      `知识库测试产物清理失败：${failures.map((failure) => failure.message).join('；')}`,
    )
  }
}
