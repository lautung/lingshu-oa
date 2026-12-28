/**
 * 载荷文本共享 helper（#512）：配置写请求统一去首尾空白，
 * 可选字段保持 undefined（避免把未传键变成空串），必填/可空字段归一为空串或去空白文本。
 */
export function trimmedText(value?: string): string | undefined {
  return typeof value === 'string' ? value.trim() : value
}

export function trimmedTextOrEmpty(value: string | null | undefined): string {
  return value == null ? '' : value.trim()
}
