/**
 * LayoutBlocks.vue 渲染器组件测试
 * 覆盖: grid/divider/spacer/tabs/card/flex/notice/search-bar
 */
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import LayoutBlocks from './LayoutBlocks.vue'

describe('LayoutBlocks 渲染器', () => {
  describe('grid 类型', () => {
    it('应渲染宫格导航', () => {
      const items = JSON.stringify([
        { icon: '🏠', text: '首页' },
        { icon: '📚', text: '学习' },
      ])
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'grid', data: { items, columns: 2 } },
      })
      expect(wrapper.text()).toContain('首页')
      expect(wrapper.text()).toContain('学习')
      expect(wrapper.text()).toContain('🏠')
    })
  })

  describe('divider 类型', () => {
    it('应渲染分割线', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'divider', data: { height: 2, color: '#ccc', margin: 10 } },
      })
      const div = wrapper.find('div')
      expect(div.element.style.height).toBe('2px')
      expect(div.element.style.background).toBe('rgb(204, 204, 204)')
    })

    it('虚线样式应设置 borderTop', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'divider', data: { dashed: true, color: '#999' } },
      })
      const div = wrapper.find('div')
      expect(div.element.style.borderTop).toContain('dashed')
    })
  })

  describe('spacer 类型', () => {
    it('应渲染间距', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'spacer', data: { height: 32 } },
      })
      const div = wrapper.find('div')
      expect(div.element.style.height).toBe('32px')
    })

    it('默认高度应为 16px', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'spacer', data: {} },
      })
      const div = wrapper.find('div')
      expect(div.element.style.height).toBe('16px')
    })
  })

  describe('tabs 类型', () => {
    it('应渲染标签页', () => {
      const tabs = JSON.stringify([
        { text: '热门' },
        { text: '最新' },
      ])
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'tabs', data: { tabs } },
      })
      expect(wrapper.text()).toContain('热门')
      expect(wrapper.text()).toContain('最新')
    })
  })

  describe('card 类型', () => {
    it('应渲染卡片容器', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'card', data: { showTitle: true, title: '卡片标题', content: '卡片内容' } },
      })
      expect(wrapper.text()).toContain('卡片标题')
      expect(wrapper.text()).toContain('卡片内容')
    })

    it('不显示标题时不应渲染标题区域', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'card', data: { showTitle: false, content: '内容' } },
      })
      expect(wrapper.text()).not.toContain('卡片标题')
      expect(wrapper.text()).toContain('内容')
    })
  })

  describe('flex 类型', () => {
    it('应渲染弹性布局子元素', () => {
      const children = JSON.stringify([
        { text: 'A', bgColor: '#f00' },
        { text: 'B', bgColor: '#0f0' },
      ])
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'flex', data: { children, direction: 'row' } },
      })
      expect(wrapper.text()).toContain('A')
      expect(wrapper.text()).toContain('B')
    })

    it('应支持 column 方向', () => {
      const children = JSON.stringify([{ text: 'X' }])
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'flex', data: { children, direction: 'column', justify: 'center', align: 'center' } },
      })
      expect(wrapper.text()).toContain('X')
    })
  })

  describe('notice 类型', () => {
    it('应渲染公告栏', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'notice', data: { text: '系统公告', icon: '📢' } },
      })
      expect(wrapper.text()).toContain('系统公告')
      expect(wrapper.text()).toContain('📢')
    })

    it('默认图标应为 📢', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'notice', data: { text: 'test' } },
      })
      expect(wrapper.text()).toContain('📢')
    })
  })

  describe('search-bar 类型', () => {
    it('应渲染搜索栏', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'search-bar', data: { placeholder: '搜索内容' } },
      })
      expect(wrapper.text()).toContain('搜索内容')
      expect(wrapper.text()).toContain('🔍')
    })

    it('圆角样式应设置 borderRadius', () => {
      const wrapper = mount(LayoutBlocks, {
        props: { type: 'search-bar', data: { shape: 'round' } },
      })
      // search-bar 有两层 div，borderRadius 在内层
      const allDivs = wrapper.findAll('div')
      const innerDiv = allDivs[allDivs.length - 1]
      expect(innerDiv.element.style.borderRadius).toBe('20px')
    })
  })
})
