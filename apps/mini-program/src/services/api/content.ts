/** Content API (ContentController - 14端点) */
import { request, type PageResult } from './core'
import type { ContentVO, CommentVO } from '@feige/shared-types'

export type { ContentVO, CommentVO }

export const contentApi = {
  getHome: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<ContentVO>>({ url: '/v1/content/home', params }),
  getDetail: (contentId: string, userId?: string) =>
    request<ContentVO>({ url: `/v1/content/${contentId}`, params: userId ? { userId } : undefined }),
  publish: (data: Record<string, unknown>) =>
    request({ url: '/v1/content/publish', method: 'POST', data }),
  like: (contentId: string) =>
    request<void>({ url: `/v1/content/${contentId}/like`, method: 'POST' }),
  // 修复Bug#56: 添加收藏API
  collect: (contentId: string) =>
    request<boolean>({ url: `/v1/content/${contentId}/collect`, method: 'POST' }),
  // 修复Bug#57: 添加点赞状态检查API
  checkLike: (contentId: string) =>
    request<boolean>({ url: '/v1/admire/check', params: { targetId: contentId, isContent: 1 } }),
  // 修复Bug#57: 添加收藏状态检查API（复用admire check）
  checkCollect: (contentId: string) =>
    request<boolean>({ url: '/v1/admire/check', params: { targetId: contentId, isContent: 1 } }),
  search: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/content/search', params }),
  getUserContents: (userId: string, params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: `/v1/content/user/${userId}`, params }),
  delete: (contentId: string) =>
    request<void>({ url: `/v1/content/${contentId}`, method: 'DELETE' }),
  getHistory: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/content/history', params }),
  getSchools: (appId?: string) =>
    request<unknown[]>({ url: '/v1/content/schools', params: appId ? { appId } : undefined }),
  searchSchool: (appId: string, keyword: string) =>
    request<unknown[]>({ url: '/v1/content/schools/search', params: { appId, keyword } }),
  getPlates: (schoolId: number, cateId = 0) =>
    request<unknown[]>({ url: '/v1/content/plates', params: { schoolId, cateId } }),
  getPlateInfo: (plateId: string, userId?: string) =>
    request<unknown>({ url: `/v1/content/plates/${plateId}`, params: userId ? { userId } : undefined }),
  toggleJoinPlate: (plateId: string) =>
    request<boolean>({ url: `/v1/content/plates/${plateId}/join`, method: 'POST' }),
  // 兼性别名
  detail: (contentId: number, userId?: string) =>
    request<unknown>({ url: `/v1/content/${contentId}`, params: userId ? { userId } : undefined }),
  comments: (contentId: number, params?: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: `/v1/comment/main/${contentId}`, params }),
  comment: (contentId: number, data: Record<string, unknown>) =>
    request({ url: '/v1/comment/publish', method: 'POST', data: { ...data, contentId } }),
  likeComment: (commentId: string) =>
    request<void>({ url: `/v1/comment/${commentId}/like`, method: 'POST', params: { isLike: true } }),
}
