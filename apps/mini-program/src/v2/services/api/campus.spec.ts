/**
 * V2 campus API 模块用例：三条用户侧只读列表走 apiClient.page/pager 游标封装，
 * 反馈提交走 POST 且调用方 options（幂等键）原样透传。
 */
import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { announcementsPager, activitiesPager, boardsPager, CAMPUS_PATHS, listAnnouncements, listActivities, listBoards, submitFeedback } from './campus'

vi.mock('@tarojs/taro', () => ({
  default: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

describe('v2 campus api', () => {
  it('listAnnouncements/listActivities/listBoards 分别命中契约路径并透传游标参数', async () => {
    const page = vi.spyOn(apiClient, 'page').mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    try {
      await listAnnouncements({ limit: 20 })
      expect(page).toHaveBeenLastCalledWith(CAMPUS_PATHS.announcements, { limit: 20 })

      await listActivities({ limit: 10, cursor: 'cur-a' })
      expect(page).toHaveBeenLastCalledWith(CAMPUS_PATHS.activities, { limit: 10, cursor: 'cur-a' })

      await listBoards({})
      expect(page).toHaveBeenLastCalledWith(CAMPUS_PATHS.boards, {})
    } finally {
      page.mockRestore()
    }
  })

  it('pager 封装指向同一路径（页面加载更多复用同一游标器）', () => {
    const pager = vi.spyOn(apiClient, 'pager')
    try {
      announcementsPager({ limit: 20 })
      expect(pager).toHaveBeenLastCalledWith(CAMPUS_PATHS.announcements, { limit: 20 })
      activitiesPager({})
      expect(pager).toHaveBeenLastCalledWith(CAMPUS_PATHS.activities, {})
      boardsPager({ limit: 50 })
      expect(pager).toHaveBeenLastCalledWith(CAMPUS_PATHS.boards, { limit: 50 })
    } finally {
      pager.mockRestore()
    }
  })

  it('submitFeedback 以契约体 POST /api/v2/feedback，幂等键等 options 原样透传', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({
      id: 'fb-1', category: 'BUG', state: 'OPEN', createdAt: '2026-09-28T08:00:00Z',
    })
    try {
      const body = { category: 'BUG' as const, body: '闪退' }
      const feedback = await submitFeedback(body, { idempotencyKey: 'feedback-key-01' })
      expect(post).toHaveBeenCalledWith(CAMPUS_PATHS.feedback, body, { idempotencyKey: 'feedback-key-01' })
      expect(feedback.id).toBe('fb-1')
    } finally {
      post.mockRestore()
    }
  })
})
