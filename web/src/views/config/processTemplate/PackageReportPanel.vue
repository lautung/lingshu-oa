<script setup lang="ts">
import { computed } from 'vue'
import { presentPackageReport, type PackageReport } from '@/config/process-package-report'

defineOptions({ name: 'PackageReportPanel' })

const props = defineProps<{
  report: PackageReport | null
  status: 'idle' | 'loading' | 'ready' | 'error'
  error?: string
}>()

const emit = defineEmits<{ retry: [] }>()

const view = computed(() => (props.report ? presentPackageReport(props.report) : null))
</script>

<template>
  <section class="package-report" aria-label="流程包结构分析">
    <div class="package-report__head">
      <h3>流程包结构分析</h3>
      <p class="package-report__hint">
        仅结构分析，不改变实际可执行性；不提供自动转换与上传包业务路径模拟。
      </p>
    </div>
    <p v-if="status === 'loading'" role="status" class="package-report__status">
      正在读取流程包结构分析…
    </p>
    <div v-else-if="status === 'error'" role="alert" class="package-report__error">
      <p>{{ error || '流程包结构分析读取失败，请重试' }}</p>
      <el-button @click="emit('retry')">重试读取</el-button>
    </div>
    <p v-else-if="!view" class="package-report__status">上传流程 zip 后可查看流程包结构分析。</p>
    <template v-else>
      <div class="package-report__boundary" role="note">
        <p><strong>结构分析</strong>：{{ view.scopeText }}</p>
        <p><strong>实际可执行性</strong>：{{ view.executabilityText }}</p>
        <p class="package-report__note">{{ view.executionNote }}</p>
      </div>
      <p v-if="view.parseError" role="alert" class="package-report__error">
        无法解析流程包结构：{{ view.parseError }}
      </p>
      <p class="package-report__summary">{{ view.summaryText }}；{{ view.expressibleText }}</p>

      <section class="package-report__section" aria-label="审批节点与审批人配置">
        <h4>审批节点与审批人配置</h4>
        <ul v-if="view.approvalRows.length" class="package-report__list">
          <li v-for="row in view.approvalRows" :key="row.key" class="package-report__item">
            <span class="package-report__name">{{ row.title }}</span>
            <span class="package-report__meta">{{ row.nodeType }} · {{ row.approverText }}</span>
            <span class="package-report__meta">设计器表达：{{ row.designerText }}</span>
            <span v-if="row.note" class="package-report__note">{{ row.note }}</span>
          </li>
        </ul>
        <p v-else class="package-report__empty">流程包中没有审批节点。</p>
      </section>

      <section class="package-report__section" aria-label="条件分支">
        <h4>条件分支</h4>
        <ul v-if="view.conditionRows.length" class="package-report__list">
          <li v-for="row in view.conditionRows" :key="row.key" class="package-report__item">
            <span class="package-report__name">{{ row.title }}</span>
            <span class="package-report__meta">分支：{{ row.branchText }}</span>
            <span v-if="row.defaultText" class="package-report__meta">{{ row.defaultText }}</span>
            <span v-if="row.expressionText" class="package-report__meta">
              {{ row.expressionText }}
            </span>
            <span v-if="row.targetText" class="package-report__meta">
              目标：{{ row.targetText }}
            </span>
            <span class="package-report__meta">设计器表达：{{ row.designerText }}</span>
            <span v-if="row.reason" class="package-report__note">{{ row.reason }}</span>
          </li>
        </ul>
        <p v-else class="package-report__empty">流程包中没有条件分支。</p>
      </section>

      <section class="package-report__section" aria-label="并行结构">
        <h4>并行结构</h4>
        <ul v-if="view.parallelRows.length" class="package-report__list">
          <li v-for="row in view.parallelRows" :key="row.key" class="package-report__item">
            <span class="package-report__name">{{ row.title }}</span>
            <span class="package-report__meta">{{ row.kindText }}</span>
            <span v-if="row.targetText" class="package-report__meta">
              分支目标：{{ row.targetText }}
            </span>
            <span class="package-report__meta">设计器表达：{{ row.designerText }}</span>
            <span v-if="row.reason" class="package-report__note">{{ row.reason }}</span>
          </li>
        </ul>
        <p v-else class="package-report__empty">流程包中没有并行结构。</p>
      </section>

      <section class="package-report__section" aria-label="不支持的节点及原因">
        <h4>不支持的节点及原因</h4>
        <ul v-if="view.unsupportedRows.length" class="package-report__list">
          <li v-for="row in view.unsupportedRows" :key="row.key" class="package-report__item">
            <span class="package-report__name">{{ row.title }}</span>
            <span class="package-report__meta">{{ row.typeText }} · {{ row.categoryText }}</span>
            <span class="package-report__reason">{{ row.reason }}</span>
            <span v-if="row.detail" class="package-report__note">{{ row.detail }}</span>
          </li>
        </ul>
        <p v-else class="package-report__empty">没有定位到可视化设计器不支持的节点。</p>
      </section>

      <section class="package-report__section" aria-label="可视化设计器表达限制">
        <h4>可视化设计器表达限制</h4>
        <ul v-if="view.limitationRows.length" class="package-report__list">
          <li v-for="row in view.limitationRows" :key="row.key" class="package-report__item">
            <span class="package-report__meta">{{ row.message }}</span>
          </li>
        </ul>
        <p v-else class="package-report__empty">暂无表达限制说明。</p>
      </section>
    </template>
  </section>
</template>

<style scoped>
.package-report {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 16px 0;
  padding: 14px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md);
  background: var(--ls-surface-subtle);
}

.package-report__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.package-report__hint {
  margin: 4px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.package-report__status,
.package-report__summary {
  margin: 0;
  color: var(--ls-text-secondary);
  font-size: 13px;
}

.package-report__error {
  margin: 0;
  color: var(--ls-danger);
  font-size: 13px;
}

.package-report__error p {
  margin: 0 0 8px;
}

.package-report__boundary {
  padding: 10px 12px;
  border: 1px solid var(--ls-primary-border);
  border-radius: var(--ls-radius-sm);
  background: var(--ls-primary-tint);
  color: var(--ls-text-secondary);
  font-size: 12px;
}

.package-report__boundary p {
  margin: 0 0 4px;
}

.package-report__boundary p:last-child {
  margin-bottom: 0;
}

.package-report__section h4 {
  margin: 0 0 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.package-report__list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.package-report__item {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  align-items: baseline;
  padding: 8px 10px;
  border-radius: var(--ls-radius-sm);
  background: var(--ls-surface);
  font-size: 12px;
}

.package-report__name {
  color: var(--ls-text-primary);
  font-weight: 600;
}

.package-report__meta {
  color: var(--ls-text-secondary);
}

.package-report__note {
  color: var(--ls-text-muted);
}

.package-report__reason {
  color: var(--ls-warning);
}

.package-report__empty {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}
</style>
