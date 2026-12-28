import { expect } from '@playwright/test'

import type { Oracle } from './oracle'

interface FeedPage {
  records: { id: number }[]
  total: number
  pages: number
}

async function collectUnreadIds(oracle: Oracle, user: string): Promise<number[]> {
  const ids: number[] = []
  for (let page = 1; page <= 50; page += 1) {
    const body = await oracle.call<FeedPage>(
      user,
      'get',
      `/admin/notices/feed?page=${page}&limit=100&unreadOnly=true`,
    )
    ids.push(...body.records.map((row) => row.id))
    if (body.records.length < 100 || page >= body.pages) break
  }
  return ids
}

/**
 * 先把全部未读 id 收集完再逐条标记：边翻页边标记会让列表收缩，下一页 offset 跳过未读。
 * 标记后回读未读列表确认清零，避免把残留带入角标断言。
 */
export async function markAllNoticesRead(oracle: Oracle, user: string): Promise<void> {
  const ids = await collectUnreadIds(oracle, user)
  for (const id of ids) {
    await oracle.call(user, 'post', `/admin/notices/${id}/read`)
  }
  const remaining = await collectUnreadIds(oracle, user)
  expect(remaining, `已读清理后不应残留未读：${remaining.join(',')}`).toEqual([])
}
