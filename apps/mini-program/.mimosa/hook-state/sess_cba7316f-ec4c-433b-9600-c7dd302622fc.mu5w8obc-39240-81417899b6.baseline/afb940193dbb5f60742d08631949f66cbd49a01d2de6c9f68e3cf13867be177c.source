/** User API (用户体系 - 8端点) */
import { request, type PageResult } from './core'
import type { UserVO, AuthResult, PlateVO } from '@feige/shared-types'

export type { UserVO, AuthResult, PlateVO }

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
  // === 校友认证 ===
  submitVerification: (data: { stuNum: string; realName: string; idCardUrl?: string; email?: string; sex?: number | string }) =>
    request<void>({ url: '/v1/user/verification', method: 'POST', data }),
  getVerification: () =>
    request<Record<string, unknown>>({ url: '/v1/user/verification' }),
  // === 其他 ===
  // 注: 登出统一走 authApi.logout（POST /v1/auth/logout），
  // 此处曾长期存在指向不存在端点的 userApi.logout，已于 V57 对账清理。
  setHomepageView: (visible: number) =>
    request<void>({ url: '/v1/user/homepage-view', method: 'PUT', data: { visible } }),
  setBanFollow: (state: number) =>
    request<void>({ url: '/v1/user/ban-follow', method: 'PUT', data: { state } }),
  getMyPlates: () =>
    request<PlateVO[]>({ url: '/v1/plate/my-plates' }),
  // Z1: 签到
  checkIn: () =>
    request<{ points: number; streak: number }>({ url: '/v1/user/checkin', method: 'POST' }),
  getCheckinStatus: () =>
    request<{ streak: number; checkedToday: boolean; weekChecked: boolean[]; monthCount: number }>({ url: '/v1/user/checkin/status' }),
}
