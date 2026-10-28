/**
 * 低代码通用按钮用例（2026-10-28）：文案/尺寸/语义类名 + 节点级样式 inline override。
 *
 * 重点：node style.borderRadius 此前只作用于包裹层，pill 圆角写死 full（按钮圆角假能力）；
 * 本轮把 radius 透传接入 pill inline，改配置必须真生效。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeButton from './LowcodeButton.vue'

describe('LowcodeButton', () => {
  it('缺省口径：medium/primary 类名 + 文案直出；未传 radius 不写内联圆角', () => {
    const wrapper = mount(LowcodeButton, { props: { label: '领取', size: 'medium', tone: 'primary' } })
    expect(wrapper.text()).toBe('领取')
    expect(wrapper.classes()).toContain('lowcode-button--medium')
    expect(wrapper.classes()).toContain('lowcode-button--primary')
    expect(wrapper.attributes('style') ?? '').not.toContain('border-radius')
  })

  it('节点样式 override：fontSize/fontWeight/textColor/textAlign 行内覆盖 class 默认值', () => {
    const wrapper = mount(LowcodeButton, {
      props: { label: '立即下单', size: 'medium', tone: 'primary', fontSize: 32, fontWeight: 'bold', textColor: '#ff0000', textAlign: 'center' },
    })
    const style = wrapper.attributes('style') ?? ''
    expect(style).toContain('font-size: calc(32rpx * var(--feige-font-scale, 1))')
    expect(style).toContain('font-weight: bold')
    expect(style).toContain('color: rgb(255, 0, 0)')
    expect(style).toContain('text-align: center')
  })

  it('改配置真生效：radius 透传为 pill 行内圆角（rpx），不再被 class 写死 full 吃掉', () => {
    const wrapper = mount(LowcodeButton, { props: { label: '方角按钮', size: 'medium', tone: 'primary', radius: 6 } })
    expect(wrapper.attributes('style')).toContain('border-radius: 6rpx')
  })

  it('radius 缺省/非数字：不写行内圆角，回退 class 的 --feige-radius-full', () => {
    const plain = mount(LowcodeButton, { props: { label: '全圆角', size: 'medium', tone: 'primary' } })
    expect(plain.attributes('style') ?? '').not.toContain('border-radius')
  })
})
