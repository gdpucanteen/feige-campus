/**
 * 低代码文本组件用例：无截断（纯文本）、lines>0、ellipsis 兜底、
 * clampStyle 行数注入——分支与样式双覆盖。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeText from './LowcodeText.vue'

describe('LowcodeText', () => {
  it('未指定 lines/ellipsis：渲染纯 text，不加 clamp 容器', () => {
    const wrapper = mount(LowcodeText, { props: { content: '普通文本' } })
    expect(wrapper.text()).toBe('普通文本')
    expect(wrapper.find('.lowcode-text__clamp').exists()).toBe(false)
  })

  it('lines>0：clamp 容器携带 -webkit-line-clamp 行数', () => {
    const wrapper = mount(LowcodeText, { props: { content: '长文本', lines: 3 } })
    const clamped = wrapper.find('.lowcode-text__clamp')
    expect(clamped.exists()).toBe(true)
    expect(clamped.attributes('style')).toContain('-webkit-line-clamp: 3')
  })

  it('ellipsis=true 且无 lines：按默认 1 行截断', () => {
    const wrapper = mount(LowcodeText, { props: { content: '长文本', ellipsis: true } })
    expect(wrapper.find('.lowcode-text__clamp').exists()).toBe(true)
    expect(wrapper.find('.lowcode-text__clamp').attributes('style')).toContain('-webkit-line-clamp: 1')
  })
})
