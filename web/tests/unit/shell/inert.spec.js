import { defineComponent, nextTick, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import { vInert } from '@/utils/inert'

const Host = defineComponent({
  setup() {
    const locked = ref(false)
    return { locked }
  },
  template: `
    <div>
      <div class="inert-region" v-inert="locked">
        <button class="inside" type="button">inside</button>
      </div>
      <button class="outside" type="button">outside</button>
    </div>
  `,
})

function mountHost(template = Host) {
  return mount(template, {
    attachTo: document.body,
    global: { directives: { inert: vInert } },
  })
}

describe('v-inert 兼容指令', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('sets inert, aria-hidden and pointer-events fallback and restores them when unlocked', async () => {
    const wrapper = mountHost()
    const region = wrapper.find('.inert-region')

    expect(region.attributes('inert')).toBeUndefined()
    expect(region.attributes('aria-hidden')).toBeUndefined()

    wrapper.vm.locked = true
    await nextTick()
    expect(region.attributes('inert')).toBeDefined()
    expect(region.attributes('aria-hidden')).toBe('true')
    expect(region.element.style.pointerEvents).toBe('none')

    wrapper.vm.locked = false
    await nextTick()
    expect(region.attributes('inert')).toBeUndefined()
    expect(region.attributes('aria-hidden')).toBeUndefined()
    expect(region.element.style.pointerEvents).toBe('')
  })

  it('redirects keyboard focus out of an inert region in browsers without native inert', async () => {
    const wrapper = mountHost()
    wrapper.vm.locked = true
    await nextTick()

    wrapper.find('.inside').element.focus()
    await nextTick()

    expect(wrapper.find('.inert-region').element.contains(document.activeElement)).toBe(false)
    expect(document.activeElement).toBe(wrapper.find('.outside').element)
  })

  it('restores an existing aria-hidden value on unlock', async () => {
    const WithAriaHidden = defineComponent({
      setup() {
        const locked = ref(true)
        return { locked }
      },
      template: `
        <div class="inert-region" aria-hidden="false" v-inert="locked">
          <button type="button">inside</button>
        </div>
      `,
    })
    const wrapper = mountHost(WithAriaHidden)
    const region = wrapper.find('.inert-region')

    expect(region.attributes('aria-hidden')).toBe('true')
    wrapper.vm.locked = false
    await nextTick()
    expect(region.attributes('aria-hidden')).toBe('false')
  })
})
