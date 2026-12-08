import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

import SafeRichText from '@/richtext/SafeRichText.vue'
import { KB_IMAGE_PATH } from '@/richtext/rich-images'

describe('SafeRichText 公共富文本渲染面', () => {
  it('支持自定义同源图片正则（如知识库 /admin/kb/images/{id}）', async () => {
    const created = []
    const revoked = []
    const loadImage = vi.fn(async () => new Blob(['png'], { type: 'image/png' }))
    const wrapper = mount(SafeRichText, {
      props: {
        html: '<p><img src="/admin/kb/images/42"><img src="/admin/notices/images/7"></p>',
        imagePathPattern: KB_IMAGE_PATH,
        contentClass: 'kb-content',
        loadImage,
        createObjectUrl: () => {
          const url = `blob:kb-${created.length + 1}`
          created.push(url)
          return url
        },
        revokeObjectUrl: (url) => revoked.push(url),
      },
    })

    await vi.waitFor(() => {
      expect(wrapper.find('img[src="blob:kb-1"]').exists()).toBe(true)
    })

    expect(loadImage).toHaveBeenCalledTimes(1)
    expect(loadImage).toHaveBeenCalledWith(42)
    expect(wrapper.find('img[src="/admin/notices/images/7"]').exists()).toBe(true)

    wrapper.unmount()
    expect(revoked).toEqual(['blob:kb-1'])
  })
})
