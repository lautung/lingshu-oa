import request from '@/request/request'
import type { ApiResponse, EntityId } from '@/types/domain'

export interface CarbonCopyRecipient {
  id: EntityId
  name: string
}

// #461 review：一次性拉满服务端上限（PageWindow.MAX_LIMIT=500），默认 200 会让大组织静默不可选。
export function findCarbonCopyRecipients(): Promise<ApiResponse<CarbonCopyRecipient[]>> {
  return request({
    url: '/admin/process/carbonCopyRecipients',
    method: 'get',
    params: { limit: 500 },
  })
}
