/**
 * 图片懒加载 composable — IntersectionObserver + 模糊占位 + 淡入动画
 * 在目标图片元素进入可视区域时加载真实图片
 */
import { ref, onMounted, onUnmounted, type Ref } from 'vue'
import Taro from '@tarojs/taro'

export function useImageLazy(
  realSrc: Ref<string>,
  options?: {
    placeholder?: string
    rootMargin?: { top?: number; bottom?: number; left?: number; right?: number }
    threshold?: number
  }
) {
  const loaded = ref(false)
  const error = ref(false)
  const currentSrc = ref(options?.placeholder || '')
  let observer: Taro.IntersectionObserver | null = null

  const onImageLoad = () => {
    loaded.value = true
  }

  const onImageError = () => {
    error.value = true
    loaded.value = true
  }

  const setupObserver = (selector: string) => {
    if (observer) observer.disconnect()
    observer = Taro.createIntersectionObserver({
      thresholds: [options?.threshold ?? 0],
      observeAll: false,
    })
    const margin = options?.rootMargin || { bottom: 100 }
    observer.relativeToViewport(margin).observe(selector, (res) => {
      if ((res.intersectionRatio ?? 0) > 0 && !loaded.value) {
        currentSrc.value = realSrc.value
        if (observer) { observer.disconnect(); observer = null }
      }
    })
  }

  onMounted(() => {
    // 如果没有 placeholder，直接加载
    if (!options?.placeholder) {
      currentSrc.value = realSrc.value
    }
  })

  onUnmounted(() => {
    if (observer) { observer.disconnect(); observer = null }
  })

  return {
    loaded,
    error,
    currentSrc,
    onImageLoad,
    onImageError,
    setupObserver,
  }
}
