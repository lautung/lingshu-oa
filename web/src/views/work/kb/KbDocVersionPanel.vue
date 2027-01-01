<script setup lang="ts">
import { computed, onBeforeUnmount, reactive } from 'vue'
import { fetchKbImageBlob } from '@/api/kb'
import type { createKbVersionHistory } from '@/config/kb-version'
import SafeRichText from '@/richtext/SafeRichText.vue'
import { KB_IMAGE_PATH } from '@/richtext/rich-images'

const props = defineProps<{ history: ReturnType<typeof createKbVersionHistory> }>()
const state = reactive(props.history)
const diff = computed(() => state.compare.diff)
const groups = { removed: '已删除', added: '新增', unchanged: '未变' } as const
const labels = { delete: '已删除', insert: '新增', equal: '未变' }
const split = computed(() => state.compareMode === 'side-by-side')
onBeforeUnmount(state.close)
</script>

<template>
  <el-drawer
    :model-value="state.isOpen"
    title="版本历史"
    size="min(920px, 96vw)"
    destroy-on-close
    @close="state.close"
  >
    <section
      v-loading="state.loadingVersions || state.loadingSelected || state.restoring"
      class="versions"
    >
      <p v-if="state.restoreError" role="alert">{{ state.restoreError }}</p>
      <section v-if="state.draft" aria-label="恢复草稿">
        <p v-if="state.previewing" role="status">
          恢复草稿预览 · 来源 V{{ state.draft.source.versionNo }}。确认发布前，读者仍看到 V{{
            state.currentVersionNo
          }}。
        </p>
        <el-button v-else @click="state.previewRestore">预览恢复草稿</el-button>
        <section v-if="state.restoreAttachmentDiff" aria-label="当前附件差异">
          <p>恢复草稿 → 当前文档附件（含未增版的变更）</p>
          <template v-for="(label, group) in groups" :key="group">
            <p v-for="file in state.restoreAttachmentDiff[group]" :key="file.id" :class="group">
              {{ label }} · {{ file.fileName }}
            </p>
          </template>
        </section>
        <el-button v-if="state.canCompareRestore" @click="state.compareRestore"
          >与当前版本快照对比</el-button
        >
        <el-button @click="state.cancelRestore">取消恢复</el-button>
        <el-button v-if="state.previewing" type="primary" @click="state.publishRestore"
          >确认发布</el-button
        >
      </section>
      <p v-if="state.downloadError" role="alert">{{ state.downloadError }}</p>
      <p v-if="state.versionsError" role="alert">
        {{ state.versionsError }} <el-button @click="state.reload()">重试</el-button>
      </p>
      <p v-if="state.selectedError" role="alert">{{ state.selectedError }}</p>
      <el-button v-if="state.view !== 'list'" @click="state.backToList">返回列表</el-button>
      <template v-if="state.view === 'list'">
        <el-button
          v-if="state.versions.length >= 2"
          @click="state.setCompareRange(state.versions[1].versionNo, state.versions[0].versionNo)"
          >对比版本</el-button
        >
        <p v-if="!state.versions.length && !state.loadingVersions && !state.versionsError">
          暂无版本
        </p>
        <article v-for="item in state.versions" :key="item.versionNo">
          <el-button link type="primary" @click="state.viewVersion(item.versionNo)"
            >查看 V{{ item.versionNo }}</el-button
          >
          <strong>{{ item.title }}</strong>
          <p>
            {{ item.editorName || item.editorId }} · {{ item.publishTime }} ·
            {{ item.changeNote || '无变更说明' }}
          </p>
        </article>
      </template>
      <article v-else-if="state.view === 'view' && state.selected">
        <p v-if="state.isHistorical && !state.previewing" role="status">
          这是历史版本，当前为 V{{ state.currentVersionNo }}
          <el-button v-if="state.revision != null && !state.draft" @click="state.restoreVersion"
            >恢复为草稿</el-button
          >
        </p>
        <h2>V{{ state.selected.versionNo }} · {{ state.selected.title }}</h2>
        <SafeRichText
          :html="state.selected.content || ''"
          :image-path-pattern="KB_IMAGE_PATH"
          :load-image="fetchKbImageBlob"
        />
        <h3 class="ls-section-title">历史附件</h3>
        <el-button
          v-for="file in state.selected.attachments"
          :key="file.id"
          :loading="state.downloading === file.id"
          @click="state.download(file)"
          >{{ file.fileName }}</el-button
        >
      </article>
      <template v-else-if="state.view === 'compare'">
        <p>
          从
          <select
            aria-label="起始版本"
            :value="state.compare.fromVersionNo"
            @change="
              state.setCompareRange(
                Number(($event.target as HTMLSelectElement).value),
                state.compare.toVersionNo,
              )
            "
          >
            <option v-for="item in state.versions" :key="item.versionNo" :value="item.versionNo">
              V{{ item.versionNo }}
            </option>
          </select>
          到
          <select
            aria-label="目标版本"
            :value="state.compare.toVersionNo"
            @change="
              state.setCompareRange(
                state.compare.fromVersionNo,
                Number(($event.target as HTMLSelectElement).value),
              )
            "
          >
            <option v-for="item in state.versions" :key="item.versionNo" :value="item.versionNo">
              V{{ item.versionNo }}
            </option>
          </select>
          <el-button
            :disabled="!state.canCompare"
            :loading="state.compare.loading"
            @click="state.loadCompare"
            >开始对比</el-button
          >
        </p>
        <p v-if="state.compare.error" role="alert">{{ state.compare.error }}</p>
        <section v-if="diff" :aria-label="split ? '并排对比' : '行内对比'">
          <el-button :aria-pressed="split" @click="state.setCompareMode('side-by-side')"
            >并排</el-button
          >
          <el-button :aria-pressed="!split" @click="state.setCompareMode('inline')">行内</el-button>
          <h3>标题</h3>
          <div :class="{ split }">
            <div v-if="diff.titleChanged" class="removed">已删除 · {{ diff.fromTitle }}</div>
            <div v-else-if="split">{{ diff.fromTitle }}</div>
            <div :class="{ added: diff.titleChanged }">
              {{ diff.titleChanged ? '新增' : '未变' }} · {{ diff.toTitle }}
            </div>
          </div>
          <h3>正文</h3>
          <div v-for="(op, index) in diff.ops" :key="index" :class="{ split }">
            <div v-if="split && op.type === 'insert'" />
            <div :class="op.type">{{ labels[op.type] }} · {{ op.blocks.join('\n') }}</div>
            <div v-if="split && op.type === 'equal'">{{ op.blocks.join('\n') }}</div>
          </div>
          <h3>图片与附件</h3>
          <article v-for="(label, group) in groups" :key="group" :class="group">
            <strong>{{ label }}</strong>
            <span v-for="id in diff.imageDiff?.[group]" :key="id"> 图片 #{{ id }}</span>
            <el-button
              v-for="file in diff.attachmentDiff?.[group]"
              :key="file.id"
              :loading="state.downloading === file.id"
              @click="state.download(file, group)"
              >{{ file.fileName }}</el-button
            >
          </article>
        </section>
      </template>
    </section>
  </el-drawer>
</template>

<style scoped>
.versions {
  overflow-wrap: anywhere;
}
article,
.split > div,
.insert,
.delete,
.equal {
  padding: 12px;
  white-space: pre-wrap;
}
article {
  border-bottom: 1px solid var(--el-border-color);
}
.split {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.delete,
.removed {
  background: color-mix(in srgb, var(--el-color-danger) 16%, transparent);
}
.insert,
.added {
  background: color-mix(in srgb, var(--el-color-success) 16%, transparent);
}
[role='alert'] {
  color: var(--el-color-danger);
}
select {
  color: inherit;
  background: var(--el-bg-color);
  padding: 6px;
  margin-right: 8px;
}
</style>
