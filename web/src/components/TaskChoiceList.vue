<script
  setup
  lang="ts"
  generic="
    TTask extends {
      taskId: EntityId
      label: string
      suspended?: boolean
      overdue?: boolean
      autoUrged?: boolean
    }
  "
>
import type { EntityId } from '@/types/domain'

const {
  tasks,
  selectedTaskId = null,
  hint = '选择要处理的任务：',
  groupLabel = '选择要处理的任务',
} = defineProps<{
  tasks: readonly TTask[]
  selectedTaskId?: EntityId | null
  hint?: string
  groupLabel?: string
}>()

const emit = defineEmits<{
  select: [task: TTask]
}>()

function isSelected(task: TTask): boolean {
  return selectedTaskId != null && String(task.taskId) === String(selectedTaskId)
}

function taskAriaLabel(task: TTask): string {
  const states = [
    task.suspended ? '等待加签人处理' : '',
    task.overdue ? '已超时' : '',
    task.autoUrged ? '已催办' : '',
  ].filter((label) => label !== '')
  return `处理任务：${task.label}${states.length ? `（${states.join('，')}）` : ''}`
}
</script>

<template>
  <div v-if="tasks.length > 1" class="task-choice-list" role="group" :aria-label="groupLabel">
    <span class="task-choice-list__hint">{{ hint }}</span>
    <button
      v-for="task in tasks"
      :key="task.taskId"
      type="button"
      class="task-choice"
      :class="{ 'is-selected': selectedTaskId != null && isSelected(task) }"
      :aria-pressed="selectedTaskId == null ? undefined : isSelected(task)"
      :aria-label="taskAriaLabel(task)"
      @click="emit('select', task)"
    >
      {{ task.label }}
      <span v-if="task.suspended" class="task-choice__state">等待加签人处理</span>
      <span v-if="task.overdue" class="task-choice__state">已超时</span>
      <span v-if="task.autoUrged" class="task-choice__state">已催办</span>
    </button>
  </div>
</template>

<style lang="scss" scoped>
.task-choice-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.task-choice-list__hint {
  color: var(--ls-text-muted);
}

.task-choice {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 10px;
  border: 1px solid var(--ls-border-strong);
  border-radius: var(--ls-radius-pill);
  background: var(--ls-surface);
  color: var(--ls-primary);
  font-size: 12px;
  cursor: pointer;

  &:hover,
  &:focus-visible {
    background: var(--ls-primary-tint);
    outline: none;
  }

  &.is-selected {
    border-color: var(--ls-primary);
    background: var(--ls-primary-tint);
    color: var(--ls-primary);
    font-weight: 600;
  }
}

.task-choice__state {
  color: var(--ls-warning);
}
</style>
