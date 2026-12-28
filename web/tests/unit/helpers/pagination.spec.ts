import { describe, expect, it } from 'vitest'

import { isNextPageRequest, pagedRequestInfo } from '../../helpers/pagination'

describe('分页列表响应识别', () => {
  it('识别路径式分页（含查询筛选串）', () => {
    expect(
      pagedRequestInfo('http://localhost/dev-api/admin/system/sysOperLog/2/50?title=x'),
    ).toEqual({ kind: 'path', page: 2, size: 50 })
    expect(pagedRequestInfo('/admin/process/findPending/3/10')).toEqual({
      kind: 'path',
      page: 3,
      size: 10,
    })
  })

  it('识别查询串分页的多种参数命名', () => {
    expect(pagedRequestInfo('/admin/kb/spaces?page=2&size=10')).toEqual({
      kind: 'query',
      page: 2,
      size: 10,
    })
    expect(pagedRequestInfo('/admin/system/notices?current=3&pageSize=20')).toEqual({
      kind: 'query',
      page: 3,
      size: 20,
    })
    expect(pagedRequestInfo('/admin/system/sysUser?pageNum=4&limit=5')).toEqual({
      kind: 'query',
      page: 4,
      size: 5,
    })
    expect(pagedRequestInfo('/admin/system/sysUser?page=2')).toEqual({
      kind: 'query',
      page: 2,
      size: null,
    })
  })

  it('非分页请求返回 null', () => {
    expect(pagedRequestInfo('/admin/system/index/info')).toBeNull()
    expect(pagedRequestInfo('/admin/attachments/processes/1/2/download-url')).toBeNull()
    expect(pagedRequestInfo('/admin/kb/spaces?keyword=abc')).toBeNull()
    expect(pagedRequestInfo('/business/foo?page=2&size=10')).toBeNull()
    expect(pagedRequestInfo('not a url %%')).toBeNull()
  })

  it('下一页匹配排除旧页重放并接受查询串分页', () => {
    expect(isNextPageRequest('/admin/system/sysOperLog/2/50?title=x', 1)).toEqual({
      kind: 'path',
      page: 2,
      size: 50,
    })
    expect(isNextPageRequest('/admin/system/sysOperLog/1/50?title=x', 1)).toBeNull()
    expect(isNextPageRequest('/admin/system/notices?page=2&pageSize=20', 1)).toEqual({
      kind: 'query',
      page: 2,
      size: 20,
    })
    expect(isNextPageRequest('/admin/system/notices?page=1&pageSize=20', 1)).toBeNull()
  })
})
