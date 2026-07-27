/** User API (用户体系 - 9端点) */
import { request, type PageResult } from './core'
import type { UserVO, AuthResult } from '@feige/shared-types'

export type { UserVO, AuthResult }

export const userApi = {
  // === 资料 ===
  getMyProfile: () =>
    request<UserVO>({ url: '/v1/user/me' }),
  getProfile: (userId: string) =>
    request<UserVO>({ url: `/v1/user/profile/${userId}` }),
  updateProfile: (data: Record<string, unknown>) =>
    request({ url: '/v1/user/profile', method: 'PUT', data }),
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
    request({ url: '/v1/user/verification', method: 'POST', data }),
  getVerification: () =>
    request<unknown>({ url: '/v1/user/verification' }), // 认证状态结构复杂，待定义VerificationVO
  checkVerified: () =>
    request<boolean>({ url: '/v1/user/verification/check' }),
  // === 会员 ===
  getMyVip: () =>
    request<unknown>({ url: '/v1/user/vip' }), // Vip结构待定义VipVO
  activateVip: (vipType: number, orderNum: string) =>
    request({ url: '/v1/user/vip/activate', method: 'POST', data: { vipType, orderNum } }),
  checkVip: () =>
    request<boolean>({ url: '/v1/user/vip/check' }),
  // === 其他 ===
  setHomepageView: (visible: number) =>
    request<void>({ url: '/v1/user/homepage-view', method: 'PUT', data: { visible } }),
  setBanFollow: (state: number) =>
    request<void>({ url: '/v1/user/ban-follow', method: 'PUT', data: { state } }),
  logout: () =>
    request<void>({ url: '/v1/user/logout', method: 'POST' }),
  getMyPosts: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/content/my-posts', params }),
  getMyPlates: () =>
    request<unknown[]>({ url: '/v1/plate/my-plates' }), // Plate结构待定义PlateVO
}
