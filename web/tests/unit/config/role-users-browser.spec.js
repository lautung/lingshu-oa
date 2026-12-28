import { afterEach, describe, expect, it } from 'vitest'

import { useRoleUsers } from '@/config/role-users-browser'
import { installHttp, ok, setupSession } from '../support/harness'

const handles = []

afterEach(() => {
  while (handles.length) handles.pop().restore()
  sessionStorage.clear()
})

describe('角色成员浏览器读取', () => {
  it('成员在分页上限内按页完整读取后进入就绪', async () => {
    const http = installHttp((config) => {
      if (config.params?.assigned === true) {
        return ok({
          records: [{ id: config.params.page, username: `user${config.params.page}` }],
          total: 2,
        })
      }
      return ok({ records: [], total: 0 })
    })
    handles.push(http)
    setupSession()

    const lease = useRoleUsers().open({ id: 7 })
    await lease.ready

    expect(http.calls.filter((call) => call.params?.assigned === true)).toHaveLength(2)
    expect(lease.view.value.phase).toBe('ready')
    expect(lease.view.value.members).toHaveLength(2)
    lease.dispose()
  })

  it('成员超过分页读取上限时显式失败并进入可见读取错误，不返回部分列表', async () => {
    const http = installHttp((config) => {
      if (config.params?.assigned === true) {
        return ok({
          records: [{ id: config.params.page, username: `user${config.params.page}` }],
          total: 100000,
        })
      }
      return ok({ records: [], total: 0 })
    })
    handles.push(http)
    setupSession()

    const module = useRoleUsers()
    const lease = module.open({ id: 7, roleName: '审批人' })
    await lease.ready

    expect(http.calls.filter((call) => call.params?.assigned === true)).toHaveLength(100)
    expect(lease.view.value.phase).toBe('read-error')
    expect(lease.view.value.error).toContain('超过分页读取上限')
    expect(lease.view.value.members).toEqual([])
    lease.dispose()
  })
})
