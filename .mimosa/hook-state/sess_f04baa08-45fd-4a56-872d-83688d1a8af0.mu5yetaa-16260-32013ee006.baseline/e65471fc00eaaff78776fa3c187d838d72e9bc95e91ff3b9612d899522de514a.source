/**
 * 内容审核 — 轻量级客户端敏感词检测
 *
 * 策略:
 * 1. 内置常见敏感词库（政治/色情/暴力/广告/隐私）
 * 2. 实时检测（防抖 500ms）
 * 3. 返回违规类型和匹配词
 * 4. 可扩展为后端 API 校验
 */

// 内置敏感词库（简版，生产环境应从后端加载）
const SENSITIVE_WORDS: { word: string; type: string }[] = [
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
}

export interface ModerationResult {
  passed: boolean
  violations: { word: string; type: string; label: string }[]
  warning: string
}

/** 检测文本是否包含敏感词 */
const checkText = (text: string): ModerationResult => {
  if (!text || !text.trim()) {
    return { passed: true, violations: [], warning: '' }
  }

  const violations: { word: string; type: string; label: string }[] = []
  const lowerText = text.toLowerCase()

  for (const { word, type } of SENSITIVE_WORDS) {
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
  /** 实时检测（同步） */
  const moderate = (text: string): ModerationResult => {
    return checkText(text)
  }

  /** 检测标题+内容+话题标签 */
  const moderatePost = (title: string, content: string, tags?: string): ModerationResult => {
    const fullText = [title, content, tags].filter(Boolean).join(' ')
    return checkText(fullText)
  }

  return { moderate, moderatePost }
}
