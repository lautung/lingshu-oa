/** 流程画布视口与手机断点（#573）：缩放/平移/适应画布的纯计算，组件只做事件接线。 */
export const DESIGN_MOBILE_BREAKPOINT = 900
export const DESIGN_MIN_SCALE = 0.4
export const DESIGN_MAX_SCALE = 2
export const DESIGN_FIT_PADDING = 24

export interface DesignViewport {
  scale: number
  x: number
  y: number
}

export interface DesignFitInput {
  canvasWidth: number
  canvasHeight: number
  contentWidth: number
  contentHeight: number
  padding?: number
}

/** 900px 及以下视口属性面板改抽屉（与页面样式断点一致）。 */
export function isNarrowDesignViewport(width: number): boolean {
  return width <= DESIGN_MOBILE_BREAKPOINT
}

export function clampDesignScale(scale: number): number {
  if (!Number.isFinite(scale)) return scale === Number.POSITIVE_INFINITY ? DESIGN_MAX_SCALE : 1
  return Math.min(DESIGN_MAX_SCALE, Math.max(DESIGN_MIN_SCALE, scale))
}

/** 围绕锚点（画布内坐标）缩放；锚点下的内容位置保持不动。 */
export function zoomDesignViewport(
  view: DesignViewport,
  factor: number,
  anchor?: { x: number; y: number },
): DesignViewport {
  const scale = clampDesignScale(view.scale * factor)
  if (!anchor || scale === view.scale) return { ...view, scale }
  const ratio = scale / view.scale
  return {
    scale,
    x: anchor.x - (anchor.x - view.x) * ratio,
    y: anchor.y - (anchor.y - view.y) * ratio,
  }
}

export function panDesignViewport(view: DesignViewport, dx: number, dy: number): DesignViewport {
  return { ...view, x: view.x + dx, y: view.y + dy }
}

/** 适应画布：内容按比例缩到容器内（不放大超过 100%），水平垂直居中。 */
export function fitDesignViewport(input: DesignFitInput): DesignViewport {
  const padding = input.padding ?? DESIGN_FIT_PADDING
  const { canvasWidth, canvasHeight, contentWidth, contentHeight } = input
  if (!(canvasWidth > 0) || !(canvasHeight > 0) || !(contentWidth > 0) || !(contentHeight > 0)) {
    return { scale: 1, x: 0, y: 0 }
  }
  const availableWidth = Math.max(1, canvasWidth - padding * 2)
  const availableHeight = Math.max(1, canvasHeight - padding * 2)
  const widthRatio = contentWidth > canvasWidth ? availableWidth / contentWidth : 1
  const heightRatio = contentHeight > canvasHeight ? availableHeight / contentHeight : 1
  const scale = clampDesignScale(Math.min(1, widthRatio, heightRatio))
  return {
    scale,
    x: Math.max(padding, (canvasWidth - contentWidth * scale) / 2),
    y: Math.max(padding, (canvasHeight - contentHeight * scale) / 2),
  }
}
