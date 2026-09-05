/**
 * TextBlocks.vue 渲染器组件测试
 * 覆盖: text/title/button/rich-text/html 五种区块类型
 */
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import TextBlocks from './TextBlocks.vue'

describe('TextBlocks 渲染器', () => {
  describe('text 类型', () => {
    it('应渲染文本内容', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'text', data: { content: 'Hello World' } },
      })
      expect(wrapper.text()).toContain('Hello World')
    })

    it('应应用默认样式', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'text', data: { content: 'test' } },
      })
      const div = wrapper.find('div')
      expect(div.element.style.fontSize).toBe('14px')
      expect(div.element.style.color).toBe('rgb(51, 51, 51)')
      expect(div.element.style.fontWeight).toBe('normal')
      expect(div.element.style.textAlign).toBe('left')
    })

    it('应应用自定义样式', () => {
      const wrapper = mount(TextBlocks, {
        props: {
          type: 'text',
          data: { content: 'big', fontSize: 24, color: '#f00', fontWeight: 'bold', textAlign: 'center', lineHeight: 2, letterSpacing: 3 },
        },
      })
      const div = wrapper.find('div')
      expect(div.element.style.fontSize).toBe('24px')
      expect(div.element.style.color).toBe('rgb(255, 0, 0)')
      expect(div.element.style.fontWeight).toBe('bold')
      expect(div.element.style.textAlign).toBe('center')
    })

    it('应将迁移后的非法数字样式回退为默认值', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'text', data: { content: 'legacy', fontSize: 'invalid', letterSpacing: 'invalid' } },
      })
      const div = wrapper.find('div')
      expect(div.element.style.fontSize).toBe('14px')
      expect(div.element.style.letterSpacing).toBe('0px')
    })
  })

  describe('title 类型', () => {
    it('应渲染标题内容', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'title', data: { content: 'My Title' } },
      })
      expect(wrapper.text()).toContain('My Title')
    })

    it('应渲染副标题', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'title', data: { content: 'Title', subTitle: 'Subtitle', subColor: '#999' } },
      })
      expect(wrapper.text()).toContain('Subtitle')
    })

    it('应渲染分割线', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'title', data: { content: 'Title', showDivider: true, dividerColor: '#eee' } },
      })
      const divs = wrapper.findAll('div')
      // 分割线是最后一个 div，高度为 1px
      const divider = divs[divs.length - 1]
      expect(divider.element.style.height).toBe('1px')
    })
  })

  describe('button 类型', () => {
    it('应渲染按钮文本', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'button', data: { text: 'Click Me' } },
      })
      const btn = wrapper.find('button')
      expect(btn.text()).toBe('Click Me')
    })

    it('全宽按钮宽度应为 100%', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'button', data: { text: 'Full', fullWidth: true } },
      })
      const btn = wrapper.find('button')
      expect(btn.element.style.width).toBe('100%')
    })

    it('圆角按钮 borderRadius 应为 24px', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'button', data: { text: 'Round', round: true } },
      })
      const btn = wrapper.find('button')
      expect(btn.element.style.borderRadius).toBe('24px')
    })
  })

  describe('rich-text 类型', () => {
    it('应渲染净化后的 HTML', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'rich-text', data: { html: '<p>safe content</p>' } },
      })
      expect(wrapper.html()).toContain('safe content')
      expect(wrapper.html()).toContain('<p>')
    })

    it('应移除 XSS 脚本', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'rich-text', data: { html: '<p>safe</p><script>alert(1)</' + 'script>' } },
      })
      expect(wrapper.html()).not.toContain('<script')
      expect(wrapper.html()).toContain('safe')
    })
  })

  describe('html 类型', () => {
    it('应渲染净化后的自定义 HTML', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'html', data: { html: '<div>custom</div>' } },
      })
      expect(wrapper.html()).toContain('custom')
    })

    it('应移除危险标签', () => {
      const wrapper = mount(TextBlocks, {
        props: { type: 'html', data: { html: '<iframe src="evil"></iframe><p>ok</p>' } },
      })
      expect(wrapper.html()).not.toContain('<iframe')
      expect(wrapper.html()).toContain('ok')
    })
  })
})
