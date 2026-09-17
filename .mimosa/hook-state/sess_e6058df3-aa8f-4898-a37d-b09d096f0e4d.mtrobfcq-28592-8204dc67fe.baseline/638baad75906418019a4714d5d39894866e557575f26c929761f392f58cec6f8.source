/** Remind API (RemindController - 3端点) */
import { request, type PageResult } from './core'

export const remindApi = {
  page: (page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/remind/page', params: { page, pageSize } }),
  pageByType: (type: number, page = 1, pageSize = 10) =>
    request<PageResult<unknown>>({ url: '/v1/remind/type', params: { type, page, pageSize } }),
  markRead: (id: string) =>
    request<void>({ url: '/v1/remind/read', method: 'POST', params: { remindId: id } }),
  markAllRead: () =>
    request<void>({ url: '/v1/remind/read-all', method: 'POST' }),
  unread: () =>
    request<number>({ url: '/v1/remind/unread' }),
  delete: (id: string) =>
    request<void>({ url: `/v1/remind/${id}`, method: 'DELETE' }),
}
