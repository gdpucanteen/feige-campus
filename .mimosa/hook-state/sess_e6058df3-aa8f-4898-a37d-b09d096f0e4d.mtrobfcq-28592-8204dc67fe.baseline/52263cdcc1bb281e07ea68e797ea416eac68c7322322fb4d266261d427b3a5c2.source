/** Search API (SearchController - 5端点) */
import { request, type PageResult } from './core'

export const searchApi = {
  content: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/search/content', params }),
  userContent: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/search/user-content', params }),
  history: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/search/history', params }),
  suggest: (keyword: string) =>
    request<string[]>({ url: '/v1/search/suggest', params: { prefix: keyword } }),
  hotKeywords: (schoolId?: number) =>
    request<string[]>({ url: '/v1/search/hot-keywords', params: schoolId ? { schoolId } : undefined }),
  /** P1-3: 按昵称搜人（脱敏公开字段） */
  user: (keyword: string) =>
    request<Array<{ userId: string; nickName?: string; headimgUrl?: string; scores?: number }>>({ url: '/v1/search/user', params: { keyword } }),
}
