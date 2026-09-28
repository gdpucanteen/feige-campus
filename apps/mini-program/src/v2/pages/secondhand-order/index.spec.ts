/**
 * V2 二手交易页用例：三 tab（发现/我买的/我卖的）、下单视图金额取商品价、
 * 买家/卖家动作状态机（发货运单号校验、放款/退款/仲裁二次确认）、
 * 待支付订单"去支付"（支付意图如实展示 + 503 渠道未装配诚实文案）与诚实错误文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, trade } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
  },
  trade: {
    TRADE_PATHS: {
      listings: '/api/v2/secondhand/listings',
      secondhandOrders: '/api/v2/secondhand/orders',
    },
    listListings: vi.fn(),
    listSecondhandOrders: vi.fn(),
    confirmSecondhandOrder: vi.fn(),
    createSecondhandOrder: vi.fn(),
    getListing: vi.fn(),
    getSecondhandOrder: vi.fn(),
    requestSecondhandRefund: vi.fn(),
    shipSecondhandOrder: vi.fn(),
    completeSecondhandOrder: vi.fn(),
    openSecondhandArbitration: vi.fn(),
    paySecondhandOrder: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)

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
  viewingListing: Record<string, unknown> | null
  activeOrder: Record<string, unknown> | null
  paymentOrder: Record<string, unknown> | null
  listingParam: string
  shipFormOf: (orderId: string) => { mode: string; trackingNo: string; note: string }
  arbFormOf: (orderId: string) => { claimType: string; description: string }
  canRequestRefund: (order: Record<string, unknown>) => boolean
  canOpenArbitration: (order: Record<string, unknown>) => boolean
  switchTab: (tab: string) => Promise<void>
  openListing: (listing: Record<string, unknown>) => Promise<void>
  handleCreateOrder: () => Promise<void>
  handlePay: (order: Record<string, unknown>) => Promise<void>
  handleConfirm: (order: Record<string, unknown>) => Promise<void>
  handleRefund: (order: Record<string, unknown>) => Promise<void>
  handleShip: (order: Record<string, unknown>) => Promise<void>
  handleComplete: (order: Record<string, unknown>) => Promise<void>
  handleArbitration: (order: Record<string, unknown>) => Promise<void>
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

  it('下单金额取商品价（amountMinor=25800）；PAYMENT_ORDER_NOT_PAYABLE → 专属文案', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-1' } } })
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockRejectedValue(apiError('PAYMENT_ORDER_NOT_PAYABLE', '不可支付'))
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
    expect(orderVm.canRequestRefund(orderVm.activeOrder ?? {})).toBe(true)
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
    expect(vm.canRequestRefund(vm.activeOrder ?? {})).toBe(true)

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

  it('我买的 tab：role=BUYER 拉单；SHIPPED 单可确认收货；已退款单不可再申请退款', async () => {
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
    expect(vm.canRequestRefund({ state: 'SHIPPED' })).toBe(true)
    expect(vm.canRequestRefund({ state: 'SHIPPED', refundId: 'rf-1' })).toBe(false)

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
})
