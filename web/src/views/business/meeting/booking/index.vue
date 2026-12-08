<template>
  <div class="ls-page">
    <PageHeader
      title="预约台账"
      subtitle="按数据范围只读会议室预约，可强制取消未开始的已生效预约（#389 落地）"
    />
    <DataCard>
      <el-empty description="预约台账页面正在建设中" />
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'

/**
 * 后台「预约台账」（#388，ADR 0080）：本票只落路由与菜单落点，
 * 五档数据范围台账与强制取消在后续票（#389）落地。
 */
export default defineComponent({
  name: 'MeetingBookingLedgerPage',
  components: { DataCard, PageHeader },
})
</script>
