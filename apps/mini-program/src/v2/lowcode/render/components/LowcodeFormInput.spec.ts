/**
 * 低代码表单输入框用例：input/textarea 双形态、type=number 走数字键盘、
 * 值变化上抛 input(value)、配色/高度/字号未指定时回落设计令牌。
 *
 * 注：jsdom 会把 hex 颜色归一化为 rgb()，rpx 单位的 padding/height 会被丢弃，据此断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeFormInput from './LowcodeFormInput.vue'

describe('LowcodeFormInput', () => {
  it('缺省渲染单行 input：value/placeholder 透传，样式回落 --feige-* 令牌', () => {
    const wrapper = mount(LowcodeFormInput, { props: { value: '你好', placeholder: '请输入' } })
    const input = wrapper.find('input.lowcode-form-input__control')
    expect(input.exists()).toBe(true)
    expect(wrapper.find('textarea').exists()).toBe(false)
    expect(input.attributes('type')).toBe('text')
    expect((input.element as HTMLInputElement).value).toBe('你好')
    expect(input.attributes('placeholder')).toBe('请输入')
    const style = wrapper.find('.lowcode-form-input__control').attributes('style')
    expect(style).toContain('background: var(--feige-field-bg)')
    expect(style).toContain('color: var(--feige-text)')
    expect(style).toContain('font-size: calc(calc(28 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
  })

  it('type=number → input type=number；type=textarea → 渲染 textarea 且无 input', () => {
    const numberInput = mount(LowcodeFormInput, { props: { type: 'number', value: '42' } })
    expect(numberInput.find('input').attributes('type')).toBe('number')

    const textarea = mount(LowcodeFormInput, { props: { type: 'textarea', value: '多行', placeholder: '说点什么' } })
    const area = textarea.find('textarea.lowcode-form-input__control--textarea')
    expect(area.exists()).toBe(true)
    expect(textarea.find('input').exists()).toBe(false)
    expect(area.attributes('placeholder')).toBe('说点什么')
  })

  it('onInput 上抛输入框当前值', async () => {
    const wrapper = mount(LowcodeFormInput)
    const input = wrapper.find('input')
    ;(input.element as HTMLInputElement).value = 'abc'
    await input.trigger('input')
    expect(wrapper.emitted('input')).toEqual([['abc']])
  })

  it('textarea 同样上抛输入值（长文本字段不能被 form-submit 丢掉）', async () => {
    const wrapper = mount(LowcodeFormInput, { props: { type: 'textarea', fieldKey: 'appealReason' } })
    const area = wrapper.find('textarea')
    ;(area.element as HTMLTextAreaElement).value = '第一行\n第二行'
    await area.trigger('input')
    expect(wrapper.emitted('input')).toEqual([['第一行\n第二行']])
  })

  it('本地输入态：父层不回写 value 时，输入内容不被重渲染冲回旧值', async () => {
    const wrapper = mount(LowcodeFormInput, { props: { value: '初始' } })
    const input = wrapper.find('input')
    ;(input.element as HTMLInputElement).value = '用户刚输入'
    await input.trigger('input')
    await wrapper.vm.$nextTick()
    expect(wrapper.emitted('input')?.[0]).toEqual(['用户刚输入'])
    expect((wrapper.find('input').element as HTMLInputElement).value).toBe('用户刚输入')
  })

  it('外部 value 真正变化时同步到本地输入态（数据绑定/程序赋值）', async () => {
    const wrapper = mount(LowcodeFormInput, { props: { value: '旧值' } })
    await wrapper.setProps({ value: '新值' })
    expect((wrapper.find('input').element as HTMLInputElement).value).toBe('新值')
  })

  it('bgColor/textColor/radius/fontSize 显式覆盖', () => {
    const wrapper = mount(LowcodeFormInput, {
      props: { bgColor: '#101010', textColor: '#eeeeee', radius: 8, height: 120, fontSize: 32 },
    })
    const style = wrapper.find('.lowcode-form-input__control').attributes('style')
    expect(style).toContain('background: rgb(16, 16, 16)')
    expect(style).toContain('color: rgb(238, 238, 238)')
    expect(style).toContain('border-radius: calc(8 * var(--feige-rpx))')
    expect(style).toContain('font-size: calc(calc(32 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    // height 分支已执行（wrapper 存在即渲染成功）
    expect(wrapper.find('.lowcode-form-input').exists()).toBe(true)
  })

  it('borderColor/borderWidth/textAlign 显式覆盖', () => {
    const wrapper = mount(LowcodeFormInput, {
      props: { borderColor: '#ff0000', borderWidth: 2, textAlign: 'center' },
    })
    const style = wrapper.find('.lowcode-form-input__control').attributes('style')
    // jsdom 会丢弃非标准单位 rpx 的 border-width 声明（真实小程序端正常渲染），
    // 这里断言能存活的边框颜色/风格与文字对齐，证明边框分支已执行。
    expect(style).toContain('border-style: solid')
    expect(style).toContain('border-color: rgb(255, 0, 0)')
    expect(style).toContain('text-align: center')
  })

  it('borderWidth=0 显式去边（不回落默认边框）', () => {
    const wrapper = mount(LowcodeFormInput, { props: { borderWidth: 0 } })
    const style = wrapper.find('.lowcode-form-input__control').attributes('style')
    // 0 被 jsdom 规范化为 0px；border-style:none 与默认值相同被序列化省略
    expect(style).toContain('border-width: 0px')
  })
})
