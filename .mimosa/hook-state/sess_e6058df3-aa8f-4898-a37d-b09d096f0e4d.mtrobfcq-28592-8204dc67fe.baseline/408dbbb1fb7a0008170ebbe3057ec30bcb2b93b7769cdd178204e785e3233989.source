/**
 * useImageLazy composable 单元测试
 * 覆盖懒加载、IntersectionObserver、placeholder
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { ref } from 'vue'

// Mock Taro
const mockCreateIntersectionObserver = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    createIntersectionObserver: (...args: unknown[]) => mockCreateIntersectionObserver(...args),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

// Mock Vue lifecycle
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return {
    ...actual,
    onMounted: (fn: () => void) => { fn() }, // 立即执行
    onUnmounted: (_fn: () => void) => { /* no-op */ },
  }
})

import { useImageLazy } from './useImageLazy'

describe('useImageLazy', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockCreateIntersectionObserver.mockReturnValue({
      relativeToViewport: vi.fn().mockReturnThis(),
      observe: vi.fn(),
      disconnect: vi.fn(),
    })
  })

  it('无 placeholder 时 onMounted 应直接设置 realSrc', () => {
    const realSrc = ref('https://example.com/real.png')
    const { currentSrc } = useImageLazy(realSrc)
    expect(currentSrc.value).toBe('https://example.com/real.png')
  })

  it('有 placeholder 时 onMounted 应保持 placeholder', () => {
    const realSrc = ref('https://example.com/real.png')
    const { currentSrc } = useImageLazy(realSrc, { placeholder: 'placeholder.png' })
    expect(currentSrc.value).toBe('placeholder.png')
  })

  it('初始 loaded 和 error 应为 false', () => {
    const realSrc = ref('https://example.com/real.png')
    const { loaded, error } = useImageLazy(realSrc)
    expect(loaded.value).toBe(false)
    expect(error.value).toBe(false)
  })

  it('onImageLoad 应设置 loaded 为 true', () => {
    const realSrc = ref('https://example.com/real.png')
    const { loaded, onImageLoad } = useImageLazy(realSrc)
    onImageLoad()
    expect(loaded.value).toBe(true)
  })

  it('onImageError 应设置 error 和 loaded 为 true', () => {
    const realSrc = ref('https://example.com/real.png')
    const { error, loaded, onImageError } = useImageLazy(realSrc)
    onImageError()
    expect(error.value).toBe(true)
    expect(loaded.value).toBe(true)
  })

  it('setupObserver 应创建 IntersectionObserver', () => {
    const realSrc = ref('https://example.com/real.png')
    const { setupObserver } = useImageLazy(realSrc, { placeholder: 'ph.png' })
    setupObserver('.img-selector')
    expect(mockCreateIntersectionObserver).toHaveBeenCalled()
  })

  it('setupObserver 应在可见时更新 currentSrc', () => {
    let observeCallback: ((res: { intersectionRatio?: number }) => void) | null = null
    mockCreateIntersectionObserver.mockReturnValue({
      relativeToViewport: vi.fn().mockReturnThis(),
      observe: vi.fn((selector: string, cb: (res: { intersectionRatio?: number }) => void) => {
        observeCallback = cb as ((res: { intersectionRatio?: number }) => void) | null
      }),
      disconnect: vi.fn(),
    })

    const realSrc = ref('https://example.com/real.png')
    const { currentSrc, setupObserver } = useImageLazy(realSrc, { placeholder: 'ph.png' })
    setupObserver('.img')

    expect(currentSrc.value).toBe('ph.png')

    // 模拟元素进入可视区域
    if (observeCallback) {
      ;(observeCallback as (res: { intersectionRatio?: number }) => void)({ intersectionRatio: 0.5 })
    }
    expect(currentSrc.value).toBe('https://example.com/real.png')
  })
})
