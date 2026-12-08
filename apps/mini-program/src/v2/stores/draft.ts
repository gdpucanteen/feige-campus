// 确保应用级 Pinia 先被激活（模块级 setActivePinia），页面/单测直接 useDraftStore() 即可。
import './pinia'
import { defineStore } from 'pinia'
import { ref } from 'vue'
import Taro from '@tarojs/taro'
import { forumDraftOwner } from './forum-draft-owner'

/** 正文与附件使用当前学校及账号的分区；无归属的历史正文隔离保留。 */
export const PUBLISH_DRAFT_KEY = 'v2_publish_draft_v2'
/** 附件只存已取得的服务端引用。 */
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
  function readFormDraft(owner = forumDraftOwner()): Record<string, unknown> | null {
    if (!owner) return null
    let raw: unknown
    try {
      raw = Taro.getStorageSync(PUBLISH_DRAFT_KEY + ':' + owner)
    } catch {
      return null
    }
    if (typeof raw !== 'string' || raw.length === 0) return null
    let parsed: unknown
    try {
      parsed = JSON.parse(raw)
    } catch {
      // 草稿损坏时按空草稿处理并清 key，绝不阻塞发帖（既有口径）
      try { Taro.removeStorageSync(PUBLISH_DRAFT_KEY + ':' + owner) } catch { /* 清理尽力而为 */ }
      return null
    }
    return parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)
      ? parsed as Record<string, unknown>
      : null
  }

  /** 写正文草稿信封；返回是否落盘成功（失败不阻塞发布，草稿尽力而为）。 */
  function writeFormDraft(envelope: PublishDraftEnvelope, owner = forumDraftOwner()): boolean {
    if (!owner) return false
    try {
      Taro.setStorageSync(PUBLISH_DRAFT_KEY + ':' + owner, JSON.stringify(envelope))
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
  function readMediaDraft(limit = Number.POSITIVE_INFINITY, owner = forumDraftOwner()): PublishDraftMediaRef[] {
    if (!owner) return []
    return readMediaRefs(PUBLISH_DRAFT_MEDIA_KEY + ':' + owner, limit)
  }

  function readLegacyMedia(limit: number): PublishDraftMediaRef[] {
    return readMediaRefs(PUBLISH_DRAFT_MEDIA_KEY, limit)
  }

  function removeLegacyMedia(ids: string[]): void {
    try {
      const raw = JSON.parse(Taro.getStorageSync(PUBLISH_DRAFT_MEDIA_KEY) || '[]')
      if (!Array.isArray(raw)) return
      const remaining = raw.filter(entry => !ids.includes(entry?.mediaId))
      if (remaining.length) Taro.setStorageSync(PUBLISH_DRAFT_MEDIA_KEY, JSON.stringify(remaining))
      else Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY)
    } catch { /* Quarantine malformed legacy data in place. */ }
  }

  function readMediaRefs(storageKey: string, limit: number): PublishDraftMediaRef[] {
    let parsed: unknown
    try {
      const raw = Taro.getStorageSync(storageKey)
      if (!raw || typeof raw !== 'string') return []
      parsed = JSON.parse(raw)
    } catch { return [] }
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
  function writeMediaDraft(items: PublishDraftMediaRef[], owner = forumDraftOwner()): boolean {
    if (!owner) return false
    try {
      if (items.length === 0) Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY + ':' + owner)
      else Taro.setStorageSync(PUBLISH_DRAFT_MEDIA_KEY + ':' + owner, JSON.stringify(items))
      lastSavedAt.value = Date.now()
      return true
    } catch {
      return false
    }
  }

  /** 清空全部草稿（发布成功 / 放弃草稿 / 一键清除恢复）：两个既有 key 一起删。 */
  function clearDraft(owner = forumDraftOwner()): void {
    if (!owner) return
    try {
      Taro.removeStorageSync(PUBLISH_DRAFT_KEY + ':' + owner)
      Taro.removeStorageSync(PUBLISH_DRAFT_MEDIA_KEY + ':' + owner)
    } catch {
      // 清理失败不阻塞离开；下次进入最多看到旧草稿
    }
  }

  return {
    lastSavedAt,
    readFormDraft,
    writeFormDraft,
    readMediaDraft,
    readLegacyMedia,
    removeLegacyMedia,
    writeMediaDraft,
    clearDraft,
  }
})
