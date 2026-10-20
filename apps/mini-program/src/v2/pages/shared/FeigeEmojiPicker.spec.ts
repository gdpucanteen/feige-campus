/**
 * 分类 emoji 面板用例：9 分类 tab（首档「最近使用」）、默认 smileys 高亮、点格 insert
 * 且写入最近使用、删除键 backspace（点按 + 长按连删）、切分类后网格随动、
 * objects 币种 emoji 无文字混入（2026-10-05 回归）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import FeigeEmojiPicker from './FeigeEmojiPicker.vue'

// 环境兼容（Node 26 + jsdom 下 window.localStorage 可能缺失；CI Node 22 正常）：
// 最近使用档需要真实 storage 语义，缺失时补内存实现，避免整份用例红在测试台架。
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

function mountPicker() {
  return mount(FeigeEmojiPicker)
}

beforeEach(() => {
  window.localStorage.clear()
})

describe('FeigeEmojiPicker', () => {
  it('渲染 9 个分类 tab（首档最近使用），默认高亮 smileys，网格渲染该分类表情', () => {
    const wrapper = mountPicker()
    const cats = wrapper.findAll('.feige-emoji__cat')
    expect(cats).toHaveLength(9)
    expect(cats[0]!.text()).toBe('🕘')
    expect(cats[1]!.classes()).toContain('feige-emoji__cat--on')
    expect(cats[0]!.classes()).not.toContain('feige-emoji__cat--on')
    const cells = wrapper.findAll('.feige-emoji__cell')
    expect(cells.length).toBeGreaterThan(50)
    expect(cells[0]!.text()).toBe('😀')
  })

  it('最近使用档：空时渲染空态提示；点过表情后按新→旧排列', async () => {
    const wrapper = mountPicker()
    const cats = wrapper.findAll('.feige-emoji__cat')
    await cats[0]!.trigger('tap')
    expect(wrapper.find('.feige-emoji__empty').exists()).toBe(true)
    expect(wrapper.find('.feige-emoji__cell').exists()).toBe(false)

    // 回 smileys 点两个：最近使用应记录且新的在前
    await cats[1]!.trigger('tap')
    const cells = wrapper.findAll('.feige-emoji__cell')
    await cells[0]!.trigger('tap') // 😀
    await cells[3]!.trigger('tap') // 😁
    expect(wrapper.emitted('insert')).toEqual([['😀'], ['😁']])

    await cats[0]!.trigger('tap')
    const recentFaces = wrapper.findAll('.feige-emoji__cell').map((cell) => cell.text())
    expect(recentFaces).toEqual(['😁', '😀'])
    wrapper.unmount()

    // 持久化：重挂载后最近使用仍在（localStorage 通道）
    const remounted = mountPicker()
    await remounted.findAll('.feige-emoji__cat')[0]!.trigger('tap')
    expect(remounted.findAll('.feige-emoji__cell').map((cell) => cell.text())).toEqual(['😁', '😀'])
  })

  it('点表情格：emit insert 且携带该 emoji，最近使用同步落 storage', async () => {
    const wrapper = mountPicker()
    await wrapper.findAll('.feige-emoji__cell')[3]!.trigger('tap')
    expect(wrapper.emitted('insert')).toEqual([['😁']])
    expect(wrapper.emitted('backspace')).toBeUndefined()
    expect(JSON.parse(window.localStorage.getItem(RECENT_KEY)!)).toEqual(['😁'])
  })

  it('点删除键：emit backspace', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.feige-emoji__backspace').trigger('tap')
    expect(wrapper.emitted('backspace')).toHaveLength(1)
    expect(wrapper.emitted('insert')).toBeUndefined()
  })

  it('删除键长按：400ms 后进入连删，touchend 停止', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = mountPicker()
      await wrapper.find('.feige-emoji__backspace').trigger('touchstart')
      await wrapper.find('.feige-emoji__backspace').trigger('tap')
      expect(wrapper.emitted('backspace')).toHaveLength(1) // 点按只删一个
      await vi.advanceTimersByTimeAsync(400 + 110 * 4)
      // 连删 4 个：总触发 = 1 次点按 + 4 次连删
      expect(wrapper.emitted('backspace')).toHaveLength(5)
      await wrapper.find('.feige-emoji__backspace').trigger('touchend')
      await vi.advanceTimersByTimeAsync(1000)
      expect(wrapper.emitted('backspace')).toHaveLength(5)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('切分类：高亮随动，网格切到目标分类（hearts 含 ❤️）', async () => {
    const wrapper = mountPicker()
    const cats = wrapper.findAll('.feige-emoji__cat')
    await cats[3]!.trigger('tap')
    expect(cats[3]!.classes()).toContain('feige-emoji__cat--on')
    expect(cats[1]!.classes()).not.toContain('feige-emoji__cat--on')
    const faces = wrapper.findAll('.feige-emoji__cell').map((cell) => cell.text())
    expect(faces).toContain('❤️')
    expect(faces).not.toContain('😀')
  })

  it('objects 分类不含文字混入（币种位必须是 emoji 而不是汉字）', async () => {
    const wrapper = mountPicker()
    await wrapper.findAll('.feige-emoji__cat')[7]!.trigger('tap')
    const faces = wrapper.findAll('.feige-emoji__cell').map((cell) => cell.text())
    expect(faces).toContain('💷')
    for (const face of faces) {
      expect(face.length).toBeLessThanOrEqual(8)
      expect(face).not.toBe('欧元')
    }
  })
})
