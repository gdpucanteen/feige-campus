/**
 * 统一状态三组件用例（登录优化批次配套 UI 收口）：加载相位文案缺省走语言包、
 * 空态结构（icon/title/copy/compact/CTA 插槽）、骨架屏两变体与行数。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import FeigeLoading from './FeigeLoading.vue'
import FeigeEmpty from './FeigeEmpty.vue'
import FeigeSkeleton from './FeigeSkeleton.vue'

const taro = vi.hoisted(() => ({
  getCurrentInstance: vi.fn(),
  getStorageSync: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))

describe('FeigeLoading', () => {
  it('缺省文案走语言包（mini.common.loading），spinner 恒在', () => {
    const wrapper = mount(FeigeLoading)
    expect(wrapper.find('.feige-spinner').exists()).toBe(true)
    expect(wrapper.text()).toContain('加载中…')
  })

  it('text 传空串显式隐藏文字（纯 spinner 相位）；传值则透传', () => {
    const wrapper = mount(FeigeLoading, { props: { text: '' } })
    expect(wrapper.find('.feige-spinner').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('加载中')
    const named = mount(FeigeLoading, { props: { text: '正在同步账单' } })
    expect(named.text()).toContain('正在同步账单')
  })
})

describe('FeigeEmpty', () => {
  it('icon + title + copy 结构齐备；compact 档挂类；CTA 走插槽', () => {
    const wrapper = mount(FeigeEmpty, {
      props: { icon: 'feige-i-message-gray', title: '暂无会话', copy: '从新消息页发起聊天', compact: true },
      slots: { default: '<button class="cta-fixture">去发起</button>' },
    })
    expect(wrapper.find('.feige-empty--compact').exists()).toBe(true)
    expect(wrapper.find('.feige-empty__icon .feige-i-message-gray').exists()).toBe(true)
    expect(wrapper.find('.feige-empty__title').text()).toBe('暂无会话')
    expect(wrapper.find('.feige-empty__copy').text()).toBe('从新消息页发起聊天')
    expect(wrapper.find('.cta-fixture').exists()).toBe(true)
  })

  it('无 icon 时不渲染图标容器；copy 缺省不渲染说明行', () => {
    const wrapper = mount(FeigeEmpty, { props: { title: '空空如也' } })
    expect(wrapper.find('.feige-empty__icon').exists()).toBe(false)
    expect(wrapper.find('.feige-empty__copy').exists()).toBe(false)
    expect(wrapper.find('.feige-empty__title').text()).toBe('空空如也')
  })
})

describe('FeigeSkeleton', () => {
  it('list 变体按 rows 渲染行（默认 3）', () => {
    const wrapper = mount(FeigeSkeleton)
    expect(wrapper.findAll('.feige-skeleton__row')).toHaveLength(3)
    const five = mount(FeigeSkeleton, { props: { rows: 5 } })
    expect(five.findAll('.feige-skeleton__row')).toHaveLength(5)
  })

  it('detail 变体渲染头像行 + 大媒体块，不按 rows 渲染', () => {
    const wrapper = mount(FeigeSkeleton, { props: { variant: 'detail', rows: 5 } })
    expect(wrapper.findAll('.feige-skeleton__row')).toHaveLength(1)
    expect(wrapper.find('.feige-skeleton__media').exists()).toBe(true)
    expect(wrapper.findAll('.feige-skeleton__line')).toHaveLength(4)
  })
})
