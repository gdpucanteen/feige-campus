/** User API (用户体系 - 8端点) */
import { request, type PageResult } from './core'
import type { UserVO, AuthResult } from '@feige/shared-types'

export type { UserVO, AuthResult }

export const userApi = {
  // === 资料 ===
  getMyProfile: () =>
    request<UserVO>({ url: '/v1/user/me' }),
  getProfile: (userId: string) =>
    request<UserVO>({ url: `/v1/user/profile/${userId}` }),
  updateProfile: (data: Partial<UserVO>) =>
    request<void>({ url: '/v1/user/profile', method: 'PUT', data }),
  // === 关注/粉丝 ===
  follow: (userId: string) =>
    request<void>({ url: `/v1/user/follow/${userId}`, method: 'POST' }),
  unfollow: (userId: string) =>
    request<void>({ url: `/v1/user/follow/${userId}`, method: 'DELETE' }),
  checkFollow: (userId: string) =>
    request<boolean>({ url: `/v1/user/follow/check/${userId}` }),
  getFollowing: (userId: string, page = 1, pageSize = 20) =>
    request<PageResult<unknown>>({ url: `/v1/user/following/${userId}`, params: { page, pageSize } }),
  getFollowers: (userId: string, page = 1, pageSize = 20) =>
    request<PageResult<unknown>>({ url: `/v1/user/followers/${userId}`, params: { page, pageSize } }),
  getFollowCount: (userId: string) =>
    request<{ followingCount: number; followerCount: number }>({ url: `/v1/user/follow-count/${userId}` }),
  // === 校友认证 ===
  submitVerification: (data: { stuNum: string; realName: string; idCardUrl?: string; email?: string; sex?: number | string }) =>
    request<void>({ url: '/v1/user/verification', method: 'POST', data }),
  getVerification: () =>
    request<Record<string, unknown>>({ url: '/v1/user/verification' }),
  checkVerified: () =>
    request<boolean>({ url: '/v1/user/verification/check' }),
  // === 会员 ===
  getMyVip: () =>
    request<{ id: string; vipType: number; state: number; expireTime?: string } | null>({ url: '/v1/user/vip' }),
  activateVip: (vipType: number, orderNum: string) =>
    request<void>({ url: '/v1/user/vip/activate', method: 'POST', data: { vipType, orderNum } }),
  checkVip: () =>
    request<boolean>({ url: '/v1/user/vip/check' }),
  // === 其他 ===
  setHomepageView: (visible: number) =>
    request<void>({ url: '/v1/user/homepage-view', method: 'PUT', data: { visible } }),
  setBanFollow: (state: number) =>
    request<void>({ url: '/v1/user/ban-follow', method: 'PUT', data: { state } }),
  logout: () =>
    request<void>({ url: '/v1/user/logout', method: 'POST' }),
  getMyPlates: () =>
    request<unknown[]>({ url: '/v1/plate/my-plates' }), // Plate结构待定义PlateVO
  // === 等级/成长体系 ===
  getMyLevel: () =>
    request<{ level: number; title: string; icon: string; currentScore: number; levelMinScore: number; nextLevelScore: number; progressPercent: number; nextLevelNeeded: number; maxLevel: boolean }>({ url: '/v1/user/level' }),
  // === K1: 成就徽章 & 数据统计 ===
  getAchievements: () =>
    request<Array<{ id: string; name: string; icon: string; desc: string; unlocked: boolean; category: string }>>({ url: '/v1/user/achievements' }),
  getStats: () =>
    request<{ scores: number; level: number; levelTitle: string; levelIcon: string; progressPercent: number; nextLevelNeeded: number; postCount: number; followingCount: number; fansCount: number; homepageView: number }>({ url: '/v1/user/stats' }),
  // Z1: 签到
  checkIn: () =>
    request<{ points: number; streak: number }>({ url: '/v1/user/checkin', method: 'POST' }),
  getCheckinStatus: () =>
    request<{ streak: number; checkedToday: boolean; weekChecked: boolean[]; monthCount: number }>({ url: '/v1/user/checkin/status' }),
}
