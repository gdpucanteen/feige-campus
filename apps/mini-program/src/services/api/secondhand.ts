/**
 * Secondhand API (SecondhandController - 7端点) + SecondHand Chat API (SecondHandChatController - 4端点)
 *
 * T5.1/T5.2 修复: 新增 createOrder 接口，金额/orderNum 全部由服务端产出，客户端仅传 itemId
 * 契约: POST /v1/secondhand/order { itemId } → { orderNum, amount, title, itemId }
 */
import { request, type PageResult } from './core'
import type { SecondhandVO } from '@feige/shared-types'

export type { SecondhandVO }

/** 二手下单响应 — 对齐后端 Secondhand 实体字段 */
export interface SecondhandOrderResult {
  id: string
  /** 支付订单号（下单后才有值） */
  orderPayNumber?: string
  orderCost: number
  orderTitle: string
  orderState: number
  orderImg?: string
  orderKind?: string
  orderContent?: string
  orderContact?: string
}

/** 二手商品发布参数 */
export interface SecondhandPublishParams {
  orderTitle: string
  orderContent: string
  orderCost: number | string
  orderKind?: string
  orderContact?: string
  orderImg?: string
  schoolId?: number
}

/** 二手聊天发送参数 */
export interface SecondhandChatSendParams {
  chaterId: string
  messageContent: string
}

export const secondhandApi = {
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand', params }),
  detail: (id: string) =>
    request<SecondhandOrderResult>({ url: `/v1/secondhand/${id}` }),
  publish: (data: SecondhandPublishParams) =>
    request<void>({ url: '/v1/secondhand', method: 'POST', data }),
  updateStatus: (id: string, status: number) =>
    request<void>({ url: `/v1/secondhand/${id}/status`, method: 'PUT', params: { status } }),
  my: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/secondhand/my', params }),
  categories: () =>
    request<unknown[]>({ url: '/v1/secondhand/categories' }),
  /** T5.1: 创建二手订单 — 仅传 itemId，金额/订单号由服务端产出 */
  createOrder: (itemId: string) =>
    request<SecondhandOrderResult>({ url: '/v1/secondhand/order', method: 'POST', data: { itemId } }),
}

export const secondhandChatApi = {
  send: (data: SecondhandChatSendParams) =>
    request<void>({ url: '/v1/secondhand-chat/send', method: 'POST', data }),
  list: (chaterId?: string) =>
    request<unknown[]>({ url: '/v1/secondhand-chat/list', params: chaterId ? { chaterId } : undefined }),
  markRead: (chatId: string) =>
    request<void>({ url: `/v1/secondhand-chat/read/${chatId}`, method: 'PUT' }),
  unread: () =>
    request<number>({ url: '/v1/secondhand-chat/unread' }),
}
