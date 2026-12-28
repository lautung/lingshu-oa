import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

import AppShell from '@/shell/AppShell.vue'
import AppSidebar from '@/shell/AppSidebar.vue'
import AppTopBar from '@/shell/AppTopBar.vue'
import AppRail from '@/shell/AppRail.vue'
import { useLockScreenStore } from '@/shell/lock-screen'
import { useShellStore } from '@/shell/shell-state'
import NoticeBell from '@/shell/NoticeBell.vue'
import {
  elementStubs,
  fakeRecognition,
  installHttp,
  mountOptions,
  ok,
  setupSession,
} from '../support/harness'

const SYSTEM_MENUS = [
  { path: '/system', title: '系统管理', type: 0, sort: 1 },
  { path: '/system/sysUser', parentPath: '/system', title: '用户管理', type: 1, sort: 1 },
  { path: '/system/log', parentPath: '/system', title: '日志管理', type: 0, sort: 2 },
  { path: '/system/log/operLog', parentPath: '/system/log', title: '操作日志', type: 1, sort: 1 },
]

const MONITOR_MENUS = [
  { path: '/monitor', title: '系统监控', type: 0, sort: 4 },
  { path: '/monitor/online', parentPath: '/monitor', title: '在线用户', type: 1, sort: 1 },
]

const page = (name) => ({ template: `<div class="page-${name}">${name}</div>` })

function shellRouter(initial = '/work/pending') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/workbench', component: page('workbench'), meta: { title: '工作台' } },
      {
        path: '/work/pending',
        component: page('pending'),
        meta: { title: '待处理', menuGroup: 'work' },
      },
      {
        path: '/work/pending/:id/:taskId',
        component: page('detail'),
        meta: { title: '审批详情', menuGroup: 'work' },
      },
      {
        path: '/work/processed',
        component: page('processed'),
        meta: { title: '已处理', menuGroup: 'work' },
      },
      {
        path: '/work/start',
        component: page('start'),
        meta: { title: '发起审批', menuGroup: 'work' },
      },
      { path: '/notice', component: page('notice'), meta: { title: '全部公告' } },
      {
        path: '/system/sysUser',
        component: page('sysUser'),
        meta: { title: '用户管理', menuGroup: 'config' },
      },
      {
        path: '/system/log/operLog',
        component: page('operLog'),
        meta: { title: '操作日志', menuGroup: 'config' },
      },
      {
        path: '/monitor',
        component: page('monitor'),
        meta: { title: '系统监控', menuGroup: 'config' },
      },
      {
        path: '/monitor/online',
        component: page('online'),
        meta: { title: '在线用户', menuGroup: 'config' },
      },
      { path: '/tool', component: page('tool'), meta: { title: '系统工具', menuGroup: 'config' } },
    ],
  })
  router.push(initial)
  return router
}

function shellOptions(pinia, router) {
  const options = mountOptions(pinia, router)
  return {
    global: {
      ...options.global,
      stubs: { ...elementStubs, NoticeBell: true },
    },
  }
}

function setViewport(width) {
  Object.defineProperty(window, 'innerWidth', { value: width, writable: true, configurable: true })
}

const sidebarModule = {
  key: 'system',
  title: '系统管理',
  icon: 'Setting',
  items: [{ path: '/system/sysUser', title: '用户管理', icon: 'Document' }],
  groups: [
    {
      title: '日志管理',
      icon: 'Folder',
      items: [{ path: '/system/log/operLog', title: '操作日志', icon: 'Document' }],
    },
  ],
  firstPath: '/system/sysUser',
  emptyHint: '',
}

describe('AppShell', () => {
  beforeEach(() => {
    localStorage.clear()
    document.documentElement.classList.remove('dark')
    setViewport(1280)
  })

  it('renders one shell with the app rail, sidebar and breadcrumb', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    expect(wrapper.findAll('.rail-nav-item').map((item) => item.text())).toEqual([
      '工作台',
      '办事',
      '业务',
      '系统管理',
      '系统监控',
      '系统工具',
    ])
    expect(wrapper.find('.app-sidebar').text()).toContain('待处理')
    // ADR 0078：不再有固定多标签条。
    expect(wrapper.find('.shell-tabs').exists()).toBe(false)
    expect(wrapper.findAll('.el-breadcrumb-item-stub').map((item) => item.text())).toEqual([
      '首页',
      '办事',
      '待处理',
    ])
  })

  it('keeps a recent-view stack and returns to the module last visited page', async () => {
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    await router.push('/system/sysUser')
    await flushPromises()
    expect(wrapper.findAll('.rail-nav-item').map((item) => item.text())).toEqual([
      '工作台',
      '办事',
      '业务',
      '系统管理',
      '系统监控',
      '系统工具',
    ])

    const work = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '办事')
    await work.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/work/pending')

    const system = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '系统管理')
    await system.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/system/sysUser')
  })

  it('renders the breadcrumb from the menu chain and falls details back to their list', async () => {
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter('/system/log/operLog')
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    expect(wrapper.findAll('.el-breadcrumb-item-stub').map((item) => item.text())).toEqual([
      '首页',
      '系统管理',
      '日志管理',
      '操作日志',
    ])

    await router.push('/work/pending/9/task-1')
    await flushPromises()
    expect(wrapper.findAll('.el-breadcrumb-item-stub').map((item) => item.text())).toEqual([
      '首页',
      '办事',
      '待处理',
    ])
  })

  it('links breadcrumb ancestors to their list pages and leaves directories unlinked', async () => {
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter('/work/pending/9/task-1')
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    const links = wrapper.findAll('.shell-breadcrumb-link')
    expect(links.map((link) => link.text())).toEqual(['首页', '待处理'])

    await links[1].trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/work/pending')

    await router.push('/system/log/operLog')
    await flushPromises()
    expect(wrapper.findAll('.shell-breadcrumb-link').map((link) => link.text())).toEqual(['首页'])
    expect(wrapper.find('.shell-breadcrumb').text()).toContain('日志管理')
  })

  it('applies stored theme and density through the config provider', async () => {
    localStorage.setItem('lingshu_oa_shell_theme', 'dark')
    localStorage.setItem('lingshu_oa_shell_density', 'large')
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    expect(document.documentElement.classList.contains('dark')).toBe(true)
    expect(wrapper.find('.el-config-provider-stub').attributes('data-size')).toBe('large')
  })

  it('keeps 系统监控 disabled and on the current page without monitor grants', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    const monitor = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '系统监控')
    await monitor.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/work/pending')
    expect(monitor.attributes('disabled')).toBeDefined()
  })

  it('switches to 在线用户 when monitor pages are granted', async () => {
    const { pinia } = setupSession({ name: 'Alice', menus: MONITOR_MENUS })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    const monitor = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '系统监控')
    await monitor.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/monitor/online')
    // 隐身只针对工作台（ADR 0078 的单页模块）。系统监控虽然当前只授一页，
    // 侧栏仍要显示——否则用户看不出这个模块还有别的页。
    expect(wrapper.find('.app-sidebar').text()).toContain('在线用户')
    expect(useShellStore().recentViews[0]).toEqual({
      path: '/monitor/online',
      title: '在线用户',
    })
  })

  it('turns the sidebar into a drawer under 900px and shows the desktop hint on config pages', async () => {
    setViewport(390)
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter('/system/sysUser')
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    expect(wrapper.find('.shell-tabs').exists()).toBe(false)
    expect(wrapper.find('.desktop-hint').text()).toBe('建议桌面')
    expect(wrapper.find('.app-sidebar').classes()).not.toContain('open')

    await wrapper.find('.menu-toggle').trigger('click')
    expect(wrapper.find('.app-sidebar').classes()).toContain('open')
    expect(wrapper.find('.shell-backdrop').exists()).toBe(true)

    await wrapper.find('.shell-backdrop').trigger('click')
    expect(wrapper.find('.app-sidebar').classes()).not.toContain('open')
  })

  it('exposes the narrow drawer as a dialog, closes it on Escape and restores focus', async () => {
    setViewport(390)
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter('/system/sysUser')
    await router.isReady()
    const wrapper = mount(AppShell, {
      ...shellOptions(pinia, router),
      attachTo: document.body,
    })
    const toggle = wrapper.find('.menu-toggle')
    const sidebar = () => wrapper.find('.app-sidebar')

    expect(sidebar().attributes('role')).toBeUndefined()
    expect(sidebar().attributes('inert')).toBeDefined()
    expect(sidebar().attributes('aria-hidden')).toBe('true')

    toggle.element.focus()
    await toggle.trigger('click')
    await flushPromises()

    expect(sidebar().attributes('role')).toBe('dialog')
    expect(sidebar().attributes('aria-modal')).toBe('true')
    expect(sidebar().attributes('inert')).toBeUndefined()
    expect(sidebar().attributes('aria-hidden')).toBeUndefined()
    expect(sidebar().element.contains(document.activeElement)).toBe(true)

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await flushPromises()

    expect(sidebar().classes()).not.toContain('open')
    expect(sidebar().attributes('role')).toBeUndefined()
    expect(sidebar().attributes('aria-modal')).toBeUndefined()
    expect(sidebar().attributes('inert')).toBeDefined()
    expect(sidebar().attributes('aria-hidden')).toBe('true')
    expect(document.activeElement).toBe(toggle.element)
  })

  it('opens the command palette from the narrow top bar search button', async () => {
    setViewport(390)
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter('/work/pending')
    await router.isReady()
    const options = shellOptions(pinia, router)
    options.global.stubs = { ...options.global.stubs, teleport: true }
    const wrapper = mount(AppShell, options)

    await wrapper.find('.narrow-search').trigger('click')
    await flushPromises()

    expect(wrapper.find('.command-dialog').exists()).toBe(true)
  })

  it('shows the desktop hint on narrow config-group pages only', async () => {
    setViewport(390)
    const { pinia } = setupSession({ name: 'Alice', menus: [...SYSTEM_MENUS, ...MONITOR_MENUS] })
    const router = shellRouter('/monitor/online')
    await router.isReady()
    const wrapper = mount(AppShell, shellOptions(pinia, router))

    expect(wrapper.find('.desktop-hint').exists()).toBe(true)

    await router.push('/work/pending')
    await flushPromises()
    expect(wrapper.find('.desktop-hint').exists()).toBe(false)

    await router.push('/system/sysUser')
    await flushPromises()
    expect(wrapper.find('.desktop-hint').exists()).toBe(true)

    setViewport(1280)
    window.dispatchEvent(new Event('resize'))
    await flushPromises()
    expect(wrapper.find('.desktop-hint').exists()).toBe(false)
  })

  it('keeps config pages open when the viewport shrinks instead of redirecting', async () => {
    const { pinia } = setupSession({ name: 'Alice', menus: SYSTEM_MENUS })
    const router = shellRouter('/system/sysUser')
    await router.isReady()
    mount(AppShell, shellOptions(pinia, router))

    setViewport(390)
    window.dispatchEvent(new Event('resize'))
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/system/sysUser')
  })
})

describe('AppSidebar', () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/system/sysUser', component: { template: '<div />' } },
      { path: '/system/log/operLog', component: { template: '<div />' } },
      { path: '/system/assignAuth', component: { template: '<div />' } },
    ],
  })

  it('renders flat items and nested group headings with the active item marked', () => {
    const wrapper = mount(AppSidebar, {
      props: {
        module: sidebarModule,
        activePath: '/system/sysUser',
        collapsed: false,
        narrow: false,
        drawerOpen: false,
      },
      global: mountOptions(undefined, router).global,
    })

    expect(wrapper.find('.side-label').text()).toBe('系统管理')
    expect(wrapper.findAll('.side-item').map((item) => item.text())).toEqual([
      '用户管理',
      '操作日志',
    ])
    expect(wrapper.find('.side-item').classes()).toContain('active')
    expect(wrapper.find('.side-group-title').text()).toContain('日志管理')
  })

  it('emits collapse and navigate, and turns group headings into links when collapsed', async () => {
    const wrapper = mount(AppSidebar, {
      props: {
        module: sidebarModule,
        activePath: '/system/sysUser',
        collapsed: true,
        narrow: false,
        drawerOpen: false,
      },
      global: mountOptions(undefined, router).global,
    })

    expect(wrapper.find('.app-sidebar').classes()).toContain('collapsed')
    expect(wrapper.find('.side-group-title').attributes('href')).toBe('/system/log/operLog')

    await wrapper.find('.collapse-btn').trigger('click')
    expect(wrapper.emitted('toggle-collapse')).toHaveLength(1)

    await wrapper.findAll('.side-item')[0].trigger('click')
    expect(wrapper.emitted('navigate')).toHaveLength(1)
  })

  it('uses the drawer variant on narrow viewports', () => {
    const wrapper = mount(AppSidebar, {
      props: {
        module: sidebarModule,
        activePath: '/system/sysUser',
        collapsed: true,
        narrow: true,
        drawerOpen: true,
      },
      global: mountOptions(undefined, router).global,
    })

    expect(wrapper.find('.app-sidebar').classes()).toContain('open')
    expect(wrapper.find('.app-sidebar').classes()).not.toContain('collapsed')
    expect(wrapper.find('.collapse-btn').exists()).toBe(false)
    expect(wrapper.find('.app-sidebar').attributes('role')).toBe('dialog')
    expect(wrapper.find('.app-sidebar').attributes('aria-modal')).toBe('true')
  })

  it('focuses into the open drawer, emits close on Escape and restores focus on close', async () => {
    const outside = document.createElement('button')
    outside.className = 'outside-focus-probe'
    document.body.appendChild(outside)
    outside.focus()
    try {
      const wrapper = mount(AppSidebar, {
        props: {
          module: sidebarModule,
          activePath: '/system/sysUser',
          collapsed: false,
          narrow: true,
          drawerOpen: true,
        },
        attachTo: document.body,
        global: mountOptions(undefined, router).global,
      })
      await flushPromises()

      expect(wrapper.find('.app-sidebar').element.contains(document.activeElement)).toBe(true)

      await wrapper.find('.app-sidebar').trigger('keydown', { key: 'Escape' })
      expect(wrapper.emitted('close')).toHaveLength(1)
      window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      expect(wrapper.emitted('close')).toHaveLength(2)

      await wrapper.setProps({ drawerOpen: false })
      await flushPromises()
      expect(wrapper.find('.app-sidebar').attributes('inert')).toBeDefined()
      expect(wrapper.find('.app-sidebar').attributes('aria-hidden')).toBe('true')
      expect(document.activeElement).toBe(outside)
    } finally {
      outside.remove()
    }
  })

  it('shows the module empty hint when it has no pages', () => {
    const wrapper = mount(AppSidebar, {
      props: {
        module: {
          ...sidebarModule,
          items: [],
          groups: [],
          firstPath: '',
          emptyHint: '暂无可用页面',
        },
        activePath: '/system/sysUser',
        collapsed: false,
        narrow: false,
        drawerOpen: false,
      },
      global: mountOptions(undefined, router).global,
    })

    expect(wrapper.find('.side-empty').text()).toBe('暂无可用页面')
  })
})

describe('AppTopBar', () => {
  let http

  afterEach(() => {
    http?.restore()
    http = undefined
  })

  it('renders brand, command palette trigger, desktop hint and user name', async () => {
    http = installHttp(() => ok(null))
    const recognition = fakeRecognition({ exit: vi.fn() })
    const session = setupSession({ name: 'Alice', recognition })
    const router = shellRouter()
    const wrapper = mount(AppTopBar, {
      props: { narrow: false, desktopHint: true },
      global: {
        ...mountOptions(session.pinia, router).global,
        stubs: { ...elementStubs, NoticeBell: true },
      },
    })

    // ADR 0078：一级模块移到 AppRail，顶栏只留品牌 + ⌘K 检索 + 工具区。
    expect(wrapper.find('.top-nav').exists()).toBe(false)
    expect(wrapper.find('.brand-text').text()).toBe('灵枢办公')
    expect(wrapper.find('.command-trigger').exists()).toBe(true)
    expect(wrapper.find('.desktop-hint').text()).toBe('建议桌面')
    expect(wrapper.find('.username').text()).toBe('Alice')
    expect(wrapper.find('.user-trigger').exists()).toBe(true)
    expect(wrapper.find('.fullscreen-btn').exists()).toBe(false)
    expect(wrapper.find('.logout-btn').text()).toBe('退出登录')

    await wrapper.find('.logout-btn').trigger('click')
    await flushPromises()
    expect(recognition.exit).toHaveBeenCalled()
  })

  it('emits toggle-menu from the hamburger on narrow screens', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    const wrapper = mount(AppTopBar, {
      props: { narrow: true, desktopHint: false, currentTitle: '待处理' },
      global: {
        ...mountOptions(pinia, router).global,
        stubs: { ...elementStubs, NoticeBell: true },
      },
    })

    expect(wrapper.find('.narrow-title').text()).toBe('待处理')

    await wrapper.find('.menu-toggle').trigger('click')
    expect(wrapper.emitted('toggle-menu')).toHaveLength(1)
  })

  it('mounts the command palette on narrow screens and opens it from the search button', async () => {
    const session = setupSession({ name: 'Alice' })
    const router = shellRouter()
    await router.isReady()
    const wrapper = mount(AppTopBar, {
      props: { narrow: true, desktopHint: false, currentTitle: '待处理' },
      attachTo: document.body,
      global: {
        ...mountOptions(session.pinia, router).global,
        stubs: { ...elementStubs, NoticeBell: true, teleport: true },
      },
    })

    expect(wrapper.find('.command-trigger').exists()).toBe(false)
    await wrapper.find('.narrow-search').trigger('click')
    await flushPromises()

    expect(useShellStore().commandOpen).toBe(true)
    expect(wrapper.find('.command-dialog').exists()).toBe(true)
    expect(document.activeElement).toBe(wrapper.find('.command-input').element)
  })

  it('disables the narrow search entry and keeps the palette closed while locked', async () => {
    const session = setupSession({ name: 'Alice' })
    const router = shellRouter()
    await router.isReady()
    useLockScreenStore(session.pinia).lock()
    try {
      const wrapper = mount(AppTopBar, {
        props: { narrow: true, desktopHint: false },
        global: {
          ...mountOptions(session.pinia, router).global,
          stubs: { ...elementStubs, NoticeBell: true, teleport: true },
        },
      })

      expect(wrapper.find('.narrow-search').attributes('disabled')).toBeDefined()
      await wrapper.find('.narrow-search').trigger('click')
      await flushPromises()
      expect(useShellStore().commandOpen).toBe(false)
      expect(wrapper.find('.command-dialog').exists()).toBe(false)
    } finally {
      sessionStorage.clear()
    }
  })
})

describe('AppRail', () => {
  const modules = [
    {
      key: 'workbench',
      title: '工作台',
      icon: 'HomeFilled',
      items: [],
      groups: [],
      firstPath: '/workbench',
      emptyHint: '',
    },
    {
      key: 'work',
      title: '办事',
      icon: 'Tickets',
      items: [],
      groups: [],
      firstPath: '/work/start',
      emptyHint: '',
    },
    {
      key: 'system',
      title: '系统管理',
      icon: 'Setting',
      items: [],
      groups: [],
      firstPath: '',
      emptyHint: '暂无可用页面',
    },
  ]

  it('marks the active module and switches on click', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    const wrapper = mount(AppRail, {
      props: { modules, activeModule: 'work' },
      global: mountOptions(pinia, router).global,
    })

    const active = wrapper
      .findAll('.rail-nav-item')
      .find((item) => item.classes().includes('active'))
    expect(active.text()).toBe('办事')

    const workbench = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '工作台')
    await workbench.trigger('click')
    expect(wrapper.emitted('switch-module')[0]).toEqual(['workbench'])
  })

  it('disables a module without a landing page', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    const wrapper = mount(AppRail, {
      props: { modules, activeModule: 'work' },
      global: mountOptions(pinia, router).global,
    })

    const system = wrapper.findAll('.rail-nav-item').find((item) => item.text() === '系统管理')
    expect(system.attributes('disabled')).toBeDefined()
    expect(system.attributes('aria-disabled')).toBe('true')
    await system.trigger('click')
    const events = wrapper.emitted('switch-module') || []
    expect(events.flat()).not.toContain('system')
  })

  it('exposes theme toggle and lock entries in the footer', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = shellRouter()
    const wrapper = mount(AppRail, {
      props: { modules, activeModule: 'work' },
      global: mountOptions(pinia, router).global,
    })

    expect(wrapper.findAll('.rail-util-btn')).toHaveLength(2)
  })
})

describe('NoticeBell', () => {
  let http

  afterEach(() => {
    http?.restore()
    http = undefined
  })

  const unreadRow = (id) => ({
    id,
    title: `公告 ${id}`,
    type: 1,
    publisherName: '管理员',
    publishTime: '2026-11-03 10:00:00',
    read: false,
  })

  function noticeResponder(state) {
    return (config) => {
      if (config.url.endsWith('/admin/notices/unread-count')) return ok(state.count)
      if (config.url.endsWith('/admin/notices/unread')) return ok(state.rows)
      return ok(null)
    }
  }

  it('shows the unread badge and the latest five unread notices', async () => {
    http = installHttp(noticeResponder({ count: 3, rows: [1, 2, 3, 4, 5, 6].map(unreadRow) }))
    const { pinia } = setupSession({ name: 'Alice' })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div />' } },
        { path: '/notice', component: { template: '<div />' } },
        { path: '/notice/:id', component: { template: '<div />' } },
      ],
    })
    const wrapper = mount(NoticeBell, mountOptions(pinia, router))
    await flushPromises()

    const badge = wrapper.find('.el-badge-stub')
    expect(badge.attributes('data-value')).toBe('3')
    expect(badge.attributes('data-hidden')).toBe('false')
    expect(wrapper.findAll('.notice-item')).toHaveLength(5)

    await wrapper.findAll('.notice-item')[1].trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/notice/2')

    await wrapper.find('.notice-all').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/notice')
  })

  it('caps the badge at 99+ and hides it when nothing is unread', async () => {
    http = installHttp(noticeResponder({ count: 120, rows: [] }))
    const { pinia } = setupSession({ name: 'Alice' })
    const wrapper = mount(NoticeBell, mountOptions(pinia, shellRouter()))
    await flushPromises()
    expect(wrapper.find('.el-badge-stub').attributes('data-value')).toBe('99+')

    http.restore()
    http = installHttp(noticeResponder({ count: 0, rows: [] }))
    const secondSession = setupSession({ name: 'Alice' })
    const second = mount(NoticeBell, mountOptions(secondSession.pinia, shellRouter()))
    await flushPromises()
    expect(second.find('.el-badge-stub').attributes('data-hidden')).toBe('true')
    expect(second.find('.notice-empty').text()).toBe('暂无未读公告')
  })

  it('stops polling after logout and clears the badge', async () => {
    let countCalls = 0
    http = installHttp((config) => {
      if (config.url.endsWith('/admin/notices/unread-count')) {
        countCalls += 1
        return ok(2)
      }
      if (config.url.endsWith('/admin/notices/unread')) return ok([unreadRow(1)])
      return ok(null)
    })
    const recognition = fakeRecognition({
      exit: vi.fn(() => {
        session.user.token = ''
      }),
    })
    const session = setupSession({ name: 'Alice', recognition })
    const wrapper = mount(NoticeBell, mountOptions(session.pinia, shellRouter()))
    await flushPromises()
    expect(countCalls).toBe(1)

    await session.user.logout()
    await flushPromises()
    expect(wrapper.find('.el-badge-stub').attributes('data-hidden')).toBe('true')

    window.dispatchEvent(new Event('focus'))
    await flushPromises()
    expect(countCalls).toBe(1)
  })
})
