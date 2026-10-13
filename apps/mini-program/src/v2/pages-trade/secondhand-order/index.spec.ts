/**
 * V2 二手交易页用例：三 tab（发现/我买的/我卖的）、下单视图金额取商品价、
 * 买家/卖家动作状态机（发货运单号校验、放款/退款/仲裁二次确认）、
 * 待支付订单"去支付"（支付意图如实展示 + 503 渠道未装配诚实文案）与诚实错误文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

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
    requestPayment: vi.fn(),
    previewImage: vi.fn(),
    chooseMedia: vi.fn(),
    setClipboardData: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    useReachBottom: vi.fn(),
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
  identity: {
    me: vi.fn(),
  },
  media: {
    // 举证卡片：先上传成媒体再拿 mediaId 当 fileReference
    uploadMediaFile: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/content', () => content)
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/media', () => media)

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
  evidenceFormOf: (orderId: string) => { fileReference: string; fileName: string; description: string; uploading: boolean; error: string }
  canSubmitEvidence: (order: Record<string, unknown>) => boolean
  chooseEvidence: (order: Record<string, unknown>) => void
  uploadEvidence: (order: Record<string, unknown>, filePath: string) => Promise<void>
  submitEvidence: (order: Record<string, unknown>) => Promise<void>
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
  // 互动层默认事实：未想要 0 计数、无留言、卖家概览无评分（诚实缺席）
  trade.getWantState.mockResolvedValue({ listingId: 'ls-1', wanted: false, wantCount: 0 })
  trade.listListingComments.mockResolvedValue(page([]))
  trade.getSellerSummary.mockResolvedValue({ sellerUserId: 's-1', soldCount: 3, ratingCount: 0 })
  identity.me.mockResolvedValue({ userId: 'me-1', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: '1' })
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

    // 自取地点（V76 起落库回显）：订单详情信息区展示，未填缺席
    const detailText = order.find('.v2-sh-order__detail-meta').text()
    expect(detailText).not.toContain('自取地点')
    order.unmount()

    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      state: 'SHIPPED',
      pickupAddress: '宿舍区 5 栋快递驿站',
      deliveryMode: 'IN_PERSON',
    }))
    const withAddress = await mountPage()
    const withAddrMeta = withAddress.find('.v2-sh-order__detail-meta').text()
    expect(withAddrMeta).toContain('自取地点：宿舍区 5 栋快递驿站')
    // 交付方式（V73 起随发货 CAS 冻结回显）：当面交付不带运单号
    expect(withAddrMeta).toContain('交付方式：当面交付')
    expect(withAddrMeta).not.toContain('运单号')
    withAddress.unmount()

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
      shOrder({ id: 'so-refunded', state: 'REFUNDED', refundAmountMinor: 25800 }),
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
    expect(vm.canRequestRefund({ state: 'SHIPPED', refundAmountMinor: 25800 })).toBe(false)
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

  it('我卖的 tab：校内自取的请求体里根本没有 trackingNo 键（即便输入框里有字）', async () => {
    // 服务端把"无运单交付不能带运单号"当硬闸（自取点位有 pickupAddress 自己的列，
    // 单号位只放真实快递单号）。这里钉的是本端不会自己撞那条 400：
    // 用精确对象匹配，多一个 trackingNo 键就红。
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-paid', state: 'PAID' })]))
    trade.shipSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-paid', state: 'SHIPPED', deliveryMode: 'CAMPUS_PICKUP' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('SELLER')
    await flushPromises()

    const shipForm = vm.shipFormOf('so-paid')
    shipForm.mode = 'CAMPUS_PICKUP'
    shipForm.trackingNo = 'A栋-103'
    await vm.handleShip(vm.visibleOrders[0] ?? {})
    await flushPromises()

    expect(trade.shipSecondhandOrder).toHaveBeenCalledWith('so-paid', { deliveryMode: 'CAMPUS_PICKUP' }, expect.anything())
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
    // 契约要求 source=LISTING 必带 listingId：不带它，服务端的商品准入与会话绑定都不会发生
    expect(content.createDmConversation).toHaveBeenCalledWith({
      peerUserId: 's-1', source: 'LISTING', listingId: 'ls-1',
    })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=dm-1' })
    wrapper.unmount()
  })

  it('匿名商品的 seller.authorId 是服务端别名，不拿来当私信对象', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ anonymous: true, seller: { authorId: 'alias-1' } }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.contactListingSeller()
    await flushPromises()
    expect(content.createDmConversation).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('非 ON_SALE 商品（已售出）不给下单出口：本地拦住，不发出必败的 createSecondhandOrder', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ state: 'SOLD' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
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

describe('v2 二手交易页 · 商品互动层（想要/收藏/留言/卖家概览）', () => {
  it('想要 Toggle：进入商品视图拉取状态，未想要 → wantListing，已想要 → unwantListing，计数以服务端返回为准', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getWantState.mockResolvedValue({ listingId: 'ls-1', wanted: false, wantCount: 7 })
    trade.wantListing.mockResolvedValue({ listingId: 'ls-1', wanted: true, wantCount: 8 })
    trade.unwantListing.mockResolvedValue({ listingId: 'ls-1', wanted: false, wantCount: 7 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      wantStates: Record<string, { wanted: boolean; wantCount: number }>
      toggleWant: () => Promise<void>
    }
    await flushPromises()
    expect(trade.getWantState).toHaveBeenCalledWith('ls-1')
    expect(vm.wantStates['ls-1']).toEqual({ listingId: 'ls-1', wanted: false, wantCount: 7 })

    await vm.toggleWant()
    await flushPromises()
    expect(trade.wantListing).toHaveBeenCalledWith('ls-1', expect.anything())
    expect(vm.wantStates['ls-1']?.wanted).toBe(true)
    expect(vm.wantStates['ls-1']?.wantCount).toBe(8)

    await vm.toggleWant()
    await flushPromises()
    expect(trade.unwantListing).toHaveBeenCalledWith('ls-1', expect.anything())
    expect(vm.wantStates['ls-1']?.wanted).toBe(false)
    wrapper.unmount()
  })

  it('收藏商品：取第一个收藏夹兜底（无夹则建"默认收藏"），LISTING 目标 409 → "已在收藏夹中"', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    content.listFavoriteFolders.mockResolvedValue(page([{ id: 'folder-1', name: '默认收藏', itemCount: 0, createdAt: '2026-10-01T08:00:00Z' }]))
    content.addFavoriteItem.mockRejectedValueOnce(apiError('CONFLICT', '重复收藏'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { favoriteListing: () => Promise<void> }
    await flushPromises()

    await vm.favoriteListing()
    await flushPromises()
    expect(content.addFavoriteItem).toHaveBeenCalledWith('folder-1', { targetType: 'LISTING', targetId: 'ls-1' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已在收藏夹中' }))

    // 空收藏夹 → 先建默认夹再收藏
    vi.mocked(taro.showToast).mockClear()
    content.addFavoriteItem.mockResolvedValueOnce({ id: 'fav-1', folderId: 'folder-new', targetType: 'LISTING', targetId: 'ls-1', createdAt: '2026-10-08T00:00:00Z' })
    content.listFavoriteFolders.mockResolvedValueOnce(page([]))
    content.createFavoriteFolder.mockResolvedValueOnce({ id: 'folder-new', name: '默认收藏', itemCount: 0, createdAt: '2026-10-08T00:00:00Z' })
    await vm.favoriteListing()
    await flushPromises()
    expect(content.createFavoriteFolder).toHaveBeenCalledWith({ name: '默认收藏' })
    expect(content.addFavoriteItem).toHaveBeenCalledWith('folder-new', { targetType: 'LISTING', targetId: 'ls-1' })
    wrapper.unmount()
  })

  it('商品留言：进入视图拉列表；发表按契约体（anonymous:false）追加到尾部；本人留言可删（软删后就地移除）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' } }))
    trade.listListingComments.mockResolvedValue(page([
      { id: 'c-1', listingId: 'ls-1', author: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, body: '还能再便宜吗', anonymous: false, createdAt: '2026-10-07T08:00:00Z' },
      { id: 'c-2', listingId: 'ls-1', author: { authorId: 'other-1', handle: '同学', verification: 'VERIFIED' }, body: '同城可自提吗', anonymous: false, createdAt: '2026-10-07T09:00:00Z' },
    ]))
    trade.createListingComment.mockResolvedValue({ id: 'c-3', listingId: 'ls-1', author: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, body: '好的', anonymous: false, createdAt: '2026-10-08T00:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      comments: { id: string; author?: { authorId?: string }; body: string }[]
      commentDraft: string
      submitComment: () => Promise<void>
      isMyComment: (comment: { author?: { authorId?: string } }) => boolean
      removeComment: (comment: { id: string; author?: { authorId?: string } }) => Promise<void>
    }
    await flushPromises()
    expect(trade.listListingComments).toHaveBeenCalledWith('ls-1', expect.objectContaining({ limit: 20 }))
    expect(vm.comments).toHaveLength(2)
    expect(vm.isMyComment(vm.comments[0] ?? {})).toBe(true)
    expect(vm.isMyComment(vm.comments[1] ?? {})).toBe(false)

    vm.commentDraft = '  好的  '
    await vm.submitComment()
    await flushPromises()
    expect(trade.createListingComment).toHaveBeenCalledWith('ls-1', { body: '好的', anonymous: false }, expect.anything())
    expect(vm.comments).toHaveLength(3)
    expect(vm.comments[2]?.body).toBe('好的')
    expect(vm.commentDraft).toBe('')

    await vm.removeComment(vm.comments[0] ?? {})
    await flushPromises()
    expect(trade.deleteListingComment).toHaveBeenCalledWith('c-1', expect.anything())
    expect(vm.comments).toHaveLength(2)
    wrapper.unmount()
  })

  it('卖家概览（#4）与橱窗入口（#3）：概览文案带成交数与评分；卖家卡可进他人主页与编辑入口；匿名脱敏视图收敛入口', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getSellerSummary.mockResolvedValue({ sellerUserId: 's-1', soldCount: 16, ratingCount: 5, ratingAverage: 96 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      sellerSummaryTextOf: () => string
      openSellerProfile: () => void
      editListing: (listing: Record<string, unknown>) => void
    }
    await flushPromises()
    expect(trade.getSellerSummary).toHaveBeenCalledWith('s-1')
    expect(vm.sellerSummaryTextOf()).toContain('已售出 16 件')
    expect(vm.sellerSummaryTextOf()).toContain('评分 96')

    vm.openSellerProfile()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=s-1' })

    // 编辑入口（#2）：在售商品可进发布页编辑模式
    vm.editListing(vm.viewingListing ?? {})
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/listing-publish/index?listingId=ls-1' })
    wrapper.unmount()

    // 匿名商品：非本人查看 → 别名视图，不发起概览请求也不提供橱窗跳转
    trade.getListing.mockResolvedValue(listing({ anonymous: true }))
    vi.mocked(trade.getSellerSummary).mockClear()
    vi.mocked(taro.navigateTo).mockClear()
    const anon = await mountPage()
    await flushPromises()
    expect(trade.getSellerSummary).not.toHaveBeenCalled()
    ;(anon.vm as unknown as ShVm & { openSellerProfile: () => void }).openSellerProfile()
    expect(taro.navigateTo).not.toHaveBeenCalled()
    anon.unmount()
  })

  it('发现列表筛选（#5）：分类/成色 chips 与价格区间作为查询参数下发，min>max 客户端拦截', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      setCategoryFilter: (category: string) => void
      setConditionFilter: (condition: string) => void
      filterMinPrice: string
      filterMaxPrice: string
      applyPriceFilter: () => void
    }
    vi.mocked(trade.listListings).mockClear()
    vm.setCategoryFilter('教材教辅')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ category: '教材教辅' }))

    vm.setConditionFilter('LIKE_NEW')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ conditionLevel: 'LIKE_NEW', category: '教材教辅' }))

    vm.filterMinPrice = '10'
    vm.filterMaxPrice = '99.5'
    vm.applyPriceFilter()
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ minPriceMinor: 1000, maxPriceMinor: 9950 }))

    // min > max 客户端拦截，不发请求
    vi.mocked(trade.listListings).mockClear()
    vm.filterMinPrice = '100'
    vm.applyPriceFilter()
    await flushPromises()
    expect(trade.listListings).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 列表交互补面（清词/翻页/FAB/返回/轮播回调）', () => {
  it('快捷搜索与清空：quickSearch 填词即查；clearKeyword 清词后不带 keyword 重拉', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      keyword: string
      quickSearch: (word: string) => void
      clearKeyword: () => void
    }
    vi.mocked(trade.listListings).mockClear()
    vm.quickSearch('教材')
    await flushPromises()
    expect(vm.keyword).toBe('教材')
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '教材' }))

    vm.clearKeyword()
    await flushPromises()
    expect(vm.keyword).toBe('')
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.not.objectContaining({ keyword: expect.anything() }))
    wrapper.unmount()
  })

  it('游标翻页：发现列表 hasMore 时 loadMoreListings 追加第二页；订单同理', async () => {
    trade.listListings.mockResolvedValue(page([listing()], { nextCursor: 'cur-1', hasMore: true }))
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder()], { nextCursor: 'ocur-1', hasMore: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      loadMoreListings: () => Promise<void>
      loadMoreOrders: () => Promise<void>
      switchTab: (tab: string) => Promise<void>
    }
    await vm.loadMoreListings()
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cur-1' }))
    expect(vm.listings).toHaveLength(2)

    await vm.switchTab('BUYER')
    await flushPromises()
    await vm.loadMoreOrders()
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'ocur-1', role: 'BUYER' }))
    wrapper.unmount()
  })

  it('FAB 与返回：发布闲置 FAB 跳发布页；列表点入的商品视图可返回列表', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await wrapper.find('.v2-sh-order__fab').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/listing-publish/index' })

    await vm.openListing(listing())
    await flushPromises()
    const back = wrapper.findAll('.v2-sh-order__more').find((node) => node.text().includes('返回列表'))
    await back?.trigger('tap')
    expect(vm.view).toBe('tabs')
    wrapper.unmount()
  })

  it('轮播回调与留言翻页：onGalleryChange 同步角标；留言 hasMore 时 loadMoreComments 追加', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.listListingComments
      .mockResolvedValueOnce(page([
        { id: 'c-1', listingId: 'ls-1', author: { authorId: 'o-1', handle: '同学', verification: 'VERIFIED' }, body: '第一条', anonymous: false, createdAt: '2026-10-07T08:00:00Z' },
      ], { nextCursor: 'cc-1', hasMore: true }))
      .mockResolvedValueOnce(page([
        { id: 'c-2', listingId: 'ls-1', author: { authorId: 'o-2', handle: '同学乙', verification: 'VERIFIED' }, body: '第二条', anonymous: false, createdAt: '2026-10-07T09:00:00Z' },
      ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      viewingImageIndex: number
      onGalleryChange: (event?: { detail?: { current?: number } }) => void
      loadMoreComments: () => Promise<void>
      comments: { id: string }[]
    }
    await flushPromises()
    vm.onGalleryChange({ detail: { current: 2 } })
    expect(vm.viewingImageIndex).toBe(2)
    vm.onGalleryChange(undefined)
    expect(vm.viewingImageIndex).toBe(0)

    expect(vm.comments).toHaveLength(1)
    await vm.loadMoreComments()
    await flushPromises()
    expect(trade.listListingComments).toHaveBeenLastCalledWith('ls-1', expect.objectContaining({ cursor: 'cc-1' }))
    expect(vm.comments).toHaveLength(2)
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 订单卡与订单详情（对标闲鱼列表卡/详情）', () => {
  it('订单卡展示商品快照：封面取链、标题、价格可见；点商品行进订单详情；订单编号可复制', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-snap', state: 'SHIPPED', listingTitle: '九成新山地车', coverMediaId: 'm-cover', orderNo: 'SH20261008001' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      orderCoverUrlOf: (order: Record<string, unknown>) => string
      openOrderDetail: (order: Record<string, unknown>) => void
      copyOrderNo: (order: Record<string, unknown>) => void
      orderStateToneOf: (state: string) => string
    }
    await vm.switchTab('BUYER')
    await flushPromises()
    await flushPromises()
    // 封面走 mediaId 缓存取链；卡片可见标题快照与价格
    expect(content.getMediaDownloadUrl).toHaveBeenCalledWith('m-cover')
    expect(wrapper.text()).toContain('九成新山地车')
    expect(wrapper.text()).toContain('¥258')
    expect(vm.orderStateToneOf('AWAITING_PAYMENT')).toBe('warn')
    expect(vm.orderStateToneOf('COMPLETED')).toBe('success')

    const target = vm.visibleOrders.find((order) => order.id === 'so-snap') ?? {}
    vm.openOrderDetail(target)
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.id).toBe('so-snap')

    vm.copyOrderNo(target)
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'SH20261008001' })
    wrapper.unmount()
  })

  it('订单详情商品卡：点击拉商品进商品视图；已下架（404）如实 toast 不跳转', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-detail', state: 'COMPLETED', listingTitle: '旧台灯', listingId: 'ls-gone' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { openOrderListing: (order: Record<string, unknown>) => Promise<void> }
    await vm.switchTab('BUYER')
    await flushPromises()
    const target = vm.visibleOrders.find((order) => order.id === 'so-detail') ?? {}

    trade.getListing.mockResolvedValue(listing({ id: 'ls-gone', title: '旧台灯' }))
    await vm.openOrderListing(target)
    await flushPromises()
    expect(trade.getListing).toHaveBeenCalledWith('ls-gone')
    expect(vm.viewingListing?.title).toBe('旧台灯')

    trade.getListing.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    await vm.openOrderListing(target)
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '商品已下架或当前不可查看' }))
    wrapper.unmount()
  })

  it('状态筛选 Tab（对标闲鱼）：点选把契约 state 参数下发服务端，切 Tab 保留当前筛选', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      setOrderStateFilter: (value: string) => void
      orderStateFilter: string
    }
    await vm.switchTab('BUYER')
    await flushPromises()
    vi.mocked(trade.listSecondhandOrders).mockClear()

    vm.setOrderStateFilter('PAID')
    await flushPromises()
    expect(vm.orderStateFilter).toBe('PAID')
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      role: 'BUYER', state: 'PAID',
    }))

    // 切到卖家 Tab：筛选保留并随角色一起下发
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      role: 'SELLER', state: 'PAID',
    }))

    // 回到"全部"：不带 state 参数
    vm.setOrderStateFilter('')
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(
      expect.not.objectContaining({ state: expect.anything() }))
    wrapper.unmount()
  })

  it('再次购买（闲鱼式终态动作）：已完成买家单显示入口，点击拉原商品进下单视图', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-again', state: 'COMPLETED', listingTitle: '旧台灯', listingId: 'ls-again' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { openOrderListing: (order: Record<string, unknown>) => Promise<void> }
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(wrapper.text()).toContain('再次购买')

    trade.getListing.mockResolvedValue(listing({ id: 'ls-again', title: '旧台灯' }))
    const buyAgain = wrapper.findAll('.v2-sh-order__order-quick-buy')[0]!
    await buyAgain.trigger('tap')
    await flushPromises()
    expect(trade.getListing).toHaveBeenCalledWith('ls-again')
    expect(vm.viewingListing?.title).toBe('旧台灯')
    expect(vm.view).toBe('listing')
    wrapper.unmount()
  })

  it('?tab= 直达（profile「我的二手」入口）：首次加载落到指定 Tab；手动切换后返回不被拉回', async () => {    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'MINE' } } })
    trade.listMyListings.mockResolvedValue(page([listing({ id: 'ls-mine', state: 'ON_SALE' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await flushPromises()
    expect(vm.activeTab).toBe('MINE')
    expect(trade.listMyListings).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))
    expect(trade.listListings).not.toHaveBeenCalled()
    wrapper.unmount()

    // 第二次进入（新页面实例）：无 tab 参数回落 DISCOVER
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const second = await mountPage()
    expect((second.vm as unknown as ShVm).activeTab).toBe('DISCOVER')
    second.unmount()
  })
})

describe('v2 订单详情粘性动作栏（对标闲鱼详情底栏）', () => {
  it('买家待支付详情：栏内 去支付/取消订单/联系对方，卡内不再重复主按钮', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([]))
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    trade.listListings.mockResolvedValue(page([]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      openOrderDetail: (order: Record<string, unknown>) => void
      orderStateTextOf: (order: { state?: unknown; refundAmountMinor?: unknown; deliveryMode?: unknown }) => string
    }
    await flushPromises()
    vm.openOrderDetail(shOrder({ id: 'so-bar', state: 'AWAITING_PAYMENT', orderNo: 'SH-1', listingTitle: '山地车', seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' } }))
    await flushPromises()
    await flushPromises()
    const bar = wrapper.find('.v2-sh-order__detail-bar')
    expect(bar.exists()).toBe(true)
    expect(bar.text()).toContain('去支付')
    expect(bar.text()).toContain('取消订单')
    expect(bar.text()).toContain('联系对方')
    // 主按钮只存在于粘性栏，卡内不再重复
    expect(wrapper.findAll('button').filter((button) => button.text() === '去支付').length).toBe(1)
    // 口语化状态行映射：退款事实/交付方式参与文案
    expect(vm.orderStateTextOf(shOrder({ state: 'CLOSED', refundAmountMinor: 1 }))).toBe('交易关闭，有退款')
    expect(vm.orderStateTextOf(shOrder({ state: 'CLOSED' }))).toBe('交易关闭')
    expect(vm.orderStateTextOf(shOrder({ state: 'COMPLETED' }))).toBe('交易成功')
    expect(vm.orderStateTextOf(shOrder({ state: 'SHIPPED', deliveryMode: 'IN_PERSON' }))).toBe('等待见面交易')
    wrapper.unmount()
  })

  it('完成放款只归卖家本人：CONFIRMED 单卖家视角栏内出现，买家视角不出现', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([]))
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    trade.listListings.mockResolvedValue(page([]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      openOrderDetail: (order: Record<string, unknown>) => void
      isMyOrderSeller: (order: Record<string, unknown>) => boolean
    }
    await flushPromises()

    vm.openOrderDetail(shOrder({ id: 'so-mine', state: 'CONFIRMED', seller: { authorId: 'me-1', handle: '我' } }))
    await flushPromises()
    await flushPromises()
    expect(vm.isMyOrderSeller(vm.activeOrder ?? {})).toBe(true)
    expect(wrapper.find('.v2-sh-order__detail-bar').text()).toContain('完成放款')

    vm.openOrderDetail(shOrder({ id: 'so-theirs', state: 'CONFIRMED', seller: { authorId: 's-1', handle: '卖家' } }))
    await flushPromises()
    await flushPromises()
    expect(vm.isMyOrderSeller(vm.activeOrder ?? {})).toBe(false)
    expect(wrapper.find('.v2-sh-order__detail-bar').text()).not.toContain('完成放款')
    wrapper.unmount()
  })

  it('从聊天等页面返回（useDidShow → load）：详情视图原位刷新订单，不再被踢回 Tab 列表', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-keep', state: 'PAID', listingTitle: '山地车', listingId: 'ls-keep' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      openOrderDetail: (order: Record<string, unknown>) => void
      load: () => Promise<void>
    }
    await vm.switchTab('BUYER')
    await flushPromises()
    vm.openOrderDetail(vm.visibleOrders.find((order) => order.id === 'so-keep') ?? {})
    await flushPromises()
    expect(vm.view).toBe('listing')

    // 模拟返回页面触发的 load()：详情应保留，且订单按服务端最新事实刷新
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-keep', state: 'SHIPPED', listingTitle: '山地车' }))
    await vm.load()
    await flushPromises()
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.state).toBe('SHIPPED')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 仲裁举证（P2-3 前端接入）', () => {
  it('举证入口只在「已立案（OPEN）且带着案号」时出现：未立案/已结案/缺案号都不给', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
      shOrder({ id: 'so-none', state: 'REFUND_REQUESTED', arbitrationState: 'NONE' }),
      shOrder({ id: 'so-done', state: 'REFUND_REQUESTED', arbitrationState: 'RESOLVED', arbitrationCaseId: 'case-2' }),
      shOrder({ id: 'so-orphan', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(vm.canSubmitEvidence(vm.visibleOrders[0] ?? {})).toBe(true)
    expect(vm.canSubmitEvidence(vm.visibleOrders[1] ?? {}), '未立案没有可举证的案子').toBe(false)
    expect(vm.canSubmitEvidence(vm.visibleOrders[2] ?? {}), '已结案不在举证窗口内').toBe(false)
    expect(vm.canSubmitEvidence(vm.visibleOrders[3] ?? {}), 'OPEN 但缺案号 = 无案子凭据，不给入口').toBe(false)
    wrapper.unmount()
  })

  it('未上传图片就提交：拦在本地，不发请求', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    await vm.submitEvidence(vm.visibleOrders[0] ?? {})
    expect(trade.submitSecondhandArbitrationEvidence).not.toHaveBeenCalled()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('请先选择并上传证据图片')
    wrapper.unmount()
  })

  it('上传图片 → 提交：fileReference 取媒体 ID、说明随行；成功后表单清空', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
    ]))
    media.uploadMediaFile.mockResolvedValue({ id: 'media-9', mimeType: 'image/png' })
    trade.submitSecondhandArbitrationEvidence.mockResolvedValue(
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    await vm.uploadEvidence(vm.visibleOrders[0] ?? {}, '/tmp/evidence.png')
    expect(media.uploadMediaFile).toHaveBeenCalledWith({ filePath: '/tmp/evidence.png', purpose: 'CONTENT_IMAGE' })
    expect(vm.evidenceFormOf('so-open').fileReference).toBe('media-9')

    vm.evidenceFormOf('so-open').description = '包装破损照片'
    await vm.submitEvidence(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.submitSecondhandArbitrationEvidence).toHaveBeenCalledWith('so-open', 'case-1', {
      fileReference: 'media-9',
      description: '包装破损照片',
    }, expect.anything())
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('证据已提交')
    expect(vm.evidenceFormOf('so-open').fileReference, '提交成功后表单清空').toBe('')
    wrapper.unmount()
  })

  it('说明是可选分量：留空时不带空串；窗口关闭 409 如实播报', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
    ]))
    media.uploadMediaFile.mockResolvedValue({ id: 'media-9', mimeType: 'image/png' })
    trade.submitSecondhandArbitrationEvidence.mockRejectedValueOnce(apiError('EVIDENCE_WINDOW_CLOSED', '举证窗口已关闭'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    await vm.uploadEvidence(vm.visibleOrders[0] ?? {}, '/tmp/e.png')
    await vm.submitEvidence(vm.visibleOrders[0] ?? {})
    await flushPromises()
    const body = trade.submitSecondhandArbitrationEvidence.mock.calls[0]?.[2] as Record<string, unknown>
    expect('description' in body, '空说明不得下发空串').toBe(false)
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('举证窗口已关闭')
    wrapper.unmount()
  })

  it('上传失败：不留半个 fileReference，给出可读失败文案', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
    ]))
    media.uploadMediaFile.mockRejectedValueOnce(apiError('OBJECT_STORAGE_UNAVAILABLE', '对象存储未装配', 503))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    await vm.uploadEvidence(vm.visibleOrders[0] ?? {}, '/tmp/e.png')
    expect(vm.evidenceFormOf('so-open').fileReference).toBe('')
    expect(vm.evidenceFormOf('so-open').error).toContain('对象存储未装配')
    wrapper.unmount()
  })
})
