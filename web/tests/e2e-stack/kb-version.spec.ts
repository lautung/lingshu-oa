import { test, expect } from './helpers/fixtures'
import { PASSWORD, type AttachmentGrant } from './helpers/oracle'
import { randomToken } from './helpers/stack'
import { uiLoginByApiExpectWork } from './helpers/ui'

test('恢复 V2、附件冲突、取消、重新预览再确认发布 V6', async ({ page, oracle, request }) => {
  const docs = '/admin/kb/work/docs'
  const spaces = '/admin/kb/spaces'
  const space = await oracle.call<{ id: number }>('admin', 'post', `${spaces}/save`, {
    name: `恢复-${randomToken()}`,
    visibility: 'ALL_READ',
    adminUserIds: [await oracle.userId('admin', 'admin')],
  })
  let path = ''
  try {
    const doc = await oracle.call<{ id: number }>('admin', 'post', docs, {
      spaceId: space.id,
      parentId: 0,
      title: '第一版',
      content: '<p>初版</p>',
      status: 1,
    })
    path = `${docs}/${doc.id}`
    for (let version = 2; version <= 5; version++) {
      await oracle.call('admin', 'put', docs, {
        id: doc.id,
        title: `版本${version}`,
        content: `<p>正文${version}</p>`,
        status: 1,
      })
    }
    const read = () => oracle.call('alice', 'get', path)
    await uiLoginByApiExpectWork(page, 'admin', PASSWORD)
    await page.goto(`/work/kb?docId=${doc.id}&version=2`)
    const drawer = page.getByRole('dialog', { name: '版本历史' })
    const restore = drawer.getByRole('button', { name: '恢复为草稿' })
    await restore.click()
    await expect(drawer.getByText('恢复草稿预览', { exact: false })).toBeVisible()
    expect(await read()).toMatchObject({ currentVersion: 5, title: '版本5' })
    const data = Buffer.from('concurrent')
    const grant = await oracle.call<AttachmentGrant>(
      'admin',
      'post',
      '/admin/attachments/uploads',
      {
        businessType: 'kb.doc',
        businessId: doc.id,
        fileName: 'concurrent.txt',
        contentType: 'text/plain',
        sizeBytes: data.length,
      },
    )
    expect((await request.put(grant.uploadUrl, { data, headers: grant.headers })).ok()).toBeTruthy()
    await oracle.call('admin', 'post', `/admin/attachments/${grant.attachmentId}/complete`)
    await drawer.getByRole('button', { name: '确认发布' }).click()
    await expect(drawer.getByRole('alert')).toContainText('文档已被他人修改')
    await expect(drawer.getByLabel('当前附件差异')).toContainText('新增 · concurrent.txt')
    expect(await read()).toMatchObject({ currentVersion: 5, title: '版本5' })
    await drawer.getByRole('button', { name: '取消恢复' }).click()
    await expect(restore).toBeVisible()
    expect(await read()).toMatchObject({ currentVersion: 5 })
    await restore.click()
    await drawer.getByRole('button', { name: '确认发布' }).click()
    await expect(drawer).toBeHidden()
    await expect(page.getByText('正文2', { exact: true })).toBeVisible()
    expect(await read()).toMatchObject({ currentVersion: 6, title: '版本2' })
    expect(await oracle.call('admin', 'get', `${path}/versions/5`)).toMatchObject({
      title: '版本5',
    })
  } finally {
    if (path) await oracle.call('admin', 'delete', path)
    await oracle.call('admin', 'delete', `${spaces}/remove/${space.id}`)
  }
})

test('历史版本安全展示、文件保留及撤权、归档、删除后拒绝签发', async ({
  page,
  oracle,
  request,
}) => {
  const spaces = '/admin/kb/spaces'
  const docs = '/admin/kb/work/docs'
  const files = '/admin/attachments'
  const adminId = await oracle.userId('admin', 'admin')
  const aliceId = await oracle.userId('admin', 'alice')
  const space = await oracle.call<{ id: number }>('admin', 'post', `${spaces}/save`, {
    name: `历史-${randomToken()}`,
    visibility: 'ALL_READ',
    adminUserIds: [adminId],
  })
  const archive = (status: number) =>
    oracle.call('admin', 'post', `${spaces}/${space.id}/status/${status}`)
  let archived = false
  let liveDoc: string | undefined
  try {
    const doc = await oracle.call<{ id: number }>('admin', 'post', docs, {
      spaceId: space.id,
      parentId: 0,
      title: '初稿',
      status: 0,
      content: '<p><strong>历史正文</strong></p><script>window.kbInjected=true</script>',
    })
    const path = `${docs}/${doc.id}`
    liveDoc = path
    const data = Buffer.from('kb-history')
    const grant = await oracle.call<{
      attachmentId: number
      uploadUrl: string
      headers: Record<string, string>
    }>('admin', 'post', `${files}/uploads`, {
      businessType: 'kb.doc',
      businessId: doc.id,
      fileName: 'history.txt',
      contentType: 'text/plain',
      sizeBytes: data.length,
    })
    const put = await request.put(grant.uploadUrl, { data, headers: grant.headers })
    expect(put.ok()).toBeTruthy()
    await oracle.call('admin', 'post', `${files}/${grant.attachmentId}/complete`)
    await oracle.call('admin', 'post', `${path}/publish`)
    await oracle.call(
      'admin',
      'delete',
      `${files}/businesses/kb.doc/${doc.id}/${grant.attachmentId}`,
    )
    await oracle.call('admin', 'put', docs, {
      id: doc.id,
      title: '新版',
      content: '<p>当前正文</p>',
      status: 1,
    })
    const version = `${path}/versions/1`
    const snapshot = await oracle.call<{ id: number; attachments: { id: number }[] }>(
      'admin',
      'get',
      version,
    )
    const download = `${files}/businesses/kb.doc.version/${snapshot.id}/${snapshot.attachments[0].id}/download-url`
    const denied = async (user: string) => {
      expect(await oracle.codeOf(user, 'get', version)).toBe(205)
      expect(await oracle.codeOf(user, 'post', download)).toBe(205)
    }
    await denied('alice')
    const member = await oracle.call<{ id: number }>('admin', 'put', `${path}/members`, {
      targetType: 'USER',
      targetId: aliceId,
      role: 'EDIT',
    })
    const signed = await oracle.call<{ downloadUrl: string }>('alice', 'post', download)
    expect(await (await request.get(signed.downloadUrl)).body()).toEqual(data)
    await uiLoginByApiExpectWork(page, 'alice', PASSWORD)
    const link = `/work/kb?docId=${doc.id}&version=1`
    await page.goto(link)
    const drawer = page.getByRole('dialog', { name: '版本历史' })
    await expect(drawer.locator('strong').filter({ hasText: '历史正文' })).toBeVisible()
    await expect(drawer.locator('script')).toHaveCount(0)
    await expect(drawer.getByText('history.txt')).toBeVisible()
    await drawer.getByRole('button', { name: '返回列表' }).click()
    await drawer.getByRole('button', { name: '对比版本' }).click()
    await drawer.getByRole('button', { name: '开始对比' }).click()
    await expect(drawer.getByLabel('并排对比')).toContainText('history.txt')
    await drawer.getByRole('button', { name: '行内' }).click()
    await expect(drawer.getByLabel('行内对比')).toContainText('已删除')
    await oracle.call('admin', 'delete', `${path}/members/${member.id}`)
    await denied('alice')
    await page.reload()
    await expect(page.getByText('当前正文')).toBeVisible()
    await expect(page.getByText('历史正文')).toHaveCount(0)
    await archive(0)
    archived = true
    await denied('admin')
    await archive(1)
    archived = false
    await oracle.call('admin', 'delete', path)
    liveDoc = undefined
    expect(await oracle.codeOf('admin', 'post', download)).toBe(205)
    expect(await oracle.codeOf('admin', 'get', version)).toBe(201)
  } finally {
    if (archived) await archive(1)
    if (liveDoc) await oracle.call('admin', 'delete', liveDoc)
    await oracle.call('admin', 'delete', `${spaces}/remove/${space.id}`)
  }
})
