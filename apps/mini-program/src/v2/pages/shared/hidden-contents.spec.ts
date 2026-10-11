/**
 * 「没兴趣」本地隐藏集合单测（审计 P3-4）。
 * 覆盖：追加去重、上限 FIFO 淘汰、空/脏数据容错、存储故障退化为空集、清空。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, store, failWrites } = vi.hoisted(() => ({
  store: new Map<string, unknown>(),
  failWrites: { value: false },
  taro: {
    getStorageSync: vi.fn((key: string) => store.get(key) ?? ''),
    setStorageSync: vi.fn((key: string, value: unknown) => {
      if (failWrites.value) throw new Error('storage quota exceeded')
      store.set(key, value)
    }),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import {
  clearHiddenContentIds,
  hideContentId,
  HIDDEN_CONTENTS_STORAGE_KEY,
  loadHiddenContentIds,
  MAX_ENTRIES,
} from './hidden-contents'

describe('信息流「没兴趣」本地隐藏集合', () => {
  beforeEach(() => {
    store.clear()
    failWrites.value = false
    taro.getStorageSync.mockClear()
    taro.setStorageSync.mockClear()
  })

  it('空存储时返回空集', () => {
    expect(loadHiddenContentIds().size).toBe(0)
  })

  it('hideContentId 追加并持久化，loadHiddenContentIds 能读回', () => {
    const after = hideContentId('c-1')
    expect([...after]).toEqual(['c-1'])
    expect(store.get(HIDDEN_CONTENTS_STORAGE_KEY)).toEqual(['c-1'])
    hideContentId('c-2')
    expect([...loadHiddenContentIds()].sort()).toEqual(['c-1', 'c-2'])
  })

  it('重复隐藏同一 id 不产生重复项，且移到最新（尾部）', () => {
    hideContentId('c-1')
    hideContentId('c-2')
    const after = hideContentId('c-1')
    expect([...after]).toEqual(['c-2', 'c-1'])
  })

  it('超出上限按 FIFO 淘汰最早的，只保留最近 MAX_ENTRIES 条', () => {
    for (let i = 0; i < MAX_ENTRIES + 5; i += 1) hideContentId(`c-${i}`)
    const ids = [...loadHiddenContentIds()]
    expect(ids.length).toBe(MAX_ENTRIES)
    expect(ids).not.toContain('c-0')
    expect(ids).toContain(`c-${MAX_ENTRIES + 4}`)
  })

  it('空/非数组/含非字符串的脏数据一律容错为空或过滤掉', () => {
    store.set(HIDDEN_CONTENTS_STORAGE_KEY, 'not-an-array')
    expect(loadHiddenContentIds().size).toBe(0)
    store.set(HIDDEN_CONTENTS_STORAGE_KEY, ['ok', 42, '', null, 'ok'])
    expect([...loadHiddenContentIds()]).toEqual(['ok'])
  })

  it('写入故障时退化为不持久化，但本次返回的集合仍生效（不抛错）', () => {
    failWrites.value = true
    const after = hideContentId('c-9')
    expect([...after]).toEqual(['c-9'])
    expect(store.has(HIDDEN_CONTENTS_STORAGE_KEY)).toBe(false)
  })

  it('clearHiddenContentIds 清空集合', () => {
    hideContentId('c-1')
    clearHiddenContentIds()
    expect(loadHiddenContentIds().size).toBe(0)
  })
})
