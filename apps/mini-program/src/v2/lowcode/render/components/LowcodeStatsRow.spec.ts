/**
 * 低代码数据统计行用例：横/纵布局类切换、非对象条目过滤、非字符串值 String 化兜底、
 * 数字字号/颜色/字重与标签样式覆盖、背景缺省口径。
 *
 * 注：jsdom 把 hex 归一化为 rgb()、丢弃 rpx 单位的 padding，据此断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeStatsRow from './LowcodeStatsRow.vue'

describe('LowcodeStatsRow', () => {
  it('缺省横向布局；空 stats 不渲染条目', () => {
    const wrapper = mount(LowcodeStatsRow)
    expect(wrapper.classes()).toContain('lowcode-stats-row--horizontal')
    expect(wrapper.findAll('.lowcode-stats-row__item')).toHaveLength(0)
    expect(wrapper.attributes('style')).toContain('background-color: transparent')
    expect(wrapper.attributes('style')).toContain('padding: 0')
  })

  it('layout=vertical → 纵向类', () => {
    const wrapper = mount(LowcodeStatsRow, { props: { layout: 'vertical' } })
    expect(wrapper.classes()).toContain('lowcode-stats-row--vertical')
  })

  it('stats 渲染 value/label；非对象条目被过滤，非字符串值 String 化兜底', () => {
    const wrapper = mount(LowcodeStatsRow, {
      props: {
        stats: [
          { value: '12', label: '粉丝' },
          null,
          { value: 3, label: null },
        ] as never,
      },
    })
    const items = wrapper.findAll('.lowcode-stats-row__item')
    expect(items).toHaveLength(2)
    expect(items[0]!.find('.lowcode-stats-row__value').text()).toBe('12')
    expect(items[0]!.find('.lowcode-stats-row__label').text()).toBe('粉丝')
    expect(items[1]!.find('.lowcode-stats-row__value').text()).toBe('3')
    expect(items[1]!.find('.lowcode-stats-row__label').text()).toBe('')
  })

  it('数字/标签样式覆盖：valueColor/valueSize/valueWeight/labelColor/labelSize/bgColor', () => {
    const wrapper = mount(LowcodeStatsRow, {
      props: {
        stats: [{ value: '9', label: '获赞' }],
        valueColor: '#ff5500',
        valueSize: 48,
        valueWeight: 800,
        labelColor: '#999999',
        labelSize: 20,
        bgColor: '#f7f7f7',
        padding: 16,
      },
    })
    const valueStyle = wrapper.find('.lowcode-stats-row__value').attributes('style')
    expect(valueStyle).toContain('color: rgb(255, 85, 0)')
    expect(valueStyle).toContain('font-size: calc(calc(48 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(valueStyle).toContain('font-weight: 800')
    const labelStyle = wrapper.find('.lowcode-stats-row__label').attributes('style')
    expect(labelStyle).toContain('color: rgb(153, 153, 153)')
    expect(labelStyle).toContain('font-size: calc(calc(20 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(wrapper.attributes('style')).toContain('background-color: rgb(247, 247, 247)')
  })

  it('缺省样式口径：--feige-* 令牌 + valueWeight 700', () => {
    const wrapper = mount(LowcodeStatsRow, { props: { stats: [{ value: '1', label: '帖子' }] } })
    expect(wrapper.find('.lowcode-stats-row__value').attributes('style')).toContain('color: var(--feige-text)')
    expect(wrapper.find('.lowcode-stats-row__value').attributes('style')).toContain('font-weight: 700')
    expect(wrapper.find('.lowcode-stats-row__label').attributes('style')).toContain('color: var(--feige-text-secondary)')
    expect(wrapper.find('.lowcode-stats-row__value').attributes('style')).toContain('font-size: calc(calc(40 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
  })
})
