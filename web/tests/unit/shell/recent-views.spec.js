import { describe, expect, it } from 'vitest'
import {
  initialRecentViews,
  isWorkbenchView,
  lastViewForModule,
  recordRecentView,
  workbenchView,
} from '@/shell/recent-views'
import { queryCommandPalette } from '@/shell/command-palette'

const view = (path, title = path) => ({ path, title })

describe('最近访问历史 (recent-views)', () => {
  it('starts with workbench view', () => {
    const views = initialRecentViews()

    expect(views).toEqual([{ path: '/workbench', title: '工作台' }])
    expect(isWorkbenchView('/workbench')).toBe(true)
    expect(isWorkbenchView('/workbench?tab=1')).toBe(true)
    expect(isWorkbenchView('/work/pending')).toBe(false)
  })

  it('records most recent view first, dedupes by path and caps at limit', () => {
    let views = initialRecentViews()
    views = recordRecentView(views, view('/work/pending', '待处理'))
    views = recordRecentView(views, view('/system/sysUser', '用户管理'))
    views = recordRecentView(views, view('/work/pending', '待处理（新）'))

    expect(views).toEqual([
      { path: '/work/pending', title: '待处理（新）' },
      { path: '/system/sysUser', title: '用户管理' },
      { path: '/workbench', title: '工作台' },
    ])

    const capped = recordRecentView(views, view('/monitor/online', '在线用户'), 3)
    expect(capped.map((item) => item.path)).toEqual([
      '/monitor/online',
      '/work/pending',
      '/system/sysUser',
    ])
  })

  it('keeps full query string and resolves last view per module', () => {
    let views = [workbenchView()]
    views = recordRecentView(views, view('/system/processSet/templateSet?id=7', '审批模板设置'))
    views = recordRecentView(views, view('/work/processed', '已处理'))

    expect(lastViewForModule(views, 'work')).toBe('/work/processed')
    expect(lastViewForModule(views, 'system')).toBe('/system/processSet/templateSet?id=7')
    expect(lastViewForModule(views, 'tool')).toBeNull()
  })
})

describe('命令面板检索 (command-palette)', () => {
  const menus = [
    { path: '/system', title: '系统管理', type: 0, sort: 1 },
    { path: '/system/sysUser', parentPath: '/system', title: '用户管理', type: 1, sort: 1 },
  ]

  it('shows recent views and quick actions when query is empty', () => {
    const items = queryCommandPalette({
      menus,
      recentViews: [{ path: '/work/pending', title: '待处理' }],
      query: '',
    })

    expect(items.some((item) => item.kind === 'recent' && item.path === '/work/pending')).toBe(true)
    expect(items.some((item) => item.kind === 'action' && item.actionId === 'startApproval')).toBe(
      true,
    )
  })

  it('includes a searchable logout action', () => {
    const items = queryCommandPalette({
      menus,
      recentViews: [],
      query: '退出',
    })
    expect(items.some((item) => item.actionId === 'logout' && item.title === '退出登录')).toBe(true)
  })

  it('matches both quick actions and authorized pages when querying', () => {
    const items = queryCommandPalette({
      menus,
      recentViews: [],
      query: '用户',
    })

    expect(items.some((item) => item.kind === 'page' && item.path === '/system/sysUser')).toBe(true)
  })
})
