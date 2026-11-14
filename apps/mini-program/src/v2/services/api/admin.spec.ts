/**
 * V2 小程序管理 API 模块用例：内容处置/禁言/拉黑/删评论的路径、动作体、skipRetry、
 * 以及"处置理由由调用方逐次给出"（审查 P0-3：不再写死固定理由）。
 */
import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import {
  ADMIN_REASON_FALLBACK,
  adminHideContent, adminUnfoldContent, adminDeleteContent, adminRestoreContent,
  adminPinContent, adminFeatureContent,
  adminDeleteComment, adminMuteUser, adminBanUser, adminGetUserDetail, adminUnmuteUser,
  adminBatchContentAction, MUTE_DURATION_MINUTES,
} from './admin'

vi.mock('@tarojs/taro', () => ({ default: { request: vi.fn() } }))

const REASON = '含广告引流，删帖处理'

describe('v2 admin api', () => {
  it('adminHideContent → FOLD，理由与通知作者进动作体，skipRetry', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminHideContent('c1', REASON)
      expect(post).toHaveBeenCalledWith('/api/v2/admin/contents',
        { contentId: 'c1', action: 'FOLD', reason: REASON, notifyAuthor: true },
        { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('可逆动作成对：UNFOLD / RESTORE 有独立出口（折叠与删除都能撤销）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminUnfoldContent('c1', REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'UNFOLD', reason: REASON }), { skipRetry: true })
      await adminRestoreContent('c1', REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'RESTORE', reason: REASON }), { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('理由为空/单字时退回兜底（服务端 reason 最小长度 2，避免必然 400）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminDeleteContent('c1', ' ')
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ reason: ADMIN_REASON_FALLBACK }), expect.anything())
      await adminDeleteContent('c1', '删')
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ reason: ADMIN_REASON_FALLBACK }), expect.anything())
    } finally { post.mockRestore() }
  })

  it('adminDeleteContent → DELETE 动作', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminDeleteContent('c1', REASON)
      expect(post).toHaveBeenCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'DELETE', reason: REASON }), expect.objectContaining({ skipRetry: true }))
    } finally { post.mockRestore() }
  })

  it('adminPinContent pinned 真值 TOP / 假值 UNTOP', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminPinContent('c1', true, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'TOP' }), expect.anything())
      await adminPinContent('c1', false, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'UNTOP' }), expect.anything())
    } finally { post.mockRestore() }
  })

  it('adminFeatureContent featured 真值 FEATURED / 假值 UNFEATURED', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminFeatureContent('c1', true, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'FEATURED' }), expect.anything())
      await adminFeatureContent('c1', false, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/contents',
        expect.objectContaining({ action: 'UNFEATURED' }), expect.anything())
    } finally { post.mockRestore() }
  })

  it('adminDeleteComment → POST comments/{id}，只按 commentId 处置（匿名评论同样可删）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminDeleteComment('cm1', REASON)
      expect(post).toHaveBeenCalledWith('/api/v2/admin/comments/cm1',
        { reason: REASON }, { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminMuteUser → mute 路径，时长档位折算 durationMinutes，PERMANENT=null', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminMuteUser('u1', '7D', REASON)
      expect(post).toHaveBeenCalledWith('/api/v2/admin/users/u1/mute',
        { reason: REASON, durationMinutes: MUTE_DURATION_MINUTES['7D'] },
        { skipRetry: true })
      expect(MUTE_DURATION_MINUTES['7D']).toBe(10080)
      await adminMuteUser('u1', 'PERMANENT', REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/mute',
        { reason: REASON, durationMinutes: null }, { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminBanUser banned 真值 ban / 假值 unban（两条分支各自静态路径，可解禁）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminBanUser('u1', true, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/ban',
        { reason: REASON }, { skipRetry: true })
      await adminBanUser('u1', false, REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/unban',
        { reason: REASON }, { skipRetry: true })
    } finally { post.mockRestore() }
  })

  it('adminGetUserDetail → GET users/{id}，敏感读取不走缓存（skipCache）', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({} as never)
    try {
      await adminGetUserDetail('u1')
      expect(get).toHaveBeenCalledWith('/api/v2/admin/users/u1', undefined, { skipCache: true })
    } finally { get.mockRestore() }
  })

  it('adminUnmuteUser → POST users/{id}/unmute，理由空则回落兜底（不送空串）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue(undefined)
    try {
      await adminUnmuteUser('u1', REASON)
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/users/u1/unmute',
        { reason: REASON }, { skipRetry: true })
      await adminUnmuteUser('u1')
      const [, body] = post.mock.calls[post.mock.calls.length - 1] as [string, { reason: string }]
      expect(body.reason).toBe(ADMIN_REASON_FALLBACK)
    } finally { post.mockRestore() }
  })

  it('adminBatchContentAction → batch-action 端点；未填理由不送 reason 字段（不编造审计句）', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ successCount: 2, failedIds: [] })
    try {
      await adminBatchContentAction({ action: 'delete', ids: ['c1', 'c2'], reason: REASON })
      expect(post).toHaveBeenLastCalledWith('/api/v2/admin/content/batch-action',
        { action: 'delete', ids: ['c1', 'c2'], reason: REASON }, { skipRetry: true })
      await adminBatchContentAction({ action: 'pin', ids: ['c1'] })
      const [, body] = post.mock.calls[post.mock.calls.length - 1] as [string, Record<string, unknown>]
      expect(body.reason).toBeUndefined()
    } finally { post.mockRestore() }
  })
})
