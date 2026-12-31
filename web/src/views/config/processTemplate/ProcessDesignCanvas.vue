<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  canMoveDesignNode,
  designApprovalModeOf,
  designApproverLabel,
  findDesignNode,
  isApprovalNode,
  isParallelNode,
  type DesignApprovalMode,
  type DesignCondition,
  type DesignConditionField,
  type DesignDefinition,
  type DesignNodeApprover,
  type DesignNodeSelfApproval,
} from '@/config/process-design'
import {
  DESIGN_MOBILE_BREAKPOINT,
  fitDesignViewport,
  isNarrowDesignViewport,
  panDesignViewport,
  zoomDesignViewport,
  type DesignViewport,
} from '@/config/design-canvas'
import ProcessDesignBranches from './ProcessDesignBranches.vue'
import ProcessDesignPaths from './ProcessDesignPaths.vue'
import ProcessDesignProperties from './ProcessDesignProperties.vue'

const props = defineProps<{
  design: DesignDefinition
  selectedNodeId: string
  selectedNodeIds?: readonly string[]
  editable: boolean
  roles: Array<{ id: string | number; name: string }>
  posts: Array<{ id: string | number; name: string }>
  users?: Array<{ id: string | number; name: string }>
  conditionFields?: readonly DesignConditionField[]
  optionsError?: string
  canUndo?: boolean
  canRedo?: boolean
}>()

const emit = defineEmits<{
  add: [afterNodeId?: string]
  addCondition: [afterNodeId?: string]
  addParallel: [afterNodeId?: string]
  addPathApproval: [parallelId: string, pathId: string]
  addPathCondition: [parallelId: string, pathId: string]
  renamePath: [parallelId: string, pathId: string, name: string]
  removePath: [parallelId: string, pathId: string]
  addPath: [parallelId: string]
  select: [nodeId: string]
  toggleSelect: [nodeId: string]
  rename: [nodeId: string, name: string]
  approver: [nodeId: string, change: Partial<DesignNodeApprover>]
  backupApprover: [nodeId: string, change: Partial<DesignNodeApprover>]
  approvalMode: [nodeId: string, mode: DesignApprovalMode]
  timeLimit: [nodeId: string, hours: number | null]
  selfApproval: [nodeId: string, change: Partial<DesignNodeSelfApproval>]
  moveNode: [nodeId: string, offset: number]
  copyNode: [nodeId: string]
  removeNode: [nodeId: string]
  undo: []
  redo: []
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

const selectedNode = computed(() => findDesignNode(props.design, props.selectedNodeId))
const canMoveUp = computed(
  () => !!selectedNode.value && canMoveDesignNode(props.design, selectedNode.value.id, -1),
)
const canMoveDown = computed(
  () => !!selectedNode.value && canMoveDesignNode(props.design, selectedNode.value.id, 1),
)

const isNarrow = ref(false)
const drawerOpen = ref(false)
const canvasEl = ref<HTMLElement | null>(null)
const contentEl = ref<HTMLElement | null>(null)
const viewport = ref<DesignViewport>({ scale: 1, x: 0, y: 0 })
const panning = ref(false)
const scalePercent = computed(() => Math.round(viewport.value.scale * 100))
const viewportStyle = computed(() => ({
  transform: `translate(${viewport.value.x}px, ${viewport.value.y}px) scale(${viewport.value.scale})`,
}))

let mediaQuery: MediaQueryList | null = null
let resizeObserver: ResizeObserver | null = null
let fitted = false
let panState: {
  pointerId: number
  startX: number
  startY: number
  originX: number
  originY: number
} | null = null

function syncNarrow() {
  if (mediaQuery) {
    isNarrow.value = isNarrowDesignViewport(window.innerWidth) || mediaQuery.matches
    return
  }
  isNarrow.value = typeof window !== 'undefined' && isNarrowDesignViewport(window.innerWidth || 0)
}

function onSelect(nodeId: string) {
  emit('select', nodeId)
  if (isNarrow.value) drawerOpen.value = true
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

function canvasPoint(clientX: number, clientY: number) {
  const rect = canvasEl.value?.getBoundingClientRect()
  if (!rect) return undefined
  return { x: clientX - rect.left, y: clientY - rect.top }
}

function zoomBy(factor: number) {
  const canvas = canvasEl.value
  const anchor = canvas ? { x: canvas.clientWidth / 2, y: canvas.clientHeight / 2 } : undefined
  viewport.value = zoomDesignViewport(viewport.value, factor, anchor)
}

function fitCanvas() {
  const canvas = canvasEl.value
  const content = contentEl.value
  if (!canvas || !content) return
  viewport.value = fitDesignViewport({
    canvasWidth: canvas.clientWidth || 0,
    canvasHeight: canvas.clientHeight || 0,
    contentWidth: content.scrollWidth || content.offsetWidth || 0,
    contentHeight: content.scrollHeight || content.offsetHeight || 0,
  })
  fitted = true
}

function onWheel(event: WheelEvent) {
  if (event.ctrlKey || event.metaKey) {
    const point = canvasPoint(event.clientX, event.clientY)
    const factor = event.deltaY < 0 ? 1.1 : 0.9
    viewport.value = zoomDesignViewport(viewport.value, factor, point)
    return
  }
  viewport.value = panDesignViewport(viewport.value, -event.deltaX, -event.deltaY)
}

function onPointerMove(event: PointerEvent) {
  if (!panState) return
  viewport.value = {
    scale: viewport.value.scale,
    x: panState.originX + (event.clientX - panState.startX),
    y: panState.originY + (event.clientY - panState.startY),
  }
}

function stopPan() {
  panState = null
  panning.value = false
  window.removeEventListener('pointermove', onPointerMove)
  window.removeEventListener('pointerup', stopPan)
  window.removeEventListener('pointercancel', stopPan)
}

function onPointerDown(event: PointerEvent) {
  if (event.button !== 0) return
  const target = event.target as HTMLElement | null
  if (
    target?.closest(
      'button, input, select, textarea, .flow-node, .flow-branch, .flow-canvas__toolbar, .flow-properties, .el-drawer',
    )
  ) {
    return
  }
  panState = {
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    originX: viewport.value.x,
    originY: viewport.value.y,
  }
  panning.value = true
  window.addEventListener('pointermove', onPointerMove)
  window.addEventListener('pointerup', stopPan)
  window.addEventListener('pointercancel', stopPan)
}

watch(
  () => props.selectedNodeId,
  (nodeId) => {
    if (!isNarrow.value) return
    if (nodeId && findDesignNode(props.design, nodeId)) drawerOpen.value = true
    else if (!nodeId) drawerOpen.value = false
  },
)

watch(isNarrow, (narrow) => {
  if (!narrow) drawerOpen.value = false
})

onMounted(() => {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    mediaQuery = window.matchMedia(`(max-width: ${DESIGN_MOBILE_BREAKPOINT}px)`)
    mediaQuery.addEventListener?.('change', syncNarrow)
  }
  syncNarrow()
  void nextTick(fitCanvas)
  if (typeof ResizeObserver !== 'undefined' && canvasEl.value) {
    resizeObserver = new ResizeObserver(() => {
      const canvas = canvasEl.value
      if (!canvas || fitted) return
      if (canvas.clientWidth > 0 && canvas.clientHeight > 0) fitCanvas()
    })
    resizeObserver.observe(canvasEl.value)
  }
})

onBeforeUnmount(() => {
  mediaQuery?.removeEventListener?.('change', syncNarrow)
  resizeObserver?.disconnect()
  stopPan()
})

defineExpose({ fitCanvas, zoomBy })
</script>

<template>
  <div
    class="flow-designer"
    :class="{ 'flow-designer--narrow': isNarrow }"
    :data-panel-mode="isNarrow ? 'drawer' : 'panel'"
  >
    <div
      ref="canvasEl"
      class="flow-canvas"
      :class="{ 'is-panning': panning }"
      aria-label="流程画布"
    >
      <div class="flow-canvas__toolbar" role="toolbar" aria-label="画布工具">
        <el-button
          size="small"
          :disabled="!editable || !canUndo"
          aria-label="撤销"
          @click="$emit('undo')"
          >撤销</el-button
        >
        <el-button
          size="small"
          :disabled="!editable || !canRedo"
          aria-label="重做"
          @click="$emit('redo')"
          >重做</el-button
        >
        <span class="flow-canvas__divider" aria-hidden="true" />
        <el-button size="small" aria-label="缩小画布" @click="zoomBy(0.9)">−</el-button>
        <span class="flow-canvas__zoom" aria-live="polite">{{ scalePercent }}%</span>
        <el-button size="small" aria-label="放大画布" @click="zoomBy(1.1)">+</el-button>
        <el-button size="small" aria-label="适应画布" @click="fitCanvas">适应画布</el-button>
      </div>
      <div
        class="flow-canvas__viewport"
        :style="viewportStyle"
        @wheel.prevent="onWheel"
        @pointerdown="onPointerDown"
      >
        <div ref="contentEl" class="flow-canvas__content">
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
              <el-button
                size="small"
                :disabled="!editable"
                aria-label="在节点后添加并行节点"
                @click="$emit('addParallel', node.id)"
                >并行节点</el-button
              >
            </div>
            <div
              v-if="isApprovalNode(node)"
              class="flow-node flow-node--approval"
              :class="{ 'is-selected': node.id === selectedNodeId }"
              :data-node-id="node.id"
              role="button"
              :tabindex="editable ? 0 : -1"
              :aria-disabled="editable ? undefined : 'true'"
              @click="editable && onSelect(node.id)"
              @keydown.enter="editable && onSelect(node.id)"
            >
              <input
                v-if="editable"
                type="checkbox"
                class="flow-node__select"
                :checked="isNodeSelected(node.id)"
                :aria-label="`选择节点${node.name || node.id}`"
                @click.stop
                @change="toggleNodeSelect(node.id, $event)"
              />
              <span class="flow-node__name">{{ node.name || '未命名节点' }}</span>
              <span class="flow-node__meta"
                >{{ designApproverLabel(node, { roles, posts, users })
                }}<template v-if="designApprovalModeOf(node) === 'COUNTERSIGN'">
                  · 会签</template
                ></span
              >
            </div>
            <div
              v-else-if="isParallelNode(node)"
              class="flow-node flow-node--parallel"
              :class="{ 'is-selected': node.id === selectedNodeId }"
              :data-node-id="node.id"
              role="button"
              :tabindex="editable ? 0 : -1"
              @click="editable && onSelect(node.id)"
              @keydown.enter="editable && onSelect(node.id)"
            >
              <input
                v-if="editable"
                type="checkbox"
                class="flow-node__select"
                :checked="isNodeSelected(node.id)"
                :aria-label="`选择节点${node.name || node.id}`"
                @click.stop
                @change="toggleNodeSelect(node.id, $event)"
              />
              <span class="flow-node__name">{{ node.name || '未命名并行节点' }}</span>
              <span class="flow-node__meta"
                >并行节点 · {{ node.paths.length }} 条路径 · 同时启动，全部通过后汇合</span
              >
              <ProcessDesignPaths
                :node="node"
                :selected-node-id="selectedNodeId"
                :selected-node-ids="selectedNodeIds"
                :editable="editable"
                :roles="roles"
                :posts="posts"
                :users="users"
                :condition-fields="conditionFields"
                @select="onSelect"
                @toggle-select="forwardToggleSelect"
                @add-approval="(parallelId, pathId) => $emit('addPathApproval', parallelId, pathId)"
                @add-condition="
                  (parallelId, pathId) => $emit('addPathCondition', parallelId, pathId)
                "
                @rename-path="
                  (parallelId, pathId, name) => $emit('renamePath', parallelId, pathId, name)
                "
                @remove-path="(parallelId, pathId) => $emit('removePath', parallelId, pathId)"
                @add-path="(parallelId) => $emit('addPath', parallelId)"
                @add-branch-approval="
                  (conditionId, branchId) => $emit('addBranchApproval', conditionId, branchId)
                "
                @add-condition-in-branch="
                  (conditionId, branchId) => $emit('addConditionInBranch', conditionId, branchId)
                "
                @reorder-branch="
                  (conditionId, branchId, targetIndex) =>
                    $emit('reorderBranch', conditionId, branchId, targetIndex)
                "
              />
            </div>
            <div
              v-else
              class="flow-node flow-node--condition"
              :class="{ 'is-selected': node.id === selectedNodeId }"
              :data-node-id="node.id"
              role="button"
              :tabindex="editable ? 0 : -1"
              @click="editable && onSelect(node.id)"
              @keydown.enter="editable && onSelect(node.id)"
            >
              <input
                v-if="editable"
                type="checkbox"
                class="flow-node__select"
                :checked="isNodeSelected(node.id)"
                :aria-label="`选择节点${node.name || node.id}`"
                @click.stop
                @change="toggleNodeSelect(node.id, $event)"
              />
              <span class="flow-node__name">{{ node.name || '未命名条件分支' }}</span>
              <span class="flow-node__meta">条件分支 · 按顺序首条命中</span>
              <ProcessDesignBranches
                :node="node"
                :depth="1"
                :selected-node-id="selectedNodeId"
                :selected-node-ids="selectedNodeIds"
                :editable="editable"
                :roles="roles"
                :posts="posts"
                :users="users"
                :condition-fields="conditionFields"
                @select="onSelect"
                @toggle-select="forwardToggleSelect"
                @add-branch-approval="
                  (conditionId, branchId) => $emit('addBranchApproval', conditionId, branchId)
                "
                @add-condition-in-branch="
                  (conditionId, branchId) => $emit('addConditionInBranch', conditionId, branchId)
                "
                @reorder-branch="
                  (conditionId, branchId, targetIndex) =>
                    $emit('reorderBranch', conditionId, branchId, targetIndex)
                "
              />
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
            <el-button
              size="small"
              :disabled="!editable"
              aria-label="添加并行节点"
              @click="$emit('addParallel')"
              >并行节点</el-button
            >
          </div>
          <div class="flow-node flow-node--terminal">结束</div>
        </div>
      </div>
    </div>

    <aside v-if="!isNarrow" class="flow-properties" aria-label="节点属性">
      <h3>节点属性</h3>
      <ProcessDesignProperties
        :node="selectedNode"
        :design="design"
        :editable="editable"
        :can-move-up="canMoveUp"
        :can-move-down="canMoveDown"
        :roles="roles"
        :posts="posts"
        :users="users"
        :condition-fields="conditionFields"
        :options-error="optionsError"
        @rename="(nodeId, name) => $emit('rename', nodeId, name)"
        @approver="(nodeId, change) => $emit('approver', nodeId, change)"
        @backup-approver="(nodeId, change) => $emit('backupApprover', nodeId, change)"
        @approval-mode="(nodeId, mode) => $emit('approvalMode', nodeId, mode)"
        @time-limit="(nodeId, hours) => $emit('timeLimit', nodeId, hours)"
        @self-approval="(nodeId, change) => $emit('selfApproval', nodeId, change)"
        @move-node="(nodeId, offset) => $emit('moveNode', nodeId, offset)"
        @copy-node="(nodeId) => $emit('copyNode', nodeId)"
        @remove-node="(nodeId) => $emit('removeNode', nodeId)"
        @rename-path="(parallelId, pathId, name) => $emit('renamePath', parallelId, pathId, name)"
        @remove-path="(parallelId, pathId) => $emit('removePath', parallelId, pathId)"
        @add-path="(parallelId) => $emit('addPath', parallelId)"
        @add-branch-approval="
          (conditionId, branchId) => $emit('addBranchApproval', conditionId, branchId)
        "
        @add-condition-in-branch="
          (conditionId, branchId) => $emit('addConditionInBranch', conditionId, branchId)
        "
        @add-branch="(conditionId) => $emit('addBranch', conditionId)"
        @remove-branch="(conditionId, branchId) => $emit('removeBranch', conditionId, branchId)"
        @move-branch="
          (conditionId, branchId, offset) => $emit('moveBranch', conditionId, branchId, offset)
        "
        @reorder-branch="
          (conditionId, branchId, targetIndex) =>
            $emit('reorderBranch', conditionId, branchId, targetIndex)
        "
        @rename-branch="
          (conditionId, branchId, name) => $emit('renameBranch', conditionId, branchId, name)
        "
        @update-condition="
          (conditionId, branchId, groupIndex, conditionIndex, change) =>
            $emit('updateCondition', conditionId, branchId, groupIndex, conditionIndex, change)
        "
        @add-branch-condition="
          (conditionId, branchId, groupIndex) =>
            $emit('addBranchCondition', conditionId, branchId, groupIndex)
        "
        @add-branch-condition-group="
          (conditionId, branchId) => $emit('addBranchConditionGroup', conditionId, branchId)
        "
        @remove-branch-condition="
          (conditionId, branchId, groupIndex, conditionIndex) =>
            $emit('removeBranchCondition', conditionId, branchId, groupIndex, conditionIndex)
        "
      />
    </aside>

    <el-drawer
      v-if="isNarrow"
      v-model="drawerOpen"
      title="节点属性"
      direction="rtl"
      size="90%"
      class="flow-properties-drawer"
    >
      <ProcessDesignProperties
        :node="selectedNode"
        :design="design"
        :editable="editable"
        :can-move-up="canMoveUp"
        :can-move-down="canMoveDown"
        :roles="roles"
        :posts="posts"
        :users="users"
        :condition-fields="conditionFields"
        :options-error="optionsError"
        @rename="(nodeId, name) => $emit('rename', nodeId, name)"
        @approver="(nodeId, change) => $emit('approver', nodeId, change)"
        @backup-approver="(nodeId, change) => $emit('backupApprover', nodeId, change)"
        @approval-mode="(nodeId, mode) => $emit('approvalMode', nodeId, mode)"
        @time-limit="(nodeId, hours) => $emit('timeLimit', nodeId, hours)"
        @self-approval="(nodeId, change) => $emit('selfApproval', nodeId, change)"
        @move-node="(nodeId, offset) => $emit('moveNode', nodeId, offset)"
        @copy-node="(nodeId) => $emit('copyNode', nodeId)"
        @remove-node="(nodeId) => $emit('removeNode', nodeId)"
        @rename-path="(parallelId, pathId, name) => $emit('renamePath', parallelId, pathId, name)"
        @remove-path="(parallelId, pathId) => $emit('removePath', parallelId, pathId)"
        @add-path="(parallelId) => $emit('addPath', parallelId)"
        @add-branch-approval="
          (conditionId, branchId) => $emit('addBranchApproval', conditionId, branchId)
        "
        @add-condition-in-branch="
          (conditionId, branchId) => $emit('addConditionInBranch', conditionId, branchId)
        "
        @add-branch="(conditionId) => $emit('addBranch', conditionId)"
        @remove-branch="(conditionId, branchId) => $emit('removeBranch', conditionId, branchId)"
        @move-branch="
          (conditionId, branchId, offset) => $emit('moveBranch', conditionId, branchId, offset)
        "
        @reorder-branch="
          (conditionId, branchId, targetIndex) =>
            $emit('reorderBranch', conditionId, branchId, targetIndex)
        "
        @rename-branch="
          (conditionId, branchId, name) => $emit('renameBranch', conditionId, branchId, name)
        "
        @update-condition="
          (conditionId, branchId, groupIndex, conditionIndex, change) =>
            $emit('updateCondition', conditionId, branchId, groupIndex, conditionIndex, change)
        "
        @add-branch-condition="
          (conditionId, branchId, groupIndex) =>
            $emit('addBranchCondition', conditionId, branchId, groupIndex)
        "
        @add-branch-condition-group="
          (conditionId, branchId) => $emit('addBranchConditionGroup', conditionId, branchId)
        "
        @remove-branch-condition="
          (conditionId, branchId, groupIndex, conditionIndex) =>
            $emit('removeBranchCondition', conditionId, branchId, groupIndex, conditionIndex)
        "
      />
    </el-drawer>
  </div>
</template>

<style lang="scss" scoped>
.flow-designer {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 16px;
  align-items: start;
}

.flow-designer--narrow {
  grid-template-columns: minmax(0, 1fr);
}

.flow-canvas {
  position: relative;
  overflow: hidden;
  min-height: 480px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
  cursor: grab;
  touch-action: none;
}

.flow-canvas.is-panning {
  cursor: grabbing;
}

.flow-canvas__toolbar {
  position: absolute;
  top: 8px;
  left: 8px;
  z-index: 2;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  padding: 4px 6px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface);
}

.flow-canvas__divider {
  width: 1px;
  height: 18px;
  background: var(--ls-border);
}

.flow-canvas__zoom {
  min-width: 42px;
  text-align: center;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.flow-canvas__viewport {
  position: absolute;
  inset: 0;
  transform-origin: 0 0;
  will-change: transform;
}

.flow-canvas__content {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  box-sizing: border-box;
  width: max-content;
  min-width: 100%;
  padding: 56px 16px 16px;
}

.flow-node {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  width: 240px;
  max-width: calc(100vw - 64px);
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
  max-width: none;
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
.flow-node--condition.is-selected,
.flow-node--parallel.is-selected {
  border-color: var(--ls-primary);
  box-shadow: 0 0 0 2px var(--ls-primary-tint, transparent);
}

.flow-node--approval[aria-disabled='true'],
.flow-node--condition[aria-disabled='true'],
.flow-node--parallel[aria-disabled='true'] {
  cursor: not-allowed;
  opacity: 0.7;
}

.flow-node__select {
  position: absolute;
  top: 8px;
  left: 8px;
  margin: 0;
  cursor: pointer;
}

.flow-node--condition {
  width: 560px;
  max-width: calc(100vw - 64px);
  align-items: stretch;
  text-align: left;
  cursor: pointer;
  gap: 8px;
}

.flow-node--parallel {
  width: 620px;
  max-width: calc(100vw - 64px);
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

@media (max-width: 900px) {
  .flow-designer {
    grid-template-columns: minmax(0, 1fr);
  }

  .flow-canvas {
    min-height: 360px;
  }
}
</style>
