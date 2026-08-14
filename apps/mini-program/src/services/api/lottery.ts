/** Lottery API (LotteryController - 7端点) */
import { request } from './core'

/** 抽奖创建参数 */
export interface LotteryCreateParams {
  contentId: string
  prizes: Array<{ prizeName: string; prizeCount: number; prizeImg?: string }>
}

/** 抽奖结果 */
export interface LotteryDrawResult {
  lotteryId: string
  prizeName?: string
  prizeId?: string
  prizeIndex?: number
  won: boolean
}

/** 抽奖详情 */
export interface LotteryDetail {
  id: string
  contentId: string
  prizes: Array<{ prizeName: string; prizeCount: number; prizeImg?: string }>
  state: number
  startTime?: string
  endTime?: string
}

export const lotteryApi = {
  create: (data: LotteryCreateParams) =>
    request<void>({ url: '/v1/lottery/create', method: 'POST', data }),
  participate: (lotteryId: string) =>
    request<void>({ url: '/v1/lottery/participate', method: 'POST', params: { lotteryId } }),
  draw: (lotteryId: string) =>
    request<LotteryDrawResult>({ url: '/v1/lottery/draw', method: 'POST', params: { lotteryId } }),
  cancel: (lotteryId: string) =>
    request<void>({ url: '/v1/lottery/cancel', method: 'POST', params: { lotteryId } }),
  checkParticipated: (lotteryId: string) =>
    request<{ participated: boolean }>({ url: '/v1/lottery/checkParticipated', params: { lotteryId } }),
  prizes: (lotteryId: string) =>
    request<unknown[]>({ url: '/v1/lottery/prizes', params: { lotteryId } }),
  detailByContent: (contentId: string) =>
    request<LotteryDetail>({ url: '/v1/lottery/detail/byContent', params: { contentId } }),
}
