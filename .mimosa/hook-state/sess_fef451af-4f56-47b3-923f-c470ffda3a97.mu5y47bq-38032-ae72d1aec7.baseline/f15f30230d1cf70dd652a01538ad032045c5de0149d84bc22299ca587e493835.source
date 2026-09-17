/**
 * 全局加载状态 composable — 统一 loading 管理 + 防闪烁
 * 解决问题：快速加载时 loading 闪烁，影响用户体验
 * 方案：延迟显示 loading，如果请求在阈值内完成则不显示
 */
import { ref, type Ref } from 'vue'

export interface LoadingState {
  isLoading: Ref<boolean>
  start: () => void
  stop: () => void
  run: <T>(fn: () => Promise<T>, minDuration?: number) => Promise<T>
}

const DEFAULT_DELAY = 200 // 200ms 延迟显示，避免闪烁
const DEFAULT_MIN_DURATION = 300 // 最少显示 300ms，避免一闪而过

export function useLoading(delay = DEFAULT_DELAY) {
  const isLoading = ref(false)
  let showTimer: ReturnType<typeof setTimeout> | null = null
  let hideTimer: ReturnType<typeof setTimeout> | null = null

  const start = () => {
    if (hideTimer) { clearTimeout(hideTimer); hideTimer = null }
    if (showTimer) clearTimeout(showTimer)
    showTimer = setTimeout(() => {
      isLoading.value = true
    }, delay)
  }

  const stop = () => {
    if (showTimer) { clearTimeout(showTimer); showTimer = null }
    if (hideTimer) clearTimeout(hideTimer)
    hideTimer = setTimeout(() => {
      isLoading.value = false
    }, 50)
  }

  /** 执行异步操作，自动管理 loading 状态 */
  const run = async <T>(fn: () => Promise<T>, minDuration = DEFAULT_MIN_DURATION): Promise<T> => {
    const startTime = Date.now()
    start()
    try {
      const result = await fn()
      const elapsed = Date.now() - startTime
      // 如果已经显示了 loading，确保最少显示 minDuration
      if (isLoading.value && elapsed < minDuration) {
        await new Promise(resolve => setTimeout(resolve, minDuration - elapsed))
      }
      return result
    } finally {
      stop()
    }
  }

  return { isLoading, start, stop, run }
}

/**
 * 全局加载计数器 — 多个请求共享一个 loading 状态
 * 当有任一请求进行中时，全局 loading 为 true
 */
const globalLoadingCount = ref(0)
export const globalLoading = ref(false)

export function useGlobalLoading() {
  const start = () => {
    globalLoadingCount.value++
    globalLoading.value = true
  }

  const stop = () => {
    globalLoadingCount.value = Math.max(0, globalLoadingCount.value - 1)
    if (globalLoadingCount.value === 0) {
      globalLoading.value = false
    }
  }

  return { globalLoading, start, stop }
}
