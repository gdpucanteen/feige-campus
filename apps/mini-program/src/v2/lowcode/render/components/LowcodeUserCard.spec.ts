/**
 * 低代码用户卡片用例：头像图片 vs 首字占位（含空昵称兜底）、认证标记、简介显隐、
 * 卡片/按钮分别上抛 tap 与 follow-tap（按钮阻止冒泡）、样式覆盖口径。
 *
 * 注：jsdom 把 hex 归一化为 rgb()、丢弃 rpx 单位的 padding/width/height，据此断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeUserCard from './LowcodeUserCard.vue'

describe('LowcodeUserCard', () => {
  it('有 avatar：渲染图片；isVerified 出 ✓；bio 显隐', () => {
    const wrapper = mount(LowcodeUserCard, {
      props: { name: '同学甲', avatar: 'https://img.example/a.png', bio: '计算机学院', isVerified: true },
    })
    const avatar = wrapper.find('.lowcode-user-card__avatar')
    expect(avatar.exists()).toBe(true)
    expect(avatar.attributes('src')).toBe('https://img.example/a.png')
    expect(wrapper.find('.lowcode-user-card__avatar--placeholder').exists()).toBe(false)
    expect(wrapper.find('.lowcode-user-card__verified').text()).toBe('✓')
    expect(wrapper.find('.lowcode-user-card__bio').text()).toBe('计算机学院')
    expect(wrapper.find('.lowcode-user-card__name').text()).toBe('同学甲')
  })

  it('无 avatar：首字占位，空昵称兜底 "?"；无认证/简介时不渲染', () => {
    const wrapper = mount(LowcodeUserCard, { props: { name: '阿乙' } })
    expect(wrapper.find('.lowcode-user-card__avatar--placeholder').text()).toBe('阿')
    expect(wrapper.find('.lowcode-user-card__verified').exists()).toBe(false)
    expect(wrapper.find('.lowcode-user-card__bio').exists()).toBe(false)

    const empty = mount(LowcodeUserCard, { props: { name: '' } })
    expect(empty.find('.lowcode-user-card__avatar-text').text()).toBe('?')
  })

  it('卡片点击上抛 tap；按钮点击单独上抛 follow-tap 且不冒泡到卡片', () => {
    const wrapper = mount(LowcodeUserCard, { props: { name: '同学甲', followStatus: '关注' } })
    wrapper.find('.lowcode-user-card').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)

    wrapper.find('.lowcode-user-card__button').trigger('tap')
    expect(wrapper.emitted('follow-tap')).toHaveLength(1)
    // @tap.stop：按钮点击不再触发卡片 tap
    expect(wrapper.emitted('tap')).toHaveLength(1)
  })

  it('disabled：只显示状态文案，不渲染可点的关注/私信按钮', () => {
    const wrapper = mount(LowcodeUserCard, {
      props: { name: '同学甲', followStatus: '关注', disabled: true },
    })
    expect(wrapper.find('.lowcode-user-card__disabled').text()).toBe('账号不可用')
    expect(wrapper.find('.lowcode-user-card__button').exists()).toBe(false)

    const custom = mount(LowcodeUserCard, {
      props: { name: '同学甲', disabled: true, disabledText: '已停用' },
    })
    expect(custom.find('.lowcode-user-card__disabled').text()).toBe('已停用')
  })

  it('followStatus 决定按钮文案；样式令牌与覆盖口径', () => {
    const defaults = mount(LowcodeUserCard, { props: { name: '同学甲' } })
    expect(defaults.find('.lowcode-user-card__button').text()).toBe('')
    expect(defaults.attributes('style')).toContain('background-color: var(--feige-surface)')
    expect(defaults.find('.lowcode-user-card__name').attributes('style')).toContain('color: var(--feige-text)')
    expect(defaults.find('.lowcode-user-card__name').attributes('style')).toContain('font-size: calc(calc(30 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(defaults.find('.lowcode-user-card__avatar').attributes('style')).toContain('border-radius: 50%')

    const custom = mount(LowcodeUserCard, {
      props: {
        name: '同学甲',
        followStatus: '已关注',
        avatarSize: 120,
        nameSize: 34,
        nameColor: '#111111',
        bio: '简介',
        bioColor: '#666666',
        bioSize: 26,
        buttonBgColor: '#ff0000',
        buttonTextColor: '#ffffff',
        bgColor: '#fafafa',
        padding: 32,
      },
    })
    expect(custom.find('.lowcode-user-card__button').text()).toBe('已关注')
    expect(custom.attributes('style')).toContain('background-color: rgb(250, 250, 250)')
    expect(custom.find('.lowcode-user-card__name').attributes('style')).toContain('color: rgb(17, 17, 17)')
    expect(custom.find('.lowcode-user-card__name').attributes('style')).toContain('font-size: calc(calc(34 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(custom.find('.lowcode-user-card__bio').attributes('style')).toContain('color: rgb(102, 102, 102)')
    expect(custom.find('.lowcode-user-card__bio').attributes('style')).toContain('font-size: calc(calc(26 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(custom.find('.lowcode-user-card__button').attributes('style')).toContain('background-color: rgb(255, 0, 0)')
    expect(custom.find('.lowcode-user-card__button').attributes('style')).toContain('color: rgb(255, 255, 255)')
  })
})
