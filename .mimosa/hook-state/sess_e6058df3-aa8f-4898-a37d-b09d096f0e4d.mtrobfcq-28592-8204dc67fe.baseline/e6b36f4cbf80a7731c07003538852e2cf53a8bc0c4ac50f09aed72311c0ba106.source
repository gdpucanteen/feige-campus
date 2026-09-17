/** Chat API (ChatController - 5端点) */
import { request, type PageResult } from './core'

export const chatApi = {
  send: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/chat/send', method: 'POST', data }),
  messages: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/chat/messages', params }),
  markRead: (chaterId: string) =>
    request<void>({ url: '/v1/chat/read', method: 'POST', params: { chaterId } }),
  list: () =>
    request<unknown[]>({ url: '/v1/chat/list' }),
  delete: (chaterId: string, chatType?: string, orderId?: string) =>
    request<void>({ url: '/v1/chat/delete', method: 'DELETE', params: { chaterId, chatType, orderId } }),
  // AF1: 消息撤回
  recallMessage: (messageId: string) =>
    request<void>({ url: '/v1/chat/recall', method: 'POST', params: { messageId } }),
}
