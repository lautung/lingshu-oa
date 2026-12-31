import { describe, expect, it } from 'vitest'
import {
  BUSINESS_TYPE_OPTIONS,
  CREATE_REVISION_CONFIRM_MESSAGE,
  DISABLE_CONFIRM_MESSAGE,
  RESTORE_VERSION_CONFIRM_MESSAGE,
  ENABLE_CONFIRM_MESSAGE,
  PROCESS_TEMPLATE_PERMISSIONS,
  PUBLISH_CONFIRM_MESSAGE,
  TEMPLATE_CONFLICT_MESSAGE,
  canBindBusiness,
  canEditTemplate,
  canOpenSimulation,
  canPublishTemplate,
  canSetPurpose,
  canSimulateTemplate,
  presentPurposeForm,
  presentTemplatePreview,
  submitTemplatePublish,
  templateEnabledLabel,
  templateStatusLabel,
  PUBLISH_DISABLED_CONFIRM_MESSAGE,
  TEMPLATE_PURPOSE_OPTIONS,
  bindBusinessTemplate,
  canCreateRevision,
  canInitiate,
  canRestoreVersion,
  canCancelPublishSchedule,
  canSchedulePublish,
  cancelPublishSchedule,
  canToggleEnabled,
  canWrite,
  createRevision,
  enabledToggleConfirmMessage,
  enabledToggleLabel,
  enabledToggleSuccessMessage,
  findStartable,
  listRequest,
  presentListPage,
  presentListRecord,
  presentVersion,
  presentVersionDetail,
  visualVersionChoices,
  defaultVersionCompareSelection,
  PROCESS_SOURCE_OPTIONS,
  processSourceLabel,
  publish,
  publishConfirmMessage,
  schedulePublish,
  schedulePublishSuccessMessage,
  submitTemplateSchedule,
  publishSuccessMessage,
  removeUnpublished,
  restoreVersion,
  restoreVersionConfirmMessage,
  setTemplateEnabled,
  setTemplatePurpose,
  templatePurposeLabel,
  versionLabel,
} from '@/config/process-template'

describe('审批模板', () => {
  it('declares the 审批模板 button points and publish confirmation copy', () => {
    expect(PROCESS_TEMPLATE_PERMISSIONS).toEqual({
      add: 'process:template:add',
      edit: 'process:template:edit',
      remove: 'process:template:remove',
      upload: 'process:template:upload',
      publish: 'process:template:publish',
      simulate: 'process:template:simulate',
    })
    expect(PUBLISH_CONFIRM_MESSAGE).toContain('确认发布')
  })

  describe('canInitiate / canWrite', () => {
    it('未发布 can be written and cannot be initiated', () => {
      const unpublished = { id: 12, status: 0, name: '病假申请' }

      expect(canWrite(unpublished)).toBe(true)
      expect(canInitiate(unpublished)).toBe(false)
    })

    it('已发布 can be initiated and cannot be written', () => {
      const published = { id: 1, status: 1, name: '请假申请' }

      expect(canInitiate(published)).toBe(true)
      expect(canWrite(published)).toBe(false)
    })

    it('preserves 已发布 while hiding a template that is unavailable for initiation', () => {
      const publishedButUnavailable = {
        id: 19,
        status: 1,
        availableForInitiation: false,
        availabilityMessage: '暂不可发起，需核实原审批内容',
      }

      expect(canInitiate(publishedButUnavailable)).toBe(false)
      expect(canWrite(publishedButUnavailable)).toBe(false)
    })
  })

  describe('presentListPage / listRequest', () => {
    it('lists 未发布 as writable and 已发布 without write actions', () => {
      const page = presentListPage({
        records: [
          {
            id: 1,
            name: '请假申请',
            iconUrl: 'https://example.com/leave.png',
            processTypeName: '请假',
            description: '员工请假',
            status: 0,
            formProps: '[{"type":"input"}]',
            formOptions: '{}',
            createTime: '2026-08-01 10:00:00',
            updateTime: '2026-08-02 11:00:00',
          },
          {
            id: 2,
            name: '加班申请',
            iconUrl: 'https://example.com/overtime.png',
            processTypeName: '加班',
            description: '加班审批',
            status: 1,
            createTime: '2026-08-03 09:00:00',
            updateTime: '2026-08-03 09:00:00',
          },
        ],
        total: 2,
        pages: 1,
      })

      expect(page).toEqual({
        records: [
          {
            id: 1,
            name: '请假申请',
            iconUrl: 'https://example.com/leave.png',
            processTypeName: '请假',
            description: '员工请假',
            status: 0,
            statusLabel: '未发布',
            formProps: '[{"type":"input"}]',
            formOptions: '{}',
            createTime: '2026-08-01 10:00:00',
            updateTime: '2026-08-02 11:00:00',
            canEdit: true,
            canDelete: true,
            canPublish: true,
          },
          {
            id: 2,
            name: '加班申请',
            iconUrl: 'https://example.com/overtime.png',
            processTypeName: '加班',
            description: '加班审批',
            status: 1,
            statusLabel: '已发布',
            formProps: '',
            formOptions: '',
            createTime: '2026-08-03 09:00:00',
            updateTime: '2026-08-03 09:00:00',
            canEdit: false,
            canDelete: false,
            canPublish: false,
          },
        ],
        total: 2,
        pages: 1,
      })
      expect(canWrite(page.records[0])).toBe(true)
      expect(canInitiate(page.records[0])).toBe(false)
      expect(canWrite(page.records[1])).toBe(false)
      expect(canInitiate(page.records[1])).toBe(true)
    })

    it('shows the availability explanation without restoring write actions', () => {
      const page = presentListPage({
        records: [
          {
            id: 19,
            name: '旧请假申请',
            status: 1,
            availableForInitiation: false,
            availabilityMessage: '暂不可发起，需核实原审批内容',
          },
        ],
      })

      expect(page.records[0]).toMatchObject({
        statusLabel: '已发布',
        availabilityMessage: '暂不可发起，需核实原审批内容',
        canEdit: false,
        canDelete: false,
        canPublish: false,
      })
    })

    it('treats a missing payload as an empty page', () => {
      expect(presentListPage()).toEqual({
        records: [],
        total: 0,
        pages: 0,
      })
    })

    it('reads a page of 审批模板 through GET /admin/process/processTemplate/:page/:limit', () => {
      expect(listRequest(2, 5)).toEqual({
        method: 'get',
        url: '/admin/process/processTemplate/2/5',
      })
    })
  })

  describe('publish / removeUnpublished', () => {
    it('publishes 未发布 with POST /admin/process/processTemplate/publish/{id}', async () => {
      const request = async (config) => ({ code: 200, data: config })

      const response = await publish({ id: 3, status: 0, revision: 4 }, request)

      expect(response.data).toEqual({
        method: 'post',
        url: '/admin/process/processTemplate/publish/3',
        data: { revision: 4, releaseNote: '' },
      })
    })

    it('publishes with revision 0 when legacy row has no revision', async () => {
      const request = async (config) => ({ code: 200, data: config })

      const response = await publish({ id: 3, status: 0 }, request)

      expect(response.data.data).toEqual({ revision: 0, releaseNote: '' })
    })

    it('carries confirmed warning codes only when provided', async () => {
      const request = async (config) => ({ code: 200, data: config })

      const response = await publish({ id: 3, status: 0, revision: 4 }, request, [
        'UNCOVERED_BRANCH:cond_1:cond_1_default',
      ])

      expect(response.data.data).toEqual({
        revision: 4,
        releaseNote: '',
        confirmedWarnings: ['UNCOVERED_BRANCH:cond_1:cond_1_default'],
      })
    })

    it('does not publish 已发布', async () => {
      let sent = false
      const request = async () => {
        sent = true
      }

      await expect(publish({ id: 1, status: 1 }, request)).rejects.toThrow(
        '已发布的审批模板不能再发布',
      )
      expect(sent).toBe(false)
    })

    it('does not delete 已发布', async () => {
      let sent = false
      const request = async () => {
        sent = true
      }

      await expect(removeUnpublished({ id: 1, status: 1 }, request)).rejects.toThrow(
        '已发布的审批模板不能删除',
      )
      expect(sent).toBe(false)
    })

    it('encodes 审批模板 path params', async () => {
      const request = async (config) => ({ code: 200, data: config })

      expect((await publish({ id: 't/1', status: 0 }, request)).data.url).toBe(
        '/admin/process/processTemplate/publish/t%2F1',
      )
      expect((await removeUnpublished({ id: 't 1', status: 0 }, request)).data.url).toBe(
        '/admin/process/processTemplate/remove/t%201',
      )
    })
  })

  describe('findStartable', () => {
    it('presents 可发起清单 groups from 审批模板', async () => {
      const request = async () => ({
        data: [
          {
            id: 1,
            name: '请假',
            processTemplateList: [
              { id: 11, name: '事假', iconUrl: 'https://example.com/leave.png', status: 1 },
              { id: 1, name: '请假申请', iconUrl: 'https://example.com/leave2.png', status: 1 },
            ],
          },
        ],
      })

      expect(await findStartable(request)).toEqual([
        {
          id: 1,
          name: '请假',
          templates: [
            { id: 11, name: '事假', iconUrl: 'https://example.com/leave.png' },
            { id: 1, name: '请假申请', iconUrl: 'https://example.com/leave2.png' },
          ],
        },
      ])
    })

    it('omits 审批类型 that have no 已发布 审批模板', async () => {
      const request = async () => ({
        data: [{ id: 2, name: '加班', processTemplateList: [] }],
      })

      expect(await findStartable(request)).toEqual([])
    })

    it('treats a missing payload as no groups', async () => {
      const request = async () => ({})

      expect(await findStartable(request)).toEqual([])
    })

    it('filters published templates that are unavailable for initiation', async () => {
      const request = async () => ({
        data: [
          {
            id: 2,
            name: '请假',
            processTemplateList: [
              { id: 21, name: '正常模板', status: 1 },
              { id: 22, name: '待核实模板', availableForInitiation: false },
            ],
          },
        ],
      })

      expect(await findStartable(request)).toEqual([
        {
          id: 2,
          name: '请假',
          templates: [{ id: 21, name: '正常模板', iconUrl: undefined }],
        },
      ])
    })
  })
})

describe('模板与版本区分（#566）', () => {
  it('labels template version, purpose and process source', () => {
    expect(PROCESS_SOURCE_OPTIONS).toEqual([
      { value: 'VISUAL', label: '可视化设计' },
      { value: 'UPLOAD', label: '流程 zip' },
    ])
    expect(versionLabel(1)).toBe('V1')
    expect(versionLabel(undefined)).toBeUndefined()
    expect(processSourceLabel('UPLOAD')).toBe('流程 zip')
    expect(processSourceLabel('VISUAL')).toBe('可视化设计')
    expect(templatePurposeLabel({ templatePurpose: 'GENERAL' })).toBe('通用审批')
    expect(templatePurposeLabel({ templatePurpose: 'UNKNOWN' })).toBe('用途待核实')
    expect(
      templatePurposeLabel({ templatePurpose: 'BUSINESS', templateBusinessType: 'expense.claim' }),
    ).toBe('业务单据审批（expense.claim）')
  })

  it('projects template layer fields and versions on list rows', () => {
    const row = presentListPage({
      records: [
        {
          id: 11,
          name: '旧请假模板',
          status: 1,
          templateId: 7,
          versionNo: 1,
          processSource: 'UPLOAD',
          templatePurpose: 'UNKNOWN',
          templateEnabled: true,
          currentVersion: true,
          purposeReviewRequired: true,
          purposeReviewMessage: '模板用途或版本关系无法确认，请核实',
          versions: [
            { id: 11, versionNo: 1, status: 1, processSource: 'UPLOAD', currentVersion: true },
          ],
        },
      ],
    }).records[0]

    expect(row).toMatchObject({
      templateId: 7,
      versionNo: 1,
      versionLabel: 'V1',
      processSourceLabel: '流程 zip',
      purposeLabel: '用途待核实',
      templateEnabledLabel: '启用',
      currentVersion: true,
      purposeReviewRequired: true,
      purposeReviewMessage: '模板用途或版本关系无法确认，请核实',
    })
    expect(row.versions).toEqual([
      {
        id: 11,
        versionNo: 1,
        versionLabel: 'V1',
        status: 1,
        statusLabel: '已发布',
        versionStateLabel: '当前生效',
        processSource: 'UPLOAD',
        processSourceLabel: '流程 zip',
        currentVersion: true,
        createTime: undefined,
        formProps: undefined,
        formOptions: undefined,
        designDefinition: undefined,
        approverRules: [],
      },
    ])
  })

  it('exposes purpose choices and purpose/binding write requests', async () => {
    expect(TEMPLATE_PURPOSE_OPTIONS.map((item) => item.value)).toEqual(['GENERAL', 'BUSINESS'])
    expect(BUSINESS_TYPE_OPTIONS.map((item) => item.value)).toContain('expense.claim')
    const calls = []
    const request = (config) => {
      calls.push(config)
      return Promise.resolve({ code: 200, data: null })
    }
    await setTemplatePurpose(7, { purpose: 'BUSINESS', businessType: 'expense.claim' }, request)
    await bindBusinessTemplate('expense.claim', 7, request)
    expect(calls[0]).toEqual({
      method: 'put',
      url: '/admin/process/processTemplate/purpose/7',
      data: { purpose: 'BUSINESS', businessType: 'expense.claim' },
    })
    expect(calls[1]).toEqual({
      method: 'put',
      url: '/admin/process/processTemplate/businessBindings/expense.claim',
      data: { templateId: 7 },
    })
  })

  it('offers 创建新版本 only for the current published version with no unpublished revision', async () => {
    expect(CREATE_REVISION_CONFIRM_MESSAGE).toContain('确认创建')
    const currentPublished = {
      id: 11,
      status: 1,
      templateId: 7,
      currentVersion: true,
      versions: [{ id: 11, status: 1 }],
    }
    expect(canCreateRevision(currentPublished)).toBe(true)
    expect(canCreateRevision({ ...currentPublished, status: 0 })).toBe(false)
    expect(canCreateRevision({ ...currentPublished, currentVersion: false })).toBe(false)
    expect(canCreateRevision({ ...currentPublished, templateId: undefined })).toBe(false)
    expect(
      canCreateRevision({
        ...currentPublished,
        versions: [
          { id: 11, status: 1 },
          { id: 12, status: 0 },
        ],
      }),
    ).toBe(false)

    const row = presentListPage({
      records: [
        currentPublished,
        {
          id: 12,
          status: 0,
          templateId: 7,
          currentVersion: false,
          versions: [
            { id: 11, status: 1 },
            { id: 12, status: 0 },
          ],
        },
      ],
    }).records
    expect(row[0].canCreateRevision).toBe(true)
    expect(row[1].canCreateRevision).toBeUndefined()

    const calls = []
    const request = (config) => {
      calls.push(config)
      return Promise.resolve({ code: 200, data: { id: 12, versionNo: 2, status: 0 } })
    }
    const response = await createRevision(7, request)
    expect(calls[0]).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/template/7/revision',
    })
    expect(response.data).toMatchObject({ id: 12, versionNo: 2, status: 0 })
  })

  it('presents a single version row without inventing template fields', () => {
    const version = presentVersion({
      id: 5,
      versionNo: 2,
      status: 0,
      processSource: 'VISUAL',
      currentVersion: false,
    })
    expect(version).toMatchObject({
      versionLabel: 'V2',
      statusLabel: '未发布',
      versionStateLabel: '未发布',
      processSourceLabel: '可视化设计',
      currentVersion: false,
    })
  })
})

describe('历史版本查看与恢复（#570）', () => {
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
        branches: [{ id: 'branch_1', name: '大额', groups: [], nodes: [] }],
        defaultBranch: { id: 'cond_1_default', name: '默认分支', nodes: [] },
        position: { x: 0, y: 100 },
      },
    ],
  })

  it('labels 当前生效 / 历史已发布 / 未发布 and projects restore source', () => {
    const template = {
      id: 11,
      templateId: 7,
      status: 1,
      currentVersion: true,
      versionNo: 3,
      versions: [
        { id: 9, versionNo: 1, status: 1, currentVersion: false },
        { id: 10, versionNo: 2, status: 1, currentVersion: false },
        { id: 11, versionNo: 3, status: 1, currentVersion: true },
      ],
    }
    const restored = presentVersion({
      id: 12,
      versionNo: 4,
      status: 0,
      currentVersion: false,
      formProps: '[{"field":"reason","title":"事由"}]',
      formOptions: '{"form":{"labelWidth":"120px"}}',
      designDefinition: design,
      approverRules: [{ taskDefinitionKey: 'node_1', sourceType: 'ROLE', targetId: 821 }],
      restoredFromVersionId: 10,
      restoredFromVersionNo: 2,
    })
    expect(restored).toMatchObject({
      versionLabel: 'V4',
      versionStateLabel: '未发布',
      restoredFromVersionId: 10,
      restoredFromVersionNo: 2,
      restoredFromVersionLabel: '恢复自 V2',
      formProps: '[{"field":"reason","title":"事由"}]',
      formOptions: '{"form":{"labelWidth":"120px"}}',
      designDefinition: design,
      approverRules: [{ taskDefinitionKey: 'node_1', sourceType: 'ROLE', targetId: 821 }],
    })
    expect(
      presentVersion({ id: 9, versionNo: 1, status: 1, currentVersion: false }).versionStateLabel,
    ).toBe('历史已发布')
    expect(presentVersion(template.versions[2]).versionStateLabel).toBe('当前生效')

    const row = presentListPage({
      records: [template],
    }).records[0]
    expect(row.versions.map((version) => version.versionStateLabel)).toEqual([
      '历史已发布',
      '历史已发布',
      '当前生效',
    ])
    const restoredRow = presentListPage({
      records: [
        {
          id: 12,
          templateId: 7,
          status: 0,
          currentVersion: false,
          versionNo: 4,
          restoredFromVersionId: 10,
          restoredFromVersionNo: 2,
        },
      ],
    }).records[0]
    expect(restoredRow.restoredFromVersionLabel).toBe('恢复自 V2')
  })

  it('offers restore only for historical published versions without an unpublished draft', () => {
    expect(RESTORE_VERSION_CONFIRM_MESSAGE).toContain('确认恢复')
    expect(restoreVersionConfirmMessage({ versionLabel: 'V2' })).toContain('V2')
    expect(restoreVersionConfirmMessage({})).toBe(RESTORE_VERSION_CONFIRM_MESSAGE)

    const template = {
      id: 11,
      templateId: 7,
      status: 1,
      currentVersion: true,
      versionNo: 3,
      versions: [
        { id: 9, versionNo: 1, status: 1, currentVersion: false },
        { id: 10, versionNo: 2, status: 1, currentVersion: false },
        { id: 11, versionNo: 3, status: 1, currentVersion: true },
      ],
    }
    expect(canRestoreVersion(template, template.versions[1])).toBe(true)
    expect(canRestoreVersion(template, template.versions[2])).toBe(false)
    expect(canRestoreVersion(template, { id: 13, status: 0, currentVersion: false })).toBe(false)
    expect(
      canRestoreVersion(
        {
          ...template,
          versions: [
            ...template.versions,
            { id: 13, versionNo: 4, status: 0, currentVersion: false },
          ],
        },
        template.versions[1],
      ),
    ).toBe(false)
    expect(
      canRestoreVersion({ ...template, templateId: undefined, id: '' }, template.versions[1]),
    ).toBe(false)

    const calls = []
    const request = (config) => {
      calls.push(config)
      return Promise.resolve({ code: 200, data: { id: 13, versionNo: 4, status: 0 } })
    }
    return restoreVersion(7, 10, request).then((response) => {
      expect(calls[0]).toEqual({
        method: 'post',
        url: '/admin/process/processTemplate/template/7/restore/10',
      })
      expect(response.data).toMatchObject({ id: 13, versionNo: 4, status: 0 })
    })
  })

  it('projects version form, steps and approver rules for visual and upload versions', () => {
    const visual = presentVersionDetail({
      id: 10,
      versionNo: 2,
      status: 1,
      currentVersion: false,
      processSource: 'VISUAL',
      formProps: '[{"field":"amount","title":"报销金额"}]',
      formOptions: '{"form":{"labelWidth":"120px"}}',
      designDefinition: design,
      restoredFromVersionNo: 2,
    })
    expect(visual).toMatchObject({
      versionLabel: 'V2',
      versionStateLabel: '历史已发布',
      processSourceLabel: '可视化设计',
      restoredFromVersionLabel: '恢复自 V2',
      formRule: [{ field: 'amount', title: '报销金额' }],
      formOption: { form: { labelWidth: '120px' }, submitBtn: false, resetBtn: false },
    })
    expect(visual.steps).toEqual([
      {
        key: 'node_1',
        name: '部门负责人审批',
        kindLabel: '审批节点',
        approverLabel: '部门负责人（按发起人所在部门解析）',
      },
      { key: 'cond_1', name: '金额分流', kindLabel: '条件分支', approverLabel: '1 条分支' },
    ])
    expect(visual.approverRules).toEqual([
      {
        nodeKey: 'node_1',
        nodeName: '部门负责人审批',
        sourceLabel: '部门负责人',
        targetLabel: '按发起人所在部门解析',
      },
    ])

    const upload = presentVersionDetail({
      id: 9,
      versionNo: 1,
      status: 1,
      currentVersion: false,
      processSource: 'UPLOAD',
      formProps: '[]',
      formOptions: '{}',
      approverRules: [
        { taskDefinitionKey: 'approval', sourceType: 'ROLE', targetId: 821 },
        { taskDefinitionKey: 'finance', sourceType: 'POST', targetId: 811 },
      ],
    })
    expect(upload.formRule).toEqual([])
    expect(upload.steps).toEqual([
      {
        key: 'approval',
        name: 'approval',
        kindLabel: '审批节点',
        approverLabel: '角色（#821）',
      },
      {
        key: 'finance',
        name: 'finance',
        kindLabel: '审批节点',
        approverLabel: '岗位（#811）',
      },
    ])
    expect(upload.approverRules).toEqual([
      { nodeKey: 'approval', nodeName: 'approval', sourceLabel: '角色', targetLabel: '#821' },
      { nodeKey: 'finance', nodeName: 'finance', sourceLabel: '岗位', targetLabel: '#811' },
    ])

    const broken = presentVersionDetail({
      processSource: 'VISUAL',
      designDefinition: '{broken',
      formProps: 'not-json',
      formOptions: 'not-json',
    })
    expect(broken.steps).toEqual([])
    expect(broken.formRule).toEqual([])
    expect(broken.formOption).toMatchObject({ submitBtn: false, resetBtn: false })
  })
})

describe('模板启停（#568）', () => {
  it('projects 停用 state and toggle affordance on list rows', () => {
    const row = presentListPage({
      records: [
        {
          id: 11,
          name: '停用请假模板',
          status: 1,
          templateId: 7,
          templateEnabled: false,
          currentVersion: true,
          availableForInitiation: false,
          availabilityMessage: '审批模板已停用，暂不可发起',
        },
      ],
    }).records[0]

    expect(row).toMatchObject({
      templateEnabled: false,
      templateEnabledLabel: '停用',
      canToggleEnabled: true,
      availabilityMessage: '审批模板已停用，暂不可发起',
    })
    expect(canToggleEnabled(row)).toBe(true)
    expect(canToggleEnabled({ id: 11, status: 1, templateEnabled: false })).toBe(true)
    expect(canToggleEnabled({ id: 11, status: 1 })).toBe(false)
    expect(enabledToggleLabel(row)).toBe('启用')
    expect(enabledToggleLabel({ templateEnabled: true })).toBe('停用')
    expect(enabledToggleConfirmMessage(row)).toBe(ENABLE_CONFIRM_MESSAGE)
    expect(enabledToggleConfirmMessage({ templateEnabled: true })).toBe(DISABLE_CONFIRM_MESSAGE)
    expect(enabledToggleSuccessMessage(row)).toBe('模板已启用')
    expect(enabledToggleSuccessMessage({ templateEnabled: true })).toBe('模板已停用')
    expect(ENABLE_CONFIRM_MESSAGE).toContain('确认启用')
    expect(DISABLE_CONFIRM_MESSAGE).toContain('确认停用')
  })

  it('sends 启停 toggle through PUT /enabled/{templateId}', async () => {
    const calls = []
    const request = (config) => {
      calls.push(config)
      return Promise.resolve({ code: 200, data: { enabled: false } })
    }

    await setTemplateEnabled(7, false, request)
    await setTemplateEnabled('t/1', true, request)

    expect(calls[0]).toEqual({
      method: 'put',
      url: '/admin/process/processTemplate/enabled/7',
      data: { enabled: false },
    })
    expect(calls[1]).toEqual({
      method: 'put',
      url: '/admin/process/processTemplate/enabled/t%2F1',
      data: { enabled: true },
    })
  })

  it('warns that publishing a disabled template keeps it disabled', () => {
    expect(publishConfirmMessage({ templateEnabled: true })).toBe(PUBLISH_CONFIRM_MESSAGE)
    expect(publishConfirmMessage({})).toBe(PUBLISH_CONFIRM_MESSAGE)
    expect(publishConfirmMessage({ templateEnabled: false })).toBe(PUBLISH_DISABLED_CONFIRM_MESSAGE)
    expect(PUBLISH_DISABLED_CONFIRM_MESSAGE).toContain('确认发布')
    expect(PUBLISH_DISABLED_CONFIRM_MESSAGE).toContain('仍保持停用')
    expect(publishSuccessMessage({ templateEnabled: true })).toBe('发布成功')
    expect(publishSuccessMessage({ templateEnabled: false })).toBe('发布成功，模板仍为停用状态')
  })
})

describe('模板列表投影与发布流程（review #587）', () => {
  it('derives purpose/business affordances from the template projection', () => {
    expect(canSetPurpose({ purposeLocked: false })).toBe(true)
    expect(canSetPurpose({ purposeLocked: true, purposeReviewRequired: true })).toBe(true)
    expect(canSetPurpose({ purposeLocked: true })).toBe(false)
    expect(canSetPurpose(null)).toBe(false)

    expect(canBindBusiness({ templatePurpose: 'BUSINESS', currentVersion: true })).toBe(true)
    expect(canBindBusiness({ templatePurpose: 'BUSINESS', currentVersion: false })).toBe(false)
    expect(canBindBusiness({ templatePurpose: 'GENERAL', currentVersion: true })).toBe(false)
  })

  it('projects template status, enabled state and preview labels', () => {
    expect(templateStatusLabel(1)).toBe('已发布')
    expect(templateStatusLabel(0)).toBe('未发布')
    expect(templateEnabledLabel({ templateEnabled: true })).toBe('启用')
    expect(templateEnabledLabel({ templateEnabled: false })).toBe('停用')
    expect(templateEnabledLabel({})).toBeUndefined()

    const preview = presentTemplatePreview({
      id: 13,
      templateId: 7,
      name: '预览模板',
      status: 1,
      versionNo: 3,
      templateEnabled: false,
      templatePurpose: 'BUSINESS',
      templateBusinessType: 'expense.claim',
      versions: [
        { id: 11, versionNo: 1, status: 1, currentVersion: false },
        { id: 12, versionNo: 2, status: 0, currentVersion: false },
        { id: 13, versionNo: 3, status: 1, currentVersion: true },
      ],
    })
    expect(preview.versions.map((version) => version.versionLabel)).toEqual(['V1', 'V2', 'V3'])
    expect(preview.purposeLabel).toBe('业务单据审批（expense.claim）')
    expect(preview.enabledLabel).toBe('停用')
    expect(preview.currentVersionLabel).toBe('V3')
    expect(preview.unpublishedVersionLabel).toBe('V2')
    expect(preview.initialVersion?.id).toBe(13)

    const legacy = presentTemplatePreview({
      id: 5,
      status: 0,
      versionNo: 2,
      templatePurpose: 'GENERAL',
    })
    expect(legacy.versions).toHaveLength(1)
    expect(legacy.currentVersionLabel).toBe('—')
    expect(legacy.unpublishedVersionLabel).toBe('V2')
    expect(legacy.enabledLabel).toBe('—')
    expect(legacy.initialVersion?.id).toBe(5)
  })

  it('maps the purpose dialog form and simulation permission from the domain module', () => {
    expect(
      presentPurposeForm({
        id: 5,
        templateId: 7,
        templatePurpose: 'BUSINESS',
        templateBusinessType: 'expense.claim',
        purposeLocked: true,
      }),
    ).toEqual({
      templateId: 7,
      purpose: 'BUSINESS',
      businessType: 'expense.claim',
      locked: true,
    })
    expect(presentPurposeForm({ id: 5, purposeLocked: false })).toEqual({
      templateId: 5,
      purpose: '',
      businessType: '',
      locked: false,
    })
    expect(canSimulateTemplate(['process:template:simulate'])).toBe(true)
    expect(canSimulateTemplate(['process:template:edit'])).toBe(false)
    expect(canSimulateTemplate(undefined)).toBe(false)
  })

  it('decides simulation entry and editor capabilities from permissions and version state', () => {
    expect(canOpenSimulation({ id: 5, status: 0, processSource: 'VISUAL' })).toBe(true)
    expect(canOpenSimulation({ id: 5, status: 1, processSource: 'VISUAL' })).toBe(false)
    expect(canOpenSimulation({ id: 5, status: 0, processSource: 'UPLOAD' })).toBe(false)
    expect(canOpenSimulation({ id: '', status: 0, processSource: 'VISUAL' })).toBe(false)
    expect(canOpenSimulation(null)).toBe(false)

    expect(canEditTemplate(['process:template:simulate'], 8)).toBe(false)
    expect(canEditTemplate(['process:template:publish'], 8)).toBe(false)
    expect(canEditTemplate(['process:template:edit'], 8)).toBe(true)
    expect(canEditTemplate(['process:template:upload'], 8)).toBe(true)
    expect(canEditTemplate(['process:template:add'], 8)).toBe(false)
    expect(canEditTemplate(['process:template:add'], undefined)).toBe(true)
    expect(canEditTemplate(['process:template:edit'], undefined)).toBe(false)
    expect(canEditTemplate(undefined, 8)).toBe(false)

    expect(canPublishTemplate(['process:template:publish'])).toBe(true)
    expect(canPublishTemplate(['process:template:simulate'])).toBe(false)
    expect(canPublishTemplate(undefined)).toBe(false)
  })

  it('submits a release note publish and classifies failure/conflict without duplicating handling', async () => {
    const calls = []
    const okRequest = (config) => {
      calls.push(config)
      return Promise.resolve({ code: 200, message: '成功' })
    }
    const published = await submitTemplatePublish(
      { id: 5, status: 0, revision: 2 },
      ' 调整制度 ',
      okRequest,
    )
    expect(published).toEqual({ ok: true, message: '发布成功', conflict: false })
    expect(calls[0]).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/publish/5',
      data: { revision: 2, releaseNote: '调整制度' },
    })

    const blank = await submitTemplatePublish({ id: 5, status: 0 }, '  ', okRequest)
    expect(blank.ok).toBe(false)
    expect(blank.message).toBe('发布说明不能为空')

    const conflict = await submitTemplatePublish(
      { id: 5, status: 0, revision: 2 },
      '调整制度',
      () => Promise.reject(new Error(TEMPLATE_CONFLICT_MESSAGE)),
    )
    expect(conflict).toEqual({ ok: false, message: TEMPLATE_CONFLICT_MESSAGE, conflict: true })

    const failed = await submitTemplatePublish({ id: 5, status: 0, revision: 2 }, '调整制度', () =>
      Promise.resolve({ code: 201, message: '审批节点缺少审批人来源' }),
    )
    expect(failed).toEqual({ ok: false, message: '审批节点缺少审批人来源', conflict: false })

    const disabled = await submitTemplatePublish(
      { id: 5, status: 0, revision: 2, templateEnabled: false },
      '调整制度',
      okRequest,
    )
    expect(disabled.message).toBe('发布成功，模板仍为停用状态')
  })
})

describe('预约发布（#604）', () => {
  it('locks edit/delete/publish on list rows while a schedule is pending and reminds on failure', () => {
    const pending = presentListRecord({
      id: 8,
      name: '预约模板',
      status: 0,
      templateId: 3,
      revision: 1,
      publishSchedule: { id: 4, status: 'PENDING', scheduledAt: '2027-01-01T12:00:00' },
    })
    expect(pending.canEdit).toBe(false)
    expect(pending.canDelete).toBe(false)
    expect(pending.canPublish).toBe(false)
    expect(pending.canCancelSchedule).toBe(true)
    expect(pending.publishSchedule).toMatchObject({ id: 4, status: 'PENDING' })
    expect(canSchedulePublish({ id: 8, status: 0, publishSchedule: { status: 'PENDING' } })).toBe(
      false,
    )
    expect(
      canCancelPublishSchedule({ id: 8, status: 0, publishSchedule: { status: 'PENDING' } }),
    ).toBe(true)

    const failed = presentListRecord({
      id: 8,
      name: '预约模板',
      status: 0,
      templateId: 3,
      revision: 1,
      publishSchedule: {
        id: 4,
        status: 'FAILED',
        failureReason: '指定人员不存在或已停用',
        scheduledAt: '2027-01-01T12:00:00',
      },
    })
    expect(failed.canEdit).toBe(true)
    expect(failed.canDelete).toBe(true)
    expect(failed.canPublish).toBe(true)
    expect(failed.canCancelSchedule).toBeUndefined()
    expect(failed.publishSchedule?.failureReason).toBe('指定人员不存在或已停用')
    expect(canSchedulePublish({ id: 8, status: 0, publishSchedule: { status: 'FAILED' } })).toBe(
      true,
    )
  })

  it('sends schedule and cancel requests and validates schedule submission', async () => {
    const calls = []
    const request = async (config) => {
      calls.push(config)
      return { code: 200, data: {} }
    }
    const template = { id: 8, status: 0, revision: 2, templateEnabled: true }
    await schedulePublish(template, '2027-01-01T12:00', request, ['WARN'], '制度切换')
    expect(calls[0]).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/schedule/8',
      data: {
        scheduledAt: '2027-01-01T12:00:00',
        revision: 2,
        releaseNote: '制度切换',
        confirmedWarnings: ['WARN'],
      },
    })
    await cancelPublishSchedule(8, request)
    expect(calls[1]).toEqual({
      method: 'post',
      url: '/admin/process/processTemplate/schedule/8/cancel',
    })
    await expect(
      schedulePublish({ id: 8, status: 1 }, '2027-01-01T12:00', request),
    ).rejects.toThrow('已发布的审批模板不能预约发布')
    expect(schedulePublishSuccessMessage({ templateEnabled: false })).toContain('保持停用')
  })

  it('normalizes schedule submission outcome for validation, conflict and success', async () => {
    const request = async () => ({ code: 200, data: {} })
    const template = { id: 8, status: 0, revision: 2, templateEnabled: true }
    const missingNote = await submitTemplateSchedule(template, '2099-01-01T12:00', ' ', request)
    expect(missingNote).toEqual({ ok: false, message: '发布说明不能为空', conflict: false })
    const past = await submitTemplateSchedule(template, '2000-01-01T12:00', '说明', request)
    expect(past.ok).toBe(false)
    expect(past.message).toBe('预约发布时间必须晚于当前时间')
    const locked = await submitTemplateSchedule(
      { ...template, publishSchedule: { status: 'PENDING' } },
      '2099-01-01T12:00',
      '说明',
      request,
    )
    expect(locked).toEqual({
      ok: false,
      message: '模板已预约发布，请先取消原预约',
      conflict: false,
    })
    const ok = await submitTemplateSchedule(template, '2099-01-01T12:00', '说明', request)
    expect(ok.ok).toBe(true)
    expect(ok.message).toContain('已预约发布')
  })
})

describe('任意两个可视化版本对比选择（#606）', () => {
  const versions = [
    { id: 11, versionNo: 1, status: 1, currentVersion: false, processSource: 'UPLOAD' },
    { id: 12, versionNo: 2, status: 1, currentVersion: true, processSource: 'VISUAL' },
    { id: 13, versionNo: 3, status: 0, currentVersion: false, processSource: 'VISUAL' },
    { id: 14, versionNo: 4, status: 1, currentVersion: false, processSource: 'UPLOAD' },
  ]

  it('offers only visual versions and defaults current as baseline, latest other as candidate', () => {
    const choices = visualVersionChoices(versions)
    expect(choices.map((version) => version.id)).toEqual([12, 13])
    expect(visualVersionChoices(null)).toEqual([])

    expect(defaultVersionCompareSelection(versions)).toEqual({
      baselineVersionId: '12',
      candidateVersionId: '13',
    })
    // 没有当前生效标记时以最早版本为基线；只有一个可视化版本时两边都指向它。
    expect(
      defaultVersionCompareSelection([
        { id: 21, versionNo: 1, processSource: 'VISUAL' },
        { id: 22, versionNo: 2, processSource: 'VISUAL' },
      ]),
    ).toEqual({ baselineVersionId: '21', candidateVersionId: '22' })
    expect(
      defaultVersionCompareSelection([{ id: 31, versionNo: 1, processSource: 'VISUAL' }]),
    ).toEqual({ baselineVersionId: '31', candidateVersionId: '31' })
    expect(defaultVersionCompareSelection([{ id: 41, processSource: 'UPLOAD' }])).toEqual({
      baselineVersionId: '',
      candidateVersionId: '',
    })
  })
})
