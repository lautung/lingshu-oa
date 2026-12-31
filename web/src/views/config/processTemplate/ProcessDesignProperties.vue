<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  DESIGN_APPROVAL_MODE_OPTIONS,
  DESIGN_APPROVER_SOURCE_OPTIONS,
  DESIGN_SELF_APPROVAL_OPTIONS,
  DESIGN_TIME_LIMIT_PRESETS,
  conditionOperatorOptions,
  designApprovalModeOf,
  designApproverLabel,
  designBackupApproverLabel,
  designBackupApproverOf,
  designBranchImpact,
  designNodeImpact,
  isApprovalNode,
  isConditionNode,
  isParallelNode,
  optionThresholdTokens,
  parseDesignTimeLimitInput,
  type ApprovalNode,
  type ConditionNode,
  type DesignApprovalMode,
  type DesignCondition,
  type DesignConditionField,
  type DesignDefinition,
  type DesignNode,
  type DesignNodeApprover,
  type DesignNodeSelfApproval,
  type ParallelNode,
} from '@/config/process-design'

defineOptions({ name: 'ProcessDesignProperties' })

const props = defineProps<{
  node: DesignNode | null
  design: DesignDefinition
  editable: boolean
  canMoveUp: boolean
  canMoveDown: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
  optionsError?: string
}>()

const emit = defineEmits<{
  rename: [nodeId: string, name: string]
  approver: [nodeId: string, change: Partial<DesignNodeApprover>]
  backupApprover: [nodeId: string, change: Partial<DesignNodeApprover>]
  approvalMode: [nodeId: string, mode: DesignApprovalMode]
  timeLimit: [nodeId: string, hours: number | null]
  selfApproval: [nodeId: string, change: Partial<DesignNodeSelfApproval>]
  moveNode: [nodeId: string, offset: number]
  copyNode: [nodeId: string]
  removeNode: [nodeId: string]
  renamePath: [parallelId: string, pathId: string, name: string]
  removePath: [parallelId: string, pathId: string]
  addPath: [parallelId: string]
  addBranchApproval: [conditionId: string, branchId: string]
  addConditionInBranch: [conditionId: string, branchId: string]
  addBranch: [conditionId: string]
  removeBranch: [conditionId: string, branchId: string]
  moveBranch: [conditionId: string, branchId: string, offset: number]
  reorderBranch: [conditionId: string, branchId: string, targetIndex: number]
  renameBranch: [conditionId: string, branchId: string, name: string]
  updateCondition: [
    conditionId: string,
    branchId: string,
    groupIndex: number,
    conditionIndex: number,
    change: Partial<DesignCondition>,
  ]
  addBranchCondition: [conditionId: string, branchId: string, groupIndex: number]
  addBranchConditionGroup: [conditionId: string, branchId: string]
  removeBranchCondition: [
    conditionId: string,
    branchId: string,
    groupIndex: number,
    conditionIndex: number,
  ]
}>()

const fields = computed(() => props.conditionFields ?? [])
const userOptions = computed(() => props.users ?? [])
const selectedApproval = computed<ApprovalNode | null>(() =>
  props.node && isApprovalNode(props.node) ? props.node : null,
)
const selectedCondition = computed<ConditionNode | null>(() =>
  props.node && isConditionNode(props.node) ? props.node : null,
)
const selectedParallel = computed<ParallelNode | null>(() =>
  props.node && isParallelNode(props.node) ? props.node : null,
)

const customTimeLimitMode = ref(false)
const customTimeLimitInput = ref('')

function isPresetTimeLimit(hours: number): boolean {
  return (DESIGN_TIME_LIMIT_PRESETS as readonly number[]).includes(hours)
}

const selectedApprovalId = computed(() => selectedApproval.value?.id ?? '')

// 只在选中节点变化时按该节点已存时限初始化模式；同一节点内保留用户已选的自定义模式，
// 避免父级替换节点对象（{...node, timeLimitHours}）把自定义输入框收起。
watch(
  selectedApprovalId,
  () => {
    const hours = selectedApproval.value?.timeLimitHours
    if (hours != null && !isPresetTimeLimit(hours)) {
      customTimeLimitMode.value = true
      customTimeLimitInput.value = String(hours)
      return
    }
    customTimeLimitMode.value = false
    customTimeLimitInput.value = hours != null ? String(hours) : ''
  },
  { immediate: true },
)

const timeLimitSelectValue = computed(() => {
  if (!selectedApproval.value) return ''
  if (customTimeLimitMode.value) return 'custom'
  const hours = selectedApproval.value.timeLimitHours
  if (hours == null) return ''
  return isPresetTimeLimit(hours) ? String(hours) : 'custom'
})

function onTimeLimitSelected(value: string) {
  const node = selectedApproval.value
  if (!node) return
  if (value === '') {
    customTimeLimitMode.value = false
    emit('timeLimit', node.id, null)
    return
  }
  if (value === 'custom') {
    // 只展开输入框并回显当前值；用户输入合法小时数后才更新节点，避免把不限时静默落为 12 小时。
    customTimeLimitMode.value = true
    customTimeLimitInput.value = node.timeLimitHours != null ? String(node.timeLimitHours) : ''
    return
  }
  customTimeLimitMode.value = false
  emit('timeLimit', node.id, Number(value))
}

function onCustomTimeLimitInput(value: string | number) {
  const node = selectedApproval.value
  if (!node) return
  const text = String(value).trim()
  customTimeLimitInput.value = text
  const hours = parseDesignTimeLimitInput(text)
  if (hours == null) return
  emit('timeLimit', node.id, hours)
}
const conditionImpact = computed(() =>
  selectedCondition.value
    ? designNodeImpact(props.design, selectedCondition.value.id)
    : { nodeCount: 0, approvalCount: 0, conditionCount: 0, branchCount: 0, childNodeCount: 0 },
)

function branchImpactOf(conditionId: string, branchId: string) {
  return designBranchImpact(props.design, conditionId, branchId)
}

const draggingBranch = ref<{ conditionId: string; branchId: string } | null>(null)
const dragOverBranchId = ref('')

function branchDragStart(conditionId: string, branchId: string, event: DragEvent): void {
  if (
    !props.editable ||
    !props.node ||
    !isConditionNode(props.node) ||
    props.node.defaultBranch?.id === branchId
  ) {
    event.preventDefault()
    return
  }
  draggingBranch.value = { conditionId, branchId }
  dragOverBranchId.value = ''
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', branchId)
  }
}

function branchDragOver(conditionId: string, branchId: string, event: DragEvent): void {
  if (
    !props.editable ||
    !draggingBranch.value ||
    draggingBranch.value.conditionId !== conditionId
  ) {
    return
  }
  if (!props.node || !isConditionNode(props.node) || props.node.defaultBranch?.id === branchId) {
    return
  }
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  dragOverBranchId.value = branchId
}

function branchDrop(
  conditionId: string,
  branchId: string,
  targetIndex: number,
  event: DragEvent,
): void {
  event.preventDefault()
  const dragging = draggingBranch.value
  draggingBranch.value = null
  dragOverBranchId.value = ''
  if (!props.editable || !dragging || dragging.conditionId !== conditionId) return
  if (!props.node || !isConditionNode(props.node)) return
  if (props.node.defaultBranch?.id === branchId) return
  if (dragging.branchId === branchId) return
  emit('reorderBranch', conditionId, dragging.branchId, targetIndex)
}

function branchDragEnd(): void {
  draggingBranch.value = null
  dragOverBranchId.value = ''
}

function approverHint(node: ApprovalNode): string {
  const countersign = designApprovalModeOf(node) === 'COUNTERSIGN'
  switch (node.approver.sourceType) {
    case 'DEPT_LEADER':
      return '按发起人所在部门的负责人解析。'
    case 'OLD_DEPT_LEADER':
      return '按单据员工原部门的负责人解析（任务创建时按当前组织）。'
    case 'NEW_DEPT_LEADER':
      return '按单据目标部门的负责人解析（任务创建时按当前组织）。'
    case 'ROLE':
      return countersign
        ? '按所选角色的启用成员确定会签名单，进入节点时固定，全部同意才继续。'
        : '按所选角色的启用成员解析，多人时一人处理即完成该节点。'
    case 'POST':
      return countersign
        ? '按所选岗位的启用成员确定会签名单，进入节点时固定，全部同意才继续。'
        : '按所选岗位的启用成员解析，多人时一人处理即完成该节点。'
    case 'USER':
      return '按所选人员的当前组织状态解析，离职或停用视为无人可审。'
    default:
      return '可暂缺审批人后保存，但发布前需补全审批人来源。'
  }
}

function fieldFor(fieldId: string) {
  return fields.value.find((item) => item.field === fieldId)
}

function hideValueInput(operator: DesignCondition['operator']) {
  return operator === 'IS_EMPTY' || operator === 'IS_TRUE' || operator === 'IS_FALSE'
}

function fieldTypeOf(fieldId: string) {
  return fieldFor(fieldId)?.type ?? ''
}

function valueInputType(fieldId: string) {
  return fieldTypeOf(fieldId) === 'DATE' ? 'date' : 'text'
}

function optionsFor(fieldId: string) {
  return fieldFor(fieldId)?.options ?? []
}

function usesOptionSelect(fieldId: string) {
  const field = fieldFor(fieldId)
  if (!field || !field.options?.length) return false
  return field.type === 'OPTION' || field.type === 'MULTI_OPTION'
}

function isMultiSelect(fieldId: string, operator: DesignCondition['operator']) {
  const field = fieldFor(fieldId)
  if (!field) return false
  if (field.type === 'MULTI_OPTION') return true
  return field.type === 'OPTION' && operator === 'ONE_OF'
}

function selectedValues(condition: DesignCondition): string[] {
  try {
    return optionThresholdTokens(condition.value)
  } catch {
    return []
  }
}
</script>

<template>
  <p v-if="!node" class="flow-properties__empty">
    点击画布中的审批节点或条件分支编辑属性，点击加号可插入新的节点。
  </p>
  <div v-else class="flow-property-form">
    <div class="flow-node-actions">
      <el-button
        size="small"
        :disabled="!editable || !canMoveUp"
        aria-label="上移节点"
        @click="$emit('moveNode', node.id, -1)"
        >上移</el-button
      >
      <el-button
        size="small"
        :disabled="!editable || !canMoveDown"
        aria-label="下移节点"
        @click="$emit('moveNode', node.id, 1)"
        >下移</el-button
      >
      <el-button
        size="small"
        :disabled="!editable"
        aria-label="复制节点"
        @click="$emit('copyNode', node.id)"
        >复制</el-button
      >
      <el-button
        size="small"
        type="danger"
        :disabled="!editable"
        aria-label="删除节点"
        @click="$emit('removeNode', node.id)"
        >删除</el-button
      >
    </div>
    <template v-if="selectedApproval">
      <div class="flow-property-field">
        <label for="design-node-name">节点名称</label>
        <el-input
          id="design-node-name"
          :model-value="selectedApproval.name"
          :disabled="!editable"
          @update:model-value="$emit('rename', selectedApproval.id, $event)"
        />
      </div>
      <div class="flow-property-field">
        <label for="design-node-source">审批人来源</label>
        <el-select
          id="design-node-source"
          :model-value="selectedApproval.approver.sourceType"
          :disabled="!editable"
          placeholder="请选择审批人来源"
          @update:model-value="$emit('approver', selectedApproval.id, { sourceType: $event })"
        >
          <el-option
            v-for="option in DESIGN_APPROVER_SOURCE_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </div>
      <div v-if="selectedApproval.approver.sourceType === 'ROLE'" class="flow-property-field">
        <label for="design-node-role">角色</label>
        <el-select
          id="design-node-role"
          :model-value="selectedApproval.approver.targetId"
          :disabled="!editable"
          placeholder="请选择角色"
          @update:model-value="$emit('approver', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in roles"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <div v-if="selectedApproval.approver.sourceType === 'POST'" class="flow-property-field">
        <label for="design-node-post">岗位</label>
        <el-select
          id="design-node-post"
          :model-value="selectedApproval.approver.targetId"
          :disabled="!editable"
          placeholder="请选择岗位"
          @update:model-value="$emit('approver', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in posts"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <div v-if="selectedApproval.approver.sourceType === 'USER'" class="flow-property-field">
        <label for="design-node-user">指定人员</label>
        <el-select
          id="design-node-user"
          :model-value="selectedApproval.approver.targetId"
          :disabled="!editable"
          placeholder="请选择人员"
          @update:model-value="$emit('approver', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in userOptions"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <div class="flow-property-field">
        <label for="design-node-backup-source">备用审批人</label>
        <el-select
          id="design-node-backup-source"
          :model-value="designBackupApproverOf(selectedApproval).sourceType"
          :disabled="!editable"
          placeholder="不配置"
          @update:model-value="$emit('backupApprover', selectedApproval.id, { sourceType: $event })"
        >
          <el-option label="不配置" value="" />
          <el-option
            v-for="option in DESIGN_APPROVER_SOURCE_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </div>
      <div
        v-if="designBackupApproverOf(selectedApproval).sourceType === 'ROLE'"
        class="flow-property-field"
      >
        <label for="design-node-backup-role">备用角色</label>
        <el-select
          id="design-node-backup-role"
          :model-value="designBackupApproverOf(selectedApproval).targetId"
          :disabled="!editable"
          placeholder="请选择备用角色"
          @update:model-value="$emit('backupApprover', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in roles"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <div
        v-if="designBackupApproverOf(selectedApproval).sourceType === 'POST'"
        class="flow-property-field"
      >
        <label for="design-node-backup-post">备用岗位</label>
        <el-select
          id="design-node-backup-post"
          :model-value="designBackupApproverOf(selectedApproval).targetId"
          :disabled="!editable"
          placeholder="请选择备用岗位"
          @update:model-value="$emit('backupApprover', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in posts"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <div
        v-if="designBackupApproverOf(selectedApproval).sourceType === 'USER'"
        class="flow-property-field"
      >
        <label for="design-node-backup-user">备用指定人员</label>
        <el-select
          id="design-node-backup-user"
          :model-value="designBackupApproverOf(selectedApproval).targetId"
          :disabled="!editable"
          placeholder="请选择备用人员"
          @update:model-value="$emit('backupApprover', selectedApproval.id, { targetId: $event })"
        >
          <el-option
            v-for="option in userOptions"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <p class="flow-properties__hint">
        仅组织缺员时启用备用审批人（常规规则无法解析到任何启用人员）；仅因排除申请人而无人时仍按自审策略处理，不启用备用人。备用人同样受自审限制；仍无人时阻断并定位节点，修复后可重试。
      </p>
      <p v-if="designBackupApproverOf(selectedApproval).sourceType" class="flow-properties__hint">
        当前备用审批人：{{ designBackupApproverLabel(selectedApproval, { roles, posts, users }) }}
      </p>
      <div class="flow-property-field">
        <label for="design-node-approval-mode">审批方式</label>
        <el-select
          id="design-node-approval-mode"
          :model-value="designApprovalModeOf(selectedApproval)"
          :disabled="!editable"
          @update:model-value="$emit('approvalMode', selectedApproval.id, $event)"
        >
          <el-option
            v-for="option in DESIGN_APPROVAL_MODE_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <p
          v-if="designApprovalModeOf(selectedApproval) === 'COUNTERSIGN'"
          class="flow-properties__hint"
        >
          进入节点时按冻结规则和当时组织确定名单，全员分别表态、全部同意才继续；任一拒绝即终结整条审批，各人可独立转办、前加签或后加签。
        </p>
      </div>
      <div class="flow-property-field">
        <label for="design-node-time-limit">办理时限</label>
        <el-select
          id="design-node-time-limit"
          :model-value="timeLimitSelectValue"
          :disabled="!editable"
          @update:model-value="onTimeLimitSelected"
        >
          <el-option label="不限时" value="" />
          <el-option
            v-for="hours in DESIGN_TIME_LIMIT_PRESETS"
            :key="hours"
            :label="`${hours} 小时`"
            :value="String(hours)"
          />
          <el-option label="自定义" value="custom" />
        </el-select>
        <div v-if="customTimeLimitMode" class="flow-property-field">
          <label for="design-node-time-limit-custom">自定义小时数</label>
          <el-input
            id="design-node-time-limit-custom"
            :model-value="customTimeLimitInput"
            :disabled="!editable"
            placeholder="请输入 1-8760 的整数小时"
            @update:model-value="onCustomTimeLimitInput"
          />
        </div>
        <p class="flow-properties__hint">
          按任务收到时间计算自然时长（含周末与节假日），默认不限时；并行路径与会签节点逐任务计时。到期标记超时并自动催办，此后每
          24 小时最多自动催办一次。
        </p>
      </div>
      <div class="flow-property-field">
        <label for="design-node-self-approval">自审策略</label>
        <el-select
          id="design-node-self-approval"
          :model-value="selectedApproval.selfApproval.mode"
          :disabled="!editable"
          @update:model-value="$emit('selfApproval', selectedApproval.id, { mode: $event })"
        >
          <el-option
            v-for="option in DESIGN_SELF_APPROVAL_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </div>
      <div v-if="selectedApproval.selfApproval.mode === 'TRANSFER'" class="flow-property-field">
        <label for="design-node-transfer-user">转交人</label>
        <el-select
          id="design-node-transfer-user"
          :model-value="selectedApproval.selfApproval.transferUser"
          :disabled="!editable"
          placeholder="请选择转交人"
          @update:model-value="$emit('selfApproval', selectedApproval.id, { transferUser: $event })"
        >
          <el-option
            v-for="option in userOptions"
            :key="option.id"
            :label="option.name || String(option.id)"
            :value="option.id"
          />
        </el-select>
      </div>
      <p
        v-if="selectedApproval.selfApproval.mode === 'ALLOW'"
        role="alert"
        class="flow-properties__warning"
      >
        允许自审存在风险：申请人可以审批自己发起的申请。
      </p>
      <p v-if="optionsError" role="alert" class="flow-properties__error">{{ optionsError }}</p>
      <p class="flow-properties__hint">{{ approverHint(selectedApproval) }}</p>
      <p class="flow-properties__hint">
        当前节点：{{ designApproverLabel(selectedApproval, { roles, posts, users }) }}
      </p>
    </template>
    <template v-else-if="selectedParallel">
      <div class="flow-property-field">
        <label for="design-parallel-name">并行节点名称</label>
        <el-input
          id="design-parallel-name"
          :model-value="selectedParallel.name"
          :disabled="!editable"
          @update:model-value="$emit('rename', selectedParallel.id, $event)"
        />
      </div>
      <p class="flow-properties__hint">
        多条路径同时启动，全部通过后自动汇合；路径内支持顺序、条件、或签与会签，不支持并行嵌套。
      </p>
      <div
        v-for="path in selectedParallel.paths"
        :key="path.id"
        class="parallel-path-editor"
        :data-path-id="path.id"
      >
        <div class="parallel-path-editor__head">
          <el-input
            :model-value="path.name"
            :disabled="!editable"
            aria-label="路径名称"
            @update:model-value="$emit('renamePath', selectedParallel.id, path.id, $event)"
          />
          <el-button
            size="small"
            type="danger"
            :disabled="!editable"
            :aria-label="`删除路径${path.name || path.id}`"
            @click="$emit('removePath', selectedParallel.id, path.id)"
            >删除</el-button
          >
        </div>
        <p class="flow-properties__hint">路径内节点 {{ path.nodes.length }} 个</p>
      </div>
      <el-button
        size="small"
        :disabled="!editable"
        :aria-label="`为并行节点[${selectedParallel.name || selectedParallel.id}]添加路径`"
        @click="$emit('addPath', selectedParallel.id)"
        >+ 路径</el-button
      >
    </template>
    <template v-else-if="selectedCondition">
      <div class="flow-property-field">
        <label for="design-condition-name">条件节点名称</label>
        <el-input
          id="design-condition-name"
          :model-value="selectedCondition.name"
          :disabled="!editable"
          @update:model-value="$emit('rename', selectedCondition.id, $event)"
        />
      </div>
      <p class="flow-properties__hint">
        删除该条件节点将同时移除 {{ conditionImpact.branchCount }} 个分支和
        {{ conditionImpact.childNodeCount }} 个下级节点。
      </p>
      <div
        v-for="(branch, branchIndex) in selectedCondition.branches"
        :key="branch.id"
        class="branch-editor"
        :class="{
          'is-dragging': draggingBranch?.branchId === branch.id,
          'is-drag-over': dragOverBranchId === branch.id,
        }"
        :data-branch-id="branch.id"
        @dragover="branchDragOver(selectedCondition.id, branch.id, $event)"
        @drop="branchDrop(selectedCondition.id, branch.id, branchIndex, $event)"
      >
        <div class="branch-editor__head">
          <div class="branch-editor__name-row">
            <span
              class="branch-editor__drag-handle"
              :draggable="editable"
              :aria-label="`拖动调整分支${branch.name || branch.id}优先级`"
              :title="editable ? '拖动调整分支优先级' : ''"
              data-drag-handle="branch"
              @dragstart="branchDragStart(selectedCondition.id, branch.id, $event)"
              @dragend="branchDragEnd"
              >⋮⋮</span
            >
            <el-input
              :model-value="branch.name"
              :disabled="!editable"
              :aria-label="`分支名称`"
              @update:model-value="$emit('renameBranch', selectedCondition.id, branch.id, $event)"
            />
          </div>
          <div class="branch-editor__actions">
            <el-button
              size="small"
              :disabled="!editable || branchIndex === 0"
              :aria-label="`上移分支${branch.name || branch.id}`"
              @click="$emit('moveBranch', selectedCondition.id, branch.id, -1)"
              >上移</el-button
            >
            <el-button
              size="small"
              :disabled="!editable || branchIndex === selectedCondition.branches.length - 1"
              :aria-label="`下移分支${branch.name || branch.id}`"
              @click="$emit('moveBranch', selectedCondition.id, branch.id, 1)"
              >下移</el-button
            >
            <el-button
              size="small"
              type="danger"
              :disabled="!editable"
              :aria-label="`删除分支${branch.name || branch.id}`"
              @click="$emit('removeBranch', selectedCondition.id, branch.id)"
              >删除</el-button
            >
          </div>
        </div>
        <p class="branch-editor__priority">
          优先级 {{ branchIndex + 1 }}（按显示顺序只走第一条命中路径）
        </p>
        <p
          v-if="branchImpactOf(selectedCondition.id, branch.id).nodeCount > 0"
          class="branch-editor__impact"
        >
          删除将影响 {{ branchImpactOf(selectedCondition.id, branch.id).nodeCount }} 个节点
        </p>
        <div v-for="(group, groupIndex) in branch.groups" :key="groupIndex" class="condition-group">
          <p class="condition-group__title">
            {{
              branch.groups.length > 1 ? `条件组 ${groupIndex + 1}（组间任一满足）` : '组内全部满足'
            }}
          </p>
          <div
            v-for="(condition, conditionIndex) in group.conditions"
            :key="conditionIndex"
            class="condition-row"
          >
            <el-select
              :model-value="condition.field"
              :disabled="!editable"
              placeholder="选择条件字段"
              aria-label="条件字段"
              @update:model-value="
                $emit(
                  'updateCondition',
                  selectedCondition.id,
                  branch.id,
                  groupIndex,
                  conditionIndex,
                  {
                    field: $event,
                    operator: '',
                  },
                )
              "
            >
              <el-option
                v-for="field in fields"
                :key="field.field"
                :label="field.label"
                :value="field.field"
              />
            </el-select>
            <el-select
              :model-value="condition.operator"
              :disabled="!editable"
              placeholder="比较方式"
              aria-label="比较方式"
              @update:model-value="
                $emit(
                  'updateCondition',
                  selectedCondition.id,
                  branch.id,
                  groupIndex,
                  conditionIndex,
                  {
                    operator: $event,
                    valueTo: $event === 'BETWEEN' ? condition.valueTo : '',
                  },
                )
              "
            >
              <el-option
                v-for="option in conditionOperatorOptions(fieldFor(condition.field))"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
            <template v-if="!hideValueInput(condition.operator)">
              <el-select
                v-if="usesOptionSelect(condition.field)"
                :model-value="
                  isMultiSelect(condition.field, condition.operator)
                    ? selectedValues(condition)
                    : condition.value
                "
                :multiple="isMultiSelect(condition.field, condition.operator)"
                :disabled="!editable"
                placeholder="选择选项"
                aria-label="判断阈值"
                @update:model-value="
                  $emit(
                    'updateCondition',
                    selectedCondition.id,
                    branch.id,
                    groupIndex,
                    conditionIndex,
                    {
                      value: Array.isArray($event) ? JSON.stringify($event) : String($event ?? ''),
                    },
                  )
                "
              >
                <el-option
                  v-for="option in optionsFor(condition.field)"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
              <el-input
                v-else
                :model-value="condition.value"
                :disabled="!editable"
                :type="valueInputType(condition.field)"
                :placeholder="fieldTypeOf(condition.field) === 'DATE' ? 'YYYY-MM-DD' : '阈值'"
                aria-label="判断阈值"
                @update:model-value="
                  $emit(
                    'updateCondition',
                    selectedCondition.id,
                    branch.id,
                    groupIndex,
                    conditionIndex,
                    {
                      value: $event,
                    },
                  )
                "
              />
              <el-input
                v-if="condition.operator === 'BETWEEN'"
                :model-value="condition.valueTo"
                :disabled="!editable"
                :type="valueInputType(condition.field)"
                placeholder="区间上限"
                aria-label="区间上限"
                @update:model-value="
                  $emit(
                    'updateCondition',
                    selectedCondition.id,
                    branch.id,
                    groupIndex,
                    conditionIndex,
                    {
                      valueTo: $event,
                    },
                  )
                "
              />
            </template>
            <el-button
              size="small"
              :disabled="!editable"
              aria-label="删除判断条件"
              @click="
                $emit(
                  'removeBranchCondition',
                  selectedCondition.id,
                  branch.id,
                  groupIndex,
                  conditionIndex,
                )
              "
              >删除</el-button
            >
          </div>
          <el-button
            size="small"
            :disabled="!editable"
            @click="$emit('addBranchCondition', selectedCondition.id, branch.id, groupIndex)"
            >添加条件</el-button
          >
        </div>
        <el-button
          size="small"
          :disabled="!editable"
          @click="$emit('addBranchConditionGroup', selectedCondition.id, branch.id)"
          >添加条件组（任一满足）</el-button
        >
      </div>
      <div
        v-if="selectedCondition.defaultBranch"
        class="branch-editor branch-editor--default"
        data-default-branch="true"
        :data-branch-id="selectedCondition.defaultBranch.id"
        aria-label="默认分支固定末尾，不可拖动或删除"
      >
        <p class="branch-editor__default-title">默认分支（固定末尾，不可删除）</p>
        <p class="branch-editor__priority">
          所有条件正常判断且无分支命中时走默认分支；异常不会走默认分支。
        </p>
      </div>
      <el-button
        size="small"
        :disabled="!editable"
        aria-label="添加条件分支"
        @click="$emit('addBranch', selectedCondition.id)"
        >添加条件分支</el-button
      >
    </template>
  </div>
</template>

<style lang="scss" scoped>
.flow-properties__empty,
.flow-properties__hint {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
  line-height: 1.5;
}

.flow-properties__error {
  margin: 8px 0 0;
  color: var(--ls-danger);
  font-size: 13px;
}

.flow-properties__warning {
  margin: 0;
  color: var(--ls-warning);
  font-size: 13px;
  line-height: 1.5;
}

.flow-property-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.flow-node-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.flow-property-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.flow-property-field label {
  font-size: 13px;
  font-weight: 500;
  color: var(--ls-text-secondary);
}

.condition-editor {
  gap: 14px;
}

.branch-editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
}

.branch-editor--default {
  border-style: dashed;
}

.parallel-path-editor {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
}

.parallel-path-editor__head {
  display: flex;
  align-items: center;
  gap: 6px;
}

.branch-editor.is-dragging {
  opacity: 0.55;
}

.branch-editor.is-drag-over {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 1px var(--ls-primary);
}

.branch-editor__head {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.branch-editor__name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.branch-editor__drag-handle {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 28px;
  border-radius: var(--ls-radius-sm, 8px);
  color: var(--ls-text-muted);
  cursor: grab;
  user-select: none;
}

.branch-editor__drag-handle:active {
  cursor: grabbing;
}

.branch-editor__actions {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}

.branch-editor__priority,
.branch-editor__impact {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.branch-editor__impact {
  color: var(--ls-warning);
}

.branch-editor__default-title {
  margin: 0;
  font-weight: 600;
  font-size: 13px;
  color: var(--ls-text-primary);
}

.condition-group {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.condition-group__title {
  margin: 0;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.condition-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
</style>
