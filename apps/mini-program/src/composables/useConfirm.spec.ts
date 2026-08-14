/**
 * useConfirm composable 单元测试
 * 覆盖确认弹窗、异步执行、confirming 状态
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock Taro
const mockShowModal = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    showModal: (...args: unknown[]) => mockShowModal(...args),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

// Mock vue-i18n
vi.mock('vue-i18n', () => ({
  useI18n: () => ({
    t: (key: string) => key, // 直接返回 key 作为翻译
  }),
}))

import { useConfirm } from './useConfirm'

describe('useConfirm', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockShowModal.mockImplementation((opts: { success: (res: { confirm: boolean }) => void }) => {
      opts.success({ confirm: true })
    })
  })

  it('confirm 应返回 Promise<boolean>', async () => {
    const { confirm } = useConfirm()
    const result = await confirm({ content: '确认操作？' })
    expect(result).toBe(true)
  })

  it('confirm 用户点取消时应返回 false', async () => {
    mockShowModal.mockImplementation((opts: { success: (res: { confirm: boolean }) => void }) => {
      opts.success({ confirm: false })
    })
    const { confirm } = useConfirm()
    const result = await confirm({ content: '确认？' })
    expect(result).toBe(false)
  })

  it('confirm 应调用 Taro.showModal 并传递参数', async () => {
    const { confirm } = useConfirm()
    await confirm({
      content: '确认删除？',
      title: '警告',
      confirmText: '删除',
      cancelText: '取消',
      confirmColor: '#ff0000',
    })

    expect(mockShowModal).toHaveBeenCalledWith(expect.objectContaining({
      content: '确认删除？',
      title: '警告',
      confirmText: '删除',
      cancelText: '取消',
      confirmColor: '#ff0000',
    }))
  })

  it('confirm 应使用默认标题和按钮文字', async () => {
    const { confirm } = useConfirm()
    await confirm({ content: '测试' })

    expect(mockShowModal).toHaveBeenCalledWith(expect.objectContaining({
      title: '提示',
      confirmText: '确定',
      cancelText: '取消',
    }))
  })

  it('confirm showCancel 默认为 true', async () => {
    const { confirm } = useConfirm()
    await confirm({ content: '测试' })
    expect(mockShowModal).toHaveBeenCalledWith(expect.objectContaining({
      showCancel: true,
    }))
  })

  it('confirm showCancel=false 时应隐藏取消按钮', async () => {
    const { confirm } = useConfirm()
    await confirm({ content: '测试', showCancel: false })
    expect(mockShowModal).toHaveBeenCalledWith(expect.objectContaining({
      showCancel: false,
    }))
  })

  it('confirm fail 时应返回 false', async () => {
    mockShowModal.mockImplementation((opts: { fail: () => void }) => {
      opts.fail()
    })
    const { confirm } = useConfirm()
    const result = await confirm({ content: '测试' })
    expect(result).toBe(false)
  })

  describe('confirmAndRun', () => {
    it('确认后应执行 onConfirm 并返回 true', async () => {
      const onConfirm = vi.fn().mockResolvedValue(undefined)
      const { confirmAndRun } = useConfirm()
      const result = await confirmAndRun({ content: '确认执行？' }, onConfirm)
      expect(result).toBe(true)
      expect(onConfirm).toHaveBeenCalled()
    })

    it('取消时不应执行 onConfirm 且返回 false', async () => {
      mockShowModal.mockImplementation((opts: { success: (res: { confirm: boolean }) => void }) => {
        opts.success({ confirm: false })
      })
      const onConfirm = vi.fn().mockResolvedValue(undefined)
      const { confirmAndRun } = useConfirm()
      const result = await confirmAndRun({ content: '确认？' }, onConfirm)
      expect(result).toBe(false)
      expect(onConfirm).not.toHaveBeenCalled()
    })

    it('confirming 在执行期间应为 true', async () => {
      let resolveFn: (() => void) | null = null
      const onConfirm = vi.fn().mockImplementation(() => new Promise<void>((resolve: () => void) => { resolveFn = resolve }))
      const { confirmAndRun, confirming } = useConfirm()

      const promise = confirmAndRun({ content: '确认？' }, onConfirm)
      // confirming 应为 true（onConfirm 正在执行）
      await vi.waitFor(() => {
        expect(confirming.value).toBe(true)
      })

      ;(resolveFn as (() => void) | null)?.()
      await promise
      expect(confirming.value).toBe(false)
    })

    it('onConfirm 抛出错误时应返回 false', async () => {
      const onConfirm = vi.fn().mockRejectedValue(new Error('执行失败'))
      const { confirmAndRun, confirming } = useConfirm()
      const result = await confirmAndRun({ content: '确认？' }, onConfirm)
      expect(result).toBe(false)
      expect(confirming.value).toBe(false)
    })
  })

  it('初始 confirming 应为 false', () => {
    const { confirming } = useConfirm()
    expect(confirming.value).toBe(false)
  })
})
