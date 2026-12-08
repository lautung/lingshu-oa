/**
 * 公告富文本图像水合器薄包装（真实实现在 `@/richtext/rich-images`）。
 */
export {
  NOTICE_IMAGE_PATH,
  createRichImageHydrator as createNoticeImageHydrator,
  parseRichImageId as noticeImageId,
} from '@/richtext/rich-images'
export type {
  RichImageHydrationOptions as NoticeImageHydrationOptions,
  RichImageHydrator as NoticeImageHydrator,
} from '@/richtext/rich-images'
