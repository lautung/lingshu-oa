<script setup lang="ts">
import {
  MAX_CONDITION_DEPTH,
  conditionSummary,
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
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
}>()

const emit = defineEmits<{
  select: [nodeId: string]
  addBranchApproval: [conditionId: string, branchId: string]
  addConditionInBranch: [conditionId: string, branchId: string]
}>()

const fields = () => props.conditionFields ?? []

function branchSummary(groups: ConditionBranch['groups']): string {
  return conditionSummary(groups, fields())
}

function selectNode(nodeId: string) {
  emit('select', nodeId)
}

function addApproval(conditionId: string, branchId: string) {
  emit('addBranchApproval', conditionId, branchId)
}

function addCondition(conditionId: string, branchId: string) {
  emit('addConditionInBranch', conditionId, branchId)
}
</script>

<template>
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
            @click.stop="selectNode(child.id)"
          >
            <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
            <span class="flow-node__meta">{{
              designApproverLabel(child, { roles, posts, users })
            }}</span>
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
            <span class="flow-node__meta">条件分支 · 第 {{ depth + 1 }} 层 · 按顺序首条命中</span>
            <ProcessDesignBranches
              :node="child"
              :depth="depth + 1"
              :selected-node-id="selectedNodeId"
              :editable="editable"
              :roles="roles"
              :posts="posts"
              :users="users"
              :condition-fields="conditionFields"
              @select="selectNode"
              @add-branch-approval="addApproval"
              @add-condition-in-branch="addCondition"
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
            @click.stop="selectNode(child.id)"
          >
            <span class="flow-node__name">{{ child.name || '未命名节点' }}</span>
            <span class="flow-node__meta">{{
              designApproverLabel(child, { roles, posts, users })
            }}</span>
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
            <span class="flow-node__meta">条件分支 · 第 {{ depth + 1 }} 层 · 按顺序首条命中</span>
            <ProcessDesignBranches
              :node="child"
              :depth="depth + 1"
              :selected-node-id="selectedNodeId"
              :editable="editable"
              :roles="roles"
              :posts="posts"
              :users="users"
              :condition-fields="conditionFields"
              @select="selectNode"
              @add-branch-approval="addApproval"
              @add-condition-in-branch="addCondition"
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
