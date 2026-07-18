/**
 * PostCard 组件真实渲染测试 — 使用 @vue/test-utils mount()
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'

// Mock Taro API (Taro在小程序环境不可直接mount，需mock为web兼容API)
vi.mock('@tarojs/taro', () => ({
  default: {
    navigateTo: vi.fn(),
    showToast: vi.fn(),
    showActionSheet: vi.fn(),
    setClipboardData: vi.fn(),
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

import PostCard from '@/components/PostCard.vue'

describe('PostCard 组件渲染', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  const mockContent = {
    contentId: 'c001',
    userId: 'u001',
    title: '测试帖子标题',
    contentText: '这是帖子正文内容',
    contentUrl: '["img1.jpg","img2.jpg"]',
    coverUrl: 'cover.jpg',
    headimgUrl: 'avatar.jpg',
    nickName: '测试用户',
    plateName: '校园杂谈',
    upNum: 10,
    commentNum: 5,
    forwardNum: 3,
    isLiked: false,
  }

  it('应正确渲染标题', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.text()).toContain('测试帖子标题')
  })

  it('应正确渲染正文内容', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.text()).toContain('这是帖子正文内容')
  })

  it('应正确渲染作者名称', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.text()).toContain('测试用户')
  })

  it('应正确渲染板块名称', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.text()).toContain('校园杂谈')
  })

  it('未点赞时应显示空心emoji', () => {
    const wrapper = mount(PostCard, {
      props: { content: { ...mockContent, isLiked: false } },
    })
    expect(wrapper.text()).toContain('🤍')
  })

  it('已点赞时应显示实心emoji', () => {
    const wrapper = mount(PostCard, {
      props: { content: { ...mockContent, isLiked: true } },
    })
    expect(wrapper.text()).toContain('❤️')
  })

  it('点击卡片应触发tap事件', async () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    await wrapper.trigger('tap')
    // navigateTo应被调用
    const Taro = (await import('@tarojs/taro')).default
    expect(Taro.navigateTo).toHaveBeenCalled()
  })

  it('点击点赞应触发like事件', async () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    // 找到点赞按钮并点击
    const likeBtn = wrapper.find('.post-card__stat')
    if (likeBtn.exists()) {
      await likeBtn.trigger('tap')
    }
    // contentApi.like应被调用
    const { contentApi } = await import('@/services/api')
    expect(contentApi.like).toHaveBeenCalled()
  })

  it('无封面图时不应渲染封面image元素', () => {
    const wrapper = mount(PostCard, {
      props: { content: { ...mockContent, coverUrl: '' } },
    })
    expect(wrapper.find('.post-card__cover').exists()).toBe(false)
  })

  it('有封面图时应渲染封面image元素', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.find('.post-card__cover').exists()).toBe(true)
  })

  it('评论数应正确显示', () => {
    const wrapper = mount(PostCard, {
      props: { content: mockContent },
    })
    expect(wrapper.text()).toContain('5')
  })
})
