import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'

import { useApprovalStart } from '@/work/approval-start-browser'
import { createTestRouter, installHttp, mountOptions, ok, setupSession } from '../support/harness'

const Host = defineComponent({
  setup() {
    const start = useApprovalStart(() => 'tpl/1')
    return { start }
  },
  template: '<div />',
})

let http
afterEach(() => {
  http?.restore()
  http = undefined
})

describe('approval-start-browser 路径参数编码', () => {
  it('encodes the template id when reading the process template', async () => {
    http = installHttp((config) => {
      if (config.url.includes('/getProcessTemplate/')) return ok(null)
      return ok([])
    })
    const { pinia } = setupSession()
    const router = createTestRouter([{ path: '/', component: { template: '<div />' } }])
    await router.push('/')
    await router.isReady()

    const wrapper = mount(Host, mountOptions(pinia, router))
    await flushPromises()

    const url = http.calls
      .map((call) => call.url)
      .find((value) => value.includes('getProcessTemplate'))
    expect(url).toBe('/admin/process/getProcessTemplate/tpl%2F1')
    wrapper.unmount()
  })
})
