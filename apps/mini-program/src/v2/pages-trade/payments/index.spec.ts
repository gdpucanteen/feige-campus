/**
 * V2 支付记录页（2026-11-12 覆盖率补强：此前该页零用例）。
 *
 * 关心：业务类型/状态/渠道三套文案映射、部分退款行、点卡片进详情、
 * 空态/错误态重试，以及触底加载更多（失败要留在原地报错，不能吞掉）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const hoisted = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    navigateBack: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(() => Promise.resolve()),
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
    getSystemInfoSync: vi.fn(() => ({ language: 'zh-CN' })),
    useReachBottom: vi.fn(),
  },
  money: { listPayments: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: hoisted.taro, useReachBottom: hoisted.taro.useReachBottom }))
vi.mock('../../services/api/money', () => hoisted.money)

function payment(id: string, overrides: Record<string, unknown> = {}) {
  return {
    id,
    bizType: 'WALLET_TOP_UP',
    status: 'SUCCEEDED',
    channel: 'WECHAT',
    amountMinor: 1200,
    currency: 'CNY',
    createdAt: '2026-11-01T02:03:00',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  hoisted.money.listPayments.mockResolvedValue({ items: [payment('p1')], nextCursor: null })
})

describe('v2 支付记录页', () => {
  it('渲染一张卡：业务/状态/渠道文案 + 金额 + 时间', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('钱包充值')
    expect(wrapper.text()).toContain('已支付')
    expect(wrapper.text()).toContain('微信支付')
    expect(wrapper.text()).toContain('¥12.00')
    expect(hoisted.money.listPayments).toHaveBeenCalledWith({ limit: 20 })
  })

  it('部分退款：金额与退款行同时出现', async () => {
    hoisted.money.listPayments.mockResolvedValue({
      items: [payment('p2', { status: 'PARTIAL_REFUNDED', refundedAmountMinor: 500 })],
      nextCursor: null,
    })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('部分退款')
    expect(wrapper.text()).toContain('¥5.00')
  })

  it('未知枚举值原样直出，不替服务端编词', async () => {
    hoisted.money.listPayments.mockResolvedValue({
      items: [payment('p3', { bizType: 'SOMETHING_NEW', status: 'FUTURE_STATE', channel: 'ALIPAY' })],
      nextCursor: null,
    })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('SOMETHING_NEW')
    expect(wrapper.text()).toContain('FUTURE_STATE')
    expect(wrapper.text()).toContain('ALIPAY')
  })

  it('空态：无记录给引导文案', async () => {
    hoisted.money.listPayments.mockResolvedValue({ items: [], nextCursor: null })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('还没有支付记录')
  })

  it('加载失败 → 错误态；重试成功后渲染列表', async () => {
    hoisted.money.listPayments.mockRejectedValueOnce(new Error('boom')).mockResolvedValueOnce({ items: [payment('p4')], nextCursor: null })
    const wrapper = await mountPage()
    await vi.waitFor(() => expect(wrapper.find('.feige-phase--error').exists()).toBe(true))
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('¥12.00')
  })

  it('触底加载更多：带游标追加；失败显示"重试"并可再点', async () => {
    hoisted.money.listPayments
      .mockResolvedValueOnce({ items: [payment('p5')], nextCursor: 'c1' })
      .mockRejectedValueOnce(new Error('boom2'))
      .mockResolvedValueOnce({ items: [payment('p6')], nextCursor: null })
    const wrapper = await mountPage()
    const reach = hoisted.taro.useReachBottom.mock.calls.at(-1)?.[0] as () => void
    reach()
    await vi.waitFor(() => expect(wrapper.text()).toContain('点击重试'))
    expect(hoisted.money.listPayments).toHaveBeenLastCalledWith({ cursor: 'c1', limit: 20 })
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-payments__card')).toHaveLength(2)
  })

  it('点卡片进支付详情', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-payments__card').trigger('tap')
    expect(hoisted.taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/payments-detail/index?id=p1' })
  })
})
