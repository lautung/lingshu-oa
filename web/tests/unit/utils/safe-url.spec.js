import { describe, expect, it } from 'vitest'

import {
  INVALID_DOWNLOAD_URL_MESSAGE,
  isSafeDownloadUrl,
  isSafeSameOriginUrl,
  isSafeUrl,
  openSafeDownloadUrl,
} from '@/utils/safe-url'

describe('safe url validator', () => {
  it('accepts same-origin paths and rejects external or unsafe schemes for avatars', () => {
    expect(isSafeSameOriginUrl('/admin/system/profile/avatar/2')).toBe(true)
    expect(isSafeSameOriginUrl(`${window.location.origin}/avatar/2`)).toBe(true)

    expect(isSafeSameOriginUrl('javascript:alert(1)')).toBe(false)
    expect(isSafeSameOriginUrl('data:text/html,<script>alert(1)</script>')).toBe(false)
    expect(isSafeSameOriginUrl('vbscript:msgbox(1)')).toBe(false)
    expect(isSafeSameOriginUrl('//evil.example/avatar.png')).toBe(false)
    expect(isSafeSameOriginUrl('https://evil.example/avatar.png')).toBe(false)
    expect(isSafeSameOriginUrl('')).toBe(false)
  })

  it('allows http/https presigned download links but blocks unsafe schemes and controls', () => {
    expect(isSafeDownloadUrl('http://localhost:9000/get')).toBe(true)
    expect(isSafeDownloadUrl('https://objects.example/a.pdf?X-Amz-Signature=1')).toBe(true)
    expect(isSafeDownloadUrl('/admin/attachments/1')).toBe(true)

    expect(isSafeDownloadUrl('javascript:alert(1)')).toBe(false)
    expect(isSafeDownloadUrl('data:text/plain,hello')).toBe(false)
    expect(isSafeDownloadUrl('blob:https://evil.example/1')).toBe(false)
    expect(isSafeDownloadUrl('//evil.example/download')).toBe(false)
    expect(isSafeDownloadUrl('java\nscript:alert(1)')).toBe(false)
    expect(isSafeDownloadUrl('   ')).toBe(false)
  })

  it('keeps avatars same-origin while allowing cross-origin presigned download links', () => {
    const presigned = 'https://minio.example:9000/bucket/a.pdf?X-Amz-Signature=1'

    expect(isSafeDownloadUrl(presigned)).toBe(true)
    expect(isSafeSameOriginUrl(presigned)).toBe(false)
  })

  it('exposes a shared prompt copy for unsafe downloads', () => {
    expect(isSafeUrl('/ok')).toBe(true)
    expect(INVALID_DOWNLOAD_URL_MESSAGE).toBe('下载地址无效')
  })

  it('opens only validated download URLs and prompts on unsafe ones', () => {
    const opened = []
    const invalid = []

    expect(
      openSafeDownloadUrl(
        'https://objects.example/a',
        (url) => opened.push(url),
        () => invalid.push('x'),
      ),
    ).toBe(true)
    expect(
      openSafeDownloadUrl(
        'javascript:alert(1)',
        (url) => opened.push(url),
        () => invalid.push('x'),
      ),
    ).toBe(false)
    expect(
      openSafeDownloadUrl(
        undefined,
        (url) => opened.push(url),
        () => invalid.push('x'),
      ),
    ).toBe(false)

    expect(opened).toEqual(['https://objects.example/a'])
    expect(invalid).toHaveLength(1)
  })
})
