<template>
  <div class="ls-page work-list-page">
    <PageHeader :title="definition.title" :subtitle="definition.subtitle">
      <template #badge>
        <span v-if="view.status === 'ready'" class="work-count-pill ls-tnum">
          共 {{ view.total }} 项
        </span>
      </template>
    </PageHeader>

    <div v-loading="view.status === 'loading'" class="list-container">
      <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

      <DataCard no-padding>
        <div v-if="view.status === 'ready' && rows.length === 0" class="work-empty-wrap">
          <el-empty :description="definition.emptyDescription" />
        </div>

        <template v-else-if="rows.length > 0">
          <div class="work-list-columns" aria-hidden="true">
            <span>审批事项与摘要</span>
            <span>类型与模板</span>
            <span>发起人</span>
            <span>状态</span>
            <span>提交时间</span>
          </div>

          <div class="work-list-rows">
            <article
              v-for="item in rows"
              :key="item.rowKey"
              class="work-list-item"
              tabindex="0"
              @click="openDetail(item)"
              @keydown.enter.prevent="openDetail(item)"
            >
              <div class="col-main">
                <div class="item-header">
                  <h3 class="item-title">{{ item.title }}</h3>
                  <span class="time-mobile ls-tnum">{{ item.createTime }}</span>
                </div>
                <div class="item-meta-mobile">
                  <span v-if="item.name">发起人：{{ item.name }}</span>
                  <span v-if="item.processTemplateName">模板：{{ item.processTemplateName }}</span>
                  <span v-if="item.processTypeName">类型：{{ item.processTypeName }}</span>
                </div>
                <div
                  v-if="item.relationLabel || item.pendingRowLabel || item.progressLabel"
                  class="item-notes"
                >
                  <span v-if="item.relationLabel" class="item-relation">{{
                    item.relationLabel
                  }}</span>
                  <span v-if="item.pendingRowLabel" class="item-relation item-row-state">
                    {{ item.pendingRowLabel }}
                  </span>
                  <span v-if="item.progressLabel" class="item-progress">{{
                    item.progressLabel
                  }}</span>
                </div>
                <div
                  v-if="item.pendingTasks && item.pendingTasks.length > 1"
                  class="item-task-choices"
                >
                  <span class="task-choice-hint">选择要处理的任务：</span>
                  <button
                    v-for="task in item.pendingTasks"
                    :key="task.taskId"
                    type="button"
                    class="task-choice"
                    :aria-label="`处理任务：${task.label}`"
                    @click.stop="openTask(task)"
                  >
                    {{ task.label }}
                    <span v-if="task.suspended" class="task-choice-state">等待加签人处理</span>
                    <span v-if="task.overdue" class="task-choice-state">已超时</span>
                    <span v-if="task.autoUrged" class="task-choice-state">已催办</span>
                  </button>
                </div>
                <p
                  v-else-if="
                    item.pendingTasks &&
                    item.pendingTasks.length === 1 &&
                    item.pendingTasks[0].taskName
                  "
                  class="item-task-name"
                >
                  待办任务：{{ item.pendingTasks[0].taskName }}
                </p>
                <div v-if="item.summaryFields.length" class="item-fields">
                  <p v-for="field in item.summaryFields" :key="field.key">
                    <span class="field-k">{{ field.key }}：</span>
                    <span class="field-v">{{ field.value }}</span>
                  </p>
                </div>
              </div>

              <div class="col-type">
                <span v-if="item.processTypeName" class="type-name">{{
                  item.processTypeName
                }}</span>
                <span v-if="item.processTemplateName" class="template-name">
                  {{ item.processTemplateName }}
                </span>
              </div>

              <div class="col-initiator">
                <span>{{ item.name || '—' }}</span>
              </div>

              <div class="col-status item-status">
                <el-tag v-if="item.overdue" size="small" type="danger" effect="plain">
                  已超时
                </el-tag>
                <el-tag
                  v-if="item.urged || item.autoUrged"
                  size="small"
                  type="warning"
                  effect="plain"
                >
                  已催办
                </el-tag>
                <el-tag size="small" :type="item.statusTagType">
                  {{ item.statusLabel }}
                </el-tag>
              </div>

              <div class="col-time">
                <span class="time ls-tnum">{{ item.createTime }}</span>
              </div>
            </article>
          </div>
        </template>

        <template v-if="rows.length > 0" #footer>
          <ListPagination
            compact
            :page="view.page"
            :size="view.size"
            :total="view.total"
            @page-change="list.handlePageChange"
          />
        </template>
      </DataCard>
    </div>
  </div>
</template>

<script lang="ts">
import { computed, defineComponent, onBeforeUnmount, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'

import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import type { NoListQuery } from '@/list/list-read'
import { openRequestScope } from '@/request/request-scope'
import type { WorkListKind } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import type {
  ProcessInstanceRecord,
  PresentedTaskOption,
  PresentedWorkListRecord,
} from '@/types/domain'
import { presentWorkList, workListDefinition, workListRequest } from '@/work/work-list'

export default defineComponent({
  name: 'WorkListPage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const route = useRoute()
    const userStore = useUserStore()

    function kindFromRoute(): WorkListKind {
      return route.meta.workListKind as WorkListKind
    }

    function open(kind: WorkListKind) {
      const recognition = userStore.recognition
      if (!recognition) throw new Error('认出 module 尚未接入')
      return createListPage<ProcessInstanceRecord, PresentedWorkListRecord, NoListQuery>({
        openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
        toRequest: ({ page, size }) => workListRequest(kind, page, size),
        ...listPageEffects(),
      })
    }

    const kind = computed(kindFromRoute)
    const list = shallowRef(open(kind.value))
    const view = computed(() => list.value.view)
    const definition = computed(() => workListDefinition(kind.value))
    const rows = computed<PresentedWorkListRecord[]>(
      () => presentWorkList(kind.value, view.value).records,
    )

    watch(kind, (next) => {
      list.value.release()
      list.value = open(next)
    })
    onBeforeUnmount(() => list.value.release())

    return { list, view, definition, rows }
  },
  methods: {
    openDetail(item: PresentedWorkListRecord) {
      this.$router.push(item.detailPath)
    },
    openTask(task: PresentedTaskOption) {
      this.$router.push(task.detailPath)
    },
  },
})
</script>

<style lang="scss" scoped>
.work-count-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: var(--ls-radius-pill);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-size: 12px;
  font-weight: 600;
}

.list-container {
  min-width: 0;
}

.work-empty-wrap {
  padding: 36px 16px;
}

.work-list-columns {
  display: grid;
  grid-template-columns: minmax(260px, 2.2fr) minmax(130px, 1fr) 100px 130px 150px;
  gap: 12px;
  padding: 10px 18px;
  background: var(--ls-surface-subtle);
  border-bottom: 1px solid var(--ls-border);
  font-size: 12px;
  font-weight: 600;
  color: var(--ls-text-secondary);
}

.work-list-rows {
  display: flex;
  flex-direction: column;
}

.work-list-item {
  display: grid;
  grid-template-columns: minmax(260px, 2.2fr) minmax(130px, 1fr) 100px 130px 150px;
  gap: 12px;
  align-items: start;
  padding: 14px 18px;
  border-bottom: 1px solid var(--ls-border-subtle);
  background: var(--ls-surface);
  cursor: pointer;
  transition: background-color 0.14s ease;

  &:last-child {
    border-bottom: 0;
  }

  &:hover,
  &:focus-visible {
    background: var(--ls-surface-hover);
    outline: none;
  }
}

.col-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.item-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.item-title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--ls-text-primary);
}

.work-list-item:hover .item-title {
  color: var(--ls-primary);
}

.time-mobile,
.item-meta-mobile {
  display: none;
}

.item-notes {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 12px;
}

.item-relation,
.item-progress {
  color: var(--ls-text-secondary);
}

.item-row-state {
  color: var(--ls-warning);
  font-weight: 500;
}

.item-task-choices {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.task-choice-hint {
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
}

.task-choice-state {
  color: var(--ls-warning);
}

.item-task-name {
  margin: 0;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.item-fields {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: 12px;
  color: var(--ls-text-secondary);

  p {
    margin: 0;
    line-height: 1.5;
    overflow-wrap: anywhere;
  }
}

.field-k {
  color: var(--ls-text-muted);
}

.col-type {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 13px;
  min-width: 0;
}

.type-name {
  color: var(--ls-text-primary);
  font-weight: 500;
}

.template-name {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.col-initiator {
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.col-status {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.col-time .time {
  font-size: 12px;
  color: var(--ls-text-muted);
  white-space: nowrap;
}

@media (max-width: 899px) {
  .work-list-columns {
    display: none;
  }

  .work-list-rows {
    padding: 12px;
    gap: 10px;
    background: var(--ls-canvas);
  }

  .work-list-item {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
    padding: 14px;
    border: 1px solid var(--ls-border);
    border-radius: var(--ls-radius-md);
    box-shadow: var(--ls-shadow-xs);

    &:last-child {
      border-bottom: 1px solid var(--ls-border);
    }
  }

  .col-type,
  .col-initiator,
  .col-time {
    display: none;
  }

  .time-mobile {
    display: inline-block;
    font-size: 12px;
    color: var(--ls-text-muted);
    white-space: nowrap;
  }

  .item-meta-mobile {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
    font-size: 12px;
    color: var(--ls-text-muted);
  }
}
</style>
