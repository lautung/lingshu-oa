export type EntityId = string | number

export interface ApiResponse<TData> {
  code: number
  data: TData
  message?: string
}

export interface PageResult<TRecord> {
  records?: TRecord[]
  total?: number
  pages?: number
}

export interface ApiRequestConfig {
  method: 'get' | 'post' | 'put' | 'delete'
  url: string
  data?: unknown
  params?: Record<string, string | number | boolean | null | undefined>
  /** 二进制读（公告图片）：响应体不是业务信封，由 request 模块直通 Blob。 */
  responseType?: 'blob'
}

export interface ApiClient {
  <TData = unknown>(config: ApiRequestConfig): Promise<ApiResponse<TData>>
}

export interface MenuNode {
  id?: EntityId
  parentId?: EntityId
  name?: string
  parentName?: string
  title?: string
  type?: number
  path?: string
  component?: string
  perms?: string
  icon?: string
  sortValue?: number
  status?: number
  hidden?: boolean
  select?: boolean
  isSelect?: boolean
  meta?: { title?: string }
  children?: MenuNode[]
}

/** /info 下发的后台菜单条目：path 是绝对路径，parentPath 只用于展示层级。 */
export interface BackofficeMenuEntry {
  path: string
  parentPath?: string | null
  title: string
  type: number
  hidden?: boolean
  sort?: number | null
  icon?: string | null
}

export interface SidebarItem {
  path: string
  title: string
  icon?: string | null
  children?: SidebarItem[]
}

export interface SidebarGroup {
  key: 'work' | 'config'
  title: string
  collapsed: boolean
  hint: string | null
  items: SidebarItem[]
}

export interface MenuForm extends MenuNode {
  id: EntityId | ''
  parentId: EntityId
  parentName: string
  name: string
  type: number
  path: string
  component: string
  perms: string
  icon: string
  sortValue: number
  status: number
}

export interface ProcessTypeRecord {
  id?: EntityId | ''
  name?: string
  description?: string
  createTime?: string
  updateTime?: string
  processTemplateList?: ProcessTemplateRecord[]
}

export interface ProcessTemplateRecord {
  id?: EntityId | ''
  name?: string
  iconUrl?: string
  processTypeId?: EntityId | ''
  processTypeName?: string
  formProps?: string
  formOptions?: string
  processDefinitionKey?: string
  processDefinitionPath?: string
  description?: string
  status?: number
  availableForInitiation?: boolean
  availabilityMessage?: string
  createTime?: string
  updateTime?: string
  templateId?: EntityId
  versionNo?: number
  processSource?: string
  designDefinition?: string
  templatePurpose?: string
  templateBusinessType?: string
  templateEnabled?: boolean
  templateCurrentVersionId?: EntityId
  currentVersion?: boolean
  purposeReviewRequired?: boolean
  purposeReviewMessage?: string
  purposeLocked?: boolean
  restoredFromVersionId?: EntityId
  restoredFromVersionNo?: number
  revision?: number
  approverRules?: ProcessApproverRuleRecord[]
  publishSchedule?: ProcessTemplatePublishScheduleRecord
  versions?: ProcessTemplateRecord[]
}

/** 审批模板预约发布（#604）：待执行锁定版本，失败记录原因并后台提醒，取消后解除锁定。 */
export interface ProcessTemplatePublishScheduleRecord {
  id?: EntityId
  templateId?: EntityId
  versionId?: EntityId
  status?: string
  scheduledAt?: string
  operatorId?: EntityId
  releaseNote?: string
  executedAt?: string
  failureReason?: string
  createTime?: string
  updateTime?: string
}

/** 某版本的审批人规则（历史版本查看用，#570）。 */
export interface ProcessApproverRuleRecord {
  id?: EntityId
  taskDefinitionKey?: string
  sourceType?: string
  targetId?: EntityId | ''
}

export interface BusinessTemplateBindingRecord {
  businessType: string
  templateId?: EntityId
  templateName?: string
  currentVersionId?: EntityId
  enabled?: boolean
}

export interface ProcessTemplateVersionItem {
  id: EntityId | ''
  versionNo?: number
  versionLabel?: string
  status?: number
  statusLabel: string
  versionStateLabel: string
  processSource?: string
  processSourceLabel?: string
  currentVersion: boolean
  createTime?: string
  formProps?: string
  formOptions?: string
  designDefinition?: string
  approverRules?: ProcessApproverRuleRecord[]
  restoredFromVersionId?: EntityId
  restoredFromVersionNo?: number
  restoredFromVersionLabel?: string
  publishSchedule?: ProcessTemplatePublishScheduleRecord
}

/** 历史版本详情投影（表单/步骤/审批人规则，#570）。 */
export interface ProcessTemplateVersionStep {
  key: string
  name: string
  kindLabel: string
  approverLabel: string
}

export interface ProcessTemplateVersionRule {
  nodeKey: string
  nodeName?: string
  sourceLabel: string
  targetLabel: string
}

export interface ProcessTemplateVersionDetail {
  versionLabel?: string
  versionStateLabel: string
  processSourceLabel?: string
  restoredFromVersionLabel?: string
  formRule: FormRule[]
  formOption: FormDesignerOption
  steps: ProcessTemplateVersionStep[]
  approverRules: ProcessTemplateVersionRule[]
}

export interface PresentedProcessTemplate extends ProcessTemplateRecord {
  id: EntityId | ''
  name: string
  iconUrl: string
  processTypeId: EntityId | ''
  formProps: string
  formOptions: string
  processDefinitionKey: string
  processDefinitionPath: string
  description: string
  status: number
  purpose: string
  businessType: string
  processSource: 'UPLOAD' | 'VISUAL'
  designDefinition: string
  revision: number
  restoredFromVersionId?: EntityId
  restoredFromVersionNo?: number
}

export interface ProcessTemplateListItem extends ProcessTemplateRecord {
  id: EntityId | ''
  statusLabel: string
  canEdit: boolean
  canDelete: boolean
  canPublish: boolean
  canCancelSchedule?: boolean
  canCreateRevision?: boolean
  canToggleEnabled?: boolean
  restoredFromVersionLabel?: string
  versionLabel?: string
  processSourceLabel?: string
  purposeLabel?: string
  templateEnabledLabel?: string
  versions?: ProcessTemplateVersionItem[]
}

export interface ProcessTemplateStartGroup {
  id?: EntityId
  name?: string
  templates: Array<Pick<ProcessTemplateRecord, 'id' | 'name' | 'iconUrl'>>
}

export interface RoleRecord {
  id?: EntityId | ''
  roleName?: string
  roleCode?: string
  dataScope?: number
  deptIds?: EntityId[]
  createTime?: string
}

/** 角色成员/候选行（#256）：角色页双列表只用这几个字段。 */
export interface RoleUserRecord {
  id?: EntityId
  username?: string
  name?: string
  phone?: string
  assigned?: boolean
}

export interface RoleListItem extends RoleRecord {
  id: EntityId
}

export interface RoleForm {
  id: EntityId | ''
  roleName: string
  roleCode: string
  dataScope: number
  deptIds: EntityId[]
}

export interface DeptOption {
  id: EntityId
  name: string
  parentId?: EntityId
}

/** 部门维护行（#247/#286）：ancestors 是服务端算好的含自身包裹逗号路径，负责人是启用用户的引用。 */
export interface DeptRecord {
  id?: EntityId | ''
  parentId?: EntityId
  ancestors?: string
  name?: string
  leaderUserId?: EntityId | null
  sortValue?: number
  status?: number
  createTime?: string
  children?: DeptRecord[]
}

export interface DeptTreeNode extends DeptRecord {
  children: DeptTreeNode[]
}

/** 用户页的只读部门节点（#249）：左树 prepend「全部」（id=0），表单树按 status 置 disabled。 */
export interface DeptSelectNode extends DeptTreeNode {
  disabled?: boolean
}

export interface DeptForm {
  id: EntityId | ''
  parentId: EntityId
  name: string
  leaderUserId: EntityId | ''
  sortValue: number
  status: number
}

/** 岗位（#248）：职务标签，不产生授权、不参与审批分配、不套数据范围。 */
export interface PostRecord {
  id?: EntityId | ''
  postCode?: string
  name?: string
  sortValue?: number
  status?: number
  createTime?: string
}

export interface PostListItem extends PostRecord {
  id: EntityId
  statusLabel: string
}

export interface PostForm {
  id: EntityId | ''
  postCode: string
  name: string
  sortValue: number
  status: number
}

/** 参数（#252）：运行时可改的键值；builtin=1 由迁移种入，只可改 value。 */
export interface ParamRecord {
  id?: EntityId | ''
  configKey?: string
  configValue?: string
  configName?: string
  valueType?: string
  builtin?: number
  remark?: string
  createTime?: string
}

export interface ParamListItem extends ParamRecord {
  id: EntityId
  builtin: number
  builtinLabel: string
  valueTypeLabel: string
}

export interface ParamForm {
  id: EntityId | ''
  configKey: string
  configValue: string
  configName: string
  valueType: string
  builtin: number
  remark: string
}

/** 父级下拉项：depth 只用于缩进展示（0＝顶级部门）。 */
export interface DeptParentOption {
  id: EntityId
  name: string
  depth: number
}

/** 启用用户选项（#286，ADR 0069）：部门负责人选择器只可选启用用户，label 供下拉展示。 */
export interface UserOption {
  id: EntityId
  username: string
  name: string
  label: string
}

export interface UserRecord {
  id?: EntityId | ''
  username?: string
  password?: string
  name?: string
  phone?: string
  status?: number
  deptId?: EntityId
  postIds?: EntityId[]
  /** 是否绑定员工档案（#377，ADR 0071）：true 时部门/岗位只读，写载荷不发组织字段。 */
  hasEmployeeArchive?: boolean
  createTime?: string
}

export interface UserListItem extends UserRecord {
  id: EntityId
  statusEnabled: boolean
}

export interface UserForm {
  id: EntityId | ''
  username: string
  password: string
  name: string
  phone: string
  status: number
  deptId: EntityId | ''
  postIds: EntityId[]
}

/** 用户表单的岗位选项（#249）：只读、只含启用岗位。 */
export interface PostOption {
  id: EntityId
  name: string
}

/** 用户导入的部分成功汇总（#259）：失败行不写，行号从 Excel 表头算第 1 行。 */
export interface UserImportRowFailure {
  rowNumber: number
  username?: string
  reason?: string
}

export interface UserImportResult {
  total?: number
  successCount?: number
  failureCount?: number
  failures?: UserImportRowFailure[]
}

export interface UserImportResultView {
  total: number
  successCount: number
  failureCount: number
  failures: Array<{ rowNumber: number; username: string; reason: string }>
}

/** 操作日志（ADR 0054）：审计行是历史事实，读侧只映射，不 join。 */
export interface OperLogRecord {
  id?: EntityId | ''
  title?: string
  businessType?: number
  method?: string
  requestMethod?: string
  operId?: EntityId
  operName?: string
  deptId?: EntityId
  deptName?: string
  operUrl?: string
  operIp?: string
  operParam?: string
  resultCode?: number
  resultMessage?: string
  status?: number
  errorMsg?: string
  costTime?: number
  createTime?: string
}

export type AuditTagType = 'success' | 'danger' | 'warning' | 'info'

export interface OperLogListItem extends OperLogRecord {
  id: EntityId
  businessTypeLabel: string
  statusLabel: string
  statusTagType: AuditTagType
  costTimeText: string
}

/** 详情弹窗的展示投影：JSON 已经格式化，缺省值统一成空串。 */
export interface OperLogDetail {
  id: EntityId | ''
  title: string
  businessTypeLabel: string
  operName: string
  deptName: string
  operIp: string
  requestMethod: string
  operUrl: string
  method: string
  statusLabel: string
  statusTagType: AuditTagType
  resultCodeText: string
  resultMessage: string
  errorMsg: string
  costTimeText: string
  operParamText: string
  createTime: string
}

/** 登录日志（ADR 0054）：一行即全貌，没有详情端点。 */
export interface LoginLogRecord {
  id?: EntityId | ''
  username?: string
  userId?: EntityId
  deptId?: EntityId
  ip?: string
  browser?: string
  os?: string
  status?: number
  /** 事件类型：login / register（#253）。 */
  event?: string
  msg?: string
  createTime?: string
}

export interface LoginLogListItem extends LoginLogRecord {
  id: EntityId
  statusTagType: AuditTagType
  eventLabel: string
}

/** 在线用户（ADR 0060）：一行 = 一次登录；current 由服务端按请求者自己的会话标出。 */
export interface OnlineSessionRecord {
  sessionId?: string
  username?: string
  name?: string
  loginTime?: string
  ip?: string
  browser?: string
  os?: string
  lastActive?: string
  current?: boolean
}

export interface OnlineSessionListItem {
  sessionId: string
  username: string
  name: string
  loginTime: string
  ip: string
  browser: string
  os: string
  lastActive: string
  current: boolean
}

/** 服务监控/数据监控（ADR 0060）：字段镜像 lingshu-oa-model 的 monitor VO，单位字节/百分比(0-100)/秒。 */
export interface HikariMetrics {
  activeConnections?: number | null
  idleConnections?: number | null
  totalConnections?: number | null
  threadsAwaiting?: number | null
  maxPoolSize?: number | null
  connectionTimeoutSeconds?: number | null
  totalAcquired?: number | null
  totalTimeouts?: number | null
}

export interface MemorySegmentMetrics {
  usedBytes?: number | null
  committedBytes?: number | null
  maxBytes?: number | null
}

export interface ThreadMetrics {
  threadCount?: number | null
  peakThreadCount?: number | null
  daemonThreadCount?: number | null
}

export interface JvmMetrics {
  uptimeSeconds?: number | null
  heap?: MemorySegmentMetrics | null
  nonHeap?: MemorySegmentMetrics | null
  pools?: { name?: string; usage?: MemorySegmentMetrics | null }[] | null
  threads?: ThreadMetrics | null
}

export interface ServerMetrics {
  cpu?: {
    usagePercent?: number | null
    systemLoad?: number | null
    availableProcessors?: number | null
  } | null
  memory?: {
    totalBytes?: number | null
    freeBytes?: number | null
    usagePercent?: number | null
  } | null
  jvm?: JvmMetrics | null
  disks?:
    | {
        mountPoint?: string | null
        totalBytes?: number | null
        usableBytes?: number | null
        usedBytes?: number | null
        usagePercent?: number | null
      }[]
    | null
  hikari?: HikariMetrics | null
}

export interface SlowSqlEntry {
  timestamp?: number | null
  statementId?: string | null
  elapsedMs?: number | null
  rows?: number | null
  sql?: string | null
}

export interface SqlStatementStat {
  statementId?: string | null
  count?: number | null
  avgElapsedMs?: number | null
  maxElapsedMs?: number | null
  lastTimestamp?: number | null
}

export interface PoolHistoryPoint {
  timestamp?: number | null
  activeConnections?: number | null
  idleConnections?: number | null
  totalConnections?: number | null
  threadsAwaiting?: number | null
}

export interface MonitorDataSnapshot {
  hikari?: HikariMetrics | null
  slowSql?: {
    enabled?: boolean | null
    thresholdMs?: number | null
    entries?: SlowSqlEntry[] | null
  } | null
  /** 按 statementId 聚合的内存环统计（#258）：只覆盖慢 SQL，不是全量 SQL。 */
  sqlStatistics?: {
    enabled?: boolean | null
    note?: string | null
    statements?: SqlStatementStat[] | null
  } | null
  /** 连接池历史（#258）：进程内采样，时间升序，最多 120 点。 */
  poolHistory?: {
    capacity?: number | null
    intervalMs?: number | null
    points?: PoolHistoryPoint[] | null
  } | null
}

/** 缓存监控/缓存列表（ADR 0060，#237）：镜像 CacheMonitorVo 的五段解析字段。 */
export interface CacheMonitorSnapshot {
  server?: {
    redisVersion?: string | null
    uptimeSeconds?: number | null
  } | null
  memory?: {
    usedMemoryBytes?: number | null
    usedMemoryHuman?: string | null
    /** 0 表示未设上限（Redis 原值）。 */
    maxMemoryBytes?: number | null
  } | null
  clients?: {
    connectedClients?: number | null
  } | null
  stats?: {
    keyspaceHits?: number | null
    keyspaceMisses?: number | null
    expiredKeys?: number | null
  } | null
  keyspace?:
    | {
        db?: string | null
        keys?: number | null
        expires?: number | null
        avgTtlMs?: number | null
      }[]
    | null
}

export interface CacheKeyRecord {
  key?: string | null
  /** 秒；-1 无过期（服务端把扫描间隙消失的 -2 也归 -1）。 */
  ttl?: number | null
}

export interface CacheKeyPage {
  keys?: CacheKeyRecord[] | null
  /** 0 表示扫描结束。 */
  nextCursor?: number | null
}

/**
 * 定时任务行（ADR 0060，#238）：镜像 `MonitorJobVo`。`available` 是读侧判存活，
 * false 表示 bean 已不存在（「异常」行）；`last*` 是最近一次执行摘要，没跑过为空。
 */
export interface MonitorJobRecord {
  id?: EntityId
  name?: string | null
  beanName?: string | null
  cron?: string | null
  /** 0 停用 / 1 启用。 */
  enabled?: number | null
  /** 0 禁止并发（默认）/ 1 允许并发。 */
  concurrency?: number | null
  remark?: string | null
  available?: boolean
  lastTriggerType?: number | null
  lastStatus?: number | null
  /** dev profile 序列化成 `yyyy-MM-dd HH:mm:ss` 字符串；兜底 epoch 毫秒。 */
  lastStartedAt?: string | number | null
  lastDurationMs?: number | null
  lastMessage?: string | null
}

/**
 * 定时任务执行记录（ADR 0060，#238）：镜像 `SysJobLog`。trigger 1 自动 / 2 手动；
 * status 1 成功 / 2 失败 / 3 跳过；保留策略每任务最近 20 条在服务端写入路径执行。
 */
export interface MonitorJobLogRecord {
  id?: EntityId
  jobId?: EntityId
  jobName?: string | null
  triggerType?: number | null
  status?: number | null
  message?: string | null
  startedAt?: string | number | null
  finishedAt?: string | number | null
  durationMs?: number | null
}

export interface ProcessInstanceRecord {
  id?: EntityId
  processCode?: string
  title?: string
  name?: string
  processTypeName?: string
  processTemplateName?: string
  description?: string
  status?: number
  createTime?: string
  /** 公共字段口径（ADR 0031）；抄送行自 #181 起补上。 */
  updateTime?: string
  formValues?: string | ProcessFormValues
  taskId?: EntityId
  /** 待处理行状态（#288，ADR 0068）：APPROVE 通过/拒绝、CANDIDATE 候选人之一、ADD_SIGN 加签处理。 */
  actionKind?: string
  /** 前加签挂起标记：true 表示等待加签人处理、不能动作。 */
  suspended?: boolean
  /** 催办标记：最近 24 小时内该审批存在催办记录。 */
  urged?: boolean
  /** 超时标记（#603）：查看者的待处理任务中存在已到期未完成的任务。 */
  overdue?: boolean
  /** 自动催办标记（#603）：查看者的超时任务最近 24 小时内已被自动催办。 */
  autoUrged?: boolean
  /** 查看者在本审批上的待处理任务清单（#597）：同人多项职责时按任务 ID 选择。 */
  pendingTasks?: ProcessTaskRecord[]
}

/** 查看者在一个审批上的待处理任务（#597）：引擎任务或加签任务。 */
/** 审批异常清单行（#602，P4b）：默认不含审批正文与附件。 */
export interface ProcessExceptionRecord {
  id?: EntityId
  processId?: EntityId
  processCode?: string
  title?: string
  applicantId?: EntityId
  applicantName?: string
  processTemplateId?: EntityId
  processTemplateName?: string
  exceptionType?: string
  phase?: string
  taskId?: EntityId
  taskKind?: string
  nodeId?: string
  nodeName?: string
  handlerUserId?: EntityId
  handlerUsername?: string
  handlerName?: string
  reason?: string
  reassignable?: boolean
  occurredAt?: string
}

export interface ProcessExceptionListItem extends ProcessExceptionRecord {
  id: EntityId
  rowKey: string
  exceptionTypeLabel: string
  phaseLabel: string
  taskKindLabel: string
  taskSummary: string
  handlerLabel: string
  processLabel: string
  reassignable: boolean
  occurredAtText: string
}

/** 审批异常改派留痕行（#602，P4b）。 */
export interface ProcessReassignRecord {
  id?: EntityId
  processId?: EntityId
  processCode?: string
  title?: string
  applicantId?: EntityId
  applicantName?: string
  previousUserId?: EntityId
  previousUserName?: string
  targetUserId?: EntityId
  targetUserName?: string
  operateUserId?: EntityId
  operateUser?: string
  reason?: string
  description?: string
  createTime?: string
}

export interface ProcessReassignListItem extends ProcessReassignRecord {
  id: EntityId
  processLabel: string
  previousUserLabel: string
  targetUserLabel: string
  createTimeText: string
}

export interface ProcessReassignTarget {
  id: EntityId
  name?: string
}

export interface ProcessTaskRecord {
  taskId?: EntityId
  taskName?: string
  actionKind?: string
  suspended?: boolean
  /** 该任务所属节点已超过办理时限且任务仍未完成（#603）。 */
  overdue?: boolean
  /** 该超时任务最近 24 小时内已被自动催办（#603）。 */
  autoUrged?: boolean
}

/** 详情头部与待处理行共用的行状态（#288）：服务端按查看者合成，无待处理行时为 null。 */
export interface PendingRowState {
  taskId?: EntityId
  actionKind?: string
  suspended?: boolean
  urged?: boolean
  overdue?: boolean
  autoUrged?: boolean
  /** 查看者在本审批上的全部待处理任务（#597）：详情据此展示任务选择器。 */
  pendingTasks?: ProcessTaskRecord[]
}

export interface ProcessInstanceListItem extends ProcessInstanceRecord {
  id: EntityId
  statusLabel: string
  detailPath: string
}

export type FormDataRecord = Record<string, unknown>

export interface ProcessFormValues {
  formData?: FormDataRecord
  formShowData?: FormDataRecord
}

export interface WorkListRecord extends ProcessInstanceRecord {
  taskId?: EntityId
}

export interface WorkSummaryField {
  key: string
  value: string
}

export interface PresentedWorkListRecord {
  id?: EntityId
  taskId?: EntityId
  title?: string
  name?: string
  processTypeName?: string
  processTemplateName?: string
  createTime?: string
  status?: number
  statusLabel: string
  statusTagType: 'warning' | 'success' | 'danger' | 'info'
  summaryFields: WorkSummaryField[]
  detailPath: string
  kind: 'pending' | 'processed' | 'started' | 'copied'
  relationLabel: string
  progressLabel: string
  rowKey: string
  /** 待处理行状态呈现（#288）：挂起/候选人行的行内文案；空串表示无特殊状态。 */
  pendingRowLabel?: string
  /** 催办标记（#288）：行内「已催办」小标。 */
  urged?: boolean
  /** 超时标记（#603）：行内「已超时」小标。 */
  overdue?: boolean
  /** 自动催办标记（#603）：行内「已催办」小标。 */
  autoUrged?: boolean
  /** 待处理任务选择项（#597）：同人多任务时逐项选择，点击进入对应任务详情。 */
  pendingTasks?: PresentedTaskOption[]
}

export interface PresentedTaskOption {
  taskId: EntityId
  taskName: string
  actionKind?: string
  suspended: boolean
  overdue?: boolean
  autoUrged?: boolean
  label: string
  detailPath: string
}

export interface WorkRecordEntry {
  operateUser?: string
  description?: string
  createTime?: string
}

/** 条件判断记录里实际参与判断的字段与值（#580，ADR 0094）：敏感值按需脱敏。 */
export interface ConditionFieldValueRecord {
  field?: string
  label?: string
  type?: string
  value?: unknown
  masked?: boolean
}

/** 条件分支逐条求值结果（#580）：命中即停止，只含实际判断过的分支。 */
export interface ConditionBranchEvaluationRecord {
  branchId?: string
  branchName?: string
  matched?: boolean
}

/** 审批条件判断记录（#580，ADR 0094）：按当时版本解释审批为何进入某个分支。 */
export interface ConditionRecordRecord {
  id?: EntityId
  processId?: EntityId
  templateVersionId?: EntityId
  templateDefinitionId?: EntityId
  templateVersionNo?: number
  versionLabel?: string
  templateName?: string
  versionState?: string
  versionStateLabel?: string
  conditionNodeId?: string
  conditionNodeName?: string
  fields?: ConditionFieldValueRecord[]
  selectedBranchId?: string
  selectedBranchName?: string
  defaultBranch?: boolean
  hitBranchLabel?: string
  evaluations?: ConditionBranchEvaluationRecord[]
  decidedAt?: string
}

export interface ProcessDetailPayload {
  process?: ProcessInstanceRecord
  processRecordList?: WorkRecordEntry[]
  isApprove?: boolean
  /** 查看者的待处理行状态（#288）：挂起/候选人/催办标记在详情头部呈现；无待处理行时为 null。 */
  pendingRow?: PendingRowState | null
  /** 条件判断记录（#580）：按查看者权限与字段可见范围过滤、敏感值脱敏；旧审批为空列表。 */
  conditionRecords?: ConditionRecordRecord[]
}

export interface AttachmentRecord {
  id: EntityId
  fileName: string
  sizeBytes: number
  contentType?: string
  downloadUrl?: string
}

export interface ProcessAttachmentList {
  attachments: AttachmentRecord[]
  canUpload: boolean
}

export interface AttachmentUploadGrant {
  attachmentId: EntityId
  uploadUrl: string
  headers: Record<string, string>
}

export interface AttachmentUploadRequest {
  draftId: string
  processId?: EntityId
  fileName: string
  contentType: string
  sizeBytes: number
}

export interface StartProcessRequest {
  processTemplateId: EntityId
  processTypeId: EntityId
  formValues: string
  /** 同一次提交的重复送达用同一个值；重新发起换新的值。 */
  idempotencyKey?: string
  attachmentDraftId?: string
  attachmentIds?: EntityId[]
  ccUserIds?: EntityId[]
}

export interface LoginCredentials {
  username: string
  password: string
}

/** 匿名注册（#253）：手机可选；confirm 由服务端与 password 比对后丢弃。 */
export interface RegisterPayload {
  username: string
  password: string
  confirm: string
  name: string
  phone?: string
}

/** 注册开关探测的匿名响应。 */
export interface RegisterSwitchRecord {
  enabled?: boolean
}

export interface LoginTokens {
  token: string
  refreshToken?: string
}

export interface UserInfo {
  /** 当前用户主键（/info 下发）；用于按身份过滤候选人等本地判定。 */
  userId?: EntityId
  name: string
  avatar?: string
  roles?: string[]
  permissions?: string[]
  menus?: BackofficeMenuEntry[]
}

export interface FormRule {
  field: string
  title: string
}

export interface FormDesignerOption {
  [key: string]: unknown
  form?: Record<string, unknown>
  submitBtn?: boolean | { disabled?: boolean; loading?: boolean }
}

export interface FormDesignerState {
  rule: FormRule[]
  option: FormDesignerOption
}

/** 个人中心（#254）：服务端资料形状；avatar 是已认证同源二进制端点路径或空串。 */
export interface ProfileRecord {
  username?: string
  name?: string
  phone?: string
  avatar?: string
}

/** 个人中心表单投影：用户名只读，头像路径与 blob URL 分开存。 */
export interface ProfileView {
  username: string
  name: string
  phone: string
  avatarPath: string
}

export interface ProfileWritePayload {
  name: string
  phone: string
}

export interface ProfilePasswordPayload {
  oldPassword: string
  newPassword: string
}

export interface ProfileAvatarResult {
  url?: string
}

/** 公告（ADR 0055）：type 1 通知 / 2 公告；status 0 草稿 / 1 已发布 / 2 已撤回。 */
export interface NoticeFeedRecord {
  id?: EntityId | ''
  title?: string
  type?: number
  publisherName?: string
  publishTime?: string
  read?: boolean
}

export interface NoticeFeedItem extends NoticeFeedRecord {
  id: EntityId
  title: string
  typeTagType: AuditTagType
  publisherName: string
  publishTime: string
  read: boolean
  readLabel: string
  readTagType: AuditTagType
}

export interface NoticeDetailRecord extends NoticeFeedRecord {
  publisherId?: EntityId
  content?: string
}

/** 详情页的展示投影：缺省值统一成空串，正文原样交给唯一渲染面。 */
export interface NoticeDetailView {
  id: EntityId
  title: string
  type?: number
  typeTagType: AuditTagType
  publisherId: EntityId | ''
  publisherName: string
  publishTime: string
  content: string
  read: boolean
}

/** 管理侧（#220）：列表行不含正文，详情含草稿正文。 */
export interface NoticeAdminRecord {
  id?: EntityId | ''
  title?: string
  type?: number
  status?: number
  publisherId?: EntityId
  publisherName?: string
  publishTime?: string
  createTime?: string
  updateTime?: string
  content?: string
}

export interface NoticeAdminListItem extends NoticeAdminRecord {
  id: EntityId
  title: string
  statusTagType: AuditTagType
}

export interface NoticeWritePayload {
  title: string
  type: number
  content: string
}

export interface NoticeImageResult {
  id: EntityId
  url: string
}

/** 字典（#251，ADR 0062）：运行时可编辑的枚举；业务只存值，标签按 `dictType` 渲染。 */
export interface DictOption {
  dictLabel: string
  dictValue: string
  sortValue?: number
}

export interface DictTypeRecord {
  id?: EntityId | ''
  dictName?: string
  dictType?: string
  status?: number
  remark?: string
  createTime?: string
}

export interface DictTypeListItem extends DictTypeRecord {
  id: EntityId
  statusLabel: string
}

export interface DictTypeForm {
  id: EntityId | ''
  dictName: string
  dictType: string
  status: number
  remark: string
}

export interface DictDataRecord {
  id?: EntityId | ''
  dictType?: string
  dictLabel?: string
  dictValue?: string
  sortValue?: number
  status?: number
  remark?: string
  createTime?: string
}

export interface DictDataListItem extends DictDataRecord {
  id: EntityId
  statusLabel: string
}

export interface DictDataForm {
  id: EntityId | ''
  dictType: string
  dictLabel: string
  dictValue: string
  sortValue: number
  status: number
  remark: string
}

export interface AttendanceShiftRecord {
  id?: EntityId | ''
  name?: string
  startTime?: string
  endTime?: string
  lunchStart?: string | null
  lunchEnd?: string | null
  graceMinutes?: number
  remark?: string
  createTime?: string
}

export interface AttendanceShiftListItem extends AttendanceShiftRecord {
  id: EntityId
}

export interface AttendanceShiftForm {
  id: EntityId | ''
  name: string
  startTime: string
  endTime: string
  lunchStart: string
  lunchEnd: string
  graceMinutes: number
  remark: string
}

export interface AttendanceGroupRecord {
  id?: EntityId | ''
  name?: string
  shiftId?: EntityId
  shiftName?: string
  workdays?: string
  memberCount?: number
  remark?: string
  createTime?: string
}

export interface AttendanceGroupListItem extends AttendanceGroupRecord {
  id: EntityId
}

export interface AttendanceMemberRecord {
  id?: EntityId
  userId?: EntityId
  username?: string
  name?: string
}

export interface AttendanceGroupForm {
  id: EntityId | ''
  name: string
  shiftId: EntityId | ''
  workdays: number[]
  memberUserIds: EntityId[]
  remark: string
}

export interface AttendanceHolidayRecord {
  id?: EntityId | ''
  holidayDate?: string
  name?: string
  dayType?: number
  createTime?: string
}

export interface AttendanceHolidayListItem extends AttendanceHolidayRecord {
  id: EntityId
}

export interface AttendanceHolidayForm {
  id: EntityId | ''
  holidayDate: string
  name: string
  dayType: number
}

/** 今日打卡状态（#279）：班次摘要、日类型与两张卡的有效时刻（服务器时间）。 */
export interface AttendanceShiftSummaryRecord {
  id?: EntityId
  name?: string
  startTime?: string
  endTime?: string
  lunchStart?: string | null
  lunchEnd?: string | null
  graceMinutes?: number
}

export interface AttendanceTodayRecord {
  date?: string
  weekday?: number
  dayType?: number
  workday?: boolean
  hasGroup?: boolean
  groupId?: EntityId
  groupName?: string
  shift?: AttendanceShiftSummaryRecord | null
  clockInTime?: string | null
  clockOutTime?: string | null
}

export interface AttendanceShiftSummaryView {
  name: string
  timeRange: string
  lunchText: string
  graceMinutes: number
}

export interface AttendanceTodayView {
  date: string
  weekdayLabel: string
  dayType: number
  dayTypeLabel: string
  workday: boolean
  hasGroup: boolean
  groupName: string
  shift: AttendanceShiftSummaryView | null
  clockInTime: string
  clockOutTime: string
}

/** 后台打卡记录行（#279）：姓名/部门/补卡操作人由服务端 join。 */
export interface AttendancePunchRecord {
  id?: EntityId | ''
  userId?: EntityId
  username?: string
  name?: string
  deptId?: EntityId
  deptName?: string
  punchDate?: string
  slot?: number
  punchTime?: string
  source?: number
  operatorName?: string
}

export interface AttendancePunchListItem extends AttendancePunchRecord {
  id: EntityId
  slotLabel: string
  sourceLabel: string
}

export interface AttendancePunchQuery {
  name?: string
  beginDate?: string
  endDate?: string
  source?: number | ''
}

/** 逐日推导结果（#281，ADR 0073）：九枚举状态 + 槽位有效时刻。 */
export interface AttendanceDayStatusRecord {
  date?: string
  weekday?: number
  dayType?: number
  workday?: boolean
  hasGroup?: boolean
  groupId?: EntityId
  groupName?: string
  shift?: AttendanceShiftSummaryRecord | null
  status?: number | null
  leaveTypeName?: string
  pending?: boolean
  late?: boolean
  early?: boolean
  clockInTime?: string | null
  clockOutTime?: string | null
}

export interface AttendanceDayStatusView {
  date: string
  weekdayLabel: string
  dayType: number
  dayTypeLabel: string
  workday: boolean
  status: number | null
  statusLabel: string
  leaveTypeName: string
  pending: boolean
  clockInText: string
  clockOutText: string
}

export interface AttendanceMonthRecord {
  month?: string
  days?: AttendanceDayStatusRecord[]
}

export interface AttendanceMonthView {
  month: string
  days: AttendanceDayStatusView[]
}

export interface AttendanceMonthCalendarCell {
  key: string
  blank: boolean
  dayNumber: string
  day?: AttendanceDayStatusView
}

/** 月度统计的请假分列（#283）：一个类型一行。 */
export interface AttendanceLeaveStatRecord {
  leaveTypeName?: string
  days?: number
}

/** 月度统计行（#283）：按人汇总当月，实出勤 = 应出勤 − 请假 − 缺卡。 */
export interface AttendanceStatRecord {
  userId?: EntityId
  username?: string
  name?: string
  deptId?: EntityId
  deptName?: string
  requiredDays?: number
  actualDays?: number
  lateCount?: number
  earlyCount?: number
  missingDays?: number
  leaveDays?: AttendanceLeaveStatRecord[]
  overtimeHours?: number
}

export interface AttendanceLeaveStatView {
  leaveTypeName: string
  days: number
}

export interface AttendanceStatView {
  userId: EntityId
  username: string
  name: string
  deptName: string
  requiredDays: number
  actualDays: number
  lateCount: number
  earlyCount: number
  missingDays: number
  leaveDays: AttendanceLeaveStatView[]
  overtimeHoursText: string
}

/** 补卡页成员候选（#281）：数据范围由服务端过滤。 */
export interface AttendanceRepairUserRecord {
  id?: EntityId
  username?: string
  name?: string
  deptId?: EntityId
  deptName?: string
}

export interface AttendanceRepairUserOption {
  id: EntityId
  username: string
  name: string
  deptName: string
  label: string
}

export interface AttendanceRepairForm {
  userId: EntityId | ''
  repairDate: string
  clockInTime: string
  clockOutTime: string
}

/** 假期类型（#280，ADR 0073）：独立配置，被流水引用后只停用不删。 */
export interface AttendanceLeaveTypeRecord {
  id?: EntityId | ''
  name?: string
  balanceRequired?: number
  overtimeCredit?: number
  status?: number
  sortNo?: number
  remark?: string
  createTime?: string
}

export interface AttendanceLeaveTypeListItem extends AttendanceLeaveTypeRecord {
  id: EntityId
}

export interface AttendanceLeaveTypeForm {
  id: EntityId | ''
  name: string
  balanceRequired: number
  overtimeCredit: number
  status: number
  sortNo: number
  remark: string
}

/** 发放流水行（#280）：姓名/部门/类型/操作人由服务端 join。 */
export interface AttendanceLedgerRecord {
  id?: EntityId | ''
  userId?: EntityId
  username?: string
  name?: string
  deptId?: EntityId
  deptName?: string
  leaveTypeId?: EntityId
  leaveTypeName?: string
  entryType?: number
  changeHours?: number
  businessType?: string
  businessId?: EntityId
  operatorUserId?: EntityId
  operatorName?: string
  remark?: string
  createTime?: string
}

export interface AttendanceLedgerListItem extends AttendanceLedgerRecord {
  id: EntityId
  entryTypeLabel: string
  changeHoursText: string
  negative: boolean
}

export interface AttendanceLedgerQuery {
  leaveTypeId?: EntityId | ''
  beginDate?: string
  endDate?: string
}

export interface AttendanceLedgerGrantForm {
  leaveTypeId: EntityId | ''
  userIds: EntityId[]
  changeHours: number
  remark: string
}

/** 本人某类型余额（#280）：可用 = 发放 + 入账 − 扣减 − 在途。 */
export interface AttendanceBalanceRecord {
  leaveTypeId?: EntityId
  leaveTypeName?: string
  status?: number
  grantedHours?: number
  creditedHours?: number
  deductedHours?: number
  pendingHours?: number
  availableHours?: number
}

export interface AttendanceBalanceView {
  leaveTypeId: EntityId
  leaveTypeName: string
  status: number
  availableHours: number
  availableHoursText: string
  pendingHours: number
  pendingText: string
  negative: boolean
}

// ---------------- 我的申请（请假 / 加班，#282） ----------------

/** 最近一条审批摘要（ADR 0067 读模型）：单据详情只拼摘要，不嵌完整审批载荷。 */
export interface AttendanceApplyApprovalRecord {
  processId?: EntityId
  status?: number
  currentApprover?: string | null
  description?: string | null
  startTime?: string | null
  endTime?: string | null
}

export interface AttendanceLeaveApplicationRecord {
  id?: EntityId | ''
  leaveTypeId?: EntityId
  leaveTypeName?: string
  startDate?: string
  endDate?: string
  days?: number
  hours?: number
  reason?: string
  status?: number
  submitTime?: string | null
  finishTime?: string | null
  createTime?: string
  approval?: AttendanceApplyApprovalRecord | null
}

export interface AttendanceOvertimeApplicationRecord {
  id?: EntityId | ''
  overtimeDate?: string
  startTime?: string
  endTime?: string
  hours?: number
  reason?: string
  status?: number
  submitTime?: string | null
  finishTime?: string | null
  createTime?: string
  approval?: AttendanceApplyApprovalRecord | null
}

export interface AttendanceMyLeaveTypeRecord {
  id?: EntityId
  name?: string
  balanceRequired?: number
  availableHours?: number | null
}

export interface AttendanceMyLeaveTypeView {
  id: EntityId
  name: string
  balanceRequired: number
  availableHoursText: string
}

export interface AttendanceLeaveApplyForm {
  id: EntityId | ''
  leaveTypeId: EntityId | ''
  startDate: string
  endDate: string
  reason: string
}

export interface AttendanceOvertimeApplyForm {
  id: EntityId | ''
  overtimeDate: string
  startTime: string
  endTime: string
  reason: string
}

/** 两页签共用的行投影：状态文案/颜色与可编辑可提交判定只在一处。 */
export interface AttendanceApplyListItem {
  id: EntityId
  kind: 'leave' | 'overtime'
  typeName: string
  dateText: string
  durationText: string
  reason: string
  status: number
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'danger' | 'info' | 'primary'
  submitTimeText: string
  finishTimeText: string
  editable: boolean
  submittable: boolean
  approval: AttendanceApplyApprovalRecord | null
  leave?: AttendanceLeaveApplicationRecord
  overtime?: AttendanceOvertimeApplicationRecord
}

// ---------------- 人事（#377，ADR 0071） ----------------

/** 员工档案行/详情：列表与详情共用一份投影，「待入职」等派生值由 config 计算。 */
export interface HrEmployeeRecord {
  id?: EntityId | ''
  employeeNo?: string
  userId?: EntityId | null
  username?: string
  name?: string
  phone?: string
  gender?: number
  birthday?: string | null
  idCard?: string
  emergencyContactName?: string
  emergencyContactPhone?: string
  deptId?: EntityId | ''
  deptName?: string
  postId?: EntityId | ''
  postName?: string
  leaderId?: EntityId | null
  leaderName?: string
  hireDate?: string | null
  leaveDate?: string | null
  status?: number
  remark?: string
  pendingOnboard?: boolean
  accountBound?: boolean
  contractExpiring?: boolean
  /** 「人事单据」区（#379）：详情带出，列表读不填。 */
  transfers?: HrTransferRecord[]
  resigns?: HrResignRecord[]
}

export interface HrEmployeeListItem extends HrEmployeeRecord {
  id: EntityId
  statusLabel: string
  pendingOnboard: boolean
  contractExpiring: boolean
}

export interface HrEmployeeStatsRecord {
  onboard?: number
  pendingOnboard?: number
  contractExpiring?: number
  contractExpired?: number
}

/** 员工表单：工号只读不回填；空值用 '' 表示未选。 */
export interface HrEmployeeForm {
  id: EntityId | ''
  userId: EntityId | ''
  name: string
  phone: string
  gender: number
  birthday: string
  idCard: string
  emergencyContactName: string
  emergencyContactPhone: string
  deptId: EntityId | ''
  postId: EntityId | ''
  leaderId: EntityId | ''
  hireDate: string
  remark: string
}

export interface HrEmployeeQuery {
  keyword?: string
  deptId?: EntityId | ''
  status?: '' | number
  contractFilter?: '' | 'expiring' | 'expired'
  contractExpiring?: boolean
  contractExpired?: boolean
}

export interface HrRehireForm {
  hireDate: string
  deptId: EntityId | ''
  postId: EntityId | ''
  leaderId: EntityId | ''
  remark: string
}

/** 可绑定账号选项（只列启用且未被其他档案占用的账号）。 */
export interface HrAccountOption {
  id: EntityId
  username: string
  name: string
  label: string
}

/** 直属上级选项（只列在职档案）。 */
export interface HrLeaderOption {
  id: EntityId
  employeeNo?: string
  name: string
}

// ---------------- 劳动合同（#378，ADR 0071） ----------------

/** 合同行/详情：由服务端带出员工快照与状态，到期/剩余天数由 config 按 today 派生。 */
export interface HrContractRecord {
  id?: EntityId | ''
  employeeId?: EntityId | ''
  employeeNo?: string
  employeeName?: string
  userId?: EntityId | null
  deptId?: EntityId | ''
  deptName?: string
  contractType?: number
  startDate?: string | null
  endDate?: string | null
  signedDate?: string | null
  status?: number
  remark?: string
}

export interface HrContractListItem extends HrContractRecord {
  id: EntityId
  contractTypeLabel: string
  statusLabel: string
  expiring: boolean
  expired: boolean
  remainingDays: number | null
}

/** 合同表单：新增带员工；续签不带员工（取被续签合同的那位）。 */
export interface HrContractForm {
  employeeId: EntityId | ''
  contractType: number
  startDate: string
  endDate: string
  signedDate: string
  remark: string
}

export interface HrContractRenewForm {
  contractType: number
  startDate: string
  endDate: string
  signedDate: string
  remark: string
}

export interface HrContractQuery {
  keyword?: string
  deptId?: EntityId | ''
  contractType?: '' | number
  status?: '' | number
}

/** 合同页员工候选（新增合同时选人）。 */
export interface HrContractEmployeeOption {
  id: EntityId
  employeeNo?: string
  name: string
}

// ---------------- 人事单据与异动台账（#379，ADR 0071） ----------------

/** 单据上的审批摘要（BusinessApprovalSummary 的客户端形状）。 */
export interface HrApprovalSummaryRecord {
  processId?: EntityId
  status?: number
  currentApprover?: string | null
  description?: string
  startTime?: string | null
  endTime?: string | null
}

export interface HrTransferRecord {
  id?: EntityId | ''
  employeeId?: EntityId | ''
  employeeNo?: string
  employeeName?: string
  userId?: EntityId | null
  deptId?: EntityId | ''
  deptName?: string
  postName?: string
  newDeptId?: EntityId | ''
  newDeptName?: string
  newPostId?: EntityId | ''
  newPostName?: string
  effectiveDate?: string | null
  reason?: string
  status?: number
  approval?: HrApprovalSummaryRecord | null
}

export interface HrTransferListItem extends HrTransferRecord {
  id: EntityId
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'info' | 'danger' | 'primary'
  editable: boolean
  submittable: boolean
  canDelete: boolean
  detailText: string
}

export interface HrTransferForm {
  id?: EntityId | ''
  employeeId: EntityId | ''
  newDeptId: EntityId | ''
  newPostId: EntityId | ''
  effectiveDate: string
  reason: string
}

export interface HrResignRecord {
  id?: EntityId | ''
  employeeId?: EntityId | ''
  employeeNo?: string
  employeeName?: string
  userId?: EntityId | null
  deptId?: EntityId | ''
  deptName?: string
  leaveDate?: string | null
  reasonCode?: string | null
  reasonLabel?: string | null
  handoverNote?: string
  status?: number
  approval?: HrApprovalSummaryRecord | null
}

export interface HrResignListItem extends HrResignRecord {
  id: EntityId
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'info' | 'danger' | 'primary'
  editable: boolean
  submittable: boolean
  canDelete: boolean
  detailText: string
}

export interface HrResignForm {
  id?: EntityId | ''
  employeeId: EntityId | ''
  leaveDate: string
  reasonCode: string
  handoverNote: string
}

/** 人事单据列表（员工详情「人事单据」区按员工读）。 */
export interface HrDocumentsPayload {
  transfers?: HrTransferRecord[]
  resigns?: HrResignRecord[]
}

/** 异动台账行：变更前后快照 + 来源单据 + 操作人。 */
export interface HrChangeRecord {
  id?: EntityId | ''
  employeeId?: EntityId | ''
  employeeNo?: string
  employeeName?: string
  userId?: EntityId | null
  changeType?: number
  oldDeptId?: EntityId | null
  oldDeptName?: string
  deptId?: EntityId | null
  deptName?: string
  oldPostId?: EntityId | null
  oldPostName?: string
  postId?: EntityId | null
  postName?: string
  effectiveDate?: string | null
  businessType?: string | null
  businessId?: EntityId | null
  operatorUserId?: EntityId | null
  operatorName?: string
  reason?: string
}

export interface HrChangeListItem extends HrChangeRecord {
  id: EntityId
  changeTypeLabel: string
  changeTypeTagType: 'success' | 'warning' | 'info' | 'primary'
  fromText: string
  toText: string
  sourceText: string
}

export interface HrChangeQuery {
  keyword?: string
  changeType?: '' | number
  deptId?: EntityId | ''
  beginDate?: string
  endDate?: string
}

// ---------------------------------------------------------------------------
// 报销（#383/#384，ADR 0072）
// ---------------------------------------------------------------------------

/** 报销状态档（ADR 0072）：文案是报销域自己的。 */
export const EXPENSE_STATUS = {
  DRAFT: 0,
  SUBMITTED: 1,
  APPROVED: 2,
  REJECTED: -1,
  WITHDRAWN: -2,
} as const

/** 报费明细一行（编辑态：invoiceRef 指向本次请求的 invoices 下标）。 */
export interface ExpenseItemForm {
  id?: EntityId | ''
  expenseDate: string
  expenseType: string
  amount: number | null
  description?: string
  invoiceRef?: number | null
}

/** 发票一行（编辑态）。 */
export interface ExpenseInvoiceForm {
  id?: EntityId | ''
  invoiceNo?: string
  invoiceCode?: string
  amount?: number | null
  invoiceDate?: string | null
  remark?: string
}

export interface ExpenseClaimForm {
  id?: EntityId | ''
  reason?: string
  items: ExpenseItemForm[]
  invoices: ExpenseInvoiceForm[]
}

export interface ExpenseAttachmentRecord {
  id: EntityId
  fileName: string
  contentType: string
  sizeBytes: number
  createTime?: string
}

export interface ExpenseItemRecord {
  id: EntityId
  expenseDate: string
  expenseType: string
  expenseTypeLabel: string
  amount: number
  description?: string | null
  invoiceId?: EntityId | null
  sortNo?: number
}

export interface ExpenseInvoiceRecord {
  id: EntityId
  invoiceNo?: string | null
  invoiceCode?: string | null
  amount?: number | null
  invoiceDate?: string | null
  remark?: string | null
  sortNo?: number
  attachments?: ExpenseAttachmentRecord[]
}

export interface ExpenseApprovalSummary {
  processId: EntityId
  status: number
  currentApprover?: string | null
  description?: string
  startTime?: string
  endTime?: string | null
}

export interface ExpenseClaimRecord {
  id: EntityId
  applicantId?: EntityId
  deptId?: EntityId | null
  reason?: string | null
  totalAmount: number
  invoiceTotal?: number
  status: number
  submitTime?: string | null
  finishTime?: string | null
  payStatus?: number
  paidTime?: string | null
  paidBy?: EntityId | null
  createTime?: string
  updateTime?: string
  items?: ExpenseItemRecord[]
  invoices?: ExpenseInvoiceRecord[]
  latestApproval?: ExpenseApprovalSummary | null
  approvalHistory?: ExpenseApprovalSummary[]
}

export interface ExpenseClaimListItem extends ExpenseClaimRecord {
  statusLabel: string
  statusTagType: 'success' | 'warning' | 'info' | 'primary' | 'danger'
  totalText: string
  invoiceDiffText: string
}

export interface ExpenseClaimQuery {
  status?: '' | number
}

/** 报销台账行（#386）：已提交单据的财务视图。 */
export interface ExpenseLedgerRecord {
  id: EntityId
  applicantId?: EntityId
  applicantName?: string
  deptId?: EntityId | null
  deptName?: string
  reason?: string | null
  totalAmount: number
  status: number
  submitTime?: string | null
  finishTime?: string | null
  payStatus?: number
  paidTime?: string | null
  paidBy?: EntityId | null
  createTime?: string
}

/** 报销统计汇总卡。 */
export interface ExpenseStatSummaryRecord {
  monthApprovedAmount: number
  yearApprovedAmount: number
  unpaidApprovedAmount: number
}

/** 报销统计行（月份 × 费用类型）；`itemCount` 是该组合下的费用明细行数。 */
export interface ExpenseStatRowRecord {
  expenseMonth: string
  expenseType: string
  expenseTypeLabel: string
  amount: number
  itemCount: number
}
