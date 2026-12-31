import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'

const { holder, messageMock, confirmMock } = vi.hoisted(() => ({
  holder: {},
  messageMock: Object.assign(vi.fn(), { error: vi.fn(), success: vi.fn(), close: vi.fn() }),
  confirmMock: vi.fn(),
}))

vi.mock('element-plus', () => ({
  ElMessage: messageMock,
  ElMessageBox: { confirm: confirmMock, close: vi.fn() },
}))

vi.mock('@/config/template-editor', async (importOriginal) => {
  const actual = await importOriginal()
  return {
    ...actual,
    createTemplateEditor: (options) => {
      holder.options = options
      return holder.editor
    },
  }
})

import { PATHS } from '@/router/paths'
import TemplateSet from '@/views/config/processTemplate/templateSet.vue'
import { createTestRouter, elementStubs, mountOptions, setupSession } from '../support/harness'

const buttonStub = {
  name: 'ElButton',
  props: ['disabled', 'loading', 'type', 'link'],
  template: '<button :disabled="disabled"><slot /></button>',
}

const formStub = {
  name: 'ElForm',
  props: ['model', 'rules', 'disabled', 'labelWidth'],
  template: '<form><slot /></form>',
}
const formItemStub = {
  name: 'ElFormItem',
  props: ['label', 'prop', 'for'],
  template: '<div><slot /></div>',
}
const selectStub = {
  name: 'ElSelect',
  props: ['modelValue', 'disabled', 'placeholder', 'multiple'],
  emits: ['update:modelValue'],
  template: '<select :disabled="disabled" :multiple="multiple"><slot /></select>',
}

function state(overrides = {}) {
  return reactive({
    phase: 'ready',
    step: 0,
    form: {
      id: '8',
      processTypeId: 2,
      name: '请假模板',
      iconUrl: '',
      description: '',
      formProps: '[]',
      formOptions: '{}',
      processSource: 'UPLOAD',
      designDefinition: '',
      versionNo: 1,
    },
    types: [{ id: 2, name: '请假' }],
    error: '',
    uploadError: '',
    zipStatus: 'empty',
    zip: null,
    approvers: [],
    approverStatus: 'ready',
    approverError: '',
    approverSaving: false,
    approverSaveError: '',
    approverDirty: false,
    approverRoles: [],
    approverPosts: [],
    approverOptionsError: '',
    packageReport: null,
    packageReportStatus: 'idle',
    packageReportError: '',
    simulationApplicants: [],
    simulationApplicantsStatus: 'idle',
    simulationApplicantsError: '',
    simulationApplicantId: '',
    simulationTestData: {},
    simulationResult: null,
    simulationRunning: false,
    simulationError: '',
    simulationScenarios: [],
    simulationScenariosStatus: 'idle',
    simulationScenariosError: '',
    simulationScenarioName: '',
    simulationScenarioSaving: false,
    simulationScenarioError: '',
    simulationScenarioDeletingId: '',
    simulationScenarioRerunRunning: false,
    simulationScenarioRerunResult: null,
    simulationScenarioRerunError: '',
    publishIssues: [],
    publishCheck: null,
    publishCheckStatus: 'idle',
    publishCheckError: '',
    confirmedWarnings: [],
    releaseNote: '',
    warningsConfirmed: false,
    publishing: false,
    publishError: '',
    canPublish: false,
    canRunSimulation: false,
    canSaveSimulationScenario: false,
    canRerunSimulationScenarios: false,
    conditionFields: [],
    staleApproverKeys: [],
    zipUnparsable: false,
    canSaveApprovers: false,
    canEditApprovers: true,
    approverZipUnsaved: false,
    dirty: false,
    saveConflict: false,
    saveStatus: 'saved',
    selectedNodeIds: [],
    designMoveTargetId: '',
    designMoveTargets: [],
    designMovePreview: null,
    designFragments: [],
    designFragmentsTotal: 0,
    designFragmentsStatus: 'ready',
    designFragmentsError: '',
    designFragmentsLoadingMore: false,
    designFragmentName: '',
    designFragmentError: '',
    designFragmentSaving: false,
    designFragmentDeletingId: '',
    designFragmentInsertingId: '',
    designFragmentCandidate: {
      ok: false,
      reason: '请先选择要保存的连续审批节点或条件分支',
    },
    designFragmentAnchor: { afterNodeId: null, label: '追加到流程末尾' },
    canSaveDesignFragment: false,
    canInsertDesignFragment: false,
    canLoadMoreDesignFragments: false,
    canEditDesign: true,
    canUndoDesign: false,
    canRedoDesign: false,
    capturing: false,
    leaving: false,
    snapshot: null,
    inspectionDesign: null,
    canEdit: true,
    canNavigateSteps: true,
    canSave: true,
    canRestoreZip: false,
    ...overrides,
  })
}

function makeEditor(overrides = {}) {
  const opening = {
    state: state(overrides),
    updateBasic: vi.fn(),
    next: vi.fn(),
    save: vi.fn(async () => {}),
    previous: vi.fn(),
    back: vi.fn(),
    reload: vi.fn(),
    retryDesigner: vi.fn(),
    selectZip: vi.fn(),
    replaceDesign: vi.fn(async () => true),
    removeZip: vi.fn(),
    restoreZip: vi.fn(),
    retryUpload: vi.fn(),
    updateApprover: vi.fn(),
    saveApprovers: vi.fn(),
    retryApprovers: vi.fn(),
    retryPackageReport: vi.fn(),
    toggleDesignNodeSelection: vi.fn(),
    clearDesignSelection: vi.fn(),
    setDesignMoveTarget: vi.fn(),
    copyDesignSelection: vi.fn(),
    removeDesignSelection: vi.fn(),
    moveDesignSelection: vi.fn(),
    undoDesign: vi.fn(),
    redoDesign: vi.fn(),
    loadDesignFragments: vi.fn(),
    loadMoreDesignFragments: vi.fn(),
    updateDesignFragmentName: vi.fn(),
    saveDesignFragment: vi.fn(async () => null),
    deleteDesignFragment: vi.fn(async () => true),
    insertDesignFragment: vi.fn(async () => null),
    loadSimulationApplicants: vi.fn(),
    selectSimulationApplicant: vi.fn(),
    updateSimulationTestData: vi.fn(),
    runSimulation: vi.fn(),
    loadSimulationScenarios: vi.fn(),
    updateSimulationScenarioName: vi.fn(),
    saveSimulationScenario: vi.fn(),
    deleteSimulationScenario: vi.fn(),
    rerunSimulationScenarios: vi.fn(),
    loadPublishCheck: vi.fn(),
    setWarningsConfirmed: vi.fn(),
    updateReleaseNote: vi.fn(),
    publishTemplate: vi.fn(),
    scheduleTemplate: vi.fn(async () => {}),
    endEditing: vi.fn(),
    openList: vi.fn(),
    openLatest: vi.fn(),
    requestLeave: vi.fn(async () => true),
    environmentChanged: vi.fn(async () => {}),
    dispose: vi.fn(),
    open: vi.fn(function () {
      return this
    }),
  }
  return { opening, editor: { open: vi.fn(() => opening) } }
}

function templateSetRouter() {
  return createTestRouter([
    { path: PATHS.PROCESS_SET_TEMPLATE_SET, component: TemplateSet },
    { path: PATHS.PROCESS_SET_PROCESS_TEMPLATE, component: { template: '<div />' } },
  ])
}

const TEMPLATE_PERMISSIONS = [
  'process:template:add',
  'process:template:edit',
  'process:template:upload',
]

async function mountTemplateSet(query = { id: '8' }, sessionOptions = {}) {
  const { pinia } = setupSession({
    permissions: TEMPLATE_PERMISSIONS,
    ...sessionOptions,
  })
  const router = templateSetRouter()
  await router.push({ path: PATHS.PROCESS_SET_TEMPLATE_SET, query })
  await router.isReady()
  const options = mountOptions(pinia, router)
  options.global.stubs = {
    ...elementStubs,
    'el-button': buttonStub,
    'el-select': selectStub,
    'el-input': {
      props: ['modelValue', 'type', 'maxlength'],
      emits: ['update:modelValue'],
      template:
        '<textarea :value="modelValue" :maxlength="maxlength" @input="$emit(\'update:modelValue\', $event.target.value)"></textarea>',
    },
    'el-checkbox': {
      props: ['modelValue'],
      emits: ['update:modelValue'],
      template:
        '<label><input type="checkbox" :checked="modelValue" @change="$emit(\'update:modelValue\', $event.target.checked)" /><slot /></label>',
    },
  }
  const wrapper = mount(TemplateSet, options)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  holder.current = makeEditor()
  holder.editor = holder.current.editor
})

describe('TemplateSet states', () => {
  it('gates save, upload and approver-save controls by the template permission points', async () => {
    const labelsOf = (wrapper) => wrapper.findAll('button').map((node) => node.text().trim())
    const denied = await mountTemplateSet({ id: '8' }, { permissions: [] })
    expect(labelsOf(denied)).not.toContain('下一步')
    expect(denied.find('#template-zip').exists()).toBe(false)
    denied.unmount()

    const addOnly = await mountTemplateSet({ id: '8' }, { permissions: ['process:template:add'] })
    expect(labelsOf(addOnly)).not.toContain('下一步')
    addOnly.unmount()

    holder.current = makeEditor()
    holder.current.opening.state.form.id = ''
    holder.editor = holder.current.editor
    const newAddOnly = await mountTemplateSet({}, { permissions: ['process:template:add'] })
    expect(labelsOf(newAddOnly)).toContain('下一步')
    expect(newAddOnly.find('#template-zip').exists()).toBe(false)
    newAddOnly.unmount()

    holder.current = makeEditor()
    holder.editor = holder.current.editor
    const editOnly = await mountTemplateSet({ id: '8' }, { permissions: ['process:template:edit'] })
    expect(labelsOf(editOnly)).toContain('下一步')
    expect(editOnly.find('#template-zip').exists()).toBe(false)
    editOnly.unmount()

    holder.current = makeEditor({ step: 2, zipStatus: 'ready', canSaveApprovers: true })
    holder.editor = holder.current.editor
    const editApprovers = await mountTemplateSet(
      { id: '8' },
      { permissions: ['process:template:edit'] },
    )
    expect(labelsOf(editApprovers)).toContain('保存审批人配置')
    editApprovers.unmount()

    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      approvers: [
        { key: 'approve', name: '部门审批', assignee: '', sourceType: 'ROLE', targetId: 7 },
      ],
    })
    holder.editor = holder.current.editor
    const uploadOnly = await mountTemplateSet(
      { id: '8' },
      { permissions: ['process:template:upload'] },
    )
    expect(labelsOf(uploadOnly)).not.toContain('提交保存')
    expect(uploadOnly.find('#template-zip').exists()).toBe(true)
    expect(labelsOf(uploadOnly)).not.toContain('保存审批人配置')
    uploadOnly.unmount()
  })

  it('renders the basic step with the selected type and name', async () => {
    const wrapper = await mountTemplateSet()
    const stateRef = holder.current.opening.state

    expect(wrapper.vm.state.form.name).toBe('请假模板')
    expect(wrapper.vm.state.types[0].name).toBe('请假')
    expect(wrapper.vm.wizardSteps).toEqual(['基本设置', '表单设置', '流程设计', '发布检查'])

    stateRef.canEdit = false
    await flushPromises()
    expect(wrapper.vm.state.canEdit).toBe(false)
  })

  it('shows the load error and retries', async () => {
    holder.current = makeEditor({ phase: 'load-error', error: '模板读取失败' })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('模板读取失败')
    const retry = wrapper.findAll('button').find((button) => button.text() === '重试读取')
    await retry.trigger('click')
    expect(holder.current.opening.reload).toHaveBeenCalled()
  })

  it('shows the design error and disables retry while capturing', async () => {
    holder.current = makeEditor({ phase: 'design-error', error: '设计器不可用', capturing: true })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('设计器不可用')
    const retry = wrapper.findAll('button').find((button) => button.text() === '重试表单设计')
    expect(retry.attributes('disabled')).toBeDefined()
  })

  it('shows the uncertain panel and offers verification actions', async () => {
    holder.current = makeEditor({ phase: 'uncertain', error: '保存结果未知' })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('模板保存结果待确认')

    const openList = wrapper
      .findAll('button')
      .find((button) => button.text() === '另开模板列表核实')
    await openList.trigger('click')
    expect(holder.current.opening.openList).toHaveBeenCalled()

    const end = wrapper.findAll('button').find((button) => button.text() === '结束本次编辑')
    await end.trigger('click')
    expect(holder.current.opening.endEditing).toHaveBeenCalled()
  })

  it('shows the conflict panel with preserved content and 查看最新版本 entry', async () => {
    holder.current = makeEditor({
      saveConflict: true,
      error: '审批模板已被其他管理员更新，请查看最新版后重试',
      dirty: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '本页未保存内容',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'UPLOAD',
        designDefinition: '',
        versionNo: 1,
      },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('审批模板已被其他管理员更新')
    expect(wrapper.text()).toContain('本页未保存内容已保留供对照')
    expect(wrapper.text()).toContain('不会自动合并')
    const openLatest = wrapper.findAll('button').find((button) => button.text() === '查看最新版本')
    await openLatest.trigger('click')
    expect(holder.current.opening.openLatest).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('shows the saving status', async () => {
    holder.current = makeEditor({
      phase: 'saving',
      step: 3,
      canNavigateSteps: false,
      canSave: false,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('正在保存审批模板')
    const submit = wrapper.findAll('button').find((button) => button.text().includes('提交保存'))
    expect(submit.attributes('disabled')).toBeDefined()
  })

  it('shows the save status and manual save entry for visual versions', async () => {
    holder.current = makeEditor({
      saveStatus: 'unsaved',
      canSave: true,
      canEdit: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '可视化模板',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('保存状态：有未保存修改')
    expect(wrapper.text()).toContain('停止编辑 30 秒后自动保存')
    const save = wrapper.findAll('button').find((button) => button.text() === '立即保存')
    expect(save).toBeTruthy()
    await save.trigger('click')
    expect(holder.current.opening.save).toHaveBeenCalled()

    holder.current.opening.state.saveStatus = 'locked'
    holder.current.opening.state.canEdit = false
    holder.current.opening.state.canSave = false
    await flushPromises()
    expect(wrapper.text()).toContain('保存状态：已预约发布，已暂停编辑与自动保存')
    expect(wrapper.text()).not.toContain('停止编辑 30 秒后自动保存')
  })

  it('shows the restore source of a restored unpublished draft', async () => {
    holder.current = makeEditor()
    holder.current.opening.state.form.restoredFromVersionNo = 2
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('恢复来源')
    expect(wrapper.text()).toContain('V2')
  })

  it('renders the ready zip and upload errors', async () => {
    holder.current = makeEditor({ phase: 'design-error', error: '', uploadError: '上传失败' })
    holder.current.opening.state.zipStatus = 'ready'
    holder.current.opening.state.zip = { name: 'leave.zip', path: 'processes/sha256/a.zip' }
    holder.current.opening.state.canRestoreZip = true
    holder.editor = holder.current.editor

    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('leave.zip')
    expect(wrapper.text()).toContain('上传失败')
  })

  it('marks the designer inert with an aria-hidden fallback when editing is locked', async () => {
    holder.current = makeEditor({ step: 1, canEdit: false })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    const designer = wrapper.find('fc-designer-stub')
    expect(designer.exists()).toBe(true)
    const host = designer.element.parentElement
    expect(host.hasAttribute('inert')).toBe(true)
    expect(host.getAttribute('aria-hidden')).toBe('true')
  })

  it('renders the readonly design preview', async () => {
    holder.current = makeEditor({
      phase: 'readonly',
      canEdit: false,
      inspectionDesign: {
        rule: [{ field: 'days', title: '天数' }],
        option: { form: {}, submitBtn: false },
      },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.vm.inspectionDesign).toBeTruthy()
  })

  it('drives step navigation and zip selection through the editor', async () => {
    const wrapper = await mountTemplateSet()
    wrapper.vm.state.step = 1
    await flushPromises()

    const previous = wrapper.findAll('button').find((button) => button.text() === '上一步')
    await previous.trigger('click')
    expect(holder.current.opening.previous).toHaveBeenCalled()

    wrapper.vm.state.step = 3
    await flushPromises()
    const submit = wrapper.findAll('button').find((button) => button.text().includes('提交保存'))
    await submit.trigger('click')
    expect(holder.current.opening.next).toHaveBeenCalled()

    const back = wrapper.findAll('button').find((button) => button.text() === '返回')
    await back.trigger('click')
    expect(holder.current.opening.back).toHaveBeenCalled()

    wrapper.vm.selectZip({ target: { files: [], value: '' } })
    expect(holder.current.opening.selectZip).not.toHaveBeenCalled()

    const file = new File(['zip'], 'leave.zip')
    wrapper.vm.selectZip({ target: { files: [file], value: '' } })
    expect(holder.current.opening.selectZip).toHaveBeenCalledWith(file)

    wrapper.vm.environmentChanged()
    expect(holder.current.opening.environmentChanged).toHaveBeenCalled()
  })

  it('passes the publish check step from the list publish entry', async () => {
    const wrapper = await mountTemplateSet({ id: '8', step: '3' })
    expect(holder.current.editor.open).toHaveBeenCalledWith('8', 3)
    wrapper.unmount()
  })

  it('treats an empty id query as a new template instead of loading a detail path', async () => {
    const wrapper = await mountTemplateSet({ id: '' })
    expect(holder.current.editor.open).toHaveBeenCalledTimes(1)
    expect(holder.current.editor.open).toHaveBeenCalledWith(undefined)
    wrapper.unmount()
  })

  it('disposes the editor on unmount', async () => {
    const wrapper = await mountTemplateSet()
    wrapper.unmount()
    expect(holder.current.opening.dispose).toHaveBeenCalled()
  })

  it('renders approver rows on the zip step and drives the config save through the editor', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      zip: { name: 'leave.zip', path: 'processes/a.zip', key: 'a' },
      canSaveApprovers: true,
      approvers: [
        { key: 'approve', name: '部门审批', assignee: 'lisi', sourceType: 'ROLE', targetId: 7 },
        { key: 'manager', name: '经理审批', assignee: '', sourceType: '', targetId: '' },
      ],
      approverRoles: [{ id: 7, name: '审批主管' }],
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('此处规则将覆盖流程 zip 中的 assignee')
    expect(wrapper.text()).toContain('部门审批')
    expect(wrapper.text()).toContain('经理审批')
    expect(wrapper.text()).toContain('缺少审批人来源')

    const save = wrapper.findAll('button').find((button) => button.text() === '保存审批人配置')
    await save.trigger('click')
    expect(holder.current.opening.saveApprovers).toHaveBeenCalledTimes(1)
  })

  it('uses a dedicated confirmation when saving would discard approver edits', async () => {
    const wrapper = await mountTemplateSet()
    expect(wrapper.vm.state.form.id).toBe('8')

    confirmMock.mockResolvedValueOnce(undefined)
    await expect(
      holder.options.confirm('审批人配置有未保存修改', 'discard-approvers'),
    ).resolves.toBe(true)
    expect(confirmMock).toHaveBeenLastCalledWith(
      '审批人配置有未保存修改',
      '提交保存审批模板',
      expect.objectContaining({ confirmButtonText: '仍要提交保存', cancelButtonText: '继续编辑' }),
    )

    confirmMock.mockRejectedValueOnce(new Error('cancel'))
    await expect(
      holder.options.confirm('审批人配置有未保存修改', 'discard-approvers'),
    ).resolves.toBe(false)
  })

  it('locks approver row editing while the approver config is saving', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      approvers: [
        { key: 'approve', name: '部门审批', assignee: 'lisi', sourceType: 'ROLE', targetId: 7 },
      ],
      approverRoles: [{ id: 7, name: '审批主管' }],
      approverSaving: true,
      canEditApprovers: false,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    const sourceSelect = wrapper.find('select[aria-label="审批人来源"]')
    expect(sourceSelect.exists()).toBe(true)
    expect(sourceSelect.attributes('disabled')).toBeDefined()
  })

  it('shows the unsaved zip hint and disables approver save until the template is saved', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      zip: { name: 'new.zip', path: 'processes/new.zip', key: 'new' },
      approverZipUnsaved: true,
      canSaveApprovers: false,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('先提交保存模板')
    const save = wrapper.findAll('button').find((button) => button.text() === '保存审批人配置')
    expect(save.attributes('disabled')).toBeDefined()
  })

  it('shows the publish-blocked hint when the adopted zip parses no BPMN nodes', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      zip: { name: 'empty.zip', path: 'processes/e.zip', key: 'e' },
      zipUnparsable: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('流程 zip 解析不出 BPMN 节点')
    expect(wrapper.text()).toContain('不可发布')
  })

  it('warns about saved rules that no longer match the adopted zip', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      staleApproverKeys: ['approve'],
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('不存在的节点')
    expect(wrapper.text()).toContain('approve')
  })

  it('offers the retry read when the approver config read fails', async () => {
    holder.current = makeEditor({
      step: 2,
      approverStatus: 'error',
      approverError: '审批人配置读取失败',
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('审批人配置读取失败')
    const retry = wrapper.findAll('button').find((button) => button.text() === '重试读取')
    await retry.trigger('click')
    expect(holder.current.opening.retryApprovers).toHaveBeenCalledTimes(1)
  })

  it('tells new templates to save before configuring approvers', async () => {
    holder.current = makeEditor({ step: 2, zipStatus: 'ready' })
    holder.current.opening.state.form.id = ''
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('先提交保存，再从模板列表打开编辑后配置审批人')
    expect(wrapper.find('.approver-row').exists()).toBe(false)
  })

  it('shows the template 启停 status and keeps disabled drafts editable', async () => {
    holder.current = makeEditor()
    holder.current.opening.state.form.templateEnabled = false
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('停用')
    expect(wrapper.text()).toContain('仍可编辑未发布版本')
    expect(wrapper.text()).toContain('发布后继续保持停用')
  })

  it('wires the basic step to the local required rules', async () => {
    const { pinia } = setupSession()
    const router = templateSetRouter()
    await router.push({ path: PATHS.PROCESS_SET_TEMPLATE_SET, query: { id: '8' } })
    await router.isReady()
    const options = mountOptions(pinia, router)
    options.global.stubs = {
      ...elementStubs,
      'el-button': buttonStub,
      'el-form': formStub,
      'el-form-item': formItemStub,
    }
    const wrapper = mount(TemplateSet, options)
    await flushPromises()

    const itemProps = wrapper
      .findAllComponents({ name: 'ElFormItem' })
      .map((item) => item.props('prop'))
    expect(itemProps).toContain('processTypeId')
    expect(itemProps).toContain('name')

    const rules = wrapper.findComponent({ name: 'ElForm' }).props('rules')
    expect(rules.name[0].required).toBe(true)
    expect(rules.processTypeId[0].required).toBe(true)
  })

  it('业务单据模板在表单设置展示业务说明与可选字段，不重复设计表单', async () => {
    holder.current = makeEditor({
      step: 1,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
        purpose: 'BUSINESS',
        businessType: 'expense.claim',
      },
      conditionFields: [
        {
          field: 'totalAmount',
          label: '报销合计',
          type: 'AMOUNT',
          operators: ['GT', 'GTE', 'EQ', 'NE', 'LT', 'LTE', 'BETWEEN'],
        },
        { field: 'applicantDeptId', label: '申请部门', type: 'DEPT', operators: ['IN', 'NOT_IN'] },
      ],
      conditionCatalogError: '',
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()
    const info = wrapper.find('.business-form-info')
    expect(info.exists()).toBe(true)
    expect(info.text()).toContain('无需在此重复设计表单')
    expect(info.text()).toContain('报销单')
    expect(info.text()).toContain('报销合计')
    expect(info.text()).toContain('金额')
    expect(info.text()).toContain('大于')
    expect(info.text()).toContain('申请部门')
    expect(info.text()).toContain('属于、不属于')
    wrapper.unmount()
  })

  it('无模拟权限时隐藏模拟表单并明确提示，不读取申请人', async () => {
    holder.current = makeEditor({
      step: 3,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()
    expect(wrapper.text()).toContain('没有模拟运行权限')
    expect(wrapper.text()).toContain('process:template:simulate')
    expect(wrapper.find('#simulation-applicant').exists()).toBe(false)
    expect(holder.current.opening.loadSimulationApplicants).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有选项的多选模拟字段渲染多选下拉并提交数组值', async () => {
    holder.current = makeEditor({
      step: 3,
      canRunSimulation: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
      conditionFields: [
        {
          field: 'tags',
          label: '地区标签',
          type: 'MULTI_OPTION',
          operators: ['CONTAINS_ANY', 'CONTAINS_ALL'],
          options: [
            { label: '纽约', value: 'New York' },
            { label: '含逗号', value: 'A,B' },
          ],
        },
        { field: 'freeTags', label: '自由标签', type: 'MULTI_OPTION', operators: ['CONTAINS_ANY'] },
      ],
      simulationApplicantsStatus: 'ready',
      simulationApplicants: [
        { id: 4, username: 'lisi', name: '李四', deptId: 801, deptName: '研发部' },
      ],
      simulationApplicantId: 4,
      simulationTestData: { tags: ['New York', 'A,B'] },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: [...TEMPLATE_PERMISSIONS, 'process:template:simulate'] },
    )

    const multiSelect = wrapper
      .findAllComponents({ name: 'ElSelect' })
      .find((component) => component.attributes('id') === 'simulation-field-tags')
    expect(multiSelect).toBeTruthy()
    expect(multiSelect.attributes('multiple')).toBeDefined()
    expect(wrapper.find('select#simulation-field-freeTags').exists()).toBe(false)
    expect(wrapper.find('textarea#simulation-field-freeTags').exists()).toBe(true)
    multiSelect.vm.$emit('update:modelValue', ['A,B'])
    expect(holder.current.opening.updateSimulationTestData).toHaveBeenCalledWith('tags', ['A,B'])
    wrapper.unmount()
  })

  it('有模拟权限时展示申请人、手填字段、运行结果、连续同人与无权限审批人提示', async () => {
    holder.current = makeEditor({
      step: 3,
      dirty: true,
      canRunSimulation: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
      conditionFields: [
        { field: 'amount', label: '报销金额', type: 'AMOUNT', operators: [] },
        { field: 'applicantId', label: '申请人', type: 'USER', operators: [] },
      ],
      simulationApplicantsStatus: 'ready',
      simulationApplicants: [
        { id: 4, username: 'lisi', name: '李四', deptId: 801, deptName: '研发部' },
      ],
      simulationApplicantId: 4,
      simulationTestData: { amount: '5000.01' },
      simulationResult: {
        contentFingerprint: 'b'.repeat(64),
        success: true,
        steps: [
          {
            nodeId: 'node_1',
            nodeType: 'APPROVAL',
            nodeName: '部门审批',
            candidate: true,
            approvers: [
              { visible: true, id: 3, username: 'zhangsan', name: '张三' },
              { visible: false },
            ],
            consecutiveSameApprover: true,
            consecutiveWithNodeName: '上一节点',
          },
          {
            nodeId: 'cond_1',
            nodeType: 'CONDITION',
            nodeName: '金额分流',
            selectedBranchId: 'branch_1',
            selectedBranchName: '超过 5000',
            defaultBranchSelected: false,
            branches: [],
          },
        ],
        warnings: ['连续同人审批：节点[部门审批]与上一节点[上一节点]'],
        fields: [{ field: 'amount', label: '报销金额', type: 'AMOUNT', value: '5000.01' }],
      },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: [...TEMPLATE_PERMISSIONS, 'process:template:simulate'] },
    )
    expect(wrapper.text()).toContain('不读取真实报销记录')
    expect(wrapper.text()).toContain('当前有未保存修改')
    expect(wrapper.find('#simulation-applicant').exists()).toBe(true)
    expect(wrapper.find('#simulation-field-amount').exists()).toBe(true)
    expect(wrapper.find('#simulation-field-applicantId').exists()).toBe(false)
    expect(wrapper.text()).toContain('模拟成功')
    expect(wrapper.text()).toContain('部门审批')
    expect(wrapper.text()).toContain('张三、无权限查看')
    expect(wrapper.text()).toContain('或签')
    expect(wrapper.text()).toContain('连续同人提示')
    expect(wrapper.text()).toContain('命中：超过 5000')
    expect(wrapper.text()).toContain('连续同人审批：节点[部门审批]')

    const run = wrapper.findAll('button').find((button) => button.text().includes('运行模拟'))
    expect(run).toBeTruthy()
    await run.trigger('click')
    expect(holder.current.opening.runSimulation).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('展示已保存模拟场景、保存入口、批量重跑与路径变化明细', async () => {
    holder.current = makeEditor({
      step: 3,
      canRunSimulation: true,
      canSaveSimulationScenario: true,
      canRerunSimulationScenarios: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '请假审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
      conditionFields: [{ field: 'leaveDays', label: '请假天数', type: 'NUMBER', operators: [] }],
      simulationApplicantsStatus: 'ready',
      simulationApplicants: [{ id: 4, username: 'lisi', name: '李四' }],
      simulationApplicantId: 4,
      simulationTestData: { leaveDays: '4' },
      simulationScenarioName: '4天请假',
      simulationScenariosStatus: 'ready',
      simulationScenarios: [
        {
          id: 11,
          name: '3天请假',
          applicantId: 4,
          applicantName: '李四',
          applicantDeptName: '研发部',
          testData: { leaveDays: '3' },
          lastSuccess: true,
          lastContentFingerprint: 'a'.repeat(64),
        },
        {
          id: 12,
          name: '4天请假',
          applicantId: 4,
          applicantName: '李四',
          testData: { leaveDays: '4' },
          lastSuccess: false,
        },
      ],
      simulationScenarioRerunResult: {
        templateVersionId: 8,
        contentFingerprint: 'b'.repeat(64),
        total: 2,
        changed: 1,
        failed: 0,
        items: [
          {
            scenarioId: 11,
            name: '3天请假',
            success: true,
            changed: false,
            diff: { hasBaseline: true, changed: false, summary: '路径无变化', changes: [] },
            result: {
              success: true,
              contentFingerprint: 'b'.repeat(64),
              fields: [],
              warnings: [],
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
            },
          },
          {
            scenarioId: 12,
            name: '4天请假',
            success: true,
            changed: true,
            diff: {
              hasBaseline: true,
              changed: true,
              summary: '路径发生变化（1 处）',
              changes: [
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
              fields: [],
              warnings: [],
              steps: [
                {
                  nodeId: 'node_1',
                  nodeType: 'APPROVAL',
                  nodeName: '部门审批',
                  approvers: [{ visible: true, id: 3, username: 'zhangsan', name: '张三' }],
                },
              ],
            },
          },
        ],
      },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: [...TEMPLATE_PERMISSIONS, 'process:template:simulate'] },
    )

    expect(wrapper.text()).toContain('已保存场景')
    expect(wrapper.text()).toContain('3天请假')
    expect(wrapper.text()).toContain('申请人：李四 · 研发部')
    expect(wrapper.text()).toContain('测试数据：请假天数=3')
    expect(wrapper.text()).toContain('最近运行：成功')
    expect(wrapper.text()).toContain('最近运行：失败')
    expect(wrapper.text()).toContain('旧结果不能用于新版发布')
    expect(wrapper.text()).toContain('路径发生变化（1 处）')
    expect(wrapper.text()).toContain('移除节点[长假加审]')
    expect(wrapper.text()).toContain('当前路径：部门审批（张三）')

    const save = wrapper
      .findAll('button')
      .find((button) => button.text().includes('保存当前输入为场景'))
    await save.trigger('click')
    expect(holder.current.opening.saveSimulationScenario).toHaveBeenCalled()

    const rerun = wrapper
      .findAll('button')
      .find((button) => button.text().includes('批量重跑并比较路径'))
    await rerun.trigger('click')
    expect(holder.current.opening.rerunSimulationScenarios).toHaveBeenCalled()

    const deletes = wrapper.findAll('button').filter((button) => button.text().trim() === '删除')
    expect(deletes).toHaveLength(2)
    await deletes[0].trigger('click')
    expect(holder.current.opening.deleteSimulationScenario).toHaveBeenCalledWith(11)
    wrapper.unmount()
  })

  it('流程设计步骤提供从范例创建入口并驱动 replaceDesign', async () => {
    holder.current = makeEditor({
      step: 2,
      canEditDesign: true,
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
    })
    holder.current.opening.state.form.processSource = 'VISUAL'
    holder.current.opening.state.form.formProps = '[]'
    holder.current.opening.state.form.formOptions = '{}'
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    const section = wrapper.find('section[aria-label="从范例创建"]')
    expect(section.exists()).toBe(true)
    expect(section.text()).toContain('仅复制流程结构')
    expect(section.text()).toContain('未绑定时发布检查会阻断发布')
    const buttons = section.findAll('button')
    expect(buttons.map((button) => button.attributes('aria-label'))).toEqual([
      '从范例创建：空白',
      '从范例创建：单级审批',
      '从范例创建：多级审批',
      '从范例创建：金额分级审批',
      '从范例创建：部门分流审批',
    ])

    for (const button of buttons) await button.trigger('click')
    expect(holder.current.opening.replaceDesign).toHaveBeenCalledTimes(5)
    const calls = holder.current.opening.replaceDesign.mock.calls
    expect(calls[0][0]).toEqual({ version: 1, nodes: [] })
    expect(calls[0][1]).toBe('')
    expect(calls[1][1]).toBe('单级审批')
    expect(calls[1][0].nodes).toHaveLength(1)
    expect(calls[2][1]).toBe('多级审批')
    expect(calls[2][0].nodes.map((node) => node.id)).toEqual(['node_1', 'node_2', 'node_3'])
    expect(calls[3][1]).toBe('金额分级审批')
    expect(calls[3][0].nodes[1].type).toBe('CONDITION')
    expect(calls[4][1]).toBe('部门分流审批')
    expect(calls[4][0].nodes[0].branches[0].name).toBe('属于指定部门')
    await buttons[3].trigger('click')
    expect(holder.current.opening.replaceDesign).toHaveBeenCalledTimes(6)
    expect(holder.current.opening.replaceDesign.mock.calls[5][0]).not.toBe(calls[3][0])
    expect(holder.current.opening.replaceDesign.mock.calls[5][0]).toEqual(calls[3][0])

    holder.current.opening.state.canEditDesign = false
    await flushPromises()
    for (const button of section.findAll('button')) {
      expect(button.attributes('disabled')).toBeDefined()
    }
    wrapper.unmount()
  })

  it('uses a dedicated confirmation when applying an example replaces the current design', async () => {
    await mountTemplateSet()
    confirmMock.mockResolvedValueOnce(undefined)
    await expect(holder.options.confirm('已有内容，确认替换？', 'replace-design')).resolves.toBe(
      true,
    )
    expect(confirmMock).toHaveBeenLastCalledWith(
      '已有内容，确认替换？',
      '应用流程范例',
      expect.objectContaining({ confirmButtonText: '确认替换', cancelButtonText: '保留当前设计' }),
    )
  })

  it('发布检查展示服务端阻断/警告、统计与分支覆盖，确认警告后才可发布', async () => {
    holder.current = makeEditor({
      step: 3,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
        revision: 2,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
      publishCheckStatus: 'ready',
      publishCheck: {
        revision: 2,
        processSource: 'VISUAL',
        canPublish: false,
        simulationValid: true,
        blocking: [
          {
            level: 'blocking',
            code: 'APPROVER_INVALID',
            message: '审批节点[财务审批]的指定人员不存在或已停用',
            nodeId: 'node_2',
          },
        ],
        warnings: [
          {
            level: 'warning',
            code: 'UNCOVERED_BRANCH:cond_1:cond_1_default',
            message: '条件分支节点[金额分流]的分支[默认分支]尚未被成功模拟覆盖',
            nodeId: 'cond_1',
            branchId: 'cond_1_default',
          },
        ],
        infos: [
          {
            level: 'info',
            code: 'SUMMARY',
            message: '共 2 个审批节点，最长审批路径 2 步，分支 1 个',
          },
        ],
        stats: { nodeCount: 2, longestPath: 2, branchCount: 1 },
        coverage: {
          totalBranches: 2,
          coveredBranches: 1,
          uncoveredBranches: 1,
          totalPaths: 2,
          coveredPaths: 1,
          uncoveredPaths: 1,
          branches: [
            {
              nodeId: 'cond_1',
              nodeName: '金额分流',
              branchId: 'branch_1',
              branchName: '超过 5000 元加审',
              defaultBranch: false,
              covered: true,
            },
            {
              nodeId: 'cond_1',
              nodeName: '金额分流',
              branchId: 'cond_1_default',
              branchName: '默认分支',
              defaultBranch: true,
              covered: false,
            },
          ],
        },
        diff: {
          baselineVersionNo: 1,
          candidateVersionNo: 2,
          firstPublish: false,
          hasChanges: true,
          summary: '与 V1 相比：节点 1 项、表单 1 项',
          items: [
            {
              category: 'NODE',
              changeType: 'ADDED',
              message: '新增审批节点[财务审批]',
            },
            {
              category: 'FORM',
              changeType: 'CHANGED',
              message: '表单字段[报销金额(amount)]由必填改为选填',
            },
            {
              category: 'CONDITION',
              changeType: 'CHANGED',
              message: '条件阈值变化：条件分支节点[金额分流]分支[大额]',
              nodeId: 'cond_1',
              branchId: 'branch_1',
              before: '报销金额(amount) 大于 5000',
              after: '报销金额(amount) 大于 10000',
            },
            {
              category: 'APPROVAL_MODE',
              changeType: 'CHANGED',
              message: '审批方式变化：审批节点[财务审批]从「或签」改为「会签」',
              before: '或签',
              after: '会签',
            },
            {
              category: 'TIME_LIMIT',
              changeType: 'CHANGED',
              message: '办理时限变化：审批节点[财务审批]从「不限时」改为「24 小时」',
              before: '不限时',
              after: '24 小时',
            },
            {
              category: 'BACKUP_APPROVER',
              changeType: 'CHANGED',
              message: '备用审批人变化：审批节点[财务审批]从「未配置」改为「指定人员（小叶）」',
              before: '未配置',
              after: '指定人员（小叶）',
            },
            {
              category: 'PARALLEL',
              changeType: 'ADDED',
              message: '新增并行节点[部门并行]（并行路径：财务路径 → 行政路径）',
              nodeId: 'par_1',
              after: '部门并行',
            },
          ],
        },
      },
      publishIssues: [
        {
          level: 'blocking',
          message: '审批节点[财务审批]缺少审批人来源',
          nodeId: 'node_2',
        },
      ],
      confirmedWarnings: [],
      warningsConfirmed: false,
      canPublish: false,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: [...TEMPLATE_PERMISSIONS, 'process:template:publish'] },
    )
    const text = wrapper.text()
    expect(text).toContain('审批节点[财务审批]缺少审批人来源')
    expect(text).toContain('指定人员不存在或已停用')
    expect(text).toContain('定位：节点 node_2')
    expect(text).toContain('尚未被成功模拟覆盖')
    expect(text).toContain('审批节点 2 个')
    expect(text).toContain('最长审批路径 2 步')
    expect(text).toContain('已覆盖 1/2 个分支')
    expect(text).toContain('已覆盖 1/2 条路径')
    expect(text).toContain('已覆盖')
    expect(text).toContain('未覆盖')
    expect(text).toContain('我已确认以上 1 项风险警告')
    expect(text).toContain('与 V1 相比：节点 1 项、表单 1 项')
    expect(text).toContain('新增审批节点[财务审批]')
    expect(text).toContain('表单字段[报销金额(amount)]由必填改为选填')
    // #606：版本差异以文字摘要 + 表格展示变更前/变更后取值（含审批方式、时限、备用审批人与并行结构）。
    expect(text).toContain('变更前')
    expect(text).toContain('变更后')
    expect(text).toContain('报销金额(amount) 大于 5000')
    expect(text).toContain('报销金额(amount) 大于 10000')
    expect(text).toContain('条件')
    expect(text).toContain('修改')
    expect(text).toContain('或签')
    expect(text).toContain('会签')
    expect(text).toContain('审批方式')
    expect(text).toContain('不限时')
    expect(text).toContain('24 小时')
    expect(text).toContain('未配置')
    expect(text).toContain('指定人员（小叶）')
    expect(text).toContain('并行结构')
    expect(text).toContain('新增并行节点[部门并行]')
    expect(wrapper.find('.publish-diff-table').exists()).toBe(true)
    expect(text).toContain('发布说明为必填项，填写后才能发布。')
    expect(text).toContain('导出生成产物')
    const noteInput = wrapper.find('#publish-release-note')
    expect(noteInput.exists()).toBe(true)
    await noteInput.setValue('调整报销制度')
    expect(holder.current.opening.updateReleaseNote).toHaveBeenCalledWith('调整报销制度')
    const publishButton = wrapper
      .findAll('button')
      .find((button) => button.text().trim() === '发布')
    expect(publishButton).toBeTruthy()
    expect(publishButton.attributes('disabled')).toBeDefined()

    // 无有效模拟时明确提示需先成功模拟。
    holder.current.opening.state.publishCheck = {
      ...holder.current.opening.state.publishCheck,
      simulationValid: false,
      blocking: [{ level: 'blocking', code: 'SIMULATION_MISSING', message: '请先成功运行模拟' }],
    }
    await flushPromises()
    expect(wrapper.text()).toContain('当前内容尚无有效成功模拟')

    // 确认警告并满足可发布条件后按钮可用，点击调用模块发布。
    holder.current.opening.state.publishCheck = {
      ...holder.current.opening.state.publishCheck,
      simulationValid: true,
      blocking: [],
    }
    holder.current.opening.state.warningsConfirmed = true
    holder.current.opening.state.canPublish = true
    await flushPromises()
    const enabledPublish = wrapper
      .findAll('button')
      .find((button) => button.text().trim() === '发布')
    expect(enabledPublish.attributes('disabled')).toBeUndefined()
    await enabledPublish.trigger('click')
    expect(holder.current.opening.publishTemplate).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('预约时间在提交前过期时点击预约发布给出错误并阻止提交，修改输入后恢复', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-01-02T04:00:00Z'))
    try {
      holder.current = makeEditor({
        step: 3,
        canPublish: true,
        publishCheck: {
          revision: 1,
          processSource: 'UPLOAD',
          canPublish: true,
          simulationValid: true,
          blocking: [],
          warnings: [],
          infos: [],
          stats: { nodeCount: 0, longestPath: 0, branchCount: 0 },
          coverage: null,
          diff: null,
        },
      })
      holder.editor = holder.current.editor
      const wrapper = await mountTemplateSet(
        { id: '8' },
        { permissions: [...TEMPLATE_PERMISSIONS, 'process:template:publish'] },
      )
      const scheduleButton = () =>
        wrapper.findAll('button').find((button) => button.text().trim() === '预约发布')
      const input = wrapper.find('#publish-schedule-at')
      await input.setValue('2026-01-02T12:01')
      expect(wrapper.find('.publish-schedule .zip-error').exists()).toBe(false)
      expect(scheduleButton().attributes('disabled')).toBeUndefined()

      // 两分钟后预约时间已过期：计算属性不会随时间失效，点击时按当前时刻复验。
      vi.setSystemTime(new Date('2026-01-02T04:02:00Z'))
      await scheduleButton().trigger('click')
      await flushPromises()
      expect(wrapper.find('.publish-schedule .zip-error').text()).toBe(
        '预约发布时间必须晚于当前时间',
      )
      expect(holder.current.opening.scheduleTemplate).not.toHaveBeenCalled()
      expect(scheduleButton().attributes('disabled')).toBeDefined()

      await input.setValue('2026-01-02T12:05')
      expect(wrapper.find('.publish-schedule .zip-error').exists()).toBe(false)
      expect(scheduleButton().attributes('disabled')).toBeUndefined()
      await scheduleButton().trigger('click')
      await flushPromises()
      expect(holder.current.opening.scheduleTemplate).toHaveBeenCalledWith('2026-01-02T12:05')
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('simulate-only 用户只读打开保存版本并可运行模拟，不能编辑/保存/发布', async () => {
    holder.current = makeEditor({
      step: 3,
      canEdit: false,
      canRunSimulation: true,
      form: {
        id: '8',
        processTypeId: 2,
        name: '报销审批',
        iconUrl: '',
        description: '',
        formProps: '[]',
        formOptions: '{}',
        processSource: 'VISUAL',
        designDefinition: '',
        versionNo: 1,
      },
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: false,
      conditionFields: [{ field: 'amount', label: '报销金额', type: 'AMOUNT', operators: [] }],
      simulationApplicantsStatus: 'ready',
      simulationApplicants: [
        { id: 4, username: 'lisi', name: '李四', deptId: 801, deptName: '研发部' },
      ],
      simulationApplicantId: 4,
      simulationTestData: { amount: '5000.01' },
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet(
      { id: '8', step: '3' },
      { permissions: ['process:template:simulate'] },
    )
    expect(holder.options.canEdit('8')).toBe(false)
    expect(holder.options.canPublish()).toBe(false)
    expect(wrapper.find('#simulation-applicant').exists()).toBe(true)
    expect(wrapper.find('#simulation-field-amount').exists()).toBe(true)
    const run = wrapper.findAll('button').find((button) => button.text().includes('运行模拟'))
    expect(run).toBeTruthy()
    await run.trigger('click')
    expect(holder.current.opening.runSimulation).toHaveBeenCalled()
    const labels = wrapper.findAll('button').map((node) => node.text().trim())
    expect(labels).not.toContain('下一步')
    expect(labels).not.toContain('提交保存')
    expect(labels).not.toContain('发布')
    wrapper.unmount()

    holder.current = makeEditor()
    holder.editor = holder.current.editor
    const editWrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: ['process:template:edit'] },
    )
    expect(holder.options.canEdit('8')).toBe(true)
    expect(holder.options.canPublish()).toBe(false)
    editWrapper.unmount()

    holder.current = makeEditor()
    holder.editor = holder.current.editor
    const publishWrapper = await mountTemplateSet(
      { id: '8' },
      { permissions: ['process:template:publish'] },
    )
    expect(holder.options.canEdit('8')).toBe(false)
    expect(holder.options.canPublish()).toBe(true)
    publishWrapper.unmount()

    holder.current = makeEditor()
    holder.current.opening.state.form.id = ''
    holder.editor = holder.current.editor
    const addWrapper = await mountTemplateSet({}, { permissions: ['process:template:add'] })
    expect(holder.options.canEdit(undefined)).toBe(true)
    addWrapper.unmount()
  })
})

describe('TemplateSet 流程包结构报告', () => {
  it('renders structure analysis separately from executability and lists unsupported reasons', async () => {
    const report = {
      analysisScope: 'STRUCTURAL',
      execution: {
        analysisScope: 'STRUCTURAL',
        structuralAnalysisOnly: true,
        executabilityUnaffected: true,
        executabilityBasis: 'ORIGINAL_UPLOAD_AND_PUBLISH_RULES',
        note: '本报告仅分析流程包结构与可视化设计器表达限制，不改变实际可执行性。',
      },
      processDefinitionKey: 'parallelTimer',
      processName: '并行与定时器样例',
      approvalNodes: [
        {
          nodeId: 'first',
          nodeName: '一审',
          nodeType: 'userTask',
          bpmnAssignee: 'zhangsan',
          bpmnCandidateUsers: [],
          bpmnCandidateGroups: [],
          approverRule: null,
          approverSource: 'BPMN_ASSIGNEE',
          designerSupported: true,
        },
      ],
      conditionBranches: [],
      parallelStructures: [
        {
          structureId: 'fork',
          name: '并行开始',
          kind: 'PARALLEL_GATEWAY',
          elementType: 'parallelGateway',
          role: 'FORK',
          branchTargets: [{ nodeId: 'first', nodeName: '一审', nodeType: 'userTask' }],
          sequential: false,
          designerExpressible: false,
          reason:
            '流程包使用并行网关（parallelGateway）；可视化设计器仅在顶层支持并行路径（不支持并行嵌套），且不提供 BPMN 自动转换，需按设计器支持的并行结构人工重建。',
        },
      ],
      unsupportedNodes: [
        {
          nodeId: 'timerWait',
          nodeName: '等待一小时',
          nodeType: 'intermediateCatchEvent',
          category: 'TIMER',
          reason: '可视化设计器不支持定时器事件（timer），不能自动转换。',
          detail: 'timerEventDefinition(timeDuration=PT1H)',
        },
      ],
      limitations: [{ code: 'NO_AUTO_CONVERSION', message: '可视化设计器不提供 BPMN 自动转换。' }],
      summary: {
        approvalNodeCount: 1,
        conditionBranchCount: 0,
        parallelStructureCount: 1,
        unsupportedNodeCount: 1,
        designerExpressible: false,
      },
    }
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      packageReport: report,
      packageReportStatus: 'ready',
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    const text = wrapper.text()
    expect(text).toContain('流程包结构分析')
    expect(text).toContain('结构分析')
    expect(text).toContain('实际可执行性')
    expect(text).toContain('BPMN 写死：zhangsan')
    expect(text).toContain('并行开始')
    expect(text).toContain('等待一小时')
    expect(text).toContain('可视化设计器不支持定时器事件（timer），不能自动转换。')
    expect(text).toContain('可视化设计器不提供 BPMN 自动转换。')
    wrapper.unmount()
  })

  it('shows report read error and retries through the editor', async () => {
    holder.current = makeEditor({
      step: 2,
      zipStatus: 'ready',
      packageReportStatus: 'error',
      packageReportError: '报告服务不可用',
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet()

    expect(wrapper.text()).toContain('报告服务不可用')
    const retry = wrapper.findAll('button').find((button) => button.text() === '重试读取')
    await retry.trigger('click')
    expect(holder.current.opening.retryPackageReport).toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('TemplateSet 流程片段面板（#609）', () => {
  const visualForm = {
    id: '8',
    processTypeId: 2,
    name: '流程设计',
    iconUrl: '',
    description: '',
    formProps: '[]',
    formOptions: '{}',
    processSource: 'VISUAL',
    designDefinition: '{"version":1,"nodes":[]}',
    versionNo: 1,
  }

  it('展示流程片段说明、保存入口、插入位置与片段列表并转发动作', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      canEditDesign: true,
      canSaveDesignFragment: true,
      canInsertDesignFragment: true,
      designFragmentName: '',
      designFragmentCandidate: { ok: true, summary: '2 个审批节点' },
      designFragmentAnchor: { afterNodeId: 'node_1', label: '插入到节点[部门初审]之后' },
      designFragments: [
        { id: 9, name: '财务复核片段', summary: '2 个审批节点' },
        { id: 10, name: '金额分流片段', summary: '1 个条件分支' },
      ],
      designFragmentsTotal: 3,
      designFragmentsStatus: 'ready',
      canLoadMoreDesignFragments: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })
    const panel = wrapper.find('.design-fragments')
    expect(panel.exists()).toBe(true)
    expect(panel.text()).toContain('保存为片段')
    expect(panel.text()).toContain('已选：2 个审批节点')
    expect(panel.text()).toContain('插入位置：插入到节点[部门初审]之后')
    expect(panel.find('.design-fragment-list').text()).toContain('财务复核片段')
    expect(panel.find('.design-fragment-list').text()).toContain('2 个审批节点')
    expect(panel.find('.design-fragment-list').text()).toContain('1 个条件分支')

    const input = panel.find('#design-fragment-name')
    await input.setValue('财务复核片段')
    expect(holder.current.opening.updateDesignFragmentName).toHaveBeenCalledWith('财务复核片段')

    const saveButton = panel.findAll('button').find((item) => item.text() === '保存为片段')
    expect(saveButton.attributes('disabled')).toBeUndefined()
    await saveButton.trigger('click')
    expect(holder.current.opening.saveDesignFragment).toHaveBeenCalledTimes(1)

    const insertButton = panel.find('[aria-label="插入片段：财务复核片段"]')
    await insertButton.trigger('click')
    expect(holder.current.opening.insertDesignFragment).toHaveBeenCalledWith(9)

    const deleteButton = panel.find('[aria-label="删除片段：金额分流片段"]')
    await deleteButton.trigger('click')
    expect(holder.current.opening.deleteDesignFragment).toHaveBeenCalledWith(10)

    const loadMore = panel.findAll('button').find((item) => item.text() === '加载更多')
    expect(loadMore).toBeTruthy()
    await loadMore.trigger('click')
    expect(holder.current.opening.loadMoreDesignFragments).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('只读或未选择时禁用保存按钮，读取失败展示错误并可重试', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      canEditDesign: true,
      canSaveDesignFragment: false,
      designFragmentCandidate: { ok: false, reason: '只能选择同一层连续节点' },
      designFragmentsStatus: 'error',
      designFragmentsError: '流程片段读取失败，请重试',
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })
    const panel = wrapper.find('.design-fragments')
    expect(panel.text()).toContain('只能选择同一层连续节点')
    const saveButton = panel.findAll('button').find((item) => item.text() === '保存为片段')
    expect(saveButton.attributes('disabled')).toBeDefined()
    expect(panel.text()).toContain('流程片段读取失败，请重试')
    const retry = panel.findAll('button').find((item) => item.text() === '重试读取')
    await retry.trigger('click')
    expect(holder.current.opening.loadDesignFragments).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})

describe('TemplateSet 批量操作面板与撤销重做快捷键（#608）', () => {
  const visualForm = {
    id: '8',
    processTypeId: 2,
    name: '流程设计',
    iconUrl: '',
    description: '',
    formProps: '[]',
    formOptions: '{}',
    processSource: 'VISUAL',
    designDefinition: '{"version":1,"nodes":[]}',
    versionNo: 1,
  }

  it('存在同层选择时展示批量复制/删除/移动与位置预览并转发动作', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      selectedNodeId: 'node_1',
      selectedNodeIds: ['node_1', 'node_2'],
      designMoveTargetId: 'branch:cond_1:branch_1',
      designMoveTargets: [
        {
          id: 'root',
          label: '顶层流程',
          kind: 'ROOT',
          depth: 0,
          valid: false,
          reason: '目标位置与当前位置相同',
          text: '不能移动：目标位置与当前位置相同',
        },
        {
          id: 'branch:cond_1:branch_1',
          label: '条件分支节点[金额分流] / 分支[大额]',
          kind: 'BRANCH',
          depth: 1,
          valid: true,
          reason: '',
          text: '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 2 位），移动后该层共 3 个节点',
        },
      ],
      designMovePreview: {
        valid: true,
        reason: '',
        targetId: 'branch:cond_1:branch_1',
        targetLabel: '条件分支节点[金额分流] / 分支[大额]',
        position: 2,
        nodeCount: 2,
        afterCount: 3,
        text: '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 2 位），移动后该层共 3 个节点',
      },
      canEditDesign: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })
    const panel = wrapper.find('.design-batch')
    expect(panel.exists()).toBe(true)
    expect(panel.text()).toContain('已选 2 个同层连续节点')
    expect(panel.text()).toContain(
      '移动 2 个节点到「条件分支节点[金额分流] / 分支[大额]」末尾（第 2 位），移动后该层共 3 个节点',
    )
    expect(panel.find('.design-move__preview').attributes('aria-label')).toBe('移动位置预览')

    const clickButton = async (label) => {
      const button = panel.findAll('button').find((item) => item.text() === label)
      expect(button).toBeTruthy()
      await button.trigger('click')
    }
    await clickButton('复制所选')
    expect(holder.current.opening.copyDesignSelection).toHaveBeenCalledTimes(1)
    await clickButton('删除所选')
    expect(holder.current.opening.removeDesignSelection).toHaveBeenCalledTimes(1)
    await clickButton('移动所选')
    expect(holder.current.opening.moveDesignSelection).toHaveBeenCalledTimes(1)
    await clickButton('取消选择')
    expect(holder.current.opening.clearDesignSelection).toHaveBeenCalledTimes(1)
  })

  it('没有可用目标时提示且禁用移动按钮', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      selectedNodeId: 'cond_1',
      selectedNodeIds: ['cond_1'],
      designMoveTargets: [
        {
          id: 'branch:cond_1:branch_1',
          label: '分支',
          kind: 'BRANCH',
          depth: 1,
          valid: false,
          reason: '不能将节点移动到自身或子节点内，会形成循环',
          text: '不能移动：不能将节点移动到自身或子节点内，会形成循环',
        },
      ],
      designMoveTargetId: '',
      designMovePreview: null,
      canEditDesign: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })
    const panel = wrapper.find('.design-batch')
    expect(panel.text()).toContain('当前选择没有可移动的目标位置。')
    const move = panel.findAll('button').find((item) => item.text() === '移动所选')
    expect(move.attributes('disabled')).toBeDefined()
  })

  it('流程设计步骤支持 Ctrl/Cmd+Z 撤销与 Ctrl/Cmd+Shift+Z 重做，卸载后移除监听', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: true,
      canUndoDesign: true,
      canRedoDesign: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }))
    expect(holder.current.opening.undoDesign).toHaveBeenCalledTimes(1)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Z', metaKey: true }))
    expect(holder.current.opening.undoDesign).toHaveBeenCalledTimes(2)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, shiftKey: true }))
    expect(holder.current.opening.redoDesign).toHaveBeenCalledTimes(1)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', metaKey: true, shiftKey: true }))
    expect(holder.current.opening.redoDesign).toHaveBeenCalledTimes(2)

    // 非流程设计步骤不拦截快捷键。
    holder.current.opening.state.step = 0
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }))
    expect(holder.current.opening.undoDesign).toHaveBeenCalledTimes(2)
    holder.current.opening.state.step = 2

    wrapper.unmount()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true }))
    expect(holder.current.opening.undoDesign).toHaveBeenCalledTimes(2)
  })

  it('输入框、文本域与 contenteditable 内的 Ctrl/Cmd+Z 不拦截成流程撤销并保留默认行为', async () => {
    holder.current = makeEditor({
      step: 2,
      form: visualForm,
      design: { version: 1, nodes: [] },
      selectedNodeId: '',
      canEditDesign: true,
      canUndoDesign: true,
      canRedoDesign: true,
    })
    holder.editor = holder.current.editor
    const wrapper = await mountTemplateSet({ id: '8' })

    const textarea = document.createElement('textarea')
    const input = document.createElement('input')
    const editable = document.createElement('div')
    editable.setAttribute('contenteditable', 'true')
    const child = document.createElement('span')
    editable.appendChild(child)

    const events = []
    for (const target of [textarea, input, child]) {
      for (const init of [
        { key: 'z', ctrlKey: true },
        { key: 'Z', metaKey: true, shiftKey: true },
      ]) {
        const event = new KeyboardEvent('keydown', { ...init, bubbles: true, cancelable: true })
        target.dispatchEvent(event)
        events.push(event)
      }
    }
    expect(events.every((event) => event.defaultPrevented)).toBe(false)
    expect(holder.current.opening.undoDesign).not.toHaveBeenCalled()
    expect(holder.current.opening.redoDesign).not.toHaveBeenCalled()

    // 未挂载到 DOM 树时仍直接派发到元素：同样按输入目标忽略。
    const detached = document.createElement('textarea')
    const detachedEvent = new KeyboardEvent('keydown', {
      key: 'z',
      ctrlKey: true,
      bubbles: true,
      cancelable: true,
    })
    detached.dispatchEvent(detachedEvent)
    expect(detachedEvent.defaultPrevented).toBe(false)

    wrapper.unmount()
  })
})
