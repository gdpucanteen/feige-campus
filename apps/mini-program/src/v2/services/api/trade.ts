/**
 * V2 交易接口（小程序端）：二手商品/订单 + 跑腿订单 + 骑手档案。
 *
 * 状态机动作端点即使没有请求体也必须带 Idempotency-Key：
 * 重复提交由服务端按 key 去重，而不是靠前端禁用按钮（弱网下按钮根本禁不住）。
 */
import { apiClient, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
export type SecondhandListing = Schemas['SecondhandListing']
export type SecondhandOrder = Schemas['SecondhandOrder']
/** 支付意图视图：POST /secondhand/orders/{id}/pay 返回 PaymentOrder（契约无独立 Payment schema）。 */
export type PaymentOrder = Schemas['PaymentOrder']
export type ErrandOrder = Schemas['ErrandOrder']
export type RiderProfile = Schemas['RiderProfile']
export type RiderEligibility = Schemas['RiderEligibility']

export const TRADE_PATHS = {
  listings: '/api/v2/secondhand/listings',
  listing: (id: string) => `/api/v2/secondhand/listings/${id}`,
  secondhandOrders: '/api/v2/secondhand/orders',
  secondhandOrder: (id: string) => `/api/v2/secondhand/orders/${id}`,
  ship: (id: string) => `/api/v2/secondhand/orders/${id}/ship`,
  confirm: (id: string) => `/api/v2/secondhand/orders/${id}/confirm`,
  orderRefund: (id: string) => `/api/v2/secondhand/orders/${id}/refund`,
  orderComplete: (id: string) => `/api/v2/secondhand/orders/${id}/complete`,
  secondhandOrderPay: (id: string) => `/api/v2/secondhand/orders/${id}/pay`,
  arbitration: (id: string) => `/api/v2/secondhand/orders/${id}/arbitration`,
  pay: (id: string) => `/api/v2/secondhand/orders/${id}/pay`,
  errandOrders: '/api/v2/errand/orders',
  openErrandOrders: '/api/v2/errand/orders/open',
  errandOpenOrders: '/api/v2/errand/orders/open',
  errandAccept: (id: string) => `/api/v2/errand/orders/${id}/accept`,
  errandPickup: (id: string) => `/api/v2/errand/orders/${id}/pickup`,
  errandDeliver: (id: string) => `/api/v2/errand/orders/${id}/deliver`,
  errandComplete: (id: string) => `/api/v2/errand/orders/${id}/complete`,
  errandCancel: (id: string) => `/api/v2/errand/orders/${id}/cancel`,
  riderProfile: '/api/v2/errand/riders/me',
  riderEligibility: '/api/v2/errand/riders/me/eligibility',
} as const

// ---------- 二手 ----------

/**
 * 校内在售商品列表（服务端按 token 租户过滤本校，只回 ON_SALE 且未软删）。
 * 契约类型是 SecondhandListing（无独立 Listing schema），响应为 SecondhandListingListResponse 游标分页；
 * keyword 按标题子串匹配，超过 64 字符服务端 400。
 */
export function listListings(query: { cursor?: string; limit?: number; keyword?: string } = {}): Promise<CursorPage<SecondhandListing>> {
  return apiClient.page<SecondhandListing>(TRADE_PATHS.listings, query as QueryParams)
}

export function listingsPager(query: { cursor?: string; limit?: number; keyword?: string } = {}): CursorPager<SecondhandListing> {
  return apiClient.pager<SecondhandListing>(TRADE_PATHS.listings, query as QueryParams)
}

export function listSecondhandOrders(query: { cursor?: string; limit?: number; role?: 'BUYER' | 'SELLER'; state?: Schemas['SecondhandOrderState'] } = {}): Promise<CursorPage<SecondhandOrder>> {
  return apiClient.page<SecondhandOrder>(TRADE_PATHS.secondhandOrders, query as QueryParams)
}

export function secondhandOrdersPager(query: { cursor?: string; limit?: number; role?: 'BUYER' | 'SELLER'; state?: Schemas['SecondhandOrderState'] } = {}): CursorPager<SecondhandOrder> {
  return apiClient.pager<SecondhandOrder>(TRADE_PATHS.secondhandOrders, query as QueryParams)
}

export function createListing(body: Schemas['SecondhandListingCreateRequest'], options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.post<SecondhandListing>(TRADE_PATHS.listings, body, options)
}

export function getListing(listingId: string, options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.get<SecondhandListing>(TRADE_PATHS.listing(listingId), undefined, options)
}

export function createSecondhandOrder(body: Schemas['SecondhandOrderCreateRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  // 下单是资金相关写操作：不允许静默重试换新 key，失败即反馈给用户
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.secondhandOrders, body, { skipRetry: true, ...options })
}

/**
 * 买家为 AWAITING_PAYMENT 订单创建支付意图（POST /secondhand/orders/{id}/pay，契约 201 = PaymentOrder）。
 * 支付渠道未装配时服务端 503 CAPABILITY_NOT_CONFIGURED（fail-closed，绝不伪装成功）；
 * Idempotency-Key 必填且不允许静默重试换新 key——重复发起由服务端按 key 去重。
 */
export function paySecondhandOrder(orderId: string, options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.post<PaymentOrder>(TRADE_PATHS.secondhandOrderPay(orderId), undefined, { skipRetry: true, ...options })
}

export function getSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.get<SecondhandOrder>(TRADE_PATHS.secondhandOrder(orderId), undefined, options)
}

export function shipSecondhandOrder(orderId: string, body: Schemas['SecondhandShipRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.ship(orderId), body, options)
}

export function confirmSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.confirm(orderId), undefined, options)
}

export function requestSecondhandRefund(orderId: string, body: Schemas['SecondhandRefundRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderRefund(orderId), body, { skipRetry: true, ...options })
}

export function completeSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderComplete(orderId), undefined, options)
}

export function openSecondhandArbitration(orderId: string, body: Schemas['ArbitrationRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.arbitration(orderId), body, options)
}

// ---------- 跑腿 ----------

export function errandOrdersPager(query: { cursor?: string; limit?: number; role?: 'PUBLISHER' | 'RIDER'; state?: Schemas['ErrandOrderState'] } = {}): CursorPager<ErrandOrder> {
  return apiClient.pager<ErrandOrder>(TRADE_PATHS.errandOrders, query as QueryParams)
}

export function listErrandOrders(query: { cursor?: string; limit?: number; role?: 'PUBLISHER' | 'RIDER'; state?: Schemas['ErrandOrderState'] } = {}): Promise<CursorPage<ErrandOrder>> {
  return apiClient.page<ErrandOrder>(TRADE_PATHS.errandOrders, query as QueryParams)
}

/**
 * 骑手接单广场（GET /errand/orders/open）：本校 state=OPEN（已支付且尚无骑手）的待接单池，
 * 游标分页，items 复用 ErrandOrder 视图；任何登录用户可读，接单资格在 accept 时裁决。
 */
export function listOpenErrandOrders(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<ErrandOrder>> {
  return apiClient.page<ErrandOrder>(TRADE_PATHS.errandOpenOrders, query as QueryParams)
}

export function openErrandOrdersPager(query: { cursor?: string; limit?: number } = {}): CursorPager<ErrandOrder> {
  return apiClient.pager<ErrandOrder>(TRADE_PATHS.errandOpenOrders, query as QueryParams)
}

/** 抢单：并发下单由服务端 CAS 裁决，客户端只按同一幂等键重试可重试错误。 */
export function acceptErrandOrder(orderId: string, options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandAccept(orderId), undefined, options)
}

export function pickupErrandOrder(orderId: string, body: Schemas['ErrandPickupRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandPickup(orderId), body, options)
}

export function deliverErrandOrder(orderId: string, body: Schemas['ErrandDeliverRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandDeliver(orderId), body, options)
}

export function completeErrandOrder(orderId: string, options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandComplete(orderId), undefined, options)
}

export function cancelErrandOrder(orderId: string, body: Schemas['OrderCancelRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandCancel(orderId), body, options)
}

export function getMyRiderProfile(options?: RequestOptions): Promise<RiderProfile> {
  return apiClient.get<RiderProfile>(TRADE_PATHS.riderProfile, undefined, options)
}

export function updateMyRiderProfile(body: Schemas['RiderProfileUpdateRequest'], options?: RequestOptions): Promise<RiderProfile> {
  return apiClient.put<RiderProfile>(TRADE_PATHS.riderProfile, body, options)
}

export function getMyRiderEligibility(options?: RequestOptions): Promise<RiderEligibility> {
  return apiClient.get<RiderEligibility>(TRADE_PATHS.riderEligibility, undefined, options)
}

export function submitMyRiderEligibility(body: Schemas['RiderEligibilitySubmitRequest'], options?: RequestOptions): Promise<RiderEligibility> {
  return apiClient.put<RiderEligibility>(TRADE_PATHS.riderEligibility, body, options)
}
