<template>
  <div class="ls-page">
    <PageHeader
      title="会议室预约"
      subtitle="日占用时间轴、发起预约与我的预约（会议室预约实现票②③落地）"
    />
    <DataCard>
      <el-empty description="会议室预约页面正在建设中" />
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'

/**
 * 办事「会议室预约」（#388，ADR 0080）：本票只落路由与外壳导航骨架，
 * 占用时间轴、发起/取消/重提在后续票（#389）落地。
 */
export default defineComponent({
  name: 'WorkMeetingBooking',
  components: { DataCard, PageHeader },
})
</script>
