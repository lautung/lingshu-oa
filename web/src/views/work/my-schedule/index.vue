<template>
  <div class="ls-page">
    <PageHeader
      title="我的日程"
      subtitle="月/周/日视图、个人与受邀日程、同事忙闲与会议纪要（日程会议实现票②③落地）"
    />
    <DataCard>
      <el-empty description="我的日程页面正在建设中" />
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'

/**
 * 办事「我的日程」（#388，ADR 0080）：本票只落路由与外壳导航骨架，
 * 月/周/日视图、受邀确认、同事忙闲与纪要在后续票（#390）落地。
 */
export default defineComponent({
  name: 'WorkMySchedule',
  components: { DataCard, PageHeader },
})
</script>
