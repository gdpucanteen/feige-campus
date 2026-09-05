/**
 * useAnalytics composable 单元测试
 * 覆盖页面浏览、交互事件、性能监控、批量上报
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const { mockGetStorageSync, mockSetStorageSync, mockRequest } = vi.hoisted(() => ({
  mockGetStorageSync: vi.fn(),
  mockSetStorageSync: vi.fn(),
  mockRequest: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: mockGetStorageSync,
    setStorageSync: mockSetStorageSync,
    request: mockRequest,
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

import { useAnalytics } from './useAnalytics'

describe('useAnalytics', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    mockGetStorageSync.mockReturnValue([])
    mockRequest.mockResolvedValue({ statusCode: 200 })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('trackPageView 应将事件加入队列', () => {
    const { trackPageView } = useAnalytics()
    trackPageView('home')
    // trackPageView 不直接调用 persistQueue，只有 flushEvents 失败或 trackError 时才持久化
    // 验证方式：通过 flush 后检查 request 被调用
    const { flush } = useAnalytics()
    flush()
    expect(mockRequest).toHaveBeenCalled()
  })

  it('trackInteraction 应将事件加入队列', () => {
    const { trackInteraction, flush } = useAnalytics()
    trackInteraction('button_click', { id: 'btn1' })
    flush()
    expect(mockRequest).toHaveBeenCalled()
    const requestArgs = mockRequest.mock.calls[0][0]
    expect(requestArgs.data.events).toBeDefined()
    expect(requestArgs.data.events.length).toBeGreaterThan(0)
  })

  it('trackPerformance 应记录性能指标', () => {
    const { trackPerformance, flush } = useAnalytics()
    trackPerformance('load_time', 500)
    flush()
    expect(mockRequest).toHaveBeenCalled()
  })

  it('trackError 应触发立即上报', () => {
    const { trackError } = useAnalytics()
    trackError('api_error', { url: '/test' })
    expect(mockRequest).toHaveBeenCalled()
  })

  it('startPageTimer / endPageTimer 应记录页面加载时间', () => {
    const { startPageTimer, endPageTimer, flush } = useAnalytics()
    startPageTimer('home')
    vi.advanceTimersByTime(500)
    endPageTimer('home')
    flush()
    expect(mockRequest).toHaveBeenCalled()
    const events = mockRequest.mock.calls[0][0].data.events
    const perfEvent = events.find((e: { type: string }) => e.type === 'performance')
    expect(perfEvent).toBeDefined()
  })

  it('flush 应手动触发上报', async () => {
    const { trackInteraction, flush } = useAnalytics()
    trackInteraction('test_event')
    flush()
    await vi.advanceTimersByTimeAsync(100)
    expect(mockRequest).toHaveBeenCalled()
  })

  it('上报失败时事件应放回队列', async () => {
    mockRequest.mockRejectedValue(new Error('network error'))
    const { trackInteraction, flush } = useAnalytics()
    trackInteraction('test_event')
    flush()
    await vi.advanceTimersByTimeAsync(100)
    // 失败后应调用 persistQueue
    expect(mockSetStorageSync).toHaveBeenCalled()
  })

  it('HTTP failed responses return events to the queue', async () => {
    mockRequest.mockResolvedValue({ statusCode: 503 })
    const { trackInteraction, flush } = useAnalytics()
    trackInteraction('server_error')
    flush()
    await vi.advanceTimersByTimeAsync(100)

    expect(mockSetStorageSync).toHaveBeenCalled()
    expect(mockSetStorageSync.mock.calls.at(-1)?.[0]).toBe('feige_analytics_queue')
  })
})
