/** Auxiliary API (AuxiliaryController - 6端点) */
// Bug Fix: userId不再由客户端传入，后端从JWT获取
import { request } from './core'

/** 投票选项（bbs_vote 每选项一行） */
export interface VoteOption {
  voteId: string
  contentId: string
  isMultiple: number
  ticketNum: number
  optionText: string
  deadline?: string
}

export const auxiliaryApi = {
  checkContent: (contentId: string, schoolId: number) =>
    request<boolean>({ url: '/v1/auxiliary/check', method: 'POST', params: { contentId, schoolId } }),
  toggleBlock: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/toggle', method: 'POST', params: { targetId } }),
  isBlocked: (targetId: string) =>
    request<boolean>({ url: '/v1/auxiliary/block/check', params: { targetId } }),
  getVotes: (contentId: string) => request<VoteOption[]>({ url: `/v1/auxiliary/vote/${contentId}` }),
  getMyVotes: (contentId: string) => request<string[]>({ url: `/v1/auxiliary/vote/mine/${contentId}` }),
  vote: (voteId: string) =>
    request<void>({ url: `/v1/auxiliary/vote/${voteId}`, method: 'POST' }),
  createVote: (contentId: string, isMultiple = 0, optionText: string, deadlineDays = 7) =>
    request<void>({ url: '/v1/auxiliary/vote/create', method: 'POST', params: { contentId, isMultiple, optionText, deadlineDays } }),
}
