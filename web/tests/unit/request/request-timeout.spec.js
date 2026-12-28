import { afterEach, describe, expect, it } from 'vitest'

import { createRequestClient } from '@/request/request'
import { fakeRecognition, installHttp, ok } from '../support/harness'

describe('request multipart timeout scope', () => {
  let http

  afterEach(() => {
    http?.restore()
    http = undefined
  })

  it('does not apply the global 15s timeout to FormData uploads while JSON keeps it', async () => {
    http = installHttp(() => ok(null))
    const client = createRequestClient(fakeRecognition())

    const form = new FormData()
    form.append('file', new Blob(['x'], { type: 'image/png' }), 'a.png')
    await client({ method: 'post', url: '/admin/kb/images', data: form })
    await client({ method: 'get', url: '/admin/system/index/info' })

    expect(http.calls[0].timeout).toBe(0)
    expect(http.calls[1].timeout).toBe(15000)
  })
})
