/** Errand API (ErrandController - 8端点) */
import { request, type PageResult } from './core'
import type { ErrandVO } from '@feige/shared-types'

export type { ErrandVO }

/**
 * 发布成功返回的订单实体 — 对齐后端 CommonResult<ErrandOrder>（主键字段为 id）
 * 支付闭环依赖: id 作为 paymentApi.create 的 bizId；金额以后端 orderCost 为准
 */
export interface ErrandPublishResult {
  id: string
  orderTitle?: string
  orderCost?: number
  orderState?: number
  orderPayNumber?: string | null
}

/** 跑腿订单评价 — 对齐后端 ErrandRating 实体（P1-1: 发布者评骑手） */
export interface ErrandRatingVO {
  id: string
  orderId: string
  /** 评价人ID（发布者） */
  raterId: string
  /** 被评价人ID（骑手） */
  rateeId: string
  /** 评分 1-5 星 */
  score: number
  /** 评价标签（JSON数组字符串，如 '["速度快","态度好"]'） */
  tags?: string | null
  content?: string | null
  createTime?: string
}

/** 大厅排序白名单 — 对齐后端 ErrandOrderService SORT_* 常量，其他值后端回退最新 */
export type HallSort = 'latest' | 'price_desc' | 'price_asc'

export const errandApi = {
  publish: (data: Record<string, string | number | boolean | null>) =>
    request<ErrandPublishResult>({ url: '/v1/errand/publish', method: 'POST', data }),
  list: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<ErrandVO>>({ url: '/v1/errand/list', params }),
  detail: (id: string) =>
    request<ErrandVO>({ url: `/v1/errand/${id}` }),
  accept: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/accept`, method: 'POST' }),
  finish: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/finish`, method: 'POST' }),
  cancel: (id: string) =>
    request<void>({ url: `/v1/errand/${id}/cancel`, method: 'POST' }),
  myOrders: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/errand/my', params }),
  appeal: (id: string, reason: string) =>
    request<void>({ url: `/v1/errand/${id}/appeal`, method: 'POST', params: { reason } }),
  // ===== P1-1: 评价（复用既有 rateErrand 服务校验：仅发布者可评 FINISHED 订单的骑手）=====
  rate: (id: string, data: { score: number; tags?: string; content?: string }) =>
    request<ErrandRatingVO>({ url: `/v1/errand/${id}/rate`, method: 'POST', data }),
  ratings: (id: string) =>
    request<ErrandRatingVO[]>({ url: `/v1/errand/${id}/ratings` }),
}
