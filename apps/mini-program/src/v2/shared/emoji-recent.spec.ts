/**
 * 最近使用表情存储用例：空列表兜底、去重置顶、上限 32 截断、
 * 非法 storage 内容清洗、weapp（wx.*）与 H5（localStorage）双通道。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { loadRecentEmojis, pushRecentEmoji } from './emoji-recent'

// 环境兼容（Node 26 + jsdom 下 window.localStorage 可能缺失；CI Node 22 正常）：
// 用例覆盖 H5 localStorage 通道，缺失时补内存实现，避免整份用例红在测试台架。
if (!window.localStorage) {
  const memory = new Map<string, string>()
  Object.defineProperty(window, 'localStorage', {
    configurable: true,
    value: {
      get length() { return memory.size },
      clear: () => { memory.clear() },
      getItem: (key: string) => memory.get(key) ?? null,
      key: (index: number) => [...memory.keys()][index] ?? null,
      removeItem: (key: string) => { memory.delete(key) },
      setItem: (key: string, value: string) => { memory.set(key, String(value)) },
    } as Storage,
  })
}

const RECENT_KEY = 'v2_emoji_recent_v1'

beforeEach(() => {
  window.localStorage.clear()
  vi.unstubAllGlobals()
})

describe('emoji-recent', () => {
  it('空 storage → 空列表', () => {
    expect(loadRecentEmojis()).toEqual([])
  })

  it('push 去重置顶：旧位次后移，不重复', () => {
    pushRecentEmoji('😀')
    pushRecentEmoji('😁')
    pushRecentEmoji('😀')
    expect(loadRecentEmojis()).toEqual(['😀', '😁'])
    expect(JSON.parse(window.localStorage.getItem(RECENT_KEY)!)).toEqual(['😀', '😁'])
  })

  it('上限 32：超出截断最旧的', () => {
    for (let i = 0; i < 40; i++) pushRecentEmoji(`e${i}`)
    const list = loadRecentEmojis()
    expect(list).toHaveLength(32)
    expect(list[0]).toBe('e39')
    expect(list).not.toContain('e0')
  })

  it('storage 内容非法（非数组/元素超长）→ 清洗为空/剔除', () => {
    window.localStorage.setItem(RECENT_KEY, 'not-json')
    // JSON.parse 失败 → 空
    expect(loadRecentEmojis()).toEqual([])
    window.localStorage.setItem(RECENT_KEY, JSON.stringify(['😀', 42, null, 'x'.repeat(9), '😁']))
    expect(loadRecentEmojis()).toEqual(['😀', '😁'])
  })

  it('weapp 通道：wx.setStorageSync/getStorageSync 原样存取', () => {
    const store = new Map<string, unknown>()
    vi.stubGlobal('wx', {
      getStorageSync: (key: string) => store.get(key) ?? '',
      setStorageSync: (key: string, value: unknown) => { store.set(key, value) },
    })
    pushRecentEmoji('🔥')
    expect(store.get(RECENT_KEY)).toEqual(['🔥'])
    expect(loadRecentEmojis()).toEqual(['🔥'])
    // wx 通道写入不应落到 localStorage
    expect(window.localStorage.getItem(RECENT_KEY)).toBeNull()
  })
})
