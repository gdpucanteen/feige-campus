/**
 * useAnimation composable 单元测试
 * 覆盖 enter/leave/toggle 动画状态、交错动画
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { useAnimation, useStaggeredEnter } from './useAnimation'

describe('useAnimation', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('初始状态应为 idle 且不可见', () => {
    const { state, isVisible } = useAnimation()
    expect(state.value).toBe('idle')
    expect(isVisible.value).toBe(false)
  })

  it('enter 应设置 state 为 enter 且可见', () => {
    const { state, isVisible, enter } = useAnimation()
    enter({ type: 'fade' })
    expect(state.value).toBe('enter')
    expect(isVisible.value).toBe(true)
  })

  it('enter 应设置 currentType', () => {
    const { currentType, enter } = useAnimation()
    enter({ type: 'slide-up' })
    expect(currentType.value).toBe('slide-up')
  })

  it('enter 应在 duration 后调用 onComplete', () => {
    const onComplete = vi.fn()
    const { enter } = useAnimation()
    enter({ type: 'fade', duration: 300, onComplete })
    expect(onComplete).not.toHaveBeenCalled()
    vi.advanceTimersByTime(300)
    expect(onComplete).toHaveBeenCalled()
  })

  it('enter 应支持 delay', () => {
    const onComplete = vi.fn()
    const { enter } = useAnimation()
    enter({ type: 'fade', duration: 200, delay: 100, onComplete })
    vi.advanceTimersByTime(200)
    expect(onComplete).not.toHaveBeenCalled()
    vi.advanceTimersByTime(100)
    expect(onComplete).toHaveBeenCalled()
  })

  it('leave 应设置 state 为 leave', () => {
    const { state, isVisible, enter, leave } = useAnimation()
    enter({ type: 'fade' })
    leave({ type: 'fade' })
    expect(state.value).toBe('leave')
    expect(isVisible.value).toBe(true) // 还在动画中
  })

  it('leave 应在 duration 后设置不可见和 idle', () => {
    const { state, isVisible, leave } = useAnimation()
    leave({ type: 'fade', duration: 300 })
    vi.advanceTimersByTime(300)
    expect(isVisible.value).toBe(false)
    expect(state.value).toBe('idle')
  })

  it('leave 应调用 onComplete', () => {
    const onComplete = vi.fn()
    const { leave } = useAnimation()
    leave({ type: 'fade', duration: 300, onComplete })
    vi.advanceTimersByTime(300)
    expect(onComplete).toHaveBeenCalled()
  })

  it('toggle 在不可见时应 enter', () => {
    const { isVisible, state, toggle } = useAnimation()
    toggle({ type: 'scale' })
    expect(isVisible.value).toBe(true)
    expect(state.value).toBe('enter')
  })

  it('toggle 在可见时应 leave', () => {
    const { state, enter, toggle } = useAnimation()
    enter({ type: 'fade' })
    toggle({ type: 'fade' })
    expect(state.value).toBe('leave')
  })
})

describe('useStaggeredEnter', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('start 后 visibleCount 应逐步增加', () => {
    const { visibleCount, start } = useStaggeredEnter(5, 50)
    start()
    expect(visibleCount.value).toBe(0)
    vi.advanceTimersByTime(50)
    expect(visibleCount.value).toBe(1)
    vi.advanceTimersByTime(50)
    expect(visibleCount.value).toBe(2)
  })

  it('达到 itemCount 后应停止递增', () => {
    const { visibleCount, start } = useStaggeredEnter(3, 50)
    start()
    vi.advanceTimersByTime(200) // 足够长时间
    expect(visibleCount.value).toBe(3)
  })

  it('stop 应立即显示所有元素', () => {
    const { visibleCount, start, stop } = useStaggeredEnter(10, 50)
    start()
    vi.advanceTimersByTime(100) // 显示了2个
    stop()
    expect(visibleCount.value).toBe(10)
  })
})
