/**
 * 低代码单选设置组（2026-11-10）：私信权限四档、通知范围等"多选一"必须由真实控件承载。
 *
 * 重点：点已选中项不重复上抛；切换立即上抛字符串值；空 value 选项被过滤；
 * 横向/纵向布局与节点样式真实生效。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeRadioGroup from './LowcodeRadioGroup.vue'

const options = [
  { value: 'EVERYONE', label: '所有人', hint: '任何登录用户都可以私信你' },
  { value: 'VERIFIED_ONLY', label: '仅认证用户' },
  { value: 'FOLLOWERS_ONLY', label: '仅关注我的人' },
  { value: 'NONE', label: '不接收' },
]

describe('LowcodeRadioGroup', () => {
  it('渲染全部选项并标记当前值；点击未选项上抛一次，点已选项不再上抛', async () => {
    const wrapper = mount(LowcodeRadioGroup, { props: { label: '谁可以私信我', value: 'EVERYONE', options } })
    expect(wrapper.findAll('.lowcode-radio-group__item')).toHaveLength(4)
    expect(wrapper.findAll('.lowcode-radio-group__item')[0].classes()).toContain('is-active')

    await wrapper.findAll('.lowcode-radio-group__item')[2].trigger('tap')
    expect(wrapper.emitted('change')).toEqual([['FOLLOWERS_ONLY']])

    await wrapper.findAll('.lowcode-radio-group__item')[2].trigger('tap')
    expect(wrapper.emitted('change')).toHaveLength(1)
  })

  it('空 value 选项被过滤，label 缺省回退 value', () => {
    const wrapper = mount(LowcodeRadioGroup, {
      props: { label: '范围', options: [{ value: '', label: '坏选项' }, { value: 'OK' }] },
    })
    expect(wrapper.findAll('.lowcode-radio-group__item')).toHaveLength(1)
    expect(wrapper.text()).toContain('OK')
  })

  it('horizontal 方向与节点样式（背景/边框/圆角/选中色）落到行内', () => {
    const wrapper = mount(LowcodeRadioGroup, {
      props: {
        label: '可见范围',
        value: 'OK',
        direction: 'horizontal',
        options: [{ value: 'OK', label: '公开' }, { value: 'NO', label: '隐藏' }],
        bgColor: '#101820',
        borderColor: '#ff0000',
        borderWidth: 2,
        radius: 12,
        accentColor: '#0000ff',
      },
    })
    expect(wrapper.find('.lowcode-radio-group__list').classes()).toContain('is-horizontal')
    const style = wrapper.attributes('style') ?? ''
    expect(style).toContain('background-color: rgb(16, 24, 32)')
    // rpx 不是 jsdom 可识别的 CSS 单位，border 简写会被丢弃；真机由 Taro 转换后生效。
    expect(style).toContain('border-radius: calc(12 * var(--feige-rpx))')
    const active = wrapper.findAll('.lowcode-radio-group__item')[0]
    expect(active.attributes('style') ?? '').toContain('border-color: rgb(0, 0, 255)')
  })
})
