<template>
  <div v-loading="view.loading" class="ls-page ls-page--narrow apply-page">
    <PageHeader
      :title="view.template?.name || '发起审批'"
      subtitle="填写申请表单、可选抄送人与独立附件后提交发起"
      show-back
      @back="goBack"
    />

    <el-alert v-if="view.error" :title="view.error" type="error" :closable="false" show-icon />
    <div v-if="view.error && view.phase === 'editing'" class="retry-row">
      <el-button @click="start.reload">重试读取</el-button>
    </div>

    <section v-if="view.staleReview" class="stale-review" aria-label="核对新版表单">
      <h3 class="stale-review-title">
        审批模板已更新<span v-if="versionChange" class="stale-review-versions">{{
          versionChange
        }}</span>
      </h3>
      <p class="stale-review-desc">
        新版表单已加载，兼容的填写内容已保留。请核对以下变更、补齐必填项后确认提交新版。
      </p>
      <div v-if="view.staleReview.kept.length" class="stale-review-group">
        <h4>已保留的填写内容</h4>
        <ul>
          <li v-for="item in view.staleReview.kept" :key="item.field">
            {{ item.title }}：{{ formFieldText(item.value) }}
          </li>
        </ul>
      </div>
      <div v-if="view.staleReview.incompatible.length" class="stale-review-group">
        <h4>不兼容的字段（未保留原填写内容）</h4>
        <ul>
          <li v-for="item in view.staleReview.incompatible" :key="item.field">
            {{ item.message }}
          </li>
        </ul>
      </div>
      <div v-if="view.staleReview.missingRequired.length" class="stale-review-group">
        <h4>需补齐的必填项</h4>
        <ul>
          <li v-for="item in view.staleReview.missingRequired" :key="item.field">
            {{ item.title }}：{{ item.message }}
          </li>
        </ul>
      </div>
      <div class="stale-review-actions">
        <el-button
          type="primary"
          :loading="view.phase === 'sending'"
          :disabled="view.locked"
          @click="confirmStaleSubmit"
        >
          确认并提交新版
        </el-button>
      </div>
    </section>

    <template v-if="view.template">
      <DataCard title="申请信息" class="apply-form-card">
        <div class="carbon-copy-field">
          <label for="carbon-copy-users">抄送给</label>
          <el-select
            id="carbon-copy-users"
            v-model="ccUserIds"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            placeholder="选择知情人（可不选）"
            class="carbon-copy-select"
            :disabled="view.locked"
          >
            <el-option
              v-for="recipient in view.recipients"
              :key="recipient.id"
              :label="recipient.name"
              :value="recipient.id"
            />
          </el-select>
        </div>

        <div class="form-create-wrap">
          <form-create
            ref="formCreateRef"
            v-model="formData"
            :rule="rule"
            :option="option"
            @submit="start.submit"
          />
          <el-button
            v-if="rule.length === 0"
            type="primary"
            class="empty-form-submit"
            :disabled="view.locked"
            :loading="view.phase === 'sending'"
            @click="submitEmptyForm"
          >
            提交
          </el-button>
        </div>
      </DataCard>

      <ApprovalStartAttachments :start="start" />
    </template>

    <section
      v-if="view.phase === 'unconfirmed' || view.phase === 'completed'"
      class="confirmation"
      aria-label="核实发起结果"
    >
      <h3>{{ view.phase === 'completed' ? '本次已发起' : '发起结果待确认' }}</h3>
      <p>
        {{
          view.phase === 'completed'
            ? '请查看已发起，再结束本次内容。'
            : '请先核实已发起。暂未找到对应审批，并不能证明本次发起没有成功。'
        }}
      </p>
      <div class="confirmation-actions">
        <router-link class="confirmation-link" :to="ROUTES.STARTED">查看已发起</router-link>
        <el-button @click="start.finishFoundApproval">已找到，结束本次</el-button>
        <el-button v-if="view.phase === 'unconfirmed'" @click="start.prepareStartAgain">
          仍未找到，重新发起
        </el-button>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import { ROUTES } from '@/navigation/constants'
import { useApprovalStart } from '@/work/approval-start-browser'
import ApprovalStartAttachments from '@/work/ApprovalStartAttachments.vue'
import { formFieldText } from '@/work/form-values'

defineOptions({ name: 'WorkStartApply' })

const route = useRoute()
const router = useRouter()
const start = useApprovalStart(() =>
  typeof route.params.processTemplateId === 'string' ? route.params.processTemplateId : undefined,
)
const { view, formData, ccUserIds, rule, option } = start

interface FormCreateRef {
  fapi?: { validate?: () => Promise<unknown> }
}

const formCreateRef = ref<FormCreateRef | null>(null)

const versionChange = computed(() => {
  const stale = view.value.staleReview
  if (!stale) return ''
  const labels = [stale.oldVersionLabel, stale.newVersionLabel].filter(Boolean)
  return labels.length ? `（${labels.join(' → ')}）` : ''
})

async function validateFormBeforeStaleSubmit(): Promise<boolean> {
  if (rule.value.length === 0) return true
  const api = formCreateRef.value?.fapi
  if (!api || typeof api.validate !== 'function') return false
  try {
    await api.validate()
    return true
  } catch {
    return false
  }
}

async function confirmStaleSubmit() {
  if (!(await validateFormBeforeStaleSubmit())) return
  await start.confirmStaleSubmit(formData.value)
}

function submitEmptyForm() {
  void start.submit(formData.value)
}

function goBack() {
  void router.push(ROUTES.START)
}
</script>

<style lang="scss" scoped>
.retry-row {
  display: flex;
}

.stale-review {
  padding: 16px 20px;
  margin-bottom: 16px;
  background: var(--ls-warning-tint);
  border: 1px solid var(--ls-warning);
  border-radius: var(--ls-radius-md);

  &-title {
    margin: 0 0 6px;
    font-size: 15px;
    font-weight: 600;
    color: var(--ls-text-primary);
  }

  &-versions {
    margin-left: 4px;
    font-weight: 500;
    color: var(--ls-text-secondary);
  }

  &-desc {
    margin: 0 0 12px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--ls-text-secondary);
  }

  &-group {
    margin-bottom: 10px;

    h4 {
      margin: 0 0 4px;
      font-size: 13px;
      font-weight: 600;
      color: var(--ls-text-primary);
    }

    ul {
      margin: 0;
      padding-left: 18px;
      font-size: 13px;
      line-height: 1.6;
      color: var(--ls-text-secondary);
    }
  }

  &-actions {
    display: flex;
    justify-content: flex-end;
  }
}

.carbon-copy-field {
  display: grid;
  gap: 8px;
  max-width: 560px;
  margin-bottom: 18px;

  label {
    font-size: 13px;
    font-weight: 500;
    color: var(--ls-text-secondary);
  }
}

.carbon-copy-select {
  width: 100%;
}

.form-create-wrap {
  padding-top: 16px;
  border-top: 1px solid var(--ls-border-subtle);
}

.confirmation {
  padding: 16px 20px;
  background: var(--ls-warning-tint);
  border: 1px solid var(--ls-warning);
  border-radius: var(--ls-radius-md);

  h3 {
    margin: 0 0 6px;
    font-size: 15px;
    font-weight: 600;
    color: var(--ls-text-primary);
  }

  p {
    margin: 0 0 12px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--ls-text-secondary);
  }
}

.confirmation-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;

  .el-button {
    margin: 0;
  }
}

.confirmation-link {
  font-size: 13px;
  font-weight: 600;
  color: var(--ls-primary);
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}
</style>
