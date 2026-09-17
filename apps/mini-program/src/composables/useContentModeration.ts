/**
 * 内容审核 — 轻量级客户端敏感词检测
 *
 * 策略:
 * 1. 从后端 API 拉取敏感词库（P1-9），启动时初始化
 * 2. 内置基础敏感词库作为 fallback（网络不可用时使用）
 * 3. 实时检测（防抖 500ms）
 * 4. 返回违规类型和匹配词
 */

import { sensitiveWordApi } from '@/services/api/sensitiveWord'

// 内置基础敏感词库（仅在 API 拉取失败时作为 fallback）
const FALLBACK_WORDS: { word: string; type: string }[] = [
  // 政治
  { word: '反动', type: 'political' },
  { word: '颠覆', type: 'political' },
  // 色情
  { word: '色情', type: 'adult' },
  { word: '裸体', type: 'adult' },
  { word: '一夜情', type: 'adult' },
  // 暴力
  { word: '杀人', type: 'violence' },
  { word: '炸弹', type: 'violence' },
  { word: '砍人', type: 'violence' },
  // 广告
  { word: '加微信', type: 'spam' },
  { word: '加QQ', type: 'spam' },
  { word: '代购', type: 'spam' },
  { word: '刷单', type: 'spam' },
  // 隐私
  { word: '身份证号', type: 'privacy' },
  { word: '银行卡号', type: 'privacy' },
]

const TYPE_LABELS: Record<string, string> = {
  political: '政治敏感',
  adult: '色情内容',
  violence: '暴力内容',
  spam: '广告/垃圾信息',
  privacy: '隐私信息',
  other: '其他违规',
}

// 运行时敏感词库 — 从 API 加载后缓存
let runtimeWords: { word: string; type: string }[] | null = null
let initPromise: Promise<void> | null = null

/**
 * 从后端 API 拉取启用的敏感词列表
 * 拉取失败时回退到内置基础词库
 */
async function loadWordsFromApi(): Promise<void> {
  if (runtimeWords !== null) return
  try {
    const words = await sensitiveWordApi.getEnabledWords()
    if (words && words.length > 0) {
      // API 返回纯词列表，默认分类为 'other'
      runtimeWords = words.map(w => ({ word: w, type: 'other' }))
    } else {
      // API 返回空列表（后端尚未配置词库），使用 fallback
      runtimeWords = FALLBACK_WORDS
    }
  } catch {
    // 网络错误或服务不可用，使用 fallback
    runtimeWords = FALLBACK_WORDS
  }
}

/**
 * 初始化敏感词库（应用启动时调用）
 * 并发安全 — 多次调用只触发一次 API 请求
 */
export async function initSensitiveWords(): Promise<void> {
  if (initPromise === null) {
    initPromise = loadWordsFromApi()
  }
  await initPromise
}

export interface ModerationResult {
  passed: boolean
  violations: { word: string; type: string; label: string }[]
  warning: string
}

/** 检测文本是否包含敏感词 */
function checkText(text: string, words: { word: string; type: string }[]): ModerationResult {
  if (!text || !text.trim()) {
    return { passed: true, violations: [], warning: '' }
  }

  const violations: { word: string; type: string; label: string }[] = []
  const lowerText = text.toLowerCase()

  for (const { word, type } of words) {
    if (lowerText.includes(word.toLowerCase())) {
      violations.push({ word, type, label: TYPE_LABELS[type] || '违规内容' })
    }
  }

  if (violations.length === 0) {
    return { passed: true, violations: [], warning: '' }
  }

  const uniqueTypes = [...new Set(violations.map(v => v.label))]
  const matchedWords = [...new Set(violations.map(v => v.word))]
  const warning = `检测到${uniqueTypes.join('、')}："${matchedWords.slice(0, 3).join('、')}"等敏感词，请修改后发布`

  return { passed: false, violations, warning }
}

export const useContentModeration = () => {
  /**
   * 实时检测（同步）
   * 如果词库已初始化则使用 API 词库，否则使用 fallback
   */
  const moderate = (text: string): ModerationResult => {
    const words = runtimeWords ?? FALLBACK_WORDS
    return checkText(text, words)
  }

  /**
   * 检测标题+内容+话题标签
   */
  const moderatePost = (title: string, content: string, tags?: string): ModerationResult => {
    const fullText = [title, content, tags].filter(Boolean).join(' ')
    const words = runtimeWords ?? FALLBACK_WORDS
    return checkText(fullText, words)
  }

  /**
   * 异步检测（确保词库已加载）
   */
  const moderateAsync = async (text: string): Promise<ModerationResult> => {
    await initSensitiveWords()
    const words = runtimeWords ?? FALLBACK_WORDS
    return checkText(text, words)
  }

  /**
   * 异步检测标题+内容+话题标签
   */
  const moderatePostAsync = async (title: string, content: string, tags?: string): Promise<ModerationResult> => {
    await initSensitiveWords()
    const fullText = [title, content, tags].filter(Boolean).join(' ')
    const words = runtimeWords ?? FALLBACK_WORDS
    return checkText(fullText, words)
  }

  return { moderate, moderatePost, moderateAsync, moderatePostAsync }
}
