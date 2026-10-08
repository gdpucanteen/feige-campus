/**
 * 低代码数据卡片用例：title/name 兜底、description/content 兜底、status/date 摘要、
 * 非字符串/数字字段与缺省 data 的展示口径（不发明摘要）。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeDataCard from './LowcodeDataCard.vue'

describe('LowcodeDataCard', () => {
  it('title 优先 title 字段，缺省回落 name，再缺省"数据卡片"', () => {
    const byTitle = mount(LowcodeDataCard, { props: { data: { title: '公告', name: '备选' } } })
    expect(byTitle.find('.lowcode-data-card__title').text()).toBe('公告')

    const byName = mount(LowcodeDataCard, { props: { data: { name: '校园活动' } } })
    expect(byName.find('.lowcode-data-card__title').text()).toBe('校园活动')

    const fallback = mount(LowcodeDataCard)
    expect(fallback.find('.lowcode-data-card__title').text()).toBe('数据卡片')
    expect(fallback.find('.lowcode-data-card__subtitle').exists()).toBe(false)
    expect(fallback.find('.lowcode-data-card__meta').exists()).toBe(false)
  })

  it('subtitle 取 description/content，meta 取 status/date；数字可展示，对象字段不展示', () => {
    const wrapper = mount(LowcodeDataCard, {
      props: {
        data: {
          title: '周赛',
          description: '本周日开赛',
          status: '报名中',
          count: 42,
          nested: { deep: true },
        },
      },
    })
    expect(wrapper.find('.lowcode-data-card__subtitle').text()).toBe('本周日开赛')
    expect(wrapper.find('.lowcode-data-card__meta').text()).toBe('报名中')
    expect(wrapper.text()).not.toContain('42')
    expect(wrapper.text()).not.toContain('[object')
  })

  it('subtitle 缺 description 时回落 content；meta 缺 status 时回落 date', () => {
    const wrapper = mount(LowcodeDataCard, {
      props: { data: { content: '正文兜底', date: '2026-10-05' } },
    })
    expect(wrapper.find('.lowcode-data-card__subtitle').text()).toBe('正文兜底')
    expect(wrapper.find('.lowcode-data-card__meta').text()).toBe('2026-10-05')
  })
})
