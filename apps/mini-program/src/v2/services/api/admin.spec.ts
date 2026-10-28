/**
 * V2 小程序管理模式 API 模块用例：内容处置/禁言/拉黑/删评论的路径、动作体、skipRetry。
 */
import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import {
  adminHideContent, adminDeleteContent, adminPinContent, adminFeatureContent,
  adminDeleteComment, adminMuteUser, adminBanUser, MUTE_DURATION_MINUTES,
} from './admin'

vi.mock('@tarojs/taro', () => ({ default: { request: vi.fn() } }))

describe('v2 admin api', () => {
  it('adminHideContent → POST contents FOLD + notifyAuthor + skipRetry', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminHideContent('c1')
      expect(post).toHaveBeenCalledWith('/api/v2/admin/contents',
        { contentId: 'c1', action: 'FOLD', reason: '小程序管理模式处置', notifyAuthor: true },
        { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminDeleteContent → DELETE 动作', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminDeleteContent('c1')
      expect(post).toHaveBeenCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'DELETE' }), expect.objectContaining({ skipRetry: true }))
    } finally { post.mockRestore() }
  })

  it('adminPinContent pinned 真值 TOP / 假值 UNTOP', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminPinContent('c1', true)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'TOP' }), expect.anything())
      await adminPinContent('c1', false)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'UNTOP' }), expect.anything())
    } finally { post.mockRestore() }
  })

  it('adminFeatureContent featured 真值 FEATURED / 假值 UNFEATURED', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminFeatureContent('c1', true)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'FEATURED' }), expect.anything())
      await adminFeatureContent('c1', false)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'UNFEATURED' }), expect.anything())
    } finally { post.mockRestore() }
  })

  it('adminDeleteComment → POST comments/{id} 固定审计理由', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminDeleteComment('cm1')
      expect(post).toHaveBeenCalledWith('/api/v2/admin/comments/cm1',
        { reason: '小程序管理模式删除' }, { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminMuteUser → mute 路径，时长档位折算 durationMinutes，PERMANENT=null', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminMuteUser('u1', '7D')
      expect(post).toHaveBeenCalledWith('/api/v2/admin/users/u1/mute',
        { reason: '小程序管理模式处置', durationMinutes: MUTE_DURATION_MINUTES['7D'] },
        { skipRetry: true })
      expect(MUTE_DURATION_MINUTES['7D']).toBe(10080)
      await adminMuteUser('u1', 'PERMANENT')
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/mute',
        { reason: '小程序管理模式处置', durationMinutes: null }, { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminBanUser banned 真值 ban / 假值 unban（两条分支各自静态路径）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminBanUser('u1', true)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/ban',
        { reason: '小程序管理模式处置' }, { skipRetry: true })
      await adminBanUser('u1', false)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/unban',
        { reason: '小程序管理模式处置' }, { skipRetry: true })
    } finally { post.mockRestore() }
  })
})
