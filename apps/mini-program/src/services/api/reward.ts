/** Reward API (RewardController - 4端点) */
import { request } from './core'

/** 悬赏创建参数 */
export interface RewardCreateParams {
  contentId: string
  rewardTitle: string
  rewardContent: string
  rewardScore: number
  answerId?: string
  deadline?: number
}

export const rewardApi = {
  create: (data: RewardCreateParams) =>
    request<void>({ url: '/v1/reward/create', method: 'POST', data }),
  getByContent: (contentId: string) =>
    request<Record<string, unknown> | null>({ url: `/v1/reward/content/${contentId}` }),
  claim: (rewardId: string, answerId: string) =>
    request<void>({ url: `/v1/reward/${rewardId}/claim`, method: 'POST', params: { answerId } }),
  finish: (rewardId: string) =>
    request<void>({ url: `/v1/reward/${rewardId}/finish`, method: 'POST' }),
}
