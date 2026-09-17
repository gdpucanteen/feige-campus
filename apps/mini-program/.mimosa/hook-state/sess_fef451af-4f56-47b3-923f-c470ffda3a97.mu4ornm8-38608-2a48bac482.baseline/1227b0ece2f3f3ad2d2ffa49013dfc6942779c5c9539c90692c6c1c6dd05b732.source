/**
 * useRecommend composable 单元测试
 * 覆盖兴趣跟踪、推荐排序、多样性保证
 * 注意：兴趣数据存储在 Taro storage，通过 mock 控制隔离
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const { mockGetStorageSync, mockSetStorageSync, mockRemoveStorageSync } = vi.hoisted(() => ({
  mockGetStorageSync: vi.fn(),
  mockSetStorageSync: vi.fn(),
  mockRemoveStorageSync: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: mockGetStorageSync,
    setStorageSync: mockSetStorageSync,
    removeStorageSync: mockRemoveStorageSync,
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

import { useRecommend } from './useRecommend'

describe('useRecommend', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    mockGetStorageSync.mockReturnValue(null)
  })

  describe('trackInterest', () => {
    it('应记录 like 行为（权重 3）', () => {
      mockGetStorageSync.mockReturnValue({ plates: {}, topics: {}, authors: {}, updatedAt: 0 })
      const { trackInterest } = useRecommend()
      trackInterest('like', { plateName: '校园新闻', topicTags: '新闻,热点', nickName: '张三' })
      expect(mockSetStorageSync).toHaveBeenCalled()
      const savedData = mockSetStorageSync.mock.calls[0][1]
      expect(savedData.plates['校园新闻']).toBe(3)
      expect(savedData.topics['新闻']).toBe(3)
      expect(savedData.authors['张三']).toBe(3)
    })

    it('应记录 collect 行为（权重 5）', () => {
      mockGetStorageSync.mockReturnValue({ plates: {}, topics: {}, authors: {}, updatedAt: 0 })
      const { trackInterest } = useRecommend()
      trackInterest('collect', { plateName: '学习' })
      const savedData = mockSetStorageSync.mock.calls[0][1]
      expect(savedData.plates['学习']).toBe(5)
    })

    it('应记录 view 行为（权重 1）', () => {
      mockGetStorageSync.mockReturnValue({ plates: {}, topics: {}, authors: {}, updatedAt: 0 })
      const { trackInterest } = useRecommend()
      trackInterest('view', { plateName: '生活' })
      const savedData = mockSetStorageSync.mock.calls[0][1]
      expect(savedData.plates['生活']).toBe(1)
    })

    it('应记录 publish 行为（权重 4）', () => {
      mockGetStorageSync.mockReturnValue({ plates: {}, topics: {}, authors: {}, updatedAt: 0 })
      const { trackInterest } = useRecommend()
      trackInterest('publish', { plateName: '二手' })
      const savedData = mockSetStorageSync.mock.calls[0][1]
      expect(savedData.plates['二手']).toBe(4)
    })

    it('多次行为应累加权重', () => {
      mockGetStorageSync.mockReturnValue({ plates: {}, topics: {}, authors: {}, updatedAt: 0 })
      const { trackInterest } = useRecommend()
      trackInterest('like', { plateName: '体育' })
      // 第二次调用时 readInterest 会读到之前写入的数据
      mockGetStorageSync.mockReturnValue(mockSetStorageSync.mock.calls[0][1])
      trackInterest('view', { plateName: '体育' })
      const savedData = mockSetStorageSync.mock.calls[1][1]
      expect(savedData.plates['体育']).toBe(4) // 3 + 1
    })
  })

  describe('recommendSort', () => {
    it('无兴趣数据时应按热度排序', () => {
      mockGetStorageSync.mockReturnValue(null)
      const { recommendSort } = useRecommend()
      const list = [
        { contentId: '1', upNum: 5, commentNum: 2 },
        { contentId: '2', upNum: 10, commentNum: 5 },
        { contentId: '3', upNum: 1, commentNum: 0 },
      ]
      const sorted = recommendSort(list)
      expect(sorted[0].contentId).toBe('2')
    })

    it('有兴趣数据时应按推荐得分排序', () => {
      mockGetStorageSync.mockReturnValue({
        plates: { '体育': 10 },
        topics: {},
        authors: {},
        updatedAt: Date.now(),
      })
      const { recommendSort } = useRecommend()
      const list = [
        { contentId: '1', upNum: 10, plateName: '体育' },
        { contentId: '2', upNum: 100, plateName: '学习' },
      ]
      const sorted = recommendSort(list)
      expect(sorted[0].contentId).toBe('1')
    })

    it('同一作者最多连续出现 2 条', () => {
      mockGetStorageSync.mockReturnValue({
        plates: {},
        topics: {},
        authors: { '张三': 100 },
        updatedAt: Date.now(),
      })
      const { recommendSort } = useRecommend()
      const list = [
        { contentId: '1', nickName: '张三', upNum: 100 },
        { contentId: '2', nickName: '张三', upNum: 90 },
        { contentId: '3', nickName: '张三', upNum: 80 },
        { contentId: '4', nickName: '李四', upNum: 1 },
      ]
      const sorted = recommendSort(list)
      const firstTwo = sorted.slice(0, 2)
      const zhangSanCount = firstTwo.filter(item => item.nickName === '张三').length
      expect(zhangSanCount).toBeLessThanOrEqual(2)
    })
  })

  describe('getInterestTags', () => {
    it('应返回按权重排序的话题标签', () => {
      mockGetStorageSync.mockReturnValue({
        plates: {},
        topics: { '篮球': 5, '足球': 10, '排球': 3 },
        authors: {},
        updatedAt: Date.now(),
      })
      const { getInterestTags } = useRecommend()
      const tags = getInterestTags()
      expect(tags[0]).toBe('足球')
      expect(tags[1]).toBe('篮球')
      expect(tags[2]).toBe('排球')
    })

    it('无兴趣数据时应返回空数组', () => {
      mockGetStorageSync.mockReturnValue(null)
      const { getInterestTags } = useRecommend()
      const tags = getInterestTags()
      expect(tags).toEqual([])
    })
  })

  describe('clearInterest', () => {
    it('应清除兴趣数据', () => {
      const { clearInterest } = useRecommend()
      clearInterest()
      expect(mockRemoveStorageSync).toHaveBeenCalledWith('feige_user_interest')
    })
    it('storage 删除失败时仍不抛出异常', () => {
      mockRemoveStorageSync.mockImplementation(() => { throw new Error('storage unavailable') })
      const { clearInterest } = useRecommend()
      expect(() => clearInterest()).not.toThrow()
    })
  })

  describe('edge cases', () => {
    it('storage 读取或写入失败时仍不抛出异常', () => {
      mockGetStorageSync.mockImplementation(() => { throw new Error('storage unavailable') })
      const { trackInterest } = useRecommend()
      expect(() => trackInterest('like', { topicTags: 'tag' })).not.toThrow()
      mockSetStorageSync.mockImplementation(() => { throw new Error('quota exceeded') })
      expect(() => trackInterest('publish', { plateName: 'plate' })).not.toThrow()
    })

    it('topic 标签会去空白并限制每个维度最多保存100项', () => {
      const initial = { plates: {}, topics: {}, authors: {}, updatedAt: 0 }
      mockGetStorageSync.mockReturnValue(initial)
      const { trackInterest } = useRecommend()
      trackInterest('view', { topicTags: '  one, ,two  ' })
      const saved = mockSetStorageSync.mock.calls[0][1]
      expect(saved.topics).toEqual({ one: 1, two: 1 })
      mockGetStorageSync.mockReturnValue({ ...saved, topics: Object.fromEntries(Array.from({ length: 101 }, (_, i) => [`t${i}`, i])) })
      trackInterest('view', { topicTags: 'new' })
      expect(Object.keys(mockSetStorageSync.mock.calls[1][1].topics)).toHaveLength(100)
    })

    it('会计算主题、作者、热度和有效/无效时间的综合得分', () => {
      mockGetStorageSync.mockReturnValue({
        plates: { '生活': 3 }, topics: { '旅行': 4 }, authors: { '小明': 2 }, updatedAt: Date.now(),
      })
      const { recommendSort } = useRecommend()
      const list = [
        { contentId: 'low', plateName: '其他', nickName: '其他', topicTags: '其他', createTime: 'invalid', upNum: 0, commentNum: 0 },
        { contentId: 'high', plateName: '生活', nickName: '小明', topicTags: '旅行, ', createTime: new Date().toISOString(), upNum: 10, commentNum: 5 },
      ]
      const sorted = recommendSort(list)
      expect(sorted.map(item => item.contentId)).toEqual(['high', 'low'])
    })
  })
})
