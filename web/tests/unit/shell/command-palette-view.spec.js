import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

import CommandPalette from '@/shell/CommandPalette.vue'
import { useLockScreenStore } from '@/shell/lock-screen'
import { useShellStore } from '@/shell/shell-state'
import {
  elementStubs,
  fakeRecognition,
  installHttp,
  mountOptions,
  ok,
  setupSession,
} from '../support/harness'

function paletteRouter() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/workbench', component: { template: '<div />' }, meta: { title: '工作台' } },
      { path: '/work/pending', component: { template: '<div />' }, meta: { title: '待处理' } },
      { path: '/system/sysUser', component: { template: '<div />' }, meta: { title: '用户管理' } },
      { path: '/login', component: { template: '<div />' } },
    ],
  })
  router.push('/work/pending')
  return router
}

async function mountPalette(options = {}) {
  const router = options.router || paletteRouter()
  const session = setupSession({
    name: 'Alice',
    ...(options.recognition ? { recognition: options.recognition } : {}),
  })
  await router.isReady()
  const wrapper = mount(CommandPalette, {
    attachTo: document.body,
    global: {
      ...mountOptions(session.pinia, router).global,
      stubs: { ...elementStubs, teleport: true },
    },
  })
  return {
    wrapper,
    router,
    shell: useShellStore(session.pinia),
    lockScreen: useLockScreenStore(session.pinia),
  }
}

function pressCommandK() {
  const event = new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, cancelable: true })
  window.dispatchEvent(event)
  return event
}

describe('命令面板锁屏隔离', () => {
  beforeEach(() => {
    localStorage.clear()
    sessionStorage.clear()
  })

  afterEach(() => {
    document.querySelectorAll('.external-focus-probe').forEach((element) => element.remove())
  })

  it('ignores the shortcut, trigger and shell command while locked without stealing focus', async () => {
    const { wrapper, shell, lockScreen } = await mountPalette()
    lockScreen.lock()
    const external = document.createElement('input')
    external.className = 'external-focus-probe'
    document.body.appendChild(external)
    external.focus()

    const event = pressCommandK()
    await flushPromises()
    expect(event.defaultPrevented).toBe(false)
    expect(wrapper.find('.command-trigger').attributes('disabled')).toBeDefined()

    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(shell.commandOpen).toBe(false)

    shell.openCommand()
    await flushPromises()
    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(shell.commandOpen).toBe(false)
    expect(document.activeElement).toBe(external)
  })

  it('closes an open palette on lock and refuses pending item execution', async () => {
    const { wrapper, router, shell, lockScreen } = await mountPalette()
    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    expect(wrapper.find('.command-dialog').exists()).toBe(true)

    const navItem = wrapper.findAll('.command-item').find((item) => item.text().includes('工作台'))
    const themeItem = wrapper
      .findAll('.command-item')
      .find((item) => item.text().includes('切换亮/暗色'))
    expect(navItem).toBeDefined()
    expect(themeItem).toBeDefined()

    lockScreen.lock()
    const clicks = [navItem.trigger('click'), themeItem.trigger('click')]
    await Promise.all(clicks)
    await flushPromises()

    expect(router.currentRoute.value.path).toBe('/work/pending')
    expect(shell.theme).toBe('light')
    expect(document.documentElement.classList.contains('dark')).toBe(false)
    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(shell.commandOpen).toBe(false)
  })

  it('still opens, executes items and closes normally while unlocked', async () => {
    const { wrapper, router, shell } = await mountPalette()

    const event = pressCommandK()
    await flushPromises()
    expect(event.defaultPrevented).toBe(true)
    expect(wrapper.find('.command-dialog').exists()).toBe(true)
    expect(shell.commandOpen).toBe(true)
    expect(document.activeElement).toBe(wrapper.find('.command-input').element)

    await wrapper
      .findAll('.command-item')
      .find((item) => item.text().includes('工作台'))
      .trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/workbench')
    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(shell.commandOpen).toBe(false)

    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    await wrapper
      .findAll('.command-item')
      .find((item) => item.text().includes('切换亮/暗色'))
      .trigger('click')
    await flushPromises()
    expect(shell.theme).toBe('dark')

    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    expect(wrapper.find('.command-dialog').exists()).toBe(true)
    await wrapper.find('.command-input').trigger('keydown', { key: 'Escape' })
    await flushPromises()
    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(shell.commandOpen).toBe(false)
  })
})

describe('命令面板退出登录与焦点管理', () => {
  let http

  beforeEach(() => {
    localStorage.clear()
    sessionStorage.clear()
  })

  afterEach(() => {
    http?.restore()
    http = undefined
    document.querySelectorAll('.external-focus-probe').forEach((element) => element.remove())
  })

  it('exposes and runs a logout action that ends at the login page', async () => {
    const router = paletteRouter()
    const exit = vi.fn(() => {
      void router.push('/login')
    })
    const recognition = fakeRecognition({ exit })
    http = installHttp(() => ok(null))
    const { wrapper } = await mountPalette({ router, recognition })

    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    await wrapper.find('.command-input').setValue('退出')
    await flushPromises()
    const logoutItem = wrapper
      .findAll('.command-item')
      .find((item) => item.text().includes('退出登录'))
    expect(logoutItem).toBeDefined()

    await logoutItem.trigger('click')
    await flushPromises()

    expect(exit).toHaveBeenCalledTimes(1)
    expect(http.calls.some((call) => call.url.endsWith('/logout'))).toBe(true)
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('traps Tab focus inside the dialog', async () => {
    const { wrapper } = await mountPalette()
    await wrapper.find('.command-trigger').trigger('click')
    await flushPromises()
    const input = wrapper.find('.command-input')
    const items = wrapper.findAll('.command-item')
    const last = items[items.length - 1]

    last.element.focus()
    expect(document.activeElement).toBe(last.element)
    const forward = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    last.element.dispatchEvent(forward)
    expect(forward.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(input.element)

    input.element.focus()
    const backward = new KeyboardEvent('keydown', {
      key: 'Tab',
      shiftKey: true,
      bubbles: true,
      cancelable: true,
    })
    input.element.dispatchEvent(backward)
    expect(backward.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(last.element)
  })

  it('restores focus to the previously focused element when closing', async () => {
    const { wrapper } = await mountPalette()
    const external = document.createElement('button')
    external.type = 'button'
    external.className = 'external-focus-probe'
    document.body.appendChild(external)
    external.focus()
    expect(document.activeElement).toBe(external)

    const opened = pressCommandK()
    await flushPromises()
    expect(opened.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(wrapper.find('.command-input').element)

    await wrapper.find('.command-input').trigger('keydown', { key: 'Escape' })
    await flushPromises()

    expect(wrapper.find('.command-dialog').exists()).toBe(false)
    expect(document.activeElement).toBe(external)
  })
})
