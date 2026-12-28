import { beforeEach, describe, expect, it, vi } from 'vitest'

const { requestMock, binaryMock } = vi.hoisted(() => ({
  requestMock: vi.fn(),
  binaryMock: vi.fn(),
}))

vi.mock('@/request/request', () => ({ default: requestMock, requestBinary: binaryMock }))

import {
  changeSpaceStatus,
  fetchKbImageBlob,
  getDocAttachmentDownloadUrl,
  getDocDetail,
  listSpaceMembers,
  removeDocAttachment,
  removeSpaceMember,
} from '@/api/kb'

beforeEach(() => {
  requestMock.mockReset()
  binaryMock.mockReset()
  requestMock.mockResolvedValue({ data: { downloadUrl: 'https://objects.test/a' } })
  binaryMock.mockResolvedValue(new Blob())
})

describe('api/kb 路径参数编码', () => {
  it('encodes dynamic space, member, doc, image and attachment path params', async () => {
    await changeSpaceStatus('s/1', 'on')
    await listSpaceMembers('s 1')
    await removeSpaceMember('s/1', 'm?2')
    await getDocDetail('d/1')
    await fetchKbImageBlob('i/1')
    await getDocAttachmentDownloadUrl('d/1', 'a?2')
    await removeDocAttachment('d/1', 'a 2')

    expect(requestMock.mock.calls.map(([config]) => config.url)).toEqual([
      '/admin/kb/spaces/s%2F1/status/on',
      '/admin/kb/work/spaces/s%201/members',
      '/admin/kb/work/spaces/s%2F1/members/m%3F2',
      '/admin/kb/work/docs/d%2F1',
      '/admin/attachments/businesses/kb.doc/d%2F1/a%3F2/download-url',
      '/admin/attachments/businesses/kb.doc/d%2F1/a%202',
    ])
    expect(binaryMock.mock.calls[0][0].url).toBe('/admin/kb/images/i%2F1')
  })
})
