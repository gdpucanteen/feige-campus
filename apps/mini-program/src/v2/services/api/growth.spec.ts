/**
 * V2 用户成长 API 模块用例：路径与 GET/POST 方法、参数透传。
 *
 * 断言写死字面路径（不是拿 GROWTH_PATHS 自证）：这一层唯一的职责就是把请求打到契约那条路上，
 * 常量拼错时必须有用例红；契约改路径而这里没跟上，也应当当场红而不是变成一个"永远绿"的镜像。
 */
import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import {
  GROWTH_PATHS, claimGrowthTaskReward, ensureMyInviteCode, getMyInvite, getMyPoints, getMyPointsLog,
  getMyRating, getRewardCatalog, getTodayGrowthTasks, getMyRewardRedemptions, redeemInviteCode,
  redeemReward, signInToday,
} from './growth'

vi.mock('@tarojs/taro', () => ({ default: { request: vi.fn() } }))

describe('v2 growth api', () => {
  it('getMyPoints GET 积分路径', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ totalPoints: 1 })
    try {
      await getMyPoints()
      expect(get).toHaveBeenCalledWith(GROWTH_PATHS.points, undefined, undefined)
    } finally { get.mockRestore() }
  })

  it('getMyPointsLog GET 流水路径并透传游标', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ rows: [] })
    try {
      await getMyPointsLog({ cursor: 'c1', limit: 20 })
      expect(get).toHaveBeenCalledWith(GROWTH_PATHS.pointsLog, { cursor: 'c1', limit: 20 }, undefined)
    } finally { get.mockRestore() }
  })

  it('signInToday POST 签到路径带空体', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ streakDays: 1 })
    try {
      await signInToday()
      expect(post).toHaveBeenCalledWith(GROWTH_PATHS.signIn, {}, undefined)
    } finally { post.mockRestore() }
  })

  it('getMyRating GET 好评率路径', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ totalCount: 0 })
    try {
      await getMyRating()
      expect(get).toHaveBeenCalledWith(GROWTH_PATHS.myRating, undefined, undefined)
    } finally { get.mockRestore() }
  })

  it('V133 邀请码：读我的码、建码与兑换都走契约路径，兑换把码放进请求体而不是查询串', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ invitedCount: 0, pointsEarned: 0 })
    const post = vi.spyOn(apiClient, 'post')
      .mockResolvedValueOnce({ code: 'ABCDEFGH', state: 'ACTIVE', maxUses: 20, usedCount: 0,
        createdAt: '2026-10-30T00:00:00Z' })
      .mockResolvedValueOnce({ code: 'ABCDEFGH', inviterRewardPoints: 50, inviteeRewardPoints: 20,
        alreadyRedeemed: false, redeemedAt: '2026-10-31T00:00:00Z' })
    try {
      await getMyInvite()
      expect(get).toHaveBeenCalledWith('/api/v2/invites/me', undefined, undefined)

      await ensureMyInviteCode()
      expect(post).toHaveBeenNthCalledWith(1, '/api/v2/invites/me/code', {}, undefined)

      await redeemInviteCode('abc12345')
      expect(post).toHaveBeenNthCalledWith(2, '/api/v2/invites/redeem', { code: 'abc12345' }, undefined)
    } finally {
      get.mockRestore()
      post.mockRestore()
    }
  })

  it('V134 每日任务：今日进度走 GET，领取把任务码放进路径', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ date: '2026-10-31', tasks: [] })
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ code: 'POST', rewardPoints: 5,
      alreadyClaimed: false, claimedAt: '2026-10-31T04:00:00Z' })
    try {
      await getTodayGrowthTasks()
      expect(get).toHaveBeenCalledWith('/api/v2/tasks/today', undefined, undefined)

      await claimGrowthTaskReward('SIGN_IN')
      expect(post).toHaveBeenLastCalledWith('/api/v2/tasks/SIGN_IN/claim', {}, undefined)
      expect(GROWTH_PATHS.taskClaim('SIGN_IN')).toBe('/api/v2/tasks/SIGN_IN/claim')
    } finally {
      get.mockRestore()
      post.mockRestore()
    }
  })

  it('V135 积分商城：目录/我的凭证/兑换三条路径，且写请求带空体（幂等键由 client 统一挂头）', async () => {
    const get = vi.spyOn(apiClient, 'get')
      .mockResolvedValueOnce({ availablePoints: 1280, rewards: [] })
      .mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({
      redemption: { id: '0198aa11-0000-7000-8000-000000000001', rewardCode: 'MUG', rewardName: '马克杯',
        costPoints: 400, claimCode: 'ABCDEFGH', state: 'REDEEMED', createdAt: '2026-11-01T00:00:00Z' },
      remainingPoints: 880, replayed: false,
    })
    try {
      await getRewardCatalog()
      expect(get).toHaveBeenNthCalledWith(1, '/api/v2/rewards', undefined, undefined)

      await getMyRewardRedemptions({ cursor: 'c-1', limit: 20 })
      expect(get).toHaveBeenNthCalledWith(2, '/api/v2/rewards/mine', { cursor: 'c-1', limit: 20 }, undefined)

      await redeemReward('MUG')
      expect(post).toHaveBeenCalledWith('/api/v2/rewards/MUG/redeem', {}, undefined)
    } finally {
      get.mockRestore()
      post.mockRestore()
    }
  })

  it('路径段里的码必须转义：带 / 或 # 的输入不能把路径拼成两条段', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({
      redemption: { id: '0198aa11-0000-7000-8000-000000000001', rewardCode: 'MUG', rewardName: '马克杯',
        costPoints: 400, claimCode: 'ABCDEFGH', state: 'REDEEMED', createdAt: '2026-11-01T00:00:00Z' },
      remainingPoints: 880, replayed: false,
    })
    try {
      await redeemReward('MU/G#1')
      expect(post).toHaveBeenCalledWith('/api/v2/rewards/MU%2FG%231/redeem', {}, undefined)
      expect(GROWTH_PATHS.taskClaim('A/B')).toBe('/api/v2/tasks/A%2FB/claim')
    } finally {
      post.mockRestore()
    }
  })

  it('options 透传：页面传入的请求选项（幂等键/跳过缓存）不许在服务层被吞掉', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({
      redemption: { id: '0198aa11-0000-7000-8000-000000000001', rewardCode: 'MUG', rewardName: '马克杯',
        costPoints: 400, claimCode: 'ABCDEFGH', state: 'REDEEMED', createdAt: '2026-11-01T00:00:00Z' },
      remainingPoints: 880, replayed: false,
    })
    try {
      const options = { skipCache: true }
      await getMyRewardRedemptions({ limit: 5 }, options)
      expect(get).toHaveBeenCalledWith('/api/v2/rewards/mine', { limit: 5 }, options)

      await redeemReward('MUG', { idempotencyKey: 'reward-key-0001' })
      expect(post).toHaveBeenCalledWith('/api/v2/rewards/MUG/redeem', {}, { idempotencyKey: 'reward-key-0001' })
    } finally {
      get.mockRestore()
      post.mockRestore()
    }
  })
})
