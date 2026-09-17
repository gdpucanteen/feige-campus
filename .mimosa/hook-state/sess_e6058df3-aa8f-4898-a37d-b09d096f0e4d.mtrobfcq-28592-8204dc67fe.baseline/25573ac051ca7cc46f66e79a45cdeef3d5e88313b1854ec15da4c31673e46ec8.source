/**
 * useDebounce / useThrottle / useDebouncedRef 补充测试（fake timers 真实行为）
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { useDebounce, useThrottle, useDebouncedRef } from './useDebounce'

describe('useDebounce 补充', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('防抖只执行最后一次并透传参数', () => {
    const fn = vi.fn()
    const { run } = useDebounce(fn, 300)
    run(1)
    run(2)
    run(3)
    expect(fn).not.toHaveBeenCalled()
    vi.advanceTimersByTime(300)
    expect(fn).toHaveBeenCalledTimes(1)
    expect(fn).toHaveBeenCalledWith(3)
  })

  it('cancel 清除定时器', () => {
    const fn = vi.fn()
    const { run, cancel } = useDebounce(fn, 300)
    run(1)
    cancel()
    vi.advanceTimersByTime(300)
    expect(fn).not.toHaveBeenCalled()
  })

  it('节流：间隔内只执行一次，尾部补执行', () => {
    const fn = vi.fn()
    const { run } = useThrottle(fn, 200)
    run(1)
    expect(fn).toHaveBeenCalledTimes(1)
    run(2)
    run(3)
    expect(fn).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(200)
    expect(fn).toHaveBeenCalledTimes(2)
    // 尾部队列以设置定时器时的参数执行（实际源码行为）
    expect(fn).toHaveBeenLastCalledWith(2)
  })

  it('useDebouncedRef 延迟更新值', () => {
    const dref = useDebouncedRef('a', 300)
    dref.watch('b')
    expect(dref.value).toBe('a')
    vi.advanceTimersByTime(300)
    expect(dref.value).toBe('b')
  })
})
