import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import {
  TEMPLATE_AUTO_SAVE_DELAY_MS,
  createTemplateEditor,
  formRules,
  templateSaveStatusLabel,
} from '@/config/template-editor'
import {
  TEMPLATE_CONFLICT_MESSAGE,
  TEMPLATE_SCHEDULE_LOCK_MESSAGE,
} from '@/config/process-template'
import { buildDesignExample } from '@/config/process-design-templates'
import { blankDesign } from '@/config/process-design'
import { getDefaultPostLoginRoute } from '@/navigation/constants'
import { emptyMessageOf } from '../support/form-rules'

function deferred() {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
}
const record = (id = 'A', extra = {}) => ({
  id,
  name: '请假审批',
  processTypeId: 3,
  status: 0,
  formProps: '[]',
  formOptions: '{}',
  processDefinitionPath: 'opaque/original.zip',
  processDefinitionKey: 'original',
  ...extra,
})
function harness() {
  const reads = [],
    typeReads = [],
    uploads = [],
    saves = [],
    approverReads = [],
    approverSaves = [],
    reportReads = [],
    optionReads = [],
    catalogReads = [],
    fragmentReads = [],
    fragmentWrites = [],
    navigation = [],
    replacements = [],
    notices = [],
    confirmations = [],
    dismissals = [],
    lists = []
  let entryId = 'entry-1'
  let design = { rule: [], option: {} }
  let designerFailure = ''
  let confirm = true
  function openScope() {
    const context = { generation: 1, entryId }
    const scope = {
      context,
      current: () => context.entryId === entryId,
      request: (config, isRelevant) => {
        if (config.url === '/admin/process/processTemplate/typeOptions') {
          typeReads.push(config)
          return Promise.resolve({ code: 200, data: [{ id: 3, name: '请假' }] })
        }
        if (config.url === '/admin/process/processTemplate/conditionFields') {
          catalogReads.push(config)
          return Promise.resolve({
            code: 200,
            data:
              config.params?.businessType === 'expense.claim'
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
          })
        }
        const pending = deferred()
        const fragmentUrl = config.url.startsWith('/admin/process/processTemplate/fragments')
        const group = config.url.includes('/get/')
          ? reads
          : config.url.endsWith('/uploadProcessDefinition')
            ? uploads
            : config.url.includes('/approverRules/')
              ? config.method === 'put'
                ? approverSaves
                : approverReads
              : config.url.includes('/packageReport/')
                ? reportReads
                : config.url === '/admin/process/processTemplate/ruleTargets'
                  ? optionReads
                  : fragmentUrl
                    ? config.method === 'get'
                      ? fragmentReads
                      : fragmentWrites
                    : saves
        group.push({ config, isRelevant, scope, ...pending })
        return pending.promise
      },
    }
    return scope
  }
  const options = {
    openScope,
    entryId: () => entryId,
    dismissConfirm: () => dismissals.push('dismiss'),
    designer: async () => {
      if (designerFailure) throw new Error(designerFailure)
      return {
        setRule: (rule) => {
          design.rule = structuredClone(rule)
        },
        setOption: (option) => {
          design.option = structuredClone(option)
        },
        getRule: () => design.rule,
        getOption: () => design.option,
      }
    },
    confirm: async (message) => {
      confirmations.push(message)
      return confirm
    },
    navigate: (path) => navigation.push(path),
    replace: (path) => replacements.push(path),
    notify: (message) => notices.push(message),
    openList: (path) => lists.push(path),
  }
  return {
    module: createTemplateEditor(options),
    options,
    reads,
    typeReads,
    uploads,
    saves,
    approverReads,
    approverSaves,
    reportReads,
    optionReads,
    catalogReads,
    fragmentReads,
    fragmentWrites,
    navigation,
    replacements,
    notices,
    confirmations,
    dismissals,
    lists,
    design: (value) => {
      design = value
    },
    designerFailure: (message) => {
      designerFailure = message
    },
    confirm: (value) => {
      confirm = value
    },
    identity: () => {
      entryId = 'entry-2'
    },
    entry: (value) => {
      entryId = value
    },
  }
}
const zip = (name = 'new.zip') => new File(['zip'], name, { type: 'application/zip' })
const uploaded = (name = 'new') => ({
  code: 200,
  data: { processDefinitionPath: `opaque/${name}.zip`, processDefinitionKey: name },
})
const packageReport = (key = 'parallelTimer', extra = {}) => ({
  analysisScope: 'STRUCTURAL',
  execution: {
    analysisScope: 'STRUCTURAL',
    structuralAnalysisOnly: true,
    executabilityUnaffected: true,
    executabilityBasis: 'ORIGINAL_UPLOAD_AND_PUBLISH_RULES',
    note: '本报告仅分析流程包结构与可视化设计器表达限制，不改变实际可执行性。',
  },
  processDefinitionKey: key,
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
  ...extra,
})

it('修订版本读取模板当前生效版本号并保留本版本号', async () => {
  const h = harness()
  const edit = h.module.open('B')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('B', {
      versionNo: 2,
      templateCurrentVersionId: 'A',
      versions: [
        { id: 'A', versionNo: 1, status: 1, processSource: 'UPLOAD', currentVersion: true },
        { id: 'B', versionNo: 2, status: 0, processSource: 'UPLOAD', currentVersion: false },
      ],
    }),
  })
  await edit.ready

  expect(edit.state.currentVersionNo).toBe(1)
  expect(edit.state.form.versionNo).toBe(2)
})

it('恢复生成的草稿读取并保留恢复来源，损坏来源明确读取失败', async () => {
  const h = harness()
  const edit = h.module.open('C')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('C', {
      versionNo: 4,
      restoredFromVersionId: 'A',
      restoredFromVersionNo: 2,
    }),
  })
  await edit.ready

  expect(edit.state.form.versionNo).toBe(4)
  expect(edit.state.form.restoredFromVersionId).toBe('A')
  expect(edit.state.form.restoredFromVersionNo).toBe(2)

  const broken = h.module.open('D')
  await flushPromises()
  h.reads[1].resolve({
    code: 200,
    data: record('D', { restoredFromVersionNo: 'two' }),
  })
  await broken.ready
  expect(broken.state.phase).toBe('load-error')
  expect(broken.state.error).toContain('恢复来源无法确认')
})

it('未发布且无当前生效版本的模板不显示当前生效版本号', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', {
      templateCurrentVersionId: null,
      versions: [{ id: 'A', versionNo: 1, status: 0, currentVersion: false }],
    }),
  })
  await edit.ready

  expect(edit.state.currentVersionNo).toBe(0)
})

it('读取审批类型走模板页专用 typeOptions 端点，不再借道审批类型页 findAll', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()

  expect(h.typeReads.map((config) => config.url)).toEqual([
    '/admin/process/processTemplate/typeOptions',
  ])
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  expect(edit.state.types).toEqual([{ id: 3, name: '请假' }])
})

it('正式传输只请求模板页 typeOptions 端点，不请求 processType/findAll', async () => {
  const h = await transportHarness(async () => ({ code: 200, data: null }))
  try {
    const edit = h.module.open('A')
    await edit.ready
    const urls = h.calls.map((call) => call.url)
    expect(urls).toContain('/admin/process/processTemplate/typeOptions')
    expect(urls).not.toContain('/admin/process/processType/findAll')
  } finally {
    h.restore()
  }
})

it('保存前去除模板名称、图标与描述的首尾空白', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({
    name: ' 报销审批 ',
    iconUrl: ' /icon.png ',
    description: ' 出差费用 ',
  })
  expect(edit.state.canSave).toBe(true)
  const saving = edit.save()
  await flushPromises()
  expect(h.saves).toHaveLength(1)
  expect(edit.state.snapshot).toMatchObject({
    id: 'A',
    name: '报销审批',
    iconUrl: '/icon.png',
    description: '出差费用',
  })
  expect(h.saves[0].config.data).toMatchObject({
    id: 'A',
    name: '报销审批',
    iconUrl: '/icon.png',
    description: '出差费用',
  })
  h.saves[0].resolve({ code: 200, message: '保存成功', data: null })
  await saving
})

it('新建时选择业务用途与业务类型并随保存提交，切回通用会清空业务类型', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  expect(edit.state.form.purpose).toBe('GENERAL')
  edit.updateBasic({
    name: '报销审批',
    processTypeId: 3,
    purpose: 'BUSINESS',
    businessType: 'expense.claim',
    processSource: 'UPLOAD',
  })
  edit.updateBasic({ purpose: 'GENERAL' })
  expect(edit.state.form.businessType).toBe('')
  edit.updateBasic({ purpose: 'BUSINESS', businessType: 'expense.claim' })
  await edit.next()
  h.design({ rule: [], option: {} })
  await edit.next()
  const upload = edit.selectZip(zip())
  h.uploads[0].resolve(uploaded())
  await upload
  expect(edit.state.canSave).toBe(true)
  const saving = edit.save()
  await flushPromises()
  expect(h.saves[0].config.data).toMatchObject({
    purpose: 'BUSINESS',
    businessType: 'expense.claim',
  })
  h.saves[0].resolve({ code: 200, message: '保存成功', data: null })
  await saving
})

it('待核实旧模板要求先显式选择用途后才能进入下一步', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', { templatePurpose: 'UNKNOWN', purposeLocked: false }),
  })
  await edit.ready
  expect(edit.state.form.purpose).toBe('')
  edit.updateBasic({ name: '待核实模板', processTypeId: 3 })
  await edit.next()
  expect(edit.state.step).toBe(0)
  expect(edit.state.error).toBe('请选择模板用途')
  edit.updateBasic({ purpose: 'GENERAL' })
  await edit.next()
  expect(edit.state.step).toBe(1)
})

it('首次发布后用途锁定，读取后忽略用途修改并沿用原用途保存', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', {
      templatePurpose: 'BUSINESS',
      templateBusinessType: 'expense.claim',
      purposeLocked: true,
    }),
  })
  await edit.ready
  expect(edit.state.form.purpose).toBe('BUSINESS')
  expect(edit.state.form.businessType).toBe('expense.claim')
  expect(edit.state.form.purposeLocked).toBe(true)
  edit.updateBasic({ purpose: 'GENERAL', businessType: '' })
  expect(edit.state.form.purpose).toBe('BUSINESS')
  expect(edit.state.form.businessType).toBe('expense.claim')
  await edit.next()
  h.design({ rule: [], option: {} })
  await edit.next()
  const saving = edit.save()
  await flushPromises()
  expect(h.saves[0].config.data).toMatchObject({
    purpose: 'BUSINESS',
    businessType: 'expense.claim',
  })
  h.saves[0].resolve({ code: 200, message: '保存成功', data: null })
  await saving
})

it('读取模板启停状态，停用模板仍可编辑未发布版本', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', { templateEnabled: false }),
  })
  await edit.ready
  expect(edit.state.form.templateEnabled).toBe(false)
  expect(edit.state.canEdit).toBe(true)
})

it('通过完整编辑 interface 完成四步新建，保留扩展设计并以未发布保存一次固定内容', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  edit.updateBasic({
    name: '报销审批',
    processTypeId: 3,
    description: '出差费用',
    processSource: 'UPLOAD',
  })
  await edit.next()
  h.design({
    rule: [{ type: 'row', children: [{ type: 'input', field: 'amount', custom: { nested: 1 } }] }],
    option: { extension: { color: 'blue' } },
  })
  await edit.next()
  const upload = edit.selectZip(zip())
  expect(edit.state.canSave).toBe(false)
  h.uploads[0].resolve(uploaded())
  await upload
  expect(edit.state.canSave).toBe(true)
  const saving = edit.save()
  await flushPromises()
  await edit.save()
  edit.updateBasic({ name: '不应提交' })
  await edit.selectZip(zip('other.zip'))
  expect(h.saves).toHaveLength(1)
  expect(h.saves[0].config.data).toMatchObject({
    name: '报销审批',
    processTypeId: 3,
    description: '出差费用',
    status: 0,
    processSource: 'UPLOAD',
    processDefinitionPath: 'opaque/new.zip',
    processDefinitionKey: 'new',
    formProps:
      '[{"type":"row","children":[{"type":"input","field":"amount","custom":{"nested":1}}]}]',
    formOptions: '{"extension":{"color":"blue"}}',
  })
  h.saves[0].resolve({ code: 200, message: '保存成功', data: null })
  await saving
  expect(h.navigation).toEqual(['/system/processSet/processTemplate'])
  expect(h.notices).toEqual(['保存成功，审批模板仍为未发布'])
})

it('读取目标未发布模板才允许编辑，三步往返和合法空设计不丢失原内容', async () => {
  const h = harness()
  const edit = h.module.open('A')
  expect(edit.state.canEdit).toBe(false)
  await flushPromises()
  expect(h.reads).toHaveLength(1)
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  expect(edit.state.form.name).toBe('请假审批')
  expect(edit.state.zip).toEqual({
    name: 'opaque/original.zip',
    path: 'opaque/original.zip',
    key: 'original',
  })
  await edit.next()
  h.design({ rule: [], option: {} })
  edit.previous()
  edit.updateBasic({ description: '保留描述' })
  await edit.next()
  await edit.next()
  const saving = edit.save()
  await flushPromises()
  expect(h.saves[0].config).toMatchObject({
    method: 'put',
    data: { id: 'A', formProps: '[]', formOptions: '{}', description: '保留描述' },
  })
  h.saves[0].resolve({ code: 200, data: null })
  await saving
})

it('设计器不可读取时明确暂停保存，重试读取当前设计后保留修改', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  edit.updateBasic({ name: '有设计的审批', processTypeId: 3 })
  await edit.next()
  h.design({ rule: [{ type: 'input', field: 'reason', title: '原因' }], option: {} })
  h.designerFailure('设计器暂不可用')
  await edit.next()
  expect(edit.state.phase).toBe('design-error')
  expect(edit.state.canSave).toBe(false)
  expect(h.saves).toHaveLength(0)
  h.designerFailure('')
  await edit.retryDesigner()
  await edit.next()
  expect(edit.state.step).toBe(2)
  expect(edit.state.form.formProps).toBe('[{"type":"input","field":"reason","title":"原因"}]')
})

it.each([
  ['空记录', null],
  ['错误名称类型', record('A', { name: 123 })],
  ['错误设计类型', record('A', { formProps: false })],
  ['错误类型 ID', record('A', { processTypeId: { id: 3 } })],
  ['未知发布状态', record('A', { status: undefined })],
  ['错误目标', record('B')],
  ['损坏 JSON', record('A', { formProps: '{broken' })],
  ['不兼容规则', record('A', { formProps: '{}' })],
  ['不兼容选项', record('A', { formOptions: '[]' })],
])('%s 明确阻止编辑保存，不降级为新建，并允许重新读取原目标', async (_, data) => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data })
  await edit.ready
  expect(edit.state.phase).toBe('load-error')
  expect(edit.state.error).not.toBe('')
  edit.updateBasic({ name: '意外新建' })
  await edit.save()
  expect(h.saves).toHaveLength(0)
  const retry = edit.reload()
  await flushPromises()
  expect(h.reads[1].config.url).toBe('/admin/process/processTemplate/get/A')
  h.reads[1].resolve({ code: 200, data: record() })
  await retry
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.form.name).toBe('请假审批')
})

it('已发布模板保持只读且可返回，读取网络错误可以重试', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].reject(new Error('读取断网'))
  await edit.ready
  expect(edit.state.error).toBe('读取断网')
  const retry = edit.reload()
  await flushPromises()
  h.reads[1].resolve({ code: 200, data: record('A', { status: 1 }) })
  await retry
  expect(edit.state.phase).toBe('readonly')
  expect(edit.state.canEdit).toBe(false)
  await edit.selectZip(zip())
  await edit.save()
  expect(h.uploads).toHaveLength(0)
  expect(h.saves).toHaveLength(0)
})

it('上传失败不静默保存旧引用；B 成功、C 失败后只能明确恢复 B，移除也须明确恢复', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ description: '保留修改' })
  const b = edit.selectZip(zip('B.zip'))
  await edit.save()
  expect(h.saves).toHaveLength(0)
  h.uploads[0].resolve(uploaded('B'))
  await b
  const c = edit.selectZip(zip('C.zip'))
  h.uploads[1].reject(new Error('上传断网'))
  await c
  expect(edit.state.form.description).toBe('保留修改')
  expect(edit.state.zipStatus).toBe('error')
  expect(edit.state.canSave).toBe(false)
  expect(edit.state.canRestoreZip).toBe(true)
  edit.restoreZip()
  expect(edit.state.zip).toEqual({ name: 'B.zip', path: 'opaque/B.zip', key: 'B' })
  expect(edit.state.canSave).toBe(true)
  edit.removeZip()
  expect(edit.state.canSave).toBe(false)
  edit.restoreZip()
  expect(edit.state.zip.key).toBe('B')
})

it('新建无旧包时失败和不完整上传响应都不能保存，重试成功才恢复资格', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  edit.updateBasic({ name: '新建审批', processTypeId: 3, processSource: 'UPLOAD' })
  const first = edit.selectZip(zip())
  h.uploads[0].resolve({ code: 200, data: { processDefinitionPath: 'opaque/missing-key.zip' } })
  await first
  expect(edit.state.canSave).toBe(false)
  expect(edit.state.canRestoreZip).toBe(false)
  expect(edit.state.uploadError).toContain('不完整')
  const retry = edit.retryUpload()
  h.uploads[1].resolve(uploaded())
  await retry
  expect(edit.state.canSave).toBe(true)
})

it.each(['success', 'failure'])(
  '先选 A 再选 B，A 的迟到 %s 不改变当前 B 上传状态和引用',
  async (outcome) => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ processSource: 'UPLOAD' })
    const a = edit.selectZip(zip('A.zip'))
    const b = edit.selectZip(zip('B.zip'))
    if (outcome === 'success') h.uploads[0].resolve(uploaded('A'))
    else h.uploads[0].reject(new Error('旧错误'))
    await a
    expect(edit.state.zipStatus).toBe('uploading')
    expect(edit.state.uploadError).toBe('')
    h.uploads[1].resolve(uploaded('B'))
    await b
    expect(edit.state.zip.key).toBe('B')
    expect(h.notices).toEqual([])
  },
)

it('保存超时保留固定快照且不能再保存，另开列表保留当前编辑，结束确认说明风险并仅清理本地内容', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  const saving = edit.save()
  await flushPromises()
  h.saves[0].reject(new Error('请求超时'))
  await saving
  expect(edit.state.phase).toBe('uncertain')
  expect(edit.state.snapshot).toMatchObject({
    id: 'A',
    name: '请假审批',
    processDefinitionPath: 'opaque/original.zip',
  })
  edit.updateBasic({ name: '重复覆盖' })
  await edit.save()
  await edit.selectZip(zip())
  expect(h.saves).toHaveLength(1)
  expect(h.uploads).toHaveLength(0)
  edit.openList()
  expect(h.lists).toEqual(['/system/processSet/processTemplate'])
  expect(edit.state.phase).toBe('uncertain')
  h.confirm(false)
  await edit.endEditing()
  expect(edit.state.snapshot.name).toBe('请假审批')
  expect(h.confirmations[0]).toContain('仍可能生效')
  expect(h.confirmations[0]).toContain('重复创建或覆盖')
  h.confirm(true)
  await edit.endEditing()
  expect(edit.state.snapshot).toBeNull()
  expect(edit.state.phase).toBe('closed')
  expect(h.navigation).toEqual(['/system/processSet/processTemplate'])
  expect(h.notices).toEqual([])
})

it('普通离开先确认，取消保留修改；保存中确认离开不撤销原请求，迟到结果没有提示导航', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ description: '尚未保存' })
  h.confirm(false)
  expect(await edit.requestLeave()).toBe(false)
  expect(edit.state.form.description).toBe('尚未保存')
  expect(edit.state.canEdit).toBe(true)
  const saving = edit.save()
  await flushPromises()
  h.confirm(true)
  expect(await edit.requestLeave()).toBe(true)
  expect(h.confirmations[1]).toContain('离开不撤销')
  h.saves[0].resolve({ code: 200, data: null })
  await saving
  expect(h.navigation).toEqual([])
  expect(h.notices).toEqual([])
})

it('仅设计器中的尚未保存修改也需要离开确认；dispose 只清理本地内容', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  h.design({ rule: [{ type: 'input', field: 'new' }], option: {} })
  h.confirm(false)
  expect(await edit.requestLeave()).toBe(false)
  expect(h.confirmations).toHaveLength(1)
  edit.dispose()
  expect(edit.state.canEdit).toBe(false)
  expect(edit.state.form.formProps).toBe('')
})

it('身份替换抢在进行中的确认之前，关闭确认且迟到结果不再导航', async () => {
  const h = harness()
  const confirming = deferred()
  h.options.confirm = (message) => {
    h.confirmations.push(message)
    return confirming.promise
  }
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ description: '尚未保存' })
  const leaving = edit.back()
  await flushPromises()
  expect(h.confirmations).toHaveLength(1)
  h.identity()
  await edit.environmentChanged()
  expect(h.dismissals).toEqual(['dismiss'])
  expect(edit.state.phase).toBe('closed')
  expect(h.replacements).toEqual([getDefaultPostLoginRoute()])
  confirming.resolve(false)
  await leaving
  expect(h.replacements).toEqual([getDefaultPostLoginRoute()])
  expect(h.navigation).toEqual([])
})

it('身份被替换时释放并落到默认落点；进入结果清空时只释放不导航', async () => {
  const first = harness()
  const edit = first.module.open('A')
  await flushPromises()
  first.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ description: '尚未保存' })
  first.identity()
  await edit.environmentChanged()
  expect(edit.state.phase).toBe('closed')
  expect(first.confirmations).toEqual([])
  expect(first.replacements).toEqual([getDefaultPostLoginRoute()])

  const second = harness()
  const other = second.module.open('A')
  await flushPromises()
  second.reads[0].resolve({ code: 200, data: record() })
  await other.ready
  other.updateBasic({ description: '尚未保存' })
  second.entry('')
  await other.environmentChanged()
  expect(other.state.phase).toBe('closed')
  expect(second.replacements).toEqual([])
})

it('身份未变时环境变化不打断编辑', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ description: '尚未保存' })
  await edit.environmentChanged()
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.form.description).toBe('尚未保存')
  expect(h.confirmations).toEqual([])
  expect(h.replacements).toEqual([])
  expect(h.dismissals).toEqual([])
})

it('保存中身份被替换时释放不确认，迟到成功不提示也不抢导航', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  const saving = edit.save()
  await flushPromises()
  h.identity()
  await edit.environmentChanged()
  expect(edit.state.phase).toBe('closed')
  expect(h.confirmations).toEqual([])
  h.saves[0].resolve({ code: 200, data: null })
  await saving
  expect(h.notices).toEqual([])
  expect(h.navigation).toEqual([])
  expect(h.replacements).toEqual([getDefaultPostLoginRoute()])
})

it.each([208, 209])('明确拒绝 %s 恢复正常重试；重发后断网仍待确认', async (code) => {
  const { BusinessRequestFailure } = await import('@/request/request-failure')
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  const first = edit.save()
  await flushPromises()
  h.saves[0].reject(new BusinessRequestFailure('retryable', '认证恢复暂不可用，尚未提交', code))
  await first
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.canSave).toBe(true)
  expect(edit.state.snapshot).toBeNull()
  const retry = edit.save()
  await flushPromises()
  h.saves[1].reject(new Error('重发后断网'))
  await retry
  expect(edit.state.phase).toBe('uncertain')
  expect(edit.state.canSave).toBe(false)
})

it.each(['success', 'failure'])(
  '切换模板和同地址重开后旧读取 %s 不改变当前内容、提示或加载状态',
  async (outcome) => {
    const h = harness()
    const old = h.module.open('A')
    await flushPromises()
    const next = h.module.open('A')
    await flushPromises()
    if (outcome === 'success')
      h.reads[0].resolve({ code: 200, data: record('A', { name: '旧内容' }) })
    else h.reads[0].reject(new Error('旧错误'))
    await old.ready
    expect(next.state.phase).toBe('loading')
    expect(next.state.form.name).toBe('')
    h.reads[1].resolve({ code: 200, data: record('A', { name: '本次内容' }) })
    await next.ready
    expect(next.state.form.name).toBe('本次内容')
    expect(next.state.error).toBe('')
    expect(h.notices).toEqual([])
  },
)

it.each(['success', 'failure'])(
  '换身份后旧上传 %s 不改变新编辑，原上传请求带原归属且凭据由请求层逐次提供',
  async (outcome) => {
    const h = harness()
    const old = h.module.open()
    await old.ready
    old.updateBasic({ processSource: 'UPLOAD' })
    const upload = old.selectZip(zip())
    h.identity()
    const next = h.module.open()
    await next.ready
    if (outcome === 'success') h.uploads[0].resolve(uploaded())
    else h.uploads[0].reject(new Error('旧身份错误'))
    await upload
    expect(h.uploads[0].scope.context.entryId).toBe('entry-1')
    expect(h.uploads[0].isRelevant()).toBe(false)
    expect(h.uploads[0].config.headers).toBeUndefined()
    expect(h.uploads[0].config.data.get('file').name).toBe('new.zip')
    expect(next.state.zipStatus).toBe('empty')
    expect(next.state.uploadError).toBe('')
    expect(h.notices).toEqual([])
  },
)

it('上传被新选择替代后其旧认证错误也无呈现资格', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  edit.updateBasic({ processSource: 'UPLOAD' })
  const old = edit.selectZip(zip('old.zip'))
  const fresh = edit.selectZip(zip('fresh.zip'))
  expect(h.uploads[0].isRelevant()).toBe(false)
  expect(h.uploads[1].isRelevant()).toBe(true)
  h.uploads[0].reject(new Error('旧认证错误'))
  h.uploads[1].resolve(uploaded('fresh'))
  await Promise.all([old, fresh])
  expect(edit.state.zip.key).toBe('fresh')
})

it('保存与待确认不能被重读或设计重试解锁；提交只包含现有写入字段', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', {
      createTime: '2026-10-19',
      processTypeName: '请假',
      availableForInitiation: true,
    }),
  })
  await edit.ready
  const sending = edit.save()
  await flushPromises()
  void edit.reload()
  void edit.retryDesigner()
  expect(edit.state.phase).toBe('saving')
  expect(h.reads).toHaveLength(1)
  expect(h.saves[0].config.data).not.toHaveProperty('createTime')
  expect(h.saves[0].config.data).not.toHaveProperty('processTypeName')
  expect(h.saves[0].config.data).not.toHaveProperty('availableForInitiation')
  h.saves[0].reject(new Error('断网'))
  await sending
  void edit.reload()
  void edit.retryDesigner()
  expect(edit.state.phase).toBe('uncertain')
  expect(h.reads).toHaveLength(1)
})

async function transportHarness(respond) {
  const { default: axios } = await import('axios')
  const { createRecognition } = await import('@/recognition')
  const { createRequestScope } = await import('@/request/request-scope')
  const { createRequestClient } = await import('@/request/request')
  const fixture = harness()
  const calls = [],
    globalNotices = [],
    authNavigation = []
  let tokens = { token: 'access-1', refreshToken: 'refresh-1' }
  let entry = 'login-1'
  const recognition = createRecognition({
    credentials: () => tokens,
    entryId: () => entry,
    writeTokens: (next) => {
      tokens = next
    },
    clearUser: () => {
      entry = ''
      tokens = { token: '' }
    },
    hasUser: () => true,
    writeUser: () => {},
    recovery: () => ({ status: 'idle', target: '' }),
    showRecovery: () => {},
    loadUser: async () => ({ name: 'Alice' }),
    currentPath: () => '/system/processSet/templateSet?id=A',
    goTo: (path) => authNavigation.push(path),
    goToLogin: (path) => authNavigation.push(path),
    notify: (message) => globalNotices.push(message),
  })
  const original = axios.defaults.adapter
  axios.defaults.adapter = async (config) => {
    calls.push({ ...config, dispatchedToken: config.headers.get('token') })
    const data =
      config.url === '/admin/process/processTemplate/typeOptions'
        ? { code: 200, data: [{ id: 3, name: '请假' }] }
        : config.url.includes('/get/')
          ? { code: 200, data: record() }
          : config.url.includes('/approverRules/') && config.method === 'get'
            ? { code: 200, data: { userTasks: [], rules: [] } }
            : config.url.includes('/packageReport/')
              ? { code: 200, data: packageReport() }
              : config.url === '/admin/process/processTemplate/ruleTargets'
                ? { code: 200, data: { roles: [], posts: [] } }
                : await respond(config, calls)
    return { data, config, status: 200, statusText: 'OK', headers: {} }
  }
  const client = createRequestClient(recognition)
  const module = createTemplateEditor({
    ...fixture.options,
    openScope: () => createRequestScope(recognition, client, { notifyNormalErrors: false }),
    entryId: () => recognition.capture().entryId,
  })
  return {
    ...fixture,
    module,
    calls,
    globalNotices,
    authNavigation,
    restore: () => {
      axios.defaults.adapter = original
    },
    rotate: () => {
      tokens = { token: 'rotated', refreshToken: 'refresh-1' }
    },
  }
}

it('上传和保存通过正式编辑 interface 复用逐次凭据及一次认证恢复，上传不创建或发布模板', async () => {
  const h = await transportHarness(async (config, calls) => {
    if (config.url.endsWith('/refresh'))
      return { code: 200, data: { token: 'refreshed', refreshToken: 'refresh-2' } }
    if (config.url.endsWith('/uploadProcessDefinition')) {
      return calls.filter((call) => call.url.endsWith('/uploadProcessDefinition')).length === 1
        ? { code: 208, message: '已过期' }
        : uploaded('B')
    }
    return { code: 200, data: null }
  })
  try {
    const edit = h.module.open('A')
    await edit.ready
    h.rotate()
    await edit.selectZip(zip('B.zip'))
    expect(
      h.calls
        .filter((call) => call.url.endsWith('/uploadProcessDefinition'))
        .map((call) => call.dispatchedToken),
    ).toEqual(['rotated', 'refreshed'])
    expect(h.calls.filter((call) => call.url.endsWith('/refresh'))).toHaveLength(1)
    expect(
      h.calls.filter(
        (call) =>
          call.url.endsWith('/save') ||
          call.url.endsWith('/update') ||
          call.url.includes('/publish/'),
      ),
    ).toHaveLength(0)
    await edit.save()
    expect(h.calls.find((call) => call.url.endsWith('/update')).dispatchedToken).toBe('refreshed')
    expect(h.globalNotices).toEqual([])
  } finally {
    h.restore()
  }
})

it('明确认证拒绝后重发保存再断网，仍保留待确认快照且不第三次自动提交', async () => {
  const { AxiosError } = await import('axios')
  const h = await transportHarness(async (config, calls) => {
    if (config.url.endsWith('/refresh'))
      return { code: 200, data: { token: 'refreshed', refreshToken: 'refresh-2' } }
    if (calls.filter((call) => call.url.endsWith('/update')).length === 1)
      return { code: 208, message: '已过期' }
    throw new AxiosError('重发后断网', 'ERR_NETWORK', config)
  })
  try {
    const edit = h.module.open('A')
    await edit.ready
    await edit.save()
    expect(edit.state.phase).toBe('uncertain')
    expect(edit.state.snapshot.name).toBe('请假审批')
    await edit.save()
    expect(h.calls.filter((call) => call.url.endsWith('/update'))).toHaveLength(2)
    expect(h.globalNotices).toEqual([])
  } finally {
    h.restore()
  }
})

it.each([201, 403])('保存明确拒绝 %s 可立即重试且无全局普通错误', async (code) => {
  const h = await transportHarness(async () => ({ code, message: '本次保存未获接受' }))
  try {
    const edit = h.module.open('A')
    await edit.ready
    await edit.save()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.canSave).toBe(true)
    expect(edit.state.snapshot).toBeNull()
    expect(edit.state.error).toBe('本次保存未获接受')
    expect(h.calls.filter((call) => call.url.endsWith('/update'))).toHaveLength(1)
    expect(h.globalNotices).toEqual([])
  } finally {
    h.restore()
  }
})

it('保存被 205 明确拒绝时可立即重试，并把没有操作权限提示一次', async () => {
  const h = await transportHarness(async () => ({ code: 205, message: '没有操作权限' }))
  try {
    const edit = h.module.open('A')
    await edit.ready
    await edit.save()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.canSave).toBe(true)
    expect(edit.state.snapshot).toBeNull()
    expect(edit.state.error).toBe('没有操作权限')
    expect(h.calls.filter((call) => call.url.endsWith('/update'))).toHaveLength(1)
    expect(h.globalNotices).toEqual(['没有操作权限'])
  } finally {
    h.restore()
  }
})

it.each([599, 'malformed'])(
  '保存无法证明未写入的响应 %s 保留待确认且无全局普通错误',
  async (code) => {
    const h = await transportHarness(async () =>
      code === 'malformed' ? '<html>bad response</html>' : { code, message: '无法确认写入结果' },
    )
    try {
      const edit = h.module.open('A')
      await edit.ready
      await edit.save()
      expect(edit.state.phase).toBe('uncertain')
      expect(edit.state.canEdit).toBe(false)
      expect(h.calls.filter((call) => call.url.endsWith('/update'))).toHaveLength(1)
      expect(h.globalNotices).toEqual([])
    } finally {
      h.restore()
    }
  },
)

it.each(['force', 'reopen', 'identity'])(
  '普通返回确认中 %s 后结束旧确认不能抢导航',
  async (change) => {
    const h = harness()
    const confirming = deferred()
    h.options.confirm = () => confirming.promise
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '未保存', processTypeId: 3 })
    const leaving = edit.back()
    await flushPromises()
    if (change === 'force') edit.dispose()
    if (change === 'reopen') {
      const next = h.module.open()
      await next.ready
    }
    if (change === 'identity') h.identity()
    confirming.resolve(false)
    await leaving
    expect(h.navigation).toEqual([])
  },
)

it.each(['force', 'reopen', 'identity'])(
  '结束待确认的确认中 %s 后迟到确认不能导航',
  async (change) => {
    const h = harness()
    const confirming = deferred()
    h.options.confirm = () => confirming.promise
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record() })
    await edit.ready
    const saving = edit.save()
    await flushPromises()
    h.saves[0].reject(new Error('断网'))
    await saving
    const ending = edit.endEditing()
    if (change === 'force') edit.dispose()
    if (change === 'reopen') {
      const next = h.module.open()
      await next.ready
    }
    if (change === 'identity') h.identity()
    confirming.resolve(true)
    await ending
    expect(h.navigation).toEqual([])
  },
)

it('保存中与待确认可往返核对完整提交快照，查看不读取设计器也不解锁任何写入', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  edit.updateBasic({ name: '本次提交名称', processTypeId: 3, description: '本次提交说明' })
  await edit.next()
  h.design({
    rule: [{ type: 'input', field: 'reason', title: '核对原因' }],
    option: { form: { labelWidth: '140px' }, custom: { enabled: true } },
  })
  await edit.next()
  const saving = edit.save()
  await flushPromises()
  const snapshot = JSON.parse(JSON.stringify(edit.state.snapshot))
  h.designerFailure('查看期间不应再次读取设计器')
  expect(edit.state.canNavigateSteps).toBe(true)
  edit.previous()
  expect(edit.state.step).toBe(1)
  expect(edit.state.inspectionDesign).toEqual({
    rule: [{ type: 'input', field: 'reason', title: '核对原因' }],
    option: {
      form: { labelWidth: '140px', disabled: true },
      custom: { enabled: true },
      submitBtn: false,
      resetBtn: false,
    },
  })
  const rendererCopy = edit.state.inspectionDesign
  rendererCopy.rule[0].title = '渲染器内部改动'
  expect(rendererCopy.rule[0].title).toBe('渲染器内部改动')
  expect(edit.state.inspectionDesign.rule[0].title).toBe('核对原因')
  edit.previous()
  expect(edit.state.step).toBe(0)
  expect(edit.state.form).toMatchObject({
    name: '本次提交名称',
    processTypeId: 3,
    description: '本次提交说明',
  })
  edit.updateBasic({ name: '不能覆盖快照' })
  await edit.selectZip(zip('cannot-change.zip'))
  edit.removeZip()
  edit.restoreZip()
  await edit.next()
  await edit.next()
  await edit.next()
  expect(edit.state.step).toBe(3)
  expect(h.uploads).toHaveLength(0)
  expect(h.saves).toHaveLength(1)
  expect(edit.state.snapshot).toEqual(snapshot)
  h.saves[0].reject(new Error('断网'))
  await saving
  edit.previous()
  expect(edit.state.step).toBe(2)
  expect(edit.state.phase).toBe('uncertain')
  expect(edit.state.canEdit).toBe(false)
  expect(edit.state.canSave).toBe(false)
  expect(edit.state.snapshot).toEqual(snapshot)
  expect(edit.state.inspectionDesign.rule[0].title).toBe('核对原因')
})

const approverConfig = (overrides = {}) => ({
  code: 200,
  data: {
    userTasks: [
      { key: 'approve', name: '部门审批', assignee: 'lisi' },
      { key: 'manager', name: '经理审批', assignee: '' },
    ],
    rules: [{ id: 1, taskDefinitionKey: 'approve', sourceType: 'ROLE', targetId: 7 }],
    ...overrides,
  },
})

it('编辑既有模板时一次读取节点清单与当前规则，未配置节点回落 BPMN 写死，配置读取不阻塞模板编辑', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.approverStatus).toBe('loading')
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  expect(edit.state.approverStatus).toBe('ready')
  expect(edit.state.approvers).toEqual([
    { key: 'approve', name: '部门审批', assignee: 'lisi', sourceType: 'ROLE', targetId: 7 },
    { key: 'manager', name: '经理审批', assignee: '', sourceType: '', targetId: '' },
  ])
  // 配置读取失败不阻塞模板本身的编辑（phase 仍是 ready）。
  expect(edit.state.phase).toBe('ready')
})

it('节点或规则数据损坏时明确报错可重试，规则目标选项读取失败只降级目标选择', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  // 目标选项走 process 专用只读端点 ruleTargets（#286）：一次请求带角色与岗位两组。
  h.optionReads[0].resolve({
    code: 200,
    data: { roles: [{ id: 5, name: '审批主管' }], posts: [{ id: 2, name: '经理' }] },
  })
  h.approverReads[0].resolve({ code: 200, data: { userTasks: 'broken', rules: [] } })
  await flushPromises()
  expect(edit.state.approverStatus).toBe('error')
  expect(edit.state.approverError).not.toBe('')
  expect(edit.state.approverRoles).toEqual([{ id: 5, name: '审批主管' }])
  expect(edit.state.approverPosts).toEqual([{ id: 2, name: '经理' }])
  expect(h.optionReads[0].config.url).toBe('/admin/process/processTemplate/ruleTargets')

  // 选项读取失败只降级目标下拉，不挡配置读取的可重试。
  const retry = edit.retryApprovers()
  h.optionReads[1].reject(new Error('选项读取失败'))
  h.approverReads[1].resolve(approverConfig())
  await retry
  await flushPromises()
  expect(edit.state.approverStatus).toBe('ready')
  expect(edit.state.approvers).toEqual([
    { key: 'approve', name: '部门审批', assignee: 'lisi', sourceType: 'ROLE', targetId: 7 },
    { key: 'manager', name: '经理审批', assignee: '', sourceType: '', targetId: '' },
  ])
  expect(edit.state.approverRoles).toEqual([])
  expect(edit.state.approverPosts).toEqual([])
  expect(edit.state.approverOptionsError).not.toBe('')
  expect(h.approverReads[1].config.url).toBe('/admin/process/processTemplate/approverRules/A')
})

it('保存走整体替换 PUT approverRules：部门负责人不带目标，角色岗位必须选目标，保存成功清脏', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()

  edit.updateApprover('manager', { sourceType: 'ROLE' })
  expect(edit.state.approverDirty).toBe(true)
  expect(edit.state.canSaveApprovers).toBe(false)
  await edit.saveApprovers()
  expect(h.approverSaves).toHaveLength(0)

  edit.updateApprover('manager', { targetId: 7 })
  edit.updateApprover('approve', { sourceType: 'DEPT_LEADER' })
  expect(edit.state.canSaveApprovers).toBe(true)
  const saving = edit.saveApprovers()
  h.approverSaves[0].resolve({ code: 200, data: null })
  await saving
  expect(h.approverSaves[0].config).toMatchObject({
    method: 'put',
    url: '/admin/process/processTemplate/approverRules/A',
    data: [
      { taskDefinitionKey: 'approve', sourceType: 'DEPT_LEADER' },
      { taskDefinitionKey: 'manager', sourceType: 'ROLE', targetId: 7 },
    ],
  })
  expect(edit.state.approverDirty).toBe(false)
  expect(edit.state.approverSaveError).toBe('')
  expect(h.notices).toContain('审批人配置已保存')
})

it('保存失败文案上屏可重试；来源切回 BPMN 写死的节点不再进载荷', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  const saving = edit.saveApprovers()
  h.approverSaves[0].reject(new Error('断网'))
  await saving
  expect(edit.state.approverSaveError).toBe('断网')
  expect(edit.state.approverSaving).toBe(false)

  edit.updateApprover('approve', { sourceType: 'BPMN_ASSIGNEE' })
  edit.updateApprover('manager', { sourceType: 'ROLE', targetId: 7 })
  const retry = edit.saveApprovers()
  h.approverSaves[1].resolve({ code: 200, data: null })
  await retry
  expect(h.approverSaves[1].config.data).toEqual([
    { taskDefinitionKey: 'manager', sourceType: 'ROLE', targetId: 7 },
  ])
})

it('新建模板没有 id：审批人配置不可编辑不可保存，提交保存不受影响', async () => {
  const h = harness()
  const edit = h.module.open()
  await edit.ready
  expect(edit.state.approverStatus).toBe('idle')
  edit.updateApprover('approve', { sourceType: 'DEPT_LEADER' })
  expect(edit.state.approvers).toEqual([])
  expect(edit.state.approverDirty).toBe(false)
  expect(edit.state.canSaveApprovers).toBe(false)
  await edit.saveApprovers()
  expect(h.approverSaves).toHaveLength(0)
})

it('上传新 zip 后按其节点清单重建行且同 key 选择保留，陈旧规则有警告；解析不出 BPMN 明示不可发布', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  expect(edit.state.zipUnparsable).toBe(false)

  const upload = edit.selectZip(zip())
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [{ key: 'manager', name: '经理审批', assignee: '' }],
    },
  })
  await upload
  expect(edit.state.approvers).toEqual([
    { key: 'manager', name: '经理审批', assignee: '', sourceType: '', targetId: '' },
  ])
  expect(edit.state.staleApproverKeys).toEqual(['approve'])

  const other = edit.selectZip(zip('other.zip'))
  h.uploads[1].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/other.zip',
      processDefinitionKey: 'other',
      userTasks: [],
    },
  })
  await other
  expect(edit.state.zipUnparsable).toBe(true)
  expect(edit.state.canSaveApprovers).toBe(false)
})

it('角色与岗位来源互切时清空旧 targetId，避免旧目标被当成新类型提交', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(
    approverConfig({
      rules: [
        { id: 1, taskDefinitionKey: 'approve', sourceType: 'ROLE', targetId: 7 },
        { id: 2, taskDefinitionKey: 'manager', sourceType: 'POST', targetId: 2 },
      ],
    }),
  )
  await flushPromises()

  edit.updateApprover('approve', { sourceType: 'POST' })
  expect(edit.state.approvers[0]).toMatchObject({ sourceType: 'POST', targetId: '' })
  expect(edit.state.canSaveApprovers).toBe(false)

  edit.updateApprover('approve', { targetId: 5 })
  edit.updateApprover('manager', { sourceType: 'ROLE' })
  expect(edit.state.approvers[1]).toMatchObject({ sourceType: 'ROLE', targetId: '' })
  edit.updateApprover('manager', { targetId: 7 })
  expect(edit.state.canSaveApprovers).toBe(true)

  const saving = edit.saveApprovers()
  h.approverSaves[0].resolve({ code: 200, data: null })
  await saving
  expect(h.approverSaves[0].config.data).toEqual([
    { taskDefinitionKey: 'approve', sourceType: 'POST', targetId: 5 },
    { taskDefinitionKey: 'manager', sourceType: 'ROLE', targetId: 7 },
  ])
})

it('空模板 id 按新建处理，不请求 /get/ 空路径', async () => {
  const h = harness()
  const edit = h.module.open('')
  await flushPromises()
  expect(h.reads).toHaveLength(0)
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.canEdit).toBe(true)
})

it('流程 zip 上传进行中阻止保存审批人配置，上传成功后仍需先保存模板', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(
    approverConfig({
      rules: [
        { id: 1, taskDefinitionKey: 'approve', sourceType: 'ROLE', targetId: 7 },
        { id: 2, taskDefinitionKey: 'manager', sourceType: 'DEPT_LEADER' },
      ],
    }),
  )
  await flushPromises()
  expect(edit.state.canSaveApprovers).toBe(true)

  const upload = edit.selectZip(zip('new.zip'))
  await flushPromises()
  expect(edit.state.zipStatus).toBe('uploading')
  expect(edit.state.canSaveApprovers).toBe(false)
  await edit.saveApprovers()
  expect(h.approverSaves).toHaveLength(0)

  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [
        { key: 'approve', name: '部门审批', assignee: 'lisi' },
        { key: 'manager', name: '经理审批', assignee: '' },
      ],
    },
  })
  await upload
  expect(edit.state.zipStatus).toBe('ready')
  expect(edit.state.canSaveApprovers).toBe(false)
  await edit.saveApprovers()
  expect(h.approverSaves).toHaveLength(0)
})

it('保存审批人在途禁止编辑行；在途期间行被更换时迟到成功不清除 dirty', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(
    approverConfig({
      rules: [
        { id: 1, taskDefinitionKey: 'approve', sourceType: 'ROLE', targetId: 7 },
        { id: 2, taskDefinitionKey: 'manager', sourceType: 'DEPT_LEADER' },
      ],
    }),
  )
  await flushPromises()
  edit.updateApprover('approve', { sourceType: 'DEPT_LEADER' })
  expect(edit.state.approverDirty).toBe(true)
  expect(edit.state.canSaveApprovers).toBe(true)

  const saving = edit.saveApprovers()
  await flushPromises()
  expect(edit.state.approverSaving).toBe(true)
  edit.updateApprover('approve', { sourceType: 'ROLE', targetId: 8 })
  expect(edit.state.approvers[0]).toMatchObject({ sourceType: 'DEPT_LEADER', targetId: '' })

  const upload = edit.selectZip(zip('new.zip'))
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [
        { key: 'approve', name: '部门审批', assignee: 'lisi' },
        { key: 'manager', name: '经理审批', assignee: '' },
      ],
    },
  })
  await upload
  h.approverSaves[0].resolve({ code: 200, data: null })
  await saving
  expect(edit.state.approverSaving).toBe(false)
  expect(edit.state.approverDirty).toBe(true)
})

it('上传新 zip 尚未随模板保存时阻止保存审批人规则，并明示先保存模板', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(
    approverConfig({
      rules: [
        { id: 1, taskDefinitionKey: 'approve', sourceType: 'ROLE', targetId: 7 },
        { id: 2, taskDefinitionKey: 'manager', sourceType: 'DEPT_LEADER' },
      ],
    }),
  )
  await flushPromises()
  expect(edit.state.approverZipUnsaved).toBe(false)
  expect(edit.state.canSaveApprovers).toBe(true)

  const upload = edit.selectZip(zip('new.zip'))
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [
        { key: 'approve', name: '部门审批', assignee: 'lisi' },
        { key: 'manager', name: '经理审批', assignee: '' },
      ],
    },
  })
  await upload
  expect(edit.state.approverZipUnsaved).toBe(true)
  expect(edit.state.canSaveApprovers).toBe(false)
  await edit.saveApprovers()
  expect(h.approverSaves).toHaveLength(0)
})

it('换 zip 只作废在途审批人配置读取，不作废在途角色岗位选项读取', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  expect(edit.state.approverStatus).toBe('loading')

  const upload = edit.selectZip(zip('new.zip'))
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [{ key: 'only', name: '新节点', assignee: 'wang' }],
    },
  })
  await upload
  const uploadedRows = [
    { key: 'only', name: '新节点', assignee: 'wang', sourceType: 'BPMN_ASSIGNEE', targetId: '' },
  ]
  expect(edit.state.approvers).toEqual(uploadedRows)
  expect(edit.state.approverStatus).toBe('ready')

  h.optionReads[0].resolve({
    code: 200,
    data: { roles: [{ id: 5, name: '审批主管' }], posts: [{ id: 2, name: '经理' }] },
  })
  await flushPromises()
  expect(edit.state.approverRoles).toEqual([{ id: 5, name: '审批主管' }])
  expect(edit.state.approverPosts).toEqual([{ id: 2, name: '经理' }])

  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  expect(edit.state.approvers).toEqual(uploadedRows)
  expect(edit.state.approverStatus).toBe('ready')
})

it('提交保存模板前确认未保存的审批人修改：取消保留编辑且不提交，确认后才保存', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  edit.updateApprover('approve', { sourceType: 'DEPT_LEADER' })
  expect(edit.state.approverDirty).toBe(true)

  h.confirm(false)
  const cancelled = edit.save()
  await flushPromises()
  expect(h.saves).toHaveLength(0)
  await cancelled
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.canSave).toBe(true)
  expect(edit.state.approverDirty).toBe(true)
  expect(h.confirmations).toHaveLength(1)
  expect(h.confirmations[0]).toContain('审批人')

  h.confirm(true)
  const saving = edit.save()
  await flushPromises()
  expect(h.confirmations).toHaveLength(2)
  expect(h.saves).toHaveLength(1)
  h.saves[0].resolve({ code: 200, data: null })
  await saving
  expect(h.navigation).toEqual(['/system/processSet/processTemplate'])
})

it('仅审批人有未保存修改时离开同样确认，取消保留配置', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()
  edit.updateApprover('approve', { sourceType: 'DEPT_LEADER' })

  h.confirm(false)
  expect(await edit.requestLeave()).toBe(false)
  expect(h.confirmations).toHaveLength(1)
  expect(edit.state.phase).toBe('ready')
  expect(edit.state.approvers[0].sourceType).toBe('DEPT_LEADER')

  h.confirm(true)
  expect(await edit.requestLeave()).toBe(true)
  expect(edit.state.phase).toBe('closed')
})

describe('template formRules', () => {
  it('mirrors the server 必填 messages for the basic step', () => {
    const rules = formRules()
    expect(Object.keys(rules).sort()).toEqual(['name', 'processTypeId'])
    expect(emptyMessageOf(rules.name[0])).toBe('审批模板名称不能为空')
    expect(emptyMessageOf(rules.processTypeId[0])).toBe('审批类型不能为空')
  })
})

it('对模板 id 的路径参数编码', async () => {
  const h = harness()
  const edit = h.module.open('A/B')
  await flushPromises()
  expect(h.reads[0].config.url).toBe('/admin/process/processTemplate/get/A%2FB')
  h.reads[0].resolve({ code: 200, data: record('A/B') })
  await edit.ready
  expect(h.approverReads[0].config.url).toBe('/admin/process/processTemplate/approverRules/A%2FB')
  h.approverReads[0].resolve(approverConfig())
  h.optionReads[0].resolve({ code: 200, data: { roles: [], posts: [] } })
  await flushPromises()
})

describe('可视化流程设计（#572）', () => {
  const visualDesign = (nodes) => JSON.stringify({ version: 1, nodes })

  it('四步新建：从空白加号插入审批节点、编辑属性，保存发送结构化设计定义', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '通用报销审批', processTypeId: 3 })
    expect(edit.state.form.processSource).toBe('VISUAL')

    await edit.next()
    expect(edit.state.step).toBe(1)
    h.design({ rule: [], option: {} })
    await edit.next()
    expect(edit.state.step).toBe(2)
    expect(edit.state.canEditDesign).toBe(true)

    const node = edit.addDesignNode()
    expect(node).toMatchObject({ id: 'node_1', name: '审批节点 1' })
    expect(edit.state.selectedNodeId).toBe('node_1')
    expect(edit.state.selectedDesignNode?.id).toBe('node_1')
    expect(edit.state.canSave).toBe(true)

    edit.renameDesignNode('node_1', '部门负责人审批')
    edit.updateDesignNodeApprover('node_1', { sourceType: 'DEPT_LEADER' })
    expect(edit.state.publishIssues).toEqual([
      { level: 'info', message: '共 1 个审批节点，最长审批路径 1 步，分支 0 个' },
    ])

    await edit.next()
    expect(edit.state.step).toBe(3)
    const saving = edit.save()
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config.data).toMatchObject({
      name: '通用报销审批',
      processTypeId: 3,
      processSource: 'VISUAL',
    })
    const design = JSON.parse(h.saves[0].config.data.designDefinition)
    expect(design.version).toBe(1)
    expect(design.nodes).toEqual([
      {
        id: 'node_1',
        type: 'APPROVAL',
        name: '部门负责人审批',
        approver: { sourceType: 'DEPT_LEADER' },
        position: { x: 0, y: 0 },
      },
    ])
    h.saves[0].resolve({ code: 200, data: { id: 'new-visual', revision: 0 } })
    await saving
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.form.id).toBe('new-visual')
    expect(edit.state.form.revision).toBe(0)
    expect(h.navigation).toEqual([])
    expect(h.replacements).toEqual(['/system/processSet/templateSet?id=new-visual&step=3'])
  })

  it('保存后重开还原子节点结构，并可继续编辑后再次保存', async () => {
    const h = harness()
    const id = 'A'
    const edit = h.module.open(id)
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record(id, {
        processSource: 'VISUAL',
        processDefinitionPath: '',
        processDefinitionKey: '',
        designDefinition: visualDesign([
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: '部门负责人审批',
            approver: { sourceType: 'DEPT_LEADER' },
            position: { x: 0, y: 0 },
          },
        ]),
      }),
    })
    await edit.ready

    expect(edit.state.design.nodes).toHaveLength(1)
    expect(edit.state.design.nodes[0].name).toBe('部门负责人审批')
    expect(edit.state.design.nodes[0].approver).toEqual({
      sourceType: 'DEPT_LEADER',
      targetId: '',
    })
    expect(edit.state.canEditDesign).toBe(true)
    expect(edit.state.approverStatus).toBe('idle')

    edit.addDesignNode('node_1')
    edit.renameDesignNode('node_2', '财务审批')
    edit.updateDesignNodeApprover('node_2', { sourceType: 'ROLE', targetId: 7 })
    const saving = edit.save()
    await flushPromises()
    const saved = h.saves[0].config.data
    expect(saved.processSource).toBe('VISUAL')
    expect(saved.processDefinitionPath).toBe('')
    const design = JSON.parse(saved.designDefinition)
    expect(design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])
    expect(design.nodes[1]).toMatchObject({
      name: '财务审批',
      approver: { sourceType: 'ROLE', targetId: 7 },
    })
    h.saves[0].resolve({ code: 200, data: null })
    await saving
  })

  it('损坏或来源不明的可视化内容明确读取失败，不降级为空白新建', async () => {
    const h = harness()
    const broken = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', { processSource: 'VISUAL', designDefinition: '{broken' }),
    })
    await broken.ready
    expect(broken.state.phase).toBe('load-error')
    expect(broken.state.error).toContain('流程设计内容损坏或不兼容')

    const unknown = h.module.open('B')
    await flushPromises()
    h.reads[1].resolve({ code: 200, data: record('B', { processSource: 'MAGIC' }) })
    await unknown.ready
    expect(unknown.state.phase).toBe('load-error')
    expect(unknown.state.error).toContain('流程来源无法确认')
  })

  it('已有模板的流程来源固定，上传来源仍保留原 zip 选择行为', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record('A') })
    await edit.ready
    expect(edit.state.form.processSource).toBe('UPLOAD')
    edit.updateBasic({ processSource: 'VISUAL' })
    expect(edit.state.form.processSource).toBe('UPLOAD')
    expect(edit.state.canEditDesign).toBe(false)
    const upload = edit.selectZip(zip())
    h.uploads[0].resolve(uploaded())
    await upload
    expect(edit.state.zipStatus).toBe('ready')
  })

  it('可视化允许暂缺审批人保存，但名称空白不可保存且问题清单标阻断', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '未完成配置', processTypeId: 3 })
    await edit.next()
    h.design({ rule: [], option: {} })
    await edit.next()
    edit.addDesignNode()
    expect(edit.state.canSave).toBe(true)
    expect(edit.state.publishIssues).toContainEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[审批节点 1]缺少审批人来源',
    })

    edit.renameDesignNode('node_1', '   ')
    expect(edit.state.canSave).toBe(false)
    expect(edit.state.publishIssues).toContainEqual({
      level: 'blocking',
      nodeId: 'node_1',
      message: '审批节点[node_1]名称不能为空',
    })
    edit.renameDesignNode('node_1', '财务审批')
    expect(edit.state.canSave).toBe(true)
    const saving = edit.save()
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    const design = JSON.parse(h.saves[0].config.data.designDefinition)
    expect(design.nodes[0].approver).toEqual({ sourceType: '' })
    h.saves[0].resolve({ code: 200, data: { id: 'new-visual', revision: 0 } })
    await saving
  })

  it('支持指定人员选项与节点自审策略，发布检查提示风险并写入结构化设计定义', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        processDefinitionPath: '',
        processDefinitionKey: '',
        designDefinition: visualDesign([
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: '部门负责人审批',
            approver: { sourceType: 'DEPT_LEADER' },
            position: { x: 0, y: 0 },
          },
        ]),
      }),
    })
    await edit.ready
    h.optionReads[0].resolve({
      code: 200,
      data: {
        roles: [],
        posts: [],
        users: [
          { id: 2, name: '小艾' },
          { id: 3, name: '张三' },
        ],
      },
    })
    await flushPromises()
    expect(edit.state.approverUsers).toEqual([
      { id: 2, name: '小艾' },
      { id: 3, name: '张三' },
    ])

    edit.updateDesignNodeApprover('node_1', { sourceType: 'USER', targetId: 2 })
    edit.updateDesignNodeApprovalMode('node_1', 'COUNTERSIGN')
    edit.updateDesignNodeTimeLimit('node_1', 24)
    edit.updateDesignNodeSelfApproval('node_1', { mode: 'ALLOW' })
    expect(edit.state.publishIssues).toEqual([
      {
        level: 'warning',
        nodeId: 'node_1',
        message: '审批节点[部门负责人审批]允许自审，存在申请人审批本人申请的风险',
      },
      { level: 'info', message: '共 1 个审批节点，最长审批路径 1 步，分支 0 个' },
    ])

    edit.updateDesignNodeSelfApproval('node_1', { mode: 'TRANSFER', transferUser: 3 })
    expect(edit.state.publishIssues.filter((issue) => issue.level === 'blocking')).toEqual([])
    const saving = edit.save()
    await flushPromises()
    const saved = JSON.parse(h.saves[0].config.data.designDefinition)
    expect(saved.nodes[0]).toMatchObject({
      approver: { sourceType: 'USER', targetId: 2 },
      approvalMode: 'COUNTERSIGN',
      timeLimitHours: 24,
      selfApproval: { mode: 'TRANSFER', transferUser: 3 },
    })
    h.saves[0].resolve({ code: 200, data: null })
    await saving
  })
})

describe('可视化金额条件分支（#576）', () => {
  const amountFormProps =
    '[{"type":"inputNumber","field":"amount","title":"报销金额","props":{"precision":2}}]'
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
                approver: { sourceType: 'ROLE', targetId: 826 },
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

  it('读取条件字段目录，编辑条件、调整优先级并保留默认分支，保存发送结构化定义', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        formProps: amountFormProps,
        designDefinition: conditionDesign,
      }),
    })
    await edit.ready

    expect(edit.state.conditionFields).toEqual([
      {
        field: 'amount',
        label: '报销金额',
        type: 'AMOUNT',
        operators: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
      },
    ])
    expect(edit.state.publishIssues).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 2 步，分支 1 个' },
    ])
    edit.selectDesignNode('cond_1')
    expect(edit.state.selectedDesignNode?.type).toBe('CONDITION')

    edit.addDesignBranch('cond_1')
    edit.renameDesignBranch('cond_1', 'branch_2', '超过 10000 元加审')
    edit.updateBranchCondition('cond_1', 'branch_2', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '10000',
    })
    edit.moveDesignBranch('cond_1', 'branch_2', -1)
    expect(edit.state.design.nodes[1].branches.map((branch) => branch.id)).toEqual([
      'branch_2',
      'branch_1',
    ])
    // 拖动调整优先级到目标下标；默认分支固定末尾不可拖动。
    edit.reorderDesignBranch('cond_1', 'branch_2', 1)
    expect(edit.state.design.nodes[1].branches.map((branch) => branch.id)).toEqual([
      'branch_1',
      'branch_2',
    ])
    edit.reorderDesignBranch('cond_1', 'cond_1_default', 0)
    expect(edit.state.design.nodes[1].defaultBranch?.id).toBe('cond_1_default')
    edit.reorderDesignBranch('cond_1', 'branch_2', 0)
    // 默认分支固定末尾不可删除。
    edit.removeDesignBranch('cond_1', 'cond_1_default')
    expect(edit.state.design.nodes[1].defaultBranch?.id).toBe('cond_1_default')

    edit.addDesignApprovalToBranch('cond_1', 'cond_1_default')
    edit.renameDesignNode('node_3', '归档复核')
    edit.updateDesignNodeApprover('node_3', { sourceType: 'DEPT_LEADER' })
    expect(edit.state.selectedDesignNode?.id).toBe('node_3')
    expect(edit.state.publishIssues).toEqual([
      {
        level: 'warning',
        nodeId: 'cond_1',
        branchId: 'branch_1',
        message:
          '条件分支节点[金额分流]的分支[超过 5000 元加审]与更高优先级分支[超过 10000 元加审]存在部分重叠，重叠取值按更高优先级分支流转',
      },
      { level: 'info', message: '共 3 个审批节点，最长审批路径 2 步，分支 2 个' },
    ])

    const saving = edit.save()
    await flushPromises()
    const saved = JSON.parse(h.saves[0].config.data.designDefinition)
    expect(saved.version).toBe(1)
    expect(saved.nodes[1].branches.map((branch) => branch.id)).toEqual(['branch_2', 'branch_1'])
    expect(saved.nodes[1].branches[0].groups[0].conditions[0]).toEqual({
      field: 'amount',
      operator: 'GT',
      value: '10000',
    })
    expect(saved.nodes[1].defaultBranch.nodes[0]).toMatchObject({
      id: 'node_3',
      name: '归档复核',
      approver: { sourceType: 'DEPT_LEADER' },
    })
    h.saves[0].resolve({ code: 200, data: null })
    await saving
  })

  it('空白可视化流程可插入条件分支节点，未填完条件发布检查标阻断', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '金额条件审批', processTypeId: 3 })
    await edit.next()
    h.design({
      rule: [{ type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } }],
      option: {},
    })
    await edit.next()
    expect(edit.state.conditionFields.map((field) => field.field)).toEqual(['amount'])
    const condition = edit.addConditionNode()
    expect(condition).toMatchObject({
      id: 'cond_1',
      type: 'CONDITION',
      defaultBranch: { id: 'cond_1_default', name: '默认分支' },
    })
    expect(edit.state.selectedNodeId).toBe('cond_1')
    const messages = edit.state.publishIssues.map((issue) => issue.message)
    expect(messages).toContain('流程至少需要一个审批节点')
    expect(messages).toContain('条件分支[条件分支 1]缺少条件字段')
    expect(edit.state.canSave).toBe(true)
  })
})

describe('九类条件字段与发布检查（#578）', () => {
  it('通用表单提取九类控件，条件编辑器按类型校验并在发布检查标阻断', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '九类条件审批', processTypeId: 3 })
    await edit.next()
    h.design({
      rule: [
        { type: 'inputNumber', field: 'amount', title: '金额', props: { precision: 2 } },
        {
          type: 'radio',
          field: 'level',
          title: '级别',
          options: [{ label: '普通', value: 'normal' }],
        },
        {
          type: 'checkbox',
          field: 'tags',
          title: '标签',
          options: [{ label: '加班', value: 'ot' }],
        },
        { type: 'switch', field: 'urgent', title: '加急' },
        { type: 'datePicker', field: 'needDate', title: '需要日期' },
        { type: 'input', field: 'reason', title: '事由' },
      ],
      option: {},
    })
    await edit.next()
    expect(edit.state.conditionFields.map((field) => [field.field, field.type])).toEqual([
      ['amount', 'AMOUNT'],
      ['level', 'OPTION'],
      ['tags', 'MULTI_OPTION'],
      ['urgent', 'BOOLEAN'],
      ['needDate', 'DATE'],
      ['reason', 'TEXT'],
    ])
    expect(edit.state.conditionFields[1].options).toEqual([{ label: '普通', value: 'normal' }])
    expect(edit.state.conditionFields[4].operators).toEqual(['BEFORE', 'AFTER', 'BETWEEN'])

    edit.addConditionNode()
    edit.updateBranchCondition('cond_1', 'branch_1', 0, 0, {
      field: 'needDate',
      operator: 'AFTER',
      value: '2026-02-30',
    })
    edit.addDesignApprovalToBranch('cond_1', 'cond_1_default')
    edit.updateDesignNodeApprover('node_1', { sourceType: 'DEPT_LEADER' })
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.updateDesignNodeApprover('node_2', { sourceType: 'DEPT_LEADER' })
    expect(edit.state.publishIssues.map((issue) => issue.message)).toContain(
      '条件字段[需要日期]判断阈值无效',
    )
    edit.updateBranchCondition('cond_1', 'branch_1', 0, 0, { value: '2026-03-01' })
    expect(edit.state.publishIssues).toEqual([
      { level: 'info', message: '共 2 个审批节点，最长审批路径 1 步，分支 1 个' },
    ])
  })
})

describe('真实报销单业务条件字段（#577）', () => {
  it('业务模板按业务类型读取服务端字段目录，通用表单仍从 form_props 提取', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        designDefinition: '{"version":1,"nodes":[]}',
        templatePurpose: 'BUSINESS',
        templateBusinessType: 'expense.claim',
        purposeLocked: true,
        formProps:
          '[{"type":"inputNumber","field":"amount","title":"表单金额","props":{"precision":2}}]',
      }),
    })
    await edit.ready
    expect(h.catalogReads[0].params).toEqual({ businessType: 'expense.claim' })
    expect(edit.state.conditionFields.map((field) => [field.field, field.type])).toEqual([
      ['totalAmount', 'AMOUNT'],
      ['applicantDeptId', 'DEPT'],
      ['applicantId', 'USER'],
    ])
    expect(edit.state.conditionFields[1].operators).toEqual(['IN', 'NOT_IN'])
  })

  it('新建业务模板在进入表单设置前读取业务字段目录，切换业务类型重置缓存', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({
      name: '报销审批',
      processTypeId: 3,
      purpose: 'BUSINESS',
      businessType: 'expense.claim',
    })
    await edit.next()
    expect(edit.state.step).toBe(1)
    expect(edit.state.conditionFields.map((field) => field.field)).toEqual([
      'totalAmount',
      'applicantDeptId',
      'applicantId',
    ])
    edit.previous()
    edit.updateBasic({ businessType: 'attendance.leave' })
    await edit.next()
    expect(edit.state.step).toBe(1)
    expect(edit.state.conditionFields).toEqual([])
    expect(h.catalogReads.map((config) => config.params.businessType)).toEqual([
      'expense.claim',
      'attendance.leave',
    ])
  })
})

describe('嵌套分支与流程结构校验（#579）', () => {
  const amountFormProps =
    '[{"type":"inputNumber","field":"amount","title":"报销金额","props":{"precision":2}}]'

  it('条件分支内可嵌套至三层，第四层拒绝并提示', async () => {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '嵌套条件审批', processTypeId: 3 })
    await edit.next()
    h.design({
      rule: [{ type: 'inputNumber', field: 'amount', title: '报销金额', props: { precision: 2 } }],
      option: {},
    })
    await edit.next()

    edit.addConditionNode()
    edit.updateBranchCondition('cond_1', 'branch_1', 0, 0, {
      field: 'amount',
      operator: 'GT',
      value: '5000',
    })
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.updateDesignNodeApprover('node_1', { sourceType: 'DEPT_LEADER' })
    edit.addDesignApprovalToBranch('cond_1', 'cond_1_default')
    edit.updateDesignNodeApprover('node_2', { sourceType: 'DEPT_LEADER' })

    const second = edit.addDesignConditionToBranch('cond_1', 'branch_1')
    expect(second).toMatchObject({ id: 'cond_2', type: 'CONDITION' })
    const third = edit.addDesignConditionToBranch('cond_2', 'cond_2_default')
    expect(third).toMatchObject({ id: 'cond_3', type: 'CONDITION' })
    const blocked = edit.addDesignConditionToBranch('cond_3', 'branch_1')
    expect(blocked).toBeNull()
    expect(h.notices).toContain('条件分支最多嵌套三层')
    expect(edit.state.selectedNodeId).toBe('cond_3')
  })

  it('发布检查阻断不可达分支，调换优先级后降为部分重叠警告', async () => {
    const design = {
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
                  approver: { sourceType: 'ROLE', targetId: 821 },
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
                  approver: { sourceType: 'ROLE', targetId: 822 },
                  position: { x: 0, y: 0 },
                },
              ],
            },
          ],
          defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
          position: { x: 180, y: 80 },
        },
      ],
    }
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        formProps: amountFormProps,
        designDefinition: JSON.stringify(design),
      }),
    })
    await edit.ready
    expect(edit.state.publishIssues).toContainEqual({
      level: 'blocking',
      nodeId: 'cond_1',
      branchId: 'branch_2',
      message:
        '条件分支节点[金额分流]的分支[超过 10000 元加审]永远不可达：更高优先级分支[超过 5000 元加审]已覆盖其全部取值',
    })

    edit.moveDesignBranch('cond_1', 'branch_2', -1)
    const issues = edit.state.publishIssues
    expect(
      issues.filter((issue) => issue.level === 'blocking' && issue.message.includes('永远不可达')),
    ).toEqual([])
    expect(issues).toContainEqual({
      level: 'warning',
      nodeId: 'cond_1',
      branchId: 'branch_1',
      message:
        '条件分支节点[金额分流]的分支[超过 5000 元加审]与更高优先级分支[超过 10000 元加审]存在部分重叠，重叠取值按更高优先级分支流转',
    })
  })
})

describe('多级审批与画布编辑（#573）', () => {
  async function visualOpening() {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '多级审批', processTypeId: 3 })
    await edit.next()
    h.design({ rule: [], option: {} })
    await edit.next()
    expect(edit.state.step).toBe(2)
    expect(edit.state.canEditDesign).toBe(true)
    return { h, edit }
  }

  it('当前会话内撤销重做覆盖节点增删改移复制，新编辑清空重做栈', async () => {
    const { edit } = await visualOpening()
    expect(edit.state.canUndoDesign).toBe(false)
    expect(edit.state.canRedoDesign).toBe(false)

    edit.addDesignNode()
    edit.addDesignNode()
    edit.addDesignNode()
    edit.renameDesignNode('node_1', 'A')
    edit.renameDesignNode('node_2', 'B')
    edit.renameDesignNode('node_3', 'C')
    edit.moveDesignNode('node_3', -1)
    edit.moveDesignNode('node_3', -1)
    expect(edit.state.design.nodes.map((node) => node.name)).toEqual(['C', 'A', 'B'])
    expect(edit.state.canUndoDesign).toBe(true)

    // 复制得到新 id 并选中副本。
    const copy = edit.copyDesignNode('node_1')
    expect(copy).toMatchObject({ id: 'node_4', name: 'A 副本' })
    expect(edit.state.selectedNodeId).toBe('node_4')
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_3',
      'node_1',
      'node_4',
      'node_2',
    ])

    // 删除审批节点（无子节点直接删除，不弹确认）。
    await edit.removeDesignNode('node_4')
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_3', 'node_1', 'node_2'])
    expect(edit.state.selectedNodeId).toBe('')

    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_3',
      'node_1',
      'node_4',
      'node_2',
    ])
    expect(edit.state.canRedoDesign).toBe(true)

    // 连续撤销回到初始空白，再逐步重做。
    let guard = 0
    while (edit.state.canUndoDesign && guard++ < 50) edit.undoDesign()
    expect(edit.state.design.nodes).toEqual([])
    expect(edit.state.canRedoDesign).toBe(true)
    edit.redoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1'])
    edit.redoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])

    // 新编辑清空重做栈。
    edit.addDesignNode()
    expect(edit.state.canRedoDesign).toBe(false)
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'node_3'])
  })

  it('同一节点连续改名合并为一次撤销，撤销后选择不存在的节点自动清空', async () => {
    const { edit } = await visualOpening()
    edit.addDesignNode()
    edit.renameDesignNode('node_1', '审')
    edit.renameDesignNode('node_1', '审批')
    edit.renameDesignNode('node_1', '审批节点')
    edit.undoDesign()
    expect(edit.state.design.nodes[0].name).toBe('审批节点 1')

    edit.selectDesignNode('node_1')
    edit.addDesignNode()
    edit.undoDesign()
    expect(edit.state.selectedNodeId).toBe('')
  })

  it('删除含子节点的条件结构前确认影响数量，取消保留、确认删除后可撤销恢复', async () => {
    const { h, edit } = await visualOpening()
    edit.addConditionNode()
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.addDesignConditionToBranch('cond_1', 'branch_1')
    edit.addDesignApprovalToBranch('cond_2', 'cond_2_default')
    edit.addDesignApprovalToBranch('cond_1', 'cond_1_default')
    const before = JSON.stringify(edit.state.design)

    h.confirm(false)
    await edit.removeDesignNode('cond_1')
    expect(JSON.stringify(edit.state.design)).toBe(before)
    expect(h.confirmations).toHaveLength(1)
    expect(h.confirmations[0]).toContain('删除条件分支节点[条件分支 1]')
    expect(h.confirmations[0]).toContain('4 个分支')
    expect(h.confirmations[0]).toContain('4 个下级节点')

    h.confirm(true)
    await edit.removeDesignNode('cond_1')
    expect(edit.state.design.nodes).toEqual([])
    expect(edit.state.selectedNodeId).toBe('')

    edit.undoDesign()
    expect(JSON.stringify(edit.state.design)).toBe(before)
    expect(edit.state.selectedDesignNode).toBeNull()
  })

  it('删除分支前对含节点分支确认影响数量，空分支与默认分支不确认也不可删', async () => {
    const { h, edit } = await visualOpening()
    edit.addConditionNode()
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.addDesignBranch('cond_1')
    h.confirm(false)
    await edit.removeDesignBranch('cond_1', 'branch_1')
    expect(h.confirmations).toHaveLength(1)
    expect(h.confirmations[0]).toContain('删除分支[条件分支 1]')
    expect(h.confirmations[0]).toContain('2 个节点')
    expect(edit.state.design.nodes[0].branches).toHaveLength(2)

    // 默认分支固定末尾不可删除，不触发确认。
    await edit.removeDesignBranch('cond_1', 'cond_1_default')
    expect(h.confirmations).toHaveLength(1)
    expect(edit.state.design.nodes[0].defaultBranch?.id).toBe('cond_1_default')

    // 空分支直接删除，不确认。
    await edit.removeDesignBranch('cond_1', 'branch_2')
    expect(h.confirmations).toHaveLength(1)
    expect(edit.state.design.nodes[0].branches.map((branch) => branch.id)).toEqual(['branch_1'])

    // 确认后删除含节点分支，可撤销恢复。
    h.confirm(true)
    await edit.removeDesignBranch('cond_1', 'branch_1')
    expect(edit.state.design.nodes[0].branches).toEqual([])
    edit.undoDesign()
    expect(edit.state.design.nodes[0].branches[0].nodes).toHaveLength(2)
  })

  it('上下移动分支内节点与复制分支内节点均可撤销重做，条件编辑也进历史', async () => {
    const { edit } = await visualOpening()
    edit.addConditionNode()
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.addDesignApprovalToBranch('cond_1', 'branch_1')
    edit.moveDesignNode('node_2', -1)
    expect(edit.state.design.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_2',
      'node_1',
    ])
    edit.undoDesign()
    expect(edit.state.design.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
    ])
    edit.redoDesign()
    expect(edit.state.design.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_2',
      'node_1',
    ])

    edit.addBranchConditionGroup('cond_1', 'branch_1')
    expect(edit.state.design.nodes[0].branches[0].groups).toHaveLength(2)
    edit.undoDesign()
    expect(edit.state.design.nodes[0].branches[0].groups).toHaveLength(1)

    const copied = edit.copyDesignNode('node_2')
    expect(copied?.id).toBe('node_3')
    expect(edit.state.design.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_2',
      'node_3',
      'node_1',
    ])
    edit.undoDesign()
    expect(edit.state.design.nodes[0].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_2',
      'node_1',
    ])
  })

  it('离开或重新打开后撤销重做历史清空，已保存结构按顺序还原', async () => {
    const { h, edit } = await visualOpening()
    edit.addDesignNode()
    edit.addDesignNode()
    edit.renameDesignNode('node_1', '一审')
    edit.renameDesignNode('node_2', '二审')
    edit.moveDesignNode('node_2', -1)
    expect(edit.state.canUndoDesign).toBe(true)
    edit.dispose()

    const reopened = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        designDefinition: JSON.stringify({
          version: 1,
          nodes: [
            {
              id: 'node_2',
              type: 'APPROVAL',
              name: '二审',
              approver: { sourceType: 'DEPT_LEADER' },
              position: { x: 0, y: 0 },
            },
            {
              id: 'node_1',
              type: 'APPROVAL',
              name: '一审',
              approver: { sourceType: 'DEPT_LEADER' },
              position: { x: 0, y: 0 },
            },
          ],
        }),
      }),
    })
    await reopened.ready
    expect(reopened.state.design.nodes.map((node) => node.name)).toEqual(['二审', '一审'])
    expect(reopened.state.canUndoDesign).toBe(false)
    expect(reopened.state.canRedoDesign).toBe(false)
  })
})

describe('模板修订与保存冲突（#574）', () => {
  it('读取模板修订并在更新时随保存提交，缺失按 0，损坏修订读取失败', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record('A', { revision: 5 }) })
    await edit.ready
    expect(edit.state.form.revision).toBe(5)
    const saving = edit.save()
    await flushPromises()
    expect(h.saves[0].config.data).toMatchObject({ id: 'A', revision: 5 })
    h.saves[0].resolve({ code: 200, data: null })
    await saving

    const legacy = h.module.open('B')
    await flushPromises()
    h.reads[1].resolve({ code: 200, data: record('B') })
    await legacy.ready
    expect(legacy.state.form.revision).toBe(0)
    const legacySaving = legacy.save()
    await flushPromises()
    expect(h.saves[1].config.data).toMatchObject({ id: 'B', revision: 0 })
    h.saves[1].resolve({ code: 200, data: null })
    await legacySaving

    const broken = h.module.open('C')
    await flushPromises()
    h.reads[2].resolve({ code: 200, data: record('C', { revision: 'five' }) })
    await broken.ready
    expect(broken.state.phase).toBe('load-error')
    expect(broken.state.error).toContain('模板修订无法确认')
  })

  it('保存冲突保留本页未保存内容并提供查看最新版本入口', async () => {
    const { BusinessRequestFailure } = await import('@/request/request-failure')
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record('A', { revision: 2 }) })
    await edit.ready
    edit.updateBasic({ name: '本页未保存内容' })
    const saving = edit.save()
    await flushPromises()
    expect(h.saves[0].config.data).toMatchObject({ id: 'A', revision: 2, name: '本页未保存内容' })
    h.saves[0].reject(new BusinessRequestFailure('retryable', TEMPLATE_CONFLICT_MESSAGE, 201))
    await saving
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.saveConflict).toBe(true)
    expect(edit.state.error).toBe(TEMPLATE_CONFLICT_MESSAGE)
    expect(edit.state.form.name).toBe('本页未保存内容')
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.canEdit).toBe(true)
    expect(edit.state.canSave).toBe(false)
    edit.openLatest()
    expect(h.lists).toEqual(['/system/processSet/templateSet?id=A'])
  })

  it('正式传输保存返回 201 冲突时保留内容且不进入结果待确认', async () => {
    const h = await transportHarness(async (config) => {
      if (config.url.endsWith('/update')) return { code: 201, message: TEMPLATE_CONFLICT_MESSAGE }
      return { code: 200, data: null }
    })
    try {
      const edit = h.module.open('A')
      await edit.ready
      edit.updateBasic({ name: '本地对照内容' })
      await edit.save()
      expect(edit.state.phase).toBe('ready')
      expect(edit.state.saveConflict).toBe(true)
      expect(edit.state.error).toBe(TEMPLATE_CONFLICT_MESSAGE)
      expect(edit.state.form.name).toBe('本地对照内容')
      expect(edit.state.canSave).toBe(false)
      expect(edit.state.canEdit).toBe(true)
      expect(h.globalNotices).toEqual([])
    } finally {
      h.restore()
    }
  })

  it('可视化版本允许暂缺审批人与未填完条件保存，未完成配置仍可保存后继续编辑', async () => {
    const h = harness()
    const incomplete = {
      version: 1,
      nodes: [
        { id: 'node_1', type: 'APPROVAL', name: '财务审批' },
        {
          id: 'cond_1',
          type: 'CONDITION',
          name: '金额分流',
          branches: [
            {
              id: 'branch_1',
              name: '大额加审',
              groups: [{ conditions: [{ field: 'ghost', operator: 'GT', value: '' }] }],
              nodes: [],
            },
          ],
          defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        },
      ],
    }
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        designDefinition: JSON.stringify(incomplete),
        formProps: '[]',
        formOptions: '{}',
        revision: 1,
      }),
    })
    await edit.ready
    expect(edit.state.canSave).toBe(true)
    expect(edit.state.publishIssues.some((issue) => issue.level === 'blocking')).toBe(true)
    const saving = edit.save()
    await flushPromises()
    expect(h.saves[0].config.data).toMatchObject({ id: 'A', revision: 1 })
    const savedNodes = JSON.parse(h.saves[0].config.data.designDefinition).nodes
    expect(savedNodes.map((node) => ({ id: node.id, name: node.name }))).toEqual([
      { id: 'node_1', name: '财务审批' },
      { id: 'cond_1', name: '金额分流' },
    ])
    expect(savedNodes[0].approver.sourceType).toBe('')
    expect(savedNodes[1].branches[0].groups[0].conditions[0]).toMatchObject({
      field: 'ghost',
      value: '',
    })
    h.saves[0].resolve({ code: 200, data: null })
    await saving
  })
})

describe('流程范例快捷创建与 replaceDesign（#584）', () => {
  async function visualOpening() {
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '范例审批', processTypeId: 3 })
    await edit.next()
    h.design({ rule: [], option: {} })
    await edit.next()
    expect(edit.state.step).toBe(2)
    expect(edit.state.canEditDesign).toBe(true)
    return { h, edit }
  }

  it('空白设计应用范例不确认，写入设计、置脏、清空选中并可撤销重做', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', {
        processSource: 'VISUAL',
        designDefinition: '{"version":1,"nodes":[]}',
      }),
    })
    await edit.ready
    await edit.next()
    h.design({ rule: [], option: {} })
    await edit.next()
    expect(edit.state.step).toBe(2)
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.canUndoDesign).toBe(false)

    const applied = await edit.replaceDesign(buildDesignExample('multi'), '多级审批')
    expect(applied).toBe(true)
    expect(h.confirmations).toEqual([])
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.selectedNodeId).toBe('')
    expect(edit.state.design.nodes.map((node) => node.name)).toEqual([
      '部门负责人审批',
      '分管领导审批',
      '总经理审批',
    ])
    expect(edit.state.canUndoDesign).toBe(true)
    expect(edit.state.publishIssues.map((issue) => issue.message)).toEqual([
      '审批节点[部门负责人审批]缺少审批人来源',
      '审批节点[分管领导审批]缺少审批人来源',
      '审批节点[总经理审批]缺少审批人来源',
      '共 3 个审批节点，最长审批路径 3 步，分支 0 个',
    ])

    edit.undoDesign()
    expect(edit.state.design).toEqual(blankDesign())
    expect(edit.state.canRedoDesign).toBe(true)
    edit.redoDesign()
    expect(edit.state.design.nodes).toHaveLength(3)
  })

  it('已有内容应用范例先确认：取消保留原设计与选中，确认替换后可撤销恢复', async () => {
    const { h, edit } = await visualOpening()
    edit.addDesignNode()
    edit.renameDesignNode('node_1', '原审批节点')
    edit.selectDesignNode('node_1')
    const before = JSON.stringify(edit.state.design)
    const undoLength = edit.state.undoStack.length

    h.confirm(false)
    const cancelled = await edit.replaceDesign(buildDesignExample('amount'), '金额分级审批')
    expect(cancelled).toBe(false)
    expect(h.confirmations).toHaveLength(1)
    expect(h.confirmations[0]).toContain('应用范例[金额分级审批]')
    expect(h.confirmations[0]).toContain('替换当前设计')
    expect(JSON.stringify(edit.state.design)).toBe(before)
    expect(edit.state.selectedNodeId).toBe('node_1')
    expect(edit.state.undoStack).toHaveLength(undoLength)

    h.confirm(true)
    const applied = await edit.replaceDesign(buildDesignExample('amount'), '金额分级审批')
    expect(applied).toBe(true)
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'cond_1'])
    expect(edit.state.selectedNodeId).toBe('')
    expect(edit.state.undoStack).toHaveLength(undoLength + 1)

    edit.undoDesign()
    expect(JSON.stringify(edit.state.design)).toBe(before)
    expect(edit.state.selectedNodeId).toBe('')
  })

  it('应用空白同样确认并替换已有设计，替换后与范例模板及外部对象相互独立', async () => {
    const { h, edit } = await visualOpening()
    const source = buildDesignExample('department')
    h.confirm(true)
    expect(await edit.replaceDesign(source, '部门分流审批')).toBe(true)
    expect(edit.state.design.nodes[0].type).toBe('CONDITION')

    source.nodes[0].name = '外部被改'
    expect(edit.state.design.nodes[0].name).toBe('部门分流')
    edit.renameDesignNode('node_1', '部门审批')
    expect(buildDesignExample('department').nodes[0].branches?.[0]?.nodes?.[0]?.name).toBe(
      '指定部门负责人审批',
    )

    h.confirm(true)
    expect(await edit.replaceDesign(blankDesign(), '')).toBe(true)
    expect(edit.state.design).toEqual(blankDesign())
    expect(h.confirmations.at(-1)).toContain('应用空白设计')
    edit.undoDesign()
    expect(edit.state.design.nodes[0].type).toBe('CONDITION')
  })

  it('非可视化或不可编辑状态拒绝替换设计，不弹确认也不改设计', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record('A', { processSource: 'UPLOAD' }) })
    await edit.ready
    expect(await edit.replaceDesign(buildDesignExample('single'), '单级审批')).toBe(false)
    expect(edit.state.design).toEqual(blankDesign())
    expect(h.confirmations).toEqual([])
  })
})

describe('发布检查与警告确认发布（#582）', () => {
  const visualRecord = (extra = {}) =>
    record('A', {
      processSource: 'VISUAL',
      designDefinition: '{"version":1,"nodes":[]}',
      revision: 1,
      ...extra,
    })

  const checkPayload = (extra = {}) => ({
    versionId: 'A',
    templateId: 'T',
    versionNo: 1,
    revision: 1,
    processSource: 'VISUAL',
    canPublish: false,
    simulationValid: true,
    contentFingerprint: 'f'.repeat(64),
    simulationId: 9,
    blocking: [],
    warnings: [
      {
        level: 'warning',
        code: 'UNCOVERED_BRANCH:cond_1:cond_1_default',
        message: '条件分支节点[金额分流]的分支[默认分支]尚未被成功模拟覆盖',
        nodeId: 'cond_1',
        branchId: 'cond_1_default',
      },
    ],
    infos: [{ level: 'info', code: 'SUMMARY', message: '共 1 个审批节点' }],
    stats: { nodeCount: 1, longestPath: 1, branchCount: 1 },
    coverage: {
      totalBranches: 2,
      coveredBranches: 1,
      uncoveredBranches: 1,
      totalPaths: 2,
      coveredPaths: 1,
      uncoveredPaths: 1,
      branches: [],
    },
    warningFingerprint: 'w'.repeat(64),
    ...extra,
  })

  async function openedVisual(extraRecord = {}) {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord(extraRecord) })
    await edit.ready
    return { h, edit }
  }

  async function loadCheck(h, edit, payload) {
    const loading = edit.loadPublishCheck()
    await flushPromises()
    const request = h.saves.at(-1)
    expect(request.config.url).toContain('/publishCheck/A')
    request.resolve({ code: 200, data: payload })
    await loading
    await flushPromises()
  }

  it('读取发布检查、确认当前全部警告后携带确认项发布，并记录成功提示与导航', async () => {
    const { h, edit } = await openedVisual()
    await loadCheck(h, edit, checkPayload())
    expect(edit.state.publishCheckStatus).toBe('ready')
    expect(edit.state.publishCheck.blocking).toEqual([])
    expect(edit.state.publishCheck.warnings).toHaveLength(1)
    expect(edit.state.publishCheck.coverage.coveredBranches).toBe(1)
    expect(edit.state.publishCheck.stats).toEqual({ nodeCount: 1, longestPath: 1, branchCount: 1 })
    expect(edit.state.warningsConfirmed).toBe(false)
    expect(edit.state.canPublish).toBe(false)

    edit.setWarningsConfirmed(true)
    expect(edit.state.confirmedWarnings).toEqual(['UNCOVERED_BRANCH:cond_1:cond_1_default'])
    expect(edit.state.warningsConfirmed).toBe(true)
    // 发布说明必填：未填写时即使警告已确认也不能发布。
    expect(edit.state.canPublish).toBe(false)
    edit.updateReleaseNote('   ')
    expect(edit.state.canPublish).toBe(false)
    edit.updateReleaseNote('调'.repeat(501))
    expect(edit.state.canPublish).toBe(false)
    edit.updateReleaseNote('调整报销审批制度')
    expect(edit.state.canPublish).toBe(true)
    edit.setWarningsConfirmed(false)
    expect(edit.state.confirmedWarnings).toEqual([])
    expect(edit.state.canPublish).toBe(false)
    edit.setWarningsConfirmed(true)

    const publishing = edit.publishTemplate()
    await flushPromises()
    const request = h.saves.at(-1)
    expect(request.config.url).toContain('/publish/A')
    expect(request.config.method).toBe('post')
    expect(request.config.data).toEqual({
      revision: 1,
      releaseNote: '调整报销审批制度',
      confirmedWarnings: ['UNCOVERED_BRANCH:cond_1:cond_1_default'],
    })
    request.resolve({ code: 200, data: null })
    await publishing
    expect(h.notices).toContain('发布成功')
    expect(h.navigation).toEqual(['/system/processSet/processTemplate'])
  })

  it('按 UTC+8 预约发布携带同版修订、说明与已确认警告，成功后返回列表', async () => {
    const { h, edit } = await openedVisual()
    await loadCheck(h, edit, checkPayload())
    edit.setWarningsConfirmed(true)
    edit.updateReleaseNote('双十一制度切换')

    // 过去的预约时间不发送请求。
    await edit.scheduleTemplate('2000-01-01T12:00')
    expect(h.saves.some((entry) => String(entry.config.url).includes('/schedule/'))).toBe(false)

    const scheduling = edit.scheduleTemplate('2099-01-01T12:00')
    await flushPromises()
    const request = h.saves.at(-1)
    expect(request.config.url).toContain('/schedule/A')
    expect(request.config.method).toBe('post')
    expect(request.config.data).toEqual({
      scheduledAt: '2099-01-01T12:00:00',
      revision: 1,
      releaseNote: '双十一制度切换',
      confirmedWarnings: ['UNCOVERED_BRANCH:cond_1:cond_1_default'],
    })
    request.resolve({ code: 200, data: null })
    await scheduling
    expect(h.notices).toContain('已预约发布')
    expect(h.navigation).toEqual(['/system/processSet/processTemplate'])
  })

  it('预约时间校验失败时写入发布错误且不发送请求', async () => {
    const { h, edit } = await openedVisual()
    await loadCheck(h, edit, checkPayload())
    edit.setWarningsConfirmed(true)
    edit.updateReleaseNote('预约时间已过期')
    await edit.scheduleTemplate('2000-01-01T12:00')
    expect(edit.state.publishError).toBe('预约发布时间必须晚于当前时间')
    expect(h.saves.some((entry) => String(entry.config.url).includes('/schedule/'))).toBe(false)

    const scheduling = edit.scheduleTemplate('2099-01-01T12:00')
    await flushPromises()
    expect(edit.state.publishError).toBe('')
    h.saves.at(-1).resolve({ code: 200, data: null })
    await scheduling
  })

  it('阻断、无有效模拟、未确认警告、未保存修改与修订不一致时不能发布', async () => {
    const { h, edit } = await openedVisual()
    await loadCheck(
      h,
      edit,
      checkPayload({
        blocking: [
          { level: 'blocking', code: 'APPROVER_INVALID', message: '指定人员不存在或已停用' },
        ],
        simulationValid: false,
      }),
    )
    edit.setWarningsConfirmed(true)
    expect(edit.state.canPublish).toBe(false)
    await edit.publishTemplate()
    await flushPromises()
    expect(h.saves.some((entry) => String(entry.config.url).includes('/publish/A'))).toBe(false)

    await loadCheck(h, edit, checkPayload({ simulationValid: false }))
    edit.setWarningsConfirmed(true)
    expect(edit.state.canPublish).toBe(false)

    await loadCheck(h, edit, checkPayload())
    edit.setWarningsConfirmed(false)
    expect(edit.state.canPublish).toBe(false)

    edit.setWarningsConfirmed(true)
    edit.updateReleaseNote('发布说明')
    expect(edit.state.canPublish).toBe(true)
    edit.updateBasic({ name: '未保存修改' })
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.canPublish).toBe(false)
  })

  it('发布检查修订与当前表单修订不一致时不可发布', async () => {
    const { h, edit } = await openedVisual()
    await loadCheck(h, edit, checkPayload({ revision: 0 }))
    edit.setWarningsConfirmed(true)
    expect(edit.state.canPublish).toBe(false)
  })

  it('上传版本发布检查无警告时发布载荷不携带确认项', async () => {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({
      code: 200,
      data: record('A', { processSource: 'UPLOAD', revision: 2 }),
    })
    await edit.ready
    await loadCheck(
      h,
      edit,
      checkPayload({
        revision: 2,
        processSource: 'UPLOAD',
        warnings: [],
        coverage: null,
        blocking: [],
        simulationValid: true,
      }),
    )
    expect(edit.state.warningsConfirmed).toBe(false)
    expect(edit.state.canPublish).toBe(false)
    edit.updateReleaseNote('上传流程包发布说明')
    expect(edit.state.canPublish).toBe(true)
    const publishing = edit.publishTemplate()
    await flushPromises()
    const request = h.saves.at(-1)
    expect(request.config.data).toEqual({
      revision: 2,
      releaseNote: '上传流程包发布说明',
    })
    request.resolve({ code: 200, data: null })
    await publishing
  })

  it('支持从列表发布入口直接打开发布检查步骤', async () => {
    const h = harness()
    const edit = h.module.open('A', 3)
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord() })
    await edit.ready
    expect(edit.state.step).toBe(3)
  })

  it('多选模拟字段无损提交含空格与逗号的选项值并展示命中分支', async () => {
    const formProps = JSON.stringify([
      {
        type: 'select',
        field: 'tags',
        title: '地区标签',
        props: { multiple: true },
        options: [
          { label: '纽约', value: 'New York' },
          { label: '含逗号', value: 'A,B' },
        ],
      },
    ])
    const designDefinition = JSON.stringify({
      version: 1,
      nodes: [
        {
          id: 'cond_1',
          type: 'CONDITION',
          name: '地区分流',
          branches: [
            {
              id: 'branch_1',
              name: '纽约专人审批',
              groups: [
                {
                  conditions: [{ field: 'tags', operator: 'CONTAINS_ANY', value: '["New York"]' }],
                },
              ],
              nodes: [],
            },
          ],
          defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        },
      ],
    })
    const { h, edit } = await openedVisual({ formProps, designDefinition })
    edit.selectSimulationApplicant(4)
    edit.updateSimulationTestData('tags', '["New York","A,B"]')
    const running = edit.runSimulation()
    await flushPromises()
    const simulateRequest = h.saves.at(-1)
    expect(simulateRequest.config.url).toContain('/simulate/A')
    expect(simulateRequest.config.data).toEqual({
      applicantId: 4,
      testData: { tags: ['New York', 'A,B'] },
    })
    simulateRequest.resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'f'.repeat(64),
        steps: [
          {
            nodeId: 'cond_1',
            nodeType: 'CONDITION',
            nodeName: '地区分流',
            selectedBranchId: 'branch_1',
            selectedBranchName: '纽约专人审批',
            defaultBranchSelected: false,
            branches: [
              {
                branchId: 'branch_1',
                branchName: '纽约专人审批',
                matched: true,
                defaultBranch: false,
                evaluated: true,
              },
            ],
          },
        ],
        warnings: [],
        fields: [
          {
            field: 'tags',
            label: '地区标签',
            type: 'MULTI_OPTION',
            value: ['New York', 'A,B'],
          },
        ],
      },
    })
    await running
    await flushPromises()
    expect(edit.state.simulationResult.success).toBe(true)
    expect(edit.state.simulationResult.steps[0].selectedBranchName).toBe('纽约专人审批')
    expect(edit.state.simulationResult.steps[0].branches[0].matched).toBe(true)
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()
  })

  it('模拟运行成功后刷新发布检查，使覆盖与有效模拟结论保持最新', async () => {
    const { h, edit } = await openedVisual()
    edit.selectSimulationApplicant('4')
    const running = edit.runSimulation()
    await flushPromises()
    const simulateRequest = h.saves.at(-1)
    expect(simulateRequest.config.url).toContain('/simulate/A')
    simulateRequest.resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'f'.repeat(64),
        steps: [],
        warnings: [],
        fields: [],
      },
    })
    await running
    await flushPromises()
    const checkRequest = h.saves.at(-1)
    expect(checkRequest.config.url).toContain('/publishCheck/A')
    checkRequest.resolve({ code: 200, data: checkPayload() })
    await flushPromises()
    expect(edit.state.simulationResult.success).toBe(true)
    expect(edit.state.publishCheckStatus).toBe('ready')
    expect(edit.state.publishCheck.simulationValid).toBe(true)
  })

  it('无编辑权限时以只读打开已保存版本，仍可选择申请人运行模拟但不能编辑保存发布', async () => {
    const h = harness()
    h.options.canEdit = () => false
    h.options.canPublish = () => false
    const edit = h.module.open('A', 3)
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord() })
    await edit.ready

    expect(edit.state.phase).toBe('ready')
    expect(edit.state.step).toBe(3)
    expect(edit.state.canEdit).toBe(false)
    expect(edit.state.canSave).toBe(false)
    edit.updateBasic({ name: '不允许改名' })
    expect(edit.state.form.name).toBe('请假审批')

    edit.selectSimulationApplicant('4')
    expect(edit.state.canRunSimulation).toBe(true)
    const running = edit.runSimulation()
    await flushPromises()
    const simulateRequest = h.saves.at(-1)
    expect(simulateRequest.config.url).toContain('/simulate/A')
    simulateRequest.resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'f'.repeat(64),
        steps: [],
        warnings: [],
        fields: [],
      },
    })
    await running
    await flushPromises()
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()

    edit.updateReleaseNote('发布说明')
    expect(edit.state.canPublish).toBe(false)
    const before = h.saves.length
    await edit.save()
    await edit.publishTemplate()
    expect(h.saves.length).toBe(before)
  })

  it('服务端拒绝发布时保留页面并展示错误，冲突进入查看最新版，其余错误刷新发布检查', async () => {
    const { BusinessRequestFailure } = await import('@/request/request-failure')
    const { h, edit } = await openedVisual()
    await loadCheck(h, edit, checkPayload({ warnings: [] }))
    edit.updateReleaseNote('发布说明')
    expect(edit.state.canPublish).toBe(true)

    const publishing = edit.publishTemplate()
    await flushPromises()
    const request = h.saves.at(-1)
    request.reject(
      new BusinessRequestFailure('retryable', '存在未确认的风险警告，请确认后发布', 201),
    )
    await publishing
    await flushPromises()
    expect(edit.state.publishError).toBe('存在未确认的风险警告，请确认后发布')
    expect(edit.state.saveConflict).toBe(false)
    expect(edit.state.phase).toBe('ready')
    expect(h.saves.at(-1).config.url).toContain('/publishCheck/A')
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()

    await loadCheck(h, edit, checkPayload({ warnings: [] }))
    const conflicted = edit.publishTemplate()
    await flushPromises()
    const conflictRequest = h.saves.at(-1)
    conflictRequest.reject(new BusinessRequestFailure('retryable', TEMPLATE_CONFLICT_MESSAGE, 201))
    await conflicted
    await flushPromises()
    expect(edit.state.saveConflict).toBe(true)
    expect(edit.state.publishError).toBe(TEMPLATE_CONFLICT_MESSAGE)
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()
  })
})

it('模拟申请人按关键词查询并忽略过期结果', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  const first = edit.loadSimulationApplicants()
  const next = edit.loadSimulationApplicants(' 张三 ')
  expect(h.saves[1].config.params).toEqual({ keyword: '张三' })
  h.saves[1].resolve({ code: 200, data: [{ id: 101, name: '张三' }] })
  await next
  h.saves[0].resolve({ code: 200, data: [] })
  await first
  expect(edit.state.simulationApplicants[0].name).toBe('张三')
})

it('预约发布锁定期间禁止编辑、保存与发布，并保留失败提醒', async () => {
  const h = harness()
  const locked = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({
    code: 200,
    data: record('A', {
      publishSchedule: {
        id: 1,
        status: 'PENDING',
        scheduledAt: '2027-01-01T12:00:00',
      },
    }),
  })
  await locked.ready
  expect(locked.state.scheduleLocked).toBe(true)
  expect(locked.state.form.publishSchedule?.scheduledAt).toBe('2027-01-01T12:00:00')
  expect(locked.state.canEdit).toBe(false)
  expect(locked.state.canSave).toBe(false)
  expect(locked.state.canPublish).toBe(false)

  const failed = h.module.open('B')
  await flushPromises()
  h.reads[1].resolve({
    code: 200,
    data: record('B', {
      publishSchedule: {
        id: 2,
        status: 'FAILED',
        scheduledAt: '2027-01-01T12:00:00',
        failureReason: '指定人员不存在或已停用',
      },
    }),
  })
  await failed.ready
  expect(failed.state.scheduleLocked).toBe(false)
  expect(failed.state.canEdit).toBe(true)
  expect(failed.state.form.publishSchedule?.failureReason).toBe('指定人员不存在或已停用')
})

it('打开上传模板读取流程包结构报告，上传新 zip 采用响应报告，移除与恢复按对应 zip 切换', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()

  expect(h.reportReads).toHaveLength(1)
  expect(h.reportReads[0].config.url).toBe('/admin/process/processTemplate/packageReport/A')
  expect(edit.state.packageReportStatus).toBe('loading')
  h.reportReads[0].resolve({ code: 200, data: packageReport('savedFlow') })
  await flushPromises()
  expect(edit.state.packageReportStatus).toBe('ready')
  expect(edit.state.packageReport.processDefinitionKey).toBe('savedFlow')

  const upload = edit.selectZip(zip('new.zip'))
  expect(edit.state.packageReport).toBeNull()
  expect(edit.state.packageReportStatus).toBe('idle')
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/new.zip',
      processDefinitionKey: 'new',
      userTasks: [],
      packageReport: packageReport('newFlow', {
        unsupportedNodes: [
          {
            nodeId: 'timer',
            nodeName: '等待',
            nodeType: 'intermediateCatchEvent',
            category: 'TIMER',
            reason: '可视化设计器不支持定时器事件（timer），不能自动转换。',
          },
        ],
      }),
    },
  })
  await upload
  expect(edit.state.packageReportStatus).toBe('ready')
  expect(edit.state.packageReport.processDefinitionKey).toBe('newFlow')
  expect(edit.state.packageReport.unsupportedNodes).toHaveLength(1)

  edit.removeZip()
  expect(edit.state.packageReport).toBeNull()
  expect(edit.state.packageReportStatus).toBe('idle')
  expect(edit.state.packageReportError).toBe('')

  edit.restoreZip()
  expect(edit.state.packageReportStatus).toBe('ready')
  expect(edit.state.packageReport.processDefinitionKey).toBe('newFlow')
})

it('流程包报告读取失败可重试，迟到旧报告不覆盖新上传 zip 的报告', async () => {
  const h = harness()
  const edit = h.module.open('A')
  await flushPromises()
  h.reads[0].resolve({ code: 200, data: record() })
  await edit.ready
  h.approverReads[0].resolve(approverConfig())
  await flushPromises()

  h.reportReads[0].reject(new Error('报告服务不可用'))
  await flushPromises()
  expect(edit.state.packageReportStatus).toBe('error')
  expect(edit.state.packageReportError).toContain('报告服务不可用')

  const retry = edit.retryPackageReport()
  await flushPromises()
  expect(h.reportReads).toHaveLength(2)
  h.reportReads[1].resolve({ code: 200, data: packageReport('retriedFlow') })
  await retry
  expect(edit.state.packageReportStatus).toBe('ready')
  expect(edit.state.packageReport.processDefinitionKey).toBe('retriedFlow')

  // 新上传 zip 的响应报告优先；之前未返回的旧版本报告迟到时不得覆盖。
  const stale = h.module.open('B')
  await flushPromises()
  h.reads[1].resolve({ code: 200, data: record('B') })
  await stale.ready
  h.approverReads[1].resolve(approverConfig())
  await flushPromises()
  const upload = stale.selectZip(zip('fresh.zip'))
  h.uploads[0].resolve({
    code: 200,
    data: {
      processDefinitionPath: 'opaque/fresh.zip',
      processDefinitionKey: 'fresh',
      userTasks: [],
      packageReport: packageReport('freshFlow'),
    },
  })
  await upload
  expect(stale.state.packageReport.processDefinitionKey).toBe('freshFlow')
  h.reportReads[2].resolve({ code: 200, data: packageReport('staleFlow') })
  await flushPromises()
  expect(stale.state.packageReport.processDefinitionKey).toBe('freshFlow')
})

describe('可视化自动保存与保存状态（#607）', () => {
  const visualRecord = (extra = {}) =>
    record('A', {
      processSource: 'VISUAL',
      designDefinition: '{"version":1,"nodes":[]}',
      revision: 2,
      ...extra,
    })

  async function openedVisual(extra = {}, id = 'A') {
    const h = harness()
    const edit = h.module.open(id)
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord({ id, ...extra }) })
    await edit.ready
    return { h, edit }
  }

  afterEach(() => {
    vi.useRealTimers()
  })

  it('停止编辑 30 秒后自动保存，成功后停留在编辑页并更新修订', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    expect(edit.state.saveStatus).toBe('saved')
    expect(templateSaveStatusLabel(edit.state.saveStatus)).toBe('已保存')

    edit.updateBasic({ name: '自动保存名称' })
    expect(edit.state.saveStatus).toBe('unsaved')
    expect(templateSaveStatusLabel(edit.state.saveStatus)).toBe('有未保存修改')

    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS - 1)
    await flushPromises()
    expect(h.saves).toHaveLength(0)

    await vi.advanceTimersByTimeAsync(1)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config).toMatchObject({
      method: 'put',
      url: '/admin/process/processTemplate/update',
      data: { id: 'A', revision: 2, name: '自动保存名称' },
    })
    expect(edit.state.phase).toBe('saving')
    expect(edit.state.saveStatus).toBe('saving')

    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.form.name).toBe('自动保存名称')
    expect(edit.state.form.revision).toBe(3)
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.saveStatus).toBe('saved')
    expect(h.navigation).toEqual([])
    expect(h.notices).toEqual([])
    expect(h.replacements).toEqual([])
  })

  it('新的编辑重置 30 秒计时，保存中不重复提交', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    edit.updateBasic({ name: '第一次修改' })
    await vi.advanceTimersByTimeAsync(20_000)
    edit.updateBasic({ name: '第二次修改' })
    await vi.advanceTimersByTimeAsync(15_000)
    await flushPromises()
    expect(h.saves).toHaveLength(0)
    await vi.advanceTimersByTimeAsync(15_000)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config.data).toMatchObject({ revision: 2, name: '第二次修改' })

    // 保存中再次修改不生效，也不再排新的自动保存。
    edit.updateBasic({ name: '保存中修改' })
    expect(edit.state.canEdit).toBe(false)
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
    expect(edit.state.form.name).toBe('第二次修改')
  })

  it('新建可视化模板首次保存后取得 id 并替换为带 id 的编辑地址，可继续自动保存', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '新建自动保存模板', processTypeId: 3 })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config).toMatchObject({
      method: 'post',
      url: '/admin/process/processTemplate/save',
    })
    expect(h.saves[0].config.data).not.toHaveProperty('id')
    h.saves[0].resolve({ code: 200, data: { id: 'new-9', revision: 0 } })
    await flushPromises()
    expect(edit.state.form.id).toBe('new-9')
    expect(edit.state.form.revision).toBe(0)
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.dirty).toBe(false)
    expect(h.replacements).toEqual(['/system/processSet/templateSet?id=new-9&step=0'])
    expect(h.navigation).toEqual([])

    edit.updateBasic({ description: '继续编辑' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(2)
    expect(h.saves[1].config).toMatchObject({
      method: 'put',
      url: '/admin/process/processTemplate/update',
      data: { id: 'new-9', revision: 0, description: '继续编辑' },
    })
    h.saves[1].resolve({ code: 200, data: { id: 'new-9', revision: 1 } })
    await flushPromises()
    expect(edit.state.form.revision).toBe(1)
  })

  it('手动保存可视化版本成功后停留在编辑页、不发布并更新修订', async () => {
    const { h, edit } = await openedVisual()
    edit.updateBasic({ name: '手动保存名称' })
    const saving = edit.save()
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config).toMatchObject({
      method: 'put',
      data: { id: 'A', revision: 2, name: '手动保存名称' },
    })
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await saving
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.form.revision).toBe(3)
    expect(edit.state.saveStatus).toBe('saved')
    expect(h.navigation).toEqual([])
    expect(h.notices).toEqual(['保存成功，审批模板仍为未发布'])
  })

  it('修订冲突暂停自动与手动保存，保留本页修改并可查看最新版本', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { BusinessRequestFailure } = await import('@/request/request-failure')
    const { h, edit } = await openedVisual()
    edit.updateBasic({ name: '本页保留内容' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    h.saves[0].reject(new BusinessRequestFailure('retryable', TEMPLATE_CONFLICT_MESSAGE, 201))
    await flushPromises()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.saveConflict).toBe(true)
    expect(edit.state.saveStatus).toBe('conflict')
    expect(templateSaveStatusLabel(edit.state.saveStatus)).toBe('保存冲突，已暂停保存')
    expect(edit.state.form.name).toBe('本页保留内容')
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.canEdit).toBe(true)
    expect(edit.state.canSave).toBe(false)

    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    await edit.save()
    expect(h.saves).toHaveLength(1)
    edit.openLatest()
    expect(h.lists).toEqual(['/system/processSet/templateSet?id=A'])
  })

  it('结果不明时暂停编辑与重试，离开需确认且身份替换直接离开', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    edit.updateBasic({ name: '待确认内容' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    h.saves[0].reject(new Error('请求超时'))
    await flushPromises()
    expect(edit.state.phase).toBe('uncertain')
    expect(edit.state.saveStatus).toBe('uncertain')
    expect(templateSaveStatusLabel(edit.state.saveStatus)).toBe('保存结果待确认，已暂停编辑与重试')
    expect(edit.state.canEdit).toBe(false)
    expect(edit.state.canSave).toBe(false)
    expect(edit.state.snapshot).toMatchObject({ id: 'A', name: '待确认内容' })

    edit.updateBasic({ name: '暂停期间不可改' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    await edit.save()
    expect(h.saves).toHaveLength(1)
    expect(edit.state.form.name).toBe('待确认内容')

    h.confirm(false)
    expect(await edit.requestLeave()).toBe(false)
    expect(h.confirmations[0]).toContain('原保存仍可能生效')
    expect(edit.state.form.name).toBe('待确认内容')

    h.identity()
    await edit.environmentChanged()
    expect(edit.state.phase).toBe('closed')
    expect(h.replacements).toEqual([getDefaultPostLoginRoute()])
  })

  it('预约锁定期间禁止编辑与自动保存，服务端锁定拒绝后暂停编辑', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { BusinessRequestFailure } = await import('@/request/request-failure')
    const locked = await openedVisual({
      publishSchedule: { id: 1, status: 'PENDING', scheduledAt: '2027-01-01T12:00:00' },
    })
    expect(locked.edit.state.scheduleLocked).toBe(true)
    expect(locked.edit.state.saveStatus).toBe('locked')
    expect(templateSaveStatusLabel(locked.edit.state.saveStatus)).toBe(
      '已预约发布，已暂停编辑与自动保存',
    )
    locked.edit.updateBasic({ name: '锁定不可改' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    expect(locked.h.saves).toHaveLength(0)

    // 另一窗口刚创建预约：迟到自动保存被服务端拒绝后暂停编辑与自动保存，保留本地内容。
    const { h, edit } = await openedVisual()
    edit.updateBasic({ name: '迟到保存内容' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    h.saves[0].reject(new BusinessRequestFailure('retryable', TEMPLATE_SCHEDULE_LOCK_MESSAGE, 201))
    await flushPromises()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.scheduleLocked).toBe(true)
    expect(edit.state.saveStatus).toBe('locked')
    expect(edit.state.canEdit).toBe(false)
    expect(edit.state.canSave).toBe(false)
    expect(edit.state.error).toBe(TEMPLATE_SCHEDULE_LOCK_MESSAGE)
    expect(edit.state.form.name).toBe('迟到保存内容')
    edit.updateBasic({ name: '锁定后不可改' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    await edit.save()
    expect(h.saves).toHaveLength(1)
  })

  it('表单设计器中的编辑也按停止编辑 30 秒自动保存', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    await edit.next()
    expect(edit.state.step).toBe(1)
    h.design({ rule: [{ type: 'input', field: 'reason' }], option: {} })
    await vi.advanceTimersByTimeAsync(1000)
    await flushPromises()
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.saveStatus).toBe('unsaved')
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS - 1000)
    await flushPromises()
    expect(h.saves).toHaveLength(0)
    await vi.advanceTimersByTimeAsync(1000)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(JSON.parse(h.saves[0].config.data.formProps)).toEqual([
      { type: 'input', field: 'reason' },
    ])
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
    expect(edit.state.dirty).toBe(false)
  })

  it('自动保存后保留当前会话撤销历史，撤销后的设计可再次自动保存', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    edit.addDesignNode()
    edit.renameDesignNode('node_1', '财务审批')
    expect(edit.state.design.nodes).toHaveLength(1)
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(JSON.parse(h.saves[0].config.data.designDefinition).nodes).toHaveLength(1)
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.canUndoDesign).toBe(true)

    edit.undoDesign()
    edit.undoDesign()
    expect(edit.state.design.nodes).toHaveLength(0)
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.saveStatus).toBe('unsaved')
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(2)
    expect(h.saves[1].config.data).toMatchObject({ id: 'A', revision: 3 })
    expect(JSON.parse(h.saves[1].config.data.designDefinition).nodes).toEqual([])
    h.saves[1].resolve({ code: 200, data: { id: 'A', revision: 4 } })
    await flushPromises()
    expect(edit.state.form.revision).toBe(4)
    expect(edit.state.dirty).toBe(false)
  })

  it('点下一步触发设计器采集时不清掉待执行的自动保存计时，进入下一步后仍会自动保存', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    await edit.next()
    expect(edit.state.step).toBe(1)
    h.design({ rule: [{ type: 'input', field: 'reason' }], option: {} })
    edit.updateBasic({ description: '进入下一步后自动保存' })
    await vi.advanceTimersByTimeAsync(10_000)
    await edit.next()
    expect(edit.state.step).toBe(2)
    expect(edit.state.dirty).toBe(true)
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS - 1)
    await flushPromises()
    expect(h.saves).toHaveLength(0)
    await vi.advanceTimersByTimeAsync(1)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config.data).toMatchObject({
      id: 'A',
      revision: 2,
      description: '进入下一步后自动保存',
      formProps: '[{"type":"input","field":"reason"}]',
    })
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
  })

  it('设计器错误恢复后重新采集设计会重排自动保存计时', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const h = harness()
    const edit = h.module.open()
    await edit.ready
    edit.updateBasic({ name: '恢复后自动保存', processTypeId: 3 })
    await edit.next()
    h.design({ rule: [{ type: 'input', field: 'reason', title: '原因' }], option: {} })
    h.designerFailure('设计器暂不可用')
    await edit.next()
    expect(edit.state.phase).toBe('design-error')
    h.designerFailure('')
    await edit.retryDesigner()
    expect(edit.state.phase).toBe('ready')
    expect(edit.state.dirty).toBe(true)
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS - 1)
    await flushPromises()
    expect(h.saves).toHaveLength(0)
    await vi.advanceTimersByTimeAsync(1)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    expect(h.saves[0].config).toMatchObject({
      method: 'post',
      url: '/admin/process/processTemplate/save',
    })
    h.saves[0].resolve({ code: 200, data: { id: 'new-1', revision: 0 } })
    await flushPromises()
  })

  it('上传版本不自动保存，仍按手动保存返回列表', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: record('A', { revision: 2 }) })
    await edit.ready
    edit.updateBasic({ description: '上传版本修改' })
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS * 2)
    await flushPromises()
    expect(h.saves).toHaveLength(0)
  })
})

describe('模拟场景保存、列表、删除与批量重跑（#605）', () => {
  const visualRecord = (extra = {}) =>
    record('A', {
      processSource: 'VISUAL',
      designDefinition: '{"version":1,"nodes":[]}',
      revision: 1,
      formProps: '[]',
      ...extra,
    })

  const checkPayload = (extra = {}) => ({
    versionId: 'A',
    templateId: 'T',
    versionNo: 1,
    revision: 1,
    processSource: 'VISUAL',
    canPublish: false,
    simulationValid: true,
    contentFingerprint: 'b'.repeat(64),
    simulationId: 31,
    blocking: [],
    warnings: [],
    infos: [],
    stats: { nodeCount: 1, longestPath: 1, branchCount: 0 },
    coverage: {
      totalBranches: 0,
      coveredBranches: 0,
      uncoveredBranches: 0,
      totalPaths: 1,
      coveredPaths: 1,
      uncoveredPaths: 0,
      branches: [],
    },
    warningFingerprint: 'w'.repeat(64),
    ...extra,
  })

  const scenarioPayload = (extra = {}) => ({
    id: 11,
    templateId: 'T',
    templateVersionId: 'A',
    name: '3天请假',
    applicantId: 4,
    applicantName: '李四',
    applicantDeptName: '研发部',
    testData: { leaveDays: '3' },
    lastSimulationId: 21,
    lastTemplateVersionId: 'A',
    lastContentFingerprint: 'a'.repeat(64),
    lastSuccess: true,
    ...extra,
  })

  async function openedVisual(extra = {}) {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord(extra) })
    await edit.ready
    return { h, edit }
  }

  function requestByUrl(h, predicate) {
    return [...h.saves].reverse().find((item) => predicate(item.config))
  }

  it('保存当前手填输入与申请人为场景，并重读发布检查', async () => {
    const { h, edit } = await openedVisual({
      formProps: JSON.stringify([{ type: 'inputNumber', field: 'leaveDays', title: '请假天数' }]),
    })
    expect(edit.state.canSaveSimulationScenario).toBe(false)
    edit.selectSimulationApplicant(4)
    edit.updateSimulationTestData('leaveDays', '3')
    edit.updateSimulationScenarioName(' 3天请假 ')
    expect(edit.state.canSaveSimulationScenario).toBe(true)

    const saving = edit.saveSimulationScenario()
    await flushPromises()
    const saveRequest = requestByUrl(
      h,
      (config) => config.method === 'post' && config.url.endsWith('/scenarios'),
    )
    expect(saveRequest.config.url).toBe('/admin/process/processTemplate/simulate/A/scenarios')
    expect(saveRequest.config.data).toEqual({
      name: '3天请假',
      applicantId: 4,
      testData: { leaveDays: '3' },
    })
    saveRequest.resolve({ code: 200, data: scenarioPayload() })
    await saving
    await flushPromises()
    expect(edit.state.simulationScenarios).toHaveLength(1)
    expect(edit.state.simulationScenarios[0].name).toBe('3天请假')
    expect(edit.state.simulationScenariosStatus).toBe('ready')
    expect(edit.state.simulationScenarioName).toBe('')
    const checkRequest = requestByUrl(h, (config) => config.url.includes('/publishCheck/A'))
    expect(checkRequest).toBeTruthy()
    checkRequest.resolve({ code: 200, data: checkPayload() })
    await flushPromises()
    expect(edit.state.publishCheckStatus).toBe('ready')
  })

  it('读取场景列表并删除场景，失败时展示错误且不改列表', async () => {
    const { h, edit } = await openedVisual()
    const loading = edit.loadSimulationScenarios()
    await flushPromises()
    const listRequest = requestByUrl(h, (config) => config.url.endsWith('/simulate/A/scenarios'))
    expect(listRequest.config.method).toBe('get')
    listRequest.resolve({
      code: 200,
      data: [
        scenarioPayload(),
        scenarioPayload({
          id: 12,
          name: '4天请假',
          testData: { leaveDays: '4' },
          lastSuccess: false,
          lastError: '第 2 步审批人无法解析',
        }),
      ],
    })
    await loading
    await flushPromises()
    expect(edit.state.simulationScenarios).toHaveLength(2)
    expect(edit.state.simulationScenarios[1].lastSuccess).toBe(false)
    expect(edit.state.simulationScenarios[1].lastError).toBe('第 2 步审批人无法解析')

    const deleting = edit.deleteSimulationScenario(12)
    await flushPromises()
    const deleteRequest = requestByUrl(h, (config) => config.method === 'delete')
    expect(deleteRequest.config.url).toBe('/admin/process/processTemplate/simulate/scenarios/12')
    deleteRequest.resolve({ code: 200, data: null })
    await deleting
    await flushPromises()
    expect(edit.state.simulationScenarios.map((item) => item.id)).toEqual([11])
    expect(edit.state.simulationScenarioDeletingId).toBe('')

    const failed = edit.deleteSimulationScenario(11)
    await flushPromises()
    const rejectRequest = requestByUrl(h, (config) => config.method === 'delete')
    rejectRequest.reject(new Error('网络中断'))
    await failed
    await flushPromises()
    expect(edit.state.simulationScenarioError).toBe('网络中断')
    expect(edit.state.simulationScenarios).toHaveLength(1)
  })

  it('批量重跑后展示路径变化，并刷新场景列表与发布检查', async () => {
    const { h, edit } = await openedVisual()
    const loading = edit.loadSimulationScenarios()
    await flushPromises()
    requestByUrl(h, (config) => config.url.endsWith('/simulate/A/scenarios')).resolve({
      code: 200,
      data: [
        scenarioPayload(),
        scenarioPayload({ id: 12, name: '4天请假', testData: { leaveDays: '4' } }),
      ],
    })
    await loading
    await flushPromises()
    expect(edit.state.canRerunSimulationScenarios).toBe(true)

    const rerunning = edit.rerunSimulationScenarios()
    await flushPromises()
    const rerunRequest = requestByUrl(h, (config) => config.url.endsWith('/scenarios/rerun'))
    expect(rerunRequest.config.method).toBe('post')
    rerunRequest.resolve({
      code: 200,
      data: {
        templateVersionId: 'A',
        contentFingerprint: 'b'.repeat(64),
        total: 2,
        changed: 1,
        failed: 0,
        items: [
          {
            scenarioId: 11,
            name: '3天请假',
            applicantId: 4,
            applicantName: '李四',
            success: true,
            runId: 31,
            contentFingerprint: 'b'.repeat(64),
            previousContentFingerprint: 'a'.repeat(64),
            contentFingerprintChanged: true,
            previousSuccess: true,
            changed: false,
            diff: { hasBaseline: true, changed: false, summary: '路径无变化', changes: [] },
            result: {
              success: true,
              contentFingerprint: 'b'.repeat(64),
              steps: [
                {
                  nodeId: 'cond_1',
                  nodeType: 'CONDITION',
                  nodeName: '请假天数分流',
                  selectedBranchId: 'cond_1_default',
                  selectedBranchName: '默认分支',
                  defaultBranchSelected: true,
                },
              ],
              fields: [],
              warnings: [],
            },
          },
          {
            scenarioId: 12,
            name: '4天请假',
            applicantId: 4,
            applicantName: '李四',
            success: true,
            runId: 32,
            contentFingerprint: 'b'.repeat(64),
            previousContentFingerprint: 'a'.repeat(64),
            contentFingerprintChanged: true,
            previousSuccess: true,
            changed: true,
            diff: {
              hasBaseline: true,
              changed: true,
              summary: '路径发生变化（2 处）',
              changes: [
                {
                  type: 'BRANCH_CHANGED',
                  nodeId: 'cond_1',
                  nodeName: '请假天数分流',
                  before: '超过 3 天加审',
                  after: '默认分支',
                  message: '节点[请假天数分流]命中分支由[超过 3 天加审]变为[默认分支]',
                },
                {
                  type: 'REMOVED_NODE',
                  nodeId: 'node_2',
                  nodeName: '长假加审',
                  message: '移除节点[长假加审]',
                },
              ],
            },
            result: {
              success: true,
              contentFingerprint: 'b'.repeat(64),
              steps: [
                {
                  nodeId: 'node_1',
                  nodeType: 'APPROVAL',
                  nodeName: '部门审批',
                  approvers: [{ visible: true, id: 3, username: 'zhangsan', name: '张三' }],
                },
                {
                  nodeId: 'cond_1',
                  nodeType: 'CONDITION',
                  nodeName: '请假天数分流',
                  selectedBranchId: 'cond_1_default',
                  selectedBranchName: '默认分支',
                  defaultBranchSelected: true,
                },
              ],
              fields: [],
              warnings: [],
            },
          },
        ],
      },
    })
    await rerunning
    await flushPromises()
    expect(edit.state.simulationScenarioRerunResult.total).toBe(2)
    expect(edit.state.simulationScenarioRerunResult.changed).toBe(1)
    expect(edit.state.simulationScenarioRerunResult.items[0].changed).toBe(false)
    expect(edit.state.simulationScenarioRerunResult.items[0].diff.summary).toBe('路径无变化')
    expect(edit.state.simulationScenarioRerunResult.items[1].changed).toBe(true)
    expect(
      edit.state.simulationScenarioRerunResult.items[1].diff.changes.map((item) => item.type),
    ).toEqual(['BRANCH_CHANGED', 'REMOVED_NODE'])
    expect(edit.state.simulationScenarioRerunResult.items[1].result.steps).toHaveLength(2)

    const refreshedList = requestByUrl(
      h,
      (config) => config.method === 'get' && config.url.endsWith('/simulate/A/scenarios'),
    )
    refreshedList.resolve({ code: 200, data: [scenarioPayload({ lastSimulationId: 31 })] })
    const refreshedCheck = requestByUrl(h, (config) => config.url.includes('/publishCheck/A'))
    refreshedCheck.resolve({ code: 200, data: checkPayload() })
    await flushPromises()
    expect(edit.state.simulationScenarios).toHaveLength(1)
    expect(edit.state.simulationScenarios[0].lastSimulationId).toBe(31)
    expect(edit.state.publishCheckStatus).toBe('ready')
    expect(edit.state.simulationScenarioRerunRunning).toBe(false)
  })
})

describe('跨分支移动、同层批量操作与撤销重做（#608）', () => {
  const visualRecord = (extra = {}) =>
    record('A', {
      processSource: 'VISUAL',
      revision: 2,
      formProps: '[]',
      formOptions: '{}',
      designDefinition: JSON.stringify({
        version: 1,
        nodes: [
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: 'A',
            approver: { sourceType: 'ROLE', targetId: 7 },
            selfApproval: { mode: 'DENY' },
            position: { x: 0, y: 0 },
          },
          {
            id: 'node_2',
            type: 'APPROVAL',
            name: 'B',
            approver: { sourceType: 'USER', targetId: 3 },
            selfApproval: { mode: 'DENY' },
            position: { x: 0, y: 0 },
          },
          {
            id: 'node_3',
            type: 'APPROVAL',
            name: 'C',
            approver: { sourceType: 'DEPT_LEADER' },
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
                    id: 'node_4',
                    type: 'APPROVAL',
                    name: 'D',
                    approver: { sourceType: 'POST', targetId: 8 },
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
      }),
      ...extra,
    })

  const checkPayload = (extra = {}) => ({
    versionId: 'A',
    templateId: 'T',
    versionNo: 1,
    revision: 2,
    processSource: 'VISUAL',
    canPublish: false,
    simulationValid: true,
    contentFingerprint: 'b'.repeat(64),
    simulationId: 31,
    blocking: [],
    warnings: [],
    infos: [],
    stats: { nodeCount: 4, longestPath: 2, branchCount: 1 },
    coverage: {
      totalBranches: 1,
      coveredBranches: 0,
      uncoveredBranches: 1,
      totalPaths: 2,
      coveredPaths: 0,
      uncoveredPaths: 2,
      branches: [],
    },
    diff: null,
    ...extra,
  })

  async function openedVisual(extra = {}) {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord(extra) })
    await edit.ready
    return { h, edit }
  }

  afterEach(() => {
    vi.useRealTimers()
  })

  it('同层连续选择、跨分支移动预览与移动保留配置并可撤销重做', async () => {
    const { h, edit } = await openedVisual()
    edit.selectDesignNode('node_1')
    expect(edit.state.selectedNodeIds).toEqual(['node_1'])
    expect(edit.toggleDesignNodeSelection('node_2')).toBe(true)
    expect(edit.state.selectedNodeIds).toEqual(['node_1', 'node_2'])

    // 跨层多选与不连续选择都被拒绝并提示。
    expect(edit.toggleDesignNodeSelection('node_4')).toBe(false)
    expect(h.notices.at(-1)).toBe('只能选择同一层的节点')
    expect(edit.state.selectedNodeIds).toEqual(['node_1', 'node_2'])
    edit.clearDesignSelection()
    expect(edit.state.selectedNodeIds).toEqual([])
    edit.selectDesignNode('node_1')
    expect(edit.toggleDesignNodeSelection('node_3')).toBe(false)
    expect(h.notices.at(-1)).toBe('只能选择同一层连续节点')
    expect(edit.state.selectedNodeIds).toEqual(['node_1'])

    edit.toggleDesignNodeSelection('node_2')
    expect(edit.state.designMoveTargets.map((target) => target.id)).toEqual([
      'root',
      'branch:cond_1:branch_1',
      'default:cond_1:cond_1_default',
    ])
    edit.setDesignMoveTarget('branch:cond_1:branch_1')
    expect(edit.state.designMovePreview).toMatchObject({
      valid: true,
      targetId: 'branch:cond_1:branch_1',
      position: 2,
      afterCount: 3,
      text: '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 2 位），移动后该层共 3 个节点',
    })

    const moved = edit.moveDesignSelection()
    expect(moved.ok).toBe(true)
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_3', 'cond_1'])
    expect(edit.state.design.nodes[1].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_4',
      'node_1',
      'node_2',
    ])
    expect(edit.state.design.nodes[1].branches[0].nodes[1]).toMatchObject({
      id: 'node_1',
      approver: { sourceType: 'ROLE', targetId: 7 },
    })
    expect(edit.state.design.nodes[1].branches[0].nodes[2]).toMatchObject({
      id: 'node_2',
      approver: { sourceType: 'USER', targetId: 3 },
    })
    expect(edit.state.selectedNodeIds).toEqual(['node_1', 'node_2'])
    expect(edit.state.selectedNodeId).toBe('node_2')
    expect(edit.state.designMoveTargetId).toBe('')
    expect(edit.state.canUndoDesign).toBe(true)

    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])
    expect(edit.state.design.nodes[3].branches[0].nodes.map((node) => node.id)).toEqual(['node_4'])
    edit.redoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_3', 'cond_1'])
  })

  it('非法移动提示原因且不修改设计数据与脏状态', async () => {
    const { h, edit } = await openedVisual()
    edit.selectDesignNode('cond_1')
    edit.setDesignMoveTarget('branch:cond_1:branch_1')
    expect(edit.state.designMovePreview).toMatchObject({
      valid: false,
      reason: '不能将节点移动到自身或子节点内，会形成循环',
    })
    const before = JSON.stringify(edit.state.design)
    const dirtyBefore = edit.state.dirty
    const outcome = edit.moveDesignSelection()
    expect(outcome.ok).toBe(false)
    expect(h.notices.at(-1)).toBe('不能将节点移动到自身或子节点内，会形成循环')
    expect(JSON.stringify(edit.state.design)).toBe(before)
    expect(edit.state.dirty).toBe(dirtyBefore)
    expect(edit.state.selectedNodeIds).toEqual(['cond_1'])
    expect(edit.state.canUndoDesign).toBe(false)
  })

  it('同层连续节点批量复制与删除（含影响确认），可撤销恢复', async () => {
    const { h, edit } = await openedVisual()
    edit.selectDesignNode('node_1')
    edit.toggleDesignNodeSelection('node_2')
    const copied = edit.copyDesignSelection()
    expect(copied?.map((node) => node.id)).toEqual(['node_5', 'node_6'])
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_5',
      'node_6',
      'node_3',
      'cond_1',
    ])
    expect(edit.state.selectedNodeIds).toEqual(['node_5', 'node_6'])
    expect(edit.state.selectedNodeId).toBe('node_5')
    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])

    edit.clearDesignSelection()
    edit.selectDesignNode('node_1')
    edit.toggleDesignNodeSelection('node_2')
    h.confirm(false)
    expect(await edit.removeDesignSelection()).toBe(false)
    expect(h.confirmations.at(-1)).toBe(
      '删除选中的 2 个节点将同时移除 2 个节点（含 0 个下级节点），确认删除？',
    )
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])
    h.confirm(true)
    expect(await edit.removeDesignSelection()).toBe(true)
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_3', 'cond_1'])
    expect(edit.state.selectedNodeIds).toEqual([])
    expect(edit.state.selectedNodeId).toBe('')
    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])
  })

  it('结构变更（移动、复制、撤销）使旧模拟结果失效', async () => {
    const { h, edit } = await openedVisual()
    edit.selectSimulationApplicant('4')
    const running = edit.runSimulation()
    await flushPromises()
    const simulateRequest = h.saves.at(-1)
    simulateRequest.resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'f'.repeat(64),
        steps: [],
        warnings: [],
        fields: [],
      },
    })
    await running
    await flushPromises()
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()
    expect(edit.state.simulationResult?.success).toBe(true)

    edit.selectDesignNode('node_1')
    edit.toggleDesignNodeSelection('node_2')
    edit.setDesignMoveTarget('branch:cond_1:branch_1')
    edit.moveDesignSelection()
    expect(edit.state.simulationResult).toBeNull()
    expect(edit.state.simulationError).toBe('')
    expect(edit.state.simulationScenarioRerunResult).toBeNull()

    // 重新模拟后，复制与撤销同样使旧模拟结果失效。
    const rerun = edit.runSimulation()
    await flushPromises()
    h.saves.at(-1).resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'e'.repeat(64),
        steps: [],
        warnings: [],
        fields: [],
      },
    })
    await rerun
    await flushPromises()
    h.saves.at(-1).resolve({ code: 200, data: checkPayload() })
    await flushPromises()
    expect(edit.state.simulationResult?.success).toBe(true)
    edit.undoDesign()
    expect(edit.state.simulationResult).toBeNull()
  })

  it('自动保存后仍可撤销结构移动并再次自动保存还原设计', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const { h, edit } = await openedVisual()
    edit.selectDesignNode('node_1')
    edit.toggleDesignNodeSelection('node_2')
    edit.setDesignMoveTarget('branch:cond_1:branch_1')
    edit.moveDesignSelection()
    expect(edit.state.canUndoDesign).toBe(true)

    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(1)
    const first = JSON.parse(h.saves[0].config.data.designDefinition)
    expect(first.nodes.map((node) => node.id)).toEqual(['node_3', 'cond_1'])
    expect(first.nodes[1].branches[0].nodes.map((node) => node.id)).toEqual([
      'node_4',
      'node_1',
      'node_2',
    ])
    h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
    await flushPromises()
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.canUndoDesign).toBe(true)

    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_2',
      'node_3',
      'cond_1',
    ])
    expect(edit.state.dirty).toBe(true)
    await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS)
    await flushPromises()
    expect(h.saves).toHaveLength(2)
    const second = JSON.parse(h.saves[1].config.data.designDefinition)
    expect(second.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'node_3', 'cond_1'])
    expect(h.saves[1].config.data).toMatchObject({ id: 'A', revision: 3 })
    h.saves[1].resolve({ code: 200, data: { id: 'A', revision: 4 } })
    await flushPromises()
    expect(edit.state.form.revision).toBe(4)
    expect(edit.state.dirty).toBe(false)
  })

  it('撤销历史最多保留 50 步，关闭编辑页后清空', async () => {
    const { edit } = await openedVisual()
    for (let index = 0; index < 60; index++) edit.addDesignNode()
    expect(edit.state.design.nodes).toHaveLength(64)
    let undos = 0
    while (edit.state.canUndoDesign && undos < 100) {
      edit.undoDesign()
      undos++
    }
    expect(undos).toBe(50)
    expect(edit.state.design.nodes).toHaveLength(14)
    expect(edit.state.canUndoDesign).toBe(false)
    let redos = 0
    while (edit.state.canRedoDesign && redos < 100) {
      edit.redoDesign()
      redos++
    }
    expect(redos).toBe(50)
    expect(edit.state.design.nodes).toHaveLength(64)

    edit.selectDesignNode('node_1')
    edit.setDesignMoveTarget('branch:cond_1:branch_1')
    edit.dispose()
    expect(edit.state.canUndoDesign).toBe(false)
    expect(edit.state.canRedoDesign).toBe(false)
    expect(edit.state.selectedNodeIds).toEqual([])
    expect(edit.state.designMoveTargetId).toBe('')
    expect(edit.state.design.nodes).toEqual([])
  })
})

describe('流程片段保存与插入（#609）', () => {
  const visualRecord = (extra = {}) =>
    record('A', {
      processSource: 'VISUAL',
      revision: 2,
      formProps: '[]',
      formOptions: '{}',
      designDefinition: JSON.stringify({
        version: 1,
        nodes: [
          {
            id: 'node_1',
            type: 'APPROVAL',
            name: '部门初审',
            approver: { sourceType: 'USER', targetId: 3 },
            selfApproval: { mode: 'DENY' },
            position: { x: 0, y: 0 },
          },
          {
            id: 'node_2',
            type: 'APPROVAL',
            name: '财务复核',
            approver: { sourceType: 'ROLE', targetId: 7 },
            selfApproval: { mode: 'DENY' },
            position: { x: 0, y: 40 },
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
                nodes: [],
              },
            ],
            defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
            position: { x: 0, y: 80 },
          },
        ],
      }),
      ...extra,
    })

  async function openedVisual(extra = {}) {
    const h = harness()
    const edit = h.module.open('A')
    await flushPromises()
    h.reads[0].resolve({ code: 200, data: visualRecord(extra) })
    await edit.ready
    return { h, edit }
  }

  it('把同层连续节点保存为片段并刷新列表，校验失败提示原因', async () => {
    const { h, edit } = await openedVisual()
    expect(h.fragmentReads).toHaveLength(1)
    h.fragmentReads[0].resolve({
      code: 200,
      data: { current: 1, size: 50, total: 0, records: [] },
    })
    await flushPromises()
    expect(edit.state.designFragmentsStatus).toBe('ready')
    expect(edit.state.designFragments).toEqual([])

    expect(edit.state.designFragmentCandidate).toEqual({
      ok: false,
      reason: '请先选择要保存的连续审批节点或条件分支',
    })
    edit.selectDesignNode('node_1')
    edit.toggleDesignNodeSelection('node_2')
    expect(edit.state.designFragmentCandidate).toMatchObject({
      ok: true,
      summary: '2 个审批节点',
      suggestedName: '部门初审片段',
    })
    expect(edit.state.canSaveDesignFragment).toBe(true)
    expect(edit.state.designFragmentAnchor).toEqual({
      afterNodeId: 'node_2',
      label: '插入到节点[财务复核]之后',
    })

    edit.updateDesignFragmentName('财务复核片段')
    const saving = edit.saveDesignFragment()
    await flushPromises()
    expect(h.fragmentWrites).toHaveLength(1)
    expect(h.fragmentWrites[0].config).toMatchObject({
      method: 'post',
      url: '/admin/process/processTemplate/fragments',
      data: { name: '财务复核片段' },
    })
    const sent = JSON.parse(h.fragmentWrites[0].config.data.definition)
    expect(sent.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2'])
    h.fragmentWrites[0].resolve({
      code: 200,
      data: {
        id: 9,
        name: '财务复核片段',
        summary: '2 个审批节点',
        definition: h.fragmentWrites[0].config.data.definition,
      },
    })
    const saved = await saving
    expect(saved?.id).toBe(9)
    expect(edit.state.designFragments).toHaveLength(1)
    expect(edit.state.designFragments[0]).toMatchObject({
      id: 9,
      name: '财务复核片段',
      summary: '2 个审批节点',
    })
    expect(edit.state.designFragmentName).toBe('')
    expect(h.notices.at(-1)).toBe('流程片段已保存')
    // 保存片段不改动当前模板设计，也不进入设计撤销栈或标脏。
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'cond_1'])
    expect(edit.state.dirty).toBe(false)
    expect(edit.state.canUndoDesign).toBe(false)

    // 跨层选择被拒绝并提示；未选择节点时保存被拒绝且不发送请求。
    edit.clearDesignSelection()
    edit.selectDesignNode('node_1')
    expect(edit.toggleDesignNodeSelection('cond_1')).toBe(false)
    expect(h.notices.at(-1)).toBe('只能选择同一层连续节点')
    edit.clearDesignSelection()
    const refused = edit.saveDesignFragment()
    expect(await refused).toBeNull()
    expect(h.notices.at(-1)).toBe('请先选择要保存的连续审批节点或条件分支')
    expect(h.fragmentWrites).toHaveLength(1)

    // 服务端拒绝时展示消息并保留输入。
    edit.clearDesignSelection()
    edit.selectDesignNode('cond_1')
    edit.updateDesignFragmentName('条件片段')
    const failing = edit.saveDesignFragment()
    await flushPromises()
    h.fragmentWrites[1].resolve({ code: 201, message: '条件分支节点[金额分流]缺少默认分支' })
    expect(await failing).toBeNull()
    expect(edit.state.designFragmentError).toBe('条件分支节点[金额分流]缺少默认分支')
    expect(h.notices.at(-1)).toBe('条件分支节点[金额分流]缺少默认分支')
    expect(edit.state.designFragmentName).toBe('条件片段')
  })

  it('插入片段按服务端返回的独立副本应用设计、使旧模拟失效并可撤销', async () => {
    const { h, edit } = await openedVisual({ revision: 2 })
    h.fragmentReads[0].resolve({
      code: 200,
      data: {
        current: 1,
        size: 50,
        total: 1,
        records: [{ id: 9, name: '财务复核片段', summary: '1 个审批节点' }],
      },
    })
    await flushPromises()
    expect(edit.state.designFragments).toHaveLength(1)
    expect(edit.state.canInsertDesignFragment).toBe(true)

    edit.selectSimulationApplicant('4')
    const running = edit.runSimulation()
    await flushPromises()
    h.saves.at(-1).resolve({
      code: 200,
      data: {
        success: true,
        contentFingerprint: 'f'.repeat(64),
        steps: [],
        warnings: [],
        fields: [],
      },
    })
    await running
    await flushPromises()
    h.saves.at(-1).resolve({
      code: 200,
      data: {
        versionId: 'A',
        templateId: 'T',
        versionNo: 1,
        revision: 2,
        processSource: 'VISUAL',
        canPublish: false,
        simulationValid: true,
        contentFingerprint: 'f'.repeat(64),
        blocking: [],
        warnings: [],
        infos: [],
        stats: { nodeCount: 3, longestPath: 2, branchCount: 1 },
        coverage: null,
        diff: null,
      },
    })
    await flushPromises()
    expect(edit.state.simulationResult?.success).toBe(true)

    edit.selectDesignNode('node_1')
    const insertedDesign = JSON.stringify({
      version: 1,
      nodes: [
        ...JSON.parse(visualRecord().designDefinition).nodes.slice(0, 1),
        {
          id: 'node_3',
          type: 'APPROVAL',
          name: '财务复核',
          approver: { sourceType: 'ROLE', targetId: 7 },
          selfApproval: { mode: 'DENY' },
          position: { x: 0, y: 0 },
        },
        ...JSON.parse(visualRecord().designDefinition).nodes.slice(1),
      ],
    })
    const inserting = edit.insertDesignFragment(9)
    await flushPromises()
    expect(h.fragmentWrites).toHaveLength(1)
    expect(h.fragmentWrites[0].config).toMatchObject({
      method: 'post',
      url: '/admin/process/processTemplate/fragments/9/insert',
    })
    expect(h.fragmentWrites[0].config.data).toMatchObject({
      afterNodeId: 'node_1',
      versionId: 'A',
    })
    expect(JSON.parse(h.fragmentWrites[0].config.data.designDefinition).nodes).toHaveLength(3)
    h.fragmentWrites[0].resolve({
      code: 200,
      data: {
        fragmentId: 9,
        fragmentName: '财务复核片段',
        designDefinition: insertedDesign,
        insertedNodeIds: ['node_3'],
      },
    })
    const result = await inserting
    expect(result?.insertedNodeIds).toEqual(['node_3'])
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual([
      'node_1',
      'node_3',
      'node_2',
      'cond_1',
    ])
    expect(edit.state.selectedNodeIds).toEqual(['node_3'])
    expect(edit.state.selectedNodeId).toBe('node_3')
    expect(edit.state.dirty).toBe(true)
    expect(edit.state.canUndoDesign).toBe(true)
    expect(edit.state.simulationResult).toBeNull()
    expect(edit.state.simulationScenarioRerunResult).toBeNull()
    expect(h.notices.at(-1)).toBe('已插入流程片段[财务复核片段]')

    edit.undoDesign()
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'cond_1'])

    // 未选择节点时插入为追加到末尾（不传 afterNodeId）。
    edit.clearDesignSelection()
    const appending = edit.insertDesignFragment(9)
    await flushPromises()
    expect(h.fragmentWrites[1].config.data).not.toHaveProperty('afterNodeId')
    h.fragmentWrites[1].resolve({
      code: 201,
      message: '条件分支最多嵌套三层',
    })
    expect(await appending).toBeNull()
    expect(edit.state.designFragmentError).toBe('条件分支最多嵌套三层')
    expect(h.notices.at(-1)).toBe('条件分支最多嵌套三层')
  })

  it('删除片段调用接口并刷新列表；列表读取失败保留错误状态', async () => {
    const { h, edit } = await openedVisual()
    h.fragmentReads[0].resolve({
      code: 200,
      data: {
        current: 1,
        size: 50,
        total: 2,
        records: [
          { id: 9, name: '甲片段', summary: '1 个审批节点' },
          { id: 10, name: '乙片段', summary: '1 个审批节点' },
        ],
      },
    })
    await flushPromises()
    expect(edit.state.designFragments.map((item) => item.id)).toEqual([9, 10])

    const deleting = edit.deleteDesignFragment(9)
    await flushPromises()
    expect(h.fragmentWrites[0].config).toMatchObject({
      method: 'delete',
      url: '/admin/process/processTemplate/fragments/9',
    })
    h.fragmentWrites[0].resolve({ code: 200 })
    expect(await deleting).toBe(true)
    expect(edit.state.designFragments.map((item) => item.id)).toEqual([10])

    const loading = edit.loadDesignFragments()
    await flushPromises()
    expect(edit.state.designFragmentsStatus).toBe('loading')
    h.fragmentReads[1].resolve({ code: 201, message: '流程片段读取失败，请重试' })
    await loading
    expect(edit.state.designFragmentsStatus).toBe('error')
    expect(edit.state.designFragmentsError).toBe('流程片段读取失败，请重试')
    expect(edit.state.designFragments).toEqual([])
  })

  it('分页片段列表：首屏摘要分页，加载更多按页追加并去重', async () => {
    const { h, edit } = await openedVisual()
    h.fragmentReads[0].resolve({
      code: 200,
      data: {
        current: 1,
        size: 50,
        total: 2,
        records: [
          { id: 9, name: '甲片段', summary: '1 个审批节点' },
          { id: 10, name: '乙片段', summary: '1 个审批节点' },
        ],
      },
    })
    await flushPromises()
    expect(h.fragmentReads[0].config.params).toEqual({ page: 1, limit: 50 })
    expect(edit.state.designFragmentsTotal).toBe(2)
    expect(edit.state.canLoadMoreDesignFragments).toBe(false)

    // 模拟服务端还有下一页：删除后总数仍大于已载入时允许加载更多。
    const loading = edit.loadDesignFragments()
    await flushPromises()
    h.fragmentReads[1].resolve({
      code: 200,
      data: {
        current: 1,
        size: 50,
        total: 2,
        records: [{ id: 9, name: '甲片段', summary: '1 个审批节点' }],
      },
    })
    await loading
    expect(edit.state.designFragments).toHaveLength(1)
    expect(edit.state.designFragmentsTotal).toBe(2)
    expect(edit.state.canLoadMoreDesignFragments).toBe(true)

    const more = edit.loadMoreDesignFragments()
    await flushPromises()
    expect(h.fragmentReads[2].config.params).toEqual({ page: 2, limit: 50 })
    expect(edit.state.designFragmentsLoadingMore).toBe(true)
    h.fragmentReads[2].resolve({
      code: 200,
      data: {
        current: 2,
        size: 50,
        total: 2,
        records: [
          { id: 9, name: '甲片段', summary: '1 个审批节点' },
          { id: 10, name: '乙片段', summary: '1 个审批节点' },
        ],
      },
    })
    await more
    expect(edit.state.designFragments.map((item) => item.id)).toEqual([9, 10])
    expect(edit.state.designFragmentsTotal).toBe(2)
    expect(edit.state.canLoadMoreDesignFragments).toBe(false)
  })

  it('片段插入在途与模板保存互斥：手动保存与自动保存都不与插入重叠', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      const { h, edit } = await openedVisual({ revision: 2 })
      h.fragmentReads[0].resolve({
        code: 200,
        data: {
          current: 1,
          size: 50,
          total: 1,
          records: [{ id: 9, name: '财务复核片段', summary: '1 个审批节点' }],
        },
      })
      await flushPromises()
      edit.addDesignNode()
      expect(edit.state.dirty).toBe(true)
      expect(edit.state.canSave).toBe(true)

      const inserting = edit.insertDesignFragment(9)
      await flushPromises()
      expect(edit.state.designFragmentInsertingId).toBe(9)
      expect(edit.state.canSave).toBe(false)
      await edit.save()
      expect(h.saves).toHaveLength(0)
      await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS + 100)
      await flushPromises()
      expect(h.saves).toHaveLength(0)

      const insertedDesign = JSON.stringify({
        version: 1,
        nodes: [
          ...JSON.parse(visualRecord().designDefinition).nodes,
          {
            id: 'node_4',
            type: 'APPROVAL',
            name: '插入审批',
            approver: { sourceType: 'ROLE', targetId: 7 },
            selfApproval: { mode: 'DENY' },
            position: { x: 0, y: 80 },
          },
        ],
      })
      h.fragmentWrites[0].resolve({
        code: 200,
        data: {
          fragmentId: 9,
          fragmentName: '财务复核片段',
          designDefinition: insertedDesign,
          insertedNodeIds: ['node_4'],
        },
      })
      await inserting
      expect(edit.state.designFragmentInsertingId).toBe('')
      expect(edit.state.design.nodes.map((node) => node.id)).toContain('node_4')
      expect(edit.state.dirty).toBe(true)
      expect(edit.state.canSave).toBe(true)

      await vi.advanceTimersByTimeAsync(TEMPLATE_AUTO_SAVE_DELAY_MS + 100)
      await flushPromises()
      expect(h.saves).toHaveLength(1)
      h.saves[0].resolve({ code: 200, data: { id: 'A', revision: 3 } })
      await flushPromises()
    } finally {
      vi.useRealTimers()
    }
  })

  it('插入响应返回时模板已不可编辑会明确提示错误而不是静默丢弃结果', async () => {
    const { h, edit } = await openedVisual()
    h.fragmentReads[0].resolve({
      code: 200,
      data: {
        current: 1,
        size: 50,
        total: 1,
        records: [{ id: 9, name: '财务复核片段', summary: '1 个审批节点' }],
      },
    })
    await flushPromises()
    let editable = true
    h.options.canEdit = () => editable
    const inserting = edit.insertDesignFragment(9)
    await flushPromises()
    expect(edit.state.designFragmentInsertingId).toBe(9)

    editable = false
    const insertedDesign = JSON.stringify({
      version: 1,
      nodes: [
        ...JSON.parse(visualRecord().designDefinition).nodes,
        {
          id: 'node_4',
          type: 'APPROVAL',
          name: '插入审批',
          approver: { sourceType: 'ROLE', targetId: 7 },
          selfApproval: { mode: 'DENY' },
          position: { x: 0, y: 80 },
        },
      ],
    })
    h.fragmentWrites[0].resolve({
      code: 200,
      data: {
        fragmentId: 9,
        fragmentName: '财务复核片段',
        designDefinition: insertedDesign,
        insertedNodeIds: ['node_4'],
      },
    })
    expect(await inserting).toBeNull()
    expect(edit.state.designFragmentError).toContain('当前无法插入流程片段')
    expect(h.notices.at(-1)).toContain('当前无法插入流程片段')
    expect(edit.state.design.nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'cond_1'])
  })
})
