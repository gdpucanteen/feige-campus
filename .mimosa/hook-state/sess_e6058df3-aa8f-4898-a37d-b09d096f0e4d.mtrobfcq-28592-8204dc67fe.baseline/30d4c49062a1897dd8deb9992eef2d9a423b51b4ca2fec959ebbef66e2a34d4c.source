/** Content API (ContentController - 14端点) */
import { request, type PageResult } from './core'
import type { ContentVO, CommentVO } from '@feige/shared-types'

export type { ContentVO, CommentVO }

/** 内容发布参数 — 兼容多种调用场景，字段名与后端 ContentController 契约对齐 */
export interface ContentPublishParams {
  title?: string
  contentText?: string
  content?: string
  contentUrl?: string
  imageUrls?: string[]
  plateId?: string
  schoolId?: number
  contentType?: number
  visibleRange?: number
  topicTags?: string
  isCrossSchool?: boolean
  imgs?: string
  video?: string
  isAnonymous?: boolean // P2-14: 匿名发布
  mediaUrls?: string
  mediaType?: number
}

export const contentApi = {
  getHome: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<ContentVO>>({ url: '/v1/content/home', params }),
  getDetail: (contentId: string, userId?: string) =>
    request<ContentVO>({ url: `/v1/content/${contentId}`, params: userId ? { userId } : undefined }),
  publish: (data: ContentPublishParams) =>
    request<{ contentId?: string; id?: string }>({ url: '/v1/content/publish', method: 'POST', data }),
  like: (contentId: string) =>
    request<void>({ url: `/v1/content/${contentId}/like`, method: 'POST' }),
  // 修复Bug#56: 添加收藏API
  collect: (contentId: string) =>
    request<boolean>({ url: `/v1/content/${contentId}/collect`, method: 'POST' }),
  // 修复Bug#57: 添加点赞状态检查API
  checkLike: (contentId: string) =>
    request<boolean>({ url: '/v1/admire/check', params: { targetId: contentId, isContent: 1 } }),
  // B2修复: 收藏状态检查使用专用端点，与点赞状态完全分离
  checkCollect: (contentId: string) =>
    request<boolean>({ url: `/v1/content/${contentId}/check-collect` }),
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
    request<Record<string, unknown>>({ url: `/v1/content/plates/${plateId}`, params: userId ? { userId } : undefined }),
  toggleJoinPlate: (plateId: string) =>
    request<boolean>({ url: `/v1/content/plates/${plateId}/join`, method: 'POST' }),
  // 兼容别名已移除(F1优化): detail → 请使用 getDetail
  // comments/comment/likeComment 保留，因为部分页面直接通过 contentApi 调用评论功能
  comments: (contentId: string, params?: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<CommentVO>>({ url: `/v1/comment/main/${contentId}`, params }),
  comment: (contentId: string, data: { text?: string; content?: string; parentId?: string; images?: string[] }) =>
    request<void>({ url: '/v1/comment/publish', method: 'POST', data: { ...data, contentId } }),
  likeComment: (commentId: string) =>
    request<void>({ url: `/v1/comment/${commentId}/like`, method: 'POST', params: { isLike: true } }),
  // BUG-P2-5: 话题/标签系统
  searchByTopic: (tag: string, page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/content/topic', params: { tag, page, pageSize } }),
  getHotTopics: (limit = 10) =>
    request<string[]>({ url: '/v1/content/hot-topics', params: { limit } }),
  getMyCollects: (page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/content/my-collects', params: { page, pageSize } }),
  getMyLikes: (page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/content/my-likes', params: { page, pageSize } }),
  // P1-6: 获取置顶帖列表
  getTopContents: (plateId?: string) =>
    request<ContentVO[]>({ url: '/v1/content/top', params: plateId ? { plateId } : undefined, skipCache: true }),
  // P2-16: 版主操作
  checkModerator: (contentId: string) =>
    request<boolean>({ url: `/v1/content/${contentId}/moderator-check` }),
  moderateDelete: (contentId: string) =>
    request<void>({ url: `/v1/content/${contentId}/moderate-delete`, method: 'DELETE' }),
  moderateToggleTop: (contentId: string, isTop: boolean) =>
    request<void>({ url: `/v1/content/${contentId}/moderate-top`, method: 'PUT', params: { isTop } }),
  moderateToggleSpecial: (contentId: string, isSpecial: boolean) =>
    request<void>({ url: `/v1/content/${contentId}/moderate-special`, method: 'PUT', params: { isSpecial } }),
  moderateFold: (contentId: string, reason?: string) =>
    request<void>({ url: `/v1/content/${contentId}/moderate-fold`, method: 'PUT', params: reason ? { reason } : undefined }),
  // P3-19: 转发帖子
  forward: (contentId: string, comment?: string) =>
    request<{ contentId?: string }>({ url: `/v1/content/${contentId}/forward`, method: 'POST', params: comment ? { comment } : undefined }),
  // P3-20: 已解决标记
  markSolved: (contentId: string, solved = true) =>
    request<void>({ url: `/v1/content/${contentId}/solved`, method: 'PUT', params: { solved } }),
  getSolvedContents: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/content/solved', params }),
  // P3-21: 话题深度运营
  getTopicDetail: (topicId: string) =>
    request<Record<string, unknown>>({ url: `/v1/content/topics/${topicId}` }),
  getTopicByName: (name: string) =>
    request<Record<string, unknown>>({ url: '/v1/content/topics/by-name', params: { name } }),
  toggleSubscribeTopic: (topicId: string) =>
    request<boolean>({ url: `/v1/content/topics/${topicId}/subscribe`, method: 'POST' }),
  isTopicSubscribed: (topicId: string) =>
    request<boolean>({ url: `/v1/content/topics/${topicId}/subscribed` }),
  getHotTopicsV2: (limit = 10) =>
    request<unknown[]>({ url: '/v1/content/topics/hot', params: { limit } }),
  getOfficialTopics: () =>
    request<unknown[]>({ url: '/v1/content/topics/official' }),
  getMySubscribedTopics: () =>
    request<unknown[]>({ url: '/v1/content/topics/my-subscriptions' }),
}
