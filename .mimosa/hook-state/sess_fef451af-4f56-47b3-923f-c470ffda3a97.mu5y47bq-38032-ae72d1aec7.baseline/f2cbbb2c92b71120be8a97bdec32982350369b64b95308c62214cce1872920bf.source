/**
 * ComponentSidebar 块收藏（P1 选做）测试
 * 覆盖: 收藏切换、localStorage 持久化、收藏区置顶渲染
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ComponentSidebar from './components/ComponentSidebar.vue'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('./registry', () => ({
  componentRegistry: [
    { type: 'text', name: '文本', icon: 'Document', category: 'basic', defaultProps: {}, propsConfig: [] },
    { type: 'image', name: '图片', icon: 'Picture', category: 'media', defaultProps: {}, propsConfig: [] },
  ],
  getCategoryName: (cat: string) => cat,
}))
vi.mock('@element-plus/icons-vue', () => ({
  Search: { name: 'Search', render: () => null },
  Grid: { name: 'Grid', render: () => null },
}))

const mountSidebar = () => mount(ComponentSidebar, createGlobalConfig())

describe('ComponentSidebar 块收藏', () => {
  beforeEach(() => localStorage.clear())

  it('点击星标应收藏并在收藏区置顶展示，再点取消', async () => {
    const w = mountSidebar()
    await flushPromises()
    expect(w.find('.favorite-category').exists()).toBe(false)

    // 收藏 text（分类区内 ghost 星标）
    const ghostStars = w.findAll('.fav-star--ghost')
    expect(ghostStars.length).toBeGreaterThan(0)
    await ghostStars[0].trigger('click')
    await flushPromises()
    expect(w.find('.favorite-category').exists()).toBe(true)
    expect(JSON.parse(localStorage.getItem('pb_favorite_blocks') || '[]')).toEqual(['text'])

    // 取消收藏（收藏区内实心星标）
    await w.find('.favorite-category .fav-star').trigger('click')
    await flushPromises()
    expect(w.find('.favorite-category').exists()).toBe(false)
    expect(JSON.parse(localStorage.getItem('pb_favorite_blocks') || '[]')).toEqual([])
    w.unmount()
  })

  it('刷新后应从 localStorage 恢复收藏', async () => {
    localStorage.setItem('pb_favorite_blocks', JSON.stringify(['image']))
    const w = mountSidebar()
    await flushPromises()
    expect(w.find('.favorite-category').exists()).toBe(true)
    expect(w.find('.favorite-category').text()).toContain('图片')
    w.unmount()
  })

  it('收藏组件点击仍应 emit addBlock', async () => {
    localStorage.setItem('pb_favorite_blocks', JSON.stringify(['text']))
    const w = mountSidebar()
    await flushPromises()
    await w.find('.favorite-category .component-item').trigger('click')
    expect(w.emitted('addBlock')?.[0]).toEqual(['text'])
    w.unmount()
  })
})
