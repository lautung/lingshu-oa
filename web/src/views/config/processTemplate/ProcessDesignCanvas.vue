<script setup lang="ts">
import { computed } from 'vue'
import {
  DESIGN_APPROVER_SOURCE_OPTIONS,
  type DesignDefinition,
  type DesignNode,
  type DesignNodeApprover,
} from '@/config/process-design'

const props = defineProps<{
  design: DesignDefinition
  selectedNodeId: string
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  optionsError?: string
}>()

defineEmits<{
  add: [afterNodeId?: string]
  select: [nodeId: string]
  rename: [nodeId: string, name: string]
  approver: [nodeId: string, change: Partial<DesignNodeApprover>]
}>()

const selectedNode = computed<DesignNode | null>(
  () => props.design.nodes.find((node) => node.id === props.selectedNodeId) ?? null,
)

function approverLabel(node: DesignNode): string {
  const { sourceType, targetId } = node.approver
  if (!sourceType) return '未配置审批人'
  if (sourceType === 'DEPT_LEADER') return '部门负责人'
  const options = sourceType === 'ROLE' ? props.roles : props.posts
  const target = options.find((option) => String(option.id) === String(targetId))
  const name = target?.name || (targetId === '' ? '未选择目标' : String(targetId))
  return `${sourceType === 'ROLE' ? '角色' : '岗位'}：${name}`
}

function approverHint(node: DesignNode): string {
  switch (node.approver.sourceType) {
    case 'DEPT_LEADER':
      return '按发起人所在部门的负责人解析。'
    case 'ROLE':
      return '按所选角色的启用成员解析，多人时一人处理即完成该节点。'
    case 'POST':
      return '按所选岗位的启用成员解析，多人时一人处理即完成该节点。'
    default:
      return '可暂缺审批人后保存，但发布前需补全审批人来源。'
  }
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
        </div>
        <button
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
      </div>
      <div class="flow-node flow-node--terminal">结束</div>
    </div>

    <aside class="flow-properties" aria-label="节点属性">
      <h3>节点属性</h3>
      <p v-if="!selectedNode" class="flow-properties__empty">
        点击画布中的审批节点编辑属性，点击加号可插入新的审批节点。
      </p>
      <div v-else class="flow-property-form">
        <div class="flow-property-field">
          <label for="design-node-name">节点名称</label>
          <el-input
            id="design-node-name"
            :model-value="selectedNode.name"
            :disabled="!editable"
            @update:model-value="$emit('rename', selectedNode.id, $event)"
          />
        </div>
        <div class="flow-property-field">
          <label for="design-node-source">审批人来源</label>
          <el-select
            id="design-node-source"
            :model-value="selectedNode.approver.sourceType"
            :disabled="!editable"
            placeholder="请选择审批人来源"
            @update:model-value="$emit('approver', selectedNode.id, { sourceType: $event })"
          >
            <el-option
              v-for="option in DESIGN_APPROVER_SOURCE_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </div>
        <div v-if="selectedNode.approver.sourceType === 'ROLE'" class="flow-property-field">
          <label for="design-node-role">角色</label>
          <el-select
            id="design-node-role"
            :model-value="selectedNode.approver.targetId"
            :disabled="!editable"
            placeholder="请选择角色"
            @update:model-value="$emit('approver', selectedNode.id, { targetId: $event })"
          >
            <el-option
              v-for="option in roles"
              :key="option.id"
              :label="option.name || String(option.id)"
              :value="option.id"
            />
          </el-select>
        </div>
        <div v-if="selectedNode.approver.sourceType === 'POST'" class="flow-property-field">
          <label for="design-node-post">岗位</label>
          <el-select
            id="design-node-post"
            :model-value="selectedNode.approver.targetId"
            :disabled="!editable"
            placeholder="请选择岗位"
            @update:model-value="$emit('approver', selectedNode.id, { targetId: $event })"
          >
            <el-option
              v-for="option in posts"
              :key="option.id"
              :label="option.name || String(option.id)"
              :value="option.id"
            />
          </el-select>
        </div>
        <p v-if="optionsError" role="alert" class="flow-properties__error">{{ optionsError }}</p>
        <p class="flow-properties__hint">{{ approverHint(selectedNode) }}</p>
      </div>
    </aside>
  </div>
</template>

<style lang="scss" scoped>
.flow-designer {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 280px;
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

.flow-node--approval.is-selected {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 2px var(--ls-primary-tint, transparent);
}

.flow-node--approval:disabled {
  cursor: not-allowed;
  opacity: 0.7;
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

@media (max-width: 900px) {
  .flow-designer {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
