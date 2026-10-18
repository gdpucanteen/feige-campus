/**
 * 低代码活动倒计时用例：剩余时长 hh:mm:ss 格式化、prefixText 前缀、到期"已结束"兜底、
 * 挂载后按秒刷新、卸载清理定时器。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import LowcodeActivityCountdown from './LowcodeActivityCountdown.vue'

describe('LowcodeActivityCountdown', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-10-14T12:00:00.000Z'))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('剩余 > 0：hh:mm:ss 两位补零，前缀直出', () => {
    // 距结束还有 1 小时 2 分 3 秒
    const wrapper = mount(LowcodeActivityCountdown, {
      props: { endsAt: '2026-10-14T13:02:03.000Z', prefixText: '距结束 ' },
    })
    expect(wrapper.find('.lowcode-countdown').text()).toBe('距结束 01:02:03')
  })

  it('不足 1 分钟：分秒补零（00:mm:ss）', () => {
    const wrapper = mount(LowcodeActivityCountdown, { props: { endsAt: '2026-10-14T12:00:45.000Z' } })
    expect(wrapper.find('.lowcode-countdown').text()).toBe('00:00:45')
  })

  it('已到期：显示"已结束"，不下溢为负数', () => {
    const wrapper = mount(LowcodeActivityCountdown, { props: { endsAt: '2026-10-14T11:00:00.000Z' } })
    expect(wrapper.find('.lowcode-countdown').text()).toBe('已结束')
  })

  it('非法 endsAt：Date.parse 非有限值 → NaN 比较为 false → "已结束"', () => {
    const wrapper = mount(LowcodeActivityCountdown, { props: { endsAt: 'not-a-date' } })
    expect(wrapper.find('.lowcode-countdown').text()).toBe('已结束')
  })

  it('每秒推进：定时器触发后剩余时长重算', async () => {
    const wrapper = mount(LowcodeActivityCountdown, { props: { endsAt: '2026-10-14T12:01:00.000Z' } })
    expect(wrapper.find('.lowcode-countdown').text()).toBe('00:01:00')
    vi.advanceTimersByTime(1000)
    await nextTick()
    expect(wrapper.find('.lowcode-countdown').text()).toBe('00:00:59')
    vi.advanceTimersByTime(59_000)
    await nextTick()
    expect(wrapper.find('.lowcode-countdown').text()).toBe('已结束')
  })

  it('卸载即清理定时器：无残留 interval', () => {
    const wrapper = mount(LowcodeActivityCountdown, { props: { endsAt: '2026-10-14T13:00:00.000Z' } })
    expect(vi.getTimerCount()).toBe(1)
    wrapper.unmount()
    expect(vi.getTimerCount()).toBe(0)
  })
})
