import { beforeEach, describe, expect, it, vi } from 'vitest'

/**
 * draft store（R-15 第二刀）：发布草稿的单一状态源。
 *
 * 边界断言：
 * 1) 单一 key 体系——只写既有的 v2_publish_draft_v2 / v2_publish_draft_media_v2，不新增 key；
 * 2) 跨页恢复——同一 storage 上，A 页面实例写入，B 页面（新 Pinia）可完整读回；
 * 3) 损坏草稿按空处理并清 key（绝不阻塞发帖）；
 * 4) clearDraft 同时删两个 key（发布成功/放弃草稿/一键清除共用出口）。
 */
const taro = vi.hoisted(() => {
  const memory = new Map<string, string>()
  return {
    memory,
    getStorageSync: vi.fn((key: string) => memory.get(key) ?? ''),
    setStorageSync: vi.fn((key: string, value: string) => { memory.set(key, value) }),
    removeStorageSync: vi.fn((key: string) => { memory.delete(key) }),
  }
})
vi.mock('@tarojs/taro', () => ({ default: taro }))

const { setActivePinia, createPinia } = await import('pinia')
const {
  useDraftStore,
  PUBLISH_DRAFT_KEY,
  PUBLISH_DRAFT_MEDIA_KEY,
} = await import('./draft')
import type { PublishDraftEnvelope } from './draft'

function makeEnvelope(overrides: Partial<PublishDraftEnvelope> = {}): PublishDraftEnvelope {
  return {
    form: { kind: 'POST', title: '标题', body: '正文内容', anonymous: false, visibility: 'SCHOOL_ONLY' },
    topicIds: ['t1'],
    pollOptions: ['', ''],
    scheduledAt: null,
    threadRootId: null,
    ...overrides,
  }
}

describe('draft store（Pinia）', () => {
  beforeEach(() => {
    taro.memory.clear()
    taro.getStorageSync.mockClear()
    taro.setStorageSync.mockClear()
    taro.removeStorageSync.mockClear()
    setActivePinia(createPinia())
  })

  it('key 体系单一：只写既有两个 draft key', () => {
    const store = useDraftStore()
    store.writeFormDraft(makeEnvelope())
    store.writeMediaDraft([{ key: 'k-1', mediaId: 'm-1' }])
    const keys = taro.setStorageSync.mock.calls.map(([key]) => key)
    expect(new Set(keys)).toEqual(new Set([PUBLISH_DRAFT_KEY, PUBLISH_DRAFT_MEDIA_KEY]))
  })

  it('跨页恢复：A 页面写入，B 页面（新 Pinia）完整读回', () => {
    const pageA = useDraftStore()
    expect(pageA.writeFormDraft(makeEnvelope({ topicIds: ['t1', 't2'], scheduledAt: '2026-10-23T00:00:00.000Z' }))).toBe(true)
    expect(pageA.writeMediaDraft([{ key: 'k-1', mediaId: 'm-1' }, { key: 'k-2', mediaId: 'm-2' }])).toBe(true)

    // 新 Pinia = 另一个页面会话
    setActivePinia(createPinia())
    const pageB = useDraftStore()
    const formDraft = pageB.readFormDraft()
    expect(formDraft?.form).toMatchObject({ title: '标题', body: '正文内容' })
    expect(formDraft?.topicIds).toEqual(['t1', 't2'])
    expect(formDraft?.scheduledAt).toBe('2026-10-23T00:00:00.000Z')
    expect(pageB.readMediaDraft()).toEqual([
      { key: 'k-1', mediaId: 'm-1' },
      { key: 'k-2', mediaId: 'm-2' },
    ])
  })

  it('损坏草稿：正文/附件都按空处理并清 key（不阻塞发帖）', () => {
    taro.memory.set(PUBLISH_DRAFT_KEY, '{not-json')
    taro.memory.set(PUBLISH_DRAFT_MEDIA_KEY, 'null')
    const store = useDraftStore()
    expect(store.readFormDraft()).toBeNull()
    expect(taro.removeStorageSync).toHaveBeenCalledWith(PUBLISH_DRAFT_KEY)
    expect(store.readMediaDraft()).toEqual([])
  })

  it('附件草稿：mediaId 为空/类型不符的条目被过滤，limit 生效', () => {
    taro.memory.set(PUBLISH_DRAFT_MEDIA_KEY, JSON.stringify([
      { key: 'k-1', mediaId: 'm-1' },
      { key: 'k-2', mediaId: '' },
      { key: 3, mediaId: 'm-3' },
      null,
      { key: 'k-4', mediaId: 'm-4' },
    ]))
    const store = useDraftStore()
    expect(store.readMediaDraft()).toEqual([{ key: 'k-1', mediaId: 'm-1' }, { key: 'k-4', mediaId: 'm-4' }])
    expect(store.readMediaDraft(1)).toEqual([{ key: 'k-1', mediaId: 'm-1' }])
  })

  it('旧扁平草稿可被读取（字段解释保留在页面层，store 不做形状裁剪）', () => {
    taro.memory.set(PUBLISH_DRAFT_KEY, JSON.stringify({ kind: 'POST', title: '旧', body: '旧正文', anonymous: true }))
    const store = useDraftStore()
    const record = store.readFormDraft()
    expect(record).toMatchObject({ kind: 'POST', title: '旧', body: '旧正文', anonymous: true })
  })

  it('writeMediaDraft 空列表删除 media key；clearDraft 同时清两个 key', () => {
    const store = useDraftStore()
    store.writeMediaDraft([{ key: 'k-1', mediaId: 'm-1' }])
    store.writeFormDraft(makeEnvelope())
    store.writeMediaDraft([])
    expect(taro.removeStorageSync).toHaveBeenCalledWith(PUBLISH_DRAFT_MEDIA_KEY)
    store.clearDraft()
    expect(taro.memory.has(PUBLISH_DRAFT_KEY)).toBe(false)
    expect(taro.memory.has(PUBLISH_DRAFT_MEDIA_KEY)).toBe(false)
  })
})
