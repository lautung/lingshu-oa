import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

import CommandPalette from '@/shell/CommandPalette.vue'
import { useLockScreenStore } from '@/shell/lock-screen'
import { useShellStore } from '@/shell/shell-state'
import { elementStubs, mountOptions, setupSession } from '../support/harness'

function paletteRouter() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/workbench', component: { template: '<div />' }, meta: { title: '工作台' } },
      { path: '/work/pending', component: { template: '<div />' }, meta: { title: '待处理' } },
      { path: '/system/sysUser', component: { template: '<div />' }, meta: { title: '用户管理' } },
    ],
  })
  router.push('/work/pending')
  return router
}

async function mountPalette() {
  const session = setupSession({ name: 'Alice' })
  const router = paletteRouter()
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
