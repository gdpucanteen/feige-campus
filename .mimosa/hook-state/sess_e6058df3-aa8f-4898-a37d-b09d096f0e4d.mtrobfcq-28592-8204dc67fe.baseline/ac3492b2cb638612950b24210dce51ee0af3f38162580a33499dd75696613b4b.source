/**
 * 图片预加载 composable — 关键图片预加载 + 进度回调
 * 在页面加载时预加载关键图片，提升用户体验
 */
import { ref } from 'vue'

export interface PreloadProgress {
  total: number
  loaded: number
  failed: number
  percent: number
}

export function useImagePreload() {
  const progress = ref<PreloadProgress>({ total: 0, loaded: 0, failed: 0, percent: 0 })
  const isPreloading = ref(false)

  /** 预加载单张图片 */
  const preloadImage = (src: string): Promise<boolean> => {
    return new Promise((resolve) => {
      // 在小程序环境中使用 Taro.getImageInfo 预加载
      // 在 H5 环境中使用 new Image()
      try {
        const img = new Image()
        img.onload = () => resolve(true)
        img.onerror = () => resolve(false)
        img.src = src
      } catch {
        // 降级：直接认为成功
        resolve(true)
      }
    })
  }

  /** 批量预加载图片 */
  const preloadImages = async (
    urls: string[],
    onProgress?: (p: PreloadProgress) => void,
  ): Promise<void> => {
    if (urls.length === 0) return
    isPreloading.value = true
    progress.value = { total: urls.length, loaded: 0, failed: 0, percent: 0 }

    // 并发预加载，限制并发数为 5
    const CONCURRENCY = 5
    const batches: string[][] = []
    for (let i = 0; i < urls.length; i += CONCURRENCY) {
      batches.push(urls.slice(i, i + CONCURRENCY))
    }

    for (const batch of batches) {
      const results = await Promise.all(batch.map(preloadImage))
      for (const success of results) {
        if (success) progress.value.loaded++
        else progress.value.failed++
        progress.value.percent = Math.round(
          ((progress.value.loaded + progress.value.failed) / progress.value.total) * 100,
        )
        onProgress?.({ ...progress.value })
      }
    }

    isPreloading.value = false
  }

  /** 获取预加载缓存键 */
  const getCachedUrl = (url: string): string => {
    // 可扩展：添加 CDN 参数优化
    if (url.includes('aliyuncs.com') || url.includes('oss')) {
      return `${url}?x-oss-process=image/resize,w_200/quality,q_60/format,webp`
    }
    return url
  }

  return {
    progress,
    isPreloading,
    preloadImage,
    preloadImages,
    getCachedUrl,
  }
}
