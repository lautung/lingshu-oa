import { beforeEach, describe, expect, it, vi } from 'vitest'

const { confirmMock } = vi.hoisted(() => ({ confirmMock: vi.fn() }))

vi.mock('element-plus', () => ({
  ElMessageBox: { confirm: confirmMock },
}))

import { confirmAction } from '@/utils/confirm'

beforeEach(() => {
  confirmMock.mockReset()
})

describe('confirmAction', () => {
  it('confirms with the shared warning dialog options and returns true on accept', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    await expect(confirmAction('确定撤销？', '撤销预约')).resolves.toBe(true)
    expect(confirmMock).toHaveBeenCalledWith('确定撤销？', '撤销预约', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      type: 'warning',
    })
  })

  it('returns false when the user cancels or closes the dialog', async () => {
    confirmMock.mockRejectedValueOnce(new Error('cancel'))

    await expect(confirmAction('确定撤销？', '撤销预约')).resolves.toBe(false)
  })
})
