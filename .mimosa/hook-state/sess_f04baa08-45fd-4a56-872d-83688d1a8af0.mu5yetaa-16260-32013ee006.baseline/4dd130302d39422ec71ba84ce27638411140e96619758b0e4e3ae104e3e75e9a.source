/**
 * CardBlocks.vue 渲染器组件测试
 * 覆盖: user-card/countdown/coupon/activity-card/float-button
 */
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import CardBlocks from './CardBlocks.vue'

// Mock vue-i18n
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

import { vi } from 'vitest'

describe('CardBlocks 渲染器', () => {
  describe('user-card 类型', () => {
    it('应渲染用户卡片', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'user-card', data: { showAvatar: true, showNickname: true } },
      })
      expect(wrapper.text()).toContain('用户昵称')
    })

    it('应显示积分', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'user-card', data: { showScore: true } },
      })
      expect(wrapper.text()).toContain('积分')
      expect(wrapper.text()).toContain('1000')
    })

    it('应显示等级', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'user-card', data: { showLevel: true, level: 5 } },
      })
      expect(wrapper.text()).toContain('Lv.5')
    })

    it('不显示头像时不应渲染头像区域', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'user-card', data: { showAvatar: false, showNickname: true } },
      })
      // 头像区域包含 "U" 字母
      const avatarElements = wrapper.findAll('div').filter(d => d.text().trim() === 'U')
      expect(avatarElements).toHaveLength(0)
    })
  })

  describe('countdown 类型', () => {
    it('应渲染倒计时标签', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'countdown', data: { label: '距开始还有' } },
      })
      expect(wrapper.text()).toContain('距开始还有')
      expect(wrapper.text()).toContain('00:00:00')
    })
  })

  describe('coupon 类型', () => {
    it('应渲染优惠券信息', () => {
      const wrapper = mount(CardBlocks, {
        props: {
          type: 'coupon',
          data: { amount: 50, unit: '元', title: '满减券', desc: '满100减50' },
        },
      })
      expect(wrapper.text()).toContain('50')
      expect(wrapper.text()).toContain('满减券')
      expect(wrapper.text()).toContain('满100减50')
    })

    it('过期优惠券透明度应为 0.5', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'coupon', data: { amount: 10, title: 'test', expired: true } },
      })
      const rootDiv = wrapper.find('div')
      expect(rootDiv.element.style.opacity).toBe('0.5')
    })
  })

  describe('activity-card 类型', () => {
    it('应渲染活动卡片', () => {
      const wrapper = mount(CardBlocks, {
        props: {
          type: 'activity-card',
          data: { title: '校园活动', desc: '精彩活动', startTime: '2026-01-01', location: '操场', joinCount: 42 },
        },
      })
      expect(wrapper.text()).toContain('校园活动')
      expect(wrapper.text()).toContain('精彩活动')
      expect(wrapper.text()).toContain('2026-01-01')
      expect(wrapper.text()).toContain('操场')
      expect(wrapper.text()).toContain('42')
    })

    it('无图片时应显示占位符', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'activity-card', data: { title: 'test' } },
      })
      expect(wrapper.text()).toContain('🎯')
    })

    it('有图片时应渲染 img', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'activity-card', data: { title: 'test', image: 'https://example.com/p.jpg' } },
      })
      const img = wrapper.find('img')
      expect(img.exists()).toBe(true)
      expect(img.attributes('src')).toBe('https://example.com/p.jpg')
    })
  })

  describe('float-button 类型', () => {
    it('应渲染悬浮按钮', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'float-button', data: { icon: '📌', size: 56 } },
      })
      expect(wrapper.text()).toContain('📌')
    })

    it('默认图标应为 ➕', () => {
      const wrapper = mount(CardBlocks, {
        props: { type: 'float-button', data: {} },
      })
      expect(wrapper.text()).toContain('➕')
    })
  })
})
