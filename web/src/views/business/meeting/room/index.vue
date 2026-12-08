<template>
  <div class="ls-page">
    <PageHeader
      title="会议室管理"
      subtitle="会议室资源、开放时段与是否需要审批（#389 落地完整 CRUD）"
    />
    <DataCard>
      <el-empty description="会议室管理页面正在建设中" />
    </DataCard>
  </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue'
import PageHeader from '@/components/PageHeader.vue'
import DataCard from '@/components/DataCard.vue'

/**
 * 后台「会议室管理」（#388，ADR 0080）：本票只落路由与菜单落点，
 * 资源配置 CRUD、停用与删除保护在后续票（#389）落地。
 */
export default defineComponent({
  name: 'MeetingRoomPage',
  components: { DataCard, PageHeader },
})
</script>
