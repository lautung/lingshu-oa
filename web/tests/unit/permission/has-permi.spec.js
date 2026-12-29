import { defineComponent } from 'vue'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { hasPermission } from '@/permission'
import { mountOptions, setupSession } from '../support/harness'

const GuardedButton = defineComponent({
  props: { permission: { type: String, required: true } },
  template:
    '<div><button v-hasPermi="permission" class="guarded">删除</button><button>取消</button></div>',
})

function mountGuarded(permissions, permission = 'system:user:add') {
  const { pinia, user } = setupSession({ permissions })
  const wrapper = mount(GuardedButton, {
    props: { permission },
    global: mountOptions(pinia).global,
  })
  return { wrapper, user }
}

describe('v-hasPermi 指令', () => {
  it('removes the guarded DOM node when the permission is absent', () => {
    const { wrapper } = mountGuarded([])

    expect(wrapper.find('.guarded').exists()).toBe(false)
    expect(wrapper.findAll('button')).toHaveLength(1)
  })

  it('keeps the guarded DOM node when the permission is granted', () => {
    const { wrapper } = mountGuarded(['system:user:add'])

    expect(wrapper.find('.guarded').exists()).toBe(true)
    expect(wrapper.findAll('button')).toHaveLength(2)
  })

  it('removes the guarded DOM node when permissions are withdrawn on update', async () => {
    const { wrapper, user } = mountGuarded(['system:user:add'])
    expect(wrapper.find('.guarded').exists()).toBe(true)

    user.permissions = []
    wrapper.vm.$forceUpdate()
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.guarded').exists()).toBe(false)
  })

  it('restores the guarded DOM node in place when the permission is granted later', async () => {
    const { wrapper, user } = mountGuarded([])
    expect(wrapper.find('.guarded').exists()).toBe(false)

    user.permissions = ['system:user:add']
    wrapper.vm.$forceUpdate()
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.guarded').exists()).toBe(true)
    expect(wrapper.findAll('button').map((button) => button.text())).toEqual(['删除', '取消'])
  })

  it('can remove and restore the guarded node repeatedly', async () => {
    const { wrapper, user } = mountGuarded(['system:user:add'])

    for (const permissions of [[], ['system:user:add'], []]) {
      user.permissions = permissions
      wrapper.vm.$forceUpdate()
      await wrapper.vm.$nextTick()
      expect(wrapper.find('.guarded').exists()).toBe(permissions.length > 0)
    }
    expect(wrapper.findAll('button').map((button) => button.text())).toEqual(['取消'])
  })

  it('cleans up the placeholder when the host component unmounts while detached', async () => {
    const Host = defineComponent({
      components: { GuardedButton },
      props: { show: { type: Boolean, default: true } },
      template:
        '<div class="host"><GuardedButton v-if="show" permission="system:user:add" /></div>',
    })
    const { pinia } = setupSession({ permissions: [] })
    const wrapper = mount(Host, {
      props: { show: true },
      global: mountOptions(pinia).global,
    })
    expect(wrapper.find('.guarded').exists()).toBe(false)
    expect(wrapper.html()).toContain('v-hasPermi')

    await wrapper.setProps({ show: false })
    await wrapper.vm.$nextTick()

    expect(wrapper.html()).not.toContain('v-hasPermi')
  })
})

describe('hasPermission 脚本判定', () => {
  it('answers from the current user permissions', () => {
    const { user } = setupSession({ permissions: ['system:user:add'] })

    expect(hasPermission('system:user:add')).toBe(true)
    expect(hasPermission('system:user:delete')).toBe(false)

    user.permissions = []
    expect(hasPermission('system:user:add')).toBe(false)
  })

  it('treats an empty permission name as not granted', () => {
    setupSession({ permissions: ['system:user:add'] })

    expect(hasPermission('')).toBe(false)
  })
})
