import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { dedupeToast, resetToastDedupeForTest } from './toast'

const { taro } = vi.hoisted(() => ({
  taro: { showToast: vi.fn() },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

afterEach(() => {
  taro.showToast.mockClear()
  vi.useRealTimers()
})

beforeEach(() => {
  resetToastDedupeForTest()
})

describe('dedupeToast（错误 toast 3s 去重）', () => {
  it('首次出现立即弹', () => {
    dedupeToast('网络异常，请稍后重试')
    expect(taro.showToast).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '网络异常，请稍后重试', icon: 'none', duration: 2000 })
  })

  it('3s 内相同文案只弹一次', () => {
    vi.useFakeTimers()
    dedupeToast('支付发起失败，请稍后重试')
    dedupeToast('支付发起失败，请稍后重试')
    vi.advanceTimersByTime(1500)
    dedupeToast('支付发起失败，请稍后重试')
    expect(taro.showToast).toHaveBeenCalledTimes(1)
  })

  it('窗口过后相同文案再次放行', () => {
    vi.useFakeTimers()
    dedupeToast('留言发表失败')
    vi.advanceTimersByTime(3001)
    dedupeToast('留言发表失败')
    expect(taro.showToast).toHaveBeenCalledTimes(2)
  })

  it('不同文案互不影响', () => {
    dedupeToast('留言发表失败')
    dedupeToast('收藏失败')
    expect(taro.showToast).toHaveBeenCalledTimes(2)
  })

  it('自定义 duration 透传', () => {
    dedupeToast('操作失败', 500)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '操作失败', icon: 'none', duration: 500 })
  })
})
