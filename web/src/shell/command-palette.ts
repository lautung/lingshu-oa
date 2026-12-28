import { translate as t } from '@/i18n'
import { PATHS } from '@/router/paths'
import type { BackofficeMenuEntry } from '@/types/domain'
import { buildMenuSearch, searchMenus, type MenuSearchEntry } from './menu-search'
import type { RecentView } from './recent-views'

export type CommandItemKind = 'action' | 'recent' | 'page'

export interface CommandPaletteAction {
  id: string
  title: string
  hint: string
  icon: string
  keywords: string[]
}

export interface CommandPaletteItem {
  key: string
  kind: CommandItemKind
  title: string
  subtitle: string
  icon: string
  path?: string
  actionId?: string
}

export const COMMAND_PALETTE_LIMIT = 10

export function builtinCommandActions(): CommandPaletteAction[] {
  return [
    {
      id: 'startApproval',
      title: t('shell.commandPalette.actions.startApproval'),
      hint: t('shell.modules.work'),
      icon: 'EditPen',
      keywords: ['start', 'approval', '发起审批', '审批', '新建'],
    },
    {
      id: 'openPending',
      title: t('shell.commandPalette.actions.openPending'),
      hint: t('shell.modules.work'),
      icon: 'AlarmClock',
      keywords: ['pending', 'todo', '待处理', '待办', '审批'],
    },
    {
      id: 'myAttendance',
      title: t('shell.commandPalette.actions.myAttendance'),
      hint: t('shell.modules.work'),
      icon: 'Clock',
      keywords: ['punch', 'attendance', '打卡', '考勤'],
    },
    {
      id: 'toggleTheme',
      title: t('shell.commandPalette.actions.toggleTheme'),
      hint: t('shell.userMenu.theme'),
      icon: 'Sun',
      keywords: ['theme', 'dark', 'light', '主题', '暗色', '亮色', '夜间'],
    },
    {
      id: 'toggleLocale',
      title: t('shell.commandPalette.actions.toggleLocale'),
      hint: t('shell.locale.label'),
      icon: 'Language',
      keywords: ['language', 'locale', 'english', '中文', '语言'],
    },
    {
      id: 'openProfile',
      title: t('shell.commandPalette.actions.openProfile'),
      hint: t('shell.userMenu.profile'),
      icon: 'User',
      keywords: ['profile', 'account', '个人中心', '头像', '改密'],
    },
    {
      id: 'lockScreen',
      title: t('shell.commandPalette.actions.lockScreen'),
      hint: t('shell.userMenu.lock'),
      icon: 'Lock',
      keywords: ['lock', '锁屏', '锁定'],
    },
    {
      id: 'logout',
      title: t('shell.commandPalette.actions.logout'),
      hint: t('shell.userMenu.logout'),
      icon: 'Logout',
      keywords: ['logout', 'signout', '退出', '登出', '注销'],
    },
  ]
}

function normalize(value: string): string {
  return value.trim().toLowerCase()
}

function matchesAction(action: CommandPaletteAction, query: string): boolean {
  if (normalize(action.title).includes(query)) return true
  if (normalize(action.hint).includes(query)) return true
  return action.keywords.some((keyword) => normalize(keyword).includes(query))
}

function toPageItem(entry: MenuSearchEntry): CommandPaletteItem {
  return {
    key: `page:${entry.path}`,
    kind: 'page',
    title: entry.title,
    subtitle: entry.trail.join(' / '),
    icon: 'Document',
    path: entry.path,
  }
}

export function resolveActionPath(actionId: string): string | null {
  if (actionId === 'startApproval') return PATHS.WORK_START
  if (actionId === 'openPending') return PATHS.WORK_PENDING
  if (actionId === 'myAttendance') return PATHS.WORK_MY_ATTENDANCE
  if (actionId === 'openProfile') return PATHS.PROFILE
  return null
}

/**
 * 构建并过滤 ⌘K 命令面板条目（ADR 0078）：
 * - 空查询：展示最近访问（排除空白）+ 快捷指令；
 * - 有查询：匹配快捷指令 + 已授权菜单页面（沿用 menu-search.ts）。
 */
export function queryCommandPalette(options: {
  menus: BackofficeMenuEntry[]
  recentViews: readonly RecentView[]
  query: string
  limit?: number
}): CommandPaletteItem[] {
  const limit = options.limit ?? COMMAND_PALETTE_LIMIT
  const normalized = normalize(options.query)
  const actions = builtinCommandActions()

  if (!normalized) {
    const recentItems: CommandPaletteItem[] = options.recentViews.slice(0, 4).map((view) => ({
      key: `recent:${view.path}`,
      kind: 'recent',
      title: view.title,
      subtitle: view.path,
      icon: 'Clock',
      path: view.path,
    }))
    const actionItems: CommandPaletteItem[] = actions.slice(0, 5).map((action) => ({
      key: `action:${action.id}`,
      kind: 'action',
      title: action.title,
      subtitle: action.hint,
      icon: action.icon,
      actionId: action.id,
    }))
    return [...recentItems, ...actionItems].slice(0, limit)
  }

  const matchedActions: CommandPaletteItem[] = actions
    .filter((action) => matchesAction(action, normalized))
    .map((action) => ({
      key: `action:${action.id}`,
      kind: 'action',
      title: action.title,
      subtitle: action.hint,
      icon: action.icon,
      actionId: action.id,
    }))

  const menuEntries = buildMenuSearch(options.menus)
  const matchedPages = searchMenus(menuEntries, options.query, limit).map(toPageItem)

  return [...matchedActions, ...matchedPages].slice(0, limit)
}
