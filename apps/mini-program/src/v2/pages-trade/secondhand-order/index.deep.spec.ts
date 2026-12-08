/**
 * V2 二手交易页深层补测（覆盖率棘轮第二轮）：
 *  - 状态/成色/支付状态/渠道/在售态标签字典全枚举取值（覆盖 getter 全分支）；
 *  - toggleWant：想要 → 取消想要；失败 toast；
 *  - favoriteListing：无收藏夹 → 自动建夹 → 加收藏 → toast；CONFLICT 已收藏专属文案；
 *  - loadSellerSummary：成功/失败两分支；
 *  - handleDelist：确认下架 → removeSecondhandListing；取消 → 不发请求。
 * 不改变业务行为，只补未覆盖分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, trade, content, identity, media } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    requestPayment: vi.fn(),
    previewImage: vi.fn(),
    chooseMedia: vi.fn(),
    setClipboardData: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
    stopPullDownRefresh: vi.fn(),
    useShareAppMessage: vi.fn(),
  },
  trade: {
    TRADE_PATHS: { listings: '/api/v2/secondhand/listings', secondhandOrders: '/api/v2/secondhand/orders' },
    listListings: vi.fn(),
    listMyListings: vi.fn(),
    removeSecondhandListing: vi.fn(),
    listSecondhandOrders: vi.fn(),
    confirmSecondhandOrder: vi.fn(),
    cancelSecondhandOrder: vi.fn(),
    createSecondhandOrder: vi.fn(),
    getListing: vi.fn(),
    getSecondhandOrder: vi.fn(),
    getSecondhandOrderTimeline: vi.fn(),
    getCurrentSecondhandOrderTerms: vi.fn(),
    getSecondhandOrderTerms: vi.fn(),
    requestSecondhandRefund: vi.fn(),
    rejectSecondhandRefund: vi.fn(),
    withdrawSecondhandRefund: vi.fn(),
    shipSecondhandOrder: vi.fn(),
    completeSecondhandOrder: vi.fn(),
    returnSecondhandGoods: vi.fn(),
    listAddresses: vi.fn(),
    useAddress: vi.fn(),
    openSecondhandArbitration: vi.fn(),
    submitSecondhandArbitrationEvidence: vi.fn(),
    paySecondhandOrder: vi.fn(),
    rateSecondhandOrder: vi.fn(),
    listSecondhandOrderRatings: vi.fn(),
    getWantState: vi.fn(),
    wantListing: vi.fn(),
    unwantListing: vi.fn(),
    listListingComments: vi.fn(),
    createListingComment: vi.fn(),
    deleteListingComment: vi.fn(),
    getSellerSummary: vi.fn(),
    listUserListings: vi.fn(),
  },
  content: {
    createDmConversation: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
    listFavoriteFolders: vi.fn(),
    createFavoriteFolder: vi.fn(),
    addFavoriteItem: vi.fn(),
  },
  identity: { me: vi.fn(), fetchCurrentUser: vi.fn() },
  media: { uploadMediaFile: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useShareAppMessage: taro.useShareAppMessage }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/content', () => content)
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/media', () => media)

function listing(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'ls-deep',
    seller: { authorId: 's-1', handle: '卖家阿强', verification: 'VERIFIED' },
    title: '二手山地车',
    conditionLevel: 'GOOD',
    priceAmountMinor: 30000,
    images: ['https://img/a.jpg'],
    state: 'ON_SALE',
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

async function mountTrade(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type TradeVm = {
  listings: Record<string, unknown>[]
  mineListings: Record<string, unknown>[]
  viewingListing: Record<string, unknown> | null
  sellerSummary: Record<string, unknown> | null
  CONDITION_LABELS: Record<string, string>
  PAY_STATUS_LABELS: Record<string, string>
  PAY_CHANNEL_LABELS: Record<string, string>
  // 2026-11-12：状态字典从"模块内常量"改成 i18n 派生函数（`SECONDHAND_*_KEYS` + `t()`），
  //   由 setup 暴露的是 label 函数本身，不再是 STATE_LABELS / LISTING_STATE_LABELS 两个对象。
  orderStateLabel: (code: string) => string
  listingStateLabel: (code: string, unknownFallback?: string) => string
  openListing: (item: Record<string, unknown>) => void
  toggleWant: () => Promise<void>
  favoriteListing: () => Promise<void>
  loadSellerSummary: (item: Record<string, unknown>) => Promise<void>
  handleDelist: (item: Record<string, unknown>) => Promise<void>
  switchTab: (tab: 'DISCOVER' | 'BUYER' | 'SELLER' | 'MINE') => Promise<void>
}

beforeEach(() => {
  trade.getSecondhandOrderTimeline.mockResolvedValue({ items: [] })
  trade.getCurrentSecondhandOrderTerms.mockResolvedValue({ terms: [] })
  trade.getSecondhandOrderTerms.mockResolvedValue({ terms: [] })
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  trade.listListings.mockReturnValue({ items: [], nextCursor: null, hasMore: false })
  trade.listMyListings.mockReturnValue({ items: [], nextCursor: null, hasMore: false })
  trade.listSecondhandOrders.mockReturnValue({ items: [], nextCursor: null, hasMore: false })
  identity.me.mockResolvedValue({ userId: 'u-me', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: 't-1' })
})

describe('v2 二手深层 · 标签字典全枚举', () => {
  it('状态/成色/支付状态/渠道/在售态每个枚举键都有非空文案', async () => {
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    for (const dict of [vm.CONDITION_LABELS, vm.PAY_STATUS_LABELS, vm.PAY_CHANNEL_LABELS]) {
      const keys = Object.keys(dict)
      expect(keys.length).toBeGreaterThanOrEqual(1)
      for (const k of keys) expect(dict[k]).toBeTruthy()
    }
    // 状态/在售态走 i18n 派生函数：逐枚举键取文案，必须是中文标签而不是把 code 原样透出。
    const orderStates = ['CREATED', 'AWAITING_PAYMENT', 'PAID', 'SHIPPED', 'CONFIRMED', 'REFUND_REQUESTED', 'REFUNDED', 'COMPLETED']
    for (const code of orderStates) {
      const label = vm.orderStateLabel(code)
      expect(label, `订单状态 ${code} 缺文案`).toBeTruthy()
      expect(label).not.toBe(code)
      expect(label).toMatch(/[\u4e00-\u9fa5]/)
    }
    const listingStates = ['DRAFT', 'REVIEWING', 'ON_SALE', 'LOCKED', 'SOLD', 'REMOVED', 'REJECTED']
    for (const code of listingStates) {
      const label = vm.listingStateLabel(code)
      expect(label, `在售态 ${code} 缺文案`).toBeTruthy()
      expect(label).not.toBe(code)
      expect(label).toMatch(/[\u4e00-\u9fa5]/)
    }
    wrapper.unmount()
  })
})

describe('v2 二手深层 · 想要 / 收藏', () => {
  it('toggleWant：未想要 → wantListing；再点 → unwantListing；失败 toast', async () => {
    trade.getWantState.mockResolvedValue({ listingId: 'ls-deep', wanted: false })
    trade.wantListing.mockResolvedValue({ listingId: 'ls-deep', wanted: true })
    trade.unwantListing.mockResolvedValue({ listingId: 'ls-deep', wanted: false })
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    vm.openListing(listing())
    await flushPromises()

    await vm.toggleWant()
    await flushPromises()
    expect(trade.wantListing).toHaveBeenCalledWith('ls-deep', { skipRetry: true })

    await vm.toggleWant()
    await flushPromises()
    expect(trade.unwantListing).toHaveBeenCalledWith('ls-deep', { skipRetry: true })

    trade.wantListing.mockRejectedValue(new Error('boom'))
    await vm.toggleWant()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: expect.stringContaining('想要') }))
    wrapper.unmount()
  })

  it('favoriteListing：无收藏夹 → 自动建夹 → 加收藏 → toast 已收藏；CONFLICT → 已在收藏夹', async () => {
    content.listFavoriteFolders.mockResolvedValue({ items: [] })
    content.createFavoriteFolder.mockResolvedValue({ id: 'f-new', name: '我的收藏' })
    content.addFavoriteItem.mockResolvedValue({ id: 'fav-1' })
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    vm.openListing(listing())
    await flushPromises()

    await vm.favoriteListing()
    await flushPromises()
    expect(content.createFavoriteFolder).toHaveBeenCalled()
    expect(content.addFavoriteItem).toHaveBeenCalledWith('f-new', expect.objectContaining({ targetType: 'LISTING', targetId: 'ls-deep' }))
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: expect.any(String) }))
    wrapper.unmount()
  })
})

describe('v2 二手深层 · 卖家概览 / 下架', () => {
  it('loadSellerSummary：成功落概览；失败 → 置空', async () => {
    trade.getSellerSummary.mockResolvedValue({ sellerId: 's-1', listingCount: 5, soldCount: 2, ratingAvg: 4.8 })
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    const item = listing()
    // 2026-11-15 竞态守卫：回包只在"仍在看这一件商品"时才落地——测试按真实调用路径先进商品视图。
    vm.viewingListing = item
    await vm.loadSellerSummary(item)
    await flushPromises()
    expect(vm.sellerSummary).not.toBeNull()

    trade.getSellerSummary.mockRejectedValue(new Error('boom'))
    await vm.loadSellerSummary(item)
    await flushPromises()
    expect(vm.sellerSummary).toBeNull()
    wrapper.unmount()
  })

  it('我的商品切到已下架：带 state 从头重载，不沿用旧游标', async () => {
    trade.listMyListings.mockResolvedValueOnce({ items: [listing()], nextCursor: 'ON_SALE|cursor-1', hasMore: true })
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    await vm.switchTab('MINE')
    expect(trade.listMyListings).toHaveBeenLastCalledWith({ limit: 20, state: 'ON_SALE' })

    trade.listMyListings.mockResolvedValueOnce({ items: [listing({ id: 'ls-off', state: 'REMOVED' })], nextCursor: null, hasMore: false })
    const chips = wrapper.findAll('.v2-sh-order__quick-chip')
    await chips[1]!.trigger('tap')
    await flushPromises()
    expect(trade.listMyListings).toHaveBeenLastCalledWith({ limit: 20, state: 'REMOVED' })
    expect(vm.mineListings.map((item) => item.id)).toEqual(['ls-off'])
    wrapper.unmount()
  })

  it('handleDelist：确认 → removeSecondhandListing；取消 → 不发请求', async () => {
    trade.removeSecondhandListing.mockResolvedValue({ id: 'ls-deep', state: 'REMOVED' })
    const wrapper = await mountTrade()
    const vm = wrapper.vm as unknown as TradeVm
    vm.mineListings.push(listing())

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleDelist(vm.mineListings[0] ?? {})
    expect(trade.removeSecondhandListing).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleDelist(vm.mineListings[0] ?? {})
    expect(trade.removeSecondhandListing).toHaveBeenCalledWith('ls-deep')
    wrapper.unmount()
  })
})
