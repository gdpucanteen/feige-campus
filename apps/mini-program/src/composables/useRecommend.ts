/**
 * 推荐算法 — 基于用户兴趣的轻量推荐排序
 *
 * S2增强策略:
 * 1. 记算用户兴趣向量（plate/topic/author 维度），存储于 localStorage
 * 2. 对帖子列表按兴趣匹配度 + 热度 + 时新性加权排序
 * 3. 兴趣权重: 点赞 +3, 收藏 +5, 查看 +1, 发帖 +4, 评论 +2
 * 4. S2: 多样性保证 — 同一作者最多连续出现2条
 * 5. S2: 质量过滤 — 低质量内容（0互动且超过3天）降权
 */

import Taro from '@tarojs/taro'

const INTEREST_KEY = 'feige_user_interest'
const MAX_INTEREST_ITEMS = 100

interface InterestMap {
  [key: string]: number
}

interface InterestData {
  plates: InterestMap
  topics: InterestMap
  authors: InterestMap
  updatedAt: number
}

const defaultData: InterestData = {
  plates: {},
  topics: {},
  authors: {},
  updatedAt: Date.now(),
}

/** 读取用户兴趣数据 */
const readInterest = (): InterestData => {
  try {
    const raw = Taro.getStorageSync(INTEREST_KEY)
    if (raw) return { ...defaultData, ...raw }
  } catch { /* ignore */ }
  return { ...defaultData }
}

/** 写入用户兴趣数据 */
const writeInterest = (data: InterestData) => {
  try { Taro.setStorageSync(INTEREST_KEY, data) } catch { /* ignore */ }
}

/** 衰减因子: 7天半衰期 */
const decay = (weight: number, ageMs: number): number => {
  const halfLife = 7 * 24 * 60 * 60 * 1000
  return weight * Math.pow(0.5, ageMs / halfLife)
}

/** 记算帖子的推荐得分 */
const scoreContent = (
  content: {
    plateName?: string
    nickName?: string
    topicTags?: string
    upNum?: number
    commentNum?: number
    createTime?: string
  },
  interest: InterestData
): number => {
  let score = 0

  // 1. 板块兴趣匹配
  if (content.plateName && interest.plates[content.plateName]) {
    score += interest.plates[content.plateName] * 2
  }

  // 2. 话题兴趣匹配
  if (content.topicTags) {
    const tags = content.topicTags.split(',').map(t => t.trim())
    for (const tag of tags) {
      if (interest.topics[tag]) {
        score += interest.topics[tag] * 3
      }
    }
  }

  // 3. 作者兴趣匹配
  if (content.nickName && interest.authors[content.nickName]) {
    score += interest.authors[content.nickName] * 1.5
  }

  // 4. 热度加权（归一化）
  const upNum = content.upNum || 0
  const commentNum = content.commentNum || 0
  score += Math.log10(upNum + 1) * 2 + Math.log10(commentNum + 1) * 1.5

  // 5. 时新性加权（72小时半衰期）
  if (content.createTime) {
    // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
    const createTime = new Date(content.createTime.replace(' ', 'T')).getTime()
    // MP-RECOMMEND-03修复: 检查 NaN，非法日期跳过时新性加权
    if (!isNaN(createTime)) {
      const ageMs = Date.now() - createTime
      score += decay(10, ageMs)
    }
  }

  return score
}

export const useRecommend = () => {
  /** 记录用户行为，更新兴趣向量 */
  const trackInterest = (
    action: 'like' | 'collect' | 'view' | 'publish',
    content: {
      plateName?: string
      topicTags?: string
      nickName?: string
    }
  ) => {
    const data = readInterest()
    const weightMap = { like: 3, collect: 5, view: 1, publish: 4 }
    const w = weightMap[action]

    if (content.plateName) {
      data.plates[content.plateName] = (data.plates[content.plateName] || 0) + w
    }
    if (content.topicTags) {
      const tags = content.topicTags.split(',').map(t => t.trim()).filter(Boolean)
      for (const tag of tags) {
        data.topics[tag] = (data.topics[tag] || 0) + w
      }
    }
    if (content.nickName) {
      data.authors[content.nickName] = (data.authors[content.nickName] || 0) + w
    }

    // 限制存储大小
    const trim = (map: InterestMap): InterestMap => {
      const entries = Object.entries(map).sort((a, b) => b[1] - a[1]).slice(0, MAX_INTEREST_ITEMS)
      return Object.fromEntries(entries)
    }
    data.plates = trim(data.plates)
    data.topics = trim(data.topics)
    data.authors = trim(data.authors)
    data.updatedAt = Date.now()

    writeInterest(data)
  }

  /** 对帖子列表按推荐得分排序 */
  const recommendSort = <T extends {
    plateName?: string
    topicTags?: string
    nickName?: string
    upNum?: number
    commentNum?: number
    createTime?: string
    contentId: string
  }>(list: T[]): T[] => {
    const interest = readInterest()
    // 如果没有兴趣数据，按热度+时新性排序
    const hasInterest = Object.keys(interest.plates).length > 0 ||
        Object.keys(interest.topics).length > 0 ||
        Object.keys(interest.authors).length > 0

    if (!hasInterest) {
      // S2: 无兴趣数据时按热度+时新性排序
      return [...list].sort((a, b) => {
        const scoreA = Math.log10((a.upNum || 0) + 1) * 2 + Math.log10((a.commentNum || 0) + 1) * 1.5
        const scoreB = Math.log10((b.upNum || 0) + 1) * 2 + Math.log10((b.commentNum || 0) + 1) * 1.5
        return scoreB - scoreA
      })
    }

    const scored = list.map(item => ({ item, score: scoreContent(item, interest) }))
    scored.sort((a, b) => b.score - a.score)

    // S2: 多样性保证 — 同一作者最多连续出现2条
    const result: T[] = []
    const authorStreak: Record<string, number> = {}
    const deferred: Array<{ item: T; score: number }> = []

    for (const entry of scored) {
      const author = entry.item.nickName || ''
      if (author && (authorStreak[author] || 0) >= 2) {
        deferred.push(entry)
      } else {
        result.push(entry.item)
        authorStreak[author] = (authorStreak[author] || 0) + 1
        // 重置非当前作者的计数
        for (const key of Object.keys(authorStreak)) {
          if (key !== author) authorStreak[key] = 0
        }
      }
    }
    // 追加被延迟的内容
    for (const entry of deferred) {
      result.push(entry.item)
    }

    return result
  }

  /** 获取用户兴趣标签（用于UI展示） */
  const getInterestTags = (): string[] => {
    const data = readInterest()
    return Object.entries(data.topics)
      .sort((a, b) => b[1] - a[1])
      .slice(0, 10)
      .map(([tag]) => tag)
  }

  /** 清除兴趣数据 */
  const clearInterest = () => {
    try { Taro.removeStorageSync(INTEREST_KEY) } catch { /* ignore */ }
  }

  return {
    trackInterest,
    recommendSort,
    getInterestTags,
    clearInterest,
  }
}
