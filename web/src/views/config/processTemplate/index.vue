<template>
  <div class="ls-page process-template-page">
    <PageHeader title="审批模板" subtitle="设计审批表单、部署 BPMN 流程并发布上线供全员发起">
      <template #actions>
        <el-button v-hasPermi="permissions.add" type="primary" @click="openCreate">新建</el-button>
      </template>
    </PageHeader>

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="view.status === 'loading'" :data="rows" :empty-text="emptyText" stripe>
          <el-table-column
            type="index"
            label="序号"
            width="70"
            align="center"
            :index="list.rowIndex"
          />
          <el-table-column prop="name" label="审批名称" min-width="140" />
          <el-table-column label="图标" width="80" align="center">
            <template #default="scope">
              <img v-if="scope.row.iconUrl" :src="scope.row.iconUrl" class="template-icon" alt="" />
            </template>
          </el-table-column>
          <el-table-column prop="processTypeName" label="审批类型" min-width="120" />
          <el-table-column prop="description" label="描述" min-width="160" />
          <el-table-column label="状态" width="220">
            <template #default="scope">
              <div>{{ scope.row.statusLabel }}</div>
              <small v-if="scope.row.availabilityMessage" class="availability-message">
                {{ scope.row.availabilityMessage }}
              </small>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.createTime }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="updateTime" label="更新时间" min-width="170">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.updateTime }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="260" align="center">
            <template #default="scope">
              <el-button link @click="show(scope.row)">查看</el-button>
              <el-button
                v-if="scope.row.canEdit"
                v-hasPermi="permissions.edit"
                link
                @click="openEdit(scope.row.id)"
              >
                编辑
              </el-button>
              <el-button
                v-if="scope.row.canDelete"
                v-hasPermi="permissions.remove"
                link
                @click="remove(scope.row)"
                >删除</el-button
              >
              <el-button
                v-if="scope.row.canPublish"
                v-hasPermi="permissions.publish"
                link
                @click="publishTemplate(scope.row)"
              >
                发布
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <ListPagination
          :page="view.page"
          :size="view.size"
          :total="view.total"
          @page-change="list.handlePageChange"
          @size-change="list.handleSizeChange"
        />
      </template>
    </DataCard>

    <el-dialog v-model="previewVisible" title="查看审批模板" width="560px">
      <div class="preview-section">
        <h3 class="ls-section-title">基本信息</h3>
        <div class="ls-kv-grid">
          <div class="ls-kv-item">
            <span class="ls-kv-label">审批类型</span>
            <span class="ls-kv-value">{{ preview.processTypeName || '—' }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">名称</span>
            <span class="ls-kv-value">{{ preview.name || '—' }}</span>
          </div>
          <div class="ls-kv-item">
            <span class="ls-kv-label">创建时间</span>
            <span class="ls-kv-value ls-tnum">{{ preview.createTime || '—' }}</span>
          </div>
        </div>
      </div>

      <div class="preview-section">
        <h3 class="ls-section-title">表单信息</h3>
        <div class="preview-form-wrap">
          <form-create v-if="previewVisible" :rule="previewRule" :option="previewOption" />
        </div>
      </div>
      <template #footer>
        <el-button @click="previewVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'

import request from '@/request/request'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  PROCESS_TEMPLATE_PERMISSIONS,
  PUBLISH_CONFIRM_MESSAGE,
  listRequest,
  presentDesignerState,
  presentListRecord,
  publish,
  removeUnpublished,
} from '@/config/process-template'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import type { NoListQuery } from '@/list/list-read'
import { templateSetPath } from '@/router/paths'
import { openRequestScope } from '@/request/request-scope'
import { useUserStore } from '@/store/modules/user'
import type {
  FormDesignerOption,
  FormRule,
  ProcessTemplateListItem,
  ProcessTemplateRecord,
} from '@/types/domain'

export default defineComponent({
  name: 'ProcessTemplateList',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<ProcessTemplateRecord, ProcessTemplateListItem, NoListQuery>({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size }) => listRequest(page, size),
      present: presentListRecord,
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    return {
      permissions: PROCESS_TEMPLATE_PERMISSIONS,
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
    }
  },
  data() {
    return {
      previewVisible: false,
      preview: {} as ProcessTemplateRecord,
      previewRule: [] as FormRule[],
      previewOption: { submitBtn: false } as FormDesignerOption,
    }
  },
  methods: {
    openCreate() {
      this.$router.push(templateSetPath())
    },
    openEdit(id: string | number | undefined) {
      if (id == null) return
      this.$router.push(templateSetPath(id))
    },
    show(row: ProcessTemplateRecord) {
      this.preview = row
      const design = presentDesignerState(row)
      this.previewRule = design.rule
      this.previewOption = Object.assign({}, design.option, { submitBtn: false })
      this.previewVisible = true
    },
    publishTemplate(template: ProcessTemplateRecord) {
      return this.list.confirmWrite(
        PUBLISH_CONFIRM_MESSAGE,
        () => publish(template, request),
        '发布成功',
      )
    },
    remove(template: ProcessTemplateRecord) {
      return this.list.confirmRemove(
        '此操作将永久删除该审批模板, 是否继续?',
        () => removeUnpublished(template, request),
        '删除成功',
      )
    },
  },
})
</script>

<style lang="scss" scoped>
.template-icon {
  width: 30px;
  height: 30px;
  vertical-align: middle;
  border-radius: 6px;
}

.availability-message {
  color: var(--ls-warning);
}

.preview-section + .preview-section {
  margin-top: 20px;
}

.preview-form-wrap {
  padding: 14px;
  border-radius: var(--ls-radius-md, 10px);
  border: 1px solid var(--ls-border);
  background: var(--ls-surface-subtle);
}
</style>
