/** Common API (CommonApiController - 3端点) */
import { request, type PageResult } from './core'

export const commonApi = {
  unreadCount: () =>
    request<{ remind: number; chat: number; secondhand: number; offlinePending: number; total: number }>({
      url: '/v1/common/unread-count',
    }),
  hotContents: (schoolId?: number, limit?: number) =>
    request<unknown[]>({ url: '/v1/common/hot', params: { schoolId, limit } }),
  getConfig: (schoolId: number, configType: string) =>
    request<Record<string, string>>({ url: '/v1/common/config', params: { schoolId, configType } }),
  detail: (contentId: number, userId?: string) =>
    request<Record<string, unknown>>({ url: `/v1/content/${contentId}`, params: userId ? { userId } : undefined }),
  comments: (contentId: number, params?: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: `/v1/comment/main/${contentId}`, params }),
  comment: (contentId: number, data: Record<string, unknown>) =>
    request<void>({ url: '/v1/comment/publish', method: 'POST', data: { ...data, contentId } }),
}
