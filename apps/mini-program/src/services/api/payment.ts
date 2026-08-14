/**
 * Payment API (PaymentController - 6端点)
 *
 * T5.2 修复: 对齐后端统一支付入口 POST /v1/payment/create
 * 后端契约: { appId, bizType, bizId, amount?, description? } → PaymentResult
 *  - SECONDHAND 类型: amount 由服务端从商品表查询，客户端不传
 *  - RECHARGE/ADMIRE 类型: 客户端传 amount，服务端校验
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

/** 支付业务类型 */
export type PaymentBizType = 'SECONDHAND' | 'RECHARGE' | 'ADMIRE' | 'TASK_ORDER'

/** 统一创建支付请求 */
export interface CreatePaymentParams {
  appId: string
  bizType: PaymentBizType
  bizId?: string
  /** 仅 RECHARGE/ADMIRE 等用户指定金额类型使用 */
  amount?: number
  description?: string
}

export const paymentApi = {
  /**
   * 统一创建支付入口 — 对齐后端 POST /v1/payment/create
   * 金额服务端为准: SECONDHAND 从商品表查询，RECHARGE/ADMIRE 用户指定(服务端校验)
   */
  create: (params: CreatePaymentParams) =>
    request<WxPayParams>({ url: '/v1/payment/create', method: 'POST', data: { ...params } }),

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
  queryStatus: (orderNum: string) =>
    request<PaymentOrderVO>({ url: '/v1/payment/paySearchStatus', params: { orderNum } }),
}
