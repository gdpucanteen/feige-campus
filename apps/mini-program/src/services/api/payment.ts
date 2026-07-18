/** Payment API (PaymentController - 7端点) */
import { request } from './core'
import type { PaymentOrderVO } from '@feige/shared-types'

export type { PaymentOrderVO }

export const paymentApi = {
  paymentByMiniApp: (data: { appId: string; amount: number; orderNum: string; description?: string; orderType?: string }) =>
    request({ url: '/v1/payment/paymentByMiniApp', method: 'POST', data }),
  paymentForSecondHand: (data: { appId: string; amount: number; orderNum: string; secondHandId?: string }) =>
    request({ url: '/v1/payment/paymentForSecondHand', method: 'POST', data }),
  refund: (data: { amount: number; orderNum: string }) =>
    request<number>({ url: '/v1/payment/refund', method: 'POST', data }),
  queryStatus: (orderNum: string) =>
    request<PaymentOrderVO>({ url: '/v1/payment/paySearchStatus', params: { orderNum } }),
}
