/**
 * 低代码表单按钮用例：文案直出、缺省走 --feige-cta/--feige-on-cta/全圆角/30 字号，
 * radius/height/fontSize/fontWeight/bgColor/textColor 覆盖口径。
 *
 * 注：jsdom 会把 hex 颜色归一化为 rgb()，据此断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeFormButton from './LowcodeFormButton.vue'

describe('LowcodeFormButton', () => {
  it('缺省口径：CTA 令牌 + --feige-on-cta 字色 + 全圆角 + 30 字号', () => {
    const wrapper = mount(LowcodeFormButton, { props: { label: '提交' } })
    expect(wrapper.text()).toBe('提交')
    const style = wrapper.attributes('style')
    expect(style).toContain('background: var(--feige-cta)')
    expect(style).toContain('color: var(--feige-on-cta)')
    expect(style).toContain('border-radius: var(--feige-radius-full)')
    expect(style).toContain('font-size: calc(calc(30 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    // 未指定 height/fontWeight 时不写入对应内联样式
    expect(style).not.toContain('height:')
    expect(style).not.toContain('font-weight:')
  })

  it('label 缺省：按钮存在但无文案', () => {
    const wrapper = mount(LowcodeFormButton)
    expect(wrapper.find('.lowcode-form-button').exists()).toBe(true)
    expect(wrapper.text()).toBe('')
  })

  it('覆盖口径：bgColor/textColor/radius/height/fontSize/fontWeight 全写入', () => {
    const wrapper = mount(LowcodeFormButton, {
      props: { label: '立即报名', bgColor: '#0055ff', textColor: '#000000', radius: 8, height: 96, fontSize: 32, fontWeight: '700' },
    })
    const style = wrapper.attributes('style')
    expect(style).toContain('background: rgb(0, 85, 255)')
    expect(style).toContain('color: rgb(0, 0, 0)')
    expect(style).toContain('border-radius: calc(8 * var(--feige-rpx))')
    expect(style).toContain('font-size: calc(calc(32 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(style).toContain('font-weight: 700')
    expect(wrapper.text()).toBe('立即报名')
  })

  it('loading：aria-busy/aria-disabled 真值，文案保留且出现 spinner', () => {
    const wrapper = mount(LowcodeFormButton, { props: { label: '保存隐私设置', loading: true } })
    expect(wrapper.attributes('aria-busy')).toBe('true')
    expect(wrapper.attributes('aria-disabled')).toBe('true')
    expect(wrapper.text()).toContain('保存隐私设置')
    expect(wrapper.text()).toContain('◌')
    expect(wrapper.classes()).toContain('lowcode-form-button--loading')
  })

  it('描边按钮：borderWidth>0 才写入边框；未指定不写内联边框', () => {
    const plain = mount(LowcodeFormButton, { props: { label: '无描边' } })
    expect(plain.attributes('style')).not.toContain('border-style: solid')
    const outlined = mount(LowcodeFormButton, {
      props: { label: '描边', bgColor: 'transparent', borderColor: '#0055ff', borderWidth: 2 },
    })
    // jsdom 会丢弃非标准单位 rpx 的 border-width 声明；断言存活的颜色/风格证明描边分支已执行
    const style = outlined.attributes('style')
    expect(style).toContain('border-style: solid')
    expect(style).toContain('border-color: rgb(0, 85, 255)')
  })
})
