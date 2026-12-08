/**
 * V2 骑手收益页用例（2026-10-28）：
 *  - 可提现余额（钱包）+ 今日/7天/30天桶（骑手收益端点）渲染；
 *  - 配送明细：收益金额与结算状态分别呈现，只有 SETTLED 显示"已结算"；
 *  - 提现记录最近 5 条 + 去提现入口；
 *  - 全周期累计收入 = lifetime 桶真数据（与今/周/月同口径，不拿 30 天冒充累计）；
 *  - 明细首屏失败 = 页级错误态可重试；钱包/收益桶失败不拖垮整页。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, moneyApi, tradeApi } = vi.hoisted(() => ({
  taro: {
    navigateBack: vi.fn(() => Promise.resolve()),
    navigateTo: vi.fn(() => Promise.resolve()),
    useReachBottom: vi.fn(),
  },
  moneyApi: {
    getWallet: vi.fn(),
    withdrawalsPager: vi.fn(),
  },
  tradeApi: {
    errandOrdersPager: vi.fn(),
    getMyRiderEarnings: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/money', () => moneyApi)
vi.mock('../../services/api/trade', () => tradeApi)

function order(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id, state: 'COMPLETED_MANUAL', itemDescription: '取快递', pickupLocation: '东门', dropoffLocation: '宿舍',
    rewardAmountMinor: 500, currency: 'CNY', createdAt: '2026-10-28T01:00:00Z', ...overrides,
  }
}

function makePager(items: unknown[], hasMore = false): { next: ReturnType<typeof vi.fn> } {
  return { next: vi.fn(() => Promise.resolve({ items, hasMore })) }
}

beforeEach(() => {
  vi.clearAllMocks()
  moneyApi.getWallet.mockResolvedValue({ accountId: 'w1', currency: 'CNY', availableAmountMinor: 12345, frozenAmountMinor: 6789, state: 'ACTIVE', updatedAt: '2026-10-28T00:00:00Z' })
  tradeApi.getMyRiderEarnings.mockResolvedValue({
    today: { completedCount: 2, incomeMinor: 600, currency: 'CNY' },
    week: { completedCount: 10, incomeMinor: 3000, currency: 'CNY' },
    month: { completedCount: 40, incomeMinor: 12000, currency: 'CNY' },
    lifetime: { completedCount: 120, incomeMinor: 35000, currency: 'CNY' },
  })
  tradeApi.errandOrdersPager.mockReturnValue(makePager([
    order('o1', { riderEarningAmountMinor: 300, riderEarningSettlementState: 'SETTLED' }),
    order('o2', { riderEarningAmountMinor: undefined }),
  ]))
  moneyApi.withdrawalsPager.mockReturnValue(makePager([
    { id: 'wd1', amountMinor: 5000, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-10-28T02:00:00Z' },
  ]))
})

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 骑手收益页', () => {
  it('渲染可提现余额与三桶收益', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('¥123.45')
    expect(wrapper.text()).toContain('¥67.89')
    expect(wrapper.text()).toContain('冻结')
    expect(wrapper.text()).toContain('今日')
    expect(wrapper.text()).toContain('近 7 天')
    expect(wrapper.text()).toContain('近 30 天')
    wrapper.unmount()
  })

  it('每单佣金：已结算显示金额和状态，金额缺席显示待结算', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('+¥3.00')
    expect(wrapper.text()).toContain('待结算')
    wrapper.unmount()
  })

  it('收益金额已固化但结算仍在途时不得标成已结算', async () => {
    tradeApi.errandOrdersPager.mockReturnValue(makePager([
      order('o-pending', { riderEarningAmountMinor: 500, riderEarningSettlementState: 'SETTLEMENT_REQUESTED' }),
    ]))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('待结算')
    expect(wrapper.text()).not.toContain('已结算')
    expect(wrapper.text()).toContain('¥5.00')
    wrapper.unmount()
  })

  it('提现记录与去提现入口', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('−¥50.00')
    expect(wrapper.text()).toContain('去提现')
    wrapper.unmount()
  })

  it('累计收入行渲染 lifetime 桶真数据（不拿 30 天冒充累计）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('累计收入')
    // lifetime 桶：120 单 · ¥350.00（=35000 分），不是 month 桶的 40 单 · ¥120.00
    expect(wrapper.text()).toContain('累计：120 单 · ¥350.00')
    wrapper.unmount()
  })

  it('明细首屏失败 = 页级错误态，钱包/收益桶失败不拖垮整页', async () => {
    tradeApi.errandOrdersPager.mockReturnValue({ next: vi.fn().mockRejectedValueOnce(new Error('boom')) })
    moneyApi.getWallet.mockRejectedValue(new Error('wallet down'))
    tradeApi.getMyRiderEarnings.mockRejectedValue(new Error('earnings down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { pageState: string }
    expect(vm.pageState).toBe('error')
    wrapper.unmount()
  })
})

describe('v2 骑手收益页 · 分支补齐', () => {
  it('钱包/收益桶全失败但明细成功：余额显示"未开通"、三桶保守归零，不谎报收益', async () => {
    moneyApi.getWallet.mockRejectedValue(new Error('wallet down'))
    tradeApi.getMyRiderEarnings.mockRejectedValue(new Error('earnings down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { pageState: string }
    expect(vm.pageState).toBe('success')
    expect(wrapper.find('.v2-re__summary-balance--muted').exists()).toBe(true)
    expect(wrapper.text()).toContain('¥0.00')
    wrapper.unmount()
  })

  it('明细与提现记录都为空：两段各自给空态，不渲染卡片', async () => {
    tradeApi.errandOrdersPager.mockReturnValue(makePager([], false))
    moneyApi.withdrawalsPager.mockReturnValue(makePager([], false))
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-re__card')).toHaveLength(0)
    wrapper.unmount()
  })

  it('提现状态三态都有中文与独立样式；未知状态直出原文 + 中性样式，不冒充已失败/已打款', async () => {
    moneyApi.withdrawalsPager.mockReturnValue(makePager([
      { id: 'w1', amountMinor: 100, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-10-28T02:00:00Z' },
      { id: 'w2', amountMinor: 200, currency: 'CNY', status: 'PAID', createdAt: '2026-10-28T03:00:00Z' },
      { id: 'w3', amountMinor: 300, currency: 'CNY', status: 'FAILED', createdAt: '2026-10-28T04:00:00Z' },
      { id: 'w4', amountMinor: 400, currency: 'CNY', status: 'SOMETHING', createdAt: '2026-10-28T05:00:00Z' },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      withdrawStatusLabel: (s: string) => string
      withdrawStatusClass: (s: string) => string
    }
    expect(vm.withdrawStatusLabel('REQUESTED')).toContain('审核')
    expect(vm.withdrawStatusLabel('PAID')).toContain('打款')
    expect(vm.withdrawStatusLabel('FAILED')).toContain('失败')
    expect(vm.withdrawStatusLabel('SOMETHING')).toBe('SOMETHING')
    expect(vm.withdrawStatusClass('REQUESTED')).toBe('v2-re__withdraw-status--pending')
    expect(vm.withdrawStatusClass('PAID')).toBe('v2-re__withdraw-status--paid')
    expect(vm.withdrawStatusClass('FAILED')).toBe('v2-re__withdraw-status--failed')
    expect(vm.withdrawStatusClass('SOMETHING')).toBe('v2-re__withdraw-status--pending')
    wrapper.unmount()
  })

  it('明细还有下一页：触底追加；失败显示重试；到底后不再请求', async () => {
    let call = 0
    tradeApi.errandOrdersPager.mockImplementation(() => ({
      next: vi.fn(() => {
        call += 1
        if (call === 1) return Promise.resolve({ items: [order('o1', { riderEarningAmountMinor: 300 })], hasMore: true })
        if (call === 2) return Promise.reject(new Error('flaky'))
        return Promise.resolve({ items: [order('o3', { riderEarningAmountMinor: 100 })], hasMore: false })
      }),
    }))
    const wrapper = await mountPage()
    const reach = taro.useReachBottom.mock.calls.at(-1)?.[0] as () => void
    reach()
    await flushPromises()
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-re__card').length).toBeGreaterThanOrEqual(2)
    expect(wrapper.text()).toContain('已经到底')
    const calls = tradeApi.errandOrdersPager.mock.calls.length
    reach()
    await flushPromises()
    expect(tradeApi.errandOrdersPager).toHaveBeenCalledTimes(calls)
    wrapper.unmount()
  })

  it('去提现：跳提现表单页', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-re__cta').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/wallet-withdraw/index' })
    wrapper.unmount()
  })
})
