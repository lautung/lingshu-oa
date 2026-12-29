import { describe, expect, it } from 'vitest'
import {
  DESIGN_MAX_SCALE,
  DESIGN_MIN_SCALE,
  clampDesignScale,
  fitDesignViewport,
  isNarrowDesignViewport,
  panDesignViewport,
  zoomDesignViewport,
} from '@/config/design-canvas'

describe('config/design-canvas', () => {
  it('把 900px 及以下视口判为手机，桌面视口使用右侧属性面板', () => {
    expect(isNarrowDesignViewport(390)).toBe(true)
    expect(isNarrowDesignViewport(900)).toBe(true)
    expect(isNarrowDesignViewport(901)).toBe(false)
    expect(isNarrowDesignViewport(1440)).toBe(false)
  })

  it('缩放比例夹在上下限之间，非有限值回退为 1', () => {
    expect(clampDesignScale(0.1)).toBe(DESIGN_MIN_SCALE)
    expect(clampDesignScale(5)).toBe(DESIGN_MAX_SCALE)
    expect(clampDesignScale(1.25)).toBe(1.25)
    expect(clampDesignScale(Number.NaN)).toBe(1)
    expect(clampDesignScale(Number.POSITIVE_INFINITY)).toBe(DESIGN_MAX_SCALE)
  })

  it('围绕锚点缩放时锚点下的世界坐标保持不动，无锚点只改比例', () => {
    const view = { scale: 1, x: 40, y: 20 }
    const anchor = { x: 140, y: 120 }
    const zoomed = zoomDesignViewport(view, 2, anchor)
    expect(zoomed.scale).toBe(2)
    expect((anchor.x - zoomed.x) / zoomed.scale).toBeCloseTo((anchor.x - view.x) / view.scale)
    expect((anchor.y - zoomed.y) / zoomed.scale).toBeCloseTo((anchor.y - view.y) / view.scale)
    expect(zoomDesignViewport(view, 1.5)).toEqual({ scale: 1.5, x: 40, y: 20 })
    // 到达上下限时不再平移。
    expect(zoomDesignViewport({ scale: 2, x: 10, y: 10 }, 2, anchor)).toEqual({
      scale: 2,
      x: 10,
      y: 10,
    })
  })

  it('平移只累加位移，不改缩放比例', () => {
    expect(panDesignViewport({ scale: 1.2, x: 10, y: 20 }, -30, 45)).toEqual({
      scale: 1.2,
      x: -20,
      y: 65,
    })
  })

  it('适应画布按内容尺寸缩放到容器内并居中，空尺寸回退原始视图', () => {
    const fitted = fitDesignViewport({
      canvasWidth: 800,
      canvasHeight: 600,
      contentWidth: 400,
      contentHeight: 200,
    })
    expect(fitted).toEqual({ scale: 1, x: 200, y: 200 })

    const shrunk = fitDesignViewport({
      canvasWidth: 400,
      canvasHeight: 300,
      contentWidth: 400,
      contentHeight: 500,
      padding: 20,
    })
    expect(shrunk.scale).toBeCloseTo(260 / 500)
    expect(shrunk.x).toBeGreaterThanOrEqual(20)
    expect(shrunk.y).toBe(20)
    expect(shrunk.x * 2 + 400 * shrunk.scale).toBeCloseTo(400)

    const clamped = fitDesignViewport({
      canvasWidth: 100,
      canvasHeight: 100,
      contentWidth: 10000,
      contentHeight: 10000,
    })
    expect(clamped.scale).toBe(DESIGN_MIN_SCALE)

    expect(
      fitDesignViewport({ canvasWidth: 0, canvasHeight: 0, contentWidth: 100, contentHeight: 100 }),
    ).toEqual({ scale: 1, x: 0, y: 0 })
  })
})
