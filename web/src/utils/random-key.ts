/**
 * 幂等/提交标识的密码学随机源（#521/#512）：
 * 优先 `crypto.randomUUID`；非安全上下文缺少时退到 `crypto.getRandomValues`；
 * 没有可用随机源时明确抛错，不用 `Math.random` 生成可能碰撞的去重键。
 *
 * 两种随机源统一带 `${prefix}-` 前缀并保证总长度不超过 64（与服务端幂等键列一致）。
 */
const MAX_KEY_LENGTH = 64

function prefixKey(prefix: string, body: string): string {
  const token = body.slice(0, MAX_KEY_LENGTH)
  if (!prefix) return token
  const room = MAX_KEY_LENGTH - token.length - 1
  if (room <= 0) return token
  return `${prefix.slice(0, room)}-${token}`
}

export function randomKey(prefix: string): string {
  const cryptoApi = globalThis.crypto as Crypto | undefined
  if (cryptoApi && typeof cryptoApi.randomUUID === 'function') {
    return prefixKey(prefix, cryptoApi.randomUUID())
  }
  if (cryptoApi && typeof cryptoApi.getRandomValues === 'function') {
    const bytes = cryptoApi.getRandomValues(new Uint8Array(16))
    const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
    return prefixKey(prefix, `${Date.now().toString(36)}-${hex}`)
  }
  throw new Error('当前环境缺少可用的随机源，无法生成幂等键')
}
