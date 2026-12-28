import { describe, expect, it } from 'vitest'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { buildLoginRedirectPath, resolveAuthGuard } from '@/navigation'
import { AUTH_WHITELIST, ROUTES, getDefaultPostLoginRoute } from '@/navigation/constants'
import { PATHS } from '@/router/paths'
import { setupNavigation } from '@/router/guard'
import { useUserStore } from '@/store/modules/user'

describe('认证守卫', () => {
  it('lands authenticated users on the workbench', () => {
    expect(getDefaultPostLoginRoute()).toBe(PATHS.WORKBENCH)
  })

  it('redirects unauthenticated users to login with the return path', () => {
    expect(
      resolveAuthGuard({
        path: ROUTES.PENDING,
        fullPath: '/work/pending?page=2',
        hasToken: false,
      }),
    ).toEqual({
      action: 'redirect',
      to: `${ROUTES.LOGIN}?redirect=${encodeURIComponent('/work/pending?page=2')}`,
    })
  })

  it('allows the login page without a token', () => {
    expect(resolveAuthGuard({ path: ROUTES.LOGIN, hasToken: false })).toEqual({
      action: 'allow',
    })
  })

  it('allows the anonymous register page without a token', () => {
    expect(resolveAuthGuard({ path: ROUTES.REGISTER, hasToken: false })).toEqual({
      action: 'allow',
    })
  })

  it('allows login and register case variants without a token', () => {
    expect(resolveAuthGuard({ path: '/LOGIN', hasToken: false })).toEqual({ action: 'allow' })
    expect(resolveAuthGuard({ path: '/Register', hasToken: false })).toEqual({ action: 'allow' })
  })

  it('redirects authenticated users away from login to 工作台', () => {
    expect(resolveAuthGuard({ path: ROUTES.LOGIN, hasToken: true })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('redirects authenticated users away from register to 工作台', () => {
    expect(resolveAuthGuard({ path: ROUTES.REGISTER, hasToken: true })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('redirects authenticated users away from case-variant login and register', () => {
    expect(resolveAuthGuard({ path: '/LOGIN', hasToken: true })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
    expect(resolveAuthGuard({ path: '/Register', hasToken: true })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('preserves query and hash in the return path', () => {
    expect(
      resolveAuthGuard({
        path: '/work/pending',
        fullPath: '/work/pending?page=2#row-3',
        hasToken: false,
      }),
    ).toEqual({
      action: 'redirect',
      to: `${ROUTES.LOGIN}?redirect=${encodeURIComponent('/work/pending?page=2#row-3')}`,
    })
  })

  it('whitelists login and register only', () => {
    expect(AUTH_WHITELIST).toEqual([ROUTES.LOGIN, ROUTES.REGISTER])
  })
})

describe('登录重定向路径', () => {
  it('preserves a valid internal path with query and hash', () => {
    expect(buildLoginRedirectPath('/work/pending?page=2&keyword=%E5%BC%A0%E4%B8%89#row-3')).toBe(
      '/work/pending?page=2&keyword=%E5%BC%A0%E4%B8%89#row-3',
    )
    expect(buildLoginRedirectPath('/system/sysUser')).toBe('/system/sysUser')
  })

  it('falls back to 工作台 when the target is empty', () => {
    expect(buildLoginRedirectPath()).toBe(PATHS.WORKBENCH)
    expect(buildLoginRedirectPath('')).toBe(PATHS.WORKBENCH)
  })

  it.each([
    '//evil.example/steal',
    '///evil.example/steal',
    'https://evil.example/steal',
    'http://evil.example/steal',
    'javascript:alert(1)',
    '/\\evil.example/steal',
    'evil.example/steal',
    '/work/pending\r\nLocation: https://evil.example',
  ])('rejects the unsafe redirect target %s', (target) => {
    expect(buildLoginRedirectPath(target)).toBe(PATHS.WORKBENCH)
  })
})

const USER_PAGE = [
  { path: '/system', title: '组织与权限', type: 0, sort: 1 },
  { path: '/system/sysUser', parentPath: '/system', title: '用户管理', type: 1, sort: 1 },
]

const PROCESS_INSTANCE_PAGE = [
  { path: '/system/processMgr', title: '审批管理', type: 0, sort: 1 },
  {
    path: '/system/processMgr/process',
    parentPath: '/system/processMgr',
    title: '审批实例查询',
    type: 1,
    sort: 1,
  },
]

describe('后台页面授予守卫', () => {
  it('allows a granted page', () => {
    expect(resolveAuthGuard({ path: '/system/sysUser', hasToken: true, menus: USER_PAGE })).toEqual(
      { action: 'allow' },
    )
  })

  it('redirects an authenticated user off an ungranted backoffice page to 工作台', () => {
    expect(resolveAuthGuard({ path: '/system/sysUser', hasToken: true, menus: [] })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('allows a directory only when a granted page falls under it', () => {
    expect(
      resolveAuthGuard({
        path: '/system/processMgr',
        hasToken: true,
        menus: PROCESS_INSTANCE_PAGE,
      }),
    ).toEqual({ action: 'allow' })
  })

  it('redirects a directory with no granted page under it', () => {
    expect(
      resolveAuthGuard({ path: '/system/processMgr', hasToken: true, menus: USER_PAGE }),
    ).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('covers a detail subpath under a granted page', () => {
    expect(
      resolveAuthGuard({
        path: '/system/processMgr/process/123',
        hasToken: true,
        menus: PROCESS_INSTANCE_PAGE,
      }),
    ).toEqual({ action: 'allow' })
  })

  it('covers the hidden notice editor as a prefix of the granted notice page', () => {
    const noticePage = [
      { path: '/system', title: '组织与权限', type: 0, sort: 1 },
      { path: '/system/notice', parentPath: '/system', title: '通知公告', type: 1, sort: 1 },
    ]

    expect(
      resolveAuthGuard({ path: '/system/notice/edit/7', hasToken: true, menus: noticePage }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({ path: '/system/notice/edit', hasToken: true, menus: noticePage }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({ path: '/system/notice/edit/7', hasToken: true, menus: USER_PAGE }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
  })

  it('allows a hidden page only through its own menus entry', () => {
    const roleWithoutHidden = [
      { path: '/system', title: '组织与权限', type: 0, sort: 1 },
      { path: '/system/sysRole', parentPath: '/system', title: '角色管理', type: 1, sort: 1 },
    ]
    const roleWithHidden = [
      ...roleWithoutHidden,
      {
        path: '/system/assignAuth',
        parentPath: '/system/sysRole',
        title: '菜单授权',
        type: 1,
        hidden: true,
        sort: 2,
      },
    ]

    expect(
      resolveAuthGuard({ path: '/system/assignAuth', hasToken: true, menus: roleWithHidden }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({ path: '/system/assignAuth', hasToken: true, menus: roleWithoutHidden }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
  })

  it('checks 业务 pages against the same page-grant projection (#278)', () => {
    const attendancePage = [
      { path: '/business', title: '业务', type: 0, sort: 3 },
      {
        path: '/business/attendance',
        parentPath: '/business',
        title: '考勤管理',
        type: 0,
        sort: 1,
      },
      {
        path: '/business/attendance/group',
        parentPath: '/business/attendance',
        title: '考勤组与班次',
        type: 1,
        sort: 1,
      },
    ]

    expect(
      resolveAuthGuard({
        path: '/business/attendance/group',
        hasToken: true,
        menus: attendancePage,
      }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({
        path: '/business/attendance/record',
        hasToken: true,
        menus: attendancePage,
      }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
    expect(
      resolveAuthGuard({ path: '/business/attendance/group', hasToken: true, menus: [] }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
  })

  it('checks the monitor online page against the same grant projection (#239)', () => {
    const onlinePage = [
      { path: '/monitor', title: '系统监控', type: 0, sort: 4 },
      { path: '/monitor/online', parentPath: '/monitor', title: '在线用户', type: 1, sort: 1 },
    ]

    expect(
      resolveAuthGuard({ path: '/monitor/online', hasToken: true, menus: onlinePage }),
    ).toEqual({ action: 'allow' })
    expect(resolveAuthGuard({ path: '/monitor/online', hasToken: true, menus: [] })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('checks the monitor server and data pages against the same grant projection (#240)', () => {
    const monitorPages = [
      { path: '/monitor', title: '系统监控', type: 0, sort: 4 },
      { path: '/monitor/server', parentPath: '/monitor', title: '服务监控', type: 1, sort: 2 },
      { path: '/monitor/data', parentPath: '/monitor', title: '数据监控', type: 1, sort: 3 },
    ]

    expect(
      resolveAuthGuard({ path: '/monitor/server', hasToken: true, menus: monitorPages }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({ path: '/monitor/data', hasToken: true, menus: monitorPages }),
    ).toEqual({ action: 'allow' })
    expect(resolveAuthGuard({ path: '/monitor/server', hasToken: true, menus: [] })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
    expect(resolveAuthGuard({ path: '/monitor/data', hasToken: true, menus: [] })).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('redirects an undeclared backoffice path that menus cannot cover', () => {
    expect(
      resolveAuthGuard({ path: '/system/not-a-page', hasToken: true, menus: USER_PAGE }),
    ).toEqual({
      action: 'redirect',
      to: PATHS.WORKBENCH,
    })
  })

  it('keeps built-in 办事 routes allowed without any menus entry', () => {
    expect(resolveAuthGuard({ path: ROUTES.PENDING, hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
    expect(resolveAuthGuard({ path: '/work/pending/9/task-1', hasToken: true })).toEqual({
      action: 'allow',
    })
  })

  it('keeps the built-in workbench and notice pages allowed without menus', () => {
    expect(resolveAuthGuard({ path: '/workbench', hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
    expect(resolveAuthGuard({ path: '/notice', hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
    expect(resolveAuthGuard({ path: '/notice/7', hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
  })

  it('checks case-variant backoffice paths against the same grants', () => {
    expect(
      resolveAuthGuard({
        path: '/SYSTEM/SYSUSER',
        hasToken: true,
        menus: USER_PAGE,
      }),
    ).toEqual({ action: 'allow' })
    expect(
      resolveAuthGuard({
        path: '/SYSTEM/SYSUSER',
        hasToken: true,
        menus: [],
      }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
    expect(
      resolveAuthGuard({
        path: '/System/ProcessMgr/Process/123',
        hasToken: true,
        menus: USER_PAGE,
      }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
    expect(
      resolveAuthGuard({
        path: '/System/ProcessMgr/Process/123',
        hasToken: true,
        menus: PROCESS_INSTANCE_PAGE,
      }),
    ).toEqual({ action: 'allow' })
  })

  it('checks case-variant business paths against the same grants', () => {
    const attendancePage = [
      { path: '/business', title: '业务', type: 0, sort: 3 },
      {
        path: '/business/attendance/group',
        parentPath: '/business/attendance',
        title: '考勤组与班次',
        type: 1,
        sort: 1,
      },
    ]

    expect(
      resolveAuthGuard({
        path: '/Business/Attendance/Record',
        hasToken: true,
        menus: attendancePage,
      }),
    ).toEqual({ action: 'redirect', to: PATHS.WORKBENCH })
    expect(
      resolveAuthGuard({
        path: '/Business/Attendance/Group',
        hasToken: true,
        menus: attendancePage,
      }),
    ).toEqual({ action: 'allow' })
  })

  it('keeps 办事 case variants allowed without menus', () => {
    expect(resolveAuthGuard({ path: '/WORK/PENDING', hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
    expect(resolveAuthGuard({ path: '/Work/Pending/9', hasToken: true, menus: [] })).toEqual({
      action: 'allow',
    })
  })
})

function createTestRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: ROUTES.LOGIN, component: { render: () => null } },
      { path: ROUTES.PENDING, component: { render: () => null } },
      { path: PATHS.WORKBENCH, component: { render: () => null } },
      { path: '/system/sysUser', component: { render: () => null } },
    ],
  })
}

function setupAppNavigation(credentials, menus = []) {
  const router = createTestRouter()
  const pinia = createPinia()
  useUserStore(pinia).menus = menus
  setupNavigation(router, pinia, {
    credentials: () => credentials,
    recognize: async () => {},
  })
  return router
}

describe('导航集成', () => {
  it('lets an authenticated user reach a granted 配置 address', async () => {
    const router = setupAppNavigation({ token: 'token' }, USER_PAGE)

    await router.push('/system/sysUser')

    expect(router.currentRoute.value.path).toBe('/system/sysUser')
    expect(document.title).toBe('灵枢办公')
  })

  it('falls back to 工作台 when an authenticated user opens an ungranted 配置 address', async () => {
    const router = setupAppNavigation({ token: 'token' })

    await router.push('/system/sysUser')

    expect(router.currentRoute.value.path).toBe(PATHS.WORKBENCH)
  })

  it('sends an unauthenticated user to login with the return path', async () => {
    const router = setupAppNavigation({ token: '' })

    await router.push('/system/sysUser')

    expect(router.currentRoute.value.path).toBe(ROUTES.LOGIN)
    expect(router.currentRoute.value.query.redirect).toBe('/system/sysUser')
  })

  it('does not bypass grants with a case-variant 配置 address', async () => {
    const router = setupAppNavigation({ token: 'token' })

    await router.push('/SYSTEM/SYSUSER')

    expect(router.currentRoute.value.path).toBe(PATHS.WORKBENCH)
  })
})
