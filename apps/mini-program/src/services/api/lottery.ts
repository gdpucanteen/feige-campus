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

/** V41: 我的抽奖结果（含领奖核销码，仅中奖者本人可见） */
export interface LotteryMyResult {
  lotteryId: string
  /** 抽奖状态: 0=未开奖(进行中) 1=已开奖 2=已取消 */
  activityState: number
  /** 预定开奖时间（=参与截止时间） */
  deadline?: string
  /** 实际开奖时间 */
  drawTime?: string
  totalWinnerCount?: number
  /** 当前用户是否为该抽奖创建者（前端据此展示核销入口） */
  isCreator?: boolean
  participated: boolean
  isWinner: boolean
  /** 中奖记录ID（中奖时返回） */
  recordId?: string
  prizeName?: string
  prizeLevel?: number
  /** 领奖核销码（6位数字，中奖者本人出示给发奖方） */
  verifyCode?: string
  /** 领取状态: 0=未领取 1=已领取 */
  prizeClaimed?: number
  claimedTime?: string
  winTime?: string
}

/** V41: 中奖名单项（创建者/管理员核销对账用，不含核销码） */
export interface LotteryWinnerItem {
  recordId: string
  userId: string
  prizeId?: string
  prizeName?: string
  prizeLevel?: number
  prizeClaimed?: number
  claimedTime?: string
}

/** V41: 核销结果 */
export interface LotteryVerifyResult {
  recordId: string
  lotteryId: string
  lotteryTitle?: string
  userId: string
  prizeClaimed: number
  claimedTime?: string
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
  /** V41: 我的抽奖结果（是否中奖 + 领奖核销码 + 抽奖状态/开奖时间） */
  myResult: (lotteryId: string) =>
    request<LotteryMyResult>({ url: '/v1/lottery/my-result', params: { lotteryId } }),
  /** V41: 中奖名单（创建者/管理员，供核销对账；不含核销码） */
  winners: (lotteryId: string) =>
    request<LotteryWinnerItem[]>({ url: `/v1/lottery/${lotteryId}/winners`, method: 'GET' }),
  /** V41: 领奖核销（创建者/管理员按中奖者出示的核销码核销） */
  verifyPrize: (recordId: string, code: string) =>
    request<LotteryVerifyResult>({ url: `/v1/lottery/prize/${recordId}/verify`, method: 'POST', data: { code } }),
}
