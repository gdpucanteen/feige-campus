/**
 * V2 二手交易页用例：三 tab（发现/我买的/我卖的）、下单视图金额取商品价、
 * 买家/卖家动作状态机（发货运单号校验、放款/退款/仲裁二次确认）、
 * 待支付订单"去支付"（支付意图如实展示 + 503 渠道未装配诚实文案）与诚实错误文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { DOMWrapper, VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { resetPaymentFlowCache } from '../../payments/payment-flow'
import { resetToastDedupeForTest } from '../../shared/toast'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'

const { taro, trade, content, identity, media, money } = vi.hoisted(() => ({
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
    TRADE_PATHS: {
      listings: '/api/v2/secondhand/listings',
      secondhandOrders: '/api/v2/secondhand/orders',
    },
    listListings: vi.fn(),
    listSecondhandCampuses: vi.fn().mockResolvedValue({ version: 0, campuses: [] }),
    listMyListings: vi.fn(),
    confirmSecondhandListingOnSale: vi.fn(),
    markSecondhandListingSoldOffline: vi.fn(),
    relistSecondhandListing: vi.fn(),
    removeSecondhandListing: vi.fn(),
    listSecondhandOrders: vi.fn(),
    confirmSecondhandOrder: vi.fn(),
    approveSecondhandRefund: vi.fn(),
    rejectSecondhandRefund: vi.fn(),
    withdrawSecondhandRefund: vi.fn(),
    cancelSecondhandOrder: vi.fn(),
    createSecondhandOrder: vi.fn(),
    getSecondhandCheckoutQuote: vi.fn(),
    getSecondhandRestockSubscription: vi.fn().mockResolvedValue({ subscribed: false, canSubscribe: false }),
    setSecondhandRestockSubscription: vi.fn(),
    getSecondhandPriceDropSubscription: vi.fn().mockResolvedValue({ subscribed: false, canSubscribe: false, currentPriceMinor: 1000 }),
    setSecondhandPriceDropSubscription: vi.fn(),
    getListing: vi.fn(),
    getMySecondhandListingAppeal: vi.fn(),
    submitSecondhandListingAppeal: vi.fn(),
    getSecondhandCategoryDisclosureTemplates: vi.fn(),
    getPublishPolicy: vi.fn(),
    getSecondhandOrder: vi.fn(),
    getSecondhandOrderTimeline: vi.fn(),
    getCurrentSecondhandOrderTerms: vi.fn(),
    getSecondhandOrderTerms: vi.fn(),
    createSecondhandOffer: vi.fn(),
    listMySecondhandOffers: vi.fn(),
    listReceivedSecondhandOffers: vi.fn(),
    acceptSecondhandOffer: vi.fn(),
    rejectSecondhandOffer: vi.fn(),
    cancelSecondhandOffer: vi.fn(),
    requestSecondhandRefund: vi.fn(),
    shipSecondhandOrder: vi.fn(),
    completeSecondhandOrder: vi.fn(),
    // 卖家登记退货（P1 修复）：裁决全额退款前货必须先回到卖家手里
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
    getUserRating: vi.fn(),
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
    fetchCurrentUser: vi.fn(),
  },
  media: {
    // 举证卡片：先上传成媒体再拿 mediaId 当 fileReference
    uploadMediaFile: vi.fn(),
  },
  money: {
    getPayment: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useShareAppMessage: taro.useShareAppMessage }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/content', () => content)
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/media', () => media)
vi.mock('../../services/api/money', () => money)
vi.mock('../secondhand-campaign/MarketCampaignBanner.vue', () => ({ default: { template: '<view />' } }))
beforeEach(() => {
  resetPaymentFlowCache()
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  trade.getSecondhandOrderTimeline.mockResolvedValue({ items: [] })
  trade.listMySecondhandOffers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  trade.listReceivedSecondhandOffers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
})

function apiError(code: string, message: string, httpStatus = 409, retryable = false): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-sh-1',
    retryable,
    details: {},
    envelope: true,
  })
}

function checkoutQuote(itemAmountMinor: number, listingVersion = 1, buyerServiceFeeMinor = 0, errandFeeMinor = 0) {
  return {
    listingVersion, itemAmountMinor, buyerServiceFeeMinor, errandFeeMinor,
    buyerTotalMinor: itemAmountMinor + buyerServiceFeeMinor + errandFeeMinor,
    currency: 'CNY', quoteFingerprint: 'a'.repeat(64),
    expiresAt: new Date(Date.now() + 600_000).toISOString(),
  }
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

/** 按可见文本在 vue-test-utils 节点列表里挑第一个（卡片/芯片按文案寻址，不靠索引猜）。 */
function byText<T extends { text: () => string }>(nodes: T[], text: string): T | undefined {
  return nodes.find((node) => node.text() === text)
}

/** 原生 input/textarea 的 v-model 驱动：写 value 再派发 input（jsdom 不会自己同步）。 */
async function fill(node: DOMWrapper<Element> | undefined, value: string): Promise<void> {
  if (!node) throw new Error('fill: 输入框不存在')
  const el = node.element as HTMLInputElement
  el.value = value
  await node.trigger('input')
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
  payoutHoldText: string
  visibleOrders: Record<string, unknown>[]
  mineListings: Record<string, unknown>[]
  mineMore: boolean
  mineError: string
  listingsError: string
  pendingListingId: string
  listingFeedback: string
  listingFeedbackId: string
  loadMine: (cursor?: string) => Promise<void>
  loadMoreMine: () => Promise<void>
  handleDelist: (listing: Record<string, unknown>) => Promise<void>
  viewingListing: Record<string, unknown> | null
  activeOrder: Record<string, unknown> | null
  paymentOrder: Record<string, unknown> | null
  openOrderDetail: (order: Record<string, unknown>) => void
  listingParam: string
  myUserId: string
  pendingOrderId: string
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
  canReturnGoods: (order: Record<string, unknown>) => boolean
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
  handleHandoffRejection: (order: Record<string, unknown>) => Promise<void>
  handleApproveRefund: (order: Record<string, unknown>) => Promise<void>
  handleRejectRefund: (order: Record<string, unknown>) => Promise<void>
  handleWithdrawRefund: (order: Record<string, unknown>) => Promise<void>
  rejectFormOf: (orderId: string) => { reason: string }
  refundDeadlineHintOf: (order: Record<string, unknown>) => string
  sellerRefundDeadlineHintOf: (order: Record<string, unknown>) => string
  refundRejectHintOf: (order: Record<string, unknown>) => string
  evidenceFormOf: (orderId: string) => { fileReference: string; fileName: string; description: string; uploading: boolean; error: string }
  canSubmitEvidence: (order: Record<string, unknown>) => boolean
  chooseEvidence: (order: Record<string, unknown>) => void
  uploadEvidence: (order: Record<string, unknown>, filePath: string) => Promise<void>
  submitEvidence: (order: Record<string, unknown>) => Promise<void>
  ratingFormOf: (orderId: string) => { score: number; communication: number; itemAccuracy: number; handoff: number; comment: string }
  ratingStateOf: (orderId: string) => string
  ratingErrorOf: (orderId: string) => string
  handleRate: (order: Record<string, unknown>) => Promise<void>
  // 商品留言区（页面真实成员：列表、草稿、错误态、发表/删除处理器）
  comments: Record<string, unknown>[]
  commentsError: string
  commentDraft: string
  submitComment: () => Promise<void>
  removeComment: (comment: Record<string, unknown>) => Promise<void>
  backToTabs: () => void
}

beforeEach(() => {
  // reset 而非 clear：mockResolvedValueOnce/Once 队列不跨用例泄漏，
  // 否则上一个用例排队的"一次性返回值"会被下一个用例的计划外消费掉。
  vi.resetAllMocks()
  trade.getSecondhandRestockSubscription.mockResolvedValue({ subscribed: false, canSubscribe: false })
  trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValue({ categories: [] })
  trade.getPublishPolicy.mockResolvedValue({} as Awaited<ReturnType<typeof trade.getPublishPolicy>>)
  trade.getCurrentSecondhandOrderTerms.mockResolvedValue({ terms: [] })
  trade.getSecondhandOrderTerms.mockResolvedValue({ terms: [] })
  trade.getSecondhandCheckoutQuote.mockImplementation(async () => {
    const fresh = await trade.getListing.mock.results.at(-1)?.value as { priceAmountMinor: number; version?: number }
    return checkoutQuote(fresh.priceAmountMinor, fresh.version)
  })
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  // goBack 走 navigateBack().catch(...)：默认必须 resolve，否则链式调用直接 TypeError
  taro.navigateBack.mockResolvedValue({})
  taro.showModal.mockResolvedValue({ confirm: true })
  trade.listListings.mockResolvedValue(page([listing()]))
  trade.listSecondhandOrders.mockResolvedValue(page([]))
  // 默认订单兜底也 404：只有显式覆盖时 ?id= 的订单回退才命中
  trade.getSecondhandOrder.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '订单不存在', 404))
  // 商品图默认无图（listing() 夹具不带 mediaIds），带图用例显式给直链
  content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/media-1.jpg' })
  // 互动层默认事实：未想要 0 计数、无留言、卖家概览无评分（诚实缺席）
  trade.getWantState.mockResolvedValue({ listingId: 'ls-1', wanted: false, wantCount: 0 })
  // 退货登记的默认落点：领域把物流态推到 RETURNED（契约字段，服务端裁决）
  trade.returnSecondhandGoods.mockResolvedValue(shOrder({ state: 'RETURNED' }))
  trade.listListingComments.mockResolvedValue(page([]))
  trade.getSellerSummary.mockResolvedValue({ sellerUserId: 's-1', soldCount: 3, ratingCount: 0 })
  identity.me.mockResolvedValue({ userId: 'me-1', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: '1' })
  // 默认身份接口成功；loadMyUserId 的 catch 落点在特定用例里改成 reject
  identity.fetchCurrentUser.mockResolvedValue({ userId: 'me-1', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: '1' })
})

describe('v2 订单评价入口', () => {
  it('评价默认 5 星；点星一键同步四维，快捷标签只追加不覆盖', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-star', state: 'COMPLETED' })]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      setOverallRating: (id: string, stars: number) => void
      appendRatingTag: (id: string, tag: string) => void
    }
    await vm.switchTab('BUYER')
    await flushPromises()
    const form = vm.ratingFormOf('so-star')
    // P1 修复（2026-11-06）：四维不再默认满分，默认空值必填校验
    expect([form.score, form.communication, form.itemAccuracy, form.handoff]).toEqual([null, null, null, null])

    vm.setOverallRating('so-star', 4)
    expect([form.score, form.communication, form.itemAccuracy, form.handoff]).toEqual([80, 80, 80, 80])
    form.comment = '已有内容'
    vm.appendRatingTag('so-star', '描述一致')
    expect(form.comment).toBe('已有内容 描述一致')
    wrapper.unmount()
  })

  it('卖家收到退款申请：同意前二次确认，取消不发请求', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-refund' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    const pendingRefund = shOrder({ id: 'so-refund', state: 'REFUND_REQUESTED', seller: { authorId: 'me-1' } })
    trade.getSecondhandOrder.mockResolvedValueOnce(pendingRefund)
    trade.approveSecondhandRefund.mockResolvedValue(pendingRefund)
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as ShVm & { handleApproveRefund: (order: Record<string, unknown>) => Promise<void> }

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleApproveRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.approveSecondhandRefund).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleApproveRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.approveSecondhandRefund).toHaveBeenCalledWith('so-refund')
    wrapper.unmount()
  })

  it('卖家拒绝退款：理由必填，确认后带理由请求，订单回到待发货', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-reject' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    const pendingRefund = shOrder({ id: 'so-reject', state: 'REFUND_REQUESTED', seller: { authorId: 'me-1' } })
    trade.getSecondhandOrder.mockResolvedValueOnce(pendingRefund)
    trade.rejectSecondhandRefund.mockResolvedValue(shOrder({
      id: 'so-reject', state: 'PAID', seller: { authorId: 'me-1' }, refundRejectReason: '已按描述发出，不退',
    }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as ShVm

    await vm.handleRejectRefund(vm.activeOrder ?? {})
    expect(trade.rejectSecondhandRefund).not.toHaveBeenCalled()

    vm.rejectFormOf('so-reject').reason = '已按描述发出，不退'
    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleRejectRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.rejectSecondhandRefund).toHaveBeenCalledWith('so-reject', { reason: '已按描述发出，不退' })
    expect((vm.activeOrder as Record<string, unknown> | null)?.state).toBe('PAID')
    wrapper.unmount()
  })

  it('买家撤销退款申请：取消不发请求，确认后调用撤销接口', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-withdraw' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    const pendingRefund = shOrder({ id: 'so-withdraw', state: 'REFUND_REQUESTED', buyer: { authorId: 'me-1' } })
    trade.getSecondhandOrder.mockResolvedValueOnce(pendingRefund)
    trade.withdrawSecondhandRefund.mockResolvedValue(shOrder({
      id: 'so-withdraw', state: 'PAID', buyer: { authorId: 'me-1' },
    }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as ShVm

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleWithdrawRefund(vm.activeOrder ?? {})
    expect(trade.withdrawSecondhandRefund).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleWithdrawRefund(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.withdrawSecondhandRefund).toHaveBeenCalledWith('so-withdraw')
    expect((vm.activeOrder as Record<string, unknown> | null)?.state).toBe('PAID')
    wrapper.unmount()
  })

  it('退款倒计时与卖家拒绝理由只按服务端事实渲染', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    const deadline = new Date(Date.now() + 5 * 60_000).toISOString()

    expect(vm.refundDeadlineHintOf({ state: 'REFUND_REQUESTED', refundDecisionDeadlineAt: deadline }))
      .toContain('5')
    expect(vm.refundDeadlineHintOf({ state: 'PAID', refundDecisionDeadlineAt: deadline })).toBe('')
    expect(vm.refundRejectHintOf({ refundRejectedAt: '2026-10-31T10:00:00Z', refundRejectReason: '已按描述发出' }))
      .toContain('已按描述发出')
    expect(vm.refundRejectHintOf({ refundRejectedAt: null, refundRejectReason: null })).toBe('')
    // 同一枚截止时刻，卖家操作区改人称：这个窗口约束的是卖家，得说"请你处理"而不是第三人称播报
    expect(vm.sellerRefundDeadlineHintOf({ state: 'REFUND_REQUESTED', refundDecisionDeadlineAt: deadline }))
      .toContain('请在')
    expect(vm.sellerRefundDeadlineHintOf({ state: 'REFUND_REQUESTED', refundDecisionDeadlineAt: deadline }))
      .toContain('5')
    expect(vm.sellerRefundDeadlineHintOf({ state: 'REFUND_REQUESTED', refundDecisionDeadlineAt: null })).toBe('')
    expect(vm.sellerRefundDeadlineHintOf({ state: 'PAID', refundDecisionDeadlineAt: deadline })).toBe('')
    wrapper.unmount()
  })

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
  it('全额专题补贴导致实付为零时仍须确认报价', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 1, priceAmountMinor: 25800 }))
    trade.getSecondhandCheckoutQuote.mockResolvedValue({
      ...checkoutQuote(25800),
      buyerTotalMinor: 0,
      subsidyDiscountMinor: 25800,
    })
    taro.showModal.mockResolvedValueOnce({ confirm: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    await vm.handleCreateOrder()

    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      content: expect.stringContaining('¥258'),
    }))
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      content: expect.stringContaining('-¥258'),
    }))
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('明确同意买家应付及费用明细后才建单，取消确认不占库存', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 1 }))
    trade.getSecondhandCheckoutQuote.mockResolvedValue({
      ...checkoutQuote(25800, 1, 500, 300), paymentChannel: 'WECHAT',
    })
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ amountMinor: 26600 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    taro.showModal.mockResolvedValueOnce({ confirm: false })

    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      content: expect.stringContaining('应付金额 ¥266\n渠道 微信支付\n报价有效至'),
    }))
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      amountMinor: 25800, listingVersion: 1, quoteFingerprint: 'a'.repeat(64),
    }), expect.anything())
    wrapper.unmount()
  })

  it('确认期间报价到期时不建单，再次操作重新报价和确认', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 1 }))
    const now = vi.spyOn(Date, 'now')
    try {
      const start = Date.parse('2026-12-06T09:00:00Z')
      now.mockReturnValue(start)
      trade.getSecondhandCheckoutQuote
        .mockResolvedValueOnce({ ...checkoutQuote(25800, 1), expiresAt: new Date(start + 60_000).toISOString() })
        .mockResolvedValueOnce({ ...checkoutQuote(25800, 1), quoteFingerprint: 'b'.repeat(64),
          expiresAt: new Date(start + 120_000).toISOString() })
      taro.showModal.mockImplementationOnce(async () => {
        now.mockReturnValue(start + 60_000)
        return { confirm: true }
      })
      trade.createSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-new-quote' }))
      const wrapper = await mountPage()
      try {
        const vm = wrapper.vm as unknown as ShVm
        await vm.handleCreateOrder()
        expect(vm.feedback).toBe('报价已过期，请重新获取并确认。')
        expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
        await vm.handleCreateOrder()
        expect(taro.showModal).toHaveBeenCalledTimes(2)
        expect(trade.createSecondhandOrder).toHaveBeenCalledExactlyOnceWith(
          expect.objectContaining({ quoteFingerprint: 'b'.repeat(64) }), expect.anything())
      } finally {
        wrapper.unmount()
      }
    } finally {
      now.mockRestore()
    }
  })

  it('报价失败显示原因，未得到应付金额时不提交订单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getSecondhandCheckoutQuote.mockRejectedValue(apiError('CONFLICT', '还价当前不可用于下单，请刷新'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    expect(vm.feedback).toBe('还价当前不可用于下单，请刷新')
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('商品改价后先更新展示，买家重新确认才提交订单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 1 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    trade.getListing.mockResolvedValue(listing({ priceAmountMinor: 26000, version: 2 }))
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ amountMinor: 26000 }))

    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    expect(trade.getListing).toHaveBeenLastCalledWith('ls-1', { skipCache: true })
    expect(vm.feedback).toBe('商品信息、费用或交付条件已更新，请核对后重新确认')
    expect(wrapper.get('.v2-sh-order__checkout-bar-label').text()).toBe('商品金额')
    expect(wrapper.get('.v2-sh-order__checkout-bar-price').text()).toBe('¥260')
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      listingId: 'ls-1', amountMinor: 26000, currency: 'CNY', listingVersion: 2,
    }), expect.anything())
    wrapper.unmount()
  })

  it('服务端发现提交期间的商品变更，刷新详情并等待再次确认', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    trade.getListing.mockResolvedValueOnce(listing()).mockResolvedValue(listing({ priceAmountMinor: 26000 }))
    trade.createSecondhandOrder
      .mockRejectedValueOnce(apiError('OPTIMISTIC_LOCK_CONFLICT', '商品版本已变化', 409, true))
      .mockResolvedValueOnce(shOrder({ amountMinor: 26000 }))

    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('¥260')
    expect(vm.feedback).toBe('报价已过期或交易条件已更新，请核对新报价后重新确认。')
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenLastCalledWith(expect.objectContaining({
      listingId: 'ls-1', amountMinor: 26000, currency: 'CNY',
    }), expect.anything())
    wrapper.unmount()
  })

  it('免费赠送商品显示领取入口，零元下单不进入议价流程', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-gift' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-gift', title: '赠送教材', priceAmountMinor: 0, tradeMode: 'F2F',
    }))
    trade.createSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-gift', listingId: 'ls-gift', listingTitle: '赠送教材', amountMinor: 0,
      freeGift: true, state: 'CREATED', giftClaimDeadlineAt: '2026-12-03T10:00:00Z',
    }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('免费赠送')
    expect(wrapper.text()).toContain('立即领取')
    expect(wrapper.find('.v2-sh-order__action-offer').exists()).toBe(false)

    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      listingId: 'ls-gift', amountMinor: 0, currency: 'CNY',
    }), expect.anything())
    expect(wrapper.text()).toContain('请在 2026-12-03 10:00 前完成领取')
    expect(wrapper.text()).not.toContain('去支付')
    await vm.handlePay(vm.activeOrder as Record<string, unknown>)
    expect(trade.paySecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('卖家可履行免费赠送面交单，买家可取消未交付领取，不显示跑腿配送入口', async () => {
    const giftOrder = shOrder({
      id: 'so-gift', listingId: 'ls-gift', freeGift: true, amountMinor: 0,
      state: 'AWAITING_PAYMENT', giftClaimDeadlineAt: '2026-12-03T10:00:00Z',
    })
    trade.listSecondhandOrders.mockResolvedValue(page([giftOrder]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    await vm.switchTab('SELLER')
    await flushPromises()
    expect(wrapper.text()).toContain('等待卖家与买家完成校内交接')
    expect(wrapper.text()).toContain('确认发货')
    expect(wrapper.text()).not.toContain('叫跑腿送货')
    expect(wrapper.findAll('.v2-sh-order__option').map(option => option.text())).toEqual([
      '校内自取', '当面交付',
    ])

    await vm.switchTab('BUYER')
    await flushPromises()
    expect(wrapper.text()).toContain('取消领取')
    expect(wrapper.text()).not.toContain('去支付')
    wrapper.unmount()
  })

  it('全额专题补贴的零实付订单可正常发货，买家查看费用且无需去支付', async () => {
    const subsidizedOrder = shOrder({
      id: 'so-subsidized-zero',
      amountMinor: 0,
      state: 'AWAITING_PAYMENT',
      freeGift: false,
      seller: { authorId: 'seller-1', handle: '卖家' },
      buyer: { authorId: 'buyer-1', handle: '买家' },
      feeBreakdown: {
        itemAmountMinor: 25800,
        buyerServiceFeeMinor: 0,
        sellerCommissionMinor: 0,
        buyerTotalMinor: 0,
        sellerNetMinor: 25800,
        platformRevenueMinor: 0,
        currency: 'CNY',
      },
    })
    trade.listSecondhandOrders.mockResolvedValue(page([subsidizedOrder]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    await vm.switchTab('SELLER')
    await flushPromises()
    expect(wrapper.text()).toContain('确认发货')
    expect(wrapper.text()).not.toContain('免费领取已锁定库存')
    vm.myUserId = 'seller-1'
    vm.openOrderDetail(subsidizedOrder)
    await flushPromises()
    expect(wrapper.text()).toContain('确认发货')
    vm.backToTabs()
    await flushPromises()

    await vm.switchTab('BUYER')
    await flushPromises()
    expect(wrapper.text()).toContain('待发货')
    expect(wrapper.text()).toContain('取消订单')
    expect(wrapper.text()).not.toContain('去支付')

    vm.myUserId = 'buyer-1'
    vm.openOrderDetail(subsidizedOrder)
    await flushPromises()
    expect(wrapper.text()).toContain('¥258')
    expect(wrapper.text()).toContain('¥0')
    expect(wrapper.text()).not.toContain('去支付')
    wrapper.unmount()
  })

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

  it('微信转发卡片：商品详情带标题与 listingId 路径；列表视图回落闲置市场页根', async () => {
    // 列表视图（无 listingId 参数）：viewingListing 未加载，回落闲置市场页
    const list = await mountPage()
    const buildList = taro.useShareAppMessage.mock.calls.at(-1)![0] as () => { title: string; path: string }
    expect(buildList()).toEqual({ title: '闲置市场', path: '/v2/pages-trade/secondhand-order/index' })
    list.unmount()

    // 商品详情视图（?listingId=ls-1）：标题=商品标题，路径带 listingId
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', title: '二手自行车' }))
    const detail = await mountPage()
    const buildDetail = taro.useShareAppMessage.mock.calls.at(-1)![0] as () => { title: string; path: string }
    expect(buildDetail()).toEqual({ title: '二手自行车', path: '/v2/pages-trade/secondhand-order/index?listingId=ls-1' })
    detail.unmount()
  })

  it('到期通知直达商品详情，卖家可重新上架并看到待审核结果', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-expired' } } })
    const seller = { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-expired', seller, state: 'REMOVED', saleExpiredAt: '2026-12-04T08:00:00Z', stockRemaining: 0,
    }))
    trade.relistSecondhandListing.mockResolvedValue(listing({ id: 'ls-expired', seller, state: 'REVIEWING' }))
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('已到期隐藏')
    expect(wrapper.get('.v2-sh-order__checkout-submit').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="detail-expiry-relist"]').trigger('tap')
    await flushPromises()

    expect(trade.relistSecondhandListing).toHaveBeenCalledExactlyOnceWith('ls-expired', false)
    expect((wrapper.vm as unknown as ShVm).viewingListing?.state).toBe('REVIEWING')
    expect(wrapper.find('[data-test="detail-expiry-relist"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('已提交审核，通过后重新上架')
    expect(wrapper.text()).not.toContain('已到期隐藏')
    wrapper.unmount()
  })

  it('到期商品被违规下架后，卖家详情显示处置状态并关闭重新上架', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-takedown' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-takedown',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      state: 'REMOVED',
      saleExpiredAt: '2026-12-04T08:00:00Z',
      takedownAt: '2026-12-04T09:00:00Z',
      moderationReason: '商品图片与描述不一致，请补充实拍',
      stockRemaining: 0,
    }))
    const wrapper = await mountPage()

    expect(trade.getListing).toHaveBeenCalledWith('ls-takedown', { skipCache: true })
    expect(wrapper.text()).toContain('已违规下架')
    expect(wrapper.get('[data-test="listing-moderation-reason"]').text())
      .toContain('商品图片与描述不一致，请补充实拍')
    expect(wrapper.find('[data-test="detail-expiry-relist"]').exists()).toBe(false)
    expect(wrapper.get('.v2-sh-order__checkout-submit').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('卖家可从本人驳回商品详情提交申诉，受理后显示 OPEN', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-appeal' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-appeal', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      state: 'REJECTED', moderationReason: '请补充清晰实拍图片',
    }))
    trade.getMySecondhandListingAppeal.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', '尚未申诉', 404))
    trade.submitSecondhandListingAppeal.mockResolvedValueOnce({
      id: 'appeal-1', listingId: 'ls-appeal', sourceReviewId: 'review-1',
      submissionText: '商品图片清晰，请重新核查审核依据。', submittedAt: '2026-12-07T00:00:00Z', mediaIds: [],
    })
    const wrapper = await mountPage()
    expect(wrapper.get('[data-test="listing-moderation-reason"]').text()).toContain('请补充清晰实拍图片')
    await wrapper.get('[data-test="listing-appeal-open"]').trigger('tap')
    await flushPromises()
    await wrapper.get('[data-test="listing-appeal"] textarea').setValue('商品图片清晰，请重新核查审核依据。')
    await wrapper.get('[data-test="listing-appeal-submit"]').trigger('tap')
    await flushPromises()

    expect(trade.submitSecondhandListingAppeal).toHaveBeenCalledWith('ls-appeal', {
      submissionText: '商品图片清晰，请重新核查审核依据。',
    }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(wrapper.get('[data-test="listing-appeal-status"]').text()).toContain('处理中')
    wrapper.unmount()
  })

  it('切换商品后忽略上一件商品迟到的申诉回执', async () => {
    const seller = { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }
    const first = listing({ id: 'ls-appeal-a', seller, state: 'REJECTED' })
    const second = listing({ id: 'ls-appeal-b', seller, state: 'REJECTED' })
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: first.id } } })
    trade.getListing.mockResolvedValue(first)
    let resolveAppeal: ((appeal: unknown) => void) | undefined
    trade.getMySecondhandListingAppeal.mockImplementationOnce(() => new Promise(resolve => { resolveAppeal = resolve }))
    const wrapper = await mountPage()
    await wrapper.get('[data-test="listing-appeal-open"]').trigger('tap')
    await flushPromises()
    const vm = wrapper.vm as unknown as ShVm & { listingAppeal: unknown }
    await vm.openListing(second)
    expect(resolveAppeal).toBeDefined()
    resolveAppeal?.({ listingId: first.id, submissionText: '仅第一件商品的申诉详情' })
    await flushPromises()

    expect(vm.listingAppeal).toBeNull()
    wrapper.unmount()
  })

  it('账号切换后忽略迟到的申诉详情，且不保留旧账号的申诉草稿', async () => {
    const subject = listing({
      id: 'ls-appeal-session', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      state: 'REJECTED',
    })
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: subject.id } } })
    trade.getListing.mockResolvedValue(subject)
    let resolveAppeal: ((appeal: unknown) => void) | undefined
    trade.getMySecondhandListingAppeal.mockImplementationOnce(() => new Promise(resolve => { resolveAppeal = resolve }))
    const wrapper = await mountPage()
    await wrapper.get('[data-test="listing-appeal-open"]').trigger('tap')
    await flushPromises()
    const vm = wrapper.vm as unknown as ShVm & { listingAppeal: unknown; appealText: string }
    vm.appealText = '账号A的申诉说明草稿'
    const { createTaroTokenStore } = await import('../../services/api/client')
    createTaroTokenStore().clear()
    resolveAppeal?.({ listingId: subject.id, submissionText: '账号A的历史申诉' })
    await flushPromises()

    expect(vm.listingAppeal).toBeNull()
    expect(vm.appealText).toBe('')
    wrapper.unmount()
  })

  it('本人申诉读取失败显示重试态；他人商品没有申诉入口', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-appeal-read' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-appeal-read', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, state: 'REJECTED',
    }))
    trade.getMySecondhandListingAppeal.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '申诉读取暂不可用', 500))
    const wrapper = await mountPage()
    await wrapper.get('[data-test="listing-appeal-open"]').trigger('tap')
    await flushPromises()
    expect(wrapper.get('[data-test="listing-appeal"]').text()).toContain('申诉读取暂不可用')
    wrapper.unmount()
  })

  it('申诉补充图片仅接受审核可用媒体，未通过审核的图片显示提示', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-appeal-media' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-appeal-media', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, state: 'REJECTED',
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      uploadAppealMedia: (path: string) => Promise<void>
      appealMediaIds: string[]
      appealError: string
    }
    media.uploadMediaFile.mockResolvedValueOnce({ id: 'pending-evidence', state: 'REVIEWING' })
    await vm.uploadAppealMedia('temp-pending.png')
    expect(vm.appealMediaIds).toEqual([])
    expect(vm.appealError).toContain('图片审核通过后才能作为申诉材料')

    media.uploadMediaFile.mockResolvedValueOnce({ id: 'available-evidence', state: 'AVAILABLE' })
    await vm.uploadAppealMedia('temp-approved.png')
    expect(vm.appealMediaIds).toEqual(['available-evidence'])
    wrapper.unmount()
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

  it('必需同意的规则换版后清除旧勾选并保留取货地点', async () => {
    const original = {
      revisionId: 'old-rule',
      docKey: 'TRADING_RULES',
      title: '二手交易规则',
      version: 'v1',
      explicitConsentRequired: true,
      content: '<p>第一版</p>',
    }
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getCurrentSecondhandOrderTerms.mockResolvedValue({ terms: [original] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      pickupAddress: string
      acceptedTermIds: string[]
    }
    vm.pickupAddress = '北门'
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()

    vm.acceptedTermIds = [original.revisionId]
    trade.createSecondhandOrder.mockRejectedValueOnce(apiError('CONFLICT', '条款换版'))
    trade.getCurrentSecondhandOrderTerms.mockResolvedValue({
      terms: [{ ...original, revisionId: 'new-rule', version: 'v2' }],
    })
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      pickupAddress: '北门',
      consentedAgreementRevisionIds: ['old-rule'],
    }), expect.anything())
    expect(vm.acceptedTermIds).toEqual([])
    expect(vm.pickupAddress).toBe('北门')
    expect(vm.feedback).toBe('条款已更新，请查看新版并重新确认')
    wrapper.unmount()
  })

  it('原商品说明与成色变化后先展示前后内容，重新确认才下单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 1, description: '含原装盒', conditionLevel: 'GOOD' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    trade.getListing.mockResolvedValue(listing({ version: 2, description: '充电盒缺失', conditionLevel: 'FAIR' }))
    await vm.handleCreateOrder()
    await flushPromises()

    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('含原装盒')
    expect(wrapper.text()).toContain('充电盒缺失')
    trade.getSecondhandCheckoutQuote.mockResolvedValue({
      listingVersion: 2, itemAmountMinor: 25800, buyerServiceFeeMinor: 0, errandFeeMinor: 0,
      buyerTotalMinor: 25800, currency: 'CNY', quoteFingerprint: '2'.repeat(64),
      expiresAt: new Date(Date.now() + 600_000).toISOString(),
    })
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-new' }))
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
      listingId: 'ls-1', listingVersion: 2,
    }), expect.anything())
    wrapper.unmount()
  })

  it('已成立订单从本单记录加载原说明，并注明不可用的原图', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-archived' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-archived' }))
    trade.getSecondhandOrderTerms.mockResolvedValue({
      terms: [],
      listingSnapshot: {
        listingVersion: 4, description: '耳机缺充电盒', conditionLevel: 'FAIR', imageCount: 2,
        images: [{ mediaId: 'approved', url: 'https://media.example.test/signed' }, { mediaId: 'unavailable' }],
        disclosure: { categoryCode: 'HEADPHONES', templateVersion: 3, fields: [
          { code: 'FUNCTION', label: '左耳', value: 'NO_SOUND', displayValue: '无声', photoPositions: [0] },
        ] },
      },
    })
    const wrapper = await mountPage()
    await wrapper.get('.v2-sh-order__order-detail .v2-sh-order__terms button').trigger('tap')
    await flushPromises()

    expect(trade.getSecondhandOrderTerms).toHaveBeenCalledExactlyOnceWith('so-archived')
    expect(wrapper.text()).toContain('耳机缺充电盒')
    expect(wrapper.text()).toContain('左耳 · 无声')
    expect(wrapper.text()).toContain('第 1 张图')
    expect(wrapper.text()).toContain('部分原图暂不可查看')
    expect(wrapper.findAll('.v2-sh-order__archive-images .v2-sh-order__checkout-thumb')).toHaveLength(1)
    wrapper.unmount()
  })

  it('披露字段变化会展示原披露和新披露，首次点击不会下单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    const withDisclosure = (displayValue: string) => listing({
      version: 5, disclosure: { categoryCode: 'HEADPHONES', templateVersion: 3, fields: [
        { code: 'KIT', label: '配件', value: displayValue, displayValue, photoPositions: [] },
      ] },
    })
    trade.getListing.mockResolvedValue(withDisclosure('有原装盒'))
    const wrapper = await mountPage()
    try {
      trade.getListing.mockResolvedValue(withDisclosure('缺原装盒'))
      await (wrapper.vm as unknown as ShVm).handleCreateOrder()
      await flushPromises()
      expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
      expect(wrapper.text()).toContain('配件 · 有原装盒')
      expect(wrapper.text()).toContain('配件 · 缺原装盒')
    } finally {
      wrapper.unmount()
    }
  })

  it('同一商品更换披露照片后会请求新图片', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ version: 5, mediaIds: ['previous-photo'] }))
    const wrapper = await mountPage()
    try {
      trade.getListing.mockResolvedValue(listing({ version: 6, mediaIds: ['updated-photo'] }))
      await (wrapper.vm as unknown as ShVm).handleCreateOrder()
      await flushPromises()
      expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
      expect(content.getMediaDownloadUrl).toHaveBeenCalledWith('updated-photo')
    } finally {
      wrapper.unmount()
    }
  })

  it('下单超时重试复用同一幂等键；改地址后换新键', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockRejectedValue(new Error('network down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { pickupAddress: string; handleCreateOrder: () => Promise<void> }
    await vm.handleCreateOrder()
    await flushPromises()
    const firstKey = (trade.createSecondhandOrder.mock.calls[0]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(firstKey).toBeTruthy()

    await vm.handleCreateOrder()
    await flushPromises()
    const retryKey = (trade.createSecondhandOrder.mock.calls[1]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(retryKey, '同一下单载荷的重试必须复用同一把键').toBe(firstKey)

    vm.pickupAddress = '北门快递柜'
    await flushPromises()
    await vm.handleCreateOrder()
    await flushPromises()
    const changedKey = (trade.createSecondhandOrder.mock.calls[2]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(changedKey, '载荷已变，必须换新键').not.toBe(firstKey)
    wrapper.unmount()
  })

  it('锁定商品可订阅和撤回恢复在售提醒', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ state: 'LOCKED' }))
    trade.getSecondhandRestockSubscription.mockResolvedValue({ subscribed: false, canSubscribe: true })
    trade.setSecondhandRestockSubscription
      .mockResolvedValueOnce({ subscribed: true, canSubscribe: true, expiresAt: '2026-12-11T00:00:00Z' })
      .mockResolvedValueOnce({ subscribed: false, canSubscribe: true })
    const wrapper = await mountPage()
    const button = wrapper.get('[data-test="restock-subscription"]')
    expect(trade.getSecondhandRestockSubscription).toHaveBeenCalledWith('ls-1')
    await button.trigger('tap')
    await flushPromises()
    expect(trade.setSecondhandRestockSubscription).toHaveBeenLastCalledWith('ls-1', true)
    expect(button.text()).toContain('取消')
    await button.trigger('tap')
    await flushPromises()
    expect(trade.setSecondhandRestockSubscription).toHaveBeenLastCalledWith('ls-1', false)
    expect(button.text()).toContain('提醒我')
    wrapper.unmount()
  })

  it('在售商品可独立订阅或撤回一次性降价提醒', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ state: 'ON_SALE', priceAmountMinor: 1250 }))
    trade.getSecondhandRestockSubscription.mockResolvedValue({ subscribed: false, canSubscribe: false })
    trade.getSecondhandPriceDropSubscription.mockResolvedValue({ subscribed: false, canSubscribe: true, currentPriceMinor: 1250 })
    trade.setSecondhandPriceDropSubscription
      .mockResolvedValueOnce({ subscribed: true, canSubscribe: true, currentPriceMinor: 1250,
        expiresAt: '2026-12-11T00:00:00Z' })
      .mockResolvedValueOnce({ subscribed: false, canSubscribe: true, currentPriceMinor: 1250 })
    const wrapper = await mountPage()
    const button = wrapper.get('[data-test="price-drop-subscription"]')
    expect(trade.getSecondhandPriceDropSubscription).toHaveBeenCalledWith('ls-1')
    await button.trigger('tap')
    await flushPromises()
    expect(trade.setSecondhandPriceDropSubscription).toHaveBeenLastCalledWith('ls-1', true)
    expect(button.text()).toContain('取消降价提醒')
    await button.trigger('tap')
    await flushPromises()
    expect(trade.setSecondhandPriceDropSubscription).toHaveBeenLastCalledWith('ls-1', false)
    expect(button.text()).toContain('降价时提醒我')
    wrapper.unmount()
  })

  it('最后一件被他人议价保留时展示截止时间，禁用普通下单并允许订阅', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getSecondhandRestockSubscription.mockResolvedValue({
      subscribed: false, canSubscribe: true, exclusiveUntil: new Date(Date.now() + 120_000).toISOString(),
    })
    const wrapper = await mountPage()
    expect(wrapper.get('[data-test="exclusive-offer-status"]').text()).toContain('最后一件暂被保留至')
    expect(wrapper.get('.v2-sh-order__checkout-submit').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-test="restock-subscription"]').text()).toContain('提醒我')
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('请求结果未知且商品随后锁定时，仍用原请求确认订单结果', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockRejectedValueOnce(new Error('network down'))
      .mockResolvedValueOnce(shOrder({ state: 'AWAITING_PAYMENT' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { viewingListing: Record<string, unknown> }
    await vm.handleCreateOrder()
    vm.viewingListing = { ...vm.viewingListing, state: 'LOCKED' }
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder.mock.calls[1]).toEqual(trade.createSecondhandOrder.mock.calls[0])
    expect(vm.activeOrder?.state).toBe('AWAITING_PAYMENT')
    wrapper.unmount()
  })

  it('下单后 onShow 重载同一商品：在途订单面板保留并刷新，不退回到"立即下单"', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'AWAITING_PAYMENT' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { load: () => Promise<void> }
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vm.activeOrder?.id).toBe('so-1')

    // 模拟从聊天/支付页返回触发的 onShow 重载：商品同一件，订单面板必须还在且状态已刷新。
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ state: 'PAID' }))
    await vm.load()
    await flushPromises()
    expect(vm.activeOrder?.id).toBe('so-1')
    expect(vm.activeOrder?.state).toBe('PAID')
    wrapper.unmount()
  })

  it('订单详情展示费用明细（货款/服务费/实付/佣金/净额）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-fee' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-fee',
      state: 'COMPLETED',
      feeBreakdown: {
        itemAmountMinor: 12800, buyerServiceFeeMinor: 0, sellerCommissionMinor: 640,
        buyerTotalMinor: 12800, sellerNetMinor: 12160, platformRevenueMinor: 640, currency: 'CNY',
      },
    }))
    const wrapper = await mountPage()
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('费用明细')
    expect(text).toContain('¥128')
    expect(text).toContain('¥121.60')
    expect(text).toContain('卖家佣金')
    wrapper.unmount()
  })

  it('有跑腿费时提示退款按取货线切：已取货运费不退；没有跑腿费不提示', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-errand' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-errand',
      state: 'PAID',
      feeBreakdown: {
        itemAmountMinor: 12800, buyerServiceFeeMinor: 256, sellerCommissionMinor: 384,
        buyerTotalMinor: 13556, sellerNetMinor: 12416, platformRevenueMinor: 640, errandFeeMinor: 500,
        currency: 'CNY',
      },
    }))
    const withErrand = await mountPage()
    await flushPromises()
    const text = withErrand.text()
    expect(text).toContain('跑腿费（与商品款一起付）')
    expect(text).toContain('运费不参与商品款退款')
    withErrand.unmount()
  })

  it('订单详情展示货款到账期（V179）：期内显示「至某时」，已过点显示「待解冻」，字段缺席不显示', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-hold' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-hold', state: 'CONFIRMED', escrowReleased: true,
      payoutHoldUntil: '2099-01-01T00:00:00Z',
    }))
    const inWindow = await mountPage()
    await flushPromises()
    expect((inWindow.vm as unknown as ShVm).payoutHoldText).toContain('货款到账期至')
    expect(inWindow.find('.v2-sh-order__detail-meta').text()).toContain('货款到账期至')
    inWindow.unmount()

    // 到点但后台还没解冻：不能说"到账期至过去某时"，要说"待解冻"
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-hold', state: 'CONFIRMED', escrowReleased: true,
      payoutHoldUntil: '2020-01-01T00:00:00Z',
    }))
    const pastDue = await mountPage()
    await flushPromises()
    expect((pastDue.vm as unknown as ShVm).payoutHoldText).toContain('已到账期')
    pastDue.unmount()

    // 未放款/已解冻：整行缺席，不倒推一个时间
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({ id: 'so-hold', state: 'CONFIRMED' }))
    const absent = await mountPage()
    await flushPromises()
    expect((absent.vm as unknown as ShVm).payoutHoldText).toBe('')
    absent.unmount()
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

  it('确认收货必须先弹确认：取消弹窗不发请求，避免误触放款', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'SHIPPED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.handleCreateOrder()
    await flushPromises()

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleConfirm(vm.activeOrder ?? {})
    await flushPromises()
    expect(trade.confirmSecondhandOrder).not.toHaveBeenCalled()
    expect(vm.activeOrder?.state).toBe('SHIPPED')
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
  it('按校区筛选后从第一页请求，并在翻页时携带同一校区', async () => {
    const campusId = '0198aaaa-bbbb-7ccc-8ddd-eeeeffff0001'
    trade.listSecondhandCampuses.mockResolvedValueOnce({ version: 1,
      campuses: [{ id: campusId, name: '东校区', enabled: true }] })
    trade.listListings.mockResolvedValueOnce(page([listing()], { nextCursor: 'school-cursor', hasMore: true }))
      .mockResolvedValueOnce(page([listing()], { nextCursor: 'campus-cursor', hasMore: true }))
    const wrapper = await mountPage()
    await wrapper.get(`[data-test="market-campus-${campusId}"]`).trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ campusId, sort: 'LATEST' }))
    expect(trade.listListings.mock.lastCall?.[0]).not.toHaveProperty('cursor')
    expect(trade.listListings.mock.lastCall?.[0]).not.toHaveProperty('home')
    const vm = wrapper.vm as unknown as { loadMoreListings: () => Promise<void> }
    await vm.loadMoreListings()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ campusId, cursor: 'campus-cursor' }))
    wrapper.unmount()
  })

  it('默认推荐页显示精选标记，切到最新排序后不请求推荐布局', async () => {
    trade.listListings.mockResolvedValue(page([listing({ homePlacement: 'FEATURED' })]))
    const wrapper = await mountPage()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ home: true }))
    expect(wrapper.get('[data-test="home-featured-label"]').text()).toContain('精选')

    trade.listListings.mockResolvedValue(page([listing()]))
    const latest = wrapper.findAll('.v2-sh-order__quick-chip').find((chip) => chip.text() === '最新')
    expect(latest).toBeDefined()
    await latest!.trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ sort: 'LATEST' }))
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.not.objectContaining({ home: true }))
    expect(wrapper.find('[data-test="home-featured-label"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('推荐列表变更后从第一页重新读取，旧推荐卡片不会留在列表里', async () => {
    trade.listListings
      .mockResolvedValueOnce(page([listing({ id: 'before' })], { nextCursor: 'home-cursor', hasMore: true }))
      .mockRejectedValueOnce(apiError('OPTIMISTIC_LOCK_CONFLICT', '推荐商品已更新，请刷新列表', 409))
      .mockResolvedValueOnce(page([listing({ id: 'after' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { loadMoreListings: () => Promise<void> }

    await vm.loadMoreListings()

    expect(trade.listListings).toHaveBeenNthCalledWith(2, expect.objectContaining({ home: true, cursor: 'home-cursor' }))
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.not.objectContaining({ cursor: expect.anything() }))
    expect(vm.listings.map((item) => item.id)).toEqual(['after'])
    wrapper.unmount()
  })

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

    // 契约 minLength 5：1–4 字本地拦下，不发立案请求（LA-05）。
    vm.arbFormOf('so-dispute').description = '太短了'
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

  it('面交拒收快捷入口只进入现有仲裁流程，不发起退款或确认收货', async () => {
    const order = shOrder({ id: 'so-handoff-reject', state: 'SHIPPED', deliveryMode: 'IN_PERSON', arbitrationState: 'NONE' })
    trade.openSecondhandArbitration.mockResolvedValue(shOrder({ ...order, arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }))
    taro.showModal.mockResolvedValue({ confirm: true })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    await vm.handleHandoffRejection(order)
    await flushPromises()

    expect(trade.openSecondhandArbitration).toHaveBeenCalledWith('so-handoff-reject', {
      claimType: 'REFUND_FOR_ME',
      description: '面交验货发现问题，请平台协助处理。',
    }, expect.anything())
    expect(trade.requestSecondhandRefund).not.toHaveBeenCalled()
    expect(trade.confirmSecondhandOrder).not.toHaveBeenCalled()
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

  it('我的在售可确认商品仍在售，成功后显示确认时间', async () => {
    trade.listMyListings.mockResolvedValue(page([
      listing({ id: 'ls-confirm', state: 'ON_SALE' }),
      listing({ id: 'ls-reserved', state: 'LOCKED' }),
    ]))
    trade.confirmSecondhandListingOnSale.mockResolvedValue({ lastConfirmedOnSaleAt: '2026-12-04T06:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await flushPromises()
    const buttons = wrapper.findAll('.v2-sh-order__confirm-on-sale')
    expect(buttons).toHaveLength(1)
    await buttons[0].trigger('tap')
    await flushPromises()
    expect(trade.confirmSecondhandListingOnSale).toHaveBeenCalledWith('ls-confirm')
    expect(wrapper.text()).toContain('最近确认在售')
    expect(wrapper.text()).toContain('2026-12-04')
    wrapper.unmount()
  })

  it('从商品详情进入时卖家可直接确认仍在售', async () => {
    const item = listing({ id: 'ls-sale-notice', state: 'ON_SALE', stockRemaining: 1, version: 1,
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' } })
    const confirmedAt = '2026-12-04T06:00:00Z'
    trade.confirmSecondhandListingOnSale.mockResolvedValue({ lastConfirmedOnSaleAt: confirmedAt })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.openListing(item)
    await flushPromises()
    await wrapper.get('[data-test="detail-confirm-sale"]').trigger('tap')
    await flushPromises()
    expect(trade.confirmSecondhandListingOnSale).toHaveBeenCalledExactlyOnceWith('ls-sale-notice')
    expect(vm.viewingListing?.lastConfirmedOnSaleAt).toBe(confirmedAt)
    expect(wrapper.text()).toContain('最近确认在售')
    wrapper.unmount()
  })

  it('我的在售刷新返回旧数据时保留已成功的在售确认', async () => {
    const item = listing({ id: 'ls-confirm-during-refresh', state: 'ON_SALE' })
    trade.listMyListings.mockResolvedValueOnce(page([item]))
    let completeConfirmation!: (value: { lastConfirmedOnSaleAt: string }) => void
    trade.confirmSecondhandListingOnSale.mockReturnValueOnce(new Promise((resolve) => {
      completeConfirmation = resolve
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await wrapper.get('.v2-sh-order__confirm-on-sale').trigger('tap')

    const stalePage = page([{ ...item }])
    let completeRefresh!: (value: typeof stalePage) => void
    trade.listMyListings.mockReturnValueOnce(new Promise((resolve) => {
      completeRefresh = resolve
    }))
    const refresh = vm.loadMine()
    const confirmedAt = '2026-12-04T06:00:00Z'
    completeConfirmation({ lastConfirmedOnSaleAt: confirmedAt })
    await flushPromises()
    completeRefresh(stalePage)
    await refresh
    await flushPromises()

    expect(vm.mineListings[0]?.lastConfirmedOnSaleAt).toBe(confirmedAt)
    expect(wrapper.text()).toContain('最近确认在售')
    wrapper.unmount()
  })

  it('二次确认后标记线下售出并跳到线下售出历史', async () => {
    const item = listing({ id: 'ls-offline', state: 'ON_SALE', stockRemaining: 2, version: 1 })
    const soldOfflineAt = '2026-12-04T06:00:00Z'
    const sold = { ...item, state: 'SOLD', stockRemaining: 0, soldOfflineAt }
    trade.listMyListings.mockResolvedValueOnce(page([item])).mockResolvedValueOnce(page([sold]))
    trade.markSecondhandListingSoldOffline.mockResolvedValue({ soldOfflineAt })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')

    taro.showModal.mockResolvedValueOnce({ confirm: false }).mockResolvedValueOnce({ confirm: true })
    const button = wrapper.get('.v2-sh-order__sold-offline')
    await button.trigger('tap')
    await flushPromises()
    expect(trade.markSecondhandListingSoldOffline).not.toHaveBeenCalled()
    await button.trigger('tap')
    await flushPromises()

    expect(trade.markSecondhandListingSoldOffline).toHaveBeenCalledExactlyOnceWith('ls-offline', 1)
    expect(trade.listMyListings).toHaveBeenLastCalledWith(expect.objectContaining({ state: 'OFFLINE_SOLD' }))
    expect(wrapper.text()).toContain('已线下售出')
    expect(wrapper.text()).toContain('2026-12-04')
    expect(wrapper.find('.v2-sh-order__sold-offline').exists()).toBe(false)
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

  it('启用类目披露模板时从我的商品进入补填页，此时不提交重上架', async () => {
    const legacy = listing({ id: 'ls-legacy', state: 'REMOVED', category: '图书' })
    trade.listMyListings.mockResolvedValue(page([legacy]))
    trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValue({ categories: [{ categoryCode: 'BOOKS', categoryName: '图书' }] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { handleRelist: (item: Record<string, unknown>) => Promise<void> }
    await vm.switchTab('MINE')
    await vm.handleRelist(vm.mineListings[0] ?? {})
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/listing-publish/index?listingId=ls-legacy&mode=relist' })
    expect(trade.relistSecondhandListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('历史匿名商品实名重发需明确同意；取消不提交，确认后以新身份重发', async () => {
    const legacy = listing({ id: 'ls-legacy', title: '历史匿名教材', state: 'REMOVED', anonymous: true })
    trade.listMyListings.mockResolvedValue(page([legacy]))
    trade.relistSecondhandListing.mockResolvedValue(listing({ id: 'ls-new', state: 'ON_SALE', anonymous: false }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { handleRelist: (item: Record<string, unknown>) => Promise<void> }
    await vm.switchTab('MINE')
    await flushPromises()

    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await vm.handleRelist(vm.mineListings[0] ?? {})
    expect(trade.relistSecondhandListing).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.handleRelist(vm.mineListings[0] ?? {})
    expect(trade.relistSecondhandListing).toHaveBeenCalledWith('ls-legacy', true)
    expect(taro.showModal).toHaveBeenLastCalledWith(expect.objectContaining({
      content: expect.stringContaining('原匿名商品、历史订单和会话记录保持不变'),
    }))
    expect(vm.listingFeedback).toContain('原匿名记录已保留')
    expect(vm.listingFeedbackId).toBe('ls-new')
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
  it('买家 AWAITING_PAYMENT 单 → 去支付：首响无收银台参数则轮询，调起后订单按服务端回读刷新（不伪装 PAID）', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-pay', state: 'AWAITING_PAYMENT' })]))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({ bizId: 'so-pay', status: 'PAYING', channel: 'WECHAT', expiresAt: '2026-09-20T08:30:00Z' }))
    money.getPayment.mockResolvedValue(paymentIntent({
      bizId: 'so-pay',
      status: 'PAYING',
      channel: 'WECHAT',
      gatewayParams: {
        timeStamp: '1758000000', nonceStr: 'nonce-1', package: 'prepay_id=wx-1', signType: 'RSA', paySign: 'sig-1',
      },
    }))
    taro.requestPayment.mockResolvedValue(undefined)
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
    expect(money.getPayment).toHaveBeenCalledWith('po-1', { skipCache: true })
    expect(taro.requestPayment).toHaveBeenCalled()
    expect(vm.paymentOrder?.id).toBe('po-1')
    expect(vm.paymentOrder?.status).toBe('PAYING')
    // 回读订单已就地替换 BUYER 列表视图中的同 id 订单（渠道回调未到，仍是待支付）
    expect(vm.visibleOrders.find((order) => order.id === 'so-pay')?.state).toBe('AWAITING_PAYMENT')
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('结果以服务端订单状态为准')
    // 意图信息渲染在订单卡片上（模板含"渠道"字样）
    expect(wrapper.text()).toContain('支付意图：支付中 · 渠道 微信支付 · ¥258')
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
    await wrapper.get('[data-test="payment-failure-support"]').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/feedback/index?sourceType=SECONDHAND_ORDER&sourceId=so-pay2&category=PAYMENT&__lc=native',
    })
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
    // 商品上下文随跳转传递（IM 打磨 2026-10-24）：聊天页钉住"聊的是哪个商品"，可一键回商品页
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/chat/index?id=dm-1&listingId=ls-1&listingTitle=%E4%BA%8C%E6%89%8B%E8%87%AA%E8%A1%8C%E8%BD%A6',
    })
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

  it('自有非在售商品详情不渲染"编辑商品"必败入口；在售自有商品才给入口（LA-04）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ state: 'SOLD', seller: { authorId: 'me-1' } }))
    let wrapper = await mountPage()
    await flushPromises()
    let editButtons = wrapper.findAll('button').filter((b) => b.text().includes('编辑商品'))
    expect(editButtons).toHaveLength(0)
    wrapper.unmount()

    trade.getListing.mockResolvedValue(listing({ state: 'ON_SALE', seller: { authorId: 'me-1' } }))
    wrapper = await mountPage()
    await flushPromises()
    editButtons = wrapper.findAll('button').filter((b) => b.text().includes('编辑商品'))
    expect(editButtons).toHaveLength(1)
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
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-9', source: 'ORDER', listingId: 'ls-1' })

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

  it('删留言在途闸：首请求未返回前重复触发只调一次，返回后释放 busyId', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' } }))
    trade.listListingComments.mockResolvedValue(page([
      { id: 'c-mine', listingId: 'ls-1', author: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, body: '在吗', anonymous: false, createdAt: '2026-10-07T08:00:00Z' },
    ]))
    let resolveDel: (value: unknown) => void = () => undefined
    trade.deleteListingComment.mockImplementation(() => new Promise((resolve) => { resolveDel = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      comments: { id: string; author?: { authorId?: string } }[]
      removeComment: (comment: Record<string, unknown>) => Promise<void>
      commentDeletingId: string
    }
    await flushPromises()
    const mine = vm.comments[0] ?? { id: 'c-mine', author: { authorId: 'me-1' } }

    const first = vm.removeComment(mine)
    await flushPromises()
    expect(vm.commentDeletingId).toBe('c-mine')
    await vm.removeComment(mine)
    expect(trade.deleteListingComment).toHaveBeenCalledTimes(1)

    resolveDel(undefined)
    await first
    await flushPromises()
    expect(vm.commentDeletingId).toBe('')
    wrapper.unmount()
  })

  it('卖家概览（#4）与橱窗入口（#3）：仅展示成交数；卖家卡可进他人主页与编辑入口；匿名脱敏视图收敛入口', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getSellerSummary.mockResolvedValue({ sellerUserId: 's-1', soldCount: 16 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      sellerSummaryTextOf: () => string
      openSellerProfile: () => void
      editListing: (listing: Record<string, unknown>) => void
    }
    await flushPromises()
    expect(trade.getSellerSummary).toHaveBeenCalledWith('s-1')
    expect(vm.sellerSummaryTextOf()).toContain('已售出 16 件')
    expect(vm.sellerSummaryTextOf()).not.toContain('评分')
    expect(trade.getUserRating).not.toHaveBeenCalled()

    vm.openSellerProfile()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=s-1&source=SECONDHAND' })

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

  it('订单状态轨迹：打开详情即拉取当事人可见的脱敏迁移；失败显示错误态', async () => {
    trade.getSecondhandOrderTimeline.mockResolvedValueOnce({
      items: [{
        action: 'secondhand.ship',
        orderStateFrom: 'PAID',
        orderStateTo: 'SHIPPED',
        paymentStateFrom: 'PAID',
        paymentStateTo: 'PAID',
        shippingStateFrom: 'NOT_SHIPPED',
        shippingStateTo: 'SHIPPED',
        operatorRole: 'STUDENT',
        movedAt: '2026-10-31T02:00:00Z',
        toVersion: 2,
      }],
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openOrderDetail: (order: Record<string, unknown>) => void
      timelineEntries: Array<Record<string, unknown>>
      timelinePhase: string
    }
    vm.openOrderDetail(shOrder({ id: 'so-timeline', state: 'SHIPPED' }))
    await flushPromises()
    expect(trade.getSecondhandOrderTimeline).toHaveBeenCalledWith('so-timeline')
    expect(vm.timelineEntries).toHaveLength(1)
    expect(vm.timelineEntries[0]).not.toHaveProperty('reason')
    expect(vm.timelineEntries[0]).not.toHaveProperty('approvalRef')
    expect(wrapper.text()).toContain('状态轨迹')
    wrapper.unmount()

    trade.getSecondhandOrderTimeline.mockRejectedValueOnce(new Error('timeline down'))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as {
      openOrderDetail: (order: Record<string, unknown>) => void
      timelinePhase: string
    }
    failedVm.openOrderDetail(shOrder({ id: 'so-timeline-2', state: 'PAID' }))
    await flushPromises()
    expect(failedVm.timelinePhase).toBe('error')
    expect(failed.text()).toContain('状态轨迹加载失败')
    failed.unmount()
  })

  it('订单商品不可公开读取时从原订单提取历史标题和金额', async () => {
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
    expect(trade.getListing).toHaveBeenCalledWith('ls-gone', { skipCache: true })
    expect(vm.viewingListing?.title).toBe('旧台灯')

    trade.getListing.mockRejectedValueOnce(apiError('STUDENT_VERIFICATION_REQUIRED', '学校详情准入已收紧', 403))
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-detail', listingId: 'ls-gone', listingTitle: '原订单台灯', amountMinor: 2500,
    }))
    await vm.openOrderListing(target)
    await flushPromises()
    expect(trade.getSecondhandOrder).toHaveBeenCalledWith('so-detail', { skipCache: true })
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      title: '原订单台灯', content: expect.stringContaining('¥25'), showCancel: false,
    }))
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()

    trade.getListing.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockRejectedValueOnce(apiError('ACCESS_DENIED', '订单不可访问', 403))
    await vm.openOrderListing(target)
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

  it('兜底放款截止（V183 外显）：卖家待放款单播"最迟自动放款"时刻，服务端没给就不播', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({
        id: 'so-ar', state: 'CONFIRMED', escrowReleased: false,
        autoReleaseDeadlineAt: '2099-01-01T10:00:00Z',
      }),
      shOrder({ id: 'so-ar-none', state: 'CONFIRMED', escrowReleased: false }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(wrapper.text().split('系统自动放款').length - 1).toBe(1)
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
    expect(trade.getListing).toHaveBeenCalledWith('ls-again', { skipCache: true })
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
    vm.openOrderDetail(shOrder({ id: 'so-bar', state: 'AWAITING_PAYMENT', orderNo: 'SH-1', listingTitle: '山地车', seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' }, buyer: { authorId: 'me-1', handle: '我' } }))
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

  it('举证截止（V183）：案子开着时在举证区写出截止时刻，已结案的卡片不再出现', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1',
        evidenceDeadline: '2099-01-01T10:00:00Z' }),
      shOrder({ id: 'so-done', state: 'REFUND_REQUESTED', arbitrationState: 'RESOLVED', arbitrationCaseId: 'case-2' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(vm.visibleOrders).toHaveLength(2)
    expect(wrapper.text().split('举证截止').length - 1, '只有开着的那一单播报截止').toBe(1)
    wrapper.unmount()
  })

  it('付款/发货截止（V184）：待付款播报付款截止、卖家待发货播报发货截止、服务端不给就不显示', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-unpaid', state: 'AWAITING_PAYMENT', paymentDeadlineAt: '2099-01-01T10:00:00Z' }),
      shOrder({ id: 'so-paid', state: 'PAID', shipmentDeadlineAt: '2099-01-01T10:00:00Z' }),
      shOrder({ id: 'so-noconf', state: 'AWAITING_PAYMENT' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(wrapper.text().split('前付款').length - 1, '待付款的单播报付款截止').toBe(1)
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(wrapper.text().split('前发货').length - 1, '只有已付款待发货的单播报发货截止').toBe(1)
    expect(wrapper.text(), '后台设成不自动关单时服务端不下发，页面也不该硬造一句').not.toContain('前付款')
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

  it('举证守卫：空 filePath 不上传；无案号/上传中/说明超长 都拦在本地', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-open', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }),
    ]))
    media.uploadMediaFile.mockResolvedValue({ id: 'media-9', mimeType: 'image/png' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    // filePath 空串：直接返回，不发上传
    await vm.uploadEvidence(vm.visibleOrders[0] ?? {}, '')
    expect(media.uploadMediaFile).not.toHaveBeenCalled()

    // 无案号：订单里根本没有可寻址的案子
    await vm.submitEvidence(shOrder({ id: 'so-nocase' }))
    expect(trade.submitSecondhandArbitrationEvidence).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('该订单没有可举证的仲裁案')

    // 上传中：等媒体落地再提交
    vm.evidenceFormOf('so-open').uploading = true
    vm.evidenceFormOf('so-open').fileReference = 'media-9'
    await vm.submitEvidence(vm.visibleOrders[0] ?? {})
    expect(trade.submitSecondhandArbitrationEvidence).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('证据图片正在上传，请稍候')

    // 说明 >500 字符：本地拦截，不把超长文本发去服务端
    vm.evidenceFormOf('so-open').uploading = false
    vm.evidenceFormOf('so-open').description = '长'.repeat(501)
    await vm.submitEvidence(vm.visibleOrders[0] ?? {})
    expect(trade.submitSecondhandArbitrationEvidence).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('证据说明最长 500 个字符')
    wrapper.unmount()
  })
})

// ══════════════════════════════════════════════════════════════════════
// 2026-10-17 覆盖率推进：模板交互面（DOM 点击/输入驱动，而非 vm 直调）
// + 生命周期回调（useDidShow / usePullDownRefresh / useReachBottom）
// + 各写动作的错误码分支与守卫分支
// ══════════════════════════════════════════════════════════════════════
describe('v2 二手交易页 · 模板交互面（DOM 驱动）', () => {
  it('顶栏返回（公共页头 FeigeTopbar）：栈可退则退；退不动兜底 switchTab 回首页，不困用户', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.feige-topbar__back').trigger('tap')
    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    expect(taro.switchTab).not.toHaveBeenCalled()

    taro.navigateBack.mockRejectedValueOnce(new Error('no history'))
    await wrapper.find('.feige-topbar__back').trigger('tap')
    await flushPromises()
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    wrapper.unmount()
  })

  it('发现 tab 模板交互：tab/chips/搜索/价格区间/商品卡全部可点', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      keyword: string
      filterCategory: string
      filterCondition: string
      filterMinPrice: string
      filterMaxPrice: string
    }
    const chip = (text: string) => byText(wrapper.findAll('.v2-sh-order__quick-chip'), text)
    const priceInputs = () => wrapper.findAll('.v2-sh-order__price-input')

    // tab 点击（模板 @tap，非 vm 直调）
    await byText(wrapper.findAll('.v2-sh-order__tab'), '发现')!.trigger('tap')
    await flushPromises()

    // 快捷搜索 chip 填词即查
    vi.mocked(trade.listListings).mockClear()
    await chip('教材')!.trigger('tap')
    await flushPromises()
    expect(vm.keyword).toBe('教材')
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '教材' }))

    // 搜索按钮 + 清空（clearKeyword 走不带 keyword 的重拉）
    await wrapper.find('.v2-sh-order__search-btn').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-sh-order__search-clear').trigger('tap')
    await flushPromises()
    expect(vm.keyword).toBe('')
    expect(trade.listListings).toHaveBeenLastCalledWith(
      expect.not.objectContaining({ keyword: expect.anything() }))

    // 分类 chips：选中 + 回到"全部分类"
    await chip('教材教辅')!.trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ category: '教材教辅' }))
    await chip('全部分类')!.trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(
      expect.not.objectContaining({ category: expect.anything() }))

    // 成色 chips：选中 + 回到"全部成色"
    await chip('全新')!.trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ conditionLevel: 'NEW' }))
    await chip('全部成色')!.trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(
      expect.not.objectContaining({ conditionLevel: expect.anything() }))

    // 价格区间：填 min/max 后点"确定"下发
    await fill(priceInputs()[0], '10')
    await fill(priceInputs()[1], '99.5')
    await wrapper.find('.v2-sh-order__price-apply').trigger('tap')
    await flushPromises()
    expect(vm.filterMinPrice).toBe('10')
    expect(vm.filterMaxPrice).toBe('99.5')
    expect(trade.listListings).toHaveBeenLastCalledWith(
      expect.objectContaining({ minPriceMinor: 1000, maxPriceMinor: 9950 }))

    // 商品卡点击进商品视图（action-pill / tab 都用同一个卡片）
    await wrapper.find('.v2-sh-order__goods').trigger('tap')
    expect(vm.view).toBe('listing')
    expect(vm.viewingListing?.title).toBe('二手自行车')
    wrapper.unmount()
  })

  it('翻页失败行内重试：发现列表点错误行重拉（loadMoreListings 错误分支透出文案）', async () => {
    trade.listListings.mockResolvedValueOnce(page([listing()], { nextCursor: 'c-1', hasMore: true }))
      .mockRejectedValueOnce(apiError('INTERNAL_ERROR', '翻页失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { listingsMore: boolean }
    await flushPromises()
    expect(vm.listingsMore).toBe(true)

    // 触底自动加载：hasMore 时 loadMoreListings，失败后行内错误可点重试
    const reachBottom = taro.useReachBottom.mock.calls.at(-1)?.[0] as () => void
    reachBottom()
    await flushPromises()
    expect(vm.listingsError).toBe('翻页失败')
    expect(vm.listings).toHaveLength(1)

    await wrapper.find('.v2-sh-order__more--error').trigger('tap')
    await flushPromises()
    expect(trade.listListings).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'c-1' }))
    wrapper.unmount()
  })

  it('useDidShow / usePullDownRefresh / useReachBottom：首次 onShow 不重拉，触底按当前 tab 分发', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    vi.mocked(trade.listListings).mockClear()

    // onShow 首次进来：onMounted 已拉过，不得重复拉
    const didShow = taro.useDidShow.mock.calls.at(-1)?.[0] as () => void
    didShow()
    await flushPromises()
    expect(trade.listListings).not.toHaveBeenCalled()

    // 第二次 onShow（从聊天/支付页返回）：确实重拉
    didShow()
    await flushPromises()
    expect(trade.listListings).toHaveBeenCalledTimes(1)

    // 下拉刷新：拉完必须 stopPullDownRefresh，否则转圈不散
    await wrapper.find('.v2-sh-order__tab').trigger('tap')
    const pullDown = taro.usePullDownRefresh.mock.calls.at(-1)?.[0] as () => void
    pullDown()
    await flushPromises()
    expect(taro.stopPullDownRefresh).toHaveBeenCalledTimes(1)

    // 触底：MINE tab 有更多时调 loadMoreMine
    trade.listMyListings.mockResolvedValue(page([listing()], { nextCursor: 'm-1', hasMore: true }))
    await vm.switchTab('MINE')
    await flushPromises()
    vi.mocked(trade.listMyListings).mockClear()
    reachBottomOnce(wrapper)
    await flushPromises()
    expect(trade.listMyListings).toHaveBeenCalledWith(expect.objectContaining({ cursor: 'm-1' }))
    wrapper.unmount()
  })

  it('MINE tab 模板交互：编辑降价跳发布页；下架二次确认后就地置 REMOVED', async () => {
    trade.listMyListings.mockResolvedValue(page([
      listing({ id: 'ls-mine', state: 'ON_SALE' }),
      listing({ id: 'ls-locked', state: 'LOCKED' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('MINE')
    await flushPromises()

    await wrapper.find('.v2-sh-order__listing-edit').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/listing-publish/index?listingId=ls-mine',
    })

    // LOCKED 只有下架按钮、没有编辑入口（契约：编辑只属于在售）
    expect(wrapper.findAll('.v2-sh-order__listing-edit')).toHaveLength(1)

    trade.removeSecondhandListing.mockResolvedValue(listing({ id: 'ls-mine', state: 'REMOVED' }))
    const delistButtons = wrapper.findAll('button').filter((b) => b.text().startsWith('下架'))
    await delistButtons[0]!.trigger('tap')
    await flushPromises()
    expect(trade.removeSecondhandListing).toHaveBeenCalledWith('ls-mine')
    expect(vm.listingFeedback).toBe('已下架')
    expect(vm.pendingListingId).toBe('')
    wrapper.unmount()
  })
})

function reachBottomOnce(_wrapper: VueWrapper<unknown>): void {
  const reachBottom = vi.mocked(taro.useReachBottom).mock.calls.at(-1)?.[0] as (() => void) | undefined
  reachBottom?.()
}

/** 订单卡按快照标题寻址（卡上不渲染订单 id，标题是唯一稳定标识）。 */
function orderCard(wrapper: VueWrapper<unknown>, title: string): DOMWrapper<Element> {
  const found = wrapper.findAll('.v2-sh-order__order-card').find((card) => card.text().includes(title))
  if (!found) throw new Error(`订单卡不存在: ${title}`)
  return found
}

/** "更多留言 / 返回列表 / 加载更多"这类整块 tap 区是 view 而非 button，按文案寻址。 */
function viewByText(wrapper: VueWrapper<unknown>, text: string): DOMWrapper<Element> | undefined {
  return wrapper.findAll('.v2-sh-order__more').find((node) => node.text().startsWith(text))
}

/** 卡内按钮按前缀文案寻址（按钮文案随 pending 态切换，前缀才稳定）。 */
function cardButton(card: DOMWrapper<Element>, prefix: string): DOMWrapper<Element> {
  const found = card.findAll('button').find((button) => button.text().startsWith(prefix))
  if (!found) throw new Error(`按钮不存在: ${prefix}`)
  return found
}

describe('v2 二手交易页 · 订单详情工作区模板（深链 ?id=）', () => {
  it('PAID 卖家单：复制订单号 / 商品卡回跳 / 退款工作区 / 发货工作区全部可点', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-p' } } })
    // ?id= 先当商品 id 试：404 才回落到按订单详情兜底。
    // 用 mockImplementation 而非 Once：本测要挂载两次（发货 / 退款各一次），
    // Once 序列会把第二次挂载也推进"商品视图"分支。
    trade.getListing.mockImplementation(async (id: string) => {
      if (id === 'ls-1') return listing({ id: 'ls-1', title: '旧台灯' })
      throw apiError('RESOURCE_NOT_FOUND', '商品不存在', 404)
    })
    trade.getSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-p', state: 'PAID', orderNo: 'SH20261008001', listingTitle: '九成新山地车', listingId: 'ls-1',
      pickupAddress: '宿舍区5栋',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
    }))
    trade.requestSecondhandRefund.mockResolvedValue(shOrder({ id: 'so-p', state: 'REFUND_REQUESTED' }))
    trade.shipSecondhandOrder.mockResolvedValue(
      shOrder({ id: 'so-p', state: 'SHIPPED', deliveryMode: 'EXPRESS', trackingNo: 'SF1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.id).toBe('so-p')
    expect(wrapper.find('.v2-sh-order__detail-meta').text()).toContain('订单编号 SH20261008001')

    // 复制订单号：如实播报复制结局（成功给成功文案，失败给可执行指引）
    await wrapper.find('.v2-sh-order__detail-copy').trigger('tap')
    await flushPromises()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'SH20261008001' })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '订单编号已复制', icon: 'none' })

    // 发货工作区：快递 chip → 运单号 + 发货留言 → 确认发货。
    // 2026-11-15 角色门控修复后：卖家看 PAID 单只剩发货工作区（买家的"申请退款"表单不再对卖家渲染），
    // 所以发货块是 blocks[0]。
    const blocks = wrapper.findAll('.v2-sh-order__order-detail .v2-sh-order__actions')
    const shipBlock = blocks[0]!
    expect(shipBlock.text()).toContain('确认发货')
    await shipBlock.findAll('.v2-sh-order__option')[1]!.trigger('tap')
    const shipInputs = shipBlock.findAll('.v2-sh-order__input')
    expect(shipInputs).toHaveLength(2)
    await fill(shipInputs[0], 'SF1')
    await fill(shipInputs[1], '放门卫')
    await cardButton(shipBlock, '确认发货').trigger('tap')
    await flushPromises()
    expect(trade.shipSecondhandOrder).toHaveBeenCalledWith('so-p', {
      deliveryMode: 'EXPRESS', trackingNo: 'SF1', note: '放门卫',
    }, expect.anything())

    // 发货后"直接退款"入口消失（服务端只认仲裁），替代入口是仲裁工作区
    const afterShipBlocks = wrapper.findAll('.v2-sh-order__order-detail .v2-sh-order__actions')
    expect(afterShipBlocks).toHaveLength(1)
    expect(afterShipBlocks[0]!.text()).toContain('发起仲裁')

    // 商品卡点击：回跳商品视图（订单信息已在上面用够，清掉 activeOrder）
    await wrapper.find('.v2-sh-order__order-detail .v2-sh-order__order-goods').trigger('tap')
    await flushPromises()
    expect(vm.viewingListing?.title).toBe('旧台灯')
    expect(vm.activeOrder).toBeNull()
    wrapper.unmount()

    // 重新深链同一单（仍是 PAID、卖家视角）：验证买家退款工作区**不再对卖家渲染**
    // （2026-11-15 角色门控修复：此前卖家也能看到"申请退款"表单，提交必吃服务端 403）。
    const fresh = await mountPage()
    const freshVm = fresh.vm as unknown as ShVm
    expect(freshVm.activeOrder?.state).toBe('PAID')
    const freshBlocks = fresh.findAll('.v2-sh-order__order-detail .v2-sh-order__actions')
    expect(freshBlocks.some((block) => block.text().includes('申请退款'))).toBe(false)
    fresh.unmount()
  })

  it('SHIPPED 已立案卖家单：举证上传/提交 + 粘性栏确认收货 + 登记退货', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-s' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-s', state: 'SHIPPED', orderNo: 'SH-S', listingTitle: '电子琴', listingId: 'ls-1',
      paidAt: '2026-09-20T08:00:00Z', shippedAt: '2026-09-21T08:00:00Z', deliveryMode: 'IN_PERSON',
      arbitrationState: 'OPEN', arbitrationCaseId: 'case-1',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
    }))
    media.uploadMediaFile.mockResolvedValue({ id: 'media-7', mimeType: 'image/jpeg' })
    // 写动作返回单必须带全卡面/裁决字段：replaceOrder 会整单替换本地 activeOrder，
    // 少了 state/seller 快照，粘性栏按钮会整排消失。
    trade.submitSecondhandArbitrationEvidence.mockResolvedValue(shOrder({
      id: 'so-s', state: 'SHIPPED', listingTitle: '电子琴', listingId: 'ls-1',
      arbitrationState: 'OPEN', arbitrationCaseId: 'case-1',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
    }))
    trade.confirmSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-s', state: 'CONFIRMED' }))
    trade.completeSecondhandOrder.mockResolvedValue(
      shOrder({ id: 'so-escrow', state: 'COMPLETED', escrowReleased: true }))
    trade.returnSecondhandGoods.mockResolvedValue(shOrder({ id: 'so-s', state: 'RETURNED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    // 深链 ?id= 订单兜底同样要加载身份：否则卖家的"完成放款/登记退货"入口永远不出现
    await flushPromises()
    expect(vm.myUserId).toBe('me-1')

    // 交付方式/付款时间/发货时间都从服务端事实回显
    const meta = wrapper.find('.v2-sh-order__detail-meta').text()
    expect(meta).toContain('交付方式：当面交付')
    expect(meta).toContain('发货时间')

    // 举证：选图上传 → 写说明 → 提交（案号寻址，说明可选分量）
    const evidenceBlock = wrapper.findAll('.v2-sh-order__order-detail .v2-sh-order__actions')[0]!
    taro.chooseMedia.mockImplementation((options?: { success?: (r: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      options?.success?.({ tempFiles: [{ tempFilePath: '/tmp/ev.jpg' }] })
    })
    await cardButton(evidenceBlock, '选择证据图片').trigger('tap')
    await flushPromises()
    expect(vm.evidenceFormOf('so-s').fileReference).toBe('media-7')
    await fill(evidenceBlock.find('.v2-sh-order__input'), '外壳磕裂照片')
    await cardButton(evidenceBlock, '提交证据').trigger('tap')
    await flushPromises()
    expect(trade.submitSecondhandArbitrationEvidence).toHaveBeenCalledWith('so-s', 'case-1', {
      fileReference: 'media-7', description: '外壳磕裂照片',
    }, expect.anything())

    // 粘性栏（卖家视角）：确认收货是买家动作——2026-11-15 角色门控修复后卖家不再看到它
    // （此前卖家可点，提交必吃服务端 403）。买家侧的确认收货在"SHIPPED 无仲裁案买家单"用例里覆盖。
    expect(wrapper.find('.v2-sh-order__detail-bar').text()).not.toContain('确认收货')

    // 换一单 CONFIRMED 托管单进详情：粘性栏的"完成放款"在这里。
    // 放款是终态迁移（返回 COMPLETED），所以"登记退货"另换一单 SHIPPED 立案单验证。
    vm.openOrderDetail(shOrder({
      id: 'so-escrow', state: 'CONFIRMED', listingTitle: '吉他', listingId: 'ls-1',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
    }))
    await flushPromises()
    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '完成放款').trigger('tap')
    await flushPromises()
    expect(trade.completeSecondhandOrder).toHaveBeenCalledWith('so-escrow', expect.anything())

    // 登记已收到退货：只在"我是卖家 + SHIPPED/CONFIRMED + 有未了结仲裁案"时给入口
    vm.openOrderDetail(shOrder({
      id: 'so-back', state: 'SHIPPED', listingTitle: '电子琴', listingId: 'ls-1',
      arbitrationState: 'OPEN', arbitrationCaseId: 'case-2',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
    }))
    await flushPromises()
    expect(vm.canReturnGoods(vm.activeOrder ?? {})).toBe(true)
    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '登记已收到退货').trigger('tap')
    await flushPromises()
    expect(trade.returnSecondhandGoods).toHaveBeenCalledWith('so-back', expect.anything())
    wrapper.unmount()
  })

  it('SHIPPED 无仲裁案买家单：仲裁工作区 + 粘性栏联系对方', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-a' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-a', state: 'SHIPPED', listingTitle: '山地车', listingId: 'ls-1',
      seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' },
      buyer: { authorId: 'me-1', handle: '我' },
    }))
    trade.openSecondhandArbitration.mockResolvedValue(shOrder({
      id: 'so-a', state: 'SHIPPED', listingTitle: '山地车', listingId: 'ls-1',
      arbitrationState: 'OPEN',
      seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' },
      buyer: { authorId: 'me-1', handle: '我' },
    }))
    content.createDmConversation.mockResolvedValue({ id: 'dm-a' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    // 直达订单视图也能发起仲裁（已发货退款被拒后的唯一救济路径）
    const arbBlock = wrapper.findAll('.v2-sh-order__order-detail .v2-sh-order__actions')[0]!
    await arbBlock.findAll('.v2-sh-order__option')[2]!.trigger('tap')
    await fill(arbBlock.find('.v2-sh-order__input'), '货不对板，申请各退一半')
    await cardButton(arbBlock, '发起仲裁').trigger('tap')
    await flushPromises()
    expect(trade.openSecondhandArbitration).toHaveBeenCalledWith('so-a', expect.objectContaining({
      claimType: 'SPLIT', description: '货不对板，申请各退一半',
    }), expect.anything())

    // 粘性栏联系对方（买家视角看卖家快照）
    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '联系对方').trigger('tap')
    await flushPromises()
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-9', source: 'ORDER', listingId: 'ls-1' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=dm-a&listingId=ls-1&orderId=so-a' })
    // counterpartyId 以"非我一方"为准：买家视角取卖家
    expect(vm.counterpartyId(vm.activeOrder ?? {})).toBe('s-9')
    wrapper.unmount()
  })

  it('AWAITING_PAYMENT 买家单：粘性栏去支付 + 取消订单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-w' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-w', state: 'AWAITING_PAYMENT', orderNo: 'SH-W', listingTitle: '台灯', listingId: 'ls-1',
      seller: { authorId: 's-5', handle: '卖家五', verification: 'VERIFIED' },
      buyer: { authorId: 'me-1', handle: '我' },
    }))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({ bizId: 'so-w', status: 'PAYING', channel: 'WALLET' }))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({
      id: 'so-w', state: 'AWAITING_PAYMENT', listingTitle: '台灯', listingId: 'ls-1',
      seller: { authorId: 's-5', handle: '卖家五', verification: 'VERIFIED' },
      buyer: { authorId: 'me-1', handle: '我' },
    }))
    trade.cancelSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-w', state: 'CLOSED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm

    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '去支付').trigger('tap')
    await flushPromises()
    expect(trade.paySecondhandOrder).toHaveBeenCalledWith('so-w', expect.anything())
    // 渠道钱包余额：如实展示渠道名，不瞎编"微信支付"
    expect(vm.feedback).toContain('钱包余额')

    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '取消订单').trigger('tap')
    await flushPromises()
    expect(trade.cancelSecondhandOrder).toHaveBeenCalledWith('so-w', expect.anything())
    wrapper.unmount()
  })

  it('COMPLETED 买家单（列表进入）：评价工作区 + 粘性栏再次购买', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({
        id: 'so-done', state: 'COMPLETED', listingTitle: '旧台灯', listingId: 'ls-again',
        orderNo: 'SH-D', seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' },
      }),
    ]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    trade.rateSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '评价提交失败', 500))
    trade.getListing.mockResolvedValue(listing({ id: 'ls-again', title: '旧台灯' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    vm.openOrderDetail(vm.visibleOrders[0] ?? {})
    await flushPromises()

    const ratingBlock = wrapper.find('.v2-sh-order__rating')
    const inputs = ratingBlock.findAll('.v2-sh-order__rating-input')
    expect(inputs).toHaveLength(4)
    await fill(inputs[0], '88')
    await fill(inputs[1], '86')
    await fill(inputs[2], '90')
    await fill(inputs[3], '85')
    await fill(ratingBlock.find('.v2-sh-order__rating-comment'), '很靠谱')
    await cardButton(ratingBlock, '提交评价').trigger('tap')
    await flushPromises()
    // 失败保留表单 + error 状态，用户可修正重试
    expect(vm.ratingStateOf('so-done')).toBe('error')
    expect(vm.ratingErrorOf('so-done')).toBe('评价提交失败')
    expect(ratingBlock.text()).toContain('评价失败：评价提交失败')

    // 粘性栏再次购买：拉原商品进下单视图
    await cardButton(wrapper.find('.v2-sh-order__detail-bar'), '再次购买').trigger('tap')
    await flushPromises()
    expect(trade.getListing).toHaveBeenCalledWith('ls-again', { skipCache: true })
    expect(vm.viewingListing?.title).toBe('旧台灯')
    wrapper.unmount()
  })
})

// ══════════════════════════════════════════════════════════════════════
// 守卫分支 + 错误码分支：每个写动作都有"本地拦截"和"服务端如实播报"两条路，
// 两条都要钉住——前者保证不发起必败请求，后者保证不把失败说成成功。
// ══════════════════════════════════════════════════════════════════════
describe('v2 二手交易页 · 守卫与错误码分支', () => {
  it('发现模板补面：搜索输入框 v-model / 双列瀑布右列卡片 / 订单状态筛选 chip / 订单卡点击进详情', async () => {
    trade.listListings.mockResolvedValue(page([
      listing({ id: 'ls-l', title: '左列商品' }),
      listing({ id: 'ls-r', title: '右列商品' }),
    ]))
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-f', state: 'PAID', listingTitle: '筛选单', seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' } }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { keyword: string; backToTabs: () => void }

    // 搜索输入框 v-model（首次渲染时未触发过 change 事件）
    await fill(wrapper.find('.v2-sh-order__search-input'), '自行')
    expect(vm.keyword).toBe('自行')

    // 双列瀑布：第二件落在右列，点右列卡片同样进商品视图
    const goods = wrapper.findAll('.v2-sh-order__goods')
    expect(goods).toHaveLength(2)
    await goods[1]!.trigger('tap')
    expect(vm.viewingListing?.title).toBe('右列商品')
    vm.backToTabs()
    await flushPromises()

    // 订单状态筛选 chip：点选把 state 参数下发服务端
    await byText(wrapper.findAll('.v2-sh-order__tab'), '我买的')!.trigger('tap')
    await flushPromises()
    vi.mocked(trade.listSecondhandOrders).mockClear()
    await byText(wrapper.findAll('.v2-sh-order__quick-chip'), '待发货')!.trigger('tap')
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      role: 'BUYER', state: 'PAID',
    }))

    // 订单卡商品行点击 → 进订单详情
    await wrapper.find('.v2-sh-order__order-goods').trigger('tap')
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.id).toBe('so-f')
    wrapper.unmount()
  })

  it('互动层本地守卫：无商品时不发请求；留言/删除/卖家概览失败各有归宿', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      toggleWant: () => Promise<void>
      favoriteListing: () => Promise<void>
      submitComment: () => Promise<void>
      loadMoreComments: () => Promise<void>
    }
    // tabs 态下 viewingListing 为空：想要/收藏/留言一律不发请求
    await vm.toggleWant()
    await vm.favoriteListing()
    await vm.submitComment()
    await vm.loadMoreComments()
    expect(trade.wantListing).not.toHaveBeenCalled()
    expect(content.addFavoriteItem).not.toHaveBeenCalled()
    expect(trade.createListingComment).not.toHaveBeenCalled()
    wrapper.unmount()

    // 想拉不到状态：不占位、不编造"0 人想要"
    trade.getWantState.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '想要状态查询失败', 500))
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1' }))
    const wantFail = await mountPage()
    const wantVm = wantFail.vm as unknown as ShVm & { wantStates: Record<string, unknown> }
    await flushPromises()
    expect(wantVm.wantStates['ls-1']).toBeUndefined()
    wantFail.unmount()

    // 留言首屏失败不打断主视图：空态 + 行内错误可重试
    trade.listListingComments.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '留言加载失败', 500))
    const cFail = await mountPage()
    const cFailVm = cFail.vm as unknown as ShVm & { commentsError: string }
    await flushPromises()
    expect(cFailVm.commentsError).toBe('留言加载失败')
    cFail.unmount()

    // 非本人留言不给删除入口；删除弹窗取消不发请求；删除失败如实播报
    trade.listListingComments.mockResolvedValue(page([
      { id: 'c-x', listingId: 'ls-1', author: { authorId: 'other-1', handle: '同学', verification: 'VERIFIED' }, body: '在吗', anonymous: false, createdAt: '2026-10-07T08:00:00Z' },
    ]))
    const delFail = await mountPage()
    const delVm = delFail.vm as unknown as ShVm & {
      removeComment: (c: Record<string, unknown>) => Promise<void>
      submitComment: () => Promise<void>
      commentDraft: string
    }
    await flushPromises()
    await delVm.removeComment(delVm.comments[0] ?? {})
    expect(trade.deleteListingComment).not.toHaveBeenCalled()
    taro.showModal.mockResolvedValue({ confirm: false })
    await delVm.removeComment({ id: 'c-mine', author: { authorId: 'me-1' } })
    expect(trade.deleteListingComment).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    trade.deleteListingComment.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '留言删除失败', 500))
    await delVm.removeComment({ id: 'c-mine', author: { authorId: 'me-1' } })
    await flushPromises()
    expect(trade.deleteListingComment).toHaveBeenCalledWith('c-mine', expect.anything())
    delFail.unmount()

    // 卖家概览拉不到：概览缺席，不编造成交数与评分
    trade.getSellerSummary.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '概览查询失败', 500))
    const sumFail = await mountPage()
    const sumVm = sumFail.vm as unknown as ShVm & { sellerSummary: unknown; sellerSummaryTextOf: () => string }
    await flushPromises()
    expect(sumVm.sellerSummary).toBeNull()
    expect(sumVm.sellerSummaryTextOf()).toBe('')
    sumFail.unmount()

    // 没有卖家快照：点卖家卡不跳转；编辑入口照常可用
    trade.getListing.mockResolvedValue(listing({ id: 'ls-no-seller', seller: undefined }))
    const noSeller = await mountPage()
    const noSellerVm = noSeller.vm as unknown as ShVm & {
      openSellerProfile: () => void
      editListing: (l: Record<string, unknown>) => void
    }
    await flushPromises()
    vi.mocked(taro.navigateTo).mockClear()
    noSellerVm.openSellerProfile()
    expect(taro.navigateTo).not.toHaveBeenCalled()
    noSellerVm.editListing({ id: 'ls-edit' })
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/listing-publish/index?listingId=ls-edit',
    })
    noSeller.unmount()
  })

  it('翻页守卫与游标加载失败：无游标直接返回；失败走行内可重试，不翻整页 error', async () => {
    trade.listListings.mockResolvedValue(page([listing()]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { loadMoreListings: () => Promise<void>; listingsCursor: string | null }
    expect(vm.listingsCursor).toBeNull()
    await vm.loadMoreListings()
    expect(trade.listListings).toHaveBeenCalledTimes(1)
    wrapper.unmount()

    trade.listListings.mockResolvedValueOnce(page([listing()], { nextCursor: 'c-1', hasMore: true }))
      .mockRejectedValueOnce(apiError('INTERNAL_ERROR', '加载更多失败', 500))
    const p2 = await mountPage()
    const vm2 = p2.vm as unknown as ShVm & {
      loadMoreListings: () => Promise<void>
      listingsError: string
      state: string
    }
    await vm2.loadMoreListings()
    await flushPromises()
    expect(vm2.listingsError).toBe('加载更多失败')
    expect(vm2.state).toBe('success')
    p2.unmount()

    // 订单/我的在售同构：无游标不请求；首屏失败才 error
    const p3 = await mountPage()
    const vm3 = p3.vm as unknown as ShVm & {
      loadMoreOrders: () => Promise<void>
      loadMoreMine: () => Promise<void>
      switchTab: (t: string) => Promise<void>
    }
    await vm3.switchTab('BUYER')
    await flushPromises()
    await vm3.loadMoreOrders()
    await vm3.loadMoreMine()
    expect(trade.listMyListings).not.toHaveBeenCalled()
    p3.unmount()

    trade.listMyListings.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '我的商品加载失败', 500))
    const p4 = await mountPage()
    const vm4 = p4.vm as unknown as ShVm & { switchTab: (t: string) => Promise<void> }
    await vm4.switchTab('MINE')
    await flushPromises()
    expect(vm4.state).toBe('error')
    expect(vm4.errorText).toBe('我的商品加载失败')
    p4.unmount()
  })

  it('订单首屏与游标失败；评价状态加载失败可重试', async () => {
    trade.listSecondhandOrders.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '订单加载失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { switchTab: (t: string) => Promise<void> }
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('订单加载失败')
    wrapper.unmount()

    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ state: 'COMPLETED' })], { nextCursor: 'oc-1', hasMore: true }))
    const p2 = await mountPage()
    const vm2 = p2.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      loadMoreOrders: () => Promise<void>
      ordersError: string
      state: string
    }
    await vm2.switchTab('BUYER')
    await flushPromises()
    trade.listSecondhandOrders.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '加载更多失败', 500))
    await vm2.loadMoreOrders()
    await flushPromises()
    expect(vm2.ordersError).toBe('加载更多失败')
    expect(vm2.state).toBe('success')
    p2.unmount()

    // 评价状态加载失败：卡片标 error 且带重试文案，不伪装"已评价"
    trade.listSecondhandOrderRatings.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '评价状态查询失败', 500))
    const p3 = await mountPage()
    const vm3 = p3.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      ratingStateOf: (id: string) => string
      ratingErrorOf: (id: string) => string
    }
    await vm3.switchTab('BUYER')
    await flushPromises()
    expect(vm3.ratingStateOf('so-1')).toBe('error')
    expect(vm3.ratingErrorOf('so-1')).toBe('评价状态查询失败')
    p3.unmount()
  })

  it('评价本地校验：维度越界 / 内容超长 都拦在客户端；非完成单不给提交', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-rate', state: 'COMPLETED' })]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      handleRate: (order: Record<string, unknown>) => Promise<void>
      ratingFormOf: (id: string) => { score: number; comment: string }
      ratingStateOf: (id: string) => string
      ratingErrorOf: (id: string) => string
    }
    await vm.switchTab('BUYER')
    await flushPromises()

    // 非 COMPLETED 单：直接返回，不发评价请求
    await vm.handleRate({ id: 'so-other', state: 'PAID' })
    expect(trade.rateSecondhandOrder).not.toHaveBeenCalled()

    // 评分越界（>100）——先补齐四维过必填闸（P1 修复后空值先拦）
    const form = vm.ratingFormOf('so-rate')
    form.score = 120
    form.communication = 90
    form.itemAccuracy = 90
    form.handoff = 90
    await vm.handleRate(vm.visibleOrders[0] ?? {})
    expect(vm.ratingStateOf('so-rate')).toBe('error')
    expect(vm.ratingErrorOf('so-rate')).toBe('评分必须是 0~100 的整数')
    expect(trade.rateSecondhandOrder).not.toHaveBeenCalled()

    // 内容超 500 字
    form.score = 90
    form.comment = '好'.repeat(501)
    await vm.handleRate(vm.visibleOrders[0] ?? {})
    expect(vm.ratingErrorOf('so-rate')).toBe('评价内容最多500字')
    expect(trade.rateSecondhandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('写动作错误码分支：每个失败码给专属文案，不拿通用话术糊过去', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1' }))
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-1', state: 'PAID' }))
    trade.requestSecondhandRefund.mockRejectedValue(apiError('REFUND_ALREADY_FINAL', '退款已办结'))
    trade.shipSecondhandOrder.mockRejectedValueOnce(apiError('TRADE_ALREADY_SHIPPED', '已发货'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      handleCreateOrder: () => Promise<void>
      handleRefund: (order: Record<string, unknown>) => Promise<void>
      handleShip: (order: Record<string, unknown>) => Promise<void>
      handleComplete: (order: Record<string, unknown>) => Promise<void>
      handleArbitration: (order: Record<string, unknown>) => Promise<void>
      handleCancel: (order: Record<string, unknown>) => Promise<void>
      handleConfirm: (order: Record<string, unknown>) => Promise<void>
      handlePay: (order: Record<string, unknown>) => Promise<void>
      arbFormOf: (id: string) => { description: string }
      pendingOrderId: string
    }
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vm.activeOrder?.state).toBe('PAID')
    const order = vm.activeOrder ?? {}

    await vm.handleRefund(order)
    await flushPromises()
    expect(vm.feedback).toBe('退款已办结，不能重复申请')
    await wrapper.get('[data-test="refund-failure-support"]').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/feedback/index?sourceType=SECONDHAND_ORDER&sourceId=so-1&category=PAYMENT&__lc=native',
    })

    const shipForm = vm.shipFormOf('so-1')
    shipForm.mode = 'EXPRESS'
    shipForm.trackingNo = 'SF1'
    await vm.handleShip(order)
    await flushPromises()
    expect(vm.feedback).toBe('该订单已发货，请勿重复操作')

    // 仲裁说明为空：本地拦截
    vm.arbFormOf('so-1').description = '   '
    await vm.handleArbitration(order)
    expect(trade.openSecondhandArbitration).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请填写仲裁说明')

    // 仲裁弹窗取消：不发请求
    vm.arbFormOf('so-1').description = '货不对板，与描述不符'
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleArbitration(order)
    expect(trade.openSecondhandArbitration).not.toHaveBeenCalled()

    // 仲裁发起失败：如实播报
    taro.showModal.mockResolvedValue({ confirm: true })
    trade.openSecondhandArbitration.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '仲裁发起失败', 500))
    await vm.handleArbitration(order)
    await flushPromises()
    expect(vm.feedback).toBe('仲裁发起失败')

    // 取消失败（非并发冲突）→ 通用失败文案
    trade.cancelSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '取消失败', 500))
    await vm.handleCancel(Object.assign({}, order, { state: 'AWAITING_PAYMENT' }))
    await flushPromises()
    expect(vm.feedback).toBe('取消失败')

    // 确认收货失败
    trade.confirmSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '确认收货失败', 500))
    await vm.handleConfirm(Object.assign({}, order, { state: 'SHIPPED' }))
    await flushPromises()
    expect(vm.feedback).toBe('确认收货失败')

    // 支付发起失败
    trade.paySecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '支付发起失败', 500))
    await vm.handlePay(order)
    await flushPromises()
    expect(vm.feedback).toBe('支付发起失败')

    // 完成放款失败（含并发已完成）
    trade.completeSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '完成放款失败', 500))
    await vm.handleComplete(order)
    await flushPromises()
    // errorTextOf 对 V2ApiError 透出契约信封 message，不吃本地 fallback：写动作失败要说清"服务端说了什么"
    expect(vm.feedback).toBe('完成放款失败')
    wrapper.unmount()
  })

  it('支付守卫与收银台：pending 期间不并发第二次支付；signType 不合法不伪造调起', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-pay', state: 'AWAITING_PAYMENT' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      handlePay: (order: Record<string, unknown>) => Promise<void>
      pendingOrderId: string
    }
    await vm.switchTab('BUYER')
    await flushPromises()

    // pending 态再点：直接返回，不并发第二个支付意图
    vm.pendingOrderId = 'so-pay'
    await vm.handlePay(vm.visibleOrders[0] ?? {})
    expect(trade.paySecondhandOrder).not.toHaveBeenCalled()
    vm.pendingOrderId = ''

    // signType 不在契约枚举内 → 不伪造调起，保持"意图已创建"
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({
      bizId: 'so-pay',
      gatewayParams: { timeStamp: '1', nonceStr: 'n', package: 'p', signType: 'MD2', paySign: 's' },
    }))
    await vm.handlePay(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.feedback).toContain('支付意图已创建')

    // 收银台调起被用户取消/失败：如实播报，不假装已支付
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({
      bizId: 'so-pay',
      gatewayParams: { timeStamp: '1', nonceStr: 'n', package: 'p', signType: 'RSA', paySign: 's' },
    }))
    taro.requestPayment.mockRejectedValueOnce(new Error('requestPayment:fail cancel'))
    await vm.handlePay(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('支付未完成')
    wrapper.unmount()
  })

  it('下单守卫与二次校验：pending 拦截 / 拉新价后已售出如实文案 / 自取地点与 remark 去空白', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      handleCreateOrder: () => Promise<void>
      pendingOrderId: string
      pickupAddress: string
      remark: string
    }
    await flushPromises()

    // pending 态再点下单：直接返回
    vm.pendingOrderId = 'create'
    await vm.handleCreateOrder()
    expect(trade.createSecondhandOrder).not.toHaveBeenCalled()
    vm.pendingOrderId = ''

    // 下单失败（非 CONFLICT）：通用失败文案
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1' }))
    trade.createSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '下单失败', 500))
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vm.feedback).toBe('下单失败')

    // 自取地点/ remark 前后空白不进契约体
    vm.pickupAddress = '  宿舍区5栋  '
    vm.remark = '  晚八点取  '
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-2', state: 'AWAITING_PAYMENT' }))
    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).toHaveBeenLastCalledWith(expect.objectContaining({
      listingId: 'ls-1', amountMinor: 25800, currency: 'CNY',
      pickupAddress: '宿舍区5栋', remark: '晚八点取',
    }), expect.anything())

    // 下单会重拉商品价：拉回来发现已售出 → 专属文案，不发下单请求。
    // 必须放在最后验：二次校验会把 SOLD 快照写回 viewingListing，本地守卫随后直接短路，
    // 会污染上面"下单失败/去空白"两条分支的输入。
    const created = vi.mocked(trade.createSecondhandOrder).mock.calls.length
    trade.getListing.mockResolvedValueOnce(listing({ id: 'ls-1', state: 'SOLD' }))
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vi.mocked(trade.createSecondhandOrder).mock.calls.length).toBe(created)
    expect(vm.feedback).toContain('不能下单')
    wrapper.unmount()
  })

  it('详情回落守卫与返回刷新：openOrderListing 在 loading 态返回；useDidShow 原位刷新商品与订单', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'so-1' } } })
    trade.getListing.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '商品不存在', 404))
    trade.getSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-1', state: 'PAID', listingId: 'ls-1', listingTitle: '台灯' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      state: string
      openOrderListing: (order: Record<string, unknown>) => Promise<void>
      load: () => Promise<void>
    }
    expect(vm.view).toBe('listing')

    // loading 态：openOrderListing 直接返回，不发起商品查询
    const callsBefore = trade.getListing.mock.calls.length
    vm.state = 'loading'
    await vm.openOrderListing(vm.activeOrder ?? {})
    expect(trade.getListing.mock.calls.length).toBe(callsBefore)
    vm.state = 'success'

    // 订单详情原位刷新：返回页面拿到服务端最新状态
    trade.getSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-1', state: 'SHIPPED', listingTitle: '台灯' }))
    await vm.load()
    await flushPromises()
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.state).toBe('SHIPPED')

    // 刷新失败保留本地视图（不踢用户回列表）
    trade.getSecondhandOrder.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '回读失败', 500))
    await vm.load()
    await flushPromises()
    expect(vm.view).toBe('listing')
    expect(vm.activeOrder?.state).toBe('SHIPPED')
    wrapper.unmount()

    // 商品视图原位刷新
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', title: '旧标题' }))
    const p2 = await mountPage()
    const vm2 = p2.vm as unknown as ShVm & { load: () => Promise<void> }
    await flushPromises()
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', title: '新标题' }))
    await vm2.load()
    await flushPromises()
    expect(vm2.viewingListing?.title).toBe('新标题')
    expect(vm2.view).toBe('listing')
    p2.unmount()
  })

  it('封面/图集/复制守卫：取链失败按无图降级；无图不调起预览；未填单号不复制', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-c', state: 'PAID', coverMediaId: 'm-bad' }),
    ]))
    content.getMediaDownloadUrl.mockRejectedValueOnce(apiError('RESOURCE_NOT_FOUND', '媒体不存在', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      orderCoverUrlOf: (order: Record<string, unknown>) => string
      previewListingMedia: (index: number) => void
      copyOrderNo: (order: Record<string, unknown>) => Promise<void>
    }
    await vm.switchTab('BUYER')
    await flushPromises()
    // 封面取链失败 → 空串（模板回落灰底占位），不悬挂 loading 图
    expect(vm.orderCoverUrlOf(vm.visibleOrders[0] ?? {})).toBe('')
    vm.previewListingMedia(0)
    expect(taro.previewImage).not.toHaveBeenCalled()
    await vm.copyOrderNo(vm.visibleOrders[0] ?? {})
    expect(taro.setClipboardData).not.toHaveBeenCalled()

    // 复制失败给可执行指引（不是干巴巴一句"复制失败"）
    // 第二个页面实例要自己给列表数据：fixture 不跨用例保留，且这个 fixture 才带 orderNo
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-c', state: 'PAID', orderNo: 'SH-C' }),
    ]))
    const p2 = await mountPage()
    const vm2 = p2.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      copyOrderNo: (order: Record<string, unknown>) => Promise<void>
    }
    await vm2.switchTab('BUYER')
    await flushPromises()
    taro.setClipboardData.mockRejectedValueOnce(new Error('denied'))
    await vm2.copyOrderNo(vm2.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({
      title: '复制失败；请长按选择文本后复制',
      icon: 'none',
    })
    wrapper.unmount()
    p2.unmount()
  })

  it('私信守卫：对方快照脱敏不建会话；建会话失败如实 toast；无卖家不建会话', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({
        id: 'so-masked', state: 'PAID', listingTitle: '台灯',
        seller: { authorId: 's-0', handle: '匿名卖家', verification: 'VERIFIED', masked: true },
      }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      contactOrderPeer: (order: Record<string, unknown>) => Promise<void>
    }
    await vm.switchTab('BUYER')
    await flushPromises()

    // 快照脱敏：counterpartyId 空串 → 不发 DM 请求
    expect(vm.counterpartyId(vm.visibleOrders[0] ?? {})).toBe('')
    await vm.contactOrderPeer(vm.visibleOrders[0] ?? {})
    expect(content.createDmConversation).not.toHaveBeenCalled()
    wrapper.unmount()

    // 建会话失败：如实 toast 播报
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-dm', state: 'PAID', listingTitle: '风扇', seller: { authorId: 's-3', handle: '卖家三', verification: 'VERIFIED' } }),
    ]))
    const p2 = await mountPage()
    const vm2 = p2.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      contactOrderPeer: (order: Record<string, unknown>) => Promise<void>
    }
    await vm2.switchTab('BUYER')
    await flushPromises()
    content.createDmConversation.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '私信会话创建失败', 500))
    await vm2.contactOrderPeer(vm2.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalled()
    p2.unmount()

    // 商品视图无卖家快照：不建会话（先清掉上一步失败留下的调用记录）
    vi.mocked(content.createDmConversation).mockClear()
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', seller: undefined }))
    const p3 = await mountPage()
    await flushPromises()
    await (p3.vm as unknown as { contactListingSeller: () => Promise<void> }).contactListingSeller()
    expect(content.createDmConversation).not.toHaveBeenCalled()
    p3.unmount()
  })

  it('价格筛选：非法输入就地拦截并提示（元→分口径同发布页）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      applyPriceFilter: () => void
      priceFilterMinorOf: (input: string) => number | null
    }
    vi.mocked(trade.listListings).mockClear()

    // 非数字：NaN 语义，不发请求
    await fill(wrapper.findAll('.v2-sh-order__price-input')[1], 'abc')
    vm.applyPriceFilter()
    await flushPromises()
    expect(trade.listListings).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '价格格式不正确（最多两位小数）', icon: 'none' })

    // 空串表示不筛；两位小数按整分处理；三位小数非法
    expect(vm.priceFilterMinorOf('')).toBeNull()
    expect(vm.priceFilterMinorOf('10.999')).toBe(Number.NaN)
    expect(vm.priceFilterMinorOf('0.05')).toBe(5)
    expect(vm.priceFilterMinorOf('12.5')).toBe(1250)

    // 最低价高于最高价：就地拦截
    await fill(wrapper.findAll('.v2-sh-order__price-input')[0], '100')
    await fill(wrapper.findAll('.v2-sh-order__price-input')[1], '10')
    vm.applyPriceFilter()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '最低价不能高于最高价', icon: 'none' })
    expect(trade.listListings).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('状态文案与价签辅助：未知状态原样展示、同页价签统一、退款金额行只在有事实时出现', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      orderStateTextOf: (order: Record<string, unknown>) => string
      orderStateToneOf: (state: string) => string
      orderStateHintOf: (state: string) => string
      refundAmountTextOf: (order: Record<string, unknown>) => string
      priceYuanMinorOf: (minor: number) => string
      priceYuanOf: (listing: Record<string, unknown>) => string
      priceText: (minor: number) => string
      imageCountOf: (listing: Record<string, unknown>) => number
      viewCountTextOf: (listing: Record<string, unknown>) => string
      sellerVerified: (listing: Record<string, unknown>) => boolean
      wantWantedOf: (listing: Record<string, unknown>) => boolean
      wantCountTextOfListing: (listing: Record<string, unknown>) => string
      relativeTimeOf: (iso?: string) => string
      visibleOrders: unknown[]
    }
    // DISCOVER 态 visibleOrders 为空（订单列表只在买卖 tab 出现）
    expect(vm.visibleOrders).toHaveLength(0)

    // 未知状态：原样展示契约值，不发明中文名
    expect(vm.orderStateTextOf({ state: 'WEIRD_STATE' })).toBe('WEIRD_STATE')
    expect(vm.orderStateToneOf('WEIRD_STATE')).toBe('neutral')
    expect(vm.orderStateHintOf('WEIRD_STATE')).toBe('')
    expect(vm.orderStateTextOf({ state: 'REFUND_REQUESTED' })).toBe('退款处理中')
    expect(vm.orderStateTextOf({ state: 'AWAITING_PAYMENT' })).toBe('待付款')
    expect(vm.orderStateTextOf({ state: 'PAID' })).toBe('已付款，待发货')
    expect(vm.orderStateTextOf({ state: 'CONFIRMED' })).toBe('已确认，待放款')
    expect(vm.orderStateTextOf({ state: 'SHIPPED', deliveryMode: 'CAMPUS_PICKUP' })).toBe('等待见面交易')
    expect(vm.orderStateTextOf({ state: 'REFUNDED' })).toBe('交易关闭，有退款')

    // 退款金额行：0 / 缺失都不出现
    expect(vm.refundAmountTextOf({ refundAmountMinor: 0 })).toBe('')
    expect(vm.refundAmountTextOf({})).toBe('')
    expect(vm.refundAmountTextOf({ refundAmountMinor: 25800 })).toContain('¥258退款已从担保账户退回')

    // 价签：整数元省略小数；非整分按两位小数展示，同页不混用两种格式
    expect(vm.priceYuanMinorOf(25800)).toBe('258')
    expect(vm.priceYuanMinorOf(25850)).toBe('258.50')
    expect(vm.priceYuanOf({ priceAmountMinor: 25800 })).toBe('258')
    expect(vm.priceText(25800)).toBe('¥258')

    // 图集数量 / 浏览量 / 认证徽标 / 想要计数：缺失即隐藏
    expect(vm.imageCountOf({})).toBe(0)
    expect(vm.imageCountOf({ mediaIds: ['a', 'b'] })).toBe(2)
    expect(vm.viewCountTextOf({})).toBe('')
    expect(vm.viewCountTextOf({ viewCount: 0 })).toBe('')
    expect(vm.viewCountTextOf({ viewCount: 12 })).toBe('12浏览')
    expect(vm.sellerVerified({ seller: { verification: 'VERIFIED' } })).toBe(true)
    expect(vm.sellerVerified({ seller: { verification: 'PENDING' } })).toBe(false)
    expect(vm.wantWantedOf({ id: 'ls-x' })).toBe(false)
    expect(vm.wantCountTextOfListing({ id: 'ls-x', wantCount: 0 })).toBe('')
    expect(vm.wantCountTextOfListing({ id: 'ls-x', wantCount: 3 })).toBe('3人想要')
    expect(vm.relativeTimeOf(undefined)).toBe('')
    expect(typeof vm.relativeTimeOf('2026-09-18T08:00:00Z')).toBe('string')
    wrapper.unmount()
  })

  it('下架守卫：pending 期间重复点击被拦；下架失败如实播报且不回写状态', async () => {
    trade.listMyListings.mockResolvedValue(page([listing({ id: 'ls-d', state: 'ON_SALE' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      switchTab: (t: string) => Promise<void>
      handleDelist: (listing: Record<string, unknown>) => Promise<void>
      pendingListingId: string
    }
    await vm.switchTab('MINE')
    await flushPromises()

    vm.pendingListingId = 'ls-d'
    await vm.handleDelist(vm.mineListings[0] ?? {})
    expect(trade.removeSecondhandListing).not.toHaveBeenCalled()
    vm.pendingListingId = ''

    trade.removeSecondhandListing.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '下架失败', 500))
    await vm.handleDelist(vm.mineListings[0] ?? {})
    await flushPromises()
    expect(vm.listingFeedback).toBe('下架失败')
    expect(vm.mineListings[0]?.state).toBe('ON_SALE')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 商品视图模板交互（DOM 驱动）', () => {
  it('图集预览/留言删除与翻页/留言失败重试/自取地点填写与地址簿回填/返回列表', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({
      id: 'ls-1', title: '二手自行车', mediaIds: ['m-1', 'm-2'],
      tradeLocation: '一食堂门口', description: '毕业转手，九成新', category: '数码电子',
    }))
    trade.listListingComments
      .mockResolvedValueOnce(page([
        { id: 'c-1', listingId: 'ls-1', author: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' }, body: '还能便宜吗', anonymous: false, createdAt: '2026-10-07T08:00:00Z' },
        { id: 'c-2', listingId: 'ls-1', author: { authorId: 'o-1', handle: '同学', verification: 'VERIFIED' }, body: '同城可自提吗', anonymous: false, createdAt: '2026-10-07T09:00:00Z' },
      ], { nextCursor: 'cc-1', hasMore: true }))
      .mockResolvedValueOnce(page([
        { id: 'c-3', listingId: 'ls-1', author: { authorId: 'o-2', handle: '同学乙', verification: 'VERIFIED' }, body: '还在吗', anonymous: false, createdAt: '2026-10-07T10:00:00Z' },
      ]))
    trade.createListingComment.mockResolvedValue({
      id: 'c-4', listingId: 'ls-1', author: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      body: '可以自提', anonymous: false, createdAt: '2026-10-08T00:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      comments: { id: string; body: string }[]
      commentDraft: string
      viewingMediaUrls: string[]
      pickupAddress: string
      remark: string
      loadMoreComments: () => Promise<void>
    }
    await flushPromises()
    await flushPromises()
    expect(vm.viewingMediaUrls).toHaveLength(2)
    expect(vm.comments).toHaveLength(2)

    // 图集点击全屏预览（current 取当前轮播下标）
    await wrapper.find('.v2-sh-order__gallery-image').trigger('tap')
    await flushPromises()
    expect(taro.previewImage).toHaveBeenCalledWith(expect.objectContaining({
      current: 'https://cdn.example.test/media-1.jpg',
      urls: ['https://cdn.example.test/media-1.jpg', 'https://cdn.example.test/media-1.jpg'],
    }))

    // 留言翻页（"更多留言"是 view 不是 button，需按文案寻址）
    await viewByText(wrapper, '更多留言')!.trigger('tap')
    await flushPromises()
    expect(vm.comments).toHaveLength(3)
    expect(vm.commentDraft).toBe('')

    // 发表留言：写草稿 → 发送（template 里的 v-model + @tap）
    await fill(wrapper.find('.v2-sh-order__comment-input'), '  可以自提  ')
    await cardButton(wrapper.find('.v2-sh-order__card'), '发送').trigger('tap')
    await flushPromises()
    expect(trade.createListingComment).toHaveBeenCalledWith('ls-1', { body: '可以自提', anonymous: false }, expect.anything())
    expect(vm.commentDraft).toBe('')
    expect(vm.comments[vm.comments.length - 1]?.body).toBe('可以自提')

    // 本人留言删除（第一条 c-1 与刚发的 c-4 都是本人；非本人没有删除入口）
    expect(wrapper.findAll('.v2-sh-order__comment-del')).toHaveLength(2)
    await wrapper.findAll('.v2-sh-order__comment-del')[1]!.trigger('tap')
    await flushPromises()
    expect(trade.deleteListingComment).toHaveBeenCalledWith('c-4', expect.anything())
    expect(vm.comments).toHaveLength(3)

    // 自取地点：先"填入"卖家交易地点，再手工改写；地址簿面板可打开并可关闭
    await wrapper.find('.v2-sh-order__addr-use-btn').trigger('tap')
    expect(vm.pickupAddress).toBe('一食堂门口')
    const picker = wrapper.findComponent(FeigeAddressPicker)
    expect(picker.props('visible')).toBe(false)
    await wrapper.find('.v2-sh-order__addr-btn').trigger('tap')
    expect(picker.props('visible')).toBe(true)
    picker.vm.$emit('close')
    // 内联 @close 处理器改的是 ref：props 要等一次再渲染才反映出来
    await wrapper.vm.$nextTick()
    expect(picker.props('visible')).toBe(false)
    await fill(wrapper.find('.v2-sh-order__input--addr'), '宿舍区5栋驿站')
    expect(vm.pickupAddress).toBe('宿舍区5栋驿站')

    // 给卖家留言
    await fill(wrapper.findAll('.v2-sh-order__checkout .v2-sh-order__input')[1], '晚八点取')
    expect(vm.remark).toBe('晚八点取')

    // 地址簿选中回填：带门牌号拼成"点位 门牌"，并自动收起面板
    picker.vm.$emit('select', {
      id: 'a-1', pointName: '宿舍区5栋', doorDetail: '菜鸟驿站', contactName: '我',
      phoneMasked: '138****0000', isDefault: true,
    })
    expect(vm.pickupAddress).toBe('宿舍区5栋 菜鸟驿站')
    expect(picker.props('visible')).toBe(false)
    wrapper.unmount()
  })

  it('地址簿选中无门牌号：只回填点位名（不拼出多余空格）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { pickupAddress: string }
    await flushPromises()
    wrapper.findComponent(FeigeAddressPicker).vm.$emit('select', {
      id: 'a-2', pointName: '一食堂门口', contactName: '我', phoneMasked: '138****0000', isDefault: false,
    })
    expect(vm.pickupAddress).toBe('一食堂门口')
    wrapper.unmount()
  })

  it('留言区失败与删除失败：行内报错可重试、删除失败也如实 toast', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing({ id: 'ls-1', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' } }))
    trade.listListingComments.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '留言加载失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { commentsError: string; comments: unknown[] }
    await flushPromises()
    expect(vm.commentsError).toBe('留言加载失败')

    // 行内重试按钮
    trade.listListingComments.mockResolvedValueOnce(page([]))
    await wrapper.find('.v2-sh-order__more--error').trigger('tap')
    await flushPromises()
    expect(trade.listListingComments).toHaveBeenCalledTimes(2)

    // 发表失败 → toast 播报（不假装发出去）
    vm.commentDraft = '在吗'
    trade.createListingComment.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '留言发表失败', 500))
    await vm.submitComment()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 订单卡模板交互（BUYER）', () => {
  it('待支付卡：去支付 + 取消订单；已发货卡：确认收货；已支付卡：选理由填说明再申请退款；联系对方', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({
        id: 'so-await', state: 'AWAITING_PAYMENT', orderNo: 'SH-A', listingTitle: '山地车',
        seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' },
      }),
      shOrder({
        id: 'so-shipped', state: 'SHIPPED', listingTitle: '台灯', trackingNo: 'SF1',
        seller: { authorId: 's-8', handle: '卖家八', verification: 'VERIFIED' },
      }),
      shOrder({
        id: 'so-paid', state: 'PAID', listingTitle: '风扇',
        seller: { authorId: 's-7', handle: '卖家七', verification: 'VERIFIED' },
      }),
    ]))
    trade.paySecondhandOrder.mockResolvedValue(paymentIntent({
      bizId: 'so-await', status: 'PAYING', channel: 'WECHAT',
      gatewayParams: { timeStamp: '1758000000', nonceStr: 'nonce-1', package: 'prepay_id=wx-await', signType: 'RSA', paySign: 'sig-1' },
    }))
    money.getPayment.mockResolvedValue(paymentIntent({
      bizId: 'so-await', status: 'PAYING', channel: 'WECHAT',
      gatewayParams: { timeStamp: '1758000000', nonceStr: 'nonce-1', package: 'prepay_id=wx-await', signType: 'RSA', paySign: 'sig-1' },
    }))
    taro.requestPayment.mockResolvedValue(undefined)
    // 回写必须带全 card 渲染所需字段：replaceOrder 会用服务端返回整单替换本地，
    // 少了 listingTitle/seller 快照，卡片标题会从"山地车"掉回"商品信息"。
    trade.getSecondhandOrder.mockResolvedValueOnce(shOrder({
      id: 'so-await', state: 'AWAITING_PAYMENT', listingTitle: '山地车',
      seller: { authorId: 's-9', handle: '卖家九', verification: 'VERIFIED' },
    }))
    trade.cancelSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-await', state: 'CLOSED' }))
    trade.confirmSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-shipped', state: 'CONFIRMED' }))
    // 写动作的返回单同样要带全卡面字段（replaceOrder 会整单替换本地数据）
    trade.requestSecondhandRefund.mockResolvedValue(shOrder({
      id: 'so-paid', state: 'REFUND_REQUESTED', listingTitle: '风扇',
      seller: { authorId: 's-7', handle: '卖家七', verification: 'VERIFIED' },
    }))
    content.createDmConversation.mockResolvedValue({ id: 'dm-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    expect(vm.visibleOrders).toHaveLength(3)

    // 待支付卡：去支付（下单意图 + 回读订单，不假装已支付）
    await cardButton(orderCard(wrapper, '山地车'), '去支付').trigger('tap')
    await flushPromises()
    expect(trade.paySecondhandOrder).toHaveBeenCalledWith('so-await', expect.anything())
    expect(vm.feedback).toContain('结果以服务端订单状态为准')

    // 待支付卡：取消订单（二次确认默认通过，model 里 showModal 已 resolve true）
    await cardButton(orderCard(wrapper, '山地车'), '取消订单').trigger('tap')
    await flushPromises()
    expect(trade.cancelSecondhandOrder).toHaveBeenCalledWith('so-await', expect.anything())

    // 已发货卡：确认收货（不直接放款）
    await cardButton(orderCard(wrapper, '台灯'), '确认收货').trigger('tap')
    await flushPromises()
    expect(trade.confirmSecondhandOrder).toHaveBeenCalledWith('so-shipped', expect.anything())
    expect(vm.feedback).toBe('已确认收货')

    // 已支付卡：选退款理由 chip + 填补充说明 + 申请退款
    // REFUND_REASONS[1] = DAMAGED（货物受损），与下方补充说明语义一致
    const paidCard = orderCard(wrapper, '风扇')
    await paidCard.findAll('.v2-sh-order__option')[1]!.trigger('tap')
    await fill(paidCard.find('.v2-sh-order__input'), '包装破了')
    await cardButton(paidCard, '申请退款').trigger('tap')
    await flushPromises()
    expect(trade.requestSecondhandRefund).toHaveBeenCalledWith('so-paid', expect.objectContaining({
      refundAmountMinor: 25800,
      currency: 'CNY',
      reason: 'DAMAGED',
      detail: '包装破了',
    }), expect.anything())

    // 联系对方：买卖沟通走 DM（source=ORDER）
    await cardButton(orderCard(wrapper, '风扇'), '联系对方').trigger('tap')
    await flushPromises()
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-7', source: 'ORDER', listingId: 'ls-1' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=dm-1&listingId=ls-1&orderId=so-paid' })
    wrapper.unmount()
  })

  it('完成买家卡：评分输入 + 提交评价；举证卡：选图/说明/提交全部走模板', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-rate', state: 'COMPLETED', listingTitle: '吉他', seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' } }),
      shOrder({
        id: 'so-case', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1',
        listingTitle: '电子琴', seller: { authorId: 's-2', handle: '卖家贰', verification: 'VERIFIED' },
      }),
    ]))
    trade.listSecondhandOrderRatings.mockResolvedValue([])
    trade.rateSecondhandOrder.mockResolvedValue({ id: 'rating-1', side: 'BUYER', score: 90 })
    media.uploadMediaFile.mockResolvedValue({ id: 'media-9', mimeType: 'image/png' })
    trade.submitSecondhandArbitrationEvidence.mockResolvedValue(
      shOrder({ id: 'so-case', arbitrationState: 'OPEN', arbitrationCaseId: 'case-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    // 评价表单：四个维度输入框 + 评价 textarea + 提交
    const ratingCard = orderCard(wrapper, '吉他')
    const ratingInputs = ratingCard.findAll('.v2-sh-order__rating-input')
    expect(ratingInputs).toHaveLength(4)
    await fill(ratingInputs[0], '90')
    await fill(ratingInputs[1], '80')
    await fill(ratingInputs[2], '85')
    await fill(ratingInputs[3], '95')
    await fill(ratingCard.find('.v2-sh-order__rating-comment'), '沟通顺畅')
    await cardButton(ratingCard, '提交评价').trigger('tap')
    await flushPromises()
    expect(trade.rateSecondhandOrder).toHaveBeenCalledWith('so-rate', expect.objectContaining({
      score: 90, communication: 80, itemAccuracy: 85, handoff: 95, comment: '沟通顺畅',
    }), expect.anything())
    // ratingStateOf 内部已按当前 tab 拼 side 后缀，调用方只传订单 id
    expect(vm.ratingStateOf('so-rate')).toBe('success')
    expect(wrapper.text()).toContain('已评价')

    // 举证卡：选图 → 上传 → 写说明 → 提交
    const caseCard = orderCard(wrapper, '电子琴')
    taro.chooseMedia.mockImplementation((options?: { success?: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      options?.success?.({ tempFiles: [{ tempFilePath: '/tmp/ev.png' }] })
    })
    await cardButton(caseCard, '选择证据图片').trigger('tap')
    await flushPromises()
    expect(media.uploadMediaFile).toHaveBeenCalledWith({ filePath: '/tmp/ev.png', purpose: 'CONTENT_IMAGE' })
    expect(vm.evidenceFormOf('so-case').fileReference).toBe('media-9')

    await fill(caseCard.find('.v2-sh-order__input'), '包装破损照片')
    await cardButton(caseCard, '提交证据').trigger('tap')
    await flushPromises()
    expect(trade.submitSecondhandArbitrationEvidence).toHaveBeenCalledWith('so-case', 'case-1', {
      fileReference: 'media-9',
      description: '包装破损照片',
    }, expect.anything())
    expect(vm.feedback).toBe('证据已提交')
    wrapper.unmount()
  })

  it('举证选图被取消（fail 回调）：表单如实记"未选择图片"，不留半个上传', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-x', state: 'REFUND_REQUESTED', arbitrationState: 'OPEN', arbitrationCaseId: 'case-x', listingTitle: '台灯' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()

    taro.chooseMedia.mockImplementation((options?: { fail?: () => void }) => { options?.fail?.() })
    await vm.chooseEvidence(vm.visibleOrders[0] ?? {})
    expect(media.uploadMediaFile).not.toHaveBeenCalled()
    expect(vm.evidenceFormOf('so-x').error).toBe('未选择图片')

    // 上传中再点选图：本地守卫拦住，不并发两个上传
    vm.evidenceFormOf('so-x').uploading = true
    vm.chooseEvidence(vm.visibleOrders[0] ?? {})
    expect(taro.chooseMedia).toHaveBeenCalledTimes(1)
    expect(vm.evidenceFormOf('so-x').error).toBe('未选择图片')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 卖家订单卡模板交互（SELLER）', () => {
  it('已支付卡：自取提示/快递运单号输入/发货留言；确认放款；已立案退货单可登记退货', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-pay', state: 'PAID', listingTitle: '风扇', pickupAddress: '宿舍区5栋', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' } }),
      shOrder({
        id: 'so-back', state: 'CONFIRMED', listingTitle: '吉他', escrowReleased: false,
        arbitrationState: 'OPEN', arbitrationCaseId: 'case-9',
        seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      }),
    ]))
    trade.shipSecondhandOrder.mockResolvedValue(
      shOrder({ id: 'so-pay', state: 'SHIPPED', deliveryMode: 'EXPRESS', trackingNo: 'SF1' }))
    trade.completeSecondhandOrder.mockResolvedValue(
      shOrder({ id: 'so-back', state: 'COMPLETED', escrowReleased: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      backToTabs: () => void
      canReturnGoods: (order: Record<string, unknown>) => boolean
      handleReturnGoods: (order: Record<string, unknown>) => Promise<void>
    }
    // 先灌 userId：契约身份来自 identity.me（myUserId 决定卖家本人裁决）
    await vm.openListing(listing({ id: 'ls-any', seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' } }))
    await flushPromises()
    vm.backToTabs()
    await vm.switchTab('SELLER')
    await flushPromises()
    expect(vm.mineListings).toBeDefined()

    const shipCard = orderCard(wrapper, '风扇')
    // 默认校内自取 + 买家自取地点：提示回显，不给运单号输入框
    expect(shipCard.text()).toContain('买家自取地点：宿舍区5栋')
    expect(shipCard.findAll('.v2-sh-order__input')).toHaveLength(1)

    // 切"快递"：运单号输入框出现（必填）
    await shipCard.findAll('.v2-sh-order__option')[1]!.trigger('tap')
    const shipInputs = shipCard.findAll('.v2-sh-order__input')
    expect(shipInputs).toHaveLength(2)
    await fill(shipInputs[0], 'SF1')
    await fill(shipInputs[1], '放门卫了')
    await cardButton(shipCard, '确认发货').trigger('tap')
    await flushPromises()
    expect(trade.shipSecondhandOrder).toHaveBeenCalledWith('so-pay', {
      deliveryMode: 'EXPRESS', trackingNo: 'SF1', note: '放门卫了',
    }, expect.anything())

    // 已立案未放行：登记已收到退货（缺任一条件都不给按钮）。
    // 必须放在"完成放款"之前断言：放款返回单不带卖家/仲裁快照，replaceOrder 会把它们换掉。
    expect(vm.canReturnGoods(vm.visibleOrders[1] ?? {})).toBe(true)
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleReturnGoods(vm.visibleOrders[1] ?? {})
    expect(trade.returnSecondhandGoods).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    // 走模板 @tap 句柄（行 384）覆盖 DOM 事件面，而非直调 vm.handleReturnGoods
    await cardButton(orderCard(wrapper, '吉他'), '登记已收到退货').trigger('tap')
    await flushPromises()
    expect(trade.returnSecondhandGoods).toHaveBeenCalledWith('so-back', expect.anything())
    expect(vm.feedback).toBe('已登记退货，等待管理员执行退款裁决')

    // 托管单：完成放款（二次确认由 showModal 默认通过）
    await cardButton(orderCard(wrapper, '吉他'), '完成放款').trigger('tap')
    await flushPromises()
    expect(trade.completeSecondhandOrder).toHaveBeenCalledWith('so-back', expect.anything())
    expect(vm.feedback).toBe('订单已完成，担保已放款')
    wrapper.unmount()
  })

  it('放款/登记退货撞上并发状态码：已放款 TRADE_ALREADY_COMPLETED 与登记失败分别如实播报', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-done', state: 'CONFIRMED', listingTitle: '吉他', escrowReleased: false, seller: { authorId: 'me-1', handle: '我' } }),
    ]))
    trade.completeSecondhandOrder.mockRejectedValue(apiError('TRADE_ALREADY_COMPLETED', '已完成'))
    trade.returnSecondhandGoods.mockRejectedValue(apiError('INTERNAL_ERROR', '登记失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { handleReturnGoods: (order: Record<string, unknown>) => Promise<void> }
    await vm.openListing(listing({ id: 'ls-any', seller: { authorId: 'me-1', handle: '我' } }))
    await flushPromises()
    vm.backToTabs()
    await vm.switchTab('SELLER')
    await flushPromises()

    await vm.handleComplete(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('该订单已完成，请勿重复操作')

    await vm.handleReturnGoods(Object.assign(vm.visibleOrders[0] ?? {}, { arbitrationState: 'OPEN' }))
    await flushPromises()
    // errorTextOf 透出契约信封 message：写动作失败要说清"服务端说了什么"，不套固定话术
    expect(vm.feedback).toBe('登记失败')
    wrapper.unmount()
  })
})

describe('v2 二手交易页 · 剩余覆盖率补测（模板事件面 / catch 分支 / 原位刷新 / 触底）', () => {
  it('仲裁表单模板交互（DOM）：选 claimType 芯片 + 填说明 + 点发起仲裁，走 @tap 句柄', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-arb', state: 'SHIPPED', listingTitle: '相机', arbitrationState: 'NONE', seller: { authorId: 's-1', handle: '对方' } }),
    ]))
    trade.openSecondhandArbitration.mockResolvedValue(shOrder({ id: 'so-arb', state: 'SHIPPED', arbitrationState: 'OPEN' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    const card = orderCard(wrapper, '相机')
    // claimType 芯片（行 395 内联 @tap="arbFormOf(order.id).claimType = claim.value"）
    const splitChip = byText(card.findAll('.v2-sh-order__option'), '各退一半')
    expect(splitChip).toBeDefined()
    await splitChip!.trigger('tap')
    await flushPromises()
    expect(vm.arbFormOf('so-arb').claimType).toBe('SPLIT')
    // 说明输入框（行 398 v-model）
    const desc = card.find('input[placeholder="仲裁说明（必填）"]')
    await fill(desc, '货不对板，与描述不符')
    expect(vm.arbFormOf('so-arb').description).toBe('货不对板，与描述不符')
    // 发起仲裁按钮（行 399 @tap）
    await cardButton(card, '发起仲裁').trigger('tap')
    await flushPromises()
    expect(trade.openSecondhandArbitration).toHaveBeenCalledWith('so-arb', expect.objectContaining({ claimType: 'SPLIT', description: '货不对板，与描述不符' }), expect.anything())
    expect(vm.feedback).toBe('仲裁申请已受理')
    wrapper.unmount()
  })

  it('想要写动作拒绝：如实 toast（行 1099 catch），不静默吞掉', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.getWantState.mockResolvedValue({ listingId: 'ls-1', wanted: false, wantCount: 7 })
    trade.wantListing.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '想要操作失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { toggleWant: () => Promise<void> }
    await flushPromises()
    await vm.toggleWant()
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '想要操作失败' }))
    wrapper.unmount()
  })

  it('openOrderDetail 加载本人身份失败时诚实回落空串（行 1144 catch），不抛错卡死详情', async () => {
    // 组件内 import { me as fetchCurrentUser } —— 身份接口就是 identity.me
    identity.me.mockRejectedValue(apiError('INTERNAL_ERROR', '获取身份失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & { openOrderDetail: (o: Record<string, unknown>) => void }
    vm.openOrderDetail(shOrder({ id: 'so-x', state: 'PAID', seller: { authorId: 'me-1', handle: '我' } }))
    await flushPromises()
    expect(vm.activeOrder?.id).toBe('so-x')
    expect(vm.myUserId).toBe('')
    wrapper.unmount()
  })

  it('联系对方建会话失败：如实 toast（行 1727 catch），不抛错', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([
      shOrder({ id: 'so-peer', state: 'PAID', listingTitle: '书', seller: { authorId: 's-1', handle: '对方', masked: false } }),
    ]))
    content.createDmConversation.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '私信会话创建失败', 500))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    await vm.contactOrderPeer(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(content.createDmConversation).toHaveBeenCalledWith({ peerUserId: 's-1', source: 'ORDER', listingId: 'ls-1' })
    // 建会话失败走 catch（行 1727）：会话未建好就不导航进聊天页
    expect(taro.navigateTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('从聊天等页面返回：商品视图原位刷新商品（行 2077-2087），不踢回 Tab 列表', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([]))
    trade.getListing.mockResolvedValue(listing({ id: 'ls-a', priceAmountMinor: 100 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm & {
      openListing: (l: Record<string, unknown>) => Promise<void>
      load: () => Promise<void>
      viewingListing: Record<string, unknown> | null
    }
    await vm.openListing(listing({ id: 'ls-a' }))
    await flushPromises()
    expect(vm.view).toBe('listing')
    // 返回触发 load()：listingParam 已清空，走 view==='listing' 的商品原位刷新分支
    trade.getListing.mockResolvedValueOnce(listing({ id: 'ls-a', priceAmountMinor: 200 }))
    await vm.load()
    await flushPromises()
    expect(vm.view).toBe('listing')
    expect((vm.viewingListing as Record<string, number>).priceAmountMinor).toBe(200)
    wrapper.unmount()
  })

  it('?tab= 深链直达：首次加载按 tab 分发到 loadOrders（行 2111），不依赖手动切 Tab', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'BUYER' } } })
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-deep', state: 'PAID' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await flushPromises()
    expect(vm.activeTab).toBe('BUYER')
    expect(trade.listSecondhandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'BUYER' }))
    wrapper.unmount()
  })

  it('订单 Tab 触底：useReachBottom 分发到 loadMoreOrders（行 2627）', async () => {
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-p1', state: 'PAID' })], { nextCursor: 'ocur-1', hasMore: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ShVm
    await vm.switchTab('BUYER')
    await flushPromises()
    trade.listSecondhandOrders.mockResolvedValue(page([shOrder({ id: 'so-p2', state: 'PAID' })], { nextCursor: null, hasMore: false }))
    reachBottomOnce(wrapper)
    await flushPromises()
    expect(trade.listSecondhandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'ocur-1', role: 'BUYER' }))
    wrapper.unmount()
  })

  it('旧版本议价失效，买家核对当前商品后可重新发起', async () => {
    const fresh = listing({ version: 2, description: '新增封面折痕' })
    trade.getListing.mockResolvedValue(fresh)
    trade.listMySecondhandOffers.mockResolvedValue(page([{
      id: 'of-old', listingId: 'ls-1', listingVersion: 1, amountMinor: 20000, state: 'ACCEPTED',
    }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openListing: (item: Record<string, unknown>) => Promise<void>
      acceptedOffer: unknown
      offerAmountYuan: string
      openOfferSheet: () => void
      submitOffer: () => Promise<void>
    }
    await vm.openListing(fresh)
    await flushPromises()
    expect(vm.acceptedOffer).toBeNull()
    vm.openOfferSheet()
    vm.offerAmountYuan = '195'
    trade.createSecondhandOffer.mockResolvedValue({ id: 'of-new', listingId: 'ls-1', listingVersion: 2, state: 'PENDING' })
    await vm.submitOffer()
    expect(trade.createSecondhandOffer).toHaveBeenCalledWith('ls-1', {
      listingVersion: 2, amountMinor: 19500, currency: 'CNY',
    })
    wrapper.unmount()
  })

  it('议价：按当前商品查询有效报价并按接受后的金额下单', async () => {
    const offer = {
      id: 'of-1', listingId: 'ls-1', listingVersion: 1, buyerId: 'u-me', sellerId: 's-1', amountMinor: 20000,
      currency: 'CNY', message: '便宜点', state: 'ACCEPTED',
      createdAt: '2026-10-31T02:00:00Z', expiresAt: '2026-10-31T06:00:00Z',
    }
    trade.listMySecondhandOffers.mockImplementation(async (query) =>
      query?.listingId === 'ls-1'
        ? page([offer], { hasMore: false })
        : page(Array.from({ length: 100 }, (_, index) => ({
          ...offer, id: `another-offer-${index}`, listingId: `another-listing-${index}`,
        })), { nextCursor: 'more', hasMore: true }),
    )
    trade.getListing.mockResolvedValue(listing({ version: 1 }))
    trade.getSecondhandCheckoutQuote.mockResolvedValue(checkoutQuote(20000))
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ id: 'so-offer', state: 'AWAITING_PAYMENT' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openListing: (item: Record<string, unknown>) => Promise<void>
      handleCreateOrder: () => Promise<void>
      myOffer: Record<string, unknown> | null
    }
    await vm.openListing(listing({ version: 1 }))
    await flushPromises()
    expect(trade.listMySecondhandOffers).toHaveBeenCalledWith({ listingId: 'ls-1', limit: 1 })
    expect(vm.myOffer?.id).toBe('of-1')

    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(
      expect.objectContaining({ offerId: 'of-1', amountMinor: 20000 }), expect.anything())
    wrapper.unmount()
  })

  it('接受报价在途闸：首请求未返回前重复触发只调一次，返回后释放 busyId', async () => {
    const offer = {
      id: 'of-r1', listingId: 'ls-1', listingVersion: 1, buyerId: 'b-1', sellerId: 'me-1', amountMinor: 18000,
      currency: 'CNY', message: '', state: 'PENDING',
      createdAt: '2026-10-31T02:00:00Z', expiresAt: '2026-10-31T06:00:00Z',
    }
    const ownListing = listing({ version: 1, seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' } })
    trade.listReceivedSecondhandOffers.mockResolvedValue({ items: [offer], nextCursor: null, hasMore: false })
    trade.getListing.mockResolvedValue(ownListing)
    let resolveAccept: (value: unknown) => void = () => undefined
    trade.acceptSecondhandOffer.mockReturnValue(new Promise((resolve) => { resolveAccept = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      receivedOffers: Array<{ id: string }>
      offerActionBusyId: string
      myUserId: string
      openListing: (listing: Record<string, unknown>) => Promise<void>
      acceptOfferAction: (o: Record<string, unknown>) => Promise<void>
    }
    // 先灌身份（loadMyUserId 与报价加载并行首发），第二次进入时 myUserId 已缓存，卖家收到报价分支才会拉取
    await vm.openListing(ownListing)
    await flushPromises()
    await vm.openListing(ownListing)
    await flushPromises()
    expect(vm.myUserId).toBe('me-1')
    expect(vm.receivedOffers.map((o) => o.id)).toContain('of-r1')

    const first = vm.acceptOfferAction(offer)
    await flushPromises()
    expect(vm.offerActionBusyId).toBe('of-r1')
    await vm.acceptOfferAction(offer)
    expect(trade.acceptSecondhandOffer).toHaveBeenCalledTimes(1)

    resolveAccept({ ...offer, state: 'ACCEPTED' })
    await first
    await flushPromises()
    expect(vm.offerActionBusyId).toBe('')
    wrapper.unmount()
  })
})

