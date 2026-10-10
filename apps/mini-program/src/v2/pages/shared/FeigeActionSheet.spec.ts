/**
 * Threads 式底部动作抽屉用例：可见性、danger 高亮、图标槽、
 * 选中动作 emit select+close、遮罩/取消栏只 emit close。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import FeigeActionSheet from './FeigeActionSheet.vue'
import type { SheetAction } from './FeigeActionSheet.vue'

const ACTIONS: SheetAction[] = [
  { key: 'share', label: '分享', icon: 'feige-i-share-gray' },
  { key: 'mute', label: '静音' },
  { key: 'block', label: '拉黑', danger: true },
]

function mountSheet(visible = true) {
  return mount(FeigeActionSheet, {
    props: { visible, actions: ACTIONS },
  })
}

describe('FeigeActionSheet', () => {
  it('visible=false 时不渲染遮罩与面板', () => {
    const wrapper = mountSheet(false)
    expect(wrapper.find('.feige-sheet-mask').exists()).toBe(false)
  })

  it('渲染全部动作与取消栏；danger 项有红色高亮类；带 icon 的项渲染图标槽', () => {
    const wrapper = mountSheet()
    const items = wrapper.findAll('.feige-sheet__item')
    expect(items).toHaveLength(ACTIONS.length)
    expect(items.map((item) => item.find('.feige-sheet__label').text())).toEqual(['分享', '静音', '拉黑'])
    expect(items[2]?.classes()).toContain('feige-sheet__item--danger')
    expect(items[0]?.find('.feige-sheet__icon').exists()).toBe(true)
    expect(items[1]?.find('.feige-sheet__icon').exists()).toBe(false)
    expect(wrapper.find('.feige-sheet__cancel').text()).toBe('取消')
  })

  it('点动作项：先 emit select(key) 再 emit close', async () => {
    const wrapper = mountSheet()
    await wrapper.findAll('.feige-sheet__item')[0]!.trigger('tap')
    expect(wrapper.emitted('select')).toEqual([['share']])
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('点取消栏与点遮罩：只 emit close，不 emit select', async () => {
    const wrapper = mountSheet()
    await wrapper.find('.feige-sheet__cancel').trigger('tap')
    await wrapper.find('.feige-sheet-mask').trigger('tap')
    expect(wrapper.emitted('select')).toBeUndefined()
    expect(wrapper.emitted('close')).toHaveLength(2)
  })
})
