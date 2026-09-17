import { request } from './core'

export interface SevenDaySignupParams {
  batchNum: string
  sex: string
  education: string
}

export interface SevenDayLikeParams {
  batchNum: string
  targetUserId: string
  likeState: 0 | 1
}

export interface SevenDayLikeResult {
  squareRecord?: Record<string, unknown> | null
  squareLikeNum?: number
  squareState?: number
  pairState?: number
  message?: string
}

export type SevenDayLikeRecord = Record<string, unknown>

export interface SevenDayInfo {
  userRecord: Record<string, unknown> | null
  coupleRecord: Record<string, unknown> | null
}

export const socialApi = {
  sevenDaySignup: (data: SevenDaySignupParams) =>
    request<{ person: Record<string, unknown>; message: string }>({
      url: '/v1/social/seven-day/signup',
      method: 'POST',
      params: {
        batchNum: data.batchNum,
        sex: data.sex,
        education: data.education,
      },
    }),
  sevenDayInfo: (batchNum: string) =>
    request<SevenDayInfo>({ url: '/v1/social/seven-day/info', params: { batchNum } }),
  sevenDayQuit: (batchNum: string) =>
    request<void>({
      url: '/v1/social/seven-day/quit',
      method: 'POST',
      params: { batchNum },
    }),
  sevenDayLike: (data: SevenDayLikeParams) =>
    request<SevenDayLikeResult>({
      url: '/v1/social/seven-day/like',
      method: 'POST',
      params: {
        batchNum: data.batchNum,
        targetUserId: data.targetUserId,
        likeState: data.likeState,
      },
    }),
  sevenDayJudgeLike: (data: Pick<SevenDayLikeParams, 'batchNum' | 'targetUserId'>) =>
    request<SevenDayLikeResult>({
      url: '/v1/social/seven-day/judge-like',
      method: 'POST',
      params: { batchNum: data.batchNum, targetUserId: data.targetUserId },
    }),
  sevenDayMyLikes: (batchNum: string) =>
    request<SevenDayLikeRecord[]>({ url: '/v1/social/seven-day/my-likes', params: { batchNum } }),
  sevenDayWhoLikesMe: (batchNum: string) =>
    request<SevenDayLikeRecord[]>({ url: '/v1/social/seven-day/who-likes-me', params: { batchNum } }),
}
