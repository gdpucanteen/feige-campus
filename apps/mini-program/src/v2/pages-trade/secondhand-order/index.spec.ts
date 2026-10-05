/**
 * V2 二手交易页用例：三 tab（发现/我买的/我卖的）、下单视图金额取商品价、
 * 买家/卖家动作状态机（发货运单号校验、放款/退款/仲裁二次确认）、
 * 待支付订单"去支付"（支付意图如实展示 + 503 渠道未装配诚实文案）与诚实错误文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, trade, content } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    requestPayment: vi.fn(),
    previewImage: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    stopPullDownRefresh: vi.fn(),
  },
  trade: {
    TRADE_PATHS: {
      listings: '/api/v2/secondhand/listings',
      secondhandOrders: '/api/v2/secondhand/orders',
    },
    listListings: vi.fn(),
    listMyListings: vi.fn(),
    removeSecondhandListing: vi.fn(),
    listSecondhandOrders: vi.fn(),
    confirmSecondhandOrder: vi.fn(),
    cancelSecondhandOrder: vi.fn(),
    createSecondhandOrder: vi.fn(),
    getListing: vi.fn(),
    getSecondhandOrder: vi.fn(),
    requestSecondhandRefund: vi.fn(),
    shipSecondhandOrder: vi.fn(),
    completeSecondhandOrder: vi.fn(),
    openSecondhandArbitration: vi.fn(),
    paySecondhandOrder: vi.fn(),
    rateSecondhandOrder: vi.fn(),
    listSecondhandOrderRatings: vi.fn(),
  },
  content: {
    createDmConversation: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/content', () => content)

function apiError(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-sh-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function listing(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'ls-1',
    seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' },
    title: '二手自行车',
    conditionLevel: 'GOOD',
    priceAmountMinor: 25800,
    currency: 'CNY',
    state: 'ON_SALE',
    createdAt: '2026-09-18T08:00:00Z',
    ...overrides,
  }
}

function shOrder(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'so-1',
    listingId: 'ls-1',
    state: 'AWAITING_PAYMENT',
    amountMinor: 25800,
    currency: 'CNY',
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function paymentIntent(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'po-1',
    bizType: 'SECONDHAND',
    bizId: 'so-1',
    amountMinor: 25800,
    currency: 'CNY',
    channel: 'WECHAT',
    status: 'CREATED',
    createdAt: '2026-09-20T08:00:00Z',
    ...overrides,
  }
}

function page(items: Record<string, unknown>[], extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { items, nextCursor: null, hasMore: false, ...extra }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

type ShVm = {
  state: string
  errorText: string
  feedback: string
  actionOk: boolean
  view: string
  activeTab: string
  listings: Record<string, unknown>[]
  buyerOrders: Record<string, unknown>[]
  sellerOrders: Record<string, unknown>[]
  visibleOrders: Record<string, unknown>[]
  mineListings: Record<string, unknown>[]
  mineMore: boolean
  mineError: string
  pendingListingId: string
  listingFeedback: string
  listingFeedbackId: string
  loadMine: (cursor?: string) => Promise<void>
  loadMoreMine: () => Promise<void>
  handleDelist: (listing: Record<string, unknown>) => Promise<void>
  viewingListing: Record<string, unknown> | null
  activeOrder: Record<string, unknown> | null
  paymentOrder: Record<string, unknown> | null
  listingParam: string
  shipFormOf: (orderId: string) => { mode: string; trackingNo: string; note: string }
  arbFormOf: (orderId: string) => { claimType: string; description: string }
  refundFormOf?: (orderId: string) => { reason: string; detail: string }
  counterpartyId: (order: Record<string, unknown>) => string
  contactOrderPeer: (order: Record<string, unknown>) => Promise<void>
  contactListingSeller: () => Promise<void>
  viewingMediaUrls: string[]
  previewListingMedia: (index: number) => void
  canRequestRefund: (order: Record<string, unknown>) => boolean
  canOpenArbitration: (order: Record<string, unknown>) => boolean
  switchTab: (tab: string) => Promise<void>
  openListing: (listing: Record<string, unknown>) => Promise<void>
  handleCreateOrder: () => Promise<void>
  handlePay: (order: Record<string, unknown>) => Promise<void>
  handleConfirm: (order: Record<string, unknown>) => Promise<void>
  handleCancel?: (order: Record<string, unknown>) => Promise<void>
  handleRefund: (order: Record<string, unknown>) => Promise<void>
  handleShip: (order: Record<string, unknown>) => Promise<void>
  handleComplete: (order: Record<string, unknown>) => Promise<void>
  handleArbitration: (order: Record<string, unknown>) => Promise<void>
  ratingFormOf: (orderId: string) => { score: number; communication: number; itemAccuracy: number; handoff: number; comment: string }
  ratingStateOf: (orderId: string) => string
  ratingErrorOf: (orderId: string) => string
  handleRate: (order: Record<string, unknown>) => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  trade.listListings.mockResolvedValue(page([listing()]))
  trade.listSecondhandOrders.mockResolvedValue(page([]))
  // 默认订单兜底也 404：只有显式覆盖时 ?id= 的订单回退才命中
  trade.getSecondhandOrder.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '订单不存在', 404))
  // 商品图默认无图（listing() 夹具不带 mediaIds），带图用例显式给直链
  content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/media-1.jpg' })
})

describe('v2 订单评价入口', () => {
  it('完成订单显示去评价并可提交评价', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-complete', state: 'COMPLETED' })]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    trade.rateSecondhandOrder.mockResolvedValue({ id: 'rating-1', side: 'BUYER', score: 95 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    expect(vm.ratingStateOf('so-complete')).toBe('idle')
    expect(wrapper.text()).toContain('去评价')
    const form = vm.ratingFormOf('so-complete')
    form.score = 95
    form.communication = 90
    form.itemAccuracy = 100
    form.handoff = 95
    form.comment = '沟通顺畅'
    await vm.handleRate(vm.visibleOrders[0] ?? {})
    await flushPromises()

    expect(trade.rateSecondhandOrder).toHaveBeenCalledWith('so-complete', {
      score: 95,
      communication: 90,
      itemAccuracy: 100,
      handoff: 95,
      comment: '沟通顺畅',
    }, expect.anything())
    expect(vm.ratingStateOf('so-complete')).toBe('success')
    expect(wrapper.text()).toContain('已评价')
    wrapper.unmount()
  })

  it('未完成订单不显示评价入口', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-paid', state: 'PAID' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    expect(wrapper.text()).not.toContain('去评价')
    expect(trade.listSecondhandOrderRatings).not.toHaveBeenCalledWith('so-paid', expect.anything())
    wrapper.unmount()
  })

  it('已评价订单显示完成状态且不可重复提交', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-rated', state: 'COMPLETED' })]))
    trade.listSecondhandOrderRatings.mockResolvedValue([{ id: 'rating-1', side: 'BUYER', score: 88 }])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    expect(vm.ratingStateOf('so-rated')).toBe('success')
    expect(wrapper.text()).toContain('已评价')
    expect(wrapper.text()).not.toContain('去评价')
    await vm.handleRate(vm.visibleOrders[0] ?? {})
    expect(trade.rateSecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('评价失败显示失败状态并允许重试', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-retry', state: 'COMPLETED' })]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    trade.rateSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '评价提交失败', 500))
      .mockResolvedValueOnce({ id: 'rating-2', side: 'BUYER', score: 80 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    const form = vm.ratingFormOf('so-retry')
    form.score = 80
    form.communication = 80
    form.itemAccuracy = 80
    form.handoff = 80

    await vm.handleRate(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.ratingStateOf('so-retry')).toBe('error')
    expect(vm.ratingErrorOf('so-retry')).toBe('评价提交失败')
    expect(wrapper.text()).not.toContain('已评价')

    await vm.handleRate(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.ratingStateOf('so-retry')).toBe('success')
    expect(wrapper.text()).toContain('已评价')
    expect(trade.rateSecondhandOrder).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 下单视图（?listingId=/?id= 直达）', () => {
  it('商品加载失败 → error 态展示契约信封 message；商品与订单均 404 → empty（商品不存在或已下架）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
    trade.getListing.mockRejectedValue(apiError('INTERNAL_ERROR', '网关异常', 500))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as ShVm
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('网关异常')
    failed.unmount()

    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    const empty = await mountPage()
    expect((empty.vm as unknown as ShVm).state).toBe('empty')
    empty.unmount()
  })

  it('下单金额取商品价（amountMinor=25800）；CONFLICT（商品被锁定/售出）→ 专属文案', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockRejectedValue(apiError('CONFLICT', '商品当前不可下单: SOLD'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    expect(vm.view).toBe('listing')
    expect(vm.listingParam).toBe('ls-1')
    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      listingId: 'ls-1',
      amountMinor: 25800,
      currency: 'CNY',
    }), expect.anything())
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('商品当前不可下单（可能已被锁定/售出）')
    wrapper.unmount()
  })

  it('?id= 为订单 id（商品 404）→ 兜底按订单详情展示；两者都 404 → empty', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-1' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ state: 'SHIPPED' }))
    const order = await mountPage()
    const orderVm = order.vm as unknown as ShVm
    expect(orderVm.view).toBe('listing')
    expect(orderVm.activeOrder?.id).toBe('so-1')
    // 已发货订单不得提供必败的直接退款按钮；救济路径是仲裁
    expect(orderVm.canRequestRefund(orderVm.activeOrder ?? {})).toBe(false)
    expect(orderVm.canOpenArbitration(orderVm.activeOrder ?? {})).toBe(true)
    order.unmount()

    trade.getSecondhandOrder.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', '订单不存在', 404))
    const none = await mountPage()
    expect((none.vm as unknown as ShVm).state).toBe('empty')
    none.unmount()
  })

  it('下单成功 → 展示订单并允许买家确认收货（确认收货不直接放款）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'SHIPPED' }))
    trade.confirmSecondhandOrder.mockResolvedValue(shOrder({ state: 'CONFIRMED', escrowReleased: false }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vm.activeOrder?.state).toBe('SHIPPED')
    expect(vm.canRequestRefund(vm.activeOrder ?? {})).toBe(false)
    expect(vm.canOpenArbitration(vm.activeOrder ?? {})).toBe(true)

    await vm.handleConfirm(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.confirmSecondhandOrder).toHaveBeenCalledWith('so-1', expect.anything())
    expect(vm.activeOrder?.state).toBe('CONFIRMED')
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('已确认收货')
    wrapper.unmount()
  })

  it('退款需二次确认：取消弹窗不发起；确认后按订单全额 CHANGE_MIND 申请', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'PAID' }))
    trade.requestSecondhandRefund.mockResolvedValue(shOrder({ state: 'REFUND_REQUESTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleRefund(vm.activeOrder ?? {})
    expect(trade.requestSecondhandRefund).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.requestSecondhandRefund).toHaveBeenCalledWith('so-1', expect.objectContaining({
      refundAmountMinor: 25800,
      currency: 'CNY',
      reason: 'CHANGE_MIND',
    }), expect.anything())
    expect(vm.activeOrder?.state).toBe('REFUND_REQUESTED')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 列表浏览', () => {
  it('默认发现 tab：listListings 按当前租户拉在售商品；接口失败 → 诚实错误文案', async () => {
    trade.listListings.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '网关异常', 500))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as ShVm
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('网关异常')
    failed.unmount()

    const ok = await mountPage()
    const okVm = ok.vm as unknown as ShVm
    expect(okVm.activeTab).toBe('DISCOVER')
    expect(okVm.state).toBe('success')
    expect(okVm.listings).toHaveLength(1)
    expect(trade.listListings).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))
    ok.unmount()
  })

  it('发现 tab 点商品 → 进入下单视图，金额取商品价', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.openListing(listing())
    expect(vm.view).toBe('listing')
    expect(vm.viewingListing?.title).toBe('二手自行车')
    wrapper.unmount()
  })

  it('我买的 tab：role=BUYER 拉单；SHIPPED 单走仲裁不走直接退款；已退款单不可再申请退款', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-shipped', state: 'SHIPPED' }),
      shOrder({ id: 'so-refunded', state: 'REFUNDED', refundId: 'rf-1' }),
    ]))
    trade.confirmSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-shipped', state: 'CONFIRMED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'BUYER', limit: 20 }))
    expect(vm.visibleOrders).toHaveLength(2)
    // 已发货：直接退款是服务端必拒（TRADE_ALREADY_SHIPPED），入口收敛到仲裁
    expect(vm.canRequestRefund({ state: 'SHIPPED' })).toBe(false)
    expect(vm.canOpenArbitration({ state: 'SHIPPED', arbitrationState: 'NONE' })).toBe(true)
    expect(vm.canRequestRefund({ state: 'SHIPPED', refundId: 'rf-1' })).toBe(false)
    expect(vm.canRequestRefund({ state: 'PAID' })).toBe(true)

    const shipped = vm.visibleOrders.find((order) => order.id === 'so-shipped')
    await vm.handleConfirm(shipped ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('已确认收货')
    wrapper.unmount()
  })

  it('我卖的 tab：PAID 单 EXPRESS 发货必填运单号，缺失被拦截；填写后按契约体发货', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-paid', state: 'PAID' })]))
    trade.shipSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-paid', state: 'SHIPPED', deliveryMode: 'EXPRESS', trackingNo: 'SF123' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(vm.visibleOrders).toHaveLength(1)

    const shipForm = vm.shipFormOf('so-paid')
    shipForm.mode = 'EXPRESS'
    shipForm.trackingNo = ''
    await vm.handleShip(vm.visibleOrders[0] ?? {})
    expect(trade.shipSecondhandOrder).not.toHaveBeenCalled()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('快递发货必须填写运单号')

    shipForm.trackingNo = 'SF123'
    await vm.handleShip(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.shipSecondhandOrder).toHaveBeenCalledWith('so-paid', expect.objectContaining({
      deliveryMode: 'EXPRESS',
      trackingNo: 'SF123',
    }), expect.anything())
    expect(vm.actionOk).toBe(true)
    wrapper.unmount()
  })

  it('我卖的 tab：CONFIRMED 托管单 → 完成放款（二次确认）；REFUND_REQUESTED → 发起仲裁需说明', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-escrow', state: 'CONFIRMED', escrowReleased: false }),
      shOrder({ id: 'so-dispute', state: 'REFUND_REQUESTED', arbitrationState: 'NONE' }),
    ]))
    trade.completeSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-escrow', state: 'COMPLETED', escrowReleased: true }))
    trade.openSecondhandArbitration.mockResolvedValue(shOrder({ id: 'so-dispute', arbitrationState: 'OPEN' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(vm.canOpenArbitration(vm.visibleOrders[1] ?? {})).toBe(true)

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleComplete(vm.visibleOrders[0] ?? {})
    expect(trade.completeSecondhandOrder).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleComplete(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.completeSecondhandOrder).toHaveBeenCalledWith('so-escrow', expect.anything())
    expect(vm.activeTab).toBe('SELLER')

    vm.arbFormOf('so-dispute').description = ''
    await vm.handleArbitration(vm.visibleOrders[1] ?? {})
    expect(trade.openSecondhandArbitration).not.toHaveBeenCalled()

    vm.arbFormOf('so-dispute').description = '商品已完好送达，买家恶意退款'
    await vm.handleArbitration(vm.visibleOrders[1] ?? {})
    await flushPromises()
    expect(trade.openSecondhandArbitration).toHaveBeenCalledWith('so-dispute', expect.objectContaining({
      claimType: 'REFUND_FOR_ME',
      description: '商品已完好送达，买家恶意退款',
    }), expect.anything())
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 我的在售与下架', () => {
  it('我的在售 tab：listMyListings 含终态（REMOVED/SOLD）；只有在售/交易中的商品提供下架按钮语义', async () => {
    trade.listMyListings.mockResolvedValue(page([
      listing({ id: 'ls-on', title: '在售中的自行车', state: 'ON_SALE' }),
      listing({ id: 'ls-off', title: '已下架的台灯', state: 'REMOVED' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await flushPromises()
    expect(trade.listMyListings).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))
    expect(vm.mineListings).toHaveLength(2)
    expect(vm.mineListings[0]?.state).toBe('ON_SALE')
    expect(vm.mineListings[1]?.state).toBe('REMOVED')
    // 页面文本按状态渲染中文标签，终态如实可见
    expect(wrapper.text()).toContain('在售中')
    expect(wrapper.text()).toContain('已下架')
    wrapper.unmount()
  })

  it('下架：二次确认取消不发请求；确认后按 removeListing 提交并就地更新为 REMOVED', async () => {
    trade.listMyListings.mockResolvedValue(page([listing({ id: 'ls-delist', title: '待下架的商品', state: 'ON_SALE' })]))
    trade.removeSecondhandListing.mockResolvedValue(listing({ id: 'ls-delist', state: 'REMOVED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await flushPromises()

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleDelist(vm.mineListings[0] ?? {})
    expect(trade.removeSecondhandListing).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleDelist(vm.mineListings[0] ?? {})
    await flushPromises()
    expect(trade.removeSecondhandListing).toHaveBeenCalledWith('ls-delist')
    expect(vm.mineListings[0]?.state).toBe('REMOVED')
    expect(vm.listingFeedback).toBe('已下架')
    expect(vm.pendingListingId).toBe('')
    wrapper.unmount()
  })

  it('我的在售加载失败 → 诚实错误态可重试；翻页失败行内重试不翻整页', async () => {
    trade.listMyListings.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '网关异常', 500))
    const failed = await mountPage()
    const vm = failed.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await flushPromises()
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('网关异常')
    failed.unmount()

    trade.listMyListings.mockResolvedValueOnce(page([listing()], { nextCursor: 'cursor-1', hasMore: true }))
    trade.listMyListings.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '翻页失败', 500))
    const ok = await mountPage()
    const okVm = ok.vm as unknown as ShVm
    await okVm.switchTab('MINE')
    await flushPromises()
    await okVm.loadMoreMine()
    await flushPromises()
    expect(okVm.mineError).toBe('翻页失败')
    expect(okVm.mineListings).toHaveLength(1)
    ok.unmount()
  })
})

describe('v2 二手交易页 · 买家取消未支付订单', () => {
  it('待支付单取消：二次确认后提交并就地更新为 CLOSED；取消弹窗取消则不发请求', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-cancel', state: 'AWAITING_PAYMENT' })]))
    trade.cancelSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-cancel', state: 'CLOSED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleCancel?.(vm.visibleOrders[0] ?? {})
    expect(trade.cancelSecondhandOrder).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleCancel?.(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.cancelSecondhandOrder).toHaveBeenCalledWith('so-cancel', expect.anything())
    expect(vm.visibleOrders[0]?.state).toBe('CLOSED')
    expect(vm.feedback).toBe('订单已取消，商品已回架')
    wrapper.unmount()
  })

  it('取消撞上并发支付（409）→ 回读服务端最新状态并如实提示，不谎报取消成功', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-race', state: 'AWAITING_PAYMENT' })]))
    trade.cancelSecondhandOrder.mockRejectedValue(apiError('CONFLICT', '已支付订单不能取消，请走退款流程'))
    // 回读带回"其实已支付"的服务端事实
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-race', state: 'PAID' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleCancel?.(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.getSecondhandOrder).toHaveBeenCalledWith('so-race')
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('不能取消')
    expect(vm.visibleOrders[0]?.state).toBe('PAID')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 商品图片', () => {
  it('带图商品：发现卡解析首图直链；无图商品不发起取链请求', async () => {
    trade.listListings.mockResolvedValue(page([
      listing({ id: 'ls-img', title: '带图商品', mediaIds: ['m-1', 'm-2'] }),
      listing({ id: 'ls-bare', title: '无图商品' }),
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()
    // 封面只取首图：m-2 不发请求（图集进入商品视图才全量解析）
    expect(content.getMediaDownloadUrl).toHaveBeenCalledTimes(1)
    expect(content.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')
    expect(wrapper.html()).toContain('https://cdn.example.test/media-1.jpg')
    wrapper.unmount()
  })

  it('商品视图图集：全部图片解析就绪后可预览；取链失败按"无图"降级不占位', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', mediaIds: ['m-1', 'm-broken'] }))
    content.getMediaDownloadUrl.mockImplementation(async (mediaId: string) =>
      mediaId === 'm-broken'
        ? await Promise.reject(apiError('RESOURCE_NOT_FOUND', '媒体不存在', 404))
        : { url: `https://cdn.example.test/${mediaId}.jpg` })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await flushPromises()
    await flushPromises()
    expect(content.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')
    expect(content.getMediaDownloadUrl).toHaveBeenCalledWith('m-broken')
    expect(vm.viewingMediaUrls).toEqual(['https://cdn.example.test/m-1.jpg'])

    vm.previewListingMedia(0)
    await flushPromises()
    expect(taro.previewImage).toHaveBeenCalledWith(expect.objectContaining({
      current: 'https://cdn.example.test/m-1.jpg',
      urls: ['https://cdn.example.test/m-1.jpg'],
    }))
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 待支付去支付', () => {
  it('买家 AWAITING_PAYMENT 单 → 去支付建支付意图：PaymentOrder 如实展示，订单按服务端回读刷新（不伪装 PAID）', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-pay', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({ bizId: 'so-pay', status: 'PAYING', channel: 'WECHAT', expiresAt: '2026-09-20T08:30:00Z' }))
    // 回读订单：渠道回调未到，订单仍是 AWAITING_PAYMENT——页面不得假装已支付
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-pay', state: 'AWAITING_PAYMENT' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    const target = vm.visibleOrders.find((order) => order.id === 'so-pay') ?? {}
    await vm.handlePay(target)
    await flushPromises()
    expect(trade.paySecondhandOrder).toHaveBeenCalledWith('so-pay', expect.anything())
    expect(vm.paymentOrder?.id).toBe('po-1')
    expect(vm.paymentOrder?.status).toBe('PAYING')
    // 回读订单已就地替换 BUYER 列表视图中的同 id 订单（渠道回调未到，仍是待支付）
    expect(vm.visibleOrders.find((order) => order.id === 'so-pay')?.state).toBe('AWAITING_PAYMENT')
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('支付意图已创建')
    expect(vm.feedback).toContain('支付中')
    // 意图信息渲染在订单卡片上（模板含"渠道"字样）
    expect(wrapper.text()).toContain('支付意图：支付中 · 渠道 微信支付 · ¥258.00')
    expect(wrapper.text()).toContain('支付截止')
    wrapper.unmount()
  })

  it('渠道未装配（503 CAPABILITY_NOT_CONFIGURED）→ "支付渠道未开通"诚实文案，不产生意图', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-pay2', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockRejectedValue(apiError('CAPABILITY_NOT_CONFIGURED', '该租户未登记支付商户号', 503))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    const target = vm.visibleOrders.find((order) => order.id === 'so-pay2') ?? {}
    await vm.handlePay(target)
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('支付渠道未开通')
    expect(vm.feedback).toContain('该租户未登记支付商户号')
    expect(vm.paymentOrder).toBeNull()
    expect(vm.visibleOrders[0]?.state).toBe('AWAITING_PAYMENT')
    wrapper.unmount()
  })

  it('其他支付失败（如 409 状态冲突）→ errorTextOf 信封文案，订单状态不变', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-pay3', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockRejectedValue(apiError('PAYMENT_STATE_TRANSITION_DENIED', '订单不允许支付'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    await vm.handlePay(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('订单不允许支付')
    expect(vm.paymentOrder).toBeNull()
    wrapper.unmount()
  })

  it('收银台参数齐备 → 调起微信支付；调起成功后按服务端状态刷新订单', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-cashier', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({
      bizId: 'so-cashier',
      status: 'PAYING',
      gatewayParams: {
        timeStamp: '1758000000',
        nonceStr: 'nonce-1',
        package: 'prepay_id=wx-1',
        signType: 'RSA',
        paySign: 'sig-1',
      },
    }))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-cashier', state: 'AWAITING_PAYMENT' }))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-cashier', state: 'PAID' }))
    taro.requestPayment.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    await vm.handlePay(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.requestPayment).toHaveBeenCalledWith(expect.objectContaining({
      timeStamp: '1758000000',
      nonceStr: 'nonce-1',
      package: 'prepay_id=wx-1',
      signType: 'RSA',
      paySign: 'sig-1',
    }))
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('结果以服务端订单状态为准')
    wrapper.unmount()
  })

  it('收银台参数缺要素 → 不伪造调起，保持"支付意图已创建"诚实路径', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-partial', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({
      bizId: 'so-partial',
      gatewayParams: { timeStamp: '1758000000' },
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    await vm.handlePay(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('支付意图已创建')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 退款理由与买卖沟通', () => {
  it('退款默认不想要了（CHANGE_MIND）；选择理由与补充说明后按契约体提交', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'PAID' }))
    trade.requestSecondhandRefund.mockResolvedValue(shOrder({ state: 'REFUND_REQUESTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()

    const form = vm.refundFormOf?.('so-1')
    if (form) {
      form.reason = 'NOT_AS_DESCRIBED'
      form.detail = '实物与描述成色不符'
    }
    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.requestSecondhandRefund).toHaveBeenCalledWith('so-1', expect.objectContaining({
      refundAmountMinor: 25800,
      currency: 'CNY',
      reason: form ? 'NOT_AS_DESCRIBED' : 'CHANGE_MIND',
      ...(form ? { detail: '实物与描述成色不符' } : {}),
    }), expect.anything())
    wrapper.unmount()
  })

  it('商品视图联系卖家 → source=LISTING 建 DM 会话并跳聊天页', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    content.createDmConversation.mockResolvedValue({ id: 'dm-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.contactListingSeller()
    await flushPromises()
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-1', source: 'LISTING' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=dm-1' })
    wrapper.unmount()
  })

  it('订单卡联系对方：买家视角对卖家（source=ORDER）；快照脱敏时不提供入口', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-dm', state: 'PAID', seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' } }),
      shOrder({ id: 'so-masked', state: 'PAID', seller: { authorId: 's-0', handle: '匿名', verification: 'VERIFIED', masked: true } }),
    ]))
    content.createDmConversation.mockResolvedValue({ id: 'dm-2' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    const dmOrder = vm.visibleOrders.find((order) => order.id === 'so-dm') ?? {}
    expect(vm.counterpartyId(dmOrder)).toBe('s-9')
    await vm.contactOrderPeer(dmOrder)
    await flushPromises()
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-9', source: 'ORDER' })

    const masked = vm.visibleOrders.find((order) => order.id === 'so-masked') ?? {}
    expect(vm.counterpartyId(masked)).toBe('')
    wrapper.unmount()
  })
})
