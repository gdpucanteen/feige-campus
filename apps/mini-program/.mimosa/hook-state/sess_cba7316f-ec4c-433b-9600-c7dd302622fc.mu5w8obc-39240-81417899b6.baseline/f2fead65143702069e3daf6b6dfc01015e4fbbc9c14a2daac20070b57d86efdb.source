/** Reaction API (ReactionController - 2端点) */
import { request } from './core'

export interface ReactionSummary {
  counts: Record<string, number>
  total: number
  mine?: string | null
}

export const reactionApi = {
  summary: (contentId: string) =>
    request<ReactionSummary>({ url: `/v1/reaction/${contentId}` }),
  toggle: (contentId: string, emoji: string) =>
    request<ReactionSummary>({ url: `/v1/reaction/${contentId}`, method: 'POST', params: { emoji } }),
}
