/**
 * 分类 emoji 面板用例：8 分类 tab、默认 smileys 高亮、点格 insert、
 * 删除键 backspace、切分类后网格随动、objects 币种 emoji 无文字混入（2026-10-05 回归）。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import FeigeEmojiPicker from './FeigeEmojiPicker.vue'

function mountPicker() {
  return mount(FeigeEmojiPicker)
}

describe('FeigeEmojiPicker', () => {
  it('渲染 8 个分类 tab，默认高亮 smileys，网格渲染该分类表情', () => {
    const wrapper = mountPicker()
    const cats = wrapper.findAll('.feige-emoji__cat')
    expect(cats).toHaveLength(8)
    expect(cats[0]!.classes()).toContain('feige-emoji__cat--on')
    expect(cats[1]!.classes()).not.toContain('feige-emoji__cat--on')
    const cells = wrapper.findAll('.feige-emoji__cell')
    expect(cells.length).toBeGreaterThan(50)
    expect(cells[0]!.text()).toBe('😀')
  })

  it('点表情格：emit insert 且携带该 emoji', async () => {
    const wrapper = mountPicker()
    await wrapper.findAll('.feige-emoji__cell')[3]!.trigger('tap')
    expect(wrapper.emitted('insert')).toEqual([['😁']])
    expect(wrapper.emitted('backspace')).toBeUndefined()
  })

  it('点删除键：emit backspace', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.feige-emoji__backspace').trigger('tap')
    expect(wrapper.emitted('backspace')).toHaveLength(1)
    expect(wrapper.emitted('insert')).toBeUndefined()
  })

  it('切分类：高亮随动，网格切到目标分类（hearts 含 ❤️）', async () => {
    const wrapper = mountPicker()
    const cats = wrapper.findAll('.feige-emoji__cat')
    await cats[2]!.trigger('tap')
    expect(cats[2]!.classes()).toContain('feige-emoji__cat--on')
    expect(cats[0]!.classes()).not.toContain('feige-emoji__cat--on')
    const faces = wrapper.findAll('.feige-emoji__cell').map((cell) => cell.text())
    expect(faces).toContain('❤️')
    expect(faces).not.toContain('😀')
  })

  it('objects 分类不含文字混入（币种位必须是 emoji 而不是汉字）', async () => {
    const wrapper = mountPicker()
    await wrapper.findAll('.feige-emoji__cat')[6]!.trigger('tap')
    const faces = wrapper.findAll('.feige-emoji__cell').map((cell) => cell.text())
    expect(faces).toContain('💷')
    for (const face of faces) {
      expect(face.length).toBeLessThanOrEqual(8)
      expect(face).not.toBe('欧元')
    }
  })
})
