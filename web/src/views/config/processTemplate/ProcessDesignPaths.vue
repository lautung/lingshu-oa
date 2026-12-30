<script setup lang="ts">
import {
  designApprovalModeOf,
  designApproverLabel,
  isApprovalNode,
  isConditionNode,
  type DesignConditionField,
  type ParallelNode,
} from '@/config/process-design'
import ProcessDesignBranches from './ProcessDesignBranches.vue'

defineOptions({ name: 'ProcessDesignPaths' })

defineProps<{
  node: ParallelNode
  selectedNodeId: string
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
}>()

const emit = defineEmits<{
  select: [nodeId: string]
  addApproval: [parallelId: string, pathId: string]
  addCondition: [parallelId: string, pathId: string]
  renamePath: [parallelId: string, pathId: string, name: string]
  removePath: [parallelId: string, pathId: string]
  addPath: [parallelId: string]
  addBranchApproval: [conditionId: string, branchId: string]
  addConditionInBranch: [conditionId: string, branchId: string]
  reorderBranch: [conditionId: string, branchId: string, targetIndex: number]
}>()

function selectNode(nodeId: string) {
  emit('select', nodeId)
}

function addApproval(parallelId: string, pathId: string) {
  emit('addApproval', parallelId, pathId)
}

function addCondition(parallelId: string, pathId: string) {
  emit('addCondition', parallelId, pathId)
}

function renamePath(parallelId: string, pathId: string, name: string) {
  emit('renamePath', parallelId, pathId, name)
}

function removePath(parallelId: string, pathId: string) {
  emit('removePath', parallelId, pathId)
}

function addPath(parallelId: string) {
  emit('addPath', parallelId)
}

function forwardBranchApproval(conditionId: string, branchId: string) {
  emit('addBranchApproval', conditionId, branchId)
}

function forwardConditionInBranch(conditionId: string, branchId: string) {
  emit('addConditionInBranch', conditionId, branchId)
}

function forwardReorderBranch(conditionId: string, branchId: string, targetIndex: number) {
  emit('reorderBranch', conditionId, branchId, targetIndex)
}
</script>

<template>
  <div class="flow-paths" :data-parallel-id="node.id" @click.stop>
    <div
      v-for="path in node.paths"
      :key="path.id"
      class="flow-path"
      :data-path-id="path.id"
      :aria-label="`并行路径${path.name || path.id}`"
    >
      <div class="flow-path__head">
        <template v-if="editable">
          <el-input
            :model-value="path.name"
            :aria-label="`路径名称`"
            @update:model-value="renamePath(node.id, path.id, $event)"
          />
        </template>
        <span v-else class="flow-path__name">{{ path.name || path.id }}</span>
        <el-button
          size="small"
          type="danger"
          :disabled="!editable"
          :aria-label="`删除路径${path.name || path.id}`"
          @click="removePath(node.id, path.id)"
          >删除</el-button
        >
      </div>
      <div class="flow-path__nodes">
        <template v-for="child in path.nodes" :key="child.id">
          <button
            v-if="isApprovalNode(child)"
            type="button"
            class="flow-node flow-node--approval flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            :disabled="!editable"
            @click.stop="selectNode(child.id)"
          >
            <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
            <span class="flow-node__meta"
              >{{ designApproverLabel(child, { roles, posts, users })
              }}<template v-if="designApprovalModeOf(child) === 'COUNTERSIGN'">
                · 会签</template
              ></span
            >
          </button>
          <div
            v-else-if="isConditionNode(child)"
            class="flow-node flow-node--condition flow-node--nested"
            :class="{ 'is-selected': child.id === selectedNodeId }"
            :data-node-id="child.id"
            role="button"
            tabindex="0"
            @click.stop="selectNode(child.id)"
            @keydown.enter.stop="selectNode(child.id)"
          >
            <span class="flow-node__name">{{ child.name || '未命名条件分支' }}</span>
            <span class="flow-node__meta">条件分支 · 按顺序首条命中</span>
            <ProcessDesignBranches
              :node="child"
              :depth="1"
              :selected-node-id="selectedNodeId"
              :editable="editable"
              :roles="roles"
              :posts="posts"
              :users="users"
              :condition-fields="conditionFields"
              @select="selectNode"
              @add-branch-approval="forwardBranchApproval"
              @add-condition-in-branch="forwardConditionInBranch"
              @reorder-branch="forwardReorderBranch"
            />
          </div>
        </template>
        <div class="flow-path__actions">
          <el-button
            size="small"
            :disabled="!editable"
            :aria-label="`在并行路径[${path.name || path.id}]添加审批节点`"
            @click="addApproval(node.id, path.id)"
            >+ 审批</el-button
          >
          <el-button
            size="small"
            :disabled="!editable"
            :aria-label="`在并行路径[${path.name || path.id}]添加条件分支`"
            @click="addCondition(node.id, path.id)"
            >+ 条件分支</el-button
          >
        </div>
      </div>
    </div>
    <div class="flow-paths__actions">
      <el-button
        size="small"
        :disabled="!editable"
        :aria-label="`为并行节点[${node.name || node.id}]添加路径`"
        @click="addPath(node.id)"
        >+ 路径</el-button
      >
      <span class="flow-paths__hint">多条路径同时启动，全部通过后自动汇合；不支持并行嵌套</span>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.flow-paths {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.flow-path {
  padding: 8px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface);
}

.flow-path__head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.flow-path__name {
  flex: 1;
  font-weight: 600;
  font-size: 12px;
}

.flow-path__nodes {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: stretch;
}

.flow-path__actions,
.flow-paths__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}

.flow-paths__hint {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.flow-node {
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

.flow-node--approval:disabled {
  cursor: not-allowed;
  opacity: 0.7;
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
