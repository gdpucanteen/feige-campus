/**
 * ListBlocks.vue 渲染器组件测试
 * 覆盖: post-list/product-card/ranking/step-guide/data-stats
 */
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import { ElTag } from 'element-plus'
import { createI18n } from 'vue-i18n'
import ListBlocks from './ListBlocks.vue'

const i18n = createI18n({
  legacy: false,
  locale: 'zh',
  messages: {
    zh: {
      '用户': '用户',
      '示例帖子标题': '示例帖子标题',
      '这是帖子的摘要内容，支持多行文字展示...': '这是帖子的摘要内容，支持多行文字展示...',
      '分': '分',
    },
  },
})

const globalConfig = {
  global: {
    components: { ElTag },
    plugins: [i18n],
  },
}

describe('ListBlocks 渲染器', () => {
  describe('post-list 类型', () => {
    it('应渲染 3 个帖子卡片', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'post-list', data: {} },
        ...globalConfig,
      })
      const cards = wrapper.findAll('div').filter(d => d.text().includes('示例帖子标题'))
      expect(cards.length).toBeGreaterThanOrEqual(3)
    })

    it('应显示作者信息', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'post-list', data: { showAuthor: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('用户1')
    })

    it('应显示统计信息', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'post-list', data: { showStats: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('👍')
    })
  })

  describe('product-card 类型', () => {
    it('应渲染商品列表', () => {
      const products = JSON.stringify([
        { title: '商品A', price: 9.9, image: 'a.jpg', tag: '热卖' },
        { title: '商品B', price: 19.9 },
      ])
      const wrapper = mount(ListBlocks, {
        props: { type: 'product-card', data: { products, columns: 2, showPrice: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('商品A')
      expect(wrapper.text()).toContain('商品B')
      expect(wrapper.text()).toContain('9.9')
    })

    it('应显示标签', () => {
      const products = JSON.stringify([{ title: 'A', price: 10, tag: '新品' }])
      const wrapper = mount(ListBlocks, {
        props: { type: 'product-card', data: { products, showTag: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('新品')
    })

    it('无图片时显示占位符', () => {
      const products = JSON.stringify([{ title: 'A', price: 10 }])
      const wrapper = mount(ListBlocks, {
        props: { type: 'product-card', data: { products } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('📦')
    })
  })

  describe('ranking 类型', () => {
    it('应渲染排行榜标题', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: { title: '积分榜', limit: 3 } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('积分榜')
    })

    it('limit 超过 5 应截断为 5', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: { limit: 10 } },
        ...globalConfig,
      })
      // 排行榜渲染 5 个用户 (用户1 ~ 用户5)
      for (let i = 1; i <= 5; i++) {
        expect(wrapper.text()).toContain(`用户${i}`)
      }
    })

    it('limit 为 3 应只渲染 3 个', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: { limit: 3 } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('用户1')
      expect(wrapper.text()).toContain('用户3')
      expect(wrapper.text()).not.toContain('用户4')
    })

    it('应显示头像', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: { limit: 2, showAvatar: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('U1')
      expect(wrapper.text()).toContain('U2')
    })

    it('应显示积分', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: { limit: 2, showScore: true } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('分')
    })

    it('默认 limit 应为 10 但截断为 5', () => {
      const wrapper = mount(ListBlocks, {
        props: { type: 'ranking', data: {} },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('用户5')
      expect(wrapper.text()).not.toContain('用户6')
    })
  })

  describe('step-guide 类型', () => {
    it('应渲染步骤指引', () => {
      const steps = JSON.stringify([
        { title: '步骤1', desc: '描述1' },
        { title: '步骤2', desc: '描述2' },
      ])
      const wrapper = mount(ListBlocks, {
        props: { type: 'step-guide', data: { steps } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('步骤1')
      expect(wrapper.text()).toContain('步骤2')
      expect(wrapper.text()).toContain('描述1')
      expect(wrapper.text()).toContain('描述2')
    })

    it('应显示步骤序号', () => {
      const steps = JSON.stringify([{ title: 'A', desc: 'a' }])
      const wrapper = mount(ListBlocks, {
        props: { type: 'step-guide', data: { steps } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('1')
    })

    it('应显示步骤图标', () => {
      const steps = JSON.stringify([{ title: 'A', desc: 'a', icon: '🎯' }])
      const wrapper = mount(ListBlocks, {
        props: { type: 'step-guide', data: { steps } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('🎯')
    })
  })

  describe('data-stats 类型', () => {
    it('应渲染统计数据', () => {
      const stats = JSON.stringify([
        { icon: '👥', value: 1000, unit: '人', label: '总用户' },
        { icon: '📝', value: 500, unit: '篇', label: '总帖子' },
      ])
      const wrapper = mount(ListBlocks, {
        props: { type: 'data-stats', data: { stats, columns: 2 } },
        ...globalConfig,
      })
      expect(wrapper.text()).toContain('总用户')
      expect(wrapper.text()).toContain('1000')
      expect(wrapper.text()).toContain('总帖子')
      expect(wrapper.text()).toContain('500')
    })
  })
})
