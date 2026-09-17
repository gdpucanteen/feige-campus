/**
 * N1: 动画系统 composable — 统一管理过渡动画
 * 提供 fade、slide、scale、bounce 等常用动画的 JS 控制能力
 */
import { ref, onUnmounted } from 'vue'

export type AnimationType = 'fade' | 'slide-up' | 'slide-down' | 'slide-left' | 'slide-right' | 'scale' | 'bounce'
export type AnimationState = 'enter' | 'leave' | 'idle'

export interface AnimationOptions {
  type: AnimationType
  duration?: number
  delay?: number
  onComplete?: () => void
}

export function useAnimation() {
  const state = ref<AnimationState>('idle')
  const isVisible = ref(false)
  const currentType = ref<AnimationType>('fade')

  let timer: ReturnType<typeof setTimeout> | null = null

  const enter = (options: AnimationOptions) => {
    currentType.value = options.type
    state.value = 'enter'
    isVisible.value = true

    if (timer) clearTimeout(timer)
    timer = setTimeout(() => {
      options.onComplete?.()
    }, (options.duration ?? 300) + (options.delay ?? 0))
  }

  const leave = (options: AnimationOptions) => {
    currentType.value = options.type
    state.value = 'leave'

    if (timer) clearTimeout(timer)
    timer = setTimeout(() => {
      isVisible.value = false
      state.value = 'idle'
      options.onComplete?.()
    }, (options.duration ?? 300) + (options.delay ?? 0))
  }

  const toggle = (options: AnimationOptions) => {
    if (isVisible.value) leave(options)
    else enter(options)
  }

  onUnmounted(() => {
    if (timer) clearTimeout(timer)
  })

  return { state, isVisible, currentType, enter, leave, toggle }
}

/**
 * 列表交错动画 — 每个元素延迟出现
 */
export function useStaggeredEnter(itemCount: number, baseDelay = 50) {
  const visibleCount = ref(0)
  let timer: ReturnType<typeof setInterval> | null = null

  const start = () => {
    visibleCount.value = 0
    if (timer) clearInterval(timer)
    let count = 0
    timer = setInterval(() => {
      count++
      visibleCount.value = count
      if (count >= itemCount) {
        if (timer) clearInterval(timer)
      }
    }, baseDelay)
  }

  const stop = () => {
    if (timer) clearInterval(timer)
    visibleCount.value = itemCount
  }

  onUnmounted(() => {
    if (timer) clearInterval(timer)
  })

  return { visibleCount, start, stop }
}
