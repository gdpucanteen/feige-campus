/** Chat API (ChatController - 5端点) */
import { request, type PageResult } from './core'

export const chatApi = {
  send: (data: Record<string, unknown>) =>
    request<void>({ url: '/v1/chat/send', method: 'POST', data }),
  // 收尾A修复: 后端 ChatController.messages 的 @RequestParam 名为 chatterId（非 chaterId）。
  // 历史调用方仍以 chaterId 传参，此处统一归一化，保证线上请求始终携带 chatterId。
  messages: (params: Record<string, string | number | boolean | undefined>) => {
    const normalized: Record<string, string | number | boolean | undefined> = { ...params }
    if (normalized.chaterId !== undefined && normalized.chatterId === undefined) {
      normalized.chatterId = normalized.chaterId
    }
    delete normalized.chaterId
    return request<PageResult<unknown>>({ url: '/v1/chat/messages', params: normalized })
  },
  // 收尾A修复: 后端 markAsRead 的 @RequestParam 名为 chatterId
  markRead: (chatterId: string) =>
    request<void>({ url: '/v1/chat/read', method: 'POST', params: { chatterId } }),
  list: () =>
    request<unknown[]>({ url: '/v1/chat/list' }),
  delete: (chatterId: string, chatType?: string, orderId?: string) =>
    request<void>({ url: '/v1/chat/delete', method: 'DELETE', params: { chatterId, chatType, orderId } }),
  // AF1: 消息撤回
  recallMessage: (messageId: string) =>
    request<void>({ url: '/v1/chat/recall', method: 'POST', params: { messageId } }),
}
