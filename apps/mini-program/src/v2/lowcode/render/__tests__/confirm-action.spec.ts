import { describe, expect, it, vi } from 'vitest'
import { confirmAction } from '../confirm-action'

describe('confirmAction（按钮二次确认）', () => {
  it('未填确认文案：不弹窗，直接放行', async () => {
    const platform = { showModal: vi.fn() }
    await expect(confirmAction(platform, '请确认操作', undefined)).resolves.toBe(true)
    expect(platform.showModal).not.toHaveBeenCalled()
  })

  it('确认文案有值时把标题/文案交给平台，确认后放行', async () => {
    const platform = { showModal: vi.fn().mockResolvedValue(true) }
    await expect(confirmAction(platform, '请确认操作', '确定删除吗？')).resolves.toBe(true)
    expect(platform.showModal).toHaveBeenCalledWith('请确认操作', '确定删除吗？')
  })

  it('用户取消 → 不执行；弹窗异常也按未确认处理（fail-closed）', async () => {
    const cancel = { showModal: vi.fn().mockResolvedValue(false) }
    await expect(confirmAction(cancel, '请确认操作', '确定删除吗？')).resolves.toBe(false)

    const broken = { showModal: vi.fn().mockRejectedValue(new Error('modal failed')) }
    await expect(confirmAction(broken, '请确认操作', '确定删除吗？')).resolves.toBe(false)
  })
})
