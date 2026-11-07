import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { trade, taro } = vi.hoisted(() => ({
  taro: { navigateTo: vi.fn(), showToast: vi.fn(), useDidShow: vi.fn() },
  trade: {
    listMySecondhandOffers: vi.fn(),
    listReceivedSecondhandOffers: vi.fn(),
    acceptSecondhandOffer: vi.fn(),
    rejectSecondhandOffer: vi.fn(),
    cancelSecondhandOffer: vi.fn(),
  },
}))
vi.mock('../../services/api/trade', () => trade)
vi.mock('@tarojs/taro', () => ({ default: taro,
  // P1：页面新增 useDidShow 静默刷新（跨页返回收敛陈旧状态），测试桩补同名钩子
  useDidShow: (fn: () => void) => { (taro as Record<string, unknown>).__didShow = fn },
}))

function offer(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'of-1', listingId: 'ls-1', listingTitle: '二手自行车', listingPriceMinor: 25800,
    buyerId: 'u-me', sellerId: 's-1', amountMinor: 20000, currency: 'CNY', message: '便宜点',
    state: 'PENDING', createdAt: '2026-10-31T02:00:00Z', expiresAt: '2026-11-01T02:00:00Z',
    ...overrides,
  }
}

function page(items: Record<string, unknown>[]): Record<string, unknown> {
  return { items, nextCursor: null, hasMore: false }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  trade.listMySecondhandOffers.mockResolvedValue(page([offer()]))
  trade.listReceivedSecondhandOffers.mockResolvedValue(page([offer({ state: 'PENDING', buyerId: 'u-peer' })]))
})

describe('我的还价页（V131）', () => {
  it('默认我发出的；切换我收到的会重新拉取', async () => {
    const wrapper = await mountPage()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledWith({ limit: 100 })
    expect(wrapper.text()).toContain('二手自行车')

    await (wrapper.vm as unknown as { switchTab: (tab: string) => void }).switchTab('RECEIVED')
    await flushPromises()
    expect(trade.listReceivedSecondhandOffers).toHaveBeenCalledWith({ limit: 100 })
    wrapper.unmount()
  })

  it('接受/拒绝/撤销回写行状态；去下单跳商品页', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<Record<string, unknown>>
      accept: (row: Record<string, unknown>) => Promise<void>
      reject: (row: Record<string, unknown>) => Promise<void>
      cancel: (row: Record<string, unknown>) => Promise<void>
      openListing: (row: Record<string, unknown>) => void
      switchTab: (tab: string) => void
    }
    trade.acceptSecondhandOffer.mockResolvedValue(offer({ state: 'ACCEPTED' }))
    await vm.accept(vm.rows[0])
    await flushPromises()
    expect(vm.rows[0].state).toBe('ACCEPTED')

    trade.rejectSecondhandOffer.mockResolvedValue(offer({ state: 'REJECTED' }))
    await vm.reject(vm.rows[0])
    await flushPromises()
    expect(vm.rows[0].state).toBe('REJECTED')

    trade.cancelSecondhandOffer.mockResolvedValue(offer({ state: 'CANCELLED' }))
    await vm.cancel(vm.rows[0])
    await flushPromises()
    expect(vm.rows[0].state).toBe('CANCELLED')

    vm.openListing(vm.rows[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/secondhand-order/index?listingId=ls-1',
    })
    wrapper.unmount()
  })

  it('加载失败显示可重试错误态，不伪装空列表', async () => {
    trade.listMySecondhandOffers.mockRejectedValueOnce(new Error('boom'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('加载失败')
    wrapper.unmount()
  })
})
