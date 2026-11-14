/**
 * 反馈会话列表用例：分类/状态枚举、正文、客服回复与“暂无回复”的取舍。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LowcodeFeedbackThread from './LowcodeFeedbackThread.vue'

const items = [
  { id: 'f1', category: 'BUG', content: '登录后白屏', state: 'OPEN', createdAt: '2026-11-11T00:00:00Z', reply: null },
  { id: 'f2', category: 'PAYMENT', content: '重复扣款', state: 'HANDLING', createdAt: '2026-11-10T00:00:00Z', reply: '已原路退回', repliedAt: '2026-11-10T02:00:00Z' },
  { id: 'f3', category: 'MYSTERY', content: '未知分类', state: 'UNKNOWN_STATE' },
]

describe('LowcodeFeedbackThread', () => {
  it('按工单渲染分类/状态/正文，回复块只在有回复时出现', () => {
    const wrapper = mount(LowcodeFeedbackThread, { props: { items, title: '我的反馈' } })
    expect(wrapper.find('.lowcode-feedback-thread__title').text()).toBe('我的反馈')
    expect(wrapper.text()).toContain('功能异常')
    expect(wrapper.text()).toContain('已受理')
    expect(wrapper.text()).toContain('支付问题')
    expect(wrapper.text()).toContain('处理中')
    expect(wrapper.text()).toContain('登录后白屏')

    const replies = wrapper.findAll('.lowcode-feedback-thread__reply')
    expect(replies).toHaveLength(1)
    expect(replies[0].text()).toContain('客服回复')
    expect(replies[0].text()).toContain('已原路退回')
    // 无回复的工单显示“暂无回复”，不能渲染空回复框
    expect(wrapper.findAll('.lowcode-feedback-thread__when').map((node) => node.text())).toContain('暂无回复')
    // 未登记枚举原样露出，不静默变空
    expect(wrapper.text()).toContain('MYSTERY')
    expect(wrapper.text()).toContain('UNKNOWN_STATE')
  })

  it('空态默认文案与自定义文案；无回复文案可替换', () => {
    const empty = mount(LowcodeFeedbackThread)
    expect(empty.find('.lowcode-feedback-thread__empty').text()).toBe('还没有提交过反馈')

    const custom = mount(LowcodeFeedbackThread, {
      props: { items: [{ id: 'f4', category: 'BUG', content: 'x', state: 'OPEN' }], noReplyText: '等待管理员回复' },
    })
    expect(custom.text()).toContain('等待管理员回复')
    expect(custom.text()).not.toContain('暂无回复')
  })
})
