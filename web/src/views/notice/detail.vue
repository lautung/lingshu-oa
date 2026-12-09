<template>
  <div class="ls-page ls-page--reading notice-detail">
    <PageHeader title="公告详情">
      <template #actions>
        <el-button @click="backToNotice">返回全部公告</el-button>
      </template>
    </PageHeader>

    <ListLoadError
      :status="status === 'failed' ? 'failed' : 'ready'"
      :error="error"
      @retry="load"
    />

    <DataCard v-if="status === 'loading'">
      <p role="status" class="notice-loading">正在读取公告…</p>
    </DataCard>

    <DataCard v-else-if="status === 'missing'" class="notice-missing">
      <el-empty description="公告不存在或已下线">
        <el-button type="primary" @click="backToNotice">返回全部公告</el-button>
      </el-empty>
    </DataCard>

    <article v-else-if="status === 'ready' && detail" class="ls-card ls-card--padded notice-card">
      <div class="notice-head">
        <div class="notice-head-badge">
          <DictTag
            :dict-type="DICT_TYPES.noticeType"
            :value="detail.type"
            :tag-type="detail.typeTagType"
          />
        </div>
        <h3 class="notice-title">{{ detail.title }}</h3>
        <p class="notice-meta ls-tnum">
          发布人：{{ detail.publisherName }} · {{ detail.publishTime }}
        </p>
      </div>
      <SafeRichText :html="detail.content" />
    </article>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'

import DataCard from '@/components/DataCard.vue'
import DictTag from '@/components/DictTag.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import { DICT_TYPES } from '@/config/dict'
import SafeRichText from '@/richtext/SafeRichText.vue'
import { markNoticeRead } from '@/notice/api'
import { detailRequest, presentDetail } from '@/notice/config'
import { refreshNoticeUnread } from '@/notice/unread-browser'
import { openRequestScope } from '@/request/request-scope'
import { PATHS } from '@/router/paths'
import { useUserStore } from '@/store/modules/user'
import type { NoticeDetailRecord, NoticeDetailView } from '@/types/domain'

/**
 * 公告详情（ADR 0055）：加载成功后自动写已读回执，幂等且每次访问只写一次；
 * 撤回/删除/不存在按不存在视图处理，不画成错误页。
 */
export default defineComponent({
  name: 'NoticeDetail',
  components: { DataCard, DictTag, ListLoadError, SafeRichText, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const scope = openRequestScope(recognition, { notifyNormalErrors: false })
    return {
      scope,
      DICT_TYPES,
      writeReadRequest: markNoticeRead,
      refreshUnread: refreshNoticeUnread,
    }
  },
  data() {
    return {
      status: 'loading' as 'loading' | 'ready' | 'missing' | 'failed',
      error: '',
      detail: null as NoticeDetailView | null,
      writtenIds: [] as string[],
      sequence: 0,
    }
  },
  computed: {
    noticeId(): string {
      const value = this.$route.params.id
      return Array.isArray(value) ? value[0] || '' : value || ''
    },
  },
  watch: {
    noticeId: {
      immediate: true,
      handler() {
        void this.load()
      },
    },
  },
  methods: {
    async load() {
      const id = this.noticeId
      if (!id) {
        this.status = 'missing'
        this.detail = null
        return
      }
      const number = ++this.sequence
      this.status = 'loading'
      this.error = ''
      try {
        const response = await this.scope.request<NoticeDetailRecord | null>(
          detailRequest(id),
          () => number === this.sequence && this.noticeId === id,
        )
        if (number !== this.sequence) return
        const data = response?.data
        if (!data) {
          this.detail = null
          this.status = 'missing'
          return
        }
        this.detail = presentDetail(data)
        this.status = 'ready'
        void this.writeRead(id)
      } catch (failure) {
        if (number !== this.sequence) return
        this.status = 'failed'
        this.error =
          failure && typeof failure === 'object' && 'message' in failure
            ? String((failure as { message?: unknown }).message || '')
            : ''
      }
    },
    async writeRead(id: string) {
      if (this.writtenIds.includes(id)) return
      this.writtenIds.push(id)
      try {
        await this.writeReadRequest(id)
        this.refreshUnread()
      } catch {
        this.writtenIds = this.writtenIds.filter((value) => value !== id)
      }
    },
    backToNotice() {
      void this.$router.push(PATHS.NOTICE)
    },
  },
})
</script>

<style lang="scss" scoped>
.notice-loading {
  margin: 12px 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.notice-card {
  padding: 28px 32px;
}

.notice-head {
  margin-bottom: 20px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--ls-border-subtle);
}

.notice-title {
  margin: 10px 0 8px;
  font-size: 22px;
  font-weight: 700;
  line-height: 1.35;
  color: var(--ls-text-primary);
  overflow-wrap: anywhere;
}

.notice-meta {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-muted);
}

@media (max-width: 720px) {
  .notice-card {
    padding: 18px 16px;
  }

  .notice-title {
    font-size: 18px;
  }
}
</style>
