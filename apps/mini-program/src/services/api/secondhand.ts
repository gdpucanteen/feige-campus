/** Secondhand API (SecondhandController - 6端点) + SecondHand Chat API (SecondHandChatController - 4端点) */
import { request, type PageResult } from './core'
import type { SecondhandVO } from '@feige/shared-types'

export type { SecondhandVO }

export const secondhandApi = {
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/secondhand', params }),
  detail: (id: string) =>
    request<SecondhandVO>({ url: `/v1/secondhand/${id}` }),
  publish: (data: Record<string, unknown>) =>
    request({ url: '/v1/secondhand', method: 'POST', data }),
  updateStatus: (id: string, status: number) =>
    request<void>({ url: `/v1/secondhand/${id}/status`, method: 'PUT', params: { status } }),
  my: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/secondhand/my', params }),
  categories: () =>
    request<unknown[]>({ url: '/v1/secondhand/categories' }),
}

export const secondhandChatApi = {
  send: (data: Record<string, unknown>) =>
    request({ url: '/v1/secondhand-chat/send', method: 'POST', data }),
  list: (chaterId?: string) =>
    request<unknown[]>({ url: '/v1/secondhand-chat/list', params: chaterId ? { chaterId } : undefined }),
  markRead: (chatId: string) =>
    request<void>({ url: `/v1/secondhand-chat/read/${chatId}`, method: 'PUT' }),
  unread: () =>
    request<number>({ url: '/v1/secondhand-chat/unread' }),
}
