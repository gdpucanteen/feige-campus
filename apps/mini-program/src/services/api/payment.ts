/**
 * Payment API (PaymentController)
 *
 * T5.2 修复: 对齐后端统一支付入口 POST /v1/payment/create
 * T2.2: 虚拟商品（vip/ai_token/admire）自动路由到虚拟支付合规通道
 * 后端契约: { appId, bizType, bizId, amount?, description? } → PaymentResult | VirtualPaymentResult
 *  - SECONDHAND 类型: amount 由服务端从商品表查询，客户端不传
 *  - RECHARGE/ADMIRE 类型: 客户端传 amount，服务端校验
 *  - ADMIRE/VIP/AI_TOKEN 类型: 服务端自动路由到虚拟支付合规通道
 */
import { request } from './core'
import type { PaymentOrderVO } from '@feige/shared-types'

export type { PaymentOrderVO }

/** 微信支付参数 — 对齐后端 PaymentResult record */
export interface WxPayParams {
  timeStamp: string
  nonceStr: string
  /** 后端字段名为 pkg（Java record 组件名） */
  pkg: string
  signType: 'RSA' | 'HMAC-SHA256' | 'MD5'
  paySign: string
  /** 后端生成的订单号 */
  payNumber: string
}

/** T2.2: 虚拟支付参数 — 对齐后端 VirtualPaymentResult record */
export interface VirtualPayParams {
  timeStamp: string
  nonceStr: string
  pkg: string
  signType: string
  paySign: string
  payNumber: string
  /** 支付通道标识: "virtual" */
  channel: string
  /** 虚拟支付金额（1元=10分） */
  virtualAmount: number
  /** 业务类型 */
  bizType: string
}

/** 统一支付返回类型（可能是普通支付或虚拟支付） */
export type UnifiedPayResult = WxPayParams | VirtualPayParams

/** 支付业务类型（ERRAND: 跑腿订单，bizId=订单id，金额服务端按订单费用取） */
export type PaymentBizType = 'SECONDHAND' | 'RECHARGE' | 'ADMIRE' | 'TASK_ORDER' | 'VIP' | 'AI_TOKEN' | 'SIGNUP' | 'ERRAND'

/**
 * 收尾B修复: 支付状态常量 — 对齐后端 PayState 枚举
 * (server/feige-common/src/main/java/com/feige/common/enums/PayState.java)
 * 注意: 后端无 code=2 的状态，调用方判断"已支付"必须使用 PAY_STATE.PAID (1)
 */
export const PAY_STATE = {
  /** 待支付 */
  PENDING: 0,
  /** 已支付 */
  PAID: 1,
  /** 退款中 */
  REFUNDING: 3,
  /** 已退款 */
  REFUNDED: 4,
  /** 已提现 */
  TRANSFERRED: 5,
} as const

/** 统一创建支付请求 */
export interface CreatePaymentParams {
  appId: string
  bizType: PaymentBizType
  bizId?: string
  /** 仅 RECHARGE/ADMIRE 等用户指定金额类型使用 */
  amount?: number
  description?: string
}

/** T2.2: 判断返回结果是否为虚拟支付结果 */
export function isVirtualPayResult(result: unknown): result is VirtualPayParams {
  return (
    typeof result === 'object' &&
    result !== null &&
    'channel' in result &&
    (result as VirtualPayParams).channel === 'virtual'
  )
}

export const paymentApi = {
  /**
   * 统一创建支付入口 — 对齐后端 POST /v1/payment/create
   * 金额服务端为准: SECONDHAND 从商品表查询，RECHARGE/ADMIRE 用户指定(服务端校验)
   * T2.2: 虚拟商品(vip/ai_token/admire)自动路由到虚拟支付合规通道
   */
  create: (params: CreatePaymentParams) =>
    request<UnifiedPayResult>({ url: '/v1/payment/create', method: 'POST', data: { ...params } }),

  /**
   * T5.2: 二手支付快捷方法 — bizType=SECONDHAND，仅传 bizId(=secondHandId)
   * 金额/订单号由服务端按商品价产出，客户端不可篡改
   */
  paymentForSecondHand: (secondHandId: string, appId = '') =>
    request<WxPayParams>({
      url: '/v1/payment/create',
      method: 'POST',
      data: { appId, bizType: 'SECONDHAND' as PaymentBizType, bizId: secondHandId },
    }),

  refund: (data: { amount: number; orderNum: string }) =>
    request<number>({ url: '/v1/payment/refund', method: 'POST', data }),
  // BUG-2修复: 轮询查询必须绕过 GET 缓存与请求去重 — 否则 10s TTL 内的轮询
  // 永远返回首次的"未支付"快照，微信异步回调即时到达也无法感知
  queryStatus: (orderNum: string) =>
    request<PaymentOrderVO>({ url: '/v1/payment/paySearchStatus', params: { orderNum }, skipCache: true }),
}
