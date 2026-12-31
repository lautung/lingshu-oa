<script setup lang="ts">
import { nextTick, ref } from 'vue'
import {
  MAX_CONDITION_DEPTH,
  conditionSummary,
  designApprovalModeOf,
  designApproverLabel,
  isApprovalNode,
  isConditionNode,
  type ConditionBranch,
  type ConditionNode,
  type DesignConditionField,
} from '@/config/process-design'

defineOptions({ name: 'ProcessDesignBranches' })

const props = defineProps<{
  node: ConditionNode
  depth: number
  selectedNodeId: string
  selectedNodeIds?: readonly string[]
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
}>()

const emit = defineEmits<{
  select: [nodeId: string]
  toggleSelect: [nodeId: string]
  addBranchApproval: [conditionId: string, branchId: string]
  addConditionInBranch: [conditionId: string, branchId: string]
  reorderBranch: [conditionId: string, branchId: string, targetIndex: number]
}>()

const fields = () => props.conditionFields ?? []

function branchSummary(groups: ConditionBranch['groups']): string {
  return conditionSummary(groups, fields())
}

function selectNode(nodeId: string) {
  emit('select', nodeId)
}

function isNodeSelected(nodeId: string): boolean {
  return (props.selectedNodeIds ?? []).includes(nodeId)
}

function toggleNodeSelect(nodeId: string, event: Event) {
  emit('toggleSelect', nodeId)
  const input = event.target as HTMLInputElement | null
  void nextTick(() => {
    if (input) input.checked = isNodeSelected(nodeId)
  })
}

function forwardToggleSelect(nodeId: string) {
  emit('toggleSelect', nodeId)
}

function addApproval(conditionId: string, branchId: string) {
  emit('addBranchApproval', conditionId, branchId)
}

function addCondition(conditionId: string, branchId: string) {
  emit('addConditionInBranch', conditionId, branchId)
}

const draggingBranch = ref<{ conditionId: string; branchId: string } | null>(null)
const dragOverBranchId = ref('')

function branchDragStart(conditionId: string, branchId: string, event: DragEvent): void {
  if (!props.editable || props.node.defaultBranch?.id === branchId) {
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
  if (props.node.defaultBranch?.id === branchId) return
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
  if (props.node.defaultBranch?.id === branchId) return
  if (dragging.branchId === branchId) return
  emit('reorderBranch', conditionId, dragging.branchId, targetIndex)
}

function branchDragEnd(): void {
  draggingBranch.value = null
  dragOverBranchId.value = ''
}

function reorderBranch(conditionId: string, branchId: string, targetIndex: number): void {
  emit('reorderBranch', conditionId, branchId, targetIndex)
}
</script>

<template>
  <div class="flow-branches">
    <div
      v-for="(branch, branchIndex) in node.branches"
      :key="branch.id"
      class="flow-branch"
      :class="{
        'is-dragging': draggingBranch?.branchId === branch.id,
        'is-drag-over': dragOverBranchId === branch.id,
      }"
      :data-branch-id="branch.id"
      @dragover="branchDragOver(node.id, branch.id, $event)"
      @drop="branchDrop(node.id, branch.id, branchIndex, $event)"
    >
      <div class="flow-branch__head">
        <span
          class="flow-branch__drag-handle"
          :draggable="editable"
          :aria-label="`拖动调整分支${branch.name || branch.id}优先级`"
          :title="editable ? '拖动调整分支优先级' : ''"
          data-drag-handle="branch"
          @dragstart="branchDragStart(node.id, branch.id, $event)"
          @dragend="branchDragEnd"
          >⋮⋮</span
        >
        <span class="flow-branch__name">{{ branch.name || branch.id }}</span>
        <span class="flow-branch__summary">{{ branchSummary(branch.groups) }}</span>
      </div>
      <div class="flow-branch__nodes">
        <template v-for="child in branch.nodes" :key="child.id">
          <div
            v-if="isApprovalNode(child)"
            class="flow-node flow-node--approval flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            role="button"
            :tabindex="editable ? 0 : -1"
            :aria-disabled="editable ? undefined : 'true'"
            @click.stop="editable && selectNode(child.id)"
            @keydown.enter.stop="editable && selectNode(child.id)"
          >
            <input
              v-if="editable"
              type="checkbox"
              class="flow-node__select"
              :checked="isNodeSelected(child.id)"
              :aria-label="`选择节点${child.name || child.id}`"
              @click.stop
              @change="toggleNodeSelect(child.id, $event)"
            />
            <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
            <span class="flow-node__meta"
              >{{ designApproverLabel(child, { roles, posts, users })
              }}<template v-if="designApprovalModeOf(child) === 'COUNTERSIGN'">
                · 会签</template
              ></span
            >
          </div>
          <div
            v-else-if="isConditionNode(child)"
            class="flow-node flow-node--condition flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            role="button"
            :tabindex="editable ? 0 : -1"
            @click.stop="editable && selectNode(child.id)"
            @keydown.enter.stop="editable && selectNode(child.id)"
          >
            <input
              v-if="editable"
              type="checkbox"
              class="flow-node__select"
              :checked="isNodeSelected(child.id)"
              :aria-label="`选择节点${child.name || child.id}`"
              @click.stop
              @change="toggleNodeSelect(child.id, $event)"
            />
            <span class="flow-node__name">{{ child.name || '未命名条件分支' }}</span>
            <span class="flow-node__meta">条件分支 · 第 {{ depth + 1 }} 层 · 按顺序首条命中</span>
            <ProcessDesignBranches
              :node="child"
              :depth="depth + 1"
              :selected-node-id="selectedNodeId"
              :selected-node-ids="selectedNodeIds"
              :editable="editable"
              :roles="roles"
              :posts="posts"
              :users="users"
              :condition-fields="conditionFields"
              @select="selectNode"
              @toggle-select="forwardToggleSelect"
              @add-branch-approval="addApproval"
              @add-condition-in-branch="addCondition"
              @reorder-branch="reorderBranch"
            />
          </div>
        </template>
        <div class="flow-branch__actions">
          <el-button
            size="small"
            :disabled="!editable"
            :aria-label="`在分支[${branch.name || branch.id}]添加审批节点`"
            @click.stop="addApproval(node.id, branch.id)"
            >+ 审批</el-button
          >
          <el-button
            size="small"
            :disabled="!editable"
            :aria-label="`在分支[${branch.name || branch.id}]添加条件分支`"
            @click.stop="addCondition(node.id, branch.id)"
            >+ 条件分支</el-button
          >
        </div>
        <p v-if="depth >= MAX_CONDITION_DEPTH" class="flow-branch__hint">
          最多嵌套三层，分支内不能再添加条件分支
        </p>
      </div>
    </div>
    <div
      v-if="node.defaultBranch"
      class="flow-branch flow-branch--default"
      data-default-branch="true"
      :data-branch-id="node.defaultBranch.id"
      aria-label="默认分支固定末尾，不可拖动或删除"
    >
      <div class="flow-branch__head">
        <span class="flow-branch__name">默认分支（固定末尾，不可删除）</span>
      </div>
      <div class="flow-branch__nodes">
        <template v-for="child in node.defaultBranch.nodes" :key="child.id">
          <div
            v-if="isApprovalNode(child)"
            class="flow-node flow-node--approval flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            role="button"
            :tabindex="editable ? 0 : -1"
            :aria-disabled="editable ? undefined : 'true'"
            @click.stop="editable && selectNode(child.id)"
            @keydown.enter.stop="editable && selectNode(child.id)"
          >
            <input
              v-if="editable"
              type="checkbox"
              class="flow-node__select"
              :checked="isNodeSelected(child.id)"
              :aria-label="`选择节点${child.name || child.id}`"
              @click.stop
              @change="toggleNodeSelect(child.id, $event)"
            />
            <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
            <span class="flow-node__meta"
              >{{ designApproverLabel(child, { roles, posts, users })
              }}<template v-if="designApprovalModeOf(child) === 'COUNTERSIGN'">
                · 会签</template
              ></span
            >
          </div>
          <div
            v-else-if="isConditionNode(child)"
            class="flow-node flow-node--condition flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            role="button"
            :tabindex="editable ? 0 : -1"
            @click.stop="editable && selectNode(child.id)"
            @keydown.enter.stop="editable && selectNode(child.id)"
          >
            <input
              v-if="editable"
              type="checkbox"
              class="flow-node__select"
              :checked="isNodeSelected(child.id)"
              :aria-label="`选择节点${child.name || child.id}`"
              @click.stop
              @change="toggleNodeSelect(child.id, $event)"
            />
            <span class="flow-node__name">{{ child.name || '未命名条件分支' }}</span>
            <span class="flow-node__meta">条件分支 · 第 {{ depth + 1 }} 层 · 按顺序首条命中</span>
            <ProcessDesignBranches
              :node="child"
              :depth="depth + 1"
              :selected-node-id="selectedNodeId"
              :selected-node-ids="selectedNodeIds"
              :editable="editable"
              :roles="roles"
              :posts="posts"
              :users="users"
              :condition-fields="conditionFields"
              @select="selectNode"
              @toggle-select="forwardToggleSelect"
              @add-branch-approval="addApproval"
              @add-condition-in-branch="addCondition"
              @reorder-branch="reorderBranch"
            />
          </div>
        </template>
        <div class="flow-branch__actions">
          <el-button
            size="small"
            :disabled="!editable"
            aria-label="在默认分支添加审批节点"
            @click.stop="addApproval(node.id, node.defaultBranch.id)"
            >+ 审批</el-button
          >
          <el-button
            size="small"
            :disabled="!editable"
            aria-label="在默认分支添加条件分支"
            @click.stop="addCondition(node.id, node.defaultBranch.id)"
            >+ 条件分支</el-button
          >
        </div>
        <p v-if="depth >= MAX_CONDITION_DEPTH" class="flow-branch__hint">
          最多嵌套三层，分支内不能再添加条件分支
        </p>
      </div>
    </div>
    <p v-else class="flow-branch__missing">缺少默认分支，发布前需补齐</p>
  </div>
</template>

<style lang="scss" scoped>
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

.flow-branch.is-dragging {
  opacity: 0.55;
}

.flow-branch.is-drag-over {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 1px var(--ls-primary);
}

.flow-branch__drag-handle {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  color: var(--ls-text-muted);
  cursor: grab;
  user-select: none;
}

.flow-branch__drag-handle:active {
  cursor: grabbing;
}

.flow-branch__nodes {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: stretch;
}

.flow-branch__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.flow-branch__hint,
.flow-branch__missing {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.flow-branch__missing {
  color: var(--ls-danger);
}

.flow-node {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 8px 10px;
  border-radius: var(--ls-radius-md, 10px);
  border: 1px solid var(--ls-border);
  background: var(--ls-surface);
  color: var(--ls-text-primary);
  font-size: 13px;
  text-align: center;
}

.flow-node--condition {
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

.flow-node--approval {
  cursor: pointer;
}

.flow-node--approval:hover:not(:disabled) {
  border-color: var(--ls-primary);
}

.flow-node--approval[aria-disabled='true'],
.flow-node--condition[aria-disabled='true'] {
  cursor: not-allowed;
  opacity: 0.7;
}

.flow-node__select {
  position: absolute;
  top: 6px;
  left: 6px;
  margin: 0;
  cursor: pointer;
}

.flow-node--approval.is-selected,
.flow-node--condition.is-selected {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 2px var(--ls-primary-tint, transparent);
}

.flow-node__name {
  font-weight: 600;
}

.flow-node__meta {
  font-size: 12px;
  color: var(--ls-text-muted);
}
</style>
