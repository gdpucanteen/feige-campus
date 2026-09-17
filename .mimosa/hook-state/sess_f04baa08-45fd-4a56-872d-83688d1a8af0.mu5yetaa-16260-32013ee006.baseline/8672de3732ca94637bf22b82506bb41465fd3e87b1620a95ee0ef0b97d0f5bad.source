/**
 * 防抖 & 节流 composable
 * 统一管理频繁触发的事件（搜索输入、滚动、窗口resize等）
 */
import { ref, type Ref, onUnmounted } from 'vue'

/** 防抖：延迟执行，最后一次触发后才真正执行 */
export function useDebounce<T extends (...args: never[]) => unknown>(
  fn: T,
  delay = 300,
): { run: (...args: Parameters<T>) => void; cancel: () => void } {
  let timer: ReturnType<typeof setTimeout> | null = null

  const run = (...args: Parameters<T>) => {
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => fn(...args), delay)
  }

  const cancel = () => {
    if (timer) { clearTimeout(timer); timer = null }
  }

  onUnmounted(cancel)
  return { run, cancel }
}

/** 节流：固定间隔内只执行一次 */
export function useThrottle<T extends (...args: never[]) => unknown>(
  fn: T,
  interval = 200,
): { run: (...args: Parameters<T>) => void; cancel: () => void } {
  let lastTime = 0
  let timer: ReturnType<typeof setTimeout> | null = null

  const run = (...args: Parameters<T>) => {
    const now = Date.now()
    const remaining = interval - (now - lastTime)
    if (remaining <= 0) {
      if (timer) { clearTimeout(timer); timer = null }
      lastTime = now
      fn(...args)
    } else if (!timer) {
      timer = setTimeout(() => {
        lastTime = Date.now()
        timer = null
        fn(...args)
      }, remaining)
    }
  }

  const cancel = () => {
    if (timer) { clearTimeout(timer); timer = null }
  }

  onUnmounted(cancel)
  return { run, cancel }
}

/** 防抖 ref 值 — 值变化后延迟更新 */
export function useDebouncedRef<T>(initial: T, delay = 300): Ref<T> {
  const debouncedValue = ref(initial) as Ref<T>
  let timer: ReturnType<typeof setTimeout> | null = null

  const watcher = (val: T) => {
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => { debouncedValue.value = val }, delay)
  }

  onUnmounted(() => { if (timer) clearTimeout(timer) })

  // 返回带 watch 方法的 ref
  return new Proxy(debouncedValue, {
    get(target, prop) {
      if (prop === 'watch') return watcher
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      return (target as any)[prop]
    },
  }) as Ref<T>
}
