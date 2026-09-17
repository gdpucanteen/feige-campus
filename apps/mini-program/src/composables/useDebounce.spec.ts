/**
 * useDebounce composable 单元测试
 * 覆盖防抖、节流、防抖 ref
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

// Mock onUnmounted 以在测试环境正常运行
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return {
    ...actual,
    onUnmounted: (_fn: () => void) => { /* no-op in test */ },
  }
})

import { useDebounce, useThrottle, useDebouncedRef } from './useDebounce'

describe('useDebounce', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('应在延迟后执行函数', () => {
    const fn = vi.fn()
    const { run } = useDebounce(fn, 300)
    run()
    expect(fn).not.toHaveBeenCalled()
    vi.advanceTimersByTime(300)
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('应只执行最后一次调用', () => {
    const fn = vi.fn()
    const { run } = useDebounce(fn, 300)
    run()
    run()
    run()
    vi.advanceTimersByTime(300)
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('cancel 应取消待执行的函数', () => {
    const fn = vi.fn()
    const { run, cancel } = useDebounce(fn, 300)
    run()
    cancel()
    vi.advanceTimersByTime(300)
    expect(fn).not.toHaveBeenCalled()
  })

  it('应传递参数给被防抖函数', () => {
    const fn = vi.fn()
    const { run } = useDebounce(fn, 100)
    run('arg1', 'arg2')
    vi.advanceTimersByTime(100)
    expect(fn).toHaveBeenCalledWith('arg1', 'arg2')
  })
})

describe('useThrottle', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('应立即执行第一次调用', () => {
    const fn = vi.fn()
    const { run } = useThrottle(fn, 200)
    run()
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('在间隔内不应重复执行', () => {
    const fn = vi.fn()
    const { run } = useThrottle(fn, 200)
    run()
    run()
    run()
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('间隔后应可再次执行', () => {
    const fn = vi.fn()
    const { run } = useThrottle(fn, 200)
    run()
    vi.advanceTimersByTime(200)
    run()
    expect(fn).toHaveBeenCalledTimes(2)
  })

  it('cancel 应清除定时器', () => {
    const fn = vi.fn()
    const { run, cancel } = useThrottle(fn, 200)
    run()
    // 第一次立即执行，但 trailing timer 应被取消
    cancel()
    vi.advanceTimersByTime(300)
    expect(fn).toHaveBeenCalledTimes(1)
  })
})

describe('useDebouncedRef', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('应在延迟后更新值', () => {
    const debouncedValue = useDebouncedRef('initial', 300)
    debouncedValue.watch('updated')
    expect(debouncedValue.value).toBe('initial')
    vi.advanceTimersByTime(300)
    expect(debouncedValue.value).toBe('updated')
  })

  it('应只保留最后一次值', () => {
    const debouncedValue = useDebouncedRef('initial', 300)
    debouncedValue.watch('first')
    debouncedValue.watch('second')
    vi.advanceTimersByTime(300)
    expect(debouncedValue.value).toBe('second')
  })
})
