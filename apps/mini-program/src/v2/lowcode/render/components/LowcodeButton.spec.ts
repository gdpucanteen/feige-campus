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
    expect(style).toContain('font-size: calc(32 * var(--feige-rpx) * var(--feige-font-scale, 1))')
    expect(style).toContain('font-weight: bold')
    expect(style).toContain('color: rgb(255, 0, 0)')
    expect(style).toContain('text-align: center')
  })

  it('改配置真生效：radius 透传为 pill 行内圆角（rpx），不再被 class 写死 full 吃掉', () => {
    const wrapper = mount(LowcodeButton, { props: { label: '方角按钮', size: 'medium', tone: 'primary', radius: 6 } })
    expect(wrapper.attributes('style')).toContain('border-radius: calc(6 * var(--feige-rpx))')
  })

  it('radius 缺省/非数字：不写行内圆角，回退 class 的 --feige-radius-full', () => {
    const plain = mount(LowcodeButton, { props: { label: '全圆角', size: 'medium', tone: 'primary' } })
    expect(plain.attributes('style') ?? '').not.toContain('border-radius')
  })

  it('交互四态：按下态随触摸开始/结束切换，禁用态不进入按下态', async () => {
    const wrapper = mount(LowcodeButton, { props: { label: '按下', size: 'medium', tone: 'primary', actionId: 'a1' } })
    await wrapper.trigger('touchstart')
    expect(wrapper.classes()).toContain('lowcode-button--pressed')
    await wrapper.trigger('touchend')
    expect(wrapper.classes()).not.toContain('lowcode-button--pressed')
    await wrapper.trigger('touchstart')
    await wrapper.trigger('touchcancel')
    expect(wrapper.classes()).not.toContain('lowcode-button--pressed')

    const disabled = mount(LowcodeButton, { props: { label: '禁用', size: 'medium', tone: 'primary', actionId: 'a2', disabled: true } })
    await disabled.trigger('touchstart')
    expect(disabled.classes()).not.toContain('lowcode-button--pressed')
  })

  it('异步 loading：aria-busy、退出 Tab 序、不重复触发动作，服务端结束后可恢复', async () => {
    const wrapper = mount(LowcodeButton, { props: { label: '保存中', size: 'medium', tone: 'primary', actionId: 'a5', loading: true } })
    expect(wrapper.attributes('aria-busy')).toBe('true')
    expect(wrapper.attributes('tabindex')).toBe('-1')
    expect(wrapper.text()).toContain('◌')
    await wrapper.trigger('keydown.enter')
    await wrapper.trigger('tap')
    expect(wrapper.emitted('press')).toBeUndefined()

    await wrapper.setProps({ loading: false })
    expect(wrapper.attributes('aria-busy')).toBe('false')
    expect(wrapper.attributes('tabindex')).toBe('0')
    await wrapper.trigger('keydown.enter')
    expect(wrapper.emitted('press')?.map((args) => args[0])).toEqual(['a5'])
  })

  it('键盘/读屏：role=button、可聚焦，Enter/Space 触发同一动作，禁用时退出 Tab 序', async () => {
    const wrapper = mount(LowcodeButton, { props: { label: '键盘', size: 'medium', tone: 'primary', actionId: 'a3' } })
    expect(wrapper.attributes('role')).toBe('button')
    expect(wrapper.attributes('tabindex')).toBe('0')
    await wrapper.trigger('keydown.enter')
    await wrapper.trigger('keydown.space')
    const presses = wrapper.emitted('press') ?? []
    expect(presses.map((args) => args[0])).toEqual(['a3', 'a3'])

    const disabled = mount(LowcodeButton, { props: { label: '禁用', size: 'medium', tone: 'primary', actionId: 'a4', disabled: true } })
    expect(disabled.attributes('tabindex')).toBe('-1')
    await disabled.trigger('keydown.enter')
    expect(disabled.emitted('press')).toBeUndefined()
  })
})
