import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { trade, taro } = vi.hoisted(() => ({
  taro: { navigateTo: vi.fn(), showToast: vi.fn(), useDidShow: vi.fn(), useReachBottom: vi.fn(), showModal: vi.fn(), stopPullDownRefresh: vi.fn(), usePullDownRefresh: vi.fn() },
  trade: {
    listMySecondhandOffers: vi.fn(),
    listReceivedSecondhandOffers: vi.fn(),
    acceptSecondhandOffer: vi.fn(),
    getListing: vi.fn(),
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
    id: 'of-1', listingId: 'ls-1', listingVersion: 1, listingTitle: '二手自行车', listingPriceMinor: 25800,
    buyerId: 'u-me', sellerId: 's-1', amountMinor: 20000, currency: 'CNY', message: '便宜点',
    state: 'PENDING', createdAt: '2026-10-31T02:00:00Z', expiresAt: '2026-11-01T02:00:00Z',
    ...overrides,
  }
}

function page(items: Record<string, unknown>[], nextCursor: string | null = null, hasMore = false): Record<string, unknown> {
  return { items, nextCursor, hasMore }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  trade.getListing.mockResolvedValue({ id: 'ls-1', version: 1, title: '自行车', description: '可正常骑行' })
  taro.showModal.mockResolvedValue({ confirm: true })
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

  it('接受/拒绝/撤销回写行状态；拒绝/撤销有二次确认（取消=不发起）；去下单跳商品页', async () => {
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

    // 拒绝/撤销是不可逆终态迁移：必须先过二次确认——取消（confirm:false）不发起请求
    trade.rejectSecondhandOffer.mockResolvedValue(offer({ state: 'REJECTED' }))
    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await vm.reject(vm.rows[0])
    expect(trade.rejectSecondhandOffer).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.reject(vm.rows[0])
    await flushPromises()
    expect(vm.rows[0].state).toBe('REJECTED')

    trade.cancelSecondhandOffer.mockResolvedValue(offer({ state: 'CANCELLED' }))
    await vm.cancel(vm.rows[0])
    await flushPromises()
    expect(vm.rows[0].state).toBe('CANCELLED')
    expect(taro.showModal).toHaveBeenCalledTimes(4)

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

describe('我的还价页 · 分支补齐', () => {
  it('空列表 → 空态，不渲染列表容器', async () => {
    trade.listMySecondhandOffers.mockResolvedValue(page([]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('暂无还价')
    expect(wrapper.find('.v2-offers__list').exists()).toBe(false)
    wrapper.unmount()
  })

  it('商品已删除的还价：标题位给兜底文案，不留空白', async () => {
    trade.listMySecondhandOffers.mockResolvedValue(page([offer({ listingTitle: null })]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('商品已删除')
    wrapper.unmount()
  })

  it('重复点同一个页签不重复请求（避免每次点都白拉一次）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchTab: (tab: 'MINE' | 'RECEIVED') => void }
    await vm.switchTab('MINE')
    await flushPromises()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('操作进行中再次点击被拦住，只发一次请求', async () => {
    let release: (() => void) | undefined
    trade.acceptSecondhandOffer.mockImplementation(() => new Promise((resolve) => {
      release = () => resolve(offer({ state: 'ACCEPTED' }))
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<Record<string, unknown>>
      accept: (row: Record<string, unknown>) => Promise<void>
    }
    const first = vm.accept(vm.rows[0])
    await vm.accept(vm.rows[0])
    await flushPromises()
    expect(trade.acceptSecondhandOffer).toHaveBeenCalledTimes(1)
    release?.()
    await first
    wrapper.unmount()
  })

  it('商品披露更新，不能在还价中心直接接受旧版报价', async () => {
    trade.getListing.mockResolvedValue({ id: 'ls-1', version: 2, description: '新增瑕疵' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<Record<string, unknown>>
      accept: (row: Record<string, unknown>) => Promise<void>
    }
    await vm.accept(vm.rows[0])
    expect(trade.getListing).toHaveBeenCalledWith('ls-1', { skipCache: true })
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(trade.acceptSecondhandOffer).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('接受失败：toast 如实提示，行状态不被改成已接受', async () => {
    trade.acceptSecondhandOffer.mockRejectedValueOnce(new Error('已被别人抢先用掉'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<Record<string, unknown>>
      accept: (row: Record<string, unknown>) => Promise<void>
    }
    await vm.accept(vm.rows[0])
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '操作失败，请重试' }))
    expect(vm.rows[0].state).toBe('PENDING')
    wrapper.unmount()
  })

  it('时限（V182）：PENDING 播还价有效期、ACCEPTED 播下单截止、终态与已过点不播、坏时间不出 Invalid Date', async () => {
    trade.listMySecondhandOffers.mockResolvedValue(page([
      offer({ id: 'of-pending', expiresAt: '2099-01-01T10:00:00Z' }),
      offer({ id: 'of-accepted', state: 'ACCEPTED', expiresAt: '2099-01-01T10:00:00Z' }),
      offer({ id: 'of-expired', state: 'EXPIRED', expiresAt: '2099-01-01T10:00:00Z' }),
      offer({ id: 'of-past', expiresAt: '2020-01-01T10:00:00Z' }),
      offer({ id: 'of-bad', expiresAt: 'not-a-date' }),
    ]))
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text.split('还价有效期至').length - 1, '只有待处理那张播还价有效期').toBe(1)
    expect(text.split('前下单').length - 1, '只有已接受那张播下单截止').toBe(1)
    expect(text).not.toContain('Invalid Date')
    wrapper.unmount()
  })

  it('时限人称（V186 修正）：收到的还价 ACCEPTED 播"买家须在…"，不能播成"须在…前下单"', async () => {
    trade.listReceivedSecondhandOffers.mockResolvedValue(page([
      offer({ id: 'of-r-acc', state: 'ACCEPTED', buyerId: 'u-peer', expiresAt: '2099-01-01T10:00:00Z' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchTab: (tab: string) => Promise<void> | void }
    await vm.switchTab('RECEIVED')
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('买家须在')
    // 买家视角那句的结尾是"（逾期报价失效）"；卖家这一侧出现它就说明人称串了
    expect(text).not.toContain('（逾期报价失效）')
    expect(text).not.toContain('Invalid Date')
    wrapper.unmount()
  })

  it('游标续页：保留当前页签查询并带 cursor 追加，hasMore 终止后不再请求', async () => {
    trade.listMySecondhandOffers
      .mockResolvedValueOnce(page([offer({ id: 'of-1' })], 'mine-2', true))
      .mockResolvedValueOnce(page([offer({ id: 'of-2' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<{ id: string }>; nextCursor: string | null; hasMore: boolean
      loadMore: () => Promise<void>
    }
    expect(vm.hasMore).toBe(true)
    await vm.loadMore()
    expect(trade.listMySecondhandOffers).toHaveBeenLastCalledWith({ limit: 100, cursor: 'mine-2' })
    expect(vm.rows.map((row) => row.id)).toEqual(['of-1', 'of-2'])
    expect(vm.nextCursor).toBeNull()
    expect(vm.hasMore).toBe(false)
    await vm.loadMore()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('续页失败保留已加载行与游标，可重试；重复点击只发一次', async () => {
    let release: ((value: Record<string, unknown>) => void) | undefined
    trade.listMySecondhandOffers
      .mockResolvedValueOnce(page([offer({ id: 'of-1' })], 'mine-2', true))
      .mockImplementationOnce(() => new Promise((resolve) => { release = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<{ id: string }>; nextCursor: string | null; loadMoreError: string
      loadMore: () => Promise<void>
    }
    const first = vm.loadMore()
    await vm.loadMore()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(2)
    release?.(page([offer({ id: 'of-2' })]))
    await first
    expect(vm.rows.map((row) => row.id)).toEqual(['of-1', 'of-2'])

    trade.listMySecondhandOffers
      .mockResolvedValueOnce(page([offer({ id: 'of-1' })], 'mine-2', true))
      .mockRejectedValueOnce(new Error('翻页超时'))
    await (wrapper.vm as unknown as { load: () => Promise<void> }).load()
    await vm.loadMore()
    expect(vm.rows.map((row) => row.id)).toEqual(['of-1'])
    expect(vm.nextCursor).toBe('mine-2')
    expect(vm.loadMoreError).toBe('加载失败')
    expect(wrapper.text()).toContain('点击重试')
    wrapper.unmount()
  })

  it('切页签后旧页签的慢续页不得追加到新页签；新首页重置游标', async () => {
    let releaseMine: ((value: Record<string, unknown>) => void) | undefined
    trade.listMySecondhandOffers
      .mockResolvedValueOnce(page([offer({ id: 'mine-1' })], 'mine-2', true))
      .mockImplementationOnce(() => new Promise((resolve) => { releaseMine = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rows: Array<{ id: string }>; hasMore: boolean; nextCursor: string | null
      loadMore: () => Promise<void>; switchTab: (tab: 'MINE' | 'RECEIVED') => Promise<void>
    }
    const pending = vm.loadMore()
    await vm.switchTab('RECEIVED')
    await flushPromises()
    expect(trade.listReceivedSecondhandOffers).toHaveBeenCalledWith({ limit: 100 })
    expect(vm.hasMore).toBe(false)
    expect(vm.nextCursor).toBeNull()
    releaseMine?.(page([offer({ id: 'mine-old-page-2' })]))
    await pending
    expect(vm.rows.map((row) => row.id)).toEqual(['of-1'])
    expect(vm.rows[0]?.id).not.toBe('mine-old-page-2')
    wrapper.unmount()
  })

  it('触底注册续页；下拉刷新重置游标且不带旧 cursor', async () => {
    trade.listMySecondhandOffers
      .mockResolvedValueOnce(page([offer({ id: 'of-1' })], 'mine-2', true))
      .mockResolvedValueOnce(page([offer({ id: 'of-fresh' })]))
    const wrapper = await mountPage()
    expect(taro.useReachBottom).toHaveBeenCalledTimes(1)
    const refresh = taro.usePullDownRefresh.mock.calls[0]?.[0] as () => void
    refresh()
    await flushPromises()
    expect(trade.listMySecondhandOffers).toHaveBeenLastCalledWith({ limit: 100 })
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(2)
    expect(taro.stopPullDownRefresh).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('跨页返回：首帧不重拉，之后每次 didShow 都静默刷新', async () => {
    const wrapper = await mountPage()
    // 页面把刷新钩子交给 Taro.useDidShow；桩里取页面注册的那个回调直接驱动
    const didShow = taro.useDidShow.mock.calls[0]?.[0] as () => void
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(1)
    didShow()
    await flushPromises()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(1)
    didShow()
    await flushPromises()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})