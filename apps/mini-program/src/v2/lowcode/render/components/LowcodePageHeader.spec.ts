/**
 * 低代码页面顶栏用例：返回字形两种口径（‹/×）、标题与颜色字号覆盖、左右侧操作区
 * 显隐与 right-tap 事件门槛（无 rightText/rightIcon 时不上抛）、back 事件。
 *
 * 注：@vue/test-utils 对 Boolean props 未显式传值时按 false 装配（VTU 既定行为），
 * 开/关两态一律显式传值；rpx 单位 height 与 border 简写会被 jsdom 丢弃，不做样式断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodePageHeader from './LowcodePageHeader.vue'

describe('LowcodePageHeader', () => {
  it('开启态：返回字形 ‹、标题、无右侧内容不上抛 right-tap', () => {
    const wrapper = mount(LowcodePageHeader, { props: { title: '校园', showBack: true, showBorder: true } })
    expect(wrapper.find('.lowcode-page-header__back').text()).toBe('‹')
    expect(wrapper.find('.lowcode-page-header__title').text()).toBe('校园')
    expect(wrapper.find('.lowcode-page-header__right-text').exists()).toBe(false)
    expect(wrapper.find('.lowcode-page-header__right-icon').exists()).toBe(false)

    wrapper.find('.lowcode-page-header__side--right').trigger('tap')
    expect(wrapper.emitted('right-tap')).toBeUndefined()
  })

  it('backIcon=close → 返回字形 ×', () => {
    const wrapper = mount(LowcodePageHeader, { props: { title: '关闭', showBack: true, backIcon: 'close' } })
    expect(wrapper.find('.lowcode-page-header__back').text()).toBe('×')
  })

  it('showBack=false → 无返回区', () => {
    const wrapper = mount(LowcodePageHeader, { props: { title: '无返回', showBack: false } })
    expect(wrapper.find('.lowcode-page-header__back').exists()).toBe(false)
  })

  it('返回点击上抛 back', () => {
    const wrapper = mount(LowcodePageHeader, { props: { title: '返回', showBack: true } })
    wrapper.find('.lowcode-page-header__back').trigger('tap')
    expect(wrapper.emitted('back')).toHaveLength(1)
  })

  it('rightText → 文案区 + right-tap；rightIcon → 字形 › + right-tap', () => {
    const byText = mount(LowcodePageHeader, { props: { title: '编辑', showBack: true, rightText: '保存' } })
    expect(byText.find('.lowcode-page-header__right-text').text()).toBe('保存')
    expect(byText.find('.lowcode-page-header__right-icon').exists()).toBe(false)
    byText.find('.lowcode-page-header__side--right').trigger('tap')
    expect(byText.emitted('right-tap')).toHaveLength(1)

    const byIcon = mount(LowcodePageHeader, { props: { title: '更多', showBack: true, rightIcon: 'arrow' } })
    expect(byIcon.find('.lowcode-page-header__right-icon').text()).toBe('›')
    expect(byIcon.find('.lowcode-page-header__right-text').exists()).toBe(false)
    byIcon.find('.lowcode-page-header__side--right').trigger('tap')
    expect(byIcon.emitted('right-tap')).toHaveLength(1)
  })

  it('样式覆盖：bgColor/titleColor/titleSize；height/showBorder 分支执行', () => {
    const defaults = mount(LowcodePageHeader, { props: { title: '缺省', showBack: true, showBorder: true } })
    expect(defaults.attributes('style')).toContain('background-color: var(--feige-bg)')
    expect(defaults.find('.lowcode-page-header__title').attributes('style')).toContain('color: var(--feige-text)')
    expect(defaults.find('.lowcode-page-header__title').attributes('style')).toContain('font-size: calc(calc(32 * var(--feige-rpx)) * var(--feige-font-scale, 1))')

    const custom = mount(LowcodePageHeader, {
      props: {
        title: '自定义',
        showBack: true,
        showBorder: false,
        height: 120,
        bgColor: '#ffffff',
        titleColor: '#111111',
        titleSize: 36,
      },
    })
    expect(custom.attributes('style')).toContain('background-color: rgb(255, 255, 255)')
    expect(custom.find('.lowcode-page-header__title').attributes('style')).toContain('color: rgb(17, 17, 17)')
    expect(custom.find('.lowcode-page-header__title').attributes('style')).toContain('font-size: calc(calc(36 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
  })
})
