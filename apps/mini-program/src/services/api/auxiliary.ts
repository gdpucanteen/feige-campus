/** Auxiliary API (AuxiliaryController - 6端点) */
// Bug Fix: userId不再由客户端传入，后端从JWT获取
import { request } from './core'

export const auxiliaryApi = {
  checkContent: (contentId: string, schoolId: number) =>
    request<boolean>({ url: '/v1/auxiliary/check', method: 'POST', params: { contentId, schoolId } }),
  toggleBlock: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/toggle', method: 'POST', params: { targetId } }),
  isBlocked: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/check', params: { targetId } }),
  getVotes: (contentId: string) =>
    request<{ id: string; options: unknown[]; total: number }>({ url: `/v1/auxiliary/vote/${contentId}` }),
  vote: (voteId: string) =>
    request<void>({ url: `/v1/auxiliary/vote/${voteId}`, method: 'POST' }),
  createVote: (contentId: string, isMultiple = 0, optionText: string, deadlineDays = 7) =>
    request<void>({ url: '/v1/auxiliary/vote/create', method: 'POST', params: { contentId, isMultiple, optionText, deadlineDays } }),
}
