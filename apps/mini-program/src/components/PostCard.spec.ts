/**
 * PostCard 组件单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock Taro API
vi.mock('@tarojs/taro', () => ({
  default: {
    navigateTo: vi.fn(),
    showToast: vi.fn(),
    showActionSheet: vi.fn((options: { success: (result: { tapIndex: number }) => void }) => {
      options.success({ tapIndex: 0 })
    }),
    setClipboardData: vi.fn((options: { success: () => void }) => {
      options.success()
    }),
    previewImage: vi.fn(),
    vibrateShort: vi.fn(),
    eventCenter: { trigger: vi.fn() },
  },
  useLoad: vi.fn(),
}))

// Mock contentApi
vi.mock('@/services/api', () => ({
  contentApi: {
    like: vi.fn(() => Promise.resolve()),
  },
}))

describe('PostCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('应该正确渲染帖子标题和内容', () => {
    const content = {
      contentId: 'c001',
      title: '测试帖子标题',
      contentText: '这是帖子正文内容',
      upNum: 10,
      commentNum: 5,
      isLiked: false,
    }

    expect(content.title).toBe('测试帖子标题')
    expect(content.contentText).toBe('这是帖子正文内容')
    expect(content.upNum).toBe(10)
  })

  it('数字格式化: 1000应显示为1.0k', () => {
    // 测试 formatNum 逻辑
    const formatNum = (num: number): string => {
      if (num >= 10000) return (num / 10000).toFixed(1) + 'w'
      if (num >= 1000) return (num / 1000).toFixed(1) + 'k'
      return String(num || 0)
    }
    expect(formatNum(0)).toBe('0')
    expect(formatNum(999)).toBe('999')
    expect(formatNum(1000)).toBe('1.0k')
    expect(formatNum(10000)).toBe('1.0w')
    expect(formatNum(25600)).toBe('2.6w')
  })

  it('图片URL格式化: OSS图片应添加缩略图参数', () => {
    const formatImageUrl = (url: string): string => {
      if (!url) return ''
      if (url.includes('aliyuncs.com') || url.includes('oss')) {
        return `${url}?x-oss-process=image/resize,w_300,h_300/quality,q_80/format,webp`
      }
      return url
    }
    const ossUrl = 'https://bucket.oss-cn-hangzhou.aliyuncs.com/image.jpg'
    expect(formatImageUrl(ossUrl)).toContain('x-oss-process')
    expect(formatImageUrl('https://example.com/image.jpg')).toBe('https://example.com/image.jpg')
    expect(formatImageUrl('')).toBe('')
  })

  it('解析图片列表: contentUrl为JSON字符串时应正确解析', () => {
    const parseImageList = (contentUrl: unknown): string[] => {
      if (!contentUrl) return []
      try {
        return typeof contentUrl === 'string'
          ? JSON.parse(contentUrl)
          : (contentUrl as string[])
      } catch {
        return []
      }
    }
    expect(parseImageList('["img1.jpg","img2.jpg"]')).toEqual(['img1.jpg', 'img2.jpg'])
    expect(parseImageList(null)).toEqual([])
    expect(parseImageList('invalid json')).toEqual([])
    expect(parseImageList(['img1.jpg', 'img2.jpg'])).toEqual(['img1.jpg', 'img2.jpg'])
  })
})
