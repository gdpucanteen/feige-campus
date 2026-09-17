/**
 * 跨校发帖表单纯逻辑 — 与后端 ContentPublishDTO 契约对齐，独立成模块便于单测。
 *
 * 后端契约（server/feige-web/dto/content/ContentPublishDTO.java）：
 * - title:     @NotBlank + @Size(max=100)，必填
 * - topicTags: 逗号分隔字符串，@Size(max=120)（约定最多 5 个、每个 ≤20 字符）
 * - isAnonymous: Boolean，true 时服务端覆盖 contentType=2（匿名帖）
 * - visibleRange: Integer，0=公开；非 0=仅自己可见（ContentServiceImpl.applyVisibilityFilter）
 * - mediaUrls: JSON 数组字符串；mediaType: 0=无/1=图片/2=视频
 */
import type { ContentPublishParams } from '@/services/api/content'

export const TITLE_MAX_LENGTH = 100
export const TOPIC_TAG_MAX_COUNT = 5
export const TOPIC_TAG_MAX_LENGTH = 20

/** 可见范围取值（与后端 visibleRange 语义一致） */
export const VISIBLE_RANGE = {
  /** 公开（默认） */
  PUBLIC: 0,
  /** 仅自己可见 */
  SELF_ONLY: 1,
} as const

/** 发布页表单状态（UI 态，与请求体分离） */
export interface PublishFormState {
  title: string
  contentText: string
  plateId: number
  /** 话题输入框原始内容（逗号/井号分隔，未解析） */
  topicInput: string
  /** 已选话题 chips（点击热门话题/输入添加，点 chip 移除） */
  selectedTopics: string[]
  isAnonymous: boolean
  visibleRange: number
}

export interface PublishFormValidation {
  ok: boolean
  field?: 'title' | 'contentText'
  message?: string
}

/**
 * 解析话题输入 → 标签数组：
 * 支持 半角/全角逗号、顿号、井号（半/全角）分隔；去空、去重；
 * 每个标签截断到 20 字符，最多保留 5 个（后端 @Size(max=120) 兜底）。
 * 例: "考研 #实习，校园、 交友#" → ['考研', '实习', '校园', '交友']
 */
export const parseTopicTags = (input: string): string[] => {
  const tags: string[] = []
  for (const piece of String(input ?? '').split(/[#\uFF03,，、]+/)) {
    const tag = piece.trim().slice(0, TOPIC_TAG_MAX_LENGTH)
    if (tag && !tags.includes(tag)) tags.push(tag)
    if (tags.length >= TOPIC_TAG_MAX_COUNT) break
  }
  return tags
}

/** 标签数组 → 后端 topicTags 载荷（逗号分隔；无标签返回 undefined 不下发） */
export const buildTopicTagsPayload = (tags: string[]): string | undefined => {
  const joined = tags.join(',')
  return joined.length > 0 ? joined : undefined
}

/** 合并"已选话题 chips + 输入框新输入"，去重并受 5 个上限约束 */
export const mergeTopicTags = (existing: string[], input: string): string[] =>
  parseTopicTags([...existing, input].join(','))

/** 移除已选话题（点 chip 的 ✕） */
export const removeTopicTag = (tags: string[], tag: string): string[] => tags.filter((x) => x !== tag)

/** 表单校验 — 与后端 @NotBlank/@Size 对齐（标题必填 ≤100，内容必填） */
export const validatePublishForm = (form: PublishFormState): PublishFormValidation => {
  const title = form.title.trim()
  if (!title) return { ok: false, field: 'title', message: '请输入标题' }
  if (title.length > TITLE_MAX_LENGTH) return { ok: false, field: 'title', message: '标题不能超过100字' }
  if (!form.contentText.trim()) return { ok: false, field: 'contentText', message: '请输入内容' }
  return { ok: true }
}

/**
 * 表单 → 发布请求体（ContentPublishParams）。
 * 仅当有图片时携带 mediaUrls/mediaType（BUG-16 修复语义保持不变）。
 */
export const buildPublishPayload = (form: PublishFormState, imageUrls: string[]): ContentPublishParams => {
  const payload: ContentPublishParams = {
    title: form.title.trim(),
    contentText: form.contentText,
    plateId: String(form.plateId),
    isAnonymous: form.isAnonymous,
    visibleRange: form.visibleRange === VISIBLE_RANGE.SELF_ONLY ? VISIBLE_RANGE.SELF_ONLY : VISIBLE_RANGE.PUBLIC,
  }
  const topicTags = buildTopicTagsPayload(mergeTopicTags(form.selectedTopics, form.topicInput))
  if (topicTags) payload.topicTags = topicTags
  if (imageUrls.length > 0) {
    payload.mediaUrls = JSON.stringify(imageUrls)
    payload.mediaType = 1
  }
  return payload
}
