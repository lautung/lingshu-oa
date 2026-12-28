import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'

import UserMenu from '@/shell/UserMenu.vue'
import { LOCK_SCREEN_STORAGE_KEY, useLockScreenStore } from '@/shell/lock-screen'
import { useShellStore } from '@/shell/shell-state'
import { SHELL_DENSITY_KEY, SHELL_THEME_KEY } from '@/shell/shell-preferences'
import { fakeRecognition, installHttp, mountOptions, ok, setupSession } from '../support/harness'

function menuRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/profile', component: { template: '<div />' } },
    ],
  })
}

describe('UserMenu', () => {
  let http

  afterEach(() => {
    http?.restore()
    http = undefined
    localStorage.clear()
    sessionStorage.clear()
    document.documentElement.classList.remove('dark')
  })

  it('shows the user, opens 个人中心 and locks the screen from the menu', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const router = menuRouter()
    const wrapper = mount(UserMenu, mountOptions(pinia, router))

    expect(wrapper.find('.username').text()).toBe('Alice')

    await wrapper.find('.user-menu-profile').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/profile')

    await wrapper.find('.lock-btn').trigger('click')
    expect(useLockScreenStore(pinia).isLocked()).toBe(true)
    expect(sessionStorage.getItem(LOCK_SCREEN_STORAGE_KEY)).toBe('1')
  })

  it('writes theme and density to the shell store and localStorage', async () => {
    const { pinia } = setupSession({ name: 'Alice' })
    const shell = useShellStore(pinia)
    const wrapper = mount(UserMenu, mountOptions(pinia, menuRouter()))

    await wrapper.find('[data-theme="dark"]').trigger('click')
    expect(shell.theme).toBe('dark')
    expect(localStorage.getItem(SHELL_THEME_KEY)).toBe('dark')
    expect(document.documentElement.classList.contains('dark')).toBe(true)

    await wrapper.find('[data-density="large"]').trigger('click')
    expect(shell.density).toBe('large')
    expect(localStorage.getItem(SHELL_DENSITY_KEY)).toBe('large')
    expect(wrapper.find('[data-density="large"]').classes()).toContain('active')

    await wrapper.find('[data-theme="light"]').trigger('click')
    expect(shell.theme).toBe('light')
    expect(document.documentElement.classList.contains('dark')).toBe(false)
  })

  it('hydrates an uploaded avatar through the authenticated binary endpoint', async () => {
    const originalCreate = URL.createObjectURL
    const originalRevoke = URL.revokeObjectURL
    URL.createObjectURL = vi.fn(() => 'blob:avatar')
    URL.revokeObjectURL = vi.fn()
    http = installHttp(() => new Blob(['png'], { type: 'image/png' }))
    try {
      const { pinia } = setupSession({
        name: 'Alice',
        avatar: '/admin/system/profile/avatar/2',
      })
      const wrapper = mount(UserMenu, mountOptions(pinia, menuRouter()))
      await flushPromises()
      await flushPromises()

      expect(http.calls[0].url).toBe('/admin/system/profile/avatar/2')
      expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:avatar')

      wrapper.unmount()
      expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:avatar')
    } finally {
      URL.createObjectURL = originalCreate
      URL.revokeObjectURL = originalRevoke
    }
  })

  it('revokes the previous blob URL when the avatar changes or clears', async () => {
    const originalCreate = URL.createObjectURL
    const originalRevoke = URL.revokeObjectURL
    URL.createObjectURL = vi.fn((blob) => (blob.size === 1 ? 'blob:one' : 'blob:two'))
    URL.revokeObjectURL = vi.fn()
    http = installHttp((config) =>
      config.url.endsWith('/avatar/1')
        ? new Blob(['a'], { type: 'image/png' })
        : new Blob(['bb'], { type: 'image/png' }),
    )
    try {
      const { pinia, user } = setupSession({
        name: 'Alice',
        avatar: '/admin/system/profile/avatar/1',
      })
      const wrapper = mount(UserMenu, mountOptions(pinia, menuRouter()))
      await flushPromises()
      await flushPromises()
      expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:one')

      user.avatar = '/admin/system/profile/avatar/2'
      await flushPromises()
      await flushPromises()
      expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:two')
      expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:one')

      URL.revokeObjectURL.mockClear()
      user.avatar = ''
      await flushPromises()
      expect(wrapper.find('img.avatar').attributes('src')).toBe('/avatar.svg')
      expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:two')
    } finally {
      URL.createObjectURL = originalCreate
      URL.revokeObjectURL = originalRevoke
    }
  })

  it('ignores a late older avatar response and releases its stale blob URL', async () => {
    const originalCreate = URL.createObjectURL
    const originalRevoke = URL.revokeObjectURL
    const oldRequest = {}
    const newRequest = {}
    oldRequest.promise = new Promise((resolve) => {
      oldRequest.resolve = resolve
    })
    newRequest.promise = new Promise((resolve) => {
      newRequest.resolve = resolve
    })
    const oldBlob = new Blob(['old'], { type: 'image/png' })
    const newBlob = new Blob(['new'], { type: 'image/png' })
    URL.createObjectURL = vi.fn((blob) => (blob === newBlob ? 'blob:new' : 'blob:old'))
    URL.revokeObjectURL = vi.fn()
    http = installHttp((config) => {
      if (config.url.endsWith('/avatar/old')) return oldRequest.promise
      if (config.url.endsWith('/avatar/new')) return newRequest.promise
      throw new Error(`Unexpected request ${config.url}`)
    })
    try {
      const { pinia, user } = setupSession({
        name: 'Alice',
        avatar: '/admin/system/profile/avatar/old',
      })
      const wrapper = mount(UserMenu, mountOptions(pinia, menuRouter()))
      await flushPromises()
      user.avatar = '/admin/system/profile/avatar/new'
      await flushPromises()

      newRequest.resolve(newBlob)
      await flushPromises()
      await flushPromises()
      expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:new')

      oldRequest.resolve(oldBlob)
      await flushPromises()
      await flushPromises()

      expect(wrapper.find('img.avatar').attributes('src')).toBe('blob:new')
      expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:old')
    } finally {
      URL.createObjectURL = originalCreate
      URL.revokeObjectURL = originalRevoke
    }
  })

  it('logs out through the existing user store action', async () => {
    http = installHttp(() => ok(null))
    const recognition = fakeRecognition({ exit: vi.fn() })
    const { pinia } = setupSession({ name: 'Alice', recognition })
    const wrapper = mount(UserMenu, mountOptions(pinia, menuRouter()))

    await wrapper.find('.logout-btn').trigger('click')
    await flushPromises()

    expect(recognition.exit).toHaveBeenCalled()
    expect(http.calls.some((call) => call.url.includes('/logout'))).toBe(true)
  })
})
