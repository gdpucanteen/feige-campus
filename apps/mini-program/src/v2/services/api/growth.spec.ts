/**
 * V2 用户成长 API 模块用例：四条 /me/* 路径与 GET/POST 方法、参数透传。
 */
import { describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import { getMyPoints, getMyPointsLog, signInToday, getMyRating, GROWTH_PATHS } from './growth'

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
})
