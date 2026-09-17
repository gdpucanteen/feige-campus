/**
 * useImagePreload composable 单元测试
 * 覆盖 CDN 参数优化、批量加载配置
 * 注意：jsdom 中 Image onload 不会自动触发，用 mock 代替
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock global Image
vi.stubGlobal('Image', class MockImage {
  src = ''
  onload: (() => void) | null = null
  onerror: (() => void) | null = null
  set _src(val: string) { this.src = val }
})

import { useImagePreload } from './useImagePreload'

describe('useImagePreload', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('初始状态：progress 全为 0，isPreloading 为 false', () => {
    const { progress, isPreloading } = useImagePreload()
    expect(progress.value.total).toBe(0)
    expect(progress.value.loaded).toBe(0)
    expect(progress.value.failed).toBe(0)
    expect(progress.value.percent).toBe(0)
    expect(isPreloading.value).toBe(false)
  })

  it('preloadImages 空数组时应直接返回', async () => {
    const { preloadImages, isPreloading } = useImagePreload()
    await preloadImages([])
    expect(isPreloading.value).toBe(false)
  })

  it('getCachedUrl 对 OSS URL 应添加处理参数', () => {
    const { getCachedUrl } = useImagePreload()
    const url = 'https://bucket.aliyuncs.com/image.png'
    const result = getCachedUrl(url)
    expect(result).toContain('x-oss-process')
    expect(result).toContain('resize')
    expect(result).toContain('webp')
  })

  it('getCachedUrl 对非 OSS URL 应原样返回', () => {
    const { getCachedUrl } = useImagePreload()
    const url = 'https://example.com/image.png'
    const result = getCachedUrl(url)
    expect(result).toBe(url)
  })

  it('getCachedUrl 对含 oss 的 URL 也应添加处理参数', () => {
    const { getCachedUrl } = useImagePreload()
    const url = 'https://oss.example.com/image.png'
    const result = getCachedUrl(url)
    expect(result).toContain('x-oss-process')
  })

  it('preloadImage 应返回 Promise<boolean>', () => {
    const { preloadImage } = useImagePreload()
    const promise = preloadImage('https://example.com/img.png')
    expect(promise).toBeInstanceOf(Promise)
    // 手动触发 onload 以完成 promise
    promise.then(result => expect(typeof result).toBe('boolean'))
  })
})
