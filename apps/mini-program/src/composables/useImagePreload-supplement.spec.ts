/**
 * useImagePreload 补充测试 — 覆盖 preloadImages 批量加载、onProgress 回调、失败场景
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const origImage = global.Image

import { useImagePreload } from './useImagePreload'

describe('useImagePreload 批量加载', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    global.Image = origImage
  })

  it('preloadImages 应加载多张图片并更新进度', async () => {
    // Mock Image: src setter 触发 onload
    ;(global as any).Image = function MockImage() {
      const _self: any = {}
      Object.defineProperty(this, 'src', {
        set(val: string) {
          _self._src = val
          setTimeout(() => { if (this.onload) this.onload() }, 0)
        },
        get() { return _self._src },
        configurable: true,
      })
    }

    const { preloadImages, progress } = useImagePreload()
    const urls = ['https://a.com/1.png', 'https://b.com/2.png']
    await preloadImages(urls)

    expect(progress.value.total).toBe(2)
    expect(progress.value.loaded).toBe(2)
    expect(progress.value.failed).toBe(0)
    expect(progress.value.percent).toBe(100)
  })

  it('preloadImages 应通过 onProgress 回调报告进度', async () => {
    ;(global as any).Image = function MockImage() {
      const _self: any = {}
      Object.defineProperty(this, 'src', {
        set(val: string) {
          _self._src = val
          setTimeout(() => { if (this.onload) this.onload() }, 0)
        },
        get() { return _self._src },
        configurable: true,
      })
    }

    const { preloadImages } = useImagePreload()
    const progressCallbacks: number[] = []
    await preloadImages(['https://a.com/1.png'], (p) => {
      progressCallbacks.push(p.percent)
    })
    expect(progressCallbacks.length).toBeGreaterThan(0)
    expect(progressCallbacks[progressCallbacks.length - 1]).toBe(100)
  })

  it('preloadImages 空数组应直接返回且不触发加载', async () => {
    const { preloadImages, isPreloading } = useImagePreload()
    await preloadImages([])
    expect(isPreloading.value).toBe(false)
  })

  it('preloadImages 超过5张时分批加载', async () => {
    ;(global as any).Image = function MockImage() {
      const _self: any = {}
      Object.defineProperty(this, 'src', {
        set(val: string) {
          _self._src = val
          setTimeout(() => { if (this.onload) this.onload() }, 0)
        },
        get() { return _self._src },
        configurable: true,
      })
    }

    const urls = Array.from({ length: 7 }, (_, i) => `https://a.com/${i}.png`)
    const { preloadImages, progress } = useImagePreload()
    await preloadImages(urls)

    expect(progress.value.total).toBe(7)
    expect(progress.value.loaded).toBe(7)
    expect(progress.value.percent).toBe(100)
  })

  it('preloadImage 图片加载失败时返回 false', async () => {
    ;(global as any).Image = function FailImage() {
      const _self: any = {}
      Object.defineProperty(this, 'src', {
        set(val: string) {
          _self._src = val
          setTimeout(() => { if (this.onerror) this.onerror() }, 0)
        },
        get() { return _self._src },
        configurable: true,
      })
    }

    const { preloadImage } = useImagePreload()
    const result = await preloadImage('https://fail.com/img.png')
    expect(result).toBe(false)
  })

  it('preloadImages 混合成功和失败时正确统计', async () => {
    let instanceIdx = 0
    ;(global as any).Image = function MixedImage() {
      const myIdx = instanceIdx++
      const _self: any = {}
      Object.defineProperty(this, 'src', {
        set(val: string) {
          _self._src = val
          // 偶数 index 触发 onload，奇数触发 onerror
          setTimeout(() => {
            if (myIdx % 2 === 0) {
              if (this.onload) this.onload()
            } else {
              if (this.onerror) this.onerror()
            }
          }, 0)
        },
        get() { return _self._src },
        configurable: true,
      })
    }

    const { preloadImages, progress } = useImagePreload()
    await preloadImages(['https://a.com/1.png', 'https://b.com/2.png'])

    expect(progress.value.loaded + progress.value.failed).toBe(2)
    expect(progress.value.percent).toBe(100)
  })

  it('preloadImage 在 Image 构造抛错时应降级返回 true', async () => {
    ;(global as any).Image = function ThrowImage() {
      throw new Error('not supported')
    }

    const { preloadImage } = useImagePreload()
    const result = await preloadImage('https://example.com/img.png')
    expect(result).toBe(true)
  })
})
