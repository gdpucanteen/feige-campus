/**
 * 小程序 User API 单元测试
 * 覆盖用户资料、关注/粉丝、校友认证、会员、等级/成就、签到等端点
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { userApi } from './user'

describe('User API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // === 资料 ===
  it('getMyProfile 应发起 GET /v1/user/me', async () => {
    await userApi.getMyProfile()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/me' })
  })

  it('getProfile 应拼装 userId 路径', async () => {
    await userApi.getProfile('u001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/profile/u001' })
  })

  it('updateProfile 应发起 PUT 请求并携带 data', async () => {
    const data = { nickname: '新名字', avatar: 'url' }
    await userApi.updateProfile(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/profile',
      method: 'PUT',
      data,
    })
  })

  // === 关注/粉丝 ===
  it('follow 应发起 POST 关注请求', async () => {
    await userApi.follow('u002')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/follow/u002',
      method: 'POST',
    })
  })

  it('unfollow 应发起 DELETE 取消关注请求', async () => {
    await userApi.unfollow('u002')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/follow/u002',
      method: 'DELETE',
    })
  })

  it('checkFollow 应发起 GET 检查关注状态', async () => {
    await userApi.checkFollow('u002')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/follow/check/u002',
    })
  })

  it('getFollowing 应携带默认分页参数', async () => {
    await userApi.getFollowing('u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/following/u001',
      params: { page: 1, pageSize: 20 },
    })
  })

  it('getFollowing 应支持自定义分页', async () => {
    await userApi.getFollowing('u001', 2, 15)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/following/u001',
      params: { page: 2, pageSize: 15 },
    })
  })

  it('getFollowers 应携带默认分页参数', async () => {
    await userApi.getFollowers('u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/followers/u001',
      params: { page: 1, pageSize: 20 },
    })
  })

  it('getFollowCount 应查询关注/粉丝计数', async () => {
    await userApi.getFollowCount('u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/follow-count/u001',
    })
  })

  // === 校友认证 ===
  it('submitVerification 应发起 POST 并携带认证数据', async () => {
    const data = { stuNum: '2024001', realName: '张三', idCardUrl: 'url', email: 'test@test.com', sex: 1 }
    await userApi.submitVerification(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/verification',
      method: 'POST',
      data,
    })
  })

  it('getVerification 应发起 GET 查询认证状态', async () => {
    await userApi.getVerification()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/verification' })
  })

  it('checkVerified 应发起 GET 检查是否已认证', async () => {
    await userApi.checkVerified()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/verification/check' })
  })

  // === 会员 ===
  it('getMyVip 应发起 GET 查询会员信息', async () => {
    await userApi.getMyVip()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/vip' })
  })

  it('activateVip 应发起 POST 携带 vipType 和 orderNum', async () => {
    await userApi.activateVip(1, 'ORD001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/vip/activate',
      method: 'POST',
      data: { vipType: 1, orderNum: 'ORD001' },
    })
  })

  it('checkVip 应发起 GET 检查会员状态', async () => {
    await userApi.checkVip()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/vip/check' })
  })

  // === 其他 ===
  it('setHomepageView 应发起 PUT 携带 visible', async () => {
    await userApi.setHomepageView(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/homepage-view',
      method: 'PUT',
      data: { visible: 1 },
    })
  })

  it('setBanFollow 应发起 PUT 携带 state', async () => {
    await userApi.setBanFollow(0)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/ban-follow',
      method: 'PUT',
      data: { state: 0 },
    })
  })

  it('logout 应发起 POST 登出请求', async () => {
    await userApi.logout()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/logout',
      method: 'POST',
    })
  })

  it('getMyPlates 应发起 GET 查询我的板块', async () => {
    await userApi.getMyPlates()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/plate/my-plates' })
  })

  // === 等级/成长体系 ===
  it('getMyLevel 应发起 GET 查询等级信息', async () => {
    await userApi.getMyLevel()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/level' })
  })

  // === K1: 成就徽章 & 数据统计 ===
  it('getAchievements 应发起 GET 查询成就列表', async () => {
    await userApi.getAchievements()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/achievements' })
  })

  it('getStats 应发起 GET 查询统计数据', async () => {
    await userApi.getStats()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/stats' })
  })

  // === Z1: 签到 ===
  it('checkIn 应发起 POST 签到', async () => {
    await userApi.checkIn()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/user/checkin',
      method: 'POST',
    })
  })

  it('getCheckinStatus 应发起 GET 查询签到状态', async () => {
    await userApi.getCheckinStatus()
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/checkin/status' })
  })
})
