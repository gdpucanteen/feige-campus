/**
 * 低代码帖子卡片用例：头像图片 vs 首字占位（空昵称兜底 ?）、时间/正文/图片显隐、
 * 点赞/评论计数直出、点击上抛 tap、样式覆盖与设计令牌缺省口径。
 *
 * 注：jsdom 把 hex 归一化为 rgb()、丢弃 rpx 单位的 padding/width，据此断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodePostCard from './LowcodePostCard.vue'

describe('LowcodePostCard', () => {
  it('全字段：头像图/昵称/时间/正文/图片/点赞评论计数一齐渲染', () => {
    const wrapper = mount(LowcodePostCard, {
      props: {
        authorName: '楼主',
        authorAvatar: 'https://img.example/avatar.png',
        time: '3 分钟前',
        content: '出二手教材',
        imageUrl: 'https://img.example/book.png',
        likeCount: 12,
        commentCount: 3,
      },
    })
    expect(wrapper.find('.lowcode-post-card__avatar').attributes('src')).toBe('https://img.example/avatar.png')
    expect(wrapper.find('.lowcode-post-card__name').text()).toBe('楼主')
    expect(wrapper.find('.lowcode-post-card__time').text()).toBe('3 分钟前')
    expect(wrapper.find('.lowcode-post-card__content').text()).toBe('出二手教材')
    expect(wrapper.find('.lowcode-post-card__image').attributes('src')).toBe('https://img.example/book.png')
    const actions = wrapper.findAll('.lowcode-post-card__action')
    expect(actions[0].find('.feige-i-heart-gray').exists()).toBe(true)
    expect(actions[0].find('.lowcode-post-card__action-count').text()).toBe('12')
    expect(actions[1].find('.feige-i-comment-gray').exists()).toBe(true)
    expect(actions[1].find('.lowcode-post-card__action-count').text()).toBe('3')
  })

  it('无头像/无时间/无正文/无图片：占位与显隐口径', () => {
    const wrapper = mount(LowcodePostCard, { props: { authorName: '阿丙', likeCount: 0, commentCount: 0 } })
    expect(wrapper.find('.lowcode-post-card__avatar--placeholder').text()).toBe('阿')
    expect(wrapper.find('.lowcode-post-card__time').exists()).toBe(false)
    expect(wrapper.find('.lowcode-post-card__content').exists()).toBe(false)
    expect(wrapper.find('.lowcode-post-card__image').exists()).toBe(false)
    expect(wrapper.find('.feige-i-heart-gray').exists()).toBe(true)
    expect(wrapper.find('.lowcode-post-card__action-count').text()).toBe('0')

    const emptyName = mount(LowcodePostCard, { props: { authorName: '' } })
    expect(emptyName.find('.lowcode-post-card__avatar-text').text()).toBe('?')
  })

  it('点赞/评论计数缺省：直出空值，不伪造 0', () => {
    const wrapper = mount(LowcodePostCard, { props: { authorName: '楼主' } })
    expect(wrapper.find('.feige-i-heart-gray').exists()).toBe(true)
    expect(wrapper.find('.feige-i-comment-gray').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-post-card__action-count').every((c) => c.text() !== '0')).toBe(true)
  })

  it('卡片点击上抛 tap', () => {
    const wrapper = mount(LowcodePostCard, { props: { authorName: '楼主' } })
    wrapper.find('.lowcode-post-card').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
  })

  it('样式覆盖与缺省令牌', () => {
    const defaults = mount(LowcodePostCard, { props: { authorName: '楼主', content: '正文' } })
    expect(defaults.attributes('style')).toContain('background-color: var(--feige-surface)')
    expect(defaults.find('.lowcode-post-card__avatar').attributes('style')).toContain('border-radius: 50%')
    expect(defaults.find('.lowcode-post-card__name').attributes('style')).toContain('font-size: calc(calc(28 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(defaults.find('.lowcode-post-card__content').attributes('style')).toContain('line-height: 1.6')

    const custom = mount(LowcodePostCard, {
      props: {
        authorName: '楼主',
        authorAvatar: 'https://img.example/a.png',
        content: '正文',
        imageUrl: 'https://img.example/i.png',
        avatarSize: 96,
        avatarRadius: 8,
        nameSize: 30,
        nameColor: '#222222',
        contentSize: 26,
        contentLineHeight: 1.8,
        contentColor: '#333333',
        imageRadius: 20,
        bgColor: '#fafafa',
        padding: 20,
      },
    })
    expect(custom.find('.lowcode-post-card__avatar').attributes('style')).toContain('border-radius: 8%')
    expect(custom.find('.lowcode-post-card__name').attributes('style')).toContain('color: rgb(34, 34, 34)')
    const customContent = custom.find('.lowcode-post-card__content').attributes('style')
    expect(customContent).toContain('font-size: calc(calc(26 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(customContent).toContain('line-height: 1.8')
    expect(customContent).toContain('color: rgb(51, 51, 51)')
    expect(custom.find('.lowcode-post-card__image').attributes('style')).toContain('border-radius: calc(20 * var(--feige-rpx))')
    expect(custom.attributes('style')).toContain('background-color: rgb(250, 250, 250)')
  })
})
