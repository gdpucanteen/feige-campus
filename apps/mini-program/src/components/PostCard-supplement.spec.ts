/**
 * PostCard 组件补充测试 — 覆盖模板渲染、事件处理、computed 属性
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'

// Mock Taro API — 使用 vi.hoisted 确保变量在 vi.mock 工厂中可用
const { taroMock, contentApiMock } = vi.hoisted(() => ({
  taroMock: {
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
    nextTick: vi.fn((cb: () => void) => cb()),
    eventCenter: { trigger: vi.fn() },
  },
  contentApiMock: {
    like: vi.fn(() => Promise.resolve()),
    collect: vi.fn(() => Promise.resolve()),
    forward: vi.fn(() => Promise.resolve()),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: taroMock,
  useLoad: vi.fn(),
}))

vi.mock('@/services/api', () => ({
  contentApi: contentApiMock,
}))

// Mock vue-i18n
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

import PostCard from './PostCard.vue'

describe('PostCard 组件', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    contentApiMock.like.mockResolvedValue(undefined)
    contentApiMock.collect.mockResolvedValue(undefined)
    contentApiMock.forward.mockResolvedValue(undefined)
  })

  const mountCard = (content: Record<string, any>) => {
    return mount(PostCard, {
      props: { content: { contentId: 'c001', title: '测试', contentText: '正文', upNum: 5, commentNum: 2, liked: false, ...content } },
    })
  }

  describe('模板渲染', () => {
    it('应渲染标题和正文', () => {
      const wrapper = mountCard({ title: '我的标题', contentText: '我的正文' })
      expect(wrapper.text()).toContain('我的标题')
      expect(wrapper.text()).toContain('我的正文')
    })

    it('有 coverUrl 且未加载时应显示封面图', () => {
      const wrapper = mountCard({ coverUrl: 'https://oss.example.com/cover.jpg' })
      expect(wrapper.find('.post-card__cover').exists()).toBe(true)
    })

    it('coverError 为 true 时应显示封面占位', async () => {
      const wrapper = mountCard({ coverUrl: 'https://oss.example.com/cover.jpg' })
      // 触发 error 事件3次以超过重试次数
      const img = wrapper.find('.post-card__cover')
      await img.trigger('error')
      await img.trigger('error')
      await img.trigger('error')
      expect(wrapper.find('.post-card__cover-fallback').exists()).toBe(true)
    })

    it('封面图 load 事件应标记为已加载', async () => {
      const wrapper = mountCard({ coverUrl: 'https://oss.example.com/cover.jpg' })
      const img = wrapper.find('.post-card__cover')
      await img.trigger('load')
      expect(wrapper.find('.post-card__cover--loaded').exists()).toBe(true)
    })

    it('有 isTop/isSpecial/isSolved 时应显示徽章', () => {
      const wrapper = mountCard({ isTop: 1, isSpecial: 1, isSolved: 1 })
      expect(wrapper.find('.post-card__badge--top').exists()).toBe(true)
      expect(wrapper.find('.post-card__badge--special').exists()).toBe(true)
      expect(wrapper.find('.post-card__badge--solved').exists()).toBe(true)
    })

    it('无 headimgUrl 时应显示头像占位', () => {
      const wrapper = mountCard({ nickName: '张三', headimgUrl: '' })
      expect(wrapper.find('.post-card__avatar--placeholder').exists()).toBe(true)
      expect(wrapper.text()).toContain('张')
    })

    it('有 headimgUrl 时应显示头像图片', () => {
      const wrapper = mountCard({ headimgUrl: 'https://oss.example.com/avatar.jpg' })
      expect(wrapper.find('.post-card__avatar').exists()).toBe(true)
    })

    it('无 nickName 时应显示匿名用户', () => {
      const wrapper = mountCard({ nickName: '' })
      expect(wrapper.text()).toContain('匿名用户')
    })

    it('有 plateName 时应显示板块名', () => {
      const wrapper = mountCard({ plateName: '闲聊' })
      expect(wrapper.text()).toContain('闲聊')
    })

    it('contentUrl 为 JSON 数组时应显示图片组', () => {
      const wrapper = mountCard({ contentUrl: JSON.stringify(['img1.jpg', 'img2.jpg', 'img3.jpg', 'img4.jpg']) })
      expect(wrapper.find('.post-card__images').exists()).toBe(true)
      // 只显示前3张
      expect(wrapper.findAll('.post-card__img-wrap').length).toBe(3)
      // 显示更多标记
      expect(wrapper.find('.post-card__img-more').exists()).toBe(true)
      expect(wrapper.text()).toContain('+1')
    })

    it('contentUrl 超过3张时显示 +N', () => {
      const wrapper = mountCard({ contentUrl: JSON.stringify(['a', 'b', 'c', 'd', 'e']) })
      expect(wrapper.text()).toContain('+2')
    })

    it('contentUrl 为非 JSON 字符串时应按逗号分隔', () => {
      const wrapper = mountCard({ contentUrl: 'img1.jpg,img2.jpg' })
      expect(wrapper.find('.post-card__images').exists()).toBe(true)
      expect(wrapper.findAll('.post-card__img-wrap').length).toBe(2)
    })

    it('contentUrl 为数组时应直接使用', () => {
      const wrapper = mountCard({ contentUrl: ['img1.jpg', 'img2.jpg'] })
      expect(wrapper.find('.post-card__images').exists()).toBe(true)
    })

    it('mediaType=2 时应显示视频', () => {
      const wrapper = mountCard({
        mediaType: 2,
        mediaUrls: JSON.stringify(['https://example.com/video.mp4']),
      })
      expect(wrapper.find('.post-card__video').exists()).toBe(true)
    })

    it('mediaType=2 且 mediaUrls 解析失败时从 contentUrl 降级', () => {
      const wrapper = mountCard({
        mediaType: 2,
        mediaUrls: 'invalid json',
        contentUrl: JSON.stringify(['https://example.com/video.mp4']),
      })
      expect(wrapper.find('.post-card__video').exists()).toBe(true)
    })

    it('mediaType=2 且无 mediaUrls 时从 contentUrl 字符串降级', () => {
      const wrapper = mountCard({
        mediaType: 2,
        contentUrl: 'https://example.com/video.mp4',
      })
      expect(wrapper.find('.post-card__video').exists()).toBe(true)
    })

    it('topicTags 应解析并显示', () => {
      const wrapper = mountCard({ topicTags: '校园,生活,日常' })
      const topics = wrapper.findAll('.post-card__topic')
      expect(topics.length).toBe(3)
    })

    it('scores >= 6000 应显示 🦅', () => {
      const wrapper = mountCard({ scores: 6000 })
      expect(wrapper.text()).toContain('🦅')
    })

    it('scores >= 3000 应显示 💎', () => {
      const wrapper = mountCard({ scores: 3000 })
      expect(wrapper.text()).toContain('💎')
    })

    it('scores >= 1500 应显示 👑', () => {
      const wrapper = mountCard({ scores: 1500 })
      expect(wrapper.text()).toContain('👑')
    })

    it('scores >= 700 应显示 🏅', () => {
      const wrapper = mountCard({ scores: 700 })
      expect(wrapper.text()).toContain('🏅')
    })

    it('scores >= 300 应显示 🌟', () => {
      const wrapper = mountCard({ scores: 300 })
      expect(wrapper.text()).toContain('🌟')
    })

    it('scores >= 100 应显示 ⭐', () => {
      const wrapper = mountCard({ scores: 100 })
      expect(wrapper.text()).toContain('⭐')
    })

    it('scores < 100 不显示等级', () => {
      const wrapper = mountCard({ scores: 50 })
      expect(wrapper.find('.post-card__level').exists()).toBe(false)
    })
  })

  describe('相对时间', () => {
    it('createTime 在1分钟内应显示刚刚', () => {
      const time = new Date(Date.now() - 30000).toISOString()
      const wrapper = mountCard({ createTime: time })
      expect(wrapper.text()).toContain('刚刚')
    })

    it('createTime 在1小时内应显示分钟前', () => {
      const time = new Date(Date.now() - 120000).toISOString()
      const wrapper = mountCard({ createTime: time })
      expect(wrapper.text()).toContain('分钟前')
    })

    it('createTime 在1天内应显示小时前', () => {
      const time = new Date(Date.now() - 7200000).toISOString()
      const wrapper = mountCard({ createTime: time })
      expect(wrapper.text()).toContain('小时前')
    })

    it('createTime 在7天内应显示天前', () => {
      const time = new Date(Date.now() - 172800000).toISOString()
      const wrapper = mountCard({ createTime: time })
      expect(wrapper.text()).toContain('天前')
    })

    it('createTime 超过7天应显示日期', () => {
      const time = '2024-01-01T00:00:00Z'
      const wrapper = mountCard({ createTime: time })
      expect(wrapper.text()).toContain('2024-01-01')
    })

    it('无 createTime 应不显示时间', () => {
      const wrapper = mountCard({})
      expect(wrapper.find('.post-card__stat--time').exists()).toBe(false)
    })
  })

  describe('事件处理', () => {
    it('handleTap 应跳转详情页', async () => {
      const wrapper = mountCard({})
      await wrapper.find('.post-card').trigger('tap')
      expect(taroMock.navigateTo).toHaveBeenCalledWith(
        expect.objectContaining({ url: expect.stringContaining('content-detail') })
      )
    })

    it('handleLongPress 应弹出操作菜单', async () => {
      taroMock.showActionSheet.mockImplementation(({ success }) => success({ tapIndex: 2 }))
      const wrapper = mountCard({})
      await wrapper.find('.post-card').trigger('longpress')
      expect(taroMock.showActionSheet).toHaveBeenCalled()
    })

    it('长按选择举报应跳转带 action=report', async () => {
      taroMock.showActionSheet.mockImplementation(({ success }) => success({ tapIndex: 0 }))
      const wrapper = mountCard({})
      await wrapper.find('.post-card').trigger('longpress')
      expect(taroMock.navigateTo).toHaveBeenCalledWith(
        expect.objectContaining({ url: expect.stringContaining('action=report') })
      )
    })

    it('长按选择复制链接应调用 setClipboardData', async () => {
      taroMock.showActionSheet.mockImplementation(({ success }) => success({ tapIndex: 1 }))
      taroMock.setClipboardData.mockImplementation(({ success }) => success())
      const wrapper = mountCard({})
      await wrapper.find('.post-card').trigger('longpress')
      expect(taroMock.setClipboardData).toHaveBeenCalled()
    })

    it('handleLike 点赞成功应更新状态并 emit', async () => {
      const wrapper = mountCard({ liked: false, upNum: 5 })
      const likeStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-heart, .fi-heart-fill').exists())
      await likeStat!.trigger('tap')
      await new Promise(r => setTimeout(r, 0))
      expect(contentApiMock.like).toHaveBeenCalledWith('c001')
      expect(wrapper.emitted('like')).toBeTruthy()
    })

    it('handleLike API 失败应显示错误提示', async () => {
      contentApiMock.like.mockRejectedValue(new Error('fail'))
      const wrapper = mountCard({ liked: false, upNum: 5 })
      const likeStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-heart, .fi-heart-fill').exists())
      await likeStat!.trigger('tap')
      await new Promise(r => setTimeout(r, 0))
      expect(taroMock.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '操作失败' }))
    })

    it('handleCollect 收藏成功应更新状态并 emit', async () => {
      const wrapper = mountCard({ collected: false })
      const collectStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-bookmark, .fi-bookmark-fill').exists())
      await collectStat!.trigger('tap')
      await new Promise(r => setTimeout(r, 0))
      expect(contentApiMock.collect).toHaveBeenCalledWith('c001')
      expect(wrapper.emitted('collect')).toBeTruthy()
    })

    it('handleCollect API 失败应显示错误提示', async () => {
      contentApiMock.collect.mockRejectedValue(new Error('fail'))
      const wrapper = mountCard({ collected: false })
      const collectStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-bookmark, .fi-bookmark-fill').exists())
      await collectStat!.trigger('tap')
      await new Promise(r => setTimeout(r, 0))
      expect(taroMock.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '操作失败' }))
    })

    it('handleForward 应弹出操作菜单', async () => {
      taroMock.showActionSheet.mockImplementation(({ success }) => success({ tapIndex: 0 }))
      const wrapper = mountCard({})
      const forwardStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-forward').exists())
      await forwardStat!.trigger('tap')
      expect(taroMock.showActionSheet).toHaveBeenCalled()
      await new Promise(r => setTimeout(r, 0))
      expect(contentApiMock.forward).toHaveBeenCalled()
    })

    it('handleForward 选择复制链接应调用 setClipboardData', async () => {
      taroMock.showActionSheet.mockImplementation(({ success }) => success({ tapIndex: 1 }))
      taroMock.setClipboardData.mockImplementation(({ success }) => success())
      const wrapper = mountCard({})
      const forwardStat = wrapper.findAll('.post-card__stat').find(el => el.find('.fi-forward').exists())
      await forwardStat!.trigger('tap')
      await new Promise(r => setTimeout(r, 0))
      expect(taroMock.setClipboardData).toHaveBeenCalled()
    })

    it('previewImage 应调用 Taro.previewImage', async () => {
      const wrapper = mountCard({ contentUrl: JSON.stringify(['img1.jpg', 'img2.jpg']) })
      const imgWrap = wrapper.find('.post-card__img-wrap')
      await imgWrap.trigger('tap')
      expect(taroMock.previewImage).toHaveBeenCalledWith(
        expect.objectContaining({ urls: expect.any(Array) })
      )
    })

    it('goUserHome 有 userId 时应跳转', async () => {
      const wrapper = mountCard({ userId: 'u123' })
      await wrapper.find('.post-card__author').trigger('tap')
      expect(taroMock.navigateTo).toHaveBeenCalledWith(
        expect.objectContaining({ url: expect.stringContaining('user-home') })
      )
    })

    it('goUserHome userId 为 anonymous 时不跳转', async () => {
      const wrapper = mountCard({ userId: 'anonymous' })
      await wrapper.find('.post-card__author').trigger('tap')
      // 应只触发 tap 跳转详情（而非用户主页）
      const navigateCalls = taroMock.navigateTo.mock.calls
      const userHomeCalls = navigateCalls.filter(c => c[0].url.includes('user-home'))
      expect(userHomeCalls.length).toBe(0)
    })

    it('goUserHome 无 userId 时不跳转', async () => {
      const wrapper = mountCard({})
      await wrapper.find('.post-card__author').trigger('tap')
      const navigateCalls = taroMock.navigateTo.mock.calls
      const userHomeCalls = navigateCalls.filter(c => c[0].url.includes('user-home'))
      expect(userHomeCalls.length).toBe(0)
    })
  })

  describe('数字格式化', () => {
    it('viewNum > 0 应显示格式化后的浏览量', () => {
      const wrapper = mountCard({ readNum: 1500 })
      expect(wrapper.text()).toContain('1.5k')
    })

    it('upNum >= 10000 应显示 w 格式', () => {
      const wrapper = mountCard({ upNum: 15000 })
      expect(wrapper.text()).toContain('1.5w')
    })

    it('commentNum >= 1000 应显示 k 格式', () => {
      const wrapper = mountCard({ commentNum: 1200 })
      expect(wrapper.text()).toContain('1.2k')
    })

    it('forwardNum 显示转发数', () => {
      const wrapper = mountCard({ forwardNum: 42 })
      expect(wrapper.text()).toContain('42')
    })
  })

  describe('props watch', () => {
    it('liked 变化时应同步本地状态', async () => {
      const wrapper = mountCard({ liked: false })
      await wrapper.setProps({ content: { ...wrapper.props('content'), liked: true } })
      await wrapper.vm.$nextTick()
      // 点赞按钮应切到实心爱心
      expect(wrapper.find('.fi-heart-fill').exists()).toBe(true)
    })

    it('upNum 变化时应同步本地状态', async () => {
      const wrapper = mountCard({ upNum: 5 })
      await wrapper.setProps({ content: { ...wrapper.props('content'), upNum: 100 } })
      await wrapper.vm.$nextTick()
      expect(wrapper.text()).toContain('100')
    })
  })
})
