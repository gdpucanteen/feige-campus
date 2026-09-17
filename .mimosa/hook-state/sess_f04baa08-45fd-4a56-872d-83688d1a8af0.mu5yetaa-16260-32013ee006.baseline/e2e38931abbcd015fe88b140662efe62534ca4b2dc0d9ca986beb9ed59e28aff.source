/** Reward API (RewardController - 4端点) */
import { request } from './core'

export const rewardApi = {
  create: (data: Record<string, unknown>) =>
    request({ url: '/v1/reward/create', method: 'POST', data }),
  getByContent: (contentId: string) =>
    request<unknown>({ url: `/v1/reward/content/${contentId}` }),
  claim: (rewardId: string, answerId: string) =>
    request<void>({ url: `/v1/reward/${rewardId}/claim`, method: 'POST', params: { answerId } }),
  finish: (rewardId: string) =>
    request<void>({ url: `/v1/reward/${rewardId}/finish`, method: 'POST' }),
}
