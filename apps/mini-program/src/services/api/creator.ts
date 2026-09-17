/** Creator Center API (CreatorController - 1端点) */
import { request } from './core'

export interface CreatorStats {
  postCount: number
  totalRead: number
  totalUp: number
  totalComment: number
  totalForward: number
  followerCount: number
  topPosts: Array<{
    contentId: string
    title?: string
    readNum?: number
    upNum?: number
    commentNum?: number
    isSpecial?: number
  }>
}

export const creatorApi = {
  stats: () => request<CreatorStats>({ url: '/v1/creator/stats' }),
}
