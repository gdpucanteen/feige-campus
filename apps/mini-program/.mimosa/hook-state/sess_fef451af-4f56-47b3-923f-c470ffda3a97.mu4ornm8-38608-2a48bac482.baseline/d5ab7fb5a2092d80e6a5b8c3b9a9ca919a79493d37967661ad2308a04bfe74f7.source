/** User Level & Badge API (UserLevelController) */
import { request } from './core'

export interface LevelInfo {
  userId: string
  level: number
  levelTitle: string
  growthValue: number
  totalPosts: number
  totalComments: number
  totalLiked: number
  totalSigninDays: number
  nextLevel: number | null
  nextLevelTitle: string | null
  nextLevelGrowth: number | null
  progressPercent: number
}

export interface BadgeItem {
  id: string
  name: string
  description: string | null
  iconUrl: string | null
  category: string
  conditionType?: string
  conditionValue?: number
  earned: boolean
}

export interface BadgeDetail {
  earned: BadgeItem[]
  unearned: BadgeItem[]
  totalEarned: number
  totalAvailable: number
}

export interface LevelConfig {
  level: number
  minGrowth: number
  title: string
}

export const userLevelApi = {
  getMyLevelInfo: () =>
    request<LevelInfo>({ url: '/v1/user-level/info' }),
  getMyBadges: () =>
    request<BadgeDetail>({ url: '/v1/user-level/badges' }),
}
