/**
 * V2 跑腿订单页用例（履约 V4 契约）：列表模式（我发布的/我接的/接单广场）、骑手资格闸门、
 * 11 值状态标签、服务端时间基准的自动完结倒计时、定位同意接单（拒绝授权不发请求）、
 * 履约期定位上报心跳、阶段证据取件/送达、四位收货码完成、发布者异议/售后幂等，
 * V4 二批的联系窗口（/contact 视图 + /contact-events 留痕）、证据墙（/evidence 按 stage 分组）、
 * 发布者重签收货码（一次性弹窗 + 429 冷却文案），
 * 以及"无完成订单按钮、无 IM 入口"的契约边界与 ?id= 详情。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { createTaroTokenStore, V2ApiError } from '../../services/api/client'
import { resetPaymentFlowCache } from '../../payments/payment-flow'

const { taro, trade, mediaApi, money } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    getStorageInfoSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    chooseMedia: vi.fn(),
    getLocation: vi.fn(),
    setClipboardData: vi.fn(),
    makePhoneCall: vi.fn(),
    requestPayment: vi.fn(),
    useDidShow: vi.fn(),
    useDidHide: vi.fn(),
    useUnload: vi.fn(),
    useShareAppMessage: vi.fn(),
    usePullDownRefresh: vi.fn(),
    stopPullDownRefresh: vi.fn(),
  },
  trade: {
    TRADE_PATHS: {
      errandOrders: '/api/v2/errand/orders',
      errandOrder: (id: string) => `/api/v2/errand/orders/${id}`,
    },
    acceptErrandOrder: vi.fn(),
    cancelErrandHandoff: vi.fn(),
    cancelErrandOrder: vi.fn(),
    confirmErrandHandoff: vi.fn(),
    deliverErrandOrder: vi.fn(),
    getErrandHandoff: vi.fn(),
    getErrandReceiptCode: vi.fn(),
    getErrandOrder: vi.fn(),
    getErrandOrderContact: vi.fn(),
    getErrandOrderEvidence: vi.fn(),
    getErrandLocation: vi.fn(),
    getMyRiderEligibility: vi.fn(),
    listErrandOrders: vi.fn(),
    listIncomingErrandHandoffs: vi.fn(),
    listOpenErrandOrders: vi.fn(),
    offerErrandHandoff: vi.fn(),
    openErrandDispute: vi.fn(),
    payErrandOrder: vi.fn(),
    pickupErrandOrder: vi.fn(),
    recordErrandContactEvent: vi.fn(),
    regenerateErrandReceiptCode: vi.fn(),
    releaseErrandOrder: vi.fn(),
    reportErrandLocation: vi.fn(),
    submitErrandReceiptCode: vi.fn(),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
  money: {
    getPayment: vi.fn(),
  },
}))

vi.mock('../../services/api/identity', async (original) => ({
  ...await original<typeof import('../../services/api/identity')>(),
  me: async () => ({ userId: 'payer', tenantId: 'school' }),
}))
vi.mock('@tarojs/taro', () => ({ default: taro, useDidShow: taro.useDidShow, useDidHide: taro.useDidHide, useUnload: taro.useUnload, useShareAppMessage: taro.useShareAppMessage, usePullDownRefresh: taro.usePullDownRefresh }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/money', () => money)
vi.mock('../../services/api/media', () => mediaApi)
beforeEach(() => { resetPaymentFlowCache() })

function apiError(code: string, message: string, httpStatus = 409, details: Record<string, unknown> = {}): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-errand-1',
    retryable: false,
    details,
    envelope: true,
  })
}

function errandOrder(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  const routeRole = taro.getCurrentInstance()?.router?.params?.role
  return {
    id: 'eo-1',
    publisher: { authorId: routeRole === 'RIDER' ? 'other-publisher' : 'payer' },
    ...(routeRole === 'RIDER' ? { rider: { authorId: 'payer' } } : {}),
    serviceType: 'PICKUP_PACKAGE',
    state: 'PAID',
    pickupLocation: '东门快递柜',
    dropoffLocation: '5 号楼',
    rewardAmountMinor: 500,
    currency: 'CNY',
    createdAt: '2026-09-19T08:00:00Z',
    serverNow: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function eligibility(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { eligible: true, evaluatedAt: '2026-09-19T08:00:00Z', ...overrides }
}

/** ErrandContactView（V4 二批）：默认 hidden（窗口关闭口径），按用例覆写。 */
function contactView(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    orderId: 'eo-1',
    party: 'RIDER',
    masked: false,
    hidden: true,
    hasPhone: false,
    serverNow: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

function evidenceItem(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    evidenceId: 'ev-1',
    stage: 'PICKUP',
    mediaId: 'md-1',
    status: 'ACCEPTED',
    capturedAt: '2026-09-19T08:30:00Z',
    createdAt: '2026-09-19T08:30:01Z',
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

type ErrandVm = {
  state: string
  errorText: string
  feedback: string
  actionOk: boolean
  view: string
  activeTab: string
  role: string
  order: Record<string, unknown> | null
  publisherOrders: Record<string, unknown>[]
  riderOrders: Record<string, unknown>[]
  openOrders: Record<string, unknown>[]
  visibleOrders: Record<string, unknown>[]
  orderStateFilter: string
  showGate: boolean
  showCards: boolean
  squareMode: boolean
  squareFeedbackVisible: boolean
  riderGate: string
  riderGateReasons: string[]
  proofIdsByOrder: Record<string, string[]>
  receiptFormOf: (orderId: string) => { code: string }
  disputeFormOf: (orderId: string) => { category: string; description: string }
  askOrderHelp: (order: Record<string, unknown>) => void
  publisherCanCancel: (order: Record<string, unknown>) => boolean
  publisherCanDispute: (order: Record<string, unknown>) => boolean
  disputeBlocked: (order: Record<string, unknown>) => boolean
  disputeButtonLabel: (order: Record<string, unknown>) => string
  autoCompletionCountdown: (order: Record<string, unknown>) => string
  contactFetchEligible: (order: Record<string, unknown>) => boolean
  contactByOrder: Record<string, Record<string, unknown>>
  contactTextOf: (order: Record<string, unknown>) => string
  contactCopyableOf: (order: Record<string, unknown>) => string
  copyContactPhone: (order: Record<string, unknown>) => Promise<void>
  callContactPhone: (order: Record<string, unknown>) => Promise<void>
  ensureContactFor: (order: Record<string, unknown>) => Promise<void>
  showEvidenceWall: (order: Record<string, unknown>) => boolean
  evidenceByOrder: Record<string, Record<string, unknown>[]>
  evidenceGroupsOf: (order: Record<string, unknown>) => { stage: string; label: string; items: Record<string, unknown>[] }[]
  evidenceItemText: (entry: Record<string, unknown>) => string
  evidenceLoadingOf: (order: Record<string, unknown>) => boolean
  evidenceErrorOf: (order: Record<string, unknown>) => string
  reloadEvidence: (order: Record<string, unknown>) => Promise<void>
  regeneratingOrderId: string
  handleRegenerateReceiptCode: (order: Record<string, unknown>) => Promise<void>
  locationReportDegraded: (order: Record<string, unknown>) => boolean
  heartbeatRunning: (orderId: string) => boolean
  reportHeartbeatOnce: (order: Record<string, unknown>) => Promise<void>
  startLocationHeartbeat: (order: Record<string, unknown>) => void
  stopAllHeartbeats: () => void
  loadExisting: () => Promise<void>
  loadOrders: (role?: 'PUBLISHER' | 'RIDER', cursor?: string | null) => Promise<void>
  loadOpenOrders: (cursor?: string | null) => Promise<void>
  roleFor: () => 'PUBLISHER' | 'RIDER'
  // 2026-11-12：状态字典从模块内常量 STATE_LABELS 改成 i18n 派生函数（ERRAND_ORDER_STATE_KEYS + t()），
  //   setup 暴露的是 errandStateLabel 本身。
  errandStateLabel: (code: string) => string
  switchTab: (tab: string) => Promise<void>
  setOrderStateFilter: (state: string) => Promise<void>
  loadMore: () => Promise<void>
  goRiderOnboarding: () => void
  handleAccept: (order: Record<string, unknown>) => Promise<void>
  handlePickup: (order: Record<string, unknown>) => Promise<void>
  handleRelease: (order: Record<string, unknown>) => Promise<void>
  handleDeliver: (order: Record<string, unknown>) => Promise<void>
  handleReceiptCode: (order: Record<string, unknown>) => Promise<void>
  handleDispute: (order: Record<string, unknown>) => Promise<void>
  handleCancel: (order: Record<string, unknown>) => Promise<void>
  handleChooseProof: (order: Record<string, unknown>) => void
  uploadProofs: (order: Record<string, unknown>, filePaths: string[]) => Promise<void>
  incomingHandoffs: Record<string, unknown>[]
  handoffTargets: Record<string, string>
  handoffByOrder: Record<string, Record<string, unknown> | null>
  toggleHandoffPanel: (order: Record<string, unknown>) => Promise<void>
  offerHandoff: (order: Record<string, unknown>) => Promise<void>
  withdrawHandoff: (order: Record<string, unknown>) => Promise<void>
  confirmIncomingHandoff: (handoff: Record<string, unknown>) => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  taro.getLocation.mockResolvedValue({ latitude: 30.5, longitude: 114.4, accuracy: 20 })
  trade.listErrandOrders.mockResolvedValue(page([]))
  trade.listIncomingErrandHandoffs.mockResolvedValue([])
  trade.reportErrandLocation.mockResolvedValue({ status: 'ACTIVE', serverNow: '2026-09-19T08:00:01Z' })
  // V4 二批面板默认口径：联系窗口默认 hidden、证据清单默认空，命中这些用例再覆写
  trade.getErrandOrderContact.mockResolvedValue(contactView())
  trade.recordErrandContactEvent.mockResolvedValue({ orderId: 'eo-1', action: 'COPY', occurredAt: '2026-09-19T08:00:01Z' })
  trade.getErrandOrderEvidence.mockResolvedValue({ items: [], serverNow: '2026-09-19T08:00:00Z' })
  trade.regenerateErrandReceiptCode.mockResolvedValue({ code: '2468', serverNow: '2026-09-19T08:00:01Z' })
})

describe('v2 跑腿订单页 · 列表模式', () => {
  it('默认"我发布的"：无 ?id= 也加载列表（role=PUBLISHER），不再依赖 ?id=', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder()]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.view).toBe('list')
    expect(vm.activeTab).toBe('PUBLISHER')
    expect(vm.state).toBe('success')
    expect(vm.visibleOrders).toHaveLength(1)
    expect(trade.listErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'PUBLISHER', limit: 20 }))
    wrapper.unmount()
  })

  it('状态筛选切换时从首页请求服务端筛选，并在后续分页沿用相同状态', async () => {
    trade.listErrandOrders
      .mockResolvedValueOnce(page([]))
      .mockResolvedValueOnce(page([errandOrder({ id: 'eo-paid', state: 'PAID' })], { nextCursor: 'cursor-paid', hasMore: true }))
      .mockResolvedValueOnce(page([errandOrder({ id: 'eo-paid-2', state: 'PAID' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm

    await vm.setOrderStateFilter('PAID')
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith({ role: 'PUBLISHER', limit: 20, state: 'PAID' })
    expect(vm.orderStateFilter).toBe('PAID')

    await vm.loadMore()
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith({
      role: 'PUBLISHER', limit: 20, cursor: 'cursor-paid', state: 'PAID',
    })
    await vm.switchTab('RIDER')
    expect(vm.orderStateFilter).toBe('')
    wrapper.unmount()
  })

  // 2026-11-20 走查实测：交接收件箱拿到 {items: undefined} 这类畸形响应时，
  // 模板 `incomingHandoffs.length` 会抛 Type，整页翻成 RENDER_ERROR（订单列表一起看不见）。
  it('旁路收件箱响应形状畸形（items 缺失）时，订单列表照常渲染', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder()]))
    trade.listIncomingErrandHandoffs.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.state).toBe('success')
    expect(vm.visibleOrders).toHaveLength(1)
    expect(vm.incomingHandoffs).toHaveLength(0)
    wrapper.unmount()
  })

  it('订单卡渲染物品事实与要求送达时间（V74）；未填的价值声明缺席', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      itemType: 'CATERING',
      itemDescription: '一杯热奶茶',
      itemValueMinor: 2500,
      expectedWindowEnd: '2026-09-19T10:00:00Z',
    })]))
    const wrapper = await mountPage()
    const card = wrapper.find('.v2-errand__card')
    expect(card.exists()).toBe(true)
    expect(card.text()).toContain('物品：餐饮外卖 · 一杯热奶茶 · 价值声明')
    expect(card.text()).toContain('要求送达：')
    expect(card.text()).toContain('前')
    // PAID 可接单态：按服务端 serverNow 推导剩余时间（窗口 2 小时 = 剩 2 小时），不用本机时钟
    expect(card.text()).toContain('剩 2 小时')
    expect(card.text()).not.toContain('已过要求送达时间')

    // 没填物品描述/价值时对应片段不出现（non-null 口径：缺席即"没填"）
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-bare', itemType: 'DOCUMENT' })]))
    const bare = await mountPage()
    const bareCard = bare.find('.v2-errand__card')
    expect(bareCard.text()).toContain('物品：文件')
    expect(bareCard.text()).not.toContain('价值声明')
    bare.unmount()
  })

  it('送达剩余时间随分钟心跳推进（与自动完结倒计时同口径），不用本机时钟', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      itemType: 'CATERING',
      expectedWindowEnd: '2026-09-19T10:00:00Z',
    })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { minuteTick: number }
    const card = () => wrapper.find('.v2-errand__card')

    expect(card().text()).toContain('剩 2 小时')
    // 分钟心跳 +5：剩余时间同步走 5 分钟（serverNow 基准不变，不用本机时钟）
    vm.minuteTick = 5
    await flushPromises()
    expect(card().text()).toContain('剩 1 小时 55 分钟')
    wrapper.unmount()
  })

  it('已过要求送达时间如实提示；非履约态（COMPLETED_AUTO）不显示剩余时间', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      itemType: 'DOCUMENT',
      expectedWindowEnd: '2026-09-19T07:00:00Z',
    })]))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-errand__card').text()).toContain('已过要求送达时间')
    wrapper.unmount()

    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      id: 'eo-done',
      state: 'COMPLETED_AUTO',
      itemType: 'DOCUMENT',
      expectedWindowEnd: '2026-09-19T10:00:00Z',
    })]))
    const done = await mountPage()
    expect(done.find('.v2-errand__card').text()).not.toContain('剩 2 小时')
    done.unmount()
  })

  it('未入驻仍加载本人已接任务；接单广场保持资格闸并可去入驻', async () => {
    trade.getMyRiderEligibility.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '未找到骑手档案', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('not-onboarded')
    expect(vm.showGate).toBe(false)
    expect(vm.showCards).toBe(true)
    expect(vm.visibleOrders).toHaveLength(0)
    expect(trade.listErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'RIDER' }))

    await vm.switchTab('OPEN')
    await flushPromises()
    expect(vm.showGate).toBe(true)
    expect(trade.listOpenErrandOrders).not.toHaveBeenCalled()

    vm.goRiderOnboarding()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/rider-onboarding/index' })
    wrapper.unmount()
  })

  it('骑手 tab 资格未通过 → 展示服务端原因；资格通过 → role=RIDER 拉单', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm

    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, reasons: ['学生认证已过期'] }))
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('ineligible')
    expect(vm.riderGateReasons).toEqual(['学生认证已过期'])
    expect(trade.listErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'RIDER' }))

    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r1', state: 'ACCEPTED' })]))
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('ok')
    expect(vm.visibleOrders).toHaveLength(1)
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ role: 'RIDER', limit: 20 }))
    wrapper.unmount()
  })

  it('交接收件箱：展示"给我的转单"，确认后调服务端并把该条移出收件箱', async () => {
    const handoff = {
      id: 'ho-1', orderId: 'eo-h1', fromRider: 'rider-from', toRider: 'rider-to',
      stage: 'ACCEPTED', status: 'OFFERED', fromConfirmedAt: '2026-09-19T08:00:00Z',
      createdAt: '2026-09-19T08:00:00Z',
    }
    trade.listIncomingErrandHandoffs.mockResolvedValue([handoff])
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r1', state: 'ACCEPTED' })]))
    trade.confirmErrandHandoff.mockResolvedValue({ ...handoff, status: 'CONFIRMED' })

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()

    expect(vm.incomingHandoffs).toHaveLength(1)
    expect(wrapper.text()).toContain('待承接的中转交接')

    await vm.confirmIncomingHandoff(handoff)
    await flushPromises()

    expect(trade.confirmErrandHandoff).toHaveBeenCalledWith('eo-h1', expect.objectContaining({
      consentVersion: 1,
      consentTextVersion: 'rider-location-consent-v1',
      latitude: 30.5,
      longitude: 114.4,
      accuracyMeters: 20,
      capturedAt: expect.any(String),
    }))
    expect(vm.incomingHandoffs).toHaveLength(0)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已承接该订单', icon: 'none' })
    wrapper.unmount()
  })

  it('中转交接：非法目标不发请求；合法 UUID 发起后显示"等待确认"，可撤回', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r2', state: 'ACCEPTED' })]))
    trade.getErrandHandoff.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '该订单没有进行中的交接', 404))
    const offered = {
      id: 'ho-2', orderId: 'eo-r2', fromRider: 'me', toRider: '018f0000-0000-7000-8000-0000000000b2',
      stage: 'ACCEPTED', status: 'OFFERED', fromConfirmedAt: '2026-09-19T08:00:00Z',
      createdAt: '2026-09-19T08:00:00Z',
    }
    trade.offerErrandHandoff.mockResolvedValue(offered)
    trade.cancelErrandHandoff.mockResolvedValue({ ...offered, status: 'CANCELLED' })

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0]

    await vm.toggleHandoffPanel(target)
    await flushPromises()
    expect(vm.handoffByOrder['eo-r2']).toBeNull()

    vm.handoffTargets['eo-r2'] = 'not-a-uuid'
    await vm.offerHandoff(target)
    expect(trade.offerErrandHandoff).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '请输入对方骑手完整的账号 ID', icon: 'none' })

    vm.handoffTargets['eo-r2'] = '018f0000-0000-7000-8000-0000000000b2'
    await vm.offerHandoff(target)
    await flushPromises()
    expect(trade.offerErrandHandoff).toHaveBeenCalledWith('eo-r2', '018f0000-0000-7000-8000-0000000000b2')
    expect(vm.handoffByOrder['eo-r2']?.status).toBe('OFFERED')

    await vm.withdrawHandoff(target)
    await flushPromises()
    expect(trade.cancelErrandHandoff).toHaveBeenCalledWith('eo-r2')
    expect(vm.handoffByOrder['eo-r2']?.status).toBe('CANCELLED')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · V4 状态标签', () => {
  it('11 值状态词表逐值渲染中文标签；COMPLETED_AUTO 必须是"系统自动完结"', async () => {
    const stateCases: [string, string][] = [
      ['UNPAID', '待支付'],
      ['PAID', '待接单'],
      ['ACCEPTED', '已接单'],
      ['PICKED_UP', '已取件'],
      ['DELIVERED_AWAITING_CONFIRMATION', '待确认收货'],
      ['COMPLETED_MANUAL', '骑手完成'],
      ['COMPLETED_AUTO', '系统自动完结'],
      ['COMPLETED_ADMIN', '管理员完结'],
      ['CANCELLED', '已取消'],
      ['DISPUTED', '异议处理中'],
      ['POST_COMPLETION_DISPUTE', '售后处理中'],
    ]
    trade.listErrandOrders.mockResolvedValue(page(
      stateCases.map(([state], index) => errandOrder({ id: `eo-s${index}`, state })),
    ))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.visibleOrders).toHaveLength(11)
    const text = wrapper.text()
    for (const [state, label] of stateCases) {
      // 通过 setup 暴露的 i18n 派生函数逐值断言（原来断言的是模块内 STATE_LABELS 对象，
      // 页面改成 `errandStateLabel` 之后该对象已不存在；断言意图不变：每个状态值都要有中文词）。
      expect(vm.errandStateLabel(state)).toBe(label)
      expect(text).toContain(label)
    }
    // 三种完成态标签必须区分，不得都写成"已完成/骑手确认"
    expect(text).toContain('骑手完成')
    expect(text).toContain('系统自动完结')
    expect(text).toContain('管理员完结')
    expect(text).not.toContain('已完成')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 自动完结倒计时（服务端时间基准）', () => {
  it('倒计时 = autoCompleteDeadlineAt - serverNow，与设备本地时钟无关（serverNow 远早于本地时钟）', async () => {
    // 本机真实时间已是 2026-09-29，fixture 的 serverNow/deadline 都停在 2026-09-19：
    // 用本地时钟算 remaining 会归零，用服务端差值恒为 30 分钟。
    const target = errandOrder({
      state: 'DELIVERED_AWAITING_CONFIRMATION',
      autoCompleteDeadlineAt: '2026-09-19T10:00:00Z',
      serverNow: '2026-09-19T09:30:00Z',
    })
    trade.listErrandOrders.mockResolvedValue(page([target]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.autoCompletionCountdown(vm.visibleOrders[0] ?? {})).toBe('距离自动完结 30 分钟')
    expect(wrapper.text()).toContain('距离自动完结 30 分钟')
    wrapper.unmount()
  })

  it('DISPUTED 同样显示倒计时；非待确认态/缺服务端字段时不显示', async () => {
    const disputed = errandOrder({
      state: 'DISPUTED',
      autoCompleteDeadlineAt: '2026-09-19T11:00:00Z',
      serverNow: '2026-09-19T10:40:00Z',
    })
    const completed = errandOrder({ id: 'eo-c1', state: 'COMPLETED_AUTO', autoCompleteDeadlineAt: '2026-09-19T11:00:00Z' })
    const noDeadline = errandOrder({ id: 'eo-c2', state: 'DELIVERED_AWAITING_CONFIRMATION' })
    trade.listErrandOrders.mockResolvedValue(page([disputed, completed, noDeadline]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    const [first, second, third] = vm.visibleOrders
    expect(vm.autoCompletionCountdown(first ?? {})).toBe('距离自动完结 20 分钟')
    expect(vm.autoCompletionCountdown(second ?? {})).toBe('')
    expect(vm.autoCompletionCountdown(third ?? {})).toBe('')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 节点时限外显（V185）', () => {
  it('接单/取货/送达/售后期四个截止各自只在对应状态播，服务端不给就整行不显示', async () => {
    trade.listErrandOrders.mockResolvedValue(page([
      errandOrder({ id: 'eo-ac', state: 'PAID', acceptanceDeadlineAt: '2026-09-19T12:00:00Z' }),
      errandOrder({ id: 'eo-pk', state: 'ACCEPTED', pickupDeadlineAt: '2026-09-19T13:00:00Z' }),
      errandOrder({ id: 'eo-dl', state: 'PICKED_UP', deliveryDeadlineAt: '2026-09-19T14:00:00Z' }),
      errandOrder({ id: 'eo-as', state: 'COMPLETED_AUTO', postSaleDeadlineAt: '2026-09-26T14:00:00Z' }),
      errandOrder({ id: 'eo-none', state: 'PAID' }),
    ]))
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text.split('无人接单').length - 1, '只有待接单那张播接单截止').toBe(1)
    expect(text.split('前取货').length - 1).toBe(1)
    expect(text.split('前送达').length - 1).toBe(1)
    expect(text.split('售后期至').length - 1).toBe(1)
    expect(text).not.toContain('Invalid Date')
    wrapper.unmount()
  })

  it('坏时间不播报（不出现 Invalid Date），且不自己兜默认倒计时', async () => {
    trade.listErrandOrders.mockResolvedValue(page([
      errandOrder({
        id: 'eo-bad', state: 'ACCEPTED', pickupDeadlineAt: 'not-a-date',
      }),
    ]))
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text).not.toContain('前取货')
    expect(text).not.toContain('Invalid Date')
    wrapper.unmount()
  })

  it('待付款单播付款截止（V186）；服务端不给（后台设成不自动关单）就不播', async () => {
    trade.listErrandOrders.mockResolvedValue(page([
      errandOrder({ id: 'eo-pay', state: 'UNPAID', paymentDeadlineAt: '2026-09-19T10:30:00Z' }),
      errandOrder({ id: 'eo-pay-none', state: 'UNPAID' }),
    ]))
    const wrapper = await mountPage()
    const text = wrapper.text()
    expect(text.split('前完成支付').length - 1, '只有带截止的那张播').toBe(1)
    expect(text).not.toContain('Invalid Date')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 骑手接单（V4 定位同意）', () => {
  async function mountRiderWithPaidOrder(orderId = 'eo-a1'): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: orderId, state: 'PAID' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    return { wrapper, vm }
  }

  it('详情轮询：20 秒静默回读一次订单，停止后不再请求', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-detail' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-detail', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      startDetailPolling: () => void
      stopDetailPolling: () => void
    }
    const before = trade.getErrandOrder.mock.calls.length
    vi.useFakeTimers()
    vm.startDetailPolling()
    await vi.advanceTimersByTimeAsync(20_000)
    await flushPromises()
    expect(trade.getErrandOrder.mock.calls.length).toBeGreaterThan(before)
    vm.stopDetailPolling()
    const afterStop = trade.getErrandOrder.mock.calls.length
    await vi.advanceTimersByTimeAsync(40_000)
    expect(trade.getErrandOrder.mock.calls.length).toBe(afterStop)
    vi.useRealTimers()
    wrapper.unmount()
  })

  it('接单前二次确认：取消弹窗既不请求定位也不发接单请求', async () => {
    taro.showModal.mockResolvedValue({ confirm: false })
    const { wrapper, vm } = await mountRiderWithPaidOrder()
    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(taro.getLocation).not.toHaveBeenCalled()
    expect(trade.acceptErrandOrder).not.toHaveBeenCalled()
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('定位授权被拒 → 不发接单请求，卡片显示失败文案', async () => {
    taro.getLocation.mockRejectedValue(new Error('getLocation:fail auth deny'))
    const { wrapper, vm } = await mountRiderWithPaidOrder()
    const target = vm.visibleOrders[0] ?? {}

    await vm.handleAccept(target)
    await flushPromises()
    expect(trade.acceptErrandOrder).not.toHaveBeenCalled()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('需要定位权限才能接单')
    expect(wrapper.text()).toContain('需要定位权限才能接单')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('定位成功 → 组 ErrandAcceptRequest（同意版本 + 首点 + capturedAt）发请求，成功后才起定位心跳', async () => {
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-a1', state: 'ACCEPTED' }))
    const { wrapper, vm } = await mountRiderWithPaidOrder()
    const target = vm.visibleOrders[0] ?? {}

    await vm.handleAccept(target)
    await flushPromises()
    expect(trade.acceptErrandOrder).toHaveBeenCalledTimes(1)
    expect(trade.acceptErrandOrder).toHaveBeenCalledWith(expect.objectContaining({
      orderId: 'eo-a1',
      consentVersion: 1,
      consentTextVersion: 'rider-location-consent-v1',
      latitude: 30.5,
      longitude: 114.4,
      accuracyMeters: 20,
      capturedAt: expect.any(String),
    }))
    // 服务端受理后才上报（providerEventId 幂等键）
    expect(trade.reportErrandLocation).toHaveBeenCalledWith(expect.objectContaining({
      orderId: 'eo-a1',
      latitude: 30.5,
      longitude: 114.4,
      providerEventId: expect.stringMatching(/^hb-eo-a1-/),
      capturedAt: expect.any(String),
    }))
    expect(vm.heartbeatRunning('eo-a1')).toBe(true)
    expect(vm.feedback).toBe('接单成功')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('接单成功后每 30 秒心跳上报一次', async () => {
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hb', state: 'ACCEPTED' }))
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-hb')
    const target = vm.visibleOrders[0] ?? {}

    vi.useFakeTimers()
    try {
      const accepting = vm.handleAccept(target)
      await vi.advanceTimersByTimeAsync(0)
      await accepting
      await vi.advanceTimersByTimeAsync(0)
      const afterAccept = trade.reportErrandLocation.mock.calls.length
      expect(afterAccept).toBeGreaterThanOrEqual(1)

      await vi.advanceTimersByTimeAsync(30_000)
      expect(trade.reportErrandLocation.mock.calls.length).toBeGreaterThan(afterAccept)
    } finally {
      vi.useRealTimers()
      vm.stopAllHeartbeats()
    }
    wrapper.unmount()
  })

  it('心跳连续失败 3 次 → 卡片亮"定位上报异常"徽标；期间不发成功伪装', async () => {
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-hb2')
    const target = { ...(vm.visibleOrders[0] ?? {}), state: 'ACCEPTED' } as Record<string, unknown>
    taro.getLocation.mockRejectedValue(new Error('network unavailable'))

    vm.startLocationHeartbeat(target)
    await flushPromises()
    await vm.reportHeartbeatOnce(target)
    await vm.reportHeartbeatOnce(target)
    await flushPromises()
    expect(vm.locationReportDegraded(target)).toBe(true)
    expect(wrapper.text()).toContain('定位上报异常')
    expect(trade.reportErrandLocation).not.toHaveBeenCalled()
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('心跳定位坐标非有限数 → 不把 0,0 当有效坐标上送，跳过本 tick 并计入失败', async () => {
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-hb3')
    const target = { ...(vm.visibleOrders[0] ?? {}), state: 'ACCEPTED' } as Record<string, unknown>
    taro.getLocation.mockResolvedValue({ latitude: '30.5', longitude: undefined, accuracy: 20 })

    vm.startLocationHeartbeat(target)
    await flushPromises()
    await vm.reportHeartbeatOnce(target)
    await vm.reportHeartbeatOnce(target)
    await flushPromises()
    expect(trade.reportErrandLocation).not.toHaveBeenCalled()
    expect(vm.locationReportDegraded(target)).toBe(true)
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('缺定位同意 422 → 专属文案', async () => {
    trade.acceptErrandOrder.mockRejectedValue(apiError('ERRAND_LOCATION_CONSENT_REQUIRED', '接单前必须同意定位采集', 422))
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-a2')
    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('需要同意定位采集条款后才能接单')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('P2-27 已关闭在线接单：接单被拒时给"去档案页开启"，而不是泛化的资质文案', async () => {
    trade.acceptErrandOrder.mockRejectedValue(
      apiError('ERRAND_RIDER_NOT_ELIGIBLE', '已关闭在线接单，请在骑手档案页重新开启', 403))
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-a3')
    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('你已关闭在线接单，请先在骑手档案页开启')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('其它资质拒绝仍走"先完成入驻或资质提交"（细分不得把别的拒绝原因也导向在线开关）', async () => {
    trade.acceptErrandOrder.mockRejectedValue(
      apiError('ERRAND_RIDER_NOT_ELIGIBLE', '骑手等级 1 低于订单要求 2', 403))
    const { wrapper, vm } = await mountRiderWithPaidOrder('eo-a4')
    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('骑手资格未通过，请先完成入驻或资质提交')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 接单广场', () => {
  it('未入驻（eligibility 404）→ 广场同样停在闸门卡片，不拉 OPEN 池', async () => {
    trade.getMyRiderEligibility.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '未找到骑手档案', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()
    expect(vm.activeTab).toBe('OPEN')
    expect(vm.riderGate).toBe('not-onboarded')
    expect(vm.showGate).toBe(true)
    expect(vm.squareMode).toBe(true)
    expect(vm.visibleOrders).toHaveLength(0)
    expect(trade.listOpenErrandOrders).not.toHaveBeenCalled()

    vm.goRiderOnboarding()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/rider-onboarding/index' })
    wrapper.unmount()
  })

  it('广场/接单卡显示骑手预计到手（服务端 riderEarningAmountMinor），不只看悬赏毛额', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([
      errandOrder({ id: 'eo-net', rewardAmountMinor: 500, riderEarningAmountMinor: 485 }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()

    expect(wrapper.text()).toContain('预计到手')
    expect(wrapper.text()).toContain('4.85')
    wrapper.unmount()
  })

  it('资格通过 → listOpenErrandOrders 拉本校 PAID 待接单池，广场单有"接单"按钮', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-1' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()
    expect(vm.riderGate).toBe('ok')
    expect(trade.listOpenErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))
    expect(vm.visibleOrders).toHaveLength(1)
    expect(vm.showCards).toBe(true)
    // 广场单渲染"接单"按钮，不渲染发布者取消按钮
    expect(wrapper.find('.v2-errand__primary').exists()).toBe(true)
    expect(wrapper.text()).toContain('接单')
    wrapper.unmount()
  })

  it('广场接单成功 → 带 ErrandAcceptRequest 从广场移除 + 广场级反馈提示切到"我接的"', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-2' })]))
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-open-2', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()

    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.acceptErrandOrder).toHaveBeenCalledWith(expect.objectContaining({
      orderId: 'eo-open-2',
      consentVersion: 1,
      consentTextVersion: 'rider-location-consent-v1',
    }))
    expect(vm.openOrders).toHaveLength(0)
    expect(vm.squareFeedbackVisible).toBe(true)
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('我接的')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('广场抢单撞 ERRAND_ALREADY_TAKEN → 专属文案且卡片保留（可刷新再看）', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-3' })]))
    trade.acceptErrandOrder.mockRejectedValue(apiError('ERRAND_ALREADY_TAKEN', '冲突'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()

    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('手慢了，该单已被其他骑手接走')
    expect(vm.openOrders).toHaveLength(1)
    expect(vm.squareFeedbackVisible).toBe(false)
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 骑手履约（阶段证据）', () => {
  it('取件：REQUIRED 快照本地要求上传；服务端策略校验仍兜底；有凭证随请求提交', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-p1', state: 'ACCEPTED' })]))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-p1' })
    trade.pickupErrandOrder
      .mockRejectedValueOnce(apiError('ERRAND_EVIDENCE_POLICY_VIOLATED', '证据不符合订单策略要求', 422))
      .mockResolvedValueOnce(errandOrder({ id: 'eo-p1', state: 'PICKED_UP' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0] ?? {}

    // REQUIRED 快照下无凭证本地拦截，不发请求。
    await vm.handlePickup(target)
    await flushPromises()
    expect(trade.pickupErrandOrder).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请先上传取货凭证')

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://pickup.jpg' }] })
    })
    vm.handleChooseProof(target)
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://pickup.jpg', purpose: 'ERRAND_PROOF' })

    await vm.handlePickup(target)
    await flushPromises()
    expect(trade.pickupErrandOrder).toHaveBeenLastCalledWith(expect.objectContaining({ orderId: 'eo-p1', mediaIds: ['md-p1'] }))
    expect(vm.feedback).toBe('请先上传取货凭证')

    await vm.handlePickup(target)
    await flushPromises()
    expect(trade.pickupErrandOrder).toHaveBeenCalledTimes(2)
    expect(vm.feedback).toBe('取件成功')
    wrapper.unmount()
  })

  it('放弃接单（P2-31）：ACCEPTED 才出现按钮、二次确认才提交；退回广场给专属反馈', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rel1', state: 'ACCEPTED' })]))
    trade.releaseErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-rel1', state: 'PAID', rider: undefined }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0] ?? {}

    // 接单后未取货：卡片出现"放弃接单"（与"确认取件"同块，取件后整块消失）
    expect(wrapper.find('.v2-errand__card').text()).toContain('放弃接单')

    // 取消确认 = 不发请求（误触不能把订单退回池子）
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleRelease(target)
    expect(trade.releaseErrandOrder).not.toHaveBeenCalled()

    // 确认后提交：请求体是空对象（note 可选——放弃不需要理由才能成立）
    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleRelease(target)
    await flushPromises()
    expect(trade.releaseErrandOrder).toHaveBeenLastCalledWith('eo-rel1', {})
    expect(vm.feedback).toBe('已放弃接单，订单退回广场')
    expect(vm.visibleOrders[0]?.state).toBe('PAID')
    wrapper.unmount()
  })

  it('放弃接单失败：409 TRADE_STATE_TRANSITION_DENIED → 如实提示已流转（不伪装成功）', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rel2', state: 'ACCEPTED' })]))
    trade.releaseErrandOrder.mockRejectedValue(apiError('TRADE_STATE_TRANSITION_DENIED', '只有已接单、尚未取货的订单可以放弃', 409))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()

    await vm.handleRelease(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('订单已流转，无法再放弃（若已取货请走中转交接或联系管理员）')
    wrapper.unmount()
  })

  it('送达凭证必须真实上传：chooseMedia → uploadMediaFile(ERRAND_PROOF)；未上传不许送达', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r2', state: 'PICKED_UP' })]))
    mediaApi.uploadMediaFile
      .mockResolvedValueOnce({ id: 'md-1' })
      .mockResolvedValueOnce({ id: 'md-2' })
    trade.deliverErrandOrder.mockResolvedValue(
      errandOrder({ id: 'eo-r2', state: 'DELIVERED_AWAITING_CONFIRMATION', autoCompleteDeadlineAt: '2026-09-19T12:00:00Z' }),
    )
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0] ?? {}

    await vm.handleDeliver(target)
    expect(trade.deliverErrandOrder).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请先上传送达凭证')

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://p1.jpg' }, { tempFilePath: 'tmp://p2.png' }] })
    })
    vm.handleChooseProof(target)
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://p1.jpg', purpose: 'ERRAND_PROOF' })
    expect(vm.proofIdsByOrder['eo-r2']).toEqual(['md-1', 'md-2'])

    await vm.handleDeliver(target)
    await flushPromises()
    expect(trade.deliverErrandOrder).toHaveBeenCalledWith(expect.objectContaining({ orderId: 'eo-r2', mediaIds: ['md-1', 'md-2'] }))
    expect(vm.feedback).toBe('送达已登记')
    // 送达成功后本地凭证暂存清空，不会把旧凭证带进下一单
    expect(vm.proofIdsByOrder['eo-r2']).toBeUndefined()
    wrapper.unmount()
  })

  it('凭证上传失败 → 如实报错，不得进入送达', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r3', state: 'PICKED_UP' })]))
    mediaApi.uploadMediaFile.mockRejectedValue(new Error('直传失败（HTTP 500），请重试'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()

    await vm.uploadProofs(vm.visibleOrders[0] ?? {}, ['tmp://bad.jpg'])
    // 上传失败是普通 Error（非契约信封）→ errorTextOf 保守兜底，绝不能进入可送达状态
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('凭证上传失败，请重试')
    expect(vm.proofIdsByOrder['eo-r3']).toBeUndefined()

    await vm.handleDeliver(vm.visibleOrders[0] ?? {})
    expect(trade.deliverErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('送达进入待确认后定位心跳立即停止（服务端 STOPPED，客户端同步 clear）', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r4', state: 'PICKED_UP' })]))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-4' })
    trade.deliverErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-r4', state: 'DELIVERED_AWAITING_CONFIRMATION' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0] ?? {}

    vm.startLocationHeartbeat(target)
    await flushPromises()
    expect(vm.heartbeatRunning('eo-r4')).toBe(true)

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://p4.jpg' }] })
    })
    vm.handleChooseProof(target)
    await flushPromises()
    await vm.handleDeliver(target)
    await flushPromises()
    expect(vm.heartbeatRunning('eo-r4')).toBe(false)
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 收货码完成（骑手）', () => {
  async function mountAwaitingConfirmation(orderOverrides: Record<string, unknown> = {}): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rc', state: 'DELIVERED_AWAITING_CONFIRMATION', ...orderOverrides })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    return { wrapper, vm }
  }

  it('非四位输入不提交', async () => {
    const { wrapper, vm } = await mountAwaitingConfirmation()
    const target = vm.visibleOrders[0] ?? {}

    vm.receiptFormOf('eo-rc').code = '12a'
    await vm.handleReceiptCode(target)
    expect(trade.submitErrandReceiptCode).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请输入四位数字收货码')

    vm.receiptFormOf('eo-rc').code = '12345'
    await vm.handleReceiptCode(target)
    expect(trade.submitErrandReceiptCode).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('422 ERRAND_RECEIPT_CODE_INVALID → 显示剩余次数（details 优先、message 兜底、统一文案兜底）', async () => {
    const { wrapper, vm } = await mountAwaitingConfirmation()
    const target = vm.visibleOrders[0] ?? {}

    vm.receiptFormOf('eo-rc').code = '0000'
    trade.submitErrandReceiptCode.mockRejectedValueOnce(
      apiError('ERRAND_RECEIPT_CODE_INVALID', '收货码不正确', 422, { remainingAttempts: 2 }),
    )
    await vm.handleReceiptCode(target)
    await flushPromises()
    expect(trade.submitErrandReceiptCode).toHaveBeenCalledWith(expect.objectContaining({ orderId: 'eo-rc', code: '0000' }))
    expect(vm.feedback).toBe('收货码不正确，剩余 2 次')

    trade.submitErrandReceiptCode.mockRejectedValueOnce(apiError('ERRAND_RECEIPT_CODE_INVALID', '收货码不正确，剩余 1 次', 422))
    await vm.handleReceiptCode(target)
    await flushPromises()
    expect(vm.feedback).toBe('收货码不正确，剩余 1 次')

    trade.submitErrandReceiptCode.mockRejectedValueOnce(apiError('ERRAND_RECEIPT_CODE_INVALID', '收货码不正确', 422))
    await vm.handleReceiptCode(target)
    await flushPromises()
    expect(vm.feedback).toBe('收货码不正确，请核对后重试')
    wrapper.unmount()
  })

  it('429 锁定 → "已锁定，请联系客服"', async () => {
    const { wrapper, vm } = await mountAwaitingConfirmation()
    vm.receiptFormOf('eo-rc').code = '1111'
    trade.submitErrandReceiptCode.mockRejectedValue(apiError('ERRAND_RECEIPT_CODE_LOCKED', '收货码错误次数已达上限，已锁定', 429))
    await vm.handleReceiptCode(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('收货码已锁定，请联系客服')
    wrapper.unmount()
  })

  it('成功 → 订单刷新为骑手完成（COMPLETED_MANUAL）', async () => {
    trade.submitErrandReceiptCode.mockResolvedValue(errandOrder({ id: 'eo-rc', state: 'COMPLETED_MANUAL' }))
    const { wrapper, vm } = await mountAwaitingConfirmation()
    vm.receiptFormOf('eo-rc').code = '8888'
    await vm.handleReceiptCode(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('收货码核验成功，订单已完成')
    expect(vm.visibleOrders[0]?.state).toBe('COMPLETED_MANUAL')
    expect(wrapper.text()).toContain('骑手完成')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 发布者：异议/售后 + 契约边界', () => {
  async function mountPublisherWith(orders: Record<string, unknown>[]): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    trade.listErrandOrders.mockResolvedValue(page(orders))
    const wrapper = await mountPage()
    return { wrapper, vm: wrapper.vm as unknown as ErrandVm }
  }

  it('发布者无"完成订单"按钮、无 IM/聊天入口（V4 完成只走收货码/自动/管理员）', async () => {
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-x1', state: 'DELIVERED_AWAITING_CONFIRMATION' }),
      errandOrder({ id: 'eo-x2', state: 'COMPLETED_MANUAL' }),
      errandOrder({ id: 'eo-x3', state: 'COMPLETED_AUTO' }),
    ])
    expect(vm.showCards).toBe(true)
    const text = wrapper.text()
    expect(text).not.toContain('完成订单')
    expect(text).not.toContain('聊天')
    expect(text).not.toContain('发消息')
    expect(text).not.toContain('联系对方')
    const buttons = wrapper.findAll('button').map((button) => button.text())
    expect(buttons.join('|')).not.toContain('完成订单')
    wrapper.unmount()
  })

  it('异议幂等：disputeStatus=OPEN → 按钮禁用且 handleDispute 短路不发请求', async () => {
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-d1', state: 'DELIVERED_AWAITING_CONFIRMATION', disputeStatus: 'OPEN' }),
    ])
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.publisherCanDispute(target)).toBe(true)
    expect(vm.disputeBlocked(target)).toBe(true)
    const disputeButton = wrapper.find('.v2-errand__actions .v2-errand__ghost')
    expect(disputeButton.exists()).toBe(true)
    expect(disputeButton.attributes('disabled')).toBeDefined()

    await vm.handleDispute(target)
    expect(trade.openErrandDispute).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('待确认期提交异议：校验必填 → 成功后阻断自动完结', async () => {
    trade.openErrandDispute.mockResolvedValue(errandOrder({ id: 'eo-d2', state: 'DISPUTED', disputeStatus: 'OPEN' }))
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-d2', state: 'DELIVERED_AWAITING_CONFIRMATION', disputeStatus: 'NONE' }),
    ])
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.disputeBlocked(target)).toBe(false)

    await vm.handleDispute(target)
    expect(trade.openErrandDispute).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请填写异议类别和问题描述')

    vm.disputeFormOf('eo-d2').category = '少件'
    vm.disputeFormOf('eo-d2').description = '包裹内少了一件商品'
    await vm.handleDispute(target)
    await flushPromises()
    expect(trade.openErrandDispute).toHaveBeenCalledWith(expect.objectContaining({
      orderId: 'eo-d2',
      category: '少件',
      description: '包裹内少了一件商品',
    }))
    expect(vm.feedback).toBe('异议已提交，自动完结已暂停')
    expect(vm.visibleOrders[0]?.state).toBe('DISPUTED')
    expect(wrapper.text()).toContain('异议处理中')
    wrapper.unmount()
  })

  it('完成态文案变"申请售后"，成功提示售后受理', async () => {
    trade.openErrandDispute.mockResolvedValue(errandOrder({ id: 'eo-d3', state: 'POST_COMPLETION_DISPUTE', disputeStatus: 'OPEN' }))
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-d3', state: 'COMPLETED_MANUAL', disputeStatus: 'NONE' }),
    ])
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.disputeButtonLabel(target)).toBe('申请售后')
    expect(wrapper.text()).toContain('申请售后')

    vm.disputeFormOf('eo-d3').category = '损坏'
    vm.disputeFormOf('eo-d3').description = '送达时商品已损坏'
    await vm.handleDispute(target)
    await flushPromises()
    expect(trade.openErrandDispute).toHaveBeenCalledWith(expect.objectContaining({ orderId: 'eo-d3', category: '损坏' }))
    expect(vm.feedback).toBe('售后申请已提交，等待客服处理')
    expect(vm.visibleOrders[0]?.state).toBe('POST_COMPLETION_DISPUTE')
    expect(wrapper.text()).toContain('售后处理中')
    wrapper.unmount()
  })

  it('履约期裁决结果：支持用户时向发布者和骑手显示结果，不泄露管理员理由', async () => {
    const order = errandOrder({
      id: 'eo-dispute-upheld',
      state: 'CANCELLED',
      disputeStatus: 'RESOLVED',
      disputeResolution: '内部处理理由不得由订单接口下发',
    })
    const { wrapper } = await mountPublisherWith([order])

    expect(wrapper.text()).toContain('异议处理结果：支持你的诉求')
    expect(wrapper.text()).not.toContain('内部处理理由不得由订单接口下发')
    wrapper.unmount()

    const riderOrder = errandOrder({
      ...order,
      publisher: { authorId: 'other-publisher' },
      rider: { authorId: 'payer' },
    })
    const rider = await mountPage()
    const riderVm = rider.vm as unknown as ErrandVm
    trade.listErrandOrders.mockResolvedValue(page([riderOrder]))
    await riderVm.switchTab('RIDER')
    await flushPromises()
    expect(rider.text()).toContain('异议处理结果：支持用户诉求')
    rider.unmount()
  })

  it('售后期裁决结果：维持原判时明确告知参与方订单处理已结束', async () => {
    const { wrapper } = await mountPublisherWith([
      errandOrder({
        id: 'eo-postsale-rejected',
        state: 'COMPLETED_AUTO',
        completedAt: '2026-09-19T09:00:00Z',
        disputeStatus: 'REJECTED',
      }),
    ])

    expect(wrapper.text()).toContain('售后处理结果：维持原处理结果')
    expect(wrapper.text()).not.toContain('申请售后')
    wrapper.unmount()
  })

  it('订单帮助入口把当前订单 ID 带入本人反馈工单', async () => {
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-help-42', state: 'ACCEPTED' }),
    ])

    vm.askOrderHelp(vm.visibleOrders[0] ?? {})

    const navigation = (taro.navigateTo as ReturnType<typeof vi.fn>).mock.calls.at(-1)?.[0]
    expect(navigation.url).toContain('/v2/pages/feedback/index?category=OTHER&body=')
    expect(decodeURIComponent(navigation.url)).toContain('订单 ID：eo-help-42')
    wrapper.unmount()
  })

  it('已有打开异议时重复提交由服务端 409 兜底给专属文案', async () => {
    trade.openErrandDispute.mockRejectedValue(apiError('ERRAND_DISPUTE_ALREADY_OPEN', '已有处理中的异议', 409))
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-d4', state: 'DELIVERED_AWAITING_CONFIRMATION', disputeStatus: 'NONE' }),
    ])
    vm.disputeFormOf('eo-d4').category = '超时'
    vm.disputeFormOf('eo-d4').description = '超时 2 小时未送达'
    await vm.handleDispute(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.feedback).toBe('已有处理中的异议，请等待客服裁决')
    wrapper.unmount()
  })

  it('联系方式改走 V4 二批 /contact 视图，不再读快照 contactPhone（详见专属 describe）', async () => {
    const { wrapper, vm } = await mountPublisherWith([
      errandOrder({ id: 'eo-ct2', state: 'ACCEPTED', rider: { authorId: 'r-2', handle: '骑手小李', verification: 'VERIFIED', contactPhone: '13800001234' } }),
    ])
    // 快照里即使带 contactPhone 也不再作为展示来源：视图只来自 GET /contact
    await vm.ensureContactFor(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.getErrandOrderContact).toHaveBeenCalledWith('eo-ct2')
    expect(vm.contactTextOf(vm.visibleOrders[0] ?? {})).toBe('已隐藏（可联系客服）')
    expect(wrapper.text()).not.toContain('13800001234')
    // 跑腿页面不引入任何 IM 入口
    expect(wrapper.text()).not.toContain('聊天')
    wrapper.unmount()
  })

  it('发布者取消需二次确认：取消弹窗不请求；确认后按契约 reason=PUBLISHER_CANCEL', async () => {
    const { wrapper, vm } = await mountPublisherWith([errandOrder({ id: 'eo-cancel', state: 'PAID' })])
    trade.cancelErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-cancel', state: 'CANCELLED' }))
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.publisherCanCancel(target)).toBe(true)

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleCancel(target)
    expect(trade.cancelErrandOrder).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleCancel(target)
    await flushPromises()
    expect(trade.cancelErrandOrder).toHaveBeenCalledWith('eo-cancel', { reason: 'PUBLISHER_CANCEL' })
    expect(vm.feedback).toBe('订单已取消')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 联系方式（V4 二批 /contact + /contact-events）', () => {
  async function mountWithOrder(orderOverrides: Record<string, unknown> = {}, contact?: Record<string, unknown>): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    // contact 缺省时不动 mock：失败降级用例需要保留调用方预设的 mockRejectedValue
    if (contact) trade.getErrandOrderContact.mockResolvedValue(contact)
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-ct', state: 'ACCEPTED', ...orderOverrides })]))
    const wrapper = await mountPage()
    await flushPromises()
    return { wrapper, vm: wrapper.vm as unknown as ErrandVm }
  }

  it('hidden=true → 显示"已隐藏（可联系客服）"且不渲染复制/拨打按钮，绝不伪装可见', async () => {
    const { wrapper, vm } = await mountWithOrder({ id: 'eo-h1' }, contactView({ orderId: 'eo-h1', party: 'RIDER', hidden: true, hasPhone: true }))
    const target = vm.visibleOrders[0] ?? {}
    expect(trade.getErrandOrderContact).toHaveBeenCalledWith('eo-h1')
    expect(vm.contactTextOf(target)).toBe('已隐藏（可联系客服）')
    expect(vm.contactCopyableOf(target)).toBe('')
    expect(wrapper.text()).toContain('已隐藏（可联系客服）')
    expect(wrapper.findAll('button').filter((button) => button.text() === '复制')).toHaveLength(0)
    expect(wrapper.findAll('button').filter((button) => button.text() === '拨打')).toHaveLength(0)
    // 隐藏态下复制/拨打都短路，不产生剪贴板与事件留痕
    await vm.copyContactPhone(target)
    await vm.callContactPhone(target)
    expect(taro.setClipboardData).not.toHaveBeenCalled()
    expect(taro.makePhoneCall).not.toHaveBeenCalled()
    expect(trade.recordErrandContactEvent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('masked=true → 只显示服务端脱敏号，不给复制/拨打（前端不得二次拼接或还原）', async () => {
    const { wrapper, vm } = await mountWithOrder({ id: 'eo-m1' }, contactView({ orderId: 'eo-m1', masked: true, hidden: false, phone: '138****1234', hasPhone: true }))
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.contactTextOf(target)).toBe('138****1234')
    expect(vm.contactCopyableOf(target)).toBe('')
    expect(wrapper.text()).toContain('138****1234')
    expect(wrapper.findAll('button').filter((button) => button.text() === '复制')).toHaveLength(0)

    await vm.copyContactPhone(target)
    expect(taro.setClipboardData).not.toHaveBeenCalled()
    expect(trade.recordErrandContactEvent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('窗口内真实号 → 显示+复制；复制成功后调 recordErrandContactEvent(COPY, party=被查看方)', async () => {
    taro.setClipboardData.mockResolvedValue(undefined)
    const { wrapper, vm } = await mountWithOrder({ id: 'eo-v1' }, contactView({
      orderId: 'eo-v1',
      party: 'RIDER',
      masked: false,
      hidden: false,
      phone: '13800001234',
      hasPhone: true,
      visibleUntil: '2026-09-19T12:00:00Z',
    }))
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.contactTextOf(target)).toBe('13800001234')
    expect(vm.contactCopyableOf(target)).toBe('13800001234')
    expect(wrapper.findAll('button').filter((button) => button.text() === '复制')).toHaveLength(1)

    await vm.copyContactPhone(target)
    await flushPromises()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: '13800001234' })
    expect(trade.recordErrandContactEvent).toHaveBeenCalledWith('eo-v1', 'COPY', 'RIDER')

    // 拨打入口对称：makePhoneCall 成功后记 CALL 事实
    taro.makePhoneCall.mockResolvedValue(undefined)
    await vm.callContactPhone(target)
    await flushPromises()
    expect(taro.makePhoneCall).toHaveBeenCalledWith({ phoneNumber: '13800001234' })
    expect(trade.recordErrandContactEvent).toHaveBeenCalledWith('eo-v1', 'CALL', 'RIDER')
    wrapper.unmount()
  })

  it('拨号被拒/无能力：轻提示拨号失败，不记 CALL 留痕（AN-02）', async () => {
    taro.makePhoneCall.mockRejectedValueOnce(new Error('makePhoneCall:fail'))
    const { wrapper, vm } = await mountWithOrder({ id: 'eo-v2' }, contactView({
      orderId: 'eo-v2',
      party: 'RIDER',
      masked: false,
      hidden: false,
      phone: '13800001234',
      hasPhone: true,
      visibleUntil: '2026-09-19T12:00:00Z',
    }))
    const target = vm.visibleOrders[0] ?? {}
    await vm.callContactPhone(target)
    await flushPromises()
    expect(taro.makePhoneCall).toHaveBeenCalledWith({ phoneNumber: '13800001234' })
    expect(trade.recordErrandContactEvent).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '拨号失败', icon: 'none' })
    wrapper.unmount()
  })

  it('骑手对称拉发布者联系方式，party=PUBLISHER', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.getErrandOrderContact.mockResolvedValue(contactView({ orderId: 'eo-rp', party: 'PUBLISHER', hidden: false, phone: '13900005678', hasPhone: true }))
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rp', state: 'PICKED_UP' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(trade.getErrandOrderContact).toHaveBeenCalledWith('eo-rp')
    expect(vm.contactTextOf(vm.visibleOrders[0] ?? {})).toBe('13900005678')
    taro.setClipboardData.mockResolvedValue(undefined)
    await vm.copyContactPhone(vm.visibleOrders[0] ?? {})
    expect(trade.recordErrandContactEvent).toHaveBeenCalledWith('eo-rp', 'COPY', 'PUBLISHER')
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('窗口未开（PAID 未接单）→ 不发 /contact 请求，直接显示已隐藏', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-ct0', state: 'PAID' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await flushPromises()
    expect(vm.contactFetchEligible(vm.visibleOrders[0] ?? {})).toBe(false)
    expect(trade.getErrandOrderContact).not.toHaveBeenCalledWith('eo-ct0')
    expect(vm.contactTextOf(vm.visibleOrders[0] ?? {})).toBe('已隐藏（可联系客服）')
    expect(wrapper.text()).toContain('已隐藏（可联系客服）')
    wrapper.unmount()
  })

  it('加载失败/响应不合规 → 静默降级为"已隐藏"，不伪装可见', async () => {
    trade.getErrandOrderContact.mockRejectedValue(new Error('network down'))
    const { wrapper, vm } = await mountWithOrder({ id: 'eo-f1' })
    expect(vm.contactTextOf(vm.visibleOrders[0] ?? {})).toBe('已隐藏（可联系客服）')
    expect(wrapper.text()).toContain('已隐藏（可联系客服）')
    expect(wrapper.findAll('button').filter((button) => button.text() === '复制')).toHaveLength(0)

    trade.getErrandOrderContact.mockResolvedValue(undefined)
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-f2', state: 'ACCEPTED' })]))
    const second = await mountPage()
    const vm2 = second.vm as unknown as ErrandVm
    await flushPromises()
    expect(vm2.contactTextOf(vm2.visibleOrders[0] ?? {})).toBe('已隐藏（可联系客服）')
    second.unmount()
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 履约证据墙（V4 二批 /evidence）', () => {
  function mountWallWith(items: Record<string, unknown>[], orderId = 'eo-ev'): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    return mountWithEvidence(orderId, { items, serverNow: '2026-09-19T09:30:00Z' })
  }

  async function mountWithEvidence(orderId: string, response: Record<string, unknown> | Error): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    if (response instanceof Error) trade.getErrandOrderEvidence.mockRejectedValue(response)
    else trade.getErrandOrderEvidence.mockResolvedValue(response)
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: orderId, state: 'DELIVERED_AWAITING_CONFIRMATION' })]))
    const wrapper = await mountPage()
    await flushPromises()
    return { wrapper, vm: wrapper.vm as unknown as ErrandVm }
  }

  it('按 stage 分组渲染（取货/送达）：ACCEPTED 显"已合格"+时间，REJECTED 显拒绝原因', async () => {
    const { wrapper, vm } = await mountWallWith([
      evidenceItem({ evidenceId: 'ev-p1', stage: 'PICKUP', mediaId: 'md-p1', status: 'ACCEPTED', url: 'https://evidence.example/ev-p1.jpg' }),
      evidenceItem({ evidenceId: 'ev-d1', stage: 'DELIVERY', mediaId: 'md-d1', status: 'ACCEPTED', capturedAt: '2026-09-19T09:00:00Z' }),
      evidenceItem({ evidenceId: 'ev-d2', stage: 'DELIVERY', mediaId: 'md-d2', status: 'REJECTED', rejectReason: '照片模糊，无法辨认包裹', capturedAt: undefined }),
    ])
    const target = vm.visibleOrders[0] ?? {}
    expect(trade.getErrandOrderEvidence).toHaveBeenCalledWith('eo-ev')
    const groups = vm.evidenceGroupsOf(target)
    expect(groups.map((group) => group.stage)).toEqual(['PICKUP', 'DELIVERY'])
    expect(groups[0]?.items).toHaveLength(1)
    expect(groups[1]?.items).toHaveLength(2)
    expect(vm.evidenceItemText(groups[0]?.items[0] ?? {})).toContain('已合格')
    expect(vm.evidenceItemText(groups[0]?.items[0] ?? {})).toContain('凭证 md-p1')
    const rejected = groups[1]?.items.find((entry) => entry.status === 'REJECTED')
    expect(vm.evidenceItemText(rejected ?? {})).toBe('已驳回：照片模糊，无法辨认包裹 · 凭证 md-d2')
    const text = wrapper.text()
    expect(text).toContain('履约证据')
    expect(text).toContain('取货证据')
    expect(text).toContain('送达证据')
    expect(text).toContain('已合格')
    expect(text).toContain('已驳回：照片模糊，无法辨认包裹')
    // 签名 URL 到场才渲染照片；无 URL 的条目仍只展示凭证编号，不伪造图片
    expect(text).toContain('凭证 md-d1')
    const thumbs = wrapper.findAll('.v2-errand__evidence-thumb')
    expect(thumbs).toHaveLength(1)
    // FeigeImage 迁移后 src 落在组件内部 image 元素上
    expect(thumbs[0]!.find('.feige-img__img').attributes('src')).toBe('https://evidence.example/ev-p1.jpg')
    wrapper.unmount()
  })

  it('其他状态显示状态词直出；清单为空显示"暂无合格证据"', async () => {
    const { wrapper, vm } = await mountWallWith([
      evidenceItem({ evidenceId: 'ev-p9', stage: 'PICKUP', mediaId: 'md-p9', status: 'PENDING', capturedAt: undefined }),
    ])
    expect(vm.evidenceItemText({ stage: 'PICKUP', mediaId: 'md-p9', status: 'PENDING', createdAt: '2026-09-19T08:30:01Z' })).toContain('待核验')
    expect(wrapper.text()).toContain('待核验')

    const empty = await mountWallWith([], 'eo-ev-empty')
    expect(empty.wrapper.text()).toContain('暂无合格证据（如需核验请联系客服）')
    empty.wrapper.unmount()
    wrapper.unmount()
  })

  it('加载失败 → 显示真实失败文案 + 重试入口；重试成功后渲染清单，不做假数据', async () => {
    const { wrapper, vm } = await mountWithEvidence('eo-ev-err', new Error('boom'))
    const target = vm.visibleOrders[0] ?? {}
    expect(vm.evidenceErrorOf(target)).toBe('履约证据加载失败')
    expect(wrapper.text()).toContain('履约证据加载失败')
    expect(wrapper.findAll('button').filter((button) => button.text() === '重试加载证据')).toHaveLength(1)

    trade.getErrandOrderEvidence.mockResolvedValue({
      items: [evidenceItem({ evidenceId: 'ev-ok', stage: 'PICKUP', mediaId: 'md-ok', status: 'ACCEPTED' })],
      serverNow: '2026-09-19T09:30:00Z',
    })
    await vm.reloadEvidence(target)
    await flushPromises()
    expect(trade.getErrandOrderEvidence).toHaveBeenCalledTimes(2)
    expect(vm.evidenceErrorOf(target)).toBe('')
    expect(vm.evidenceGroupsOf(target)).toHaveLength(1)
    expect(wrapper.text()).toContain('凭证 md-ok')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 发布者重签收货码（V4 二批 regenerate）', () => {
  async function mountAwaitingPublisher(orderId = 'eo-rg'): Promise<{ wrapper: VueWrapper<unknown>; vm: ErrandVm }> {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: orderId, state: 'DELIVERED_AWAITING_CONFIRMATION' })]))
    const wrapper = await mountPage()
    await flushPromises()
    return { wrapper, vm: wrapper.vm as unknown as ErrandVm }
  }

  it('发布者待确认态渲染"换一个码"；成功 → 新码一次性弹窗（明示不再显示），不伪造"当前码"', async () => {
    const { wrapper, vm } = await mountAwaitingPublisher()
    expect(wrapper.findAll('button').filter((button) => button.text() === '换一个码')).toHaveLength(1)
    // 页面没有"当前码"展示路径：不回显原码，只提供换码 + 一次性弹窗
    expect(wrapper.text()).not.toContain('当前码')

    await vm.handleRegenerateReceiptCode(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.regenerateErrandReceiptCode).toHaveBeenCalledWith('eo-rg')
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      title: '新收货码',
      content: expect.stringContaining('2468'),
      showCancel: false,
    }))
    const content = (taro.showModal.mock.calls[0]?.[0] as { content: string }).content
    expect(content).toContain('请记好，关闭后可在骑手完成时使用')
    expect(vm.feedback).toBe('收货码已更换，旧码已失效')
    expect(vm.regeneratingOrderId).toBe('')
    wrapper.unmount()
  })

  it('429 冷却 → 显示"操作过于频繁，请稍后再试"，不弹新码', async () => {
    const { wrapper, vm } = await mountAwaitingPublisher()
    trade.regenerateErrandReceiptCode.mockRejectedValue(apiError('RATE_LIMITED', '收货码重生成过于频繁，请稍后再试', 429))
    await vm.handleRegenerateReceiptCode(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('操作过于频繁，请稍后再试')
    expect(wrapper.text()).toContain('操作过于频繁，请稍后再试')
    expect(taro.showModal).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('响应缺新码/其他失败 → 真实失败态；骑手待确认态不出现换码入口', async () => {
    const { wrapper, vm } = await mountAwaitingPublisher()
    trade.regenerateErrandReceiptCode.mockResolvedValue({ serverNow: '2026-09-19T08:00:01Z' })
    await vm.handleRegenerateReceiptCode(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('换码失败，请稍后重试')
    expect(taro.showModal).not.toHaveBeenCalled()
    wrapper.unmount()

    // 骑手视角同状态：只有提交收货码入口，没有换码按钮
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rg-r', state: 'DELIVERED_AWAITING_CONFIRMATION' })]))
    const riderPage = await mountPage()
    const riderVm = riderPage.vm as unknown as ErrandVm
    await riderVm.switchTab('RIDER')
    await flushPromises()
    expect(riderPage.findAll('button').filter((button) => button.text() === '换一个码')).toHaveLength(0)
    riderPage.unmount()
  })
})

describe('v2 跑腿订单页 · ?id= 详情（GET /errand/orders/{id}）', () => {
  it('详情直读单订单接口：成功 → success；404 → empty', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-2', role: 'PUBLISHER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-2', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.state).toBe('success')
    expect(vm.view).toBe('detail')
    expect(vm.order?.id).toBe('eo-2')
    expect(vm.role).toBe('PUBLISHER')
    expect(trade.getErrandOrder).toHaveBeenCalledWith('eo-2')
    wrapper.unmount()

    trade.getErrandOrder.mockReset()
    trade.getErrandOrder.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '订单不存在', 404))
    const notFound = await mountPage()
    expect((notFound.vm as unknown as ErrandVm).state).toBe('empty')
    notFound.unmount()
  })

  it('微信转发卡片：详情视图带服务类型+悬赏金额与单号路径；列表视图回落页根', async () => {
    // 列表视图（无 ?id=）：order 未加载，回落跑腿订单页
    const list = await mountPage()
    const buildList = taro.useShareAppMessage.mock.calls.at(-1)![0] as () => { title: string; path: string }
    expect(buildList()).toEqual({ title: '跑腿', path: '/v2/pages-trade/errand-order/index' })
    list.unmount()

    // 详情视图（?id=eo-2）：代取快递 · 悬赏：¥5.00，路径带单号
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-2', role: 'PUBLISHER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-2', state: 'ACCEPTED' }))
    const detail = await mountPage()
    const buildDetail = taro.useShareAppMessage.mock.calls.at(-1)![0] as () => { title: string; path: string }
    expect(buildDetail()).toEqual({ title: '代取快递 · 悬赏：¥5.00', path: '/v2/pages-trade/errand-order/index?id=eo-2' })
    detail.unmount()
  })

  it('骑手角色详情：接单成功 → 服务端状态回填 + 心跳启动', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-1', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-1', state: 'PAID' }))
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-1', state: 'ACCEPTED', rider: { authorId: 'r-1', handle: '骑手' } }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.role).toBe('RIDER')
    await vm.handleAccept(vm.order ?? {})
    await flushPromises()
    expect(vm.order?.state).toBe('ACCEPTED')
    expect(vm.feedback).toBe('接单成功')
    expect(vm.heartbeatRunning('eo-1')).toBe(true)
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · P2-12 定位心跳恢复（修好 P1-8 后 STALE 会真的产生）', () => {
  /** 取最近一次注册的生命周期回调（mock 只记录调用，不代为执行）。 */
  function lifecycleCallback(name: 'useDidShow' | 'useDidHide' | 'useUnload'): () => void {
    const call = taro[name].mock.calls.at(-1)
    return (call?.[0] ?? (() => undefined)) as () => void
  }

  it('详情页直读进行中订单即启动心跳（不再只在"接单成功"那一次启动）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-hb-d', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hb-d', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.heartbeatRunning('eo-hb-d')).toBe(true)
    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('切后台再返回（didHide → didShow）按服务端最新状态恢复上报', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-hb-s', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hb-s', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.heartbeatRunning('eo-hb-s')).toBe(true)

    // 切后台：全部停（原实现的唯一行为）
    lifecycleCallback('useDidShow')() // 页面首次显示：后续返回才会触发静默服务端刷新
    lifecycleCallback('useDidHide')()
    expect(vm.heartbeatRunning('eo-hb-s')).toBe(false)

    // 返回前台：必须恢复；否则骑手接个电话（>staleAfter 3 分钟）就会在服务端被判 STALE
    // → locationHealthy()=false → 自动完结被阻断、订单卡待确认。
    lifecycleCallback('useDidShow')()
    await flushPromises()
    expect(vm.heartbeatRunning('eo-hb-s')).toBe(true)

    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('非履约态（PAID）返回前台不启动心跳；重复 didShow 不叠加', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-hb-p', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hb-p', state: 'PAID' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.heartbeatRunning('eo-hb-p')).toBe(false)

    lifecycleCallback('useDidShow')()
    expect(vm.heartbeatRunning('eo-hb-p')).toBe(false)

    // 履约中重复 didShow：已在跑则不重启（节拍不被重置）
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hb-p', state: 'ACCEPTED' }))
    await vm.loadExisting()
    expect(vm.heartbeatRunning('eo-hb-p')).toBe(true)
    lifecycleCallback('useDidShow')()
    await flushPromises()
    expect(vm.heartbeatRunning('eo-hb-p')).toBe(true)

    vm.stopAllHeartbeats()
    wrapper.unmount()
  })

  it('页面隐藏时骑手订单列表请求迟到，不得重新启动位置心跳', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    vm.activeTab = 'RIDER'
    let resolveList!: (value: Record<string, unknown>) => void
    trade.listErrandOrders.mockImplementationOnce(() => new Promise((resolve) => { resolveList = resolve }))

    const pending = vm.loadOrders('RIDER')
    lifecycleCallback('useDidHide')()
    resolveList(page([errandOrder({ id: 'eo-hidden-list', state: 'ACCEPTED' })]))
    await pending

    expect(vm.heartbeatRunning('eo-hidden-list')).toBe(false)
    wrapper.unmount()
  })

  it('详情页后台刷新响应迟到，不得在页面仍隐藏时恢复位置心跳', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-hidden-detail', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hidden-detail', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.heartbeatRunning('eo-hidden-detail')).toBe(true)

    let resolveOrder!: (value: Record<string, unknown>) => void
    lifecycleCallback('useDidShow')()
    lifecycleCallback('useDidHide')()
    trade.getErrandOrder.mockImplementationOnce(() => new Promise((resolve) => { resolveOrder = resolve }))
    lifecycleCallback('useDidShow')()
    lifecycleCallback('useDidHide')()
    resolveOrder(errandOrder({ id: 'eo-hidden-detail', state: 'ACCEPTED' }))
    await flushPromises()

    expect(vm.heartbeatRunning('eo-hidden-detail')).toBe(false)
    wrapper.unmount()
  })

  it('接单请求在页面隐藏后成功返回，不得启动位置心跳', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-hidden-accept', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-hidden-accept', state: 'PAID' }))
    let resolveAccept!: (value: Record<string, unknown>) => void
    trade.acceptErrandOrder.mockImplementationOnce(() => new Promise((resolve) => { resolveAccept = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm

    const accepting = vm.handleAccept(vm.order ?? {})
    await flushPromises()
    lifecycleCallback('useDidHide')()
    resolveAccept(errandOrder({ id: 'eo-hidden-accept', state: 'ACCEPTED' }))
    await accepting

    expect(vm.heartbeatRunning('eo-hidden-accept')).toBe(false)
    wrapper.unmount()
  })

  it('页面卸载后详情回读迟到，不得重新启动位置心跳', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-unloaded-detail', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-unloaded-detail', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')()

    let resolveOrder!: (value: Record<string, unknown>) => void
    trade.getErrandOrder.mockImplementationOnce(() => new Promise((resolve) => { resolveOrder = resolve }))
    lifecycleCallback('useDidShow')()
    lifecycleCallback('useUnload')()
    resolveOrder(errandOrder({ id: 'eo-unloaded-detail', state: 'ACCEPTED' }))
    await flushPromises()

    expect(vm.heartbeatRunning('eo-unloaded-detail')).toBe(false)
    wrapper.unmount()
  })

  it('初始骑手列表读取挂起期间返回前台，旧列表响应不得覆盖新列表', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'RIDER' } } })
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    let resolveInitial!: (value: Record<string, unknown>) => void
    trade.listErrandOrders.mockImplementationOnce(() => new Promise((resolve) => { resolveInitial = resolve }))
    trade.listErrandOrders.mockResolvedValueOnce(page([errandOrder({ id: 'eo-list-latest', state: 'COMPLETED_MANUAL' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')()
    lifecycleCallback('useDidHide')()
    lifecycleCallback('useDidShow')()
    await flushPromises()
    resolveInitial(page([errandOrder({ id: 'eo-list-stale', state: 'ACCEPTED' })]))
    await flushPromises()

    expect(trade.listErrandOrders).toHaveBeenCalledTimes(2)
    expect(vm.riderOrders.map((order) => order.id)).toEqual(['eo-list-latest'])
    expect(vm.heartbeatRunning('eo-list-stale')).toBe(false)
    wrapper.unmount()
  })

  it('当前 tab 与路由默认不同且列表 loading 时返回前台，恢复当前 tab', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } }) // 路由默认 PUBLISHER
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')()
    await flushPromises()
    await vm.switchTab('RIDER')
    expect(vm.activeTab).toBe('RIDER')

    const listResolvers: Array<(value: Record<string, unknown>) => void> = []
    trade.listErrandOrders.mockImplementation(() => new Promise((resolve) => { listResolvers.push(resolve) }))
    const oldRequest = vm.loadOrders('RIDER')
    expect(vm.state).toBe('loading')
    lifecycleCallback('useDidHide')()
    lifecycleCallback('useDidShow')()
    await flushPromises()
    expect(listResolvers).toHaveLength(2)
    listResolvers[1](page([errandOrder({ id: 'eo-preserved-rider', state: 'COMPLETED_MANUAL' })]))
    await flushPromises()
    listResolvers[0](page([errandOrder({ id: 'eo-stale-rider', state: 'ACCEPTED' })]))
    await oldRequest
    await flushPromises()

    expect(vm.activeTab).toBe('RIDER')
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith({ role: 'RIDER', limit: 20 })
    expect(vm.riderOrders.map((order) => order.id)).toEqual(['eo-preserved-rider'])
    expect(vm.heartbeatRunning('eo-stale-rider')).toBe(false)
    wrapper.unmount()
  })

  it('接单广场 loading 时后台骑手资格失效，返回后显示资格闸而非永久 loading', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'OPEN' } } })
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')()
    await flushPromises()

    let resolveOpen!: (value: Record<string, unknown>) => void
    trade.listOpenErrandOrders.mockImplementationOnce(() => new Promise((resolve) => { resolveOpen = resolve }))
    const oldRequest = vm.loadOpenOrders()
    expect(vm.state).toBe('loading')
    lifecycleCallback('useDidHide')()
    trade.getMyRiderEligibility.mockResolvedValue({ eligible: false, reasons: ['资格已暂停'] })
    lifecycleCallback('useDidShow')()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(vm.showGate).toBe(true)
    resolveOpen(page([errandOrder({ id: 'eo-old-open', state: 'PAID' })]))
    await oldRequest

    expect(vm.riderGate).toBe('ineligible')
    expect(vm.showGate).toBe(true)
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('Vue 组件销毁后详情回读迟到，不得启动位置心跳', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-component-destroyed', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-component-destroyed', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')()

    let resolveOrder!: (value: Record<string, unknown>) => void
    trade.getErrandOrder.mockImplementationOnce(() => new Promise((resolve) => { resolveOrder = resolve }))
    lifecycleCallback('useDidShow')()
    wrapper.unmount()
    resolveOrder(errandOrder({ id: 'eo-component-destroyed', state: 'ACCEPTED' }))
    await flushPromises()

    expect(vm.heartbeatRunning('eo-component-destroyed')).toBe(false)
  })

  it('连续前台详情回读只接受最新请求，旧进行中状态不得覆盖新终态', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-detail-refresh-order', role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-detail-refresh-order', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')() // 首次显示，启用后续静默刷新

    const resolvers: Array<(value: Record<string, unknown>) => void> = []
    trade.getErrandOrder.mockImplementation(() => new Promise((resolve) => { resolvers.push(resolve) }))
    lifecycleCallback('useDidShow')()
    lifecycleCallback('useDidShow')()
    expect(resolvers).toHaveLength(2)

    resolvers[1](errandOrder({ id: 'eo-detail-refresh-order', state: 'COMPLETED_MANUAL' }))
    await flushPromises()
    resolvers[0](errandOrder({ id: 'eo-detail-refresh-order', state: 'ACCEPTED' }))
    await flushPromises()

    expect(vm.order?.state).toBe('COMPLETED_MANUAL')
    expect(vm.heartbeatRunning('eo-detail-refresh-order')).toBe(false)
    wrapper.unmount()
  })

  it('初始详情读取挂起期间切后台再返回，重读新状态并丢弃旧初始响应', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-initial-refresh', role: 'RIDER' } } })
    let resolveInitial!: (value: Record<string, unknown>) => void
    trade.getErrandOrder.mockImplementationOnce(() => new Promise((resolve) => { resolveInitial = resolve }))
    trade.getErrandOrder.mockResolvedValueOnce(errandOrder({ id: 'eo-initial-refresh', state: 'COMPLETED_MANUAL' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    lifecycleCallback('useDidShow')() // 页面首次显示，初始详情请求仍未返回
    lifecycleCallback('useDidHide')()
    lifecycleCallback('useDidShow')()
    await flushPromises()
    resolveInitial(errandOrder({ id: 'eo-initial-refresh', state: 'ACCEPTED' }))
    await flushPromises()

    expect(trade.getErrandOrder).toHaveBeenCalledTimes(2)
    expect(vm.order?.state).toBe('COMPLETED_MANUAL')
    expect(vm.heartbeatRunning('eo-initial-refresh')).toBe(false)
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 发布者去支付（UNPAID 支付意图）', () => {
  interface PayVm {
    publisherOrders: Array<Record<string, unknown>>
    handlePay: (order: Record<string, unknown>) => Promise<void>
    feedback: string
    actionOk: boolean
    feedbackOrderId: string
  }

  function unpaidOrder(): Record<string, unknown> {
    return { id: 'eo-pay-1', state: 'UNPAID', publisher: { authorId: 'u-1' } }
  }

  async function mountWithUnpaid(): Promise<{ wrapper: VueWrapper<unknown>; vm: PayVm }> {
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()
    const vm = wrapper.vm as unknown as PayVm
    vm.publisherOrders.push(unpaidOrder())
    await flushPromises()
    return { wrapper, vm }
  }

  beforeEach(() => {
    vi.clearAllMocks()
    taro.getStorageSync.mockReturnValue('')
    taro.getLocation.mockResolvedValue({ latitude: 30.6, longitude: 104.0, accuracy: 20 })
  })

  it('发起支付成功：payErrandOrder 调用后刷新订单并给正向反馈', async () => {
    const { wrapper, vm } = await mountWithUnpaid()
    trade.payErrandOrder.mockResolvedValue({ id: 'po-1', status: 'PAYING', channel: 'WALLET' })
    trade.getErrandOrder.mockResolvedValue({ ...unpaidOrder(), state: 'UNPAID' })
    await vm.handlePay(vm.publisherOrders[0] ?? {})
    expect(trade.payErrandOrder).toHaveBeenCalledWith('eo-pay-1', { idempotencyKey: expect.any(String), skipRetry: true })
    expect(vm.actionOk).toBe(true)
    expect(trade.getErrandOrder).toHaveBeenCalledWith('eo-pay-1')
    wrapper.unmount()
  })

  it('首响无收银台参数：轮询到 AUTHORIZED 后调起 requestPayment', async () => {
    const { wrapper, vm } = await mountWithUnpaid()
    trade.payErrandOrder.mockResolvedValue({ id: 'po-1', status: 'PAYING', channel: 'WECHAT' })
    money.getPayment.mockResolvedValue({
      id: 'po-1', status: 'PAYING', channel: 'WECHAT',
      gatewayParams: { timeStamp: '1758000000', nonceStr: 'n', package: 'prepay_id=p', signType: 'RSA', paySign: 's' },
    })
    taro.requestPayment.mockResolvedValue(undefined)
    trade.getErrandOrder.mockResolvedValue({ ...unpaidOrder(), state: 'UNPAID' })
    await vm.handlePay(vm.publisherOrders[0] ?? {})
    expect(money.getPayment).toHaveBeenCalledWith('po-1', { skipCache: true })
    expect(taro.requestPayment).toHaveBeenCalled()
    expect(trade.getErrandOrder).toHaveBeenCalledWith('eo-pay-1')
    wrapper.unmount()
  })

  it('渠道未装配 503：如实提示"托管支付渠道尚未接入"，不伪装成功', async () => {
    const { wrapper, vm } = await mountWithUnpaid()
    trade.payErrandOrder.mockRejectedValue(new V2ApiError({
      code: 'CAPABILITY_NOT_CONFIGURED', number: 10_008, httpStatus: 503,
      message: '该能力未在当前环境配置', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.handlePay(vm.publisherOrders[0] ?? {})
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('托管支付渠道尚未接入')
    wrapper.unmount()
  })

  it('渠道明确未配置且无支付单：重进页面及前台刷新不恢复成支付中，主动重试仍显示失败', async () => {
    const storage = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => storage.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => storage.set(key, value))
    taro.getStorageInfoSync.mockImplementation(() => ({ keys: [...storage.keys()] }))
    const { wrapper, vm } = await mountWithUnpaid()
    trade.payErrandOrder.mockRejectedValue(apiError('CAPABILITY_NOT_CONFIGURED', '支付渠道未配置', 503))
    await vm.handlePay(vm.publisherOrders[0] ?? {})
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('托管支付渠道尚未接入')
    wrapper.unmount()

    const reopened = await mountWithUnpaid()
    ;(taro.useDidShow.mock.calls.at(-1)?.[0] as (() => void) | undefined)?.()
    await flushPromises()
    expect(reopened.vm.feedback).not.toContain('支付中')
    expect(reopened.vm.actionOk).toBe(false)
    expect(money.getPayment).not.toHaveBeenCalled()
    await reopened.vm.handlePay(reopened.vm.publisherOrders[0] ?? {})
    expect(reopened.vm.feedback).toContain('托管支付渠道尚未接入')
    expect(reopened.vm.actionOk).toBe(false)
    expect(trade.payErrandOrder).toHaveBeenCalledTimes(2)
    reopened.wrapper.unmount()
    taro.getStorageInfoSync.mockReset()
  })

  it('状态已变化 409：提示刷新查看最新状态', async () => {
    const { wrapper, vm } = await mountWithUnpaid()
    trade.payErrandOrder.mockRejectedValue(new V2ApiError({
      code: 'TRADE_STATE_TRANSITION_DENIED', number: 10_409, httpStatus: 409,
      message: '订单当前不可支付', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.handlePay(vm.publisherOrders[0] ?? {})
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toContain('订单状态已变化')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 模板事件面与导航补测', () => {
  it('顶栏返回箭头走公共页头 FeigeTopbar：navigateBack 正常调用', async () => {
    taro.navigateBack.mockResolvedValue({})
    const wrapper = await mountPage()
    await flushPromises()
    const back = wrapper.find('.feige-topbar__back')
    expect(back.exists()).toBe(true)
    await back.trigger('tap')
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('发布 FAB 走 goPublish（行 965 句柄）：跳发布页', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const fab = wrapper.find('.v2-errand__fab')
    expect(fab.exists()).toBe(true)
    await fab.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/errand-publish/index' })
    wrapper.unmount()
  })

  it('列表"加载更多"走 loadMore（行 926 句柄）：带游标二次拉取', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-1', state: 'UNPAID' })], { nextCursor: 'cur-1', hasMore: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activeRole: string; more: boolean }
    await flushPromises()
    expect(vm.more).toBe(true)
    const moreView = wrapper.find('.v2-errand__more')
    expect(moreView.exists()).toBe(true)
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-2', state: 'UNPAID' })], { nextCursor: null, hasMore: false }))
    await moreView.trigger('tap')
    await flushPromises()
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cur-1', role: 'PUBLISHER' }))
    wrapper.unmount()
  })
})

describe('S19 在途与恢复', () => {
  it('骑手位置摘要首读失败后，订单刷新会重试同一只读查询', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      id: 's19-location',
      state: 'ACCEPTED',
      rider: { authorId: 'rider-1' },
    })]))
    trade.getErrandLocation.mockRejectedValueOnce(new Error('synthetic offline'))
      .mockResolvedValueOnce({
        orderId: 's19-location', status: 'ACTIVE', consented: true,
        displayLatitude: 31.2, displayLongitude: 121.5,
        lastReportAt: '2026-09-19T08:00:00Z',
      })
    const wrapper = await mountPage()
    try {
      expect(trade.getErrandLocation).toHaveBeenCalledTimes(1)
      await (wrapper.vm as unknown as ErrandVm).loadOrders('PUBLISHER')
      await flushPromises()
      expect(trade.getErrandLocation).toHaveBeenCalledTimes(2)
      expect(trade.getErrandLocation).toHaveBeenLastCalledWith('s19-location', { skipCache: true })
      expect(wrapper.text()).toContain('31.200, 121.500')
    } finally {
      wrapper.unmount()
    }
  })

  it('已送达订单刷新后重读首次失败的收货码', async () => {
    const id = 's19-receipt'
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id, role: 'PUBLISHER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({ id, state: 'DELIVERED_AWAITING_CONFIRMATION' }))
    trade.getErrandReceiptCode.mockRejectedValueOnce(new Error('synthetic offline'))
      .mockResolvedValueOnce({ code: '4816', serverNow: '2026-09-19T08:00:00Z' })
    const wrapper = await mountPage()
    try {
      expect(trade.getErrandReceiptCode.mock.calls).toEqual([[id]])
      await wrapper.get('.v2-errand__more').trigger('tap')
      await flushPromises()
      expect(trade.getErrandOrder).toHaveBeenCalledTimes(2)
      expect(trade.regenerateErrandReceiptCode).not.toHaveBeenCalled()
      expect(trade.getErrandReceiptCode.mock.calls).toEqual([[id], [id]])
      expect(wrapper.text()).toContain('4816')
    } finally {
      wrapper.unmount()
    }
  })

  it.each(['骑手已关闭在线接单', '学校暂停接单'])('%s时可查已接订单，广场继续受限', async (reason) => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, reasons: [reason] }))
    trade.listErrandOrders.mockImplementation(async ({ role }) => page(role === 'RIDER'
      ? [errandOrder({ id: 's19-own', state: 'ACCEPTED', pickupLocation: 'S19取货处' })] : []))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      await vm.switchTab('OPEN')
      await flushPromises()
      expect(vm.riderGate).toBe('ineligible')
      expect(trade.listOpenErrandOrders).not.toHaveBeenCalled()
      await vm.switchTab('RIDER')
      await flushPromises()
      expect(trade.listErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'RIDER' }))
      expect(wrapper.text()).toContain('S19取货处')
    } finally {
      wrapper.unmount()
    }
  })

  it('详情 role=RIDER 不能覆盖服务端本人是发布者的参与关系', async () => {
    const id = 's19-forged-role'
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id, role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({
      id,
      state: 'ACCEPTED',
      publisher: { authorId: 'payer', handle: '本人' },
      rider: { authorId: 'other-rider', handle: '其他骑手' },
    }))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      expect(vm.roleFor()).toBe('PUBLISHER')
      expect(wrapper.text()).not.toContain('确认取件')
      expect(trade.getErrandOrder).toHaveBeenCalledWith(id)
    } finally {
      wrapper.unmount()
    }
  })

  it('通知详情不带 role 时按服务端当前骑手关系恢复本人视角', async () => {
    const id = 's19-notification-no-role'
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({
      id,
      state: 'ACCEPTED',
      publisher: { authorId: 'other-publisher', handle: '发布者' },
      rider: { authorId: 'payer', handle: '当前骑手' },
    }))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      expect(vm.roleFor()).toBe('RIDER')
      expect(vm.heartbeatRunning(id)).toBe(true)
      expect(trade.acceptErrandOrder).not.toHaveBeenCalled()
    } finally {
      wrapper.unmount()
    }
  })

  it('交接后原骑手不能凭分享 role 继续作为当前履约骑手', async () => {
    const id = 's19-handoff-former-rider'
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id, role: 'RIDER' } } })
    trade.getErrandOrder.mockResolvedValue(errandOrder({
      id,
      state: 'ACCEPTED',
      publisher: { authorId: 'other-publisher', handle: '发布者' },
      rider: { authorId: 'new-rider', handle: '接手骑手' },
    }))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      expect(vm.state).toBe('empty')
      expect(vm.heartbeatRunning(id)).toBe(false)
      expect(wrapper.text()).not.toContain('确认取件')
    } finally {
      wrapper.unmount()
    }
  })

  it('上传凭证期间身份代次变化时，迟到媒体 ID 不回填且停止后续上传', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'RIDER' } } })
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    const target = errandOrder({
      id: 's19-upload-identity',
      state: 'PICKED_UP',
      rider: { authorId: 'payer', handle: '本人' },
      evidencePolicy: {
        pickup: { requirement: 'DISABLED', minCount: 0, maxCount: 0 },
        delivery: { requirement: 'OPTIONAL', minCount: 0, maxCount: 3 },
      },
    })
    trade.listErrandOrders.mockResolvedValue(page([target]))
    let resolveUpload!: (media: { id: string }) => void
    mediaApi.uploadMediaFile.mockImplementationOnce(() => new Promise((resolve) => { resolveUpload = resolve }))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      const uploading = vm.uploadProofs(target, ['tmp://old-user-a.jpg', 'tmp://old-user-b.jpg'])
      expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
      createTaroTokenStore().clear() // 模拟注销/换号：身份代次递增
      resolveUpload({ id: 'media-old-identity' })
      await uploading

      expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
      expect(vm.proofIdsByOrder['s19-upload-identity']).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('上传凭证期间订单进入下一状态时，旧阶段响应不进入凭证提交集合', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { tab: 'RIDER' } } })
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      id: 's19-upload-stage',
      state: 'PICKED_UP',
      rider: { authorId: 'payer', handle: '本人' },
      evidencePolicy: {
        pickup: { requirement: 'DISABLED', minCount: 0, maxCount: 0 },
        delivery: { requirement: 'OPTIONAL', minCount: 0, maxCount: 3 },
      },
    })]))
    let resolveUpload!: (media: { id: string }) => void
    mediaApi.uploadMediaFile.mockImplementationOnce(() => new Promise((resolve) => { resolveUpload = resolve }))
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as ErrandVm
      const target = vm.visibleOrders[0]!
      const uploading = vm.uploadProofs(target, ['tmp://delivery.jpg'])
      target.state = 'DELIVERED_AWAITING_CONFIRMATION'
      resolveUpload({ id: 'media-old-stage' })
      await uploading

      expect(vm.proofIdsByOrder['s19-upload-stage']).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })
})
