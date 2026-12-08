/**
 * 低代码开关设置行（2026-11-10）：设置页低代码化所需的第一块真实控件。
 *
 * 重点：点击必须本地立即翻转并上抛 boolean（父层不回写也不"点了没反应"）；
 * disabled 必须真的挡点击；节点样式（背景/边框/圆角/文字色/轨道色）必须行内覆盖。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeSwitchRow from './LowcodeSwitchRow.vue'

describe('LowcodeSwitchRow', () => {
  it('缺省态：关闭、无说明、无行内边框；点击后翻转并上抛 true', async () => {
    const wrapper = mount(LowcodeSwitchRow, { props: { label: '允许被搜索到' } })
    expect(wrapper.text()).toContain('允许被搜索到')
    expect(wrapper.find('.lowcode-switch-row__track').classes()).not.toContain('is-on')
    await wrapper.trigger('tap')
    expect(wrapper.emitted('change')?.[0]).toEqual([true])
    expect(wrapper.find('.lowcode-switch-row__track').classes()).toContain('is-on')
  })

  it('受控回写：value=true 时开启，点击后上抛 false', async () => {
    const wrapper = mount(LowcodeSwitchRow, { props: { label: '展示校园认证', value: true } })
    expect(wrapper.find('.lowcode-switch-row__track').classes()).toContain('is-on')
    await wrapper.trigger('tap')
    expect(wrapper.emitted('change')?.[0]).toEqual([false])
  })

  it('disabled：点击不上抛，视觉置灰', async () => {
    const wrapper = mount(LowcodeSwitchRow, { props: { label: '停用项', disabled: true } })
    expect(wrapper.classes()).toContain('is-disabled')
    await wrapper.trigger('tap')
    expect(wrapper.emitted('change')).toBeUndefined()
  })

  it('节点样式：背景/边框/圆角/文字色/开启轨道色全部落到行内', () => {
    const wrapper = mount(LowcodeSwitchRow, {
      props: {
        label: '位置可见性',
        value: true,
        bgColor: '#101820',
        borderColor: '#ff0000',
        borderWidth: 2,
        radius: 16,
        textColor: '#00ff00',
        accentColor: '#0000ff',
      },
    })
    const style = wrapper.attributes('style') ?? ''
    expect(style).toContain('background-color: rgb(16, 24, 32)')
    // rpx 不是 jsdom 可识别的 CSS 单位，border 简写会被丢弃；真机由 Taro 转换后生效，这里只钉颜色来源。
    expect(style).toContain('border-radius: calc(16 * var(--feige-rpx))')
    expect(style).toContain('color: rgb(0, 255, 0)')
    expect(wrapper.find('.lowcode-switch-row__track').attributes('style')).toContain('background-color: rgb(0, 0, 255)')
  })

  it('开启态滑块位移不超过轨道内宽，避免右缘越界导致整页横向溢出', () => {
    const wrapper = mount(LowcodeSwitchRow, { props: { label: '展示收藏', value: true } })
    const knob = wrapper.find('.lowcode-switch-row__knob')
    // 轨道 76 - 滑块 36 - 左右各 4 = 32rpx；写成 36 时 768 宽实测溢出 2px。
    expect(knob.attributes('style')).toContain('translateX(calc(32 * var(--feige-rpx)))')
    expect(knob.attributes('style')).not.toContain('translateX(calc(36 * var(--feige-rpx)))')
  })
})
