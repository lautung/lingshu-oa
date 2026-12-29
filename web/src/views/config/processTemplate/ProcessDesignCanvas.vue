<script setup lang="ts">
import { computed } from 'vue'
import {
  DESIGN_APPROVER_SOURCE_OPTIONS,
  DESIGN_CONDITION_OPERATORS,
  DESIGN_SELF_APPROVAL_OPTIONS,
  conditionSummary,
  findDesignNode,
  isApprovalNode,
  isConditionNode,
  type ApprovalNode,
  type ConditionBranch,
  type ConditionNode,
  type DesignCondition,
  type DesignConditionField,
  type DesignDefinition,
  type DesignNode,
  type DesignNodeApprover,
  type DesignNodeSelfApproval,
} from '@/config/process-design'

const props = defineProps<{
  design: DesignDefinition
  selectedNodeId: string
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
  optionsError?: string
}>()

const emit = defineEmits<{
  add: [afterNodeId?: string]
  addCondition: [afterNodeId?: string]
  select: [nodeId: string]
  rename: [nodeId: string, name: string]
  approver: [nodeId: string, change: Partial<DesignNodeApprover>]
  selfApproval: [nodeId: string, change: Partial<DesignNodeSelfApproval>]
  addBranchApproval: [conditionId: string, branchId: string]
  addBranch: [conditionId: string]
  removeBranch: [conditionId: string, branchId: string]
  moveBranch: [conditionId: string, branchId: string, offset: number]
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
const selectedNode = computed<DesignNode | null>(() =>
  findDesignNode(props.design, props.selectedNodeId),
)
const selectedApproval = computed<ApprovalNode | null>(() =>
  selectedNode.value && isApprovalNode(selectedNode.value) ? selectedNode.value : null,
)
const selectedCondition = computed<ConditionNode | null>(() =>
  selectedNode.value && isConditionNode(selectedNode.value) ? selectedNode.value : null,
)

function approverLabel(node: ApprovalNode): string {
  const { sourceType, targetId } = node.approver
  if (!sourceType) return '未配置审批人'
  if (sourceType === 'DEPT_LEADER') return '部门负责人'
  const options =
    sourceType === 'ROLE' ? props.roles : sourceType === 'POST' ? props.posts : userOptions.value
  const target = options.find((option) => String(option.id) === String(targetId))
  const name = target?.name || (targetId === '' ? '未选择目标' : String(targetId))
  const label = sourceType === 'ROLE' ? '角色' : sourceType === 'POST' ? '岗位' : '指定人员'
  return `${label}：${name}`
}

function approverHint(node: ApprovalNode): string {
  switch (node.approver.sourceType) {
    case 'DEPT_LEADER':
      return '按发起人所在部门的负责人解析。'
    case 'ROLE':
      return '按所选角色的启用成员解析，多人时一人处理即完成该节点。'
    case 'POST':
      return '按所选岗位的启用成员解析，多人时一人处理即完成该节点。'
    case 'USER':
      return '按所选人员的当前组织状态解析，离职或停用视为无人可审。'
    default:
      return '可暂缺审批人后保存，但发布前需补全审批人来源。'
  }
}

function branchSummary(groups: ConditionBranch['groups']): string {
  return conditionSummary(groups, fields.value)
}

function fieldFor(fieldId: string) {
  return fields.value.find((item) => item.field === fieldId)
}

function operatorsFor(fieldId: string) {
  const field = fieldFor(fieldId)
  if (!field) return DESIGN_CONDITION_OPERATORS.slice()
  return DESIGN_CONDITION_OPERATORS.filter((option) => field.operators.includes(option.value))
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
  return condition.value.split(/[\s,，;；]+/).filter((value) => value.length > 0)
}

function updateCondition(
  conditionId: string,
  branchId: string,
  groupIndex: number,
  conditionIndex: number,
  change: Partial<DesignCondition>,
) {
  emit('updateCondition', conditionId, branchId, groupIndex, conditionIndex, change)
}

function updateOptionValue(
  conditionId: string,
  branchId: string,
  groupIndex: number,
  conditionIndex: number,
  value: string | string[],
) {
  updateCondition(conditionId, branchId, groupIndex, conditionIndex, {
    value: Array.isArray(value) ? value.join(',') : String(value ?? ''),
  })
}

function addApprovalInBranch(conditionId: string, branchId: string) {
  emit('addBranchApproval', conditionId, branchId)
}
</script>

<template>
  <div class="flow-designer">
    <div class="flow-canvas" aria-label="流程画布">
      <div class="flow-node flow-node--terminal">开始</div>
      <template v-for="node in design.nodes" :key="node.id">
        <div class="flow-connector">
          <el-button
            circle
            size="small"
            :disabled="!editable"
            aria-label="在节点后插入审批节点"
            @click="$emit('add', node.id)"
            >+</el-button
          >
          <el-button
            size="small"
            :disabled="!editable"
            aria-label="在节点后添加条件分支"
            @click="$emit('addCondition', node.id)"
            >条件分支</el-button
          >
        </div>
        <button
          v-if="isApprovalNode(node)"
          type="button"
          class="flow-node flow-node--approval"
          :class="{ 'is-selected': node.id === selectedNodeId }"
          :data-node-id="node.id"
          :disabled="!editable"
          @click="$emit('select', node.id)"
        >
          <span class="flow-node__name">{{ node.name || '未命名节点' }}</span>
          <span class="flow-node__meta">{{ approverLabel(node) }}</span>
        </button>
        <div
          v-else
          class="flow-node flow-node--condition"
          :class="{ 'is-selected': node.id === selectedNodeId }"
          :data-node-id="node.id"
          role="button"
          tabindex="0"
          @click="$emit('select', node.id)"
          @keydown.enter="$emit('select', node.id)"
        >
          <span class="flow-node__name">{{ node.name || '未命名条件分支' }}</span>
          <span class="flow-node__meta">条件分支 · 按顺序首条命中</span>
          <div class="flow-branches">
            <div
              v-for="branch in node.branches"
              :key="branch.id"
              class="flow-branch"
              :data-branch-id="branch.id"
            >
              <div class="flow-branch__head">
                <span class="flow-branch__name">{{ branch.name || branch.id }}</span>
                <span class="flow-branch__summary">{{ branchSummary(branch.groups) }}</span>
              </div>
              <div class="flow-branch__nodes">
                <template v-for="child in branch.nodes" :key="child.id">
                  <button
                    v-if="isApprovalNode(child)"
                    type="button"
                    class="flow-node flow-node--approval flow-node--nested"
                    :class="{ 'is-selected': child.id === selectedNodeId }"
                    :data-node-id="child.id"
                    :disabled="!editable"
                    @click.stop="$emit('select', child.id)"
                  >
                    <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
                    <span class="flow-node__meta">{{ approverLabel(child) }}</span>
                  </button>
                  <div
                    v-else
                    class="flow-node flow-node--condition flow-node--nested"
                    :class="{ 'is-selected': child.id === selectedNodeId }"
                    :data-node-id="child.id"
                    role="button"
                    tabindex="0"
                    @click.stop="$emit('select', child.id)"
                    @keydown.enter.stop="$emit('select', child.id)"
                  >
                    <span class="flow-node__name">{{ child.name || '未命名条件分支' }}</span>
                    <span class="flow-node__meta">条件分支</span>
                  </div>
                </template>
                <el-button
                  size="small"
                  :disabled="!editable"
                  :aria-label="`在分支[${branch.name || branch.id}]添加审批节点`"
                  @click.stop="addApprovalInBranch(node.id, branch.id)"
                  >+ 审批</el-button
                >
              </div>
            </div>
            <div
              v-if="node.defaultBranch"
              class="flow-branch flow-branch--default"
              :data-branch-id="node.defaultBranch.id"
            >
              <div class="flow-branch__head">
                <span class="flow-branch__name">默认分支（固定末尾，不可删除）</span>
              </div>
              <div class="flow-branch__nodes">
                <template v-for="child in node.defaultBranch.nodes" :key="child.id">
                  <button
                    v-if="isApprovalNode(child)"
                    type="button"
                    class="flow-node flow-node--approval flow-node--nested"
                    :class="{ 'is-selected': child.id === selectedNodeId }"
                    :data-node-id="child.id"
                    :disabled="!editable"
                    @click.stop="$emit('select', child.id)"
                  >
                    <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
                    <span class="flow-node__meta">{{ approverLabel(child) }}</span>
                  </button>
                  <div
                    v-else
                    class="flow-node flow-node--condition flow-node--nested"
                    :class="{ 'is-selected': child.id === selectedNodeId }"
                    :data-node-id="child.id"
                    role="button"
                    tabindex="0"
                    @click.stop="$emit('select', child.id)"
                    @keydown.enter.stop="$emit('select', child.id)"
                  >
                    <span class="flow-node__name">{{ child.name || '未命名条件分支' }}</span>
                    <span class="flow-node__meta">条件分支</span>
                  </div>
                </template>
                <el-button
                  size="small"
                  :disabled="!editable"
                  aria-label="在默认分支添加审批节点"
                  @click.stop="addApprovalInBranch(node.id, node.defaultBranch.id)"
                  >+ 审批</el-button
                >
              </div>
            </div>
            <p v-else class="flow-branch__missing">缺少默认分支，发布前需补齐</p>
          </div>
        </div>
      </template>
      <div class="flow-connector">
        <el-button
          circle
          size="small"
          :disabled="!editable"
          aria-label="添加审批节点"
          @click="$emit('add')"
          >+</el-button
        >
        <el-button
          size="small"
          :disabled="!editable"
          aria-label="添加条件分支"
          @click="$emit('addCondition')"
          >条件分支</el-button
        >
      </div>
      <div class="flow-node flow-node--terminal">结束</div>
    </div>

    <aside class="flow-properties" aria-label="节点属性">
      <h3>节点属性</h3>
      <p v-if="!selectedNode" class="flow-properties__empty">
        点击画布中的审批节点或条件分支编辑属性，点击加号可插入新的节点。
      </p>
      <div v-else-if="selectedApproval" class="flow-property-form">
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
            @update:model-value="
              $emit('selfApproval', selectedApproval.id, { transferUser: $event })
            "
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
      </div>
      <div v-else-if="selectedCondition" class="flow-property-form condition-editor">
        <div class="flow-property-field">
          <label for="design-condition-name">条件节点名称</label>
          <el-input
            id="design-condition-name"
            :model-value="selectedCondition.name"
            :disabled="!editable"
            @update:model-value="$emit('rename', selectedCondition.id, $event)"
          />
        </div>
        <div
          v-for="(branch, branchIndex) in selectedCondition.branches"
          :key="branch.id"
          class="branch-editor"
          :data-branch-id="branch.id"
        >
          <div class="branch-editor__head">
            <el-input
              :model-value="branch.name"
              :disabled="!editable"
              :aria-label="`分支名称`"
              @update:model-value="$emit('renameBranch', selectedCondition.id, branch.id, $event)"
            />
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
          <div
            v-for="(group, groupIndex) in branch.groups"
            :key="groupIndex"
            class="condition-group"
          >
            <p class="condition-group__title">
              {{
                branch.groups.length > 1
                  ? `条件组 ${groupIndex + 1}（组间任一满足）`
                  : '组内全部满足'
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
                  updateCondition(selectedCondition.id, branch.id, groupIndex, conditionIndex, {
                    field: $event,
                    operator: '',
                  })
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
                  updateCondition(selectedCondition.id, branch.id, groupIndex, conditionIndex, {
                    operator: $event,
                    valueTo: $event === 'BETWEEN' ? condition.valueTo : '',
                  })
                "
              >
                <el-option
                  v-for="option in operatorsFor(condition.field)"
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
                    updateOptionValue(
                      selectedCondition.id,
                      branch.id,
                      groupIndex,
                      conditionIndex,
                      $event,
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
                    updateCondition(selectedCondition.id, branch.id, groupIndex, conditionIndex, {
                      value: $event,
                    })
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
                    updateCondition(selectedCondition.id, branch.id, groupIndex, conditionIndex, {
                      valueTo: $event,
                    })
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
        <div v-if="selectedCondition.defaultBranch" class="branch-editor branch-editor--default">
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
      </div>
    </aside>
  </div>
</template>

<style lang="scss" scoped>
.flow-designer {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 16px;
  align-items: start;
}

.flow-canvas {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 16px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
  min-height: 320px;
}

.flow-node {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  width: min(240px, 100%);
  padding: 10px 14px;
  border-radius: var(--ls-radius-md, 10px);
  border: 1px solid var(--ls-border);
  background: var(--ls-surface);
  color: var(--ls-text-primary);
  font-size: 13px;
  text-align: center;
}

.flow-node--terminal {
  width: auto;
  padding: 6px 16px;
  border-radius: var(--ls-radius-pill, 999px);
  color: var(--ls-text-secondary);
}

.flow-node--approval {
  cursor: pointer;
}

.flow-node--approval:hover:not(:disabled) {
  border-color: var(--ls-primary);
}

.flow-node--approval.is-selected,
.flow-node--condition.is-selected {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 2px var(--ls-primary-tint, transparent);
}

.flow-node--approval:disabled {
  cursor: not-allowed;
  opacity: 0.7;
}

.flow-node--condition {
  width: min(560px, 100%);
  align-items: stretch;
  text-align: left;
  cursor: pointer;
  gap: 8px;
}

.flow-node--nested {
  width: 100%;
  padding: 6px 10px;
  font-size: 12px;
}

.flow-branches {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.flow-branch {
  padding: 8px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface);
}

.flow-branch--default {
  border-style: dashed;
}

.flow-branch__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 6px;
}

.flow-branch__name {
  font-weight: 600;
  font-size: 12px;
}

.flow-branch__summary {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.flow-branch__nodes {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: stretch;
}

.flow-branch__missing {
  margin: 0;
  color: var(--ls-danger);
  font-size: 12px;
}

.flow-node__name {
  font-weight: 600;
}

.flow-node__meta {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.flow-connector {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 34px;
}

.flow-properties {
  padding: 14px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface);
}

.flow-properties h3 {
  margin: 0 0 10px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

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

.branch-editor__head {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.branch-editor__actions {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}

.branch-editor__priority {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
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

@media (max-width: 900px) {
  .flow-designer {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
