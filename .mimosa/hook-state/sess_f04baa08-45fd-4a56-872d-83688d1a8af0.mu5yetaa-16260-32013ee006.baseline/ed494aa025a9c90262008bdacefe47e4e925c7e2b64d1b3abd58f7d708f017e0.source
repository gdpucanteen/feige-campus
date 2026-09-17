/** Lottery API (LotteryController - 7端点) */
import { request } from './core'

export const lotteryApi = {
  create: (data: Record<string, unknown>) =>
    request({ url: '/v1/lottery/create', method: 'POST', data }),
  participate: (lotteryId: string) =>
    request<void>({ url: '/v1/lottery/participate', method: 'POST', params: { lotteryId } }),
  draw: (lotteryId: string) =>
    request<Record<string, unknown>>({ url: '/v1/lottery/draw', method: 'POST', params: { lotteryId } }),
  cancel: (lotteryId: string) =>
    request<void>({ url: '/v1/lottery/cancel', method: 'POST', params: { lotteryId } }),
  checkParticipated: (lotteryId: string) =>
    request<{ participated: boolean }>({ url: '/v1/lottery/checkParticipated', params: { lotteryId } }),
  prizes: (lotteryId: string) =>
    request<unknown[]>({ url: '/v1/lottery/prizes', params: { lotteryId } }),
  detailByContent: (contentId: string) =>
    request<Record<string, unknown>>({ url: '/v1/lottery/detail/byContent', params: { contentId } }),
}
