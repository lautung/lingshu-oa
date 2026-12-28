/**
 * 测试清理/恢复的统一出口：失败必须可观测，且不在 finally 里用新异常掩盖测试体的原始错误。
 *
 * 约定：
 * - 调用方只把「已创建的资源」放进 steps（条件创建用展开控制），不要对未赋值的 id 发请求；
 * - 所有步骤都会尝试执行，单个失败不会跳过后续清理；
 * - 测试成功但清理失败：直接抛出清理错误（单步抛原错误，多步抛 AggregateError）；
 * - 测试已失败且清理也失败：抛 AggregateError，第一个元素与 cause 都是原始测试错误，
 *   消息里同时列出全部清理失败标签，避免 finally 覆盖原始失败。
 */
export interface CleanupStep {
  label: string
  run: () => Promise<unknown>
}

export function errorMessage(error: unknown): string {
  if (error instanceof Error) return error.message
  return String(error)
}

export async function cleanupAll(steps: CleanupStep[]): Promise<Error[]> {
  const failures: Error[] = []
  for (const step of steps) {
    try {
      await step.run()
    } catch (error) {
      failures.push(new Error(`${step.label}：${errorMessage(error)}`, { cause: error }))
    }
  }
  return failures
}

export async function runCleanup(originalError: unknown, steps: CleanupStep[]): Promise<void> {
  const failures = await cleanupAll(steps)
  if (failures.length === 0) return
  const details = failures.map((failure) => failure.message).join('；')
  if (originalError !== undefined) {
    throw new AggregateError(
      [originalError, ...failures],
      `清理失败（保留原始错误：${errorMessage(originalError)}）：${details}`,
      { cause: originalError },
    )
  }
  if (failures.length === 1) throw failures[0]
  throw new AggregateError(failures, `清理失败：${details}`)
}
