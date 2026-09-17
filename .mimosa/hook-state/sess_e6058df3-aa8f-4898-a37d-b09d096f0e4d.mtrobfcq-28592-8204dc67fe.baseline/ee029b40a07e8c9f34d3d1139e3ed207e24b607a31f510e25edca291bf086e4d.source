/**
 * useLoading composable 单元测试
 * 覆盖防闪烁 loading、最小显示时间、全局加载计数器
 * 注意：globalLoadingCount 是模块级共享状态，需在 beforeEach 中重置
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { useLoading, useGlobalLoading, globalLoading } from './useLoading'

describe('useLoading', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('初始状态 isLoading 应为 false', () => {
    const { isLoading } = useLoading()
    expect(isLoading.value).toBe(false)
  })

  it('start 应在延迟后设置 isLoading 为 true', () => {
    const { isLoading, start } = useLoading(200)
    start()
    expect(isLoading.value).toBe(false)
    vi.advanceTimersByTime(200)
    expect(isLoading.value).toBe(true)
  })

  it('stop 应设置 isLoading 为 false', () => {
    const { isLoading, start, stop } = useLoading(200)
    start()
    vi.advanceTimersByTime(200)
    expect(isLoading.value).toBe(true)
    stop()
    vi.advanceTimersByTime(50)
    expect(isLoading.value).toBe(false)
  })

  it('快速完成时不应显示 loading（防闪烁）', () => {
    const { isLoading, start, stop } = useLoading(200)
    start()
    stop()
    vi.advanceTimersByTime(200)
    expect(isLoading.value).toBe(false)
  })

  it('run 应执行异步函数并返回结果', async () => {
    const { run } = useLoading(0)
    const result = await run(async () => 42)
    expect(result).toBe(42)
  })

  it('run 中 fn 抛出错误时应传播异常', async () => {
    const { run } = useLoading(0)
    await expect(run(async () => { throw new Error('test error') })).rejects.toThrow('test error')
  })
})

describe('useGlobalLoading', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    // 重置模块级状态
    const { start: _start, stop } = useGlobalLoading()
    // 先确保计数器为 0
    while (globalLoading.value) {
      stop()
    }
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('多个 start 后 globalLoading 应为 true', () => {
    const { start } = useGlobalLoading()
    start()
    start()
    expect(globalLoading.value).toBe(true)
  })

  it('所有请求结束后 globalLoading 应为 false', () => {
    const { start, stop } = useGlobalLoading()
    start()
    start()
    stop()
    expect(globalLoading.value).toBe(true)
    stop()
    expect(globalLoading.value).toBe(false)
  })

  it('stop 不应使计数器变为负数', () => {
    const { start, stop } = useGlobalLoading()
    stop()
    stop()
    start()
    expect(globalLoading.value).toBe(true)
    stop()
    expect(globalLoading.value).toBe(false)
  })
})
