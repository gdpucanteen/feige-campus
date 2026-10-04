/**
 * 低代码徽标组件用例：文本直出 + tone 决定配色类（五种语气全覆盖）。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeBadge from './LowcodeBadge.vue'

describe('LowcodeBadge', () => {
  it.each(['neutral', 'primary', 'success', 'warning', 'danger'])('tone=%s 渲染对应配色类', (tone) => {
    const wrapper = mount(LowcodeBadge, { props: { text: '进行中', tone } })
    expect(wrapper.text()).toBe('进行中')
    expect(wrapper.classes()).toContain(`lowcode-badge--${tone}`)
  })
})
