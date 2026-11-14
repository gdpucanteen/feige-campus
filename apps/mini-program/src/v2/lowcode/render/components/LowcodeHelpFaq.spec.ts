/**
 * 帮助 FAQ 组件用例：默认 12 条与原生同源、检索/分类筛选、展开答案、
 * “提问”动作带分类与问题文本，且未配 askActionId 时不抛动作。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeHelpFaq from './LowcodeHelpFaq.vue'

describe('LowcodeHelpFaq', () => {
  it('默认渲染 12 条 FAQ，检索命中问题/答案，分类筛选只留本类', async () => {
    const wrapper = mount(LowcodeHelpFaq)
    expect(wrapper.findAll('.lowcode-help-faq__card')).toHaveLength(12)

    await wrapper.find('.lowcode-help-faq__search').setValue('提现')
    expect(wrapper.findAll('.lowcode-help-faq__card').length).toBeGreaterThan(0)
    expect(wrapper.text()).toContain('提现')

    await wrapper.find('.lowcode-help-faq__search').setValue('')
    const chips = wrapper.findAll('.lowcode-help-faq__chip')
    // 全部 + 账号/支付/交易/跑腿/内容
    expect(chips).toHaveLength(6)
    await chips[1].trigger('tap')
    expect(wrapper.findAll('.lowcode-help-faq__card').length).toBeLessThan(12)
  })

  it('展开后显示答案；“就这个问题提问”抛出分类与问题文本', async () => {
    const wrapper = mount(LowcodeHelpFaq, { props: { askActionId: 'open-feedback-about' } })
    await wrapper.find('.lowcode-help-faq__question').trigger('tap')
    expect(wrapper.find('.lowcode-help-faq__a').exists()).toBe(true)

    await wrapper.find('.lowcode-help-faq__ask').trigger('tap')
    const events = wrapper.emitted('action')
    expect(events).toHaveLength(1)
    expect(events![0][0]).toMatchObject({
      actionId: 'open-feedback-about',
      event: 'tap',
      item: { category: 'OTHER' },
    })
    expect((events![0][0] as { item: { question: string } }).item.question.length).toBeGreaterThan(0)
  })

  it('未配动作时不抛事件；关闭检索/分类/提问后对应区域不渲染', () => {
    const wrapper = mount(LowcodeHelpFaq, {
      props: { showSearch: false, showCategories: false, showAsk: false },
    })
    expect(wrapper.find('.lowcode-help-faq__search-wrap').exists()).toBe(false)
    expect(wrapper.find('.lowcode-help-faq__chips').exists()).toBe(false)
    expect(wrapper.findAll('.lowcode-help-faq__ask')).toHaveLength(0)
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('自定义 items：直填值可用，i18nKey 可覆盖，非法分类原样保留不吞', () => {
    const wrapper = mount(LowcodeHelpFaq, {
      props: {
        items: [
          { id: 'custom', category: 'ACCOUNT', question: '自定义问题', answer: '自定义答案' },
          { id: 'keyed', category: 'MYSTERY', question: 'fallback q', answer: 'fallback a', questionI18nKey: 'mini.help.q1', answerI18nKey: 'mini.help.a1' },
        ],
      },
    })
    const cards = wrapper.findAll('.lowcode-help-faq__card')
    expect(cards).toHaveLength(2)
    expect(cards[0].text()).toContain('自定义问题')
    // q1 命中词池，不用 fallback
    expect(cards[1].text()).not.toContain('fallback q')
  })
})
