import type {
  ApiClient,
  ApiRequestConfig,
  ApiResponse,
  FormDesignerOption,
  FormRule,
  PageResult,
  BusinessTemplateBindingRecord,
  ProcessTemplateListItem,
  ProcessTemplateRecord,
  ProcessTemplateStartGroup,
  ProcessTemplateVersionItem,
  ProcessTypeRecord,
  PresentedProcessTemplate,
} from '@/types/domain'

const PROCESS_TEMPLATE_API = '/admin/process/processTemplate'

/** 审批模板页的按钮点（ADR 0052/0056，V110 种子；上传与发布是两个独立动作）。 */
export const PROCESS_TEMPLATE_PERMISSIONS = {
  add: 'process:template:add',
  edit: 'process:template:edit',
  remove: 'process:template:remove',
  upload: 'process:template:upload',
  publish: 'process:template:publish',
  simulate: 'process:template:simulate',
} as const

/** 发布前二次确认文案（#524）：发布后模板可供发起，取消不发送写入请求。 */
export const PUBLISH_CONFIRM_MESSAGE = '发布后审批模板将可供发起，确认发布？'

/** 停用模板发布时的确认文案（#568，ADR 0093）：发布与启停独立，发布不会解除停用。 */
export const PUBLISH_DISABLED_CONFIRM_MESSAGE =
  '模板当前为停用状态，发布后仍保持停用、不会接受新申请，确认发布？'

/** 创建新版本（修订）确认文案（#569）：复制当前生效版本，发布前原版本继续服务。 */
export const CREATE_REVISION_CONFIRM_MESSAGE =
  '将复制当前生效版本生成未发布的新版本，原当前生效版本继续服务，确认创建？'

/** 停用确认文案（#568）：停用只暂停新申请，不改变已发布内容与在途审批。 */
export const DISABLE_CONFIRM_MESSAGE =
  '停用后模板将禁止新发起，已发布内容与在途审批不受影响，确认停用？'

/** 启用确认文案（#568）：重新启用仍须核验发布证据与发起资格。 */
export const ENABLE_CONFIRM_MESSAGE =
  '启用后模板将重新接受新申请（仍需通过发起资格核验），确认启用？'

export function canInitiate(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && record.status === 1 && record.availableForInitiation !== false
}

export function canWrite(record: ProcessTemplateRecord | null | undefined): boolean {
  return !!record && record.status !== 1
}

/** 可切换启停：服务端返回模板启停状态的行（新模板/版本行都带 templateEnabled）。 */
export function canToggleEnabled(record: ProcessTemplateRecord | null | undefined): boolean {
  if (!record || record.templateEnabled == null) return false
  return record.templateId != null || (record.id != null && record.id !== '')
}

/** 启停操作按钮文案：停用态显示「启用」，启用态显示「停用」。 */
export function enabledToggleLabel(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false ? '启用' : '停用'
}

export function enabledToggleConfirmMessage(
  record: ProcessTemplateRecord | null | undefined,
): string {
  return record?.templateEnabled === false ? ENABLE_CONFIRM_MESSAGE : DISABLE_CONFIRM_MESSAGE
}

export function enabledToggleSuccessMessage(
  record: ProcessTemplateRecord | null | undefined,
): string {
  return record?.templateEnabled === false ? '模板已启用' : '模板已停用'
}

/** 发布确认文案按启停状态区分：停用模板发布成功也不会自动恢复可发起。 */
export function publishConfirmMessage(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false
    ? PUBLISH_DISABLED_CONFIRM_MESSAGE
    : PUBLISH_CONFIRM_MESSAGE
}

export function publishSuccessMessage(record: ProcessTemplateRecord | null | undefined): string {
  return record?.templateEnabled === false ? '发布成功，模板仍为停用状态' : '发布成功'
}

/**
 * 只有当前生效版本且模板没有未发布版本时，才显示「创建新版本」入口（#569）：
 * 同一模板最多一个未发布版本，已有修订时继续编辑或删除它。
 */
export function canCreateRevision(record: ProcessTemplateRecord | null | undefined): boolean {
  if (!record || record.status !== 1 || record.currentVersion !== true) return false
  if (record.templateId == null || record.id == null || record.id === '') return false
  const versions = Array.isArray(record.versions) ? record.versions : []
  return !versions.some((version) => version.status !== 1)
}

export const PROCESS_SOURCE_OPTIONS = [
  { value: 'VISUAL', label: '可视化设计' },
  { value: 'UPLOAD', label: '流程 zip' },
] as const

export type ProcessSource = (typeof PROCESS_SOURCE_OPTIONS)[number]['value']

const PROCESS_SOURCE_LABELS: Record<string, string> = {
  UPLOAD: '流程 zip',
  VISUAL: '可视化设计',
}

const TEMPLATE_PURPOSE_LABELS: Record<string, string> = {
  GENERAL: '通用审批',
  BUSINESS: '业务单据审批',
  UNKNOWN: '用途待核实',
}

/** 模板用途选项（#567）：创建/确认用途时选择；首次发布后固定。 */
export const TEMPLATE_PURPOSE_OPTIONS = [
  { value: 'GENERAL', label: '通用审批' },
  { value: 'BUSINESS', label: '指定业务单据' },
] as const

/** 可选业务单据类型（与各域 BusinessApprovalCallback.businessType 一致）。 */
export const BUSINESS_TYPE_OPTIONS = [
  { value: 'expense.claim', label: '报销单' },
  { value: 'attendance.leave', label: '请假单' },
  { value: 'attendance.overtime', label: '加班单' },
  { value: 'hr.transfer', label: '调岗单' },
  { value: 'hr.resign', label: '离职单' },
  { value: 'schedule.room_booking', label: '会议室预约' },
] as const

export function processSourceLabel(source: string | undefined): string | undefined {
  if (!source) return undefined
  return PROCESS_SOURCE_LABELS[source] || source
}

export function templatePurposeLabel(record: ProcessTemplateRecord = {}): string | undefined {
  const purpose = record.templatePurpose
  if (!purpose) return undefined
  const label = TEMPLATE_PURPOSE_LABELS[purpose] || purpose
  if (purpose === 'BUSINESS' && record.templateBusinessType) {
    return `${label}（${record.templateBusinessType}）`
  }
  return label
}

export function versionLabel(versionNo: number | undefined): string | undefined {
  return versionNo == null ? undefined : `V${versionNo}`
}

export function presentVersion(record: ProcessTemplateRecord = {}): ProcessTemplateVersionItem {
  return {
    id: record.id || '',
    versionNo: record.versionNo,
    versionLabel: versionLabel(record.versionNo),
    status: record.status,
    statusLabel: record.status === 1 ? '已发布' : '未发布',
    processSource: record.processSource,
    processSourceLabel: processSourceLabel(record.processSource),
    currentVersion: !!record.currentVersion,
    createTime: record.createTime,
  }
}

export function presentListRecord(record: ProcessTemplateRecord = {}): ProcessTemplateListItem {
  const writable = canWrite(record)
  const sourceLabel = processSourceLabel(record.processSource)
  const purposeLabel = templatePurposeLabel(record)
  const versionText = versionLabel(record.versionNo)
  const versions = Array.isArray(record.versions) ? record.versions.map(presentVersion) : undefined

  return {
    id: record.id || '',
    name: record.name,
    iconUrl: record.iconUrl,
    processTypeId: record.processTypeId,
    processTypeName: record.processTypeName,
    formProps: record.formProps || '',
    formOptions: record.formOptions || '',
    processDefinitionKey: record.processDefinitionKey,
    processDefinitionPath: record.processDefinitionPath,
    description: record.description,
    status: record.status,
    statusLabel: record.status === 1 ? '已发布' : '未发布',
    createTime: record.createTime,
    updateTime: record.updateTime,
    canEdit: writable,
    canDelete: writable,
    canPublish: writable,
    ...(canCreateRevision(record) ? { canCreateRevision: true } : {}),
    ...(canToggleEnabled(record) ? { canToggleEnabled: true } : {}),
    ...(record.availableForInitiation == null
      ? {}
      : { availableForInitiation: record.availableForInitiation }),
    ...(record.availabilityMessage ? { availabilityMessage: record.availabilityMessage } : {}),
    ...(record.templateId == null ? {} : { templateId: record.templateId }),
    ...(record.versionNo == null ? {} : { versionNo: record.versionNo }),
    ...(versionText ? { versionLabel: versionText } : {}),
    ...(record.processSource ? { processSource: record.processSource } : {}),
    ...(sourceLabel ? { processSourceLabel: sourceLabel } : {}),
    ...(record.designDefinition == null ? {} : { designDefinition: record.designDefinition }),
    ...(record.templatePurpose ? { templatePurpose: record.templatePurpose } : {}),
    ...(purposeLabel ? { purposeLabel } : {}),
    ...(record.templateBusinessType ? { templateBusinessType: record.templateBusinessType } : {}),
    ...(record.templateEnabled == null ? {} : { templateEnabled: record.templateEnabled }),
    ...(record.templateEnabled == null
      ? {}
      : { templateEnabledLabel: record.templateEnabled ? '启用' : '停用' }),
    ...(record.templateCurrentVersionId == null
      ? {}
      : { templateCurrentVersionId: record.templateCurrentVersionId }),
    ...(record.currentVersion == null ? {} : { currentVersion: record.currentVersion }),
    ...(record.purposeReviewRequired ? { purposeReviewRequired: true } : {}),
    ...(record.purposeReviewMessage ? { purposeReviewMessage: record.purposeReviewMessage } : {}),
    ...(record.purposeLocked == null ? {} : { purposeLocked: record.purposeLocked }),
    ...(versions ? { versions } : {}),
  }
}

export function presentListPage(page: PageResult<ProcessTemplateRecord> = {}) {
  return {
    records: (page.records || []).map(presentListRecord),
    total: page.total || 0,
    pages: page.pages || 0,
  }
}

export function listRequest(page: number, limit: number): ApiRequestConfig {
  return {
    method: 'get',
    url: `${PROCESS_TEMPLATE_API}/${encodeURIComponent(String(page))}/${encodeURIComponent(String(limit))}`,
  }
}

export function emptyForm(): PresentedProcessTemplate {
  return {
    id: '',
    name: '',
    iconUrl: '',
    processTypeId: '',
    formProps: '',
    formOptions: '',
    processDefinitionKey: '',
    processDefinitionPath: '',
    description: '',
    status: 0,
    purpose: 'GENERAL',
    businessType: '',
    versionNo: 1,
    processSource: 'VISUAL',
    designDefinition: '',
  }
}

function parseJson<T>(value: string | undefined, fallback: T): T {
  try {
    return value ? (JSON.parse(value) as T) : fallback
  } catch {
    return fallback
  }
}

export function presentDesignerState(form: ProcessTemplateRecord = {}): {
  rule: FormRule[]
  option: FormDesignerOption
} {
  return {
    rule: parseJson(form.formProps, []),
    option: parseJson(form.formOptions, {}),
  }
}

const ZIP_MIME_TYPES = ['application/zip', 'application/x-zip', 'application/x-zip-compressed']
const MAX_ZIP_BYTES = 2048 * 1024

interface UploadFileCandidate {
  type?: string
  name?: string
  size?: number
}

function isZipFile(file: UploadFileCandidate = {}): boolean {
  return ZIP_MIME_TYPES.includes(file.type || '') || /\.zip$/i.test(file.name || '')
}

export function zipUploadError(file: UploadFileCandidate = {}): string | null {
  if (!isZipFile(file)) {
    return '只能上传 zip 压缩文件'
  }
  if ((file.size || 0) > MAX_ZIP_BYTES) {
    return '文件不能超过 2048kb'
  }
  return null
}

function presentStartGroups(types: ProcessTypeRecord[] = []): ProcessTemplateStartGroup[] {
  return types
    .map((type) => ({
      id: type.id,
      name: type.name,
      templates: (type.processTemplateList || []).filter(canInitiate).map((template) => ({
        id: template.id,
        name: template.name,
        iconUrl: template.iconUrl,
      })),
    }))
    .filter((group) => group.templates.length > 0)
}

export async function publish(
  template: ProcessTemplateRecord,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  if (!canWrite(template)) {
    return Promise.reject(new Error('已发布的审批模板不能再发布'))
  }
  return request({
    method: 'post',
    url: `${PROCESS_TEMPLATE_API}/publish/${encodeURIComponent(String(template.id))}`,
  })
}

export async function createRevision(
  templateId: string | number,
  request: ApiClient,
): Promise<ApiResponse<ProcessTemplateRecord>> {
  return request<ProcessTemplateRecord>({
    method: 'post',
    url: `${PROCESS_TEMPLATE_API}/template/${encodeURIComponent(String(templateId))}/revision`,
  })
}

export async function setTemplatePurpose(
  templateId: string | number,
  data: { purpose: string; businessType: string },
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/purpose/${encodeURIComponent(String(templateId))}`,
    data,
  })
}

export async function setTemplateEnabled(
  templateId: string | number,
  enabled: boolean,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/enabled/${encodeURIComponent(String(templateId))}`,
    data: { enabled },
  })
}

export async function bindBusinessTemplate(
  businessType: string,
  templateId: string | number,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  return request({
    method: 'put',
    url: `${PROCESS_TEMPLATE_API}/businessBindings/${encodeURIComponent(businessType)}`,
    data: { templateId },
  })
}

export async function listBusinessBindings(
  request: ApiClient,
): Promise<BusinessTemplateBindingRecord[]> {
  const response = await request<BusinessTemplateBindingRecord[]>({
    method: 'get',
    url: `${PROCESS_TEMPLATE_API}/businessBindings`,
  })
  return response.data || []
}

export async function removeUnpublished(
  template: ProcessTemplateRecord,
  request: ApiClient,
): Promise<ApiResponse<unknown>> {
  if (!canWrite(template)) {
    return Promise.reject(new Error('已发布的审批模板不能删除'))
  }
  return request({
    method: 'delete',
    url: `${PROCESS_TEMPLATE_API}/remove/${encodeURIComponent(String(template.id))}`,
  })
}

export async function findStartable(request: ApiClient): Promise<ProcessTemplateStartGroup[]> {
  const response = await request<ProcessTypeRecord[]>({
    method: 'get',
    url: '/admin/process/findStartable',
  })
  return presentStartGroups(response.data || [])
}

export const TEMPLATE_ICONS = [
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1t695CFYqK1RjSZLeXXbXppXa-102-102.png', tag: '请假' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1bHOWCSzqK1RjSZFjXXblCFXa-112-112.png', tag: '出差' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1cbCYCPTpK1RjSZKPXXa3UpXa-112-112.png', tag: '机票出差' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1cbCYCPTpK1RjSZKPXXa3UpXa-112-112.png', tag: '机票改签' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '外出' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1Yfa0CG6qK1RjSZFmXXX0PFXa-112-112.png', tag: '补卡申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1Y8PlCNjaK1RjSZKzXXXVwXXa-112-112.png', tag: '加班' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB11X99CNTpK1RjSZFKXXa2wXXa-102-102.png', tag: '居家隔离' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png', tag: '请假' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB13ca1CMDqK1RjSZSyXXaxEVXa-102-102.png', tag: '调岗' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1U9iBCSzqK1RjSZPcXXbTepXa-112-112.png', tag: '离职' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB11pS_CFzqK1RjSZSgXXcpAVXa-102-102.png', tag: '费用申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1t695CFYqK1RjSZLeXXbXppXa-102-102.png', tag: '用章申请' },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB13f_aCQzoK1RjSZFlXXai4VXa-112-112.png', tag: '携章外出' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png',
    tag: '学期内分期',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1_YG.COrpK1RjSZFhXXXSdXXa-102-102.png', tag: '特殊学费' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1Yfa0CG6qK1RjSZFmXXX0PFXa-112-112.png',
    tag: '充值卡申领',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '礼品申领' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1FNG.CMHqK1RjSZFgXXa7JXXa-102-102.png',
    tag: '邮寄快递申请',
  },
  {
    iconUrl:
      'https://gw.alicdn.com/imgextra/i3/O1CN01LLn0YV1LhBXs7T2iO_!!6000000001330-2-tps-120-120.png',
    tag: '合同审批',
  },
  { iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png', tag: '合同借阅' },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png',
    tag: '魔点临时开门权限',
  },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1bHOWCSzqK1RjSZFjXXblCFXa-112-112.png',
    tag: '北京科技园车证审批',
  },
  {
    iconUrl: 'https://gw.alicdn.com/tfs/TB1e76lCOLaK1RjSZFxXXamPFXa-112-112.png',
    tag: '魔点访客提前预约审批',
  },
] as const
