/**
 * 帖子简卡 FeigePostCard 用例（2026-11-15 抽取批次）：
 * 两形制根类、标题/正文与行数钳制、认证引导替换、封面开关与 accessGranted 联动、
 * 状态 pill 开关、话题 chips 开关与 topicTap、高亮段渲染、open 事件与 #head/#foot 插槽。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import type { Content } from '../../services/api/content'

// 组件自身不用 Taro，但经 page-utils → services/api/client 间接依赖；
// 不 mock 会加载真 @tarojs/runtime 触发 ENABLE_INNER_HTML 未定义（与其它共享 spec 同一约定）。
vi.mock('@tarojs/taro', () => ({ default: {} }))

import FeigePostCard from './FeigePostCard.vue'

function content(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'POST',
    state: 'PUBLISHED',
    visibility: 'SCHOOL',
    author: { authorId: 'u-1', handle: 'alice' },
    body: `正文 ${id}`,
    accessGranted: true,
    createdAt: '2026-10-01T08:00:00Z',
    ...overrides,
  }
}

type MountProps = Record<string, unknown>

function mountCard(props: MountProps, slots: Record<string, string> = {}) {
  // 用例构造的 item 是与契约 Content 对齐的 plain object；经 unknown 收敛到组件 props
  // 必填形状，避免每例重申完整 Content 字面量（与页面 spec 的 Record 工厂同一惯例）。
  return mount(FeigePostCard, {
    props: props as unknown as { item: Content },
    slots,
    global: { config: { warnHandler: () => undefined } },
  })
}

describe('FeigePostCard（帖子简卡）', () => {
  it('flat 形制（默认）：根类含 feige-post-card--flat，纯文本标题 + 正文取 excerpt||body，默认 3 行钳制', () => {
    const wrapper = mountCard({ item: content('c-1', { title: '标题一', excerpt: '摘要一', body: '全文一' }) })
    const root = wrapper.find('.feige-post-card')
    expect(root.exists()).toBe(true)
    expect(root.classes()).toContain('feige-post-card--flat')
    expect(root.classes()).not.toContain('feige-post-card--boxed')
    expect(wrapper.find('.feige-post-card__title').text()).toBe('标题一')
    const body = wrapper.find('.feige-post-card__body')
    expect(body.text()).toBe('摘要一')
    expect(body.classes()).toContain('feige-post-card__body--clamp-3')
    wrapper.unmount()
  })

  it('boxed 形制（board）：根类 feige-post-card--boxed；正文钳制档位 2/4 可传', () => {
    const boxed = mountCard({ item: content('c-1', { title: '标题一' }), shape: 'boxed', bodyClamp: 3 })
    expect(boxed.find('.feige-post-card').classes()).toContain('feige-post-card--boxed')
    expect(boxed.find('.feige-post-card__body').classes()).toContain('feige-post-card__body--clamp-3')
    boxed.unmount()

    const clamp2 = mountCard({ item: content('c-2'), bodyClamp: 2 })
    expect(clamp2.find('.feige-post-card__body').classes()).toContain('feige-post-card__body--clamp-2')
    clamp2.unmount()

    const clamp4 = mountCard({ item: content('c-3'), bodyClamp: 4 })
    expect(clamp4.find('.feige-post-card__body').classes()).toContain('feige-post-card__body--clamp-4')
    clamp4.unmount()
  })

  it('无标题不渲染标题；excerpt/body 全空不渲染正文', () => {
    const wrapper = mountCard({ item: content('c-1', { title: undefined, excerpt: undefined, body: undefined }) })
    expect(wrapper.find('.feige-post-card__title').exists()).toBe(false)
    expect(wrapper.find('.feige-post-card__body').exists()).toBe(false)
    wrapper.unmount()
  })

  it('认证引导替换（口径来源：page-utils.studentVerifyGuideText）：prop accessGranted=false 时正文换引导语，不泄 excerpt/body', () => {
    const wrapper = mountCard({ item: content('c-1', { excerpt: '机密摘要', body: '机密正文' }), accessGranted: false })
    expect(wrapper.find('.feige-post-card__body').text()).toBe('完成学生认证后可查看')
    expect(wrapper.text()).not.toContain('机密摘要')
    expect(wrapper.text()).not.toContain('机密正文')
    wrapper.unmount()
  })

  it('认证引导替换：item.accessGranted=false（服务端策略占位）同样生效', () => {
    const wrapper = mountCard({ item: content('c-1', { accessGranted: false, excerpt: '机密摘要', body: undefined }) })
    expect(wrapper.find('.feige-post-card__body').text()).toBe('完成学生认证后可查看')
    expect(wrapper.text()).not.toContain('机密摘要')
    wrapper.unmount()
  })

  it('封面开关：showCover+coverSrc 渲染 FeigeImage 容器；默认关、无链不渲染', () => {
    const on = mountCard({ item: content('c-1'), showCover: true, coverSrc: 'https://cdn.example.com/c-1.jpg' })
    expect(on.find('.feige-post-card__cover').exists()).toBe(true)
    on.unmount()

    const off = mountCard({ item: content('c-1'), showCover: false, coverSrc: 'https://cdn.example.com/c-1.jpg' })
    expect(off.find('.feige-post-card__cover').exists()).toBe(false)
    off.unmount()

    const noSrc = mountCard({ item: content('c-1'), showCover: true, coverSrc: null })
    expect(noSrc.find('.feige-post-card__cover').exists()).toBe(false)
    noSrc.unmount()
  })

  it('封面与 accessGranted 联动（topic-feed 语义）：受限时不渲染封面，避免图照看', () => {
    const byProp = mountCard({ item: content('c-1'), showCover: true, coverSrc: 'https://cdn.example.com/c-1.jpg', accessGranted: false })
    expect(byProp.find('.feige-post-card__cover').exists()).toBe(false)
    byProp.unmount()

    const byItem = mountCard({ item: content('c-1', { accessGranted: false }), showCover: true, coverSrc: 'https://cdn.example.com/c-1.jpg' })
    expect(byItem.find('.feige-post-card__cover').exists()).toBe(false)
    byItem.unmount()
  })

  it('状态 pill（F3 §5.1 第 8 条）：非 PUBLISHED 渲染 contentStateLabel 文案，公开态不带', () => {
    const pending = mountCard({ item: content('c-1', { state: 'PENDING_REVIEW' }) })
    expect(pending.find('.feige-post-card__state-tag').text()).toBe('审核中')
    pending.unmount()

    const removed = mountCard({ item: content('c-2', { state: 'REMOVED' }) })
    expect(removed.find('.feige-post-card__state-tag').text()).toBe('已下架')
    removed.unmount()

    const published = mountCard({ item: content('c-3') })
    expect(published.find('.feige-post-card__state-tag').exists()).toBe(false)
    published.unmount()

    const hidden = mountCard({ item: content('c-4', { state: 'PENDING_REVIEW' }), showStateTag: false })
    expect(hidden.find('.feige-post-card__state-tag').exists()).toBe(false)
    hidden.unmount()
  })

  it('话题 chips 开关：showTopics 且有 topics 渲染 chips 行；无话题或开关关则缺席', () => {
    const topics = [{ id: 't-1', name: '考研互助' }, { id: 't-2', name: '校园树洞' }]
    const on = mountCard({ item: content('c-1', { topics }), showTopics: true })
    const chips = on.findAll('.feige-post-card__topics-chip')
    expect(chips.map((chip) => chip.text())).toEqual(['# 考研互助', '# 校园树洞'])
    on.unmount()

    const off = mountCard({ item: content('c-2', { topics }), showTopics: false })
    expect(off.find('.feige-post-card__topics').exists()).toBe(false)
    off.unmount()

    const none = mountCard({ item: content('c-3'), showTopics: true })
    expect(none.find('.feige-post-card__topics').exists()).toBe(false)
    none.unmount()
  })

  it('话题 chip tap → emit topicTap（载荷为命中的话题）；行级 tap.stop 保证不误开卡片', async () => {
    const topic = { id: 't-9', name: '考研互助' }
    const wrapper = mountCard({ item: content('c-1', { topics: [topic] }), showTopics: true })
    await wrapper.find('.feige-post-card__topics-chip').trigger('tap')
    expect(wrapper.emitted('topicTap')).toEqual([[topic]])
    expect(wrapper.emitted('open')).toBeUndefined()
    wrapper.unmount()
  })

  it('卡整体 tap → emit open，页面自行接 contentDetailPath', async () => {
    const wrapper = mountCard({ item: content('c-1', { title: '标题一' }) })
    await wrapper.find('.feige-post-card').trigger('tap')
    expect(wrapper.emitted('open')).toHaveLength(1)
    wrapper.unmount()
  })

  it('高亮段（search 方向 B）：titleSegments/bodySegments 命中段挂 __hit 类，非命中段纯文本', () => {
    const titleSegments = [{ text: '考研', hit: true }, { text: '资料转让', hit: false }]
    const bodySegments = [{ text: '命中 ', hit: false }, { text: '考研', hit: true }]
    const wrapper = mountCard({ item: content('c-1'), titleSegments, bodySegments })
    expect(wrapper.find('.feige-post-card__title').text()).toBe('考研资料转让')
    expect(wrapper.findAll('.feige-post-card__title .feige-post-card__hit').map((seg) => seg.text())).toEqual(['考研'])
    expect(wrapper.find('.feige-post-card__body').text()).toBe('命中 考研')
    const bodyHits = wrapper.findAll('.feige-post-card__body .feige-post-card__hit')
    expect(bodyHits).toHaveLength(1)
    expect(bodyHits[0]!.text()).toBe('考研')
    wrapper.unmount()
  })

  it('全非命中段（空关键词切分）也正常渲染，不出现 __hit', () => {
    const wrapper = mountCard({ item: content('c-1', { title: undefined }), titleSegments: [{ text: '普通标题', hit: false }] })
    expect(wrapper.find('.feige-post-card__title').text()).toBe('普通标题')
    expect(wrapper.find('.feige-post-card__title .feige-post-card__hit').exists()).toBe(false)
    wrapper.unmount()
  })

  it('#head 渲染在标题上方、#foot 渲染在卡底部；插槽内容由页面自拼', () => {
    const wrapper = mountCard(
      { item: content('c-1', { title: '标题一' }) },
      { head: '<view class="page-head-mark">作者行</view>', foot: '<view class="page-foot-mark">互动行</view>' },
    )
    expect(wrapper.find('.page-head-mark').text()).toBe('作者行')
    expect(wrapper.find('.page-foot-mark').text()).toBe('互动行')
    const html = wrapper.html()
    expect(html.indexOf('page-head-mark')).toBeLessThan(html.indexOf('标题一'))
    expect(html.indexOf('标题一')).toBeLessThan(html.indexOf('page-foot-mark'))
    wrapper.unmount()
  })
})
