/**
 * 数据埋点 composable — 页面浏览 + 交互事件 + 性能监控
 * 轻量收集，批量上报，支持离线缓存
 */
import Taro from '@tarojs/taro'

interface TrackEvent {
  type: 'page_view' | 'interaction' | 'performance' | 'error'
  name: string
  params?: Record<string, unknown>
  timestamp: number
}

const BATCH_SIZE = 20
const FLUSH_INTERVAL = 10_000 // 10秒批量上报
const STORAGE_KEY = 'feige_analytics_queue'

let eventQueue: TrackEvent[] = []
let flushTimer: ReturnType<typeof setInterval> | null = null
let isFlushing = false

// 从本地存储恢复未上报的事件
function restoreQueue() {
  try {
    const stored = Taro.getStorageSync(STORAGE_KEY)
    if (Array.isArray(stored)) eventQueue = stored
  } catch { /* ignore */ }
}

// 保存队列到本地存储
function persistQueue() {
  try {
    // 限制队列最大长度，防止无限增长
    if (eventQueue.length > 200) {
      eventQueue = eventQueue.slice(-200)
    }
    Taro.setStorageSync(STORAGE_KEY, eventQueue)
  } catch { /* ignore */ }
}

// 批量上报
async function flushEvents() {
  if (isFlushing || eventQueue.length === 0) return
  isFlushing = true
  const batch = eventQueue.splice(0, BATCH_SIZE)
  try {
    // 上报到后端（失败则放回队列）
    const response = await Taro.request({
      url: `${process.env.TARO_APP_API || ''}/v1/analytics/track`,
      method: 'POST',
      data: { events: batch },
      timeout: 5000,
    })
    // Taro resolves HTTP 4xx/5xx responses instead of rejecting the promise.
    // Treat them as failed delivery so events are not silently discarded.
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw new Error(`analytics upload failed: HTTP ${response.statusCode}`)
    }
  } catch {
    // 上报失败，事件放回队列头部
    eventQueue.unshift(...batch)
    persistQueue()
  } finally {
    isFlushing = false
  }
}

// 启动定时上报
function startFlushTimer() {
  if (flushTimer) return
  flushTimer = setInterval(flushEvents, FLUSH_INTERVAL)
}

// 页面性能标记
const pageTimings = new Map<string, number>()

export function useAnalytics() {
  // 初始化（仅首次调用时恢复队列和启动定时器）
  if (eventQueue.length === 0) restoreQueue()
  startFlushTimer()

  /** 记录页面浏览 */
  const trackPageView = (pageName: string, params?: Record<string, unknown>) => {
    eventQueue.push({
      type: 'page_view',
      name: pageName,
      params,
      timestamp: Date.now(),
    })
    // 页面浏览立即触发上报检查
    if (eventQueue.length >= BATCH_SIZE) flushEvents()
  }

  /** 记录交互事件 */
  const trackInteraction = (eventName: string, params?: Record<string, unknown>) => {
    eventQueue.push({
      type: 'interaction',
      name: eventName,
      params,
      timestamp: Date.now(),
    })
  }

  /** 记录性能指标 */
  const trackPerformance = (metric: string, value: number, params?: Record<string, unknown>) => {
    eventQueue.push({
      type: 'performance',
      name: metric,
      params: { value, ...params },
      timestamp: Date.now(),
    })
  }

  /** 记录错误事件 */
  const trackError = (errorName: string, params?: Record<string, unknown>) => {
    eventQueue.push({
      type: 'error',
      name: errorName,
      params,
      timestamp: Date.now(),
    })
    // 错误事件立即上报
    flushEvents()
  }

  /** 页面性能计时开始 */
  const startPageTimer = (pageName: string) => {
    pageTimings.set(pageName, Date.now())
  }

  /** 页面性能计时结束，自动上报 */
  const endPageTimer = (pageName: string) => {
    const startTime = pageTimings.get(pageName)
    if (startTime) {
      const duration = Date.now() - startTime
      trackPerformance('page_load_time', duration, { page: pageName })
      pageTimings.delete(pageName)
    }
  }

  /** 手动触发上报 */
  const flush = () => flushEvents()

  return {
    trackPageView,
    trackInteraction,
    trackPerformance,
    trackError,
    startPageTimer,
    endPageTimer,
    flush,
  }
}
