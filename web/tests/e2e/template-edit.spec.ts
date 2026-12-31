import { expect, test, type BrowserContext, type Page, type Route } from '@playwright/test'
import { e2eCookieURL } from './helpers/base-url'
import { fulfillCommonRequest } from './helpers/common-requests'
import { isKnownBrowserNoise } from './helpers/known-noise'
import { fulfillNoticeUnread } from './helpers/notice-mocks'

function deferred() {
  let resolve!: () => void
  const promise = new Promise<void>((done) => {
    resolve = done
  })
  return { promise, resolve }
}
const original = {
  id: '97',
  name: '模板时序测试',
  processTypeId: 1,
  status: 0,
  description: '保留原说明',
  iconUrl: '',
  formProps: '[]',
  formOptions: '{}',
  processDefinitionPath: 'opaque/old.zip',
  processDefinitionKey: 'old',
  revision: 3,
}
// 既有模板的审批人配置读取（#286）：默认一个带 assignee 的节点、无已存规则。
const approverConfig = {
  userTasks: [{ key: 'dept-approve', name: '部门审批', assignee: 'lisi' }],
  rules: [] as Array<Record<string, unknown>>,
}
async function json(route: Route, data: unknown, code = 200) {
  await route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ code, data }),
  })
}
async function setup(
  page: Page,
  options: {
    record?: unknown
    read?: (route: Route) => Promise<void>
    upload?: (route: Route) => Promise<void>
    save?: (route: Route) => Promise<void>
    approverRules?: (route: Route) => Promise<void>
    menus?: boolean
  } = {},
) {
  const errors: string[] = []
  const saved: Record<string, unknown>[] = []
  const uploads: string[] = []
  const approverReads: unknown[] = []
  const approverWrites: unknown[] = []
  const fragments: Array<{ id: string; name: string; definition: string; summary: string }> = []
  page.on('pageerror', (error) => {
    if (!isKnownBrowserNoise(error.message)) errors.push(error.message)
  })
  await page.context().addCookies([
    { name: 'lingshu_oa_client_token', value: 'edit-token', url: e2eCookieURL() },
    {
      name: 'lingshu_oa_client_refresh_token',
      value: 'edit-refresh',
      url: e2eCookieURL(),
    },
    { name: 'lingshu_oa_client_entry', value: 'edit-opening', url: e2eCookieURL() },
  ])
  await page.context().route('**/dev-api/**', async (route) => {
    const path = new URL(route.request().url()).pathname.replace('/dev-api', '')
    if (path === '/admin/system/index/info')
      return json(route, {
        name: 'Alice',
        permissions: [
          'process:template:add',
          'process:template:edit',
          'process:template:remove',
          'process:template:upload',
          'process:template:publish',
        ],
        menus:
          options.menus === false
            ? []
            : [
                { path: '/system/processSet', title: '审批设置', type: 0, sort: 2 },
                {
                  path: '/system/processSet/processTemplate',
                  parentPath: '/system/processSet',
                  title: '审批模板',
                  type: 1,
                  sort: 2,
                },
                {
                  path: '/system/processSet/templateSet',
                  parentPath: '/system/processSet/processTemplate',
                  title: '审批模板设置',
                  type: 1,
                  hidden: true,
                  sort: 3,
                },
              ],
      })
    if (path === '/admin/system/index/refresh')
      return json(route, { token: 'renewed-edit-token', refreshToken: 'renewed-refresh' })
    if (path === '/admin/process/processTemplate/typeOptions')
      return json(route, [{ id: 1, name: '请假' }])
    if (path.startsWith('/admin/process/processTemplate/get/'))
      return options.read
        ? options.read(route)
        : json(route, options.record === undefined ? original : options.record)
    if (path.startsWith('/admin/process/processTemplate/publishCheck/')) {
      const record = (options.record === undefined ? original : options.record) as Record<
        string,
        unknown
      >
      const source = record.processSource === 'VISUAL' ? 'VISUAL' : 'UPLOAD'
      return json(route, {
        versionId: record.id,
        revision: typeof record.revision === 'number' ? record.revision : 0,
        processSource: source,
        canPublish: false,
        simulationValid: source !== 'VISUAL',
        blocking: [],
        warnings: [],
        infos: [],
        stats: { nodeCount: 0, longestPath: 0, branchCount: 0 },
        coverage:
          source === 'VISUAL'
            ? {
                totalBranches: 0,
                coveredBranches: 0,
                uncoveredBranches: 0,
                totalPaths: 0,
                coveredPaths: 0,
                uncoveredPaths: 0,
                branches: [],
              }
            : null,
        diff: {
          baselineVersionNo: 1,
          candidateVersionNo: 2,
          firstPublish: false,
          hasChanges: true,
          summary: '与 V1 相比：节点 1 项',
          items: [{ category: 'NODE', changeType: 'ADDED', message: '新增审批节点[财务复核]' }],
        },
      })
    }
    if (path.startsWith('/admin/process/processTemplate/approverRules/')) {
      if (route.request().method() === 'PUT') {
        approverWrites.push(route.request().postDataJSON())
        return json(route, null)
      }
      approverReads.push(path)
      return options.approverRules ? options.approverRules(route) : json(route, approverConfig)
    }
    if (path === '/admin/process/processTemplate/uploadProcessDefinition') {
      uploads.push(route.request().headers()['token'] || '')
      return options.upload
        ? options.upload(route)
        : json(route, {
            processDefinitionPath: 'opaque/new.zip',
            processDefinitionKey: 'new',
            userTasks: approverConfig.userTasks,
          })
    }
    if (path === '/admin/process/processTemplate/fragments') {
      if (route.request().method() === 'GET') {
        return json(route, {
          current: 1,
          size: 50,
          total: fragments.length,
          records: fragments.map(({ id, name, summary }) => ({ id, name, summary })),
        })
      }
      const payload = route.request().postDataJSON() as { name: string; definition: string }
      let approvalCount = 0
      try {
        for (const node of JSON.parse(payload.definition).nodes || []) {
          if (node?.type === 'APPROVAL') approvalCount += 1
        }
      } catch {
        approvalCount = 0
      }
      const fragment = {
        id: String(fragments.length + 1),
        name: payload.name,
        definition: payload.definition,
        summary: `${approvalCount} 个审批节点`,
      }
      fragments.push(fragment)
      return json(route, fragment)
    }
    if (path.startsWith('/admin/process/processTemplate/fragments/')) {
      const rest = path.slice('/admin/process/processTemplate/fragments/'.length)
      if (rest.endsWith('/insert') && route.request().method() === 'POST') {
        const id = rest.slice(0, -'/insert'.length)
        const payload = route.request().postDataJSON() as {
          designDefinition: string
          afterNodeId?: string
        }
        const fragment = fragments.find((item) => item.id === id)
        const design = JSON.parse(payload.designDefinition) as {
          version: number
          nodes: Array<Record<string, unknown>>
        }
        const fragmentDesign = JSON.parse(fragment?.definition || '{}') as {
          nodes: Array<Record<string, unknown>>
        }
        const allIds: string[] = []
        const collect = (nodes: Array<Record<string, unknown>>) => {
          for (const node of nodes) {
            if (typeof node.id === 'string') allIds.push(node.id)
            const branches = (node.branches || []) as Array<{
              nodes?: Array<Record<string, unknown>>
            }>
            for (const branch of branches) collect(branch.nodes || [])
            if (node.defaultBranch)
              collect(
                (node.defaultBranch as { nodes?: Array<Record<string, unknown>> }).nodes || [],
              )
          }
        }
        collect(design.nodes)
        let max = 0
        for (const value of allIds) {
          const match = /^node_(\d+)$/.exec(value)
          if (match) max = Math.max(max, Number(match[1]))
        }
        const copied: Array<Record<string, unknown>> = []
        for (const source of fragmentDesign.nodes || []) {
          const clone = { ...source, id: `node_${++max}` }
          copied.push(clone)
        }
        const nodes = design.nodes.slice()
        const anchorIndex =
          payload.afterNodeId == null
            ? nodes.length - 1
            : nodes.findIndex((node) => node.id === payload.afterNodeId)
        const insertAt = anchorIndex < 0 ? nodes.length : anchorIndex + 1
        nodes.splice(insertAt, 0, ...copied)
        return json(route, {
          fragmentId: id,
          fragmentName: fragment?.name || '',
          designDefinition: JSON.stringify({ version: 1, nodes }),
          insertedNodeIds: copied.map((node) => node.id),
        })
      }
      if (route.request().method() === 'DELETE') {
        const id = rest
        const index = fragments.findIndex((item) => item.id === id)
        if (index >= 0) fragments.splice(index, 1)
        return json(route, null)
      }
    }
    if (
      path === '/admin/process/processTemplate/save' ||
      path === '/admin/process/processTemplate/update'
    ) {
      const payload = route.request().postDataJSON() as Record<string, unknown>
      saved.push(payload)
      if (options.save) return options.save(route)
      if (path.endsWith('/save')) return json(route, { id: '98', revision: 0 })
      return json(route, {
        id: payload.id,
        revision: (typeof payload.revision === 'number' ? payload.revision : 0) + 1,
      })
    }
    if (path === '/admin/process/processTemplate/ruleTargets')
      return json(route, {
        roles: [
          { id: 7, name: '审批主管' },
          { id: 8, name: '人事专员' },
        ],
        posts: [
          { id: 5, name: '部门经理' },
          { id: 6, name: '会计' },
        ],
      })
    if (path === '/admin/process/processTemplate/conditionFields') {
      const businessType = new URL(route.request().url()).searchParams.get('businessType')
      return json(
        route,
        businessType === 'expense.claim'
          ? [
              {
                field: 'totalAmount',
                label: '报销合计',
                type: 'AMOUNT',
                operators: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
              },
              {
                field: 'applicantDeptId',
                label: '申请部门',
                type: 'DEPT',
                operators: ['IN', 'NOT_IN'],
              },
              {
                field: 'applicantId',
                label: '申请人',
                type: 'USER',
                operators: ['IN', 'NOT_IN'],
              },
            ]
          : [],
      )
    }
    if (path.startsWith('/admin/process/processTemplate/packageReport/'))
      return json(route, {
        analysisScope: 'STRUCTURAL',
        execution: {
          analysisScope: 'STRUCTURAL',
          structuralAnalysisOnly: true,
          executabilityUnaffected: true,
          executabilityBasis: 'ORIGINAL_UPLOAD_AND_PUBLISH_RULES',
          note: '本报告仅分析流程包结构与可视化设计器表达限制，不改变实际可执行性。',
        },
        processDefinitionKey: 'original',
        processName: '样例流程',
        approvalNodes: [],
        conditionBranches: [],
        parallelStructures: [],
        unsupportedNodes: [],
        limitations: [],
        summary: {
          approvalNodeCount: 0,
          conditionBranchCount: 0,
          parallelStructureCount: 0,
          unsupportedNodeCount: 0,
          designerExpressible: true,
        },
      })
    if (path === '/admin/process/processTemplate/1/10')
      return json(route, { records: [original], total: 1, pages: 1 })
    if (path.startsWith('/admin/process/findPending/'))
      return json(route, { records: [], total: 0, pages: 0 })
    if (
      path.startsWith('/admin/process/findProcessed/') ||
      path.startsWith('/admin/process/findStarted/') ||
      path.startsWith('/admin/process/findCarbonCopied/')
    )
      return json(route, { records: [], total: 0, pages: 0 })
    if (await fulfillNoticeUnread(route, path)) return
    if (await fulfillCommonRequest(route, path)) return
    throw new Error(`Unexpected request ${path}`)
  })
  return { errors, saved, uploads, approverReads, approverWrites, fragments }
}
async function flowStep(page: Page) {
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('input[type=file]')).toBeAttached()
}
async function file(page: Page, name: string) {
  await page
    .locator('input[type=file]')
    .setInputFiles({ name, mimeType: 'application/zip', buffer: Buffer.from(name) })
}
async function toPublishCheck(page: Page) {
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
}
async function expectSavedStay(page: Page) {
  await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=/)
  await expect(page.getByText('保存状态：已保存', { exact: true })).toBeVisible()
}

test('真实设计器往返四步后提交完整设计，保存仍为未发布', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet?id=97')
  await page
    .locator('.el-form-item')
    .filter({ hasText: '审批名称' })
    .locator('input')
    .fill('四步完整编辑')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByText('输入框', { exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await expect(page.locator('._fc-m').getByRole('textbox')).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved).toHaveLength(1)
  expect(h.saved[0]).toMatchObject({
    id: '97',
    name: '四步完整编辑',
    status: 0,
    processDefinitionPath: 'opaque/old.zip',
    processDefinitionKey: 'old',
    revision: 3,
  })
  expect(JSON.parse(h.saved[0]!.formProps as string)).toEqual(
    expect.arrayContaining([expect.objectContaining({ type: 'input' })]),
  )
  expect(h.errors).toEqual([])
})

test('已有旧包时，新上传在途与失败均不能保存，明确恢复后才采用旧包', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const gate = deferred()
  const h = await setup(page, {
    upload: async (route) => {
      await gate.promise
      await route.abort('failed')
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  const uploading = page.waitForRequest('**/uploadProcessDefinition')
  await file(page, 'replacement.zip')
  await uploading
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  gate.resolve()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await expect(page.getByRole('button', { name: /恢复.*zip/ })).toBeVisible()
  expect(h.saved).toHaveLength(0)
  await page.getByRole('button', { name: /恢复.*zip/ }).click()
  await expect(page.getByText('opaque/old.zip')).toBeVisible()
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved[0]).toMatchObject({
    processDefinitionPath: 'opaque/old.zip',
    processDefinitionKey: 'old',
  })
  expect(h.errors).toEqual([])
})

test('上传 A 后选择 B，A 的迟到结果不能覆盖最终采用的 B', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const gate = deferred()
  let count = 0
  const h = await setup(page, {
    upload: async (route) => {
      const current = ++count
      if (current === 1) await gate.promise
      await json(route, {
        processDefinitionPath: current === 1 ? 'opaque/A.zip' : 'opaque/B.zip',
        processDefinitionKey: current === 1 ? 'A' : 'B',
      })
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await file(page, 'A.zip')
  await expect.poll(() => count).toBe(1)
  await file(page, 'B.zip')
  await expect(page.getByText('opaque/B.zip')).toBeVisible()
  const responseA = page.waitForResponse('**/uploadProcessDefinition')
  gate.resolve()
  await responseA
  await expect(page.getByText('opaque/B.zip')).toBeVisible()
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved[0]).toMatchObject({
    processDefinitionPath: 'opaque/B.zip',
    processDefinitionKey: 'B',
  })
  expect(h.errors).toEqual([])
})

test('保存断网后保留待确认快照，另开列表不释放限制，刷新不恢复未保存内容', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page, { save: (route) => route.abort('failed') })
  await page.goto('/system/processSet/templateSet?id=97')
  await page
    .locator('.el-form-item')
    .filter({ hasText: '审批名称' })
    .locator('input')
    .fill('本次待确认内容')
  await page.getByLabel('描述', { exact: true }).fill('本次待确认说明')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByText('输入框', { exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  await expect(page.locator('input[type=file]')).toBeDisabled()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  const submittedForm = page.locator('.submitted-form-preview')
  await expect(submittedForm.getByRole('heading', { name: '本次提交的表单设计' })).toBeVisible()
  await expect(submittedForm.getByRole('textbox')).toBeVisible()
  await expect(submittedForm.getByRole('textbox')).toBeDisabled()
  expect(JSON.parse(h.saved[0]!.formProps as string)).toEqual(
    expect.arrayContaining([expect.objectContaining({ type: 'input' })]),
  )
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('本次待确认内容')
  await expect(page.getByLabel('审批名称', { exact: true })).toBeDisabled()
  await expect(
    page
      .locator('.el-form-item')
      .filter({ hasText: '审批类型' })
      .getByText('请假', { exact: true }),
  ).toBeVisible()
  await expect(page.getByLabel('审批类型', { exact: true })).toBeDisabled()
  await expect(page.getByLabel('描述', { exact: true })).toHaveValue('本次待确认说明')
  await expect(page.getByLabel('描述', { exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(submittedForm.getByRole('textbox')).toBeDisabled()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  const popup = page.context().waitForEvent('page')
  await page.getByRole('button', { name: '另开模板列表核实', exact: true }).click()
  const list = await popup
  await expect(list).toHaveURL(/\/system\/processSet\/processTemplate$/)
  await expect(page.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  expect(h.saved).toHaveLength(1)
  await page.reload()
  await expect(
    page.locator('.el-form-item').filter({ hasText: '审批名称' }).locator('input'),
  ).toHaveValue('模板时序测试')
  await expect(page.getByText('模板保存结果待确认', { exact: true })).toHaveCount(0)
  expect(h.saved).toHaveLength(1)
  expect(h.errors).toEqual([])
})

test('认证恢复重发保存后断网，仍进入待确认且不再次自动重发', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  let requests = 0
  const h = await setup(page, {
    save: (route) => (++requests === 1 ? json(route, null, 208) : route.abort('failed')),
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  expect(h.saved).toHaveLength(2)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  expect(h.errors).toEqual([])
})

test('上传逐请求采用刷新后的凭据，再上传新包使用当前身份', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  let requests = 0
  const h = await setup(page, {
    upload: (route) =>
      ++requests === 1
        ? json(route, null, 208)
        : json(route, {
            processDefinitionPath: 'opaque/renewed.zip',
            processDefinitionKey: 'renewed',
          }),
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await file(page, 'renewed.zip')
  await expect(page.getByText('opaque/renewed.zip')).toBeVisible()
  expect(h.uploads).toEqual(['edit-token', 'renewed-edit-token'])
  await file(page, 'next.zip')
  await expect.poll(() => h.uploads.length).toBe(3)
  expect(h.uploads[2]).toBe('renewed-edit-token')
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

for (const [name, record] of [
  ['缺失记录', null],
  ['损坏设计', { ...original, formProps: '{broken' }],
  ['顶层不兼容', { ...original, formOptions: '[]' }],
] as const) {
  test(`${name}不会降级为空白新建或覆盖`, async ({ page }) => {
    test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
    const h = await setup(page, { record })
    await page.goto('/system/processSet/templateSet?id=97')
    await expect(page.getByRole('button', { name: /重试|重新读取/ })).toBeVisible()
    await expect(page.getByRole('button', { name: '下一步', exact: true })).toBeDisabled()
    expect(h.saved).toHaveLength(0)
    expect(h.errors).toEqual([])
  })
}

test('缺少配置菜单时不能占用模板编辑页', async ({ page }) => {
  const h = await setup(page, { menus: false })
  await page.goto('/system/processSet/templateSet?id=97')
  // 落点统一为工作台（#229），未授予的配置页被拦回默认页。
  await expect(page).toHaveURL(/\/workbench$/)
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible()
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('有配置菜单的手机也能打开模板编辑页', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) > 768, '验证手机配置进入规则')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet?id=97')
  await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=97$/)
  await expect(page.getByRole('button', { name: '下一步', exact: true })).toBeVisible()
  await expect(page.locator('.desktop-hint')).toHaveText('建议桌面')
  expect(h.saved).toHaveLength(0)
})

test('新建的合法空设计在有效上传后保存为未发布', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet')
  await page.getByLabel('审批名称', { exact: true }).fill('空设计新建')
  await page.getByText('请选择审批类型', { exact: true }).click()
  await page.getByRole('option', { name: '请假', exact: true }).click()
  await page.locator('.el-form-item').filter({ hasText: '流程来源' }).locator('.el-select').click()
  await page.getByRole('option', { name: '流程 zip', exact: true }).click()
  await flowStep(page)
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await file(page, 'empty.zip')
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved).toHaveLength(1)
  expect(h.saved[0]).not.toHaveProperty('id')
  expect(h.saved[0]).toMatchObject({
    name: '空设计新建',
    status: 0,
    processSource: 'UPLOAD',
    formProps: '[]',
    processDefinitionPath: 'opaque/new.zip',
  })
  expect(h.errors).toEqual([])
})

test('B 成功后 C 返回不完整结果，明确恢复时采用最近成功的 B', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  let uploads = 0
  const h = await setup(page, {
    upload: (route) =>
      ++uploads === 1
        ? json(route, { processDefinitionPath: 'opaque/B.zip', processDefinitionKey: 'B' })
        : json(route, { processDefinitionPath: 'opaque/C.zip' }),
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await file(page, 'B.zip')
  await expect(page.getByText('opaque/B.zip')).toBeVisible()
  await file(page, 'C.zip')
  await expect(page.getByText('流程 zip 上传失败')).toBeVisible()
  await toPublishCheck(page)
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await page.getByRole('button', { name: '恢复旧 zip', exact: true }).click()
  await expect(page.getByText('opaque/B.zip')).toBeVisible()
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved[0]).toMatchObject({
    processDefinitionPath: 'opaque/B.zip',
    processDefinitionKey: 'B',
  })
  expect(h.errors).toEqual([])
})

test('保存中冻结内容，确认离开后重新进入同地址不接受旧保存成功', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const gate = deferred()
  const h = await setup(page, {
    save: async (route) => {
      await gate.promise
      await json(route, null)
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByLabel('审批名称', { exact: true }).fill('在途提交快照')
  await flowStep(page)
  await toPublishCheck(page)
  const sending = page.waitForRequest('**/processTemplate/update')
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await sending
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  await expect(page.locator('input[type=file]')).toBeDisabled()
  await page.getByRole('button', { name: '返回', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('不撤销')
  await page.getByRole('button', { name: '确认离开', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  await page
    .locator('.el-table__row')
    .filter({ hasText: '模板时序测试' })
    .getByRole('button', { name: '编辑', exact: true })
    .click()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')
  const response = page.waitForResponse('**/processTemplate/update')
  gate.resolve()
  await response
  await expect(page).toHaveURL(/templateSet\?id=97$/)
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')
  await expect(page.getByText('保存成功', { exact: true })).toHaveCount(0)
  expect(h.saved).toHaveLength(1)
  expect(h.saved[0]!.name).toBe('在途提交快照')
  expect(h.errors).toEqual([])
})

test('普通离开可取消，缩到手机不强制离开', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '从桌面缩为手机')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByLabel('审批名称', { exact: true }).fill('尚未保存的编辑')

  const work = page.locator('.rail-nav-item', { hasText: '办事' })
  await work.click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.getByRole('button', { name: '继续编辑', exact: true }).click()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('尚未保存的编辑')

  await work.click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=97$/)
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.getByRole('button', { name: '继续编辑', exact: true }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('尚未保存的编辑')
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('结束待确认编辑前说明重复写入风险，取消结束仍保留快照', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page, { save: (route) => json(route, null, 599) })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(page.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  await page.getByRole('alert').getByRole('button', { name: '结束本次编辑', exact: true }).click()
  await expect(page.getByRole('dialog')).toContainText('重复创建或覆盖')
  await page.getByRole('button', { name: '保留本次编辑', exact: true }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
  await expect(page.getByRole('button', { name: '提交保存', exact: true })).toBeDisabled()
  await page.getByRole('alert').getByRole('button', { name: '结束本次编辑', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '结束本次编辑', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  expect(h.saved).toHaveLength(1)
  await expect(page.getByText('保存失败', { exact: true })).toHaveCount(0)
  expect(h.errors).toEqual([])
})

test('读取在途离开后重开同地址，旧读取不覆盖本次内容', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const gate = deferred()
  let reads = 0
  const h = await setup(page, {
    read: async (route) => {
      const first = ++reads === 1
      if (first) await gate.promise
      await json(route, { ...original, name: first ? '不应出现的旧读取' : '本次重新读取' })
    },
  })
  const reading = page.waitForRequest('**/processTemplate/get/97')
  await page.goto('/system/processSet/templateSet?id=97')
  await reading
  await page.locator('.app-sidebar').getByRole('link', { name: '审批模板', exact: true }).click()
  await expect(page).toHaveURL(/\/system\/processSet\/processTemplate$/)
  await page.locator('.el-table__row').getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('本次重新读取')
  const oldResponse = page.waitForResponse('**/processTemplate/get/97')
  gate.resolve()
  await oldResponse
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('本次重新读取')
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('进入结果被替换时清理编辑，旧上传结果不影响重新进入', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const gate = deferred()
  const h = await setup(page, {
    upload: async (route) => {
      await gate.promise
      await json(route, {
        processDefinitionPath: 'old-identity.zip',
        processDefinitionKey: 'old-identity',
      })
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByLabel('审批名称', { exact: true }).fill('旧身份未保存内容')
  await flowStep(page)
  const uploading = page.waitForRequest('**/uploadProcessDefinition')
  await file(page, 'old-identity.zip')
  await uploading
  await page
    .context()
    .addCookies([
      { name: 'lingshu_oa_client_entry', value: 'replacement-entry', url: e2eCookieURL() },
    ])
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(page).toHaveURL(/\/workbench$/)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const oldResponse = page.waitForResponse('**/uploadProcessDefinition')
  gate.resolve()
  await oldResponse
  await page.goto('/system/processSet/processTemplate')
  await page.locator('.el-table__row').getByRole('button', { name: '编辑', exact: true }).click()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')
  await flowStep(page)
  await expect(page.getByText('opaque/old.zip')).toBeVisible()
  await expect(page.getByText('old-identity.zip')).toHaveCount(0)
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('编辑既有模板配置节点审批人并整体保存，部门负责人来源不带目标', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)

  await expect(page.getByText('此处规则将覆盖流程 zip 中的 assignee')).toBeVisible()
  const row = page.locator('.approver-row').filter({ hasText: '部门审批' })
  await expect(row).toBeVisible()
  await expect(row.getByText('写死审批人：lisi')).toBeVisible()

  await row.locator('.el-select').first().click()
  await page.getByRole('option', { name: '部门负责人', exact: true }).click()
  await expect(row.getByText('按发起人所在部门的负责人解析')).toBeVisible()

  await page.getByRole('button', { name: '保存审批人配置', exact: true }).click()
  await expect(page.getByText('审批人配置已保存')).toBeVisible()
  expect(h.approverWrites).toEqual([
    [{ taskDefinitionKey: 'dept-approve', sourceType: 'DEPT_LEADER' }],
  ])
  expect(h.errors).toEqual([])
})

test('配置角色来源要选目标，保存载荷带 targetId', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)

  const row = page.locator('.approver-row').filter({ hasText: '部门审批' })
  await expect(row).toBeVisible()
  await row.locator('.el-select').first().click()
  await page.getByRole('option', { name: '角色', exact: true }).click()
  await expect(page.getByRole('button', { name: '保存审批人配置', exact: true })).toBeDisabled()

  await row.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '审批主管', exact: true }).click()
  await page.getByRole('button', { name: '保存审批人配置', exact: true }).click()
  await expect(page.getByText('审批人配置已保存')).toBeVisible()
  expect(h.approverWrites).toEqual([
    [{ taskDefinitionKey: 'dept-approve', sourceType: 'ROLE', targetId: 7 }],
  ])
  expect(h.errors).toEqual([])
})

test('上传解析不出 BPMN 的 zip 明示不可发布', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page, {
    upload: (route) =>
      json(route, {
        processDefinitionPath: 'opaque/nobpmn.zip',
        processDefinitionKey: 'nobpmn',
        userTasks: [],
      }),
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await flowStep(page)
  await file(page, 'nobpmn.zip')
  await expect(page.getByText('流程 zip 解析不出 BPMN 节点，保存后模板不可发布')).toBeVisible()
  await expect(page.getByRole('button', { name: '保存审批人配置', exact: true })).toBeDisabled()
  expect(h.errors).toEqual([])
})

test('从空白可视化创建单级审批：加号插入节点、编辑属性，保存后重开还原结构', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const savedRecord: Record<string, unknown> = {}
  const h = await setup(page, { record: savedRecord })
  await page.goto('/system/processSet/templateSet')
  await page.getByLabel('审批名称', { exact: true }).fill('可视化单级审批')
  await page.getByText('请选择审批类型', { exact: true }).click()
  await page.getByRole('option', { name: '请假', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()

  await expect(page.locator('.flow-canvas')).toBeVisible()
  await page.getByRole('button', { name: '添加审批节点', exact: true }).click()
  const node = page.locator('.flow-node[data-node-id="node_1"]')
  await expect(node).toContainText('审批节点 1')
  await expect(node).toContainText('未配置审批人')
  await node.click()
  await page.locator('#design-node-name').fill('部门负责人审批')
  await page
    .locator('.flow-property-field')
    .filter({ hasText: '审批人来源' })
    .locator('.el-select')
    .click()
  await page.getByRole('option', { name: '部门负责人', exact: true }).click()
  await expect(node).toContainText('部门负责人审批')
  await expect(node).toContainText('部门负责人')

  await toPublishCheck(page)
  await expect(page.getByText('共 1 个审批节点，最长审批路径 1 步，分支 0 个')).toBeVisible()
  await expect(
    page.getByText(
      '当前账号没有模拟运行权限（process:template:simulate），无法选择申请人或运行模拟。',
    ),
  ).toBeVisible()
  await expect(page.getByText('保存后读取发布检查，展示与当前生效版本的差异。')).toBeVisible()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)

  expect(h.saved).toHaveLength(1)
  const payload = h.saved[0]!
  expect(payload).toMatchObject({ name: '可视化单级审批', processSource: 'VISUAL', status: 0 })
  const design = JSON.parse(payload.designDefinition as string)
  expect(design).toEqual({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门负责人审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
    ],
  })

  Object.assign(savedRecord, payload, {
    id: 101,
    versionNo: 1,
    formProps: '[]',
    formOptions: '{}',
  })
  await page.goto('/system/processSet/templateSet?id=101')
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('可视化单级审批')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  const restored = page.locator('.flow-node[data-node-id="node_1"]')
  await expect(restored).toContainText('部门负责人审批')
  await expect(restored).toContainText('部门负责人')
  await expect(page.getByText('模板名称：')).toHaveCount(0)
  expect(h.errors).toEqual([])
})

test('可视化条件分支：展示业务名称、编辑阈值与优先级，默认分支固定末尾不可删除', async ({
  page,
}) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const amountFormProps = JSON.stringify([
    { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
  ])
  const conditionDesign = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门负责人审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '金额分流',
        branches: [
          {
            id: 'branch_1',
            name: '超过 5000 元加审',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
            nodes: [
              {
                id: 'node_2',
                type: 'APPROVAL',
                name: '财务负责人审批',
                approver: { sourceType: 'ROLE', targetId: 7 },
                position: { x: 0, y: 0 },
              },
            ],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 180, y: 80 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: amountFormProps,
      designDefinition: conditionDesign,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()

  const conditionNode = page.locator('.flow-node--condition[data-node-id="cond_1"]')
  await expect(conditionNode).toContainText('金额分流')
  await expect(conditionNode).toContainText('报销金额 大于 5000')
  await expect(conditionNode).toContainText('默认分支（固定末尾，不可删除）')
  await conditionNode.locator('.flow-node__name').first().click()

  const firstBranch = page.locator('.branch-editor[data-branch-id="branch_1"]')
  await expect(firstBranch.getByLabel('判断阈值')).toHaveValue('5000')
  await firstBranch.getByLabel('判断阈值').fill('8000')
  await expect(conditionNode).toContainText('报销金额 大于 8000')

  // 添加第二条条件分支并配置为超过 10000 元，再上移到第一优先级。
  const properties = page.getByRole('complementary', { name: '节点属性' })
  await properties.getByRole('button', { name: '添加条件分支', exact: true }).click()
  const secondBranch = page.locator('.branch-editor[data-branch-id="branch_2"]')
  await expect(secondBranch).toBeVisible()
  await secondBranch.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '报销金额', exact: true }).click()
  await secondBranch.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '大于', exact: true }).click()
  await secondBranch.getByLabel('判断阈值').fill('10000')
  await secondBranch.getByRole('button', { name: '上移分支条件分支 2', exact: true }).click()
  await expect
    .poll(() =>
      conditionNode
        .locator('.flow-branch')
        .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-branch-id'))),
    )
    .toEqual(['branch_2', 'branch_1', 'cond_1_default'])
  // 默认分支固定末尾，没有删除按钮。
  await expect(
    page.locator('.branch-editor--default').getByRole('button', { name: /删除/ }),
  ).toHaveCount(0)

  await toPublishCheck(page)
  await expect(
    page.getByText('共 2 个审批节点，最长审批路径 2 步，分支 2 个', { exact: true }),
  ).toBeVisible()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes[1].branches.map((branch: { id: string }) => branch.id)).toEqual([
    'branch_2',
    'branch_1',
  ])
  expect(saved.nodes[1].branches[0].groups[0].conditions[0]).toMatchObject({
    field: 'amount',
    operator: 'GT',
    value: '10000',
  })
  expect(saved.nodes[1].defaultBranch.id).toBe('cond_1_default')
  expect(h.errors).toEqual([])
})

test('分支优先级支持桌面拖动并保持默认分支固定末尾，嵌套分支同样可拖动', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const amountFormProps = JSON.stringify([
    { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
  ])
  const nestedDesign = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '外层分流',
        branches: [
          {
            id: 'branch_1',
            name: '一',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '1000' }] }],
            nodes: [
              {
                id: 'cond_2',
                type: 'CONDITION',
                name: '嵌套分流',
                branches: [
                  {
                    id: 'branch_2a',
                    name: '甲',
                    groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '2000' }] }],
                    nodes: [
                      {
                        id: 'node_1',
                        type: 'APPROVAL',
                        name: '财务审批',
                        approver: { sourceType: 'DEPT_LEADER' },
                        position: { x: 0, y: 0 },
                      },
                    ],
                  },
                  {
                    id: 'branch_2b',
                    name: '乙',
                    groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '3000' }] }],
                    nodes: [],
                  },
                ],
                defaultBranch: { id: 'cond_2_default', name: '默认分支', nodes: [] },
                position: { x: 0, y: 60 },
              },
            ],
          },
          {
            id: 'branch_2',
            name: '二',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '4000' }] }],
            nodes: [],
          },
          {
            id: 'branch_3',
            name: '三',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
            nodes: [],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 180, y: 80 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: amountFormProps,
      designDefinition: nestedDesign,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()

  const conditionNode = page.locator('.flow-node--condition[data-node-id="cond_1"]')
  await conditionNode.locator('.flow-node__name').first().click()
  const properties = page.getByRole('complementary', { name: '节点属性' })
  const branchEditor = (branchId: string) =>
    page.locator(`.branch-editor[data-branch-id="${branchId}"]`)
  const dragBranch = async (branchId: string, target: ReturnType<typeof branchEditor>) => {
    const dataTransfer = await page.evaluateHandle(() => new DataTransfer())
    const handle = branchEditor(branchId).locator('[data-drag-handle="branch"]')
    await handle.dispatchEvent('dragstart', { dataTransfer })
    await target.dispatchEvent('dragover', { dataTransfer })
    await target.dispatchEvent('drop', { dataTransfer })
    await handle.dispatchEvent('dragend', { dataTransfer })
  }

  // 拖动 branch_3 到 branch_1 位置：三 → 一 → 二。
  await dragBranch('branch_3', branchEditor('branch_1'))
  await expect
    .poll(() =>
      properties
        .locator('.branch-editor:not(.branch-editor--default)')
        .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-branch-id'))),
    )
    .toEqual(['branch_3', 'branch_1', 'branch_2'])
  await expect
    .poll(() =>
      conditionNode
        .locator(':scope > .flow-branches > .flow-branch')
        .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-branch-id'))),
    )
    .toEqual(['branch_3', 'branch_1', 'branch_2', 'cond_1_default'])

  // 默认分支没有拖动手柄，不可拖动/删除；把分支拖到默认分支不改变顺序。
  const defaultBranch = properties.locator('.branch-editor--default')
  await expect(defaultBranch).toHaveAttribute('data-default-branch', 'true')
  await expect(defaultBranch.locator('[data-drag-handle="branch"]')).toHaveCount(0)
  await expect(defaultBranch.getByRole('button', { name: /删除/ })).toHaveCount(0)
  await dragBranch('branch_2', defaultBranch)
  await expect
    .poll(() =>
      properties
        .locator('.branch-editor:not(.branch-editor--default)')
        .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-branch-id'))),
    )
    .toEqual(['branch_3', 'branch_1', 'branch_2'])

  // 嵌套条件节点的分支同样支持拖动：乙 → 甲。
  await page
    .locator('.flow-node--condition[data-node-id="cond_2"]')
    .locator('.flow-node__name')
    .first()
    .click()
  await expect(properties.locator('.branch-editor[data-branch-id="branch_2a"]')).toBeVisible()
  await dragBranch('branch_2b', branchEditor('branch_2a'))
  await expect
    .poll(() =>
      properties
        .locator('.branch-editor:not(.branch-editor--default)')
        .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-branch-id'))),
    )
    .toEqual(['branch_2b', 'branch_2a'])
  await expect(properties.locator('.branch-editor--default')).toContainText(
    '默认分支（固定末尾，不可删除）',
  )

  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes[0].branches.map((branch: { id: string }) => branch.id)).toEqual([
    'branch_3',
    'branch_1',
    'branch_2',
  ])
  expect(
    saved.nodes[0].branches[1].nodes[0].branches.map((branch: { id: string }) => branch.id),
  ).toEqual(['branch_2b', 'branch_2a'])
  expect(saved.nodes[0].defaultBranch.id).toBe('cond_1_default')
  expect(saved.nodes[0].branches[1].nodes[0].defaultBranch.id).toBe('cond_2_default')
  expect(h.errors).toEqual([])
})

test('九类条件字段编辑器：单选多选选项、日期区间与文本为空按类型呈现', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const formProps = JSON.stringify([
    {
      type: 'radio',
      field: 'level',
      title: '级别',
      options: [
        { label: '普通', value: 'normal' },
        { label: 'VIP', value: 'vip' },
      ],
    },
    { type: 'datePicker', field: 'needDate', title: '需要日期' },
    { type: 'input', field: 'reason', title: '事由' },
    { type: 'switch', field: 'urgent', title: '加急' },
  ])
  const design = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '综合分流',
        branches: [
          {
            id: 'branch_1',
            name: '选项分支',
            groups: [{ conditions: [{ field: 'level', operator: 'ONE_OF', value: 'normal,vip' }] }],
            nodes: [],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 0, y: 80 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps,
      designDefinition: design,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()

  const conditionNode = page.locator('.flow-node--condition[data-node-id="cond_1"]')
  await expect(conditionNode).toContainText('级别 属于其中之一 normal,vip')
  await conditionNode.locator('.flow-node__name').first().click()

  const branch = page.locator('.branch-editor[data-branch-id="branch_1"]')
  // 单选选项条件渲染为字段/比较方式/选项三列选择器。
  await expect(branch.locator('.el-select')).toHaveCount(3)

  // 切换为文本「为空」：不显示阈值输入。
  await branch.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '事由', exact: true }).click()
  await branch.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '为空', exact: true }).click()
  await expect(branch.getByLabel('判断阈值')).toHaveCount(0)
  await expect(conditionNode).toContainText('事由 为空')

  // 切换为日期「区间」：渲染日期输入与区间上限。
  await branch.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '需要日期', exact: true }).click()
  await branch.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '区间', exact: true }).click()
  const lower = branch.getByLabel('判断阈值')
  const upper = branch.getByLabel('区间上限')
  await expect(lower).toHaveAttribute('type', 'date')
  await lower.fill('2026-03-01')
  await upper.fill('2026-03-31')
  await expect(conditionNode).toContainText('需要日期 区间 2026-03-01 至 2026-03-31')

  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes[1].branches[0].groups[0].conditions[0]).toMatchObject({
    field: 'needDate',
    operator: 'BETWEEN',
    value: '2026-03-01',
    valueTo: '2026-03-31',
  })
  expect(h.errors).toEqual([])
})

test('嵌套条件分支：分支内可再插入条件节点至三层，第四层拒绝并提示', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const amountFormProps = JSON.stringify([
    { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
  ])
  const conditionDesign = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门负责人审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '金额分流',
        branches: [
          {
            id: 'branch_1',
            name: '超过 5000 元加审',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
            nodes: [
              {
                id: 'node_2',
                type: 'APPROVAL',
                name: '财务负责人审批',
                approver: { sourceType: 'ROLE', targetId: 7 },
                position: { x: 0, y: 0 },
              },
            ],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 180, y: 80 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: amountFormProps,
      designDefinition: conditionDesign,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()

  const cond1 = page.locator('.flow-node--condition[data-node-id="cond_1"]')
  const cond1Branch = cond1.locator(
    ':scope > .flow-branches > .flow-branch[data-branch-id="branch_1"]',
  )
  await cond1Branch
    .getByRole('button', { name: '在分支[超过 5000 元加审]添加条件分支', exact: true })
    .click()
  const cond2 = page.locator('.flow-node--condition[data-node-id="cond_2"]')
  await expect(cond2).toContainText('条件分支 · 第 2 层')

  const cond2Branch = cond2.locator(
    ':scope > .flow-branches > .flow-branch[data-branch-id="branch_1"]',
  )
  await cond2Branch
    .getByRole('button', { name: '在分支[条件分支 1]添加条件分支', exact: true })
    .click()
  const cond3 = page.locator('.flow-node--condition[data-node-id="cond_3"]')
  await expect(cond3).toContainText('条件分支 · 第 3 层')

  const cond3Default = cond3.locator(':scope > .flow-branches > .flow-branch--default')
  await cond3Default.getByRole('button', { name: '在默认分支添加条件分支', exact: true }).click()
  await expect(page.getByText('条件分支最多嵌套三层', { exact: true })).toBeVisible()
  await expect(page.locator('.flow-node--condition[data-node-id="cond_4"]')).toHaveCount(0)

  await cond3.locator('.flow-node__name').first().click()
  await expect(page.locator('#design-condition-name')).toHaveValue('条件分支 3')

  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes[1].branches[0].nodes[1]).toMatchObject({
    id: 'cond_2',
    type: 'CONDITION',
  })
  expect(saved.nodes[1].branches[0].nodes[1].branches[0].nodes[0]).toMatchObject({
    id: 'cond_3',
    type: 'CONDITION',
  })
  expect(h.errors).toEqual([])
})

test('发布检查阻断不可达分支，调整优先级后展示部分重叠警告', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const amountFormProps = JSON.stringify([
    { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
  ])
  const design = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门负责人审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '金额分流',
        branches: [
          {
            id: 'branch_1',
            name: '超过 5000 元加审',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
            nodes: [
              {
                id: 'node_2',
                type: 'APPROVAL',
                name: '财务负责人审批',
                approver: { sourceType: 'ROLE', targetId: 7 },
                position: { x: 0, y: 0 },
              },
            ],
          },
          {
            id: 'branch_2',
            name: '超过 10000 元加审',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '10000' }] }],
            nodes: [
              {
                id: 'node_3',
                type: 'APPROVAL',
                name: '财务总监审批',
                approver: { sourceType: 'ROLE', targetId: 7 },
                position: { x: 0, y: 0 },
              },
            ],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 180, y: 80 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: amountFormProps,
      designDefinition: design,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await toPublishCheck(page)
  await expect(
    page.getByText(
      '条件分支节点[金额分流]的分支[超过 10000 元加审]永远不可达：更高优先级分支[超过 5000 元加审]已覆盖其全部取值',
      { exact: true },
    ),
  ).toBeVisible()
  await expect(page.getByText('与 V1 相比：节点 1 项')).toBeVisible()
  await expect(page.getByText('新增审批节点[财务复核]')).toBeVisible()
  await expect(page.locator('#publish-release-note')).toBeVisible()
  await expect(page.getByRole('button', { name: '导出生成产物', exact: true })).toBeVisible()

  await page.getByRole('button', { name: '上一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()
  const conditionNode = page.locator('.flow-node--condition[data-node-id="cond_1"]')
  await conditionNode.locator('.flow-node__name').first().click()
  const properties = page.getByRole('complementary', { name: '节点属性' })
  await properties.getByRole('button', { name: '上移分支超过 10000 元加审', exact: true }).click()
  await toPublishCheck(page)
  await expect(
    page.getByText(
      '条件分支节点[金额分流]的分支[超过 5000 元加审]与更高优先级分支[超过 10000 元加审]存在部分重叠，重叠取值按更高优先级分支流转',
      { exact: true },
    ),
  ).toBeVisible()
  expect(h.errors).toEqual([])
})

test('多级顺序审批：复制、上下移动、撤销重做、缩放适应与保存重开还原顺序', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const savedRecord: Record<string, unknown> = {}
  const h = await setup(page, { record: savedRecord })
  await page.goto('/system/processSet/templateSet')
  await page.getByLabel('审批名称', { exact: true }).fill('多级顺序审批')
  await page.getByText('请选择审批类型', { exact: true }).click()
  await page.getByRole('option', { name: '请假', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()

  for (let index = 0; index < 3; index++) {
    await page.getByRole('button', { name: '添加审批节点', exact: true }).click()
  }
  const properties = page.getByRole('complementary', { name: '节点属性' })
  const renameNode = async (nodeId: string, name: string) => {
    await page.locator(`.flow-node[data-node-id="${nodeId}"]`).click()
    await properties.locator('#design-node-name').fill(name)
    await properties
      .locator('.flow-property-field')
      .filter({ hasText: '审批人来源' })
      .locator('.el-select')
      .click()
    await page.getByRole('option', { name: '部门负责人', exact: true }).click()
  }
  await renameNode('node_1', 'A')
  await renameNode('node_2', 'B')
  await renameNode('node_3', 'C')
  const order = () =>
    page
      .locator('.flow-canvas__content > .flow-node[data-node-id]')
      .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-node-id')))
  await expect.poll(order).toEqual(['node_1', 'node_2', 'node_3'])

  // 复制节点：新 id 插在原节点之后，可撤销重做。
  await page.locator('.flow-node[data-node-id="node_2"]').click()
  await properties.getByRole('button', { name: '复制节点', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_2', 'node_4', 'node_3'])
  await expect(page.locator('.flow-node[data-node-id="node_4"]')).toContainText('B 副本')
  await page.getByRole('button', { name: '撤销', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_2', 'node_3'])
  await page.getByRole('button', { name: '重做', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_2', 'node_4', 'node_3'])

  // 删除复制出的审批节点（无子节点不弹影响确认）。
  await page.locator('.flow-node[data-node-id="node_4"]').click()
  await properties.getByRole('button', { name: '删除节点', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_2', 'node_3'])

  // 调整顺序 A → B → C 为 C → A → B，并验证撤销重做。
  await page.locator('.flow-node[data-node-id="node_3"]').click()
  await properties.getByRole('button', { name: '上移节点', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_3', 'node_2'])
  await properties.getByRole('button', { name: '上移节点', exact: true }).click()
  await expect.poll(order).toEqual(['node_3', 'node_1', 'node_2'])
  await expect(properties.getByRole('button', { name: '上移节点', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: '撤销', exact: true }).click()
  await expect.poll(order).toEqual(['node_1', 'node_3', 'node_2'])
  await page.getByRole('button', { name: '重做', exact: true }).click()
  await expect.poll(order).toEqual(['node_3', 'node_1', 'node_2'])

  // 缩放、平移与适应画布。
  const zoomText = page.locator('.flow-canvas__zoom')
  await expect(zoomText).toHaveText('100%')
  await page.getByRole('button', { name: '放大画布', exact: true }).click()
  await expect(zoomText).toHaveText('110%')
  await page.getByRole('button', { name: '缩小画布', exact: true }).click()
  await expect(zoomText).toHaveText('99%')
  const viewport = page.locator('.flow-canvas__viewport')
  const beforePan = await viewport.getAttribute('style')
  await page.locator('.flow-canvas').hover({ position: { x: 12, y: 120 } })
  await page.mouse.wheel(0, 120)
  await expect.poll(() => viewport.getAttribute('style')).not.toBe(beforePan)
  await page.getByRole('button', { name: '适应画布', exact: true }).click()
  await expect(zoomText).toHaveText('100%')
  await expect(viewport).toHaveAttribute('style', /scale\(1\)/)

  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const payload = h.saved[0]!
  const design = JSON.parse(payload.designDefinition as string)
  expect(design.nodes.map((node: { id: string }) => node.id)).toEqual([
    'node_3',
    'node_1',
    'node_2',
  ])
  expect(design.nodes.map((node: { name: string }) => node.name)).toEqual(['C', 'A', 'B'])

  // 保存后重开还原结构顺序。
  Object.assign(savedRecord, payload, {
    id: 101,
    versionNo: 1,
    formProps: '[]',
    formOptions: '{}',
  })
  await page.goto('/system/processSet/templateSet?id=101')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()
  await expect.poll(order).toEqual(['node_3', 'node_1', 'node_2'])
  await expect(page.locator('.flow-node[data-node-id="node_3"]')).toContainText('C')
  expect(h.errors).toEqual([])
})

test('删除含子节点的条件结构与分支前显示影响数量，可取消并可撤销恢复', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await page.goto('/system/processSet/templateSet')
  await page.getByLabel('审批名称', { exact: true }).fill('条件删除影响')
  await page.getByText('请选择审批类型', { exact: true }).click()
  await page.getByRole('option', { name: '请假', exact: true }).click()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '添加条件分支', exact: true }).click()
  await page.getByRole('button', { name: '在分支[条件分支 1]添加审批节点', exact: true }).click()
  await page
    .locator('.flow-node--condition[data-node-id="cond_1"] .flow-node__name')
    .first()
    .click()
  const properties = page.getByRole('complementary', { name: '节点属性' })
  await expect(properties).toContainText('删除该条件节点将同时移除 2 个分支和 1 个下级节点')
  await expect(properties).toContainText('删除将影响 1 个节点')

  // 取消删除保留结构。
  await properties.getByRole('button', { name: '删除节点', exact: true }).click()
  const confirmBox = page.locator('.el-message-box')
  await expect(confirmBox).toContainText(
    '删除条件分支节点[条件分支 1]将同时删除 2 个分支和 1 个下级节点，确认删除？',
  )
  await confirmBox.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.locator('.flow-node--condition[data-node-id="cond_1"]')).toBeVisible()

  // 确认删除后结构移除，可撤销恢复。
  await properties.getByRole('button', { name: '删除节点', exact: true }).click()
  await page
    .locator('.el-message-box')
    .getByRole('button', { name: '确认删除', exact: true })
    .click()
  await expect(page.locator('.flow-node--condition[data-node-id="cond_1"]')).toHaveCount(0)
  await page.getByRole('button', { name: '撤销', exact: true }).click()
  await expect(page.locator('.flow-node--condition[data-node-id="cond_1"]')).toBeVisible()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toBeVisible()

  // 删除含节点分支前显示影响数量。
  await page
    .locator('.flow-node--condition[data-node-id="cond_1"] .flow-node__name')
    .first()
    .click()
  await properties.getByRole('button', { name: '删除分支条件分支 1', exact: true }).click()
  await expect(page.locator('.el-message-box')).toContainText(
    '删除分支[条件分支 1]将同时删除分支内 1 个节点，确认删除？',
  )
  await page.locator('.el-message-box').getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.locator('.branch-editor[data-branch-id="branch_1"]')).toBeVisible()
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('手机端在抽屉中编辑节点属性并调整顺序后保存', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) > 768, '验证手机抽屉编辑')
  const design = JSON.stringify({
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'node_2',
        type: 'APPROVAL',
        name: '财务审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 180, y: 0 },
      },
    ],
  })
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: '[]',
      designDefinition: design,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()
  await expect(
    page.getByText('提示：流程设计画布较宽，建议在桌面端操作；手机端可在抽屉中编辑节点属性。'),
  ).toBeVisible()
  await expect(page.locator('.flow-properties')).toHaveCount(0)

  await page.locator('.flow-node[data-node-id="node_1"]').click()
  const drawer = page.getByRole('dialog', { name: '节点属性' })
  await expect(drawer).toBeVisible()
  await drawer.locator('#design-node-name').fill('手机改名')
  await drawer.getByRole('button', { name: '下移节点', exact: true }).click()
  const order = () =>
    page
      .locator('.flow-canvas__content > .flow-node[data-node-id]')
      .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('data-node-id')))
  await expect.poll(order).toEqual(['node_2', 'node_1'])
  await page.keyboard.press('Escape')
  await expect(drawer).toBeHidden()

  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes.map((node: { id: string }) => node.id)).toEqual(['node_2', 'node_1'])
  expect(saved.nodes[1].name).toBe('手机改名')
  expect(h.errors).toEqual([])
})

async function openNewVisual(page: Page, name: string, business = false) {
  await page.goto('/system/processSet/templateSet')
  await page.getByLabel('审批名称', { exact: true }).fill(name)
  await page.getByText('请选择审批类型', { exact: true }).click()
  await page.getByRole('option', { name: '请假', exact: true }).click()
  if (business) {
    await page
      .locator('.el-form-item')
      .filter({ has: page.locator('label[for="template-purpose"]') })
      .locator('.el-select__wrapper')
      .click()
    await page.getByRole('option', { name: '指定业务单据', exact: true }).click()
    await page
      .locator('.el-form-item')
      .filter({ has: page.locator('label[for="template-business-type"]') })
      .locator('.el-select__wrapper')
      .click()
    await page.getByRole('option', { name: '报销单', exact: true }).click()
  }
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  if (business) {
    await expect(
      page.getByText('业务单据审批由业务模块提供表单与取值', { exact: false }),
    ).toBeVisible()
  } else {
    await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  }
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()
}
function approvalNodesOf(design: {
  nodes?: Array<Record<string, unknown>>
}): Array<Record<string, unknown>> {
  const walk = (nodes: Array<Record<string, unknown>> = []): Array<Record<string, unknown>> =>
    nodes.flatMap((node) => {
      if (node.type === 'APPROVAL') return [node]
      const branches = (node.branches as Array<{ nodes?: Array<Record<string, unknown>> }>) ?? []
      const defaultBranch = node.defaultBranch as { nodes?: Array<Record<string, unknown>> } | null
      return [
        ...branches.flatMap((branch) => walk(branch.nodes ?? [])),
        ...walk(defaultBranch?.nodes ?? []),
      ]
    })
  return walk(design.nodes)
}
async function bindApproverIn(
  page: Page,
  container: ReturnType<Page['locator']>,
  sourceLabel: string,
  targetLabel?: string,
) {
  await container
    .locator('.flow-property-field')
    .filter({ hasText: /^审批人来源/ })
    .locator('.el-select')
    .click()
  await page.getByRole('option', { name: sourceLabel, exact: true }).click()
  if (targetLabel) {
    const label = sourceLabel === '角色' ? '角色' : sourceLabel === '岗位' ? '岗位' : '指定人员'
    await container
      .locator('.flow-property-field')
      .filter({ hasText: new RegExp(`^${label}`) })
      .locator('.el-select')
      .click()
    await page.getByRole('option', { name: targetLabel, exact: true }).click()
  }
}
async function bindApprover(page: Page, nodeId: string, sourceLabel: string, targetLabel?: string) {
  await page.locator(`.flow-node[data-node-id="${nodeId}"]`).click()
  const properties = page.getByRole('complementary', { name: '节点属性' })
  await bindApproverIn(page, properties, sourceLabel, targetLabel)
}

test('保存冲突保留本页内容并展示查看最新版本入口，不自动合并也不覆盖', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page, {
    save: (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 201,
          message: '审批模板已被其他管理员更新，请查看最新版后重试',
        }),
      }),
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByLabel('审批名称', { exact: true }).fill('本页未保存内容')
  await flowStep(page)
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expect(
    page.getByRole('heading', { name: '审批模板已被其他管理员更新', exact: true }),
  ).toBeVisible()
  await expect(page.getByText('本页未保存内容已保留供对照', { exact: false })).toBeVisible()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('本页未保存内容')
  expect(h.saved[0]).toMatchObject({ id: '97', revision: 3 })
  expect(h.saved[0]).not.toMatchObject({ name: '自动合并' })
  const popupPromise = page.waitForEvent('popup')
  await page.getByRole('button', { name: '查看最新版本', exact: true }).click()
  const popup = await popupPromise
  await popup.waitForLoadState()
  expect(popup.url()).toContain('/system/processSet/templateSet?id=97')
  expect(h.errors).toEqual([])
})

test('从范例创建四个流程范例：结构独立、编辑保存并重开还原', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const savedRecord: Record<string, unknown> = {}
  const h = await setup(page, { record: savedRecord })
  const cases = [
    {
      label: '单级审批',
      name: '范例单级审批',
      editNode: 'node_1',
      newName: '单级审批人',
      approvals: 1,
      check: async () => {
        await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('负责人审批')
        await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText(
          '未配置审批人',
        )
      },
    },
    {
      label: '多级审批',
      name: '范例多级审批',
      editNode: 'node_2',
      newName: '分管副总',
      approvals: 3,
      check: async () => {
        await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText(
          '部门负责人审批',
        )
        await expect(page.locator('.flow-node[data-node-id="node_2"]')).toContainText(
          '分管领导审批',
        )
        await expect(page.locator('.flow-node[data-node-id="node_3"]')).toContainText('总经理审批')
      },
    },
    {
      label: '金额分级审批',
      name: '范例金额分级审批',
      editNode: 'node_2',
      newName: '财务复核',
      approvals: 2,
      check: async () => {
        await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText(
          '部门负责人审批',
        )
        const condition = page.locator('.flow-node--condition[data-node-id="cond_1"]')
        await expect(condition).toContainText('金额分级')
        await expect(condition.locator('.flow-branch[data-branch-id="branch_1"]')).toContainText(
          '超过 5000 元加审',
        )
        await expect(condition.locator('.flow-branch[data-branch-id="branch_1"]')).toContainText(
          '未选字段 大于 5000',
        )
        await expect(condition.locator('.flow-node[data-node-id="node_2"]')).toContainText(
          '财务负责人审批',
        )
        await expect(
          condition.locator('.flow-branch[data-branch-id="cond_1_default"]'),
        ).toContainText('默认分支（固定末尾，不可删除）')
      },
    },
    {
      label: '部门分流审批',
      name: '范例部门分流审批',
      editNode: 'node_1',
      newName: '研发部审批',
      approvals: 2,
      check: async () => {
        const condition = page.locator('.flow-node--condition[data-node-id="cond_1"]')
        await expect(condition).toContainText('部门分流')
        await expect(condition.locator('.flow-branch[data-branch-id="branch_1"]')).toContainText(
          '属于指定部门',
        )
        await expect(condition.locator('.flow-branch[data-branch-id="branch_1"]')).toContainText(
          '未选字段 属于 未填阈值',
        )
        await expect(condition.locator('.flow-node[data-node-id="node_1"]')).toContainText(
          '指定部门负责人审批',
        )
        await expect(
          condition.locator('.flow-branch[data-branch-id="cond_1_default"]'),
        ).toContainText('其他部门负责人审批')
      },
    },
  ]

  for (const item of cases) {
    await openNewVisual(page, item.name)
    await page.getByRole('button', { name: `从范例创建：${item.label}`, exact: true }).click()
    await item.check()

    await page.locator(`.flow-node[data-node-id="${item.editNode}"]`).click()
    await page.locator('#design-node-name').fill(item.newName)
    await toPublishCheck(page)
    await expect(page.locator('.publish-issue.is-blocking')).not.toHaveCount(0)
    await page.getByRole('button', { name: '提交保存', exact: true }).click()
    await expectSavedStay(page)

    const payload = h.saved.at(-1)!
    expect(payload).toMatchObject({ name: item.name, processSource: 'VISUAL', status: 0 })
    const design = JSON.parse(payload.designDefinition as string)
    const approvals = approvalNodesOf(design)
    expect(approvals).toHaveLength(item.approvals)
    for (const node of approvals) expect(node.approver).toEqual({ sourceType: '' })
    expect(JSON.stringify(design)).toContain(item.newName)

    Object.assign(savedRecord, payload, {
      id: 101,
      versionNo: 1,
      formProps: '[]',
      formOptions: '{}',
    })
    await page.goto('/system/processSet/templateSet?id=101')
    await page.getByRole('button', { name: '下一步', exact: true }).click()
    await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: '下一步', exact: true }).click()
    await expect(page.locator('.flow-canvas')).toBeVisible()
    await expect(page.locator(`.flow-node[data-node-id="${item.editNode}"]`)).toContainText(
      item.newName,
    )
  }
  expect(h.saved).toHaveLength(4)
  expect(new Set(h.saved.map((item) => item.designDefinition)).size).toBe(4)
  expect(h.errors).toEqual([])
})

test('金额分级范例绑定审批人与条件字段后发布检查通过并可保存重开', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const savedRecord: Record<string, unknown> = {}
  const h = await setup(page, { record: savedRecord })
  await openNewVisual(page, '范例金额分级绑定', true)
  await page.getByRole('button', { name: '从范例创建：金额分级审批', exact: true }).click()

  await bindApprover(page, 'node_1', '部门负责人')
  await bindApprover(page, 'node_2', '角色', '审批主管')
  await page
    .locator('.flow-node--condition[data-node-id="cond_1"] .flow-node__name')
    .first()
    .click()
  const branch = page.locator('.branch-editor[data-branch-id="branch_1"]')
  await branch.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '报销合计', exact: true }).click()
  await branch.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '大于', exact: true }).click()
  await expect(branch.getByLabel('判断阈值')).toHaveValue('5000')
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('部门负责人')
  await expect(page.locator('.flow-node[data-node-id="node_2"]')).toContainText('角色：审批主管')

  await toPublishCheck(page)
  await expect(page.locator('.publish-issue.is-blocking')).toHaveCount(0)
  await expect(
    page.getByText('共 2 个审批节点，最长审批路径 2 步，分支 1 个', { exact: true }),
  ).toBeVisible()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  const payload = h.saved[0]!
  expect(payload).toMatchObject({
    purpose: 'BUSINESS',
    businessType: 'expense.claim',
    processSource: 'VISUAL',
  })
  const design = JSON.parse(payload.designDefinition as string)
  expect(design.nodes[0].approver).toEqual({ sourceType: 'DEPT_LEADER' })
  expect(design.nodes[1].branches[0].nodes[0].approver).toEqual({
    sourceType: 'ROLE',
    targetId: 7,
  })
  expect(design.nodes[1].branches[0].groups[0].conditions[0]).toMatchObject({
    field: 'totalAmount',
    operator: 'GT',
    value: '5000',
  })

  Object.assign(savedRecord, payload, {
    id: 102,
    versionNo: 1,
    templatePurpose: payload.purpose,
    templateBusinessType: payload.businessType,
  })
  await page.goto('/system/processSet/templateSet?id=102')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(
    page.getByText('业务单据审批由业务模块提供表单与取值', { exact: false }),
  ).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-node[data-node-id="node_2"]')).toContainText('角色：审批主管')
  await toPublishCheck(page)
  await expect(page.locator('.publish-issue.is-blocking')).toHaveCount(0)
  expect(h.errors).toEqual([])
})

test('部门分流范例绑定审批人与部门字段后发布检查通过', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await openNewVisual(page, '范例部门分流绑定', true)
  await page.getByRole('button', { name: '从范例创建：部门分流审批', exact: true }).click()

  await bindApprover(page, 'node_1', '部门负责人')
  await bindApprover(page, 'node_2', '角色', '审批主管')
  await page
    .locator('.flow-node--condition[data-node-id="cond_1"] .flow-node__name')
    .first()
    .click()
  const branch = page.locator('.branch-editor[data-branch-id="branch_1"]')
  await branch.locator('.el-select').nth(0).click()
  await page.getByRole('option', { name: '申请部门', exact: true }).click()
  await branch.locator('.el-select').nth(1).click()
  await page.getByRole('option', { name: '属于', exact: true }).click()
  await branch.getByLabel('判断阈值').fill('801')
  await expect(page.locator('.flow-node--condition[data-node-id="cond_1"]')).toContainText(
    '申请部门 属于 801',
  )

  await toPublishCheck(page)
  await expect(page.locator('.publish-issue.is-blocking')).toHaveCount(0)
  await expect(
    page.getByText('共 2 个审批节点，最长审批路径 1 步，分支 1 个', { exact: true }),
  ).toBeVisible()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  const design = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(design.nodes[0].branches[0].groups[0].conditions[0]).toMatchObject({
    field: 'applicantDeptId',
    operator: 'IN',
    value: '801',
  })
  expect(design.nodes[0].branches[0].nodes[0].approver).toEqual({ sourceType: 'DEPT_LEADER' })
  expect(design.nodes[0].defaultBranch.nodes[0].approver).toEqual({
    sourceType: 'ROLE',
    targetId: 7,
  })
  expect(h.errors).toEqual([])
})

test('已有设计应用范例先确认，取消保留、确认替换并可撤销', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setup(page)
  await openNewVisual(page, '范例替换确认')

  await page.getByRole('button', { name: '从范例创建：单级审批', exact: true }).click()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('负责人审批')
  await page.locator('.flow-node[data-node-id="node_1"]').click()
  await page.locator('#design-node-name').fill('单级改名')

  await page.getByRole('button', { name: '从范例创建：多级审批', exact: true }).click()
  const confirmBox = page.locator('.el-message-box')
  await expect(confirmBox).toContainText('应用范例[多级审批]将替换当前设计')
  await confirmBox.getByRole('button', { name: '保留当前设计', exact: true }).click()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('单级改名')
  await expect(page.locator('.flow-node[data-node-id="node_2"]')).toHaveCount(0)

  await page.getByRole('button', { name: '从范例创建：多级审批', exact: true }).click()
  await page
    .locator('.el-message-box')
    .getByRole('button', { name: '确认替换', exact: true })
    .click()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('部门负责人审批')
  await expect(page.locator('.flow-node[data-node-id="node_2"]')).toContainText('分管领导审批')
  await expect(page.locator('.flow-node[data-node-id="node_3"]')).toContainText('总经理审批')

  await page.getByRole('button', { name: '撤销', exact: true }).click()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('单级改名')
  await expect(page.locator('.flow-node[data-node-id="node_2"]')).toHaveCount(0)

  await page.getByRole('button', { name: '从范例创建：空白', exact: true }).click()
  await expect(page.locator('.el-message-box')).toContainText('应用空白设计将替换当前设计')
  await page
    .locator('.el-message-box')
    .getByRole('button', { name: '确认替换', exact: true })
    .click()
  await expect(page.locator('.flow-node[data-node-id]')).toHaveCount(0)
  expect(h.saved).toHaveLength(0)
  expect(h.errors).toEqual([])
})

test('手机端从范例创建并在抽屉中绑定节点后保存', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) > 768, '验证手机抽屉编辑')
  const h = await setup(page)
  await openNewVisual(page, '手机范例审批')
  await page.getByRole('button', { name: '从范例创建：单级审批', exact: true }).click()
  await expect(page.locator('.flow-node[data-node-id="node_1"]')).toContainText('负责人审批')
  await page.locator('.flow-node[data-node-id="node_1"]').click()
  const drawer = page.getByRole('dialog', { name: '节点属性' })
  await expect(drawer).toBeVisible()
  await drawer.locator('#design-node-name').fill('手机范例审批')
  await bindApproverIn(page, drawer, '部门负责人')
  await drawer.getByRole('button', { name: '关闭此对话框' }).click()
  await expect(drawer).toBeHidden()
  await toPublishCheck(page)
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  const design = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(design.nodes[0]).toMatchObject({
    name: '手机范例审批',
    approver: { sourceType: 'DEPT_LEADER' },
  })
  expect(h.errors).toEqual([])
})

async function jsonMessage(route: Route, code: number, message: string) {
  await route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ code, message }),
  })
}

async function setupWindows(
  page: Page,
  context: BrowserContext,
  options: { failUpdates?: boolean } = {},
) {
  const errors: string[] = []
  const record: Record<string, unknown> = {
    id: '97',
    name: '模板时序测试',
    processTypeId: 1,
    status: 0,
    description: '保留原说明',
    iconUrl: '',
    formProps: '[]',
    formOptions: '{}',
    processSource: 'VISUAL',
    designDefinition: '{"version":1,"nodes":[]}',
    revision: 2,
    templatePurpose: 'GENERAL',
    versionNo: 1,
  }
  const saves: Record<string, unknown>[] = []
  let schedulePending = false
  let failUpdates = options.failUpdates === true
  const captureErrors = (target: Page) => {
    target.on('pageerror', (error) => {
      if (!isKnownBrowserNoise(error.message)) errors.push(error.message)
    })
  }
  captureErrors(page)
  context.on('page', captureErrors)
  await context.addCookies([
    { name: 'lingshu_oa_client_token', value: 'edit-token', url: e2eCookieURL() },
    { name: 'lingshu_oa_client_refresh_token', value: 'edit-refresh', url: e2eCookieURL() },
    { name: 'lingshu_oa_client_entry', value: 'edit-opening', url: e2eCookieURL() },
  ])
  await context.clock.install({ time: new Date('2026-12-31T10:00:00+08:00') })
  await context.route('**/dev-api/**', async (route) => {
    const path = new URL(route.request().url()).pathname.replace('/dev-api', '')
    if (path === '/admin/system/index/info')
      return json(route, {
        name: 'Alice',
        permissions: [
          'process:template:add',
          'process:template:edit',
          'process:template:remove',
          'process:template:upload',
          'process:template:publish',
        ],
        menus: [
          { path: '/system/processSet', title: '审批设置', type: 0, sort: 2 },
          {
            path: '/system/processSet/processTemplate',
            parentPath: '/system/processSet',
            title: '审批模板',
            type: 1,
            sort: 2,
          },
          {
            path: '/system/processSet/templateSet',
            parentPath: '/system/processSet/processTemplate',
            title: '审批模板设置',
            type: 1,
            hidden: true,
            sort: 3,
          },
        ],
      })
    if (path === '/admin/system/index/refresh')
      return json(route, { token: 'renewed-edit-token', refreshToken: 'renewed-refresh' })
    if (path === '/admin/process/processTemplate/typeOptions')
      return json(route, [{ id: 1, name: '请假' }])
    if (path.startsWith('/admin/process/processTemplate/get/')) return json(route, record)
    if (path.startsWith('/admin/process/processTemplate/publishCheck/'))
      return json(route, {
        versionId: record.id,
        revision: record.revision,
        processSource: 'VISUAL',
        canPublish: false,
        simulationValid: false,
        blocking: [],
        warnings: [],
        infos: [],
        stats: { nodeCount: 0, longestPath: 0, branchCount: 0 },
        coverage: {
          totalBranches: 0,
          coveredBranches: 0,
          uncoveredBranches: 0,
          totalPaths: 0,
          coveredPaths: 0,
          uncoveredPaths: 0,
          branches: [],
        },
        diff: null,
      })
    if (path.startsWith('/admin/process/processTemplate/approverRules/'))
      return json(route, { userTasks: [], rules: [] })
    if (path === '/admin/process/processTemplate/ruleTargets')
      return json(route, { roles: [], posts: [], users: [] })
    if (path === '/admin/process/processTemplate/conditionFields') return json(route, [])
    if (path === '/admin/process/processTemplate/fragments')
      return json(route, { current: 1, size: 50, total: 0, records: [] })
    if (
      path === '/admin/process/processTemplate/save' ||
      path === '/admin/process/processTemplate/update'
    ) {
      const payload = route.request().postDataJSON() as Record<string, unknown>
      saves.push(payload)
      if (failUpdates && route.request().method() === 'PUT') return route.abort('failed')
      if (schedulePending) {
        return jsonMessage(route, 201, '模板已预约发布，取消预约后才能修改')
      }
      if (route.request().method() === 'POST') {
        Object.assign(record, payload, { id: '98', revision: 0 })
        return json(route, { id: '98', revision: 0 })
      }
      if (payload.revision !== record.revision) {
        return jsonMessage(route, 201, '审批模板已被其他管理员更新，请查看最新版后重试')
      }
      Object.assign(record, payload, { revision: (record.revision as number) + 1 })
      return json(route, { id: payload.id, revision: record.revision })
    }
    if (path === '/admin/process/processTemplate/1/10')
      return json(route, { records: [record], total: 1, pages: 1 })
    if (path.startsWith('/admin/process/findPending/'))
      return json(route, { records: [], total: 0, pages: 0 })
    if (
      path.startsWith('/admin/process/findProcessed/') ||
      path.startsWith('/admin/process/findStarted/') ||
      path.startsWith('/admin/process/findCarbonCopied/')
    )
      return json(route, { records: [], total: 0, pages: 0 })
    if (await fulfillNoticeUnread(route, path)) return
    if (await fulfillCommonRequest(route, path)) return
    throw new Error(`Unexpected request ${path}`)
  })
  return {
    record,
    saves,
    errors,
    lock: () => {
      schedulePending = true
      record.publishSchedule = {
        id: 1,
        status: 'PENDING',
        scheduledAt: '2027-01-01T12:00:00',
      }
    },
    failUpdates: (value: boolean) => {
      failUpdates = value
    },
  }
}

test('双窗口：停编 30 秒自动保存，修订冲突保留本页修改并暂停保存', async ({ page, context }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setupWindows(page, context)
  await page.goto('/system/processSet/templateSet?id=97')
  const second = await context.newPage()
  await second.goto('/system/processSet/templateSet?id=97')
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')
  await expect(second.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')

  await page.getByLabel('审批名称', { exact: true }).fill('窗口A自动保存')
  await expect(page.getByText('保存状态：有未保存修改', { exact: false })).toBeVisible()
  await page.clock.fastForward(29_000)
  expect(h.saves).toHaveLength(0)
  await page.clock.fastForward(1_000)
  await expect(page.getByText('保存状态：已保存', { exact: false })).toBeVisible()
  expect(h.saves).toHaveLength(1)
  expect(h.saves[0]).toMatchObject({ id: '97', revision: 2, name: '窗口A自动保存' })
  await expect(page).toHaveURL(/\/system\/processSet\/templateSet\?id=97/)
  expect(h.record.revision).toBe(3)

  await second.getByLabel('审批名称', { exact: true }).fill('窗口B本地修改')
  await second.clock.fastForward(30_000)
  await expect(
    second.getByRole('heading', { name: '审批模板已被其他管理员更新', exact: true }),
  ).toBeVisible()
  await expect(second.getByLabel('审批名称', { exact: true })).toHaveValue('窗口B本地修改')
  await expect(second.getByText('保存状态：保存冲突，已暂停保存', { exact: false })).toBeVisible()
  await expect(second.getByRole('button', { name: '立即保存', exact: true })).toBeDisabled()
  expect(h.saves).toHaveLength(2)
  expect(h.saves[1]).toMatchObject({ id: '97', revision: 2, name: '窗口B本地修改' })
  expect(h.record.name).toBe('窗口A自动保存')

  await second.clock.fastForward(60_000)
  expect(h.saves).toHaveLength(2)

  const popupPromise = second.waitForEvent('popup')
  await second.getByRole('button', { name: '查看最新版本', exact: true }).click()
  const popup = await popupPromise
  await popup.waitForLoadState()
  expect(popup.url()).toContain('/system/processSet/templateSet?id=97')
  await expect(popup.getByLabel('审批名称', { exact: true })).toHaveValue('窗口A自动保存')
  expect(h.errors).toEqual([])
})

test('双窗口：预约锁定后迟到自动保存被拒绝并暂停编辑与自动保存', async ({ page, context }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setupWindows(page, context)
  await page.goto('/system/processSet/templateSet?id=97')
  const second = await context.newPage()
  await second.goto('/system/processSet/templateSet?id=97')
  await expect(second.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')

  h.lock()
  await second.getByLabel('审批名称', { exact: true }).fill('锁定窗口本地修改')
  await second.clock.fastForward(30_000)
  await expect(
    second.getByText('模板已预约发布，取消预约后才能修改', { exact: false }),
  ).toBeVisible()
  await expect(
    second.getByText('保存状态：已预约发布，已暂停编辑与自动保存', { exact: false }),
  ).toBeVisible()
  await expect(second.getByLabel('审批名称', { exact: true })).toHaveValue('锁定窗口本地修改')
  await expect(second.getByLabel('审批名称', { exact: true })).toBeDisabled()
  await expect(second.getByRole('button', { name: '立即保存', exact: true })).toBeDisabled()
  expect(h.saves).toHaveLength(1)
  expect(h.record.name).toBe('模板时序测试')
  expect(h.record.revision).toBe(2)

  await second.clock.fastForward(60_000)
  expect(h.saves).toHaveLength(1)

  const third = await context.newPage()
  await third.goto('/system/processSet/templateSet?id=97')
  await expect(third.getByLabel('审批名称', { exact: true })).toBeDisabled()
  await expect(
    third.getByText('保存状态：已预约发布，已暂停编辑与自动保存', { exact: false }),
  ).toBeVisible()
  expect(h.errors).toEqual([])
})

test('双窗口：写入结果不明暂停编辑与重试并保留离开确认', async ({ page, context }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await setupWindows(page, context, { failUpdates: true })
  await page.goto('/system/processSet/templateSet?id=97')
  const second = await context.newPage()
  await second.goto('/system/processSet/templateSet?id=97')
  await expect(second.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')

  await second.getByLabel('审批名称', { exact: true }).fill('结果不明本地修改')
  await second.clock.fastForward(30_000)
  await expect(second.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  await expect(
    second.getByText('保存状态：保存结果待确认，已暂停编辑与重试', { exact: false }),
  ).toBeVisible()
  await expect(second.getByLabel('审批名称', { exact: true })).toBeDisabled()
  await expect(second.getByRole('button', { name: '立即保存', exact: true })).toBeDisabled()
  expect(h.saves).toHaveLength(1)
  expect(h.saves[0]).toMatchObject({ id: '97', revision: 2, name: '结果不明本地修改' })

  await second.clock.fastForward(60_000)
  expect(h.saves).toHaveLength(1)

  await second.getByRole('button', { name: '返回', exact: true }).click()
  const box = second.locator('.el-message-box')
  await expect(box).toContainText('原保存仍可能生效')
  await box.getByRole('button', { name: '继续编辑', exact: true }).click()
  await expect(second.getByText('模板保存结果待确认', { exact: true })).toBeVisible()
  await expect(page.getByLabel('审批名称', { exact: true })).toHaveValue('模板时序测试')
  expect(h.errors).toEqual([])
})

const crossBranchFormProps = JSON.stringify([
  { type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } },
])
function crossBranchDesign() {
  return {
    version: 1,
    nodes: [
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: 'A审批',
        approver: { sourceType: 'ROLE', targetId: 7 },
        selfApproval: { mode: 'DENY' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'node_2',
        type: 'APPROVAL',
        name: 'B审批',
        approver: { sourceType: 'USER', targetId: 3 },
        selfApproval: { mode: 'DENY' },
        position: { x: 0, y: 0 },
      },
      {
        id: 'cond_1',
        type: 'CONDITION',
        name: '金额分流',
        branches: [
          {
            id: 'branch_1',
            name: '大额',
            groups: [{ conditions: [{ field: 'amount', operator: 'GT', value: '5000' }] }],
            nodes: [
              {
                id: 'node_3',
                type: 'APPROVAL',
                name: 'D审批',
                approver: { sourceType: 'DEPT_LEADER' },
                selfApproval: { mode: 'DENY' },
                position: { x: 0, y: 0 },
              },
            ],
          },
        ],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 0, y: 80 },
      },
    ],
  }
}
async function openCrossBranchDesign(page: Page, extra: Record<string, unknown> = {}) {
  const h = await setup(page, {
    record: {
      ...original,
      processSource: 'VISUAL',
      formProps: crossBranchFormProps,
      designDefinition: JSON.stringify(crossBranchDesign()),
      ...extra,
    },
  })
  await page.goto('/system/processSet/templateSet?id=97')
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByText('基础组件', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.locator('.flow-canvas')).toBeVisible()
  return h
}
const branchNode = (page: Page, nodeId: string) =>
  page.locator(`.flow-branch[data-branch-id="branch_1"] .flow-node[data-node-id="${nodeId}"]`)
const topNode = (page: Page, nodeId: string) =>
  page.locator(`.flow-canvas__content > .flow-node[data-node-id="${nodeId}"]`)

test('跨分支移动先预览位置并保留审批人规则，Ctrl/Cmd+Z 撤销重做后可保存', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await openCrossBranchDesign(page)
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择节点B审批', exact: true }).check()
  const panel = page.getByRole('region', { name: '节点批量操作' })
  await expect(panel).toContainText('已选 2 个同层连续节点')

  await panel.locator('.design-move .el-select').click()
  await page
    .getByRole('option', { name: '条件分支节点[金额分流] / 分支[大额]', exact: true })
    .click()
  await expect(panel.locator('.design-move__preview')).toHaveText(
    '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 2 位），移动后该层共 3 个节点',
  )
  await panel.getByRole('button', { name: '移动所选', exact: true }).click()
  await expect(branchNode(page, 'node_1')).toContainText('角色：审批主管')
  await expect(branchNode(page, 'node_2')).toContainText('指定人员：3')
  await expect(topNode(page, 'node_1')).toHaveCount(0)
  await expect(topNode(page, 'node_2')).toHaveCount(0)

  // 键盘撤销与重做。
  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_1')).toContainText('A审批')
  await expect(topNode(page, 'node_2')).toContainText('B审批')
  await expect(branchNode(page, 'node_1')).toHaveCount(0)
  await page.keyboard.press('Control+Shift+z')
  await expect(branchNode(page, 'node_1')).toContainText('角色：审批主管')
  await expect(branchNode(page, 'node_2')).toContainText('指定人员：3')
  await expect(topNode(page, 'node_1')).toHaveCount(0)

  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await expect(page.getByRole('heading', { name: '发布检查', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  expect(saved.nodes.map((node: { id: string }) => node.id)).toEqual(['cond_1'])
  expect(saved.nodes[0].branches[0].nodes.map((node: { id: string }) => node.id)).toEqual([
    'node_3',
    'node_1',
    'node_2',
  ])
  expect(saved.nodes[0].branches[0].nodes[1].approver).toEqual({ sourceType: 'ROLE', targetId: 7 })
  expect(saved.nodes[0].branches[0].nodes[2].approver).toEqual({
    sourceType: 'USER',
    targetId: 3,
  })
  expect(saved.nodes[0].branches[0].nodes[1]).toMatchObject({
    approver: { sourceType: 'ROLE', targetId: 7 },
  })
  expect(h.errors).toEqual([])
})

test('非法跨层选择与无目标移动被阻止，批量复制删除可撤销且自动保存后可撤销', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  await page.clock.install({ time: new Date('2026-12-31T10:00:00+08:00') })
  const h = await openCrossBranchDesign(page)

  // 跨层多选被拒绝，不改动选择与设计。
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择节点D审批', exact: true }).click()
  await expect(page.locator('.el-message')).toContainText('只能选择同一层的节点')
  await expect(page.getByRole('checkbox', { name: '选择节点D审批', exact: true })).not.toBeChecked()
  await expect(topNode(page, 'node_1')).toBeVisible()
  await expect(branchNode(page, 'node_3')).toBeVisible()

  // 条件节点移动目标全部非法（循环/无变化）时提示且不丢数据。
  await page.getByRole('button', { name: '取消选择', exact: true }).click()
  await page.getByRole('checkbox', { name: '选择节点金额分流', exact: true }).check()
  const panel = page.getByRole('region', { name: '节点批量操作' })
  await expect(panel.locator('.design-move__preview')).toHaveText('当前选择没有可移动的目标位置。')
  await expect(panel.getByRole('button', { name: '移动所选', exact: true })).toBeDisabled()
  await expect(topNode(page, 'cond_1')).toContainText('金额分流')
  await expect(branchNode(page, 'node_3')).toBeVisible()

  // 批量复制可撤销/重做，且副本保留审批人规则。
  await page.getByRole('button', { name: '取消选择', exact: true }).click()
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择节点B审批', exact: true }).check()
  await panel.getByRole('button', { name: '复制所选', exact: true }).click()
  await expect(topNode(page, 'node_4')).toContainText('A审批 副本')
  await expect(topNode(page, 'node_4')).toContainText('角色：审批主管')
  await expect(topNode(page, 'node_5')).toContainText('B审批 副本')
  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_4')).toHaveCount(0)
  await page.keyboard.press('Control+Shift+z')
  await expect(topNode(page, 'node_4')).toContainText('A审批 副本')
  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_4')).toHaveCount(0)

  // 自动保存后仍可撤销并结合再次自动保存。
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择节点B审批', exact: true }).check()
  await panel.locator('.design-move .el-select').click()
  await page
    .getByRole('option', { name: '条件分支节点[金额分流] / 分支[大额]', exact: true })
    .click()
  await panel.getByRole('button', { name: '移动所选', exact: true }).click()
  await expect(topNode(page, 'node_1')).toHaveCount(0)
  await page.clock.fastForward(30_000)
  await expect(page.getByText('保存状态：已保存', { exact: true })).toBeVisible()
  expect(h.saved).toHaveLength(1)
  expect(
    JSON.parse(h.saved[0]!.designDefinition as string).nodes[0].branches[0].nodes,
  ).toHaveLength(3)
  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_1')).toBeVisible()
  await expect(page.getByText('保存状态：有未保存修改', { exact: false })).toBeVisible()
  await page.clock.fastForward(30_000)
  await expect(page.getByText('保存状态：已保存', { exact: true })).toBeVisible()
  expect(h.saved).toHaveLength(2)
  expect(
    JSON.parse(h.saved[1]!.designDefinition as string).nodes.map((node: { id: string }) => node.id),
  ).toEqual(['node_1', 'node_2', 'cond_1'])

  // 批量删除确认影响数量，取消保留、确认删除后可撤销恢复。
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  await page.getByRole('checkbox', { name: '选择节点B审批', exact: true }).check()
  await panel.getByRole('button', { name: '删除所选', exact: true }).click()
  const confirmBox = page.locator('.el-message-box')
  await expect(confirmBox).toContainText(
    '删除选中的 2 个节点将同时移除 2 个节点（含 0 个下级节点），确认删除？',
  )
  await confirmBox.getByRole('button', { name: '取消', exact: true }).click()
  await expect(topNode(page, 'node_1')).toBeVisible()
  await panel.getByRole('button', { name: '删除所选', exact: true }).click()
  await page
    .locator('.el-message-box')
    .getByRole('button', { name: '确认删除', exact: true })
    .click()
  await expect(topNode(page, 'node_1')).toHaveCount(0)
  await expect(topNode(page, 'node_2')).toHaveCount(0)
  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_1')).toBeVisible()
  await expect(topNode(page, 'node_2')).toBeVisible()
  expect(h.errors).toEqual([])
})

test('同层连续节点保存为流程片段并在其他位置插入独立副本，可撤销并随模板保存', async ({ page }) => {
  test.skip((page.viewportSize()?.width || 0) <= 768, '配置在桌面使用')
  const h = await openCrossBranchDesign(page)
  await page.getByRole('checkbox', { name: '选择节点A审批', exact: true }).check()
  const panel = page.getByRole('region', { name: '流程片段' })
  await expect(panel).toBeVisible()
  await expect(panel).toContainText('已选：1 个审批节点')
  await expect(panel).toContainText('插入位置：插入到节点[A审批]之后')
  await panel.getByLabel('片段名称').fill('财务复核片段')
  await panel.getByRole('button', { name: '保存为片段', exact: true }).click()
  await expect(panel.locator('.design-fragment-list')).toContainText('财务复核片段')
  expect(h.fragments).toHaveLength(1)
  const savedFragment = JSON.parse(h.fragments[0]!.definition)
  expect(savedFragment.nodes.map((node: { id: string }) => node.id)).toEqual(['node_1'])

  await panel.getByRole('button', { name: '插入片段：财务复核片段', exact: true }).click()
  await expect(topNode(page, 'node_4')).toContainText('A审批')
  await expect(panel).toContainText('插入位置：插入到节点[A审批]之后')
  expect(h.errors).toEqual([])

  await page.keyboard.press('Control+z')
  await expect(topNode(page, 'node_4')).toHaveCount(0)
  await page.keyboard.press('Control+Shift+z')
  await expect(topNode(page, 'node_4')).toContainText('A审批')

  await page.getByRole('button', { name: '下一步', exact: true }).click()
  await page.getByRole('button', { name: '提交保存', exact: true }).click()
  await expectSavedStay(page)
  expect(h.saved).toHaveLength(1)
  const saved = JSON.parse(h.saved[0]!.designDefinition as string)
  const rootIds = saved.nodes.map((node: { id: string }) => node.id)
  expect(rootIds).toContain('node_4')
  // 原片段定义不受插入副本或模板保存影响。
  expect(h.fragments[0]!.definition).toBe(JSON.stringify(savedFragment))
  expect(h.errors).toEqual([])
})
