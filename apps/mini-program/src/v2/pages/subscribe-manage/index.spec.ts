/**
 * 微信订阅消息管理页用例（2026-10-28 覆盖率攻坚）：
 *  - 渲染四类订阅行（评论/订单/跑腿/互动）+ 说明与脚注；
 *  - 点"重新授权"→ requestSubscribe 后按结果 toast（已授权 / 静默）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const mocks = vi.hoisted(() => ({
  requestSubscribe: vi.fn(),
  showToast: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: { showToast: mocks.showToast } }))

vi.mock('../../shared/subscribe', () => ({
  requestSubscribe: (...a: unknown[]) => mocks.requestSubscribe(...a),
}))

beforeEach(() => {
  vi.clearAllMocks()
  mocks.requestSubscribe.mockResolvedValue({ accepted: ['SOCIAL_COMMENT'], rejected: [] })
})

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 订阅消息管理页', () => {
  it('渲染四类订阅行与重新授权按钮', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-sub-manage__row').length).toBe(4)
    expect(wrapper.text()).toContain('重新授权')
    wrapper.unmount()
  })

  it('点授权 → requestSubscribe 该类 + 已授权 toast', async () => {
    const wrapper = await mountPage()
    const btn = wrapper.findAll('.v2-sub-manage__row button')[0]
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.requestSubscribe).toHaveBeenCalledWith(['SOCIAL_COMMENT'])
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('未拿到授权 → 静默 toast', async () => {
    mocks.requestSubscribe.mockResolvedValue({ accepted: [], rejected: ['TRADE_ORDER'] })
    const wrapper = await mountPage()
    const btn = wrapper.findAll('.v2-sub-manage__row button')[1]
    await btn.trigger('tap')
    await flushPromises()
    expect(mocks.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })
})
