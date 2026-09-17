/** Comment API (CommentController - 5端点) */
import { request, type PageResult } from './core'

export const commentApi = {
  publish: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/comment/publish', method: 'POST', data }),
  getMain: (contentId: string, page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: `/v1/comment/main/${contentId}`, params: { page, pageSize } }),
  getChild: (commentId: string) =>
    request<unknown[]>({ url: `/v1/comment/child/${commentId}` }),
  like: (commentId: string, isLike = true) =>
    request<void>({ url: `/v1/comment/${commentId}/like`, method: 'POST', params: { isLike } }),
  delete: (commentId: string) =>
    request<void>({ url: `/v1/comment/${commentId}`, method: 'DELETE' }),
}
