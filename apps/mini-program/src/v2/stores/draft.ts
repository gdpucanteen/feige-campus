// 确保应用级 Pinia 先被激活（模块级 setActivePinia），页面/单测直接 useDraftStore() 即可。
import './pinia'
import { defineStore } from 'pinia'
import { ref } from 'vue'
import Taro from '@tarojs/taro'

/**
 * 发布/编辑草稿 store（R-15 第二刀）。
 *
 * 单一状态源：page 不再直接读写草稿 storage；store 独占**既有** key 体系
 * （`v2_publish_draft_v2` / `v2_publish_draft_media_v2`），不新增第二个 storage key。
 * 持久化仍走既有 Taro storage 封装（同 key、同 JSON 信封，老版本草稿可被同版本应用读取）。
 */

/** 正文草稿 key（沿用第一/二轮既有 key，不迁移/不双写）。 */
export const PUBLISH_DRAFT_KEY = 'v2_publish_draft_v2'
/** 附件草稿 key（只存已上传成功的 {key, mediaId}，沿用既有 key）。 */
export const PUBLISH_DRAFT_MEDIA_KEY = 'v2_publish_draft_media_v2'

export type DraftVisibility = 'PUBLIC' | 'SCHOOL_ONLY' | 'VERIFIED_ONLY'

export type PublishDraftForm = {
  kind: string
  title: string
  body: string
  anonymous: boolean
  visibility: DraftVisibility
}

/** 与既有落盘信封完全兼容：form + 串文/投票/定时/串根。 */
export type PublishDraftEnvelope = {
  form: PublishDraftForm
  topicIds: string[]
  pollOptions: string[]
  scheduledAt: string | null
  threadRootId: string | null
}

/** 附件草稿只保留服务端事实（mediaId），本地临时路径不落盘。 */
export type PublishDraftMediaRef = { key: string; mediaId: string }

export const useDraftStore = defineStore('draft', () => {
  /** 最近一次成功落盘时刻（内存态；供跨页只读观察/测试断言，不落盘）。 */
  const lastSavedAt = ref<number | null>(null)

  /**
   * 读取正文草稿原始信封（兼容旧扁平草稿的字段由页面解释）。
   * 只有 JSON.parse 失败（真损坏）才清 key；空/非对象 JSON 按"无草稿"处理（与既有页面行为一致，
   * 不在冷启动时误删用户的 key）。
   */
  function readFormDraft(): Record<string, unknown> | null {
    let raw: unknown
    try {
      raw = Taro.getStorageSync(PUBLISH_DRAFT_KEY)
    } catch {
      return null
    }
    if (typeof raw !== 'string' || raw.length === 0) return null
    let parsed: unknown
    try {
      parsed = JSON.parse(raw)
    } catch {
      // 草稿损坏时按空草稿处理并清 key，绝不阻塞发帖（既有口径）
      try { Taro.removeStorageSync(PUBLISH_DRAFT_KEY) } catch { /* 清理尽力而为 */ }
      return null
    }
    return parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)
      ? parsed as Record<string, unknown>
      : null
  }

  /** 写正文草稿信封；返回是否落盘成功（失败不阻塞发布，草稿尽力而为）。 */
  function writeFormDraft(envelope: PublishDraftEnvelope): boolean {
    try {
      Taro.setStorageSync(PUBLISH_DRAFT_KEY, JSON.stringify(envelope))
      lastSavedAt.value = Date.now()
      return true
    } catch {
      return false
    }
  }

  /**
   * 读取附件草稿：只接受 {key, mediaId} 且 mediaId 非空，最多 limit 条（页面 MAX_MEDIA_COUNT）。
   * 损坏数据按空列表处理并清 key。
   */
  function readMediaDraft(limit = Number.POSITIVE_INFINITY): PublishDraftMediaRef[] {
    let raw: unknown
    try {
      raw = Taro.getStorageSync(PUBLISH_DRAFT_MEDIA_KEY)
    } catch {
      return []
    }
    if (typeof raw !== 'string' || raw.length === 0) return []
    let parsed: unknown
    try {
      parsed = JSON.parse(raw)
    } catch {
      // 损坏数据按空列表处理并清 key（既有页面口径）
      try { Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY) } catch { /* 尽力而为 */ }
      return []
    }
    if (!Array.isArray(parsed)) return []
    const restored: PublishDraftMediaRef[] = []
    for (const entry of parsed) {
      if (entry === null || typeof entry !== 'object') continue
      const candidate = entry as { key?: unknown; mediaId?: unknown }
      if (typeof candidate.key !== 'string' || typeof candidate.mediaId !== 'string') continue
      if (!candidate.mediaId) continue
      restored.push({ key: candidate.key, mediaId: candidate.mediaId })
      if (restored.length >= limit) break
    }
    return restored
  }

  /** 写附件草稿：空列表即删除该 key（与既有行为一致）。返回是否落盘成功。 */
  function writeMediaDraft(items: PublishDraftMediaRef[]): boolean {
    try {
      if (items.length === 0) Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY)
      else Taro.setStorageSync(PUBLISH_DRAFT_MEDIA_KEY, JSON.stringify(items))
      lastSavedAt.value = Date.now()
      return true
    } catch {
      return false
    }
  }

  /** 清空全部草稿（发布成功 / 放弃草稿 / 一键清除恢复）：两个既有 key 一起删。 */
  function clearDraft(): void {
    try {
      Taro.removeStorageSync(PUBLISH_DRAFT_KEY)
      Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY)
    } catch {
      // 清理失败不阻塞离开；下次进入最多看到旧草稿
    }
  }

  return {
    lastSavedAt,
    readFormDraft,
    writeFormDraft,
    readMediaDraft,
    writeMediaDraft,
    clearDraft,
  }
})
