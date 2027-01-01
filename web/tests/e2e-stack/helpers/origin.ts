/**
 * e2e-stack 被测来源（DEMO_ORIGIN）：默认指向本地 Compose 演示栈，去掉尾部斜杠。
 * 真栈套件统一从这里读取来源，不在 config/spec/helper 里重复解析环境变量。
 */
export function stackOrigin(): string {
  return (process.env.DEMO_ORIGIN || 'http://localhost:9530').replace(/\/$/, '')
}
