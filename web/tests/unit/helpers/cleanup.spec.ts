import { describe, expect, it } from 'vitest'

import { cleanupAll, runCleanup } from '../../helpers/cleanup'

describe('测试清理 helper', () => {
  it('按顺序执行全部步骤，单步失败不跳过后续清理', async () => {
    const ran: string[] = []
    const failures = await cleanupAll([
      { label: '步骤一', run: () => Promise.resolve(ran.push('one')) },
      {
        label: '步骤二',
        run: async () => {
          ran.push('two')
          throw new Error('boom')
        },
      },
      { label: '步骤三', run: () => Promise.resolve(ran.push('three')) },
    ])

    expect(ran).toEqual(['one', 'two', 'three'])
    expect(failures).toHaveLength(1)
    expect(failures[0].message).toContain('步骤二：boom')
  })

  it('测试成功时清理失败直接使测试失败', async () => {
    await expect(
      runCleanup(undefined, [
        {
          label: '删除临时资源',
          run: () => Promise.reject(new Error('service unavailable')),
        },
      ]),
    ).rejects.toThrow('删除临时资源：service unavailable')
  })

  it('测试已失败时保留原始错误因果并附带全部清理失败', async () => {
    const original = new Error('原始断言失败')
    const error = await runCleanup(original, [
      { label: '清理 A', run: () => Promise.reject(new Error('清理 A 失败')) },
      { label: '清理 B', run: () => Promise.reject(new Error('清理 B 失败')) },
    ]).catch((caught: unknown) => caught)

    expect(error).toBeInstanceOf(AggregateError)
    const aggregate = error as AggregateError
    expect(aggregate.cause).toBe(original)
    expect(aggregate.errors[0]).toBe(original)
    expect(aggregate.message).toContain('原始断言失败')
    expect(aggregate.message).toContain('清理 A：清理 A 失败')
    expect(aggregate.message).toContain('清理 B：清理 B 失败')
  })
})
