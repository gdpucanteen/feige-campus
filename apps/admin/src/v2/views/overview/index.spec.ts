/**
 * 运营概况页（V2）交互测试。
 *
 * 重点钉住这些诚实性事实：
 * 1. 时间窗预设/自定义永远发显式 from/to（本地日界换 UTC 时刻，契约注明成对给出时优先于 rangeDays）；
 * 2. 待办存量计数来自 stats/overview 的 queues，六格对齐契约字段；未下发显示 —，不编数字；
 * 3. 各待办队列的查询参数必须与契约一致（reviewOnly/status/state 都是真实服务端参数）；
 * 4. 举报没有服务端状态筛选，PENDING 是本地筛的，note 必须跟着出现；
 * 5. 队列之间用 allSettled 隔离——一个队列失败不能拖垮整页。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { isRfc3339 } from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']

const mockAdminApi = {
  statsOverview: vi.fn(),
  adminSystemHealth: vi.fn(),
  listAdminContents: vi.fn(),
  listAdminReports: vi.fn(),
  listAdminVerifications: vi.fn(),
  listSecondhandReviewQueue: vi.fn(),
  listFeedback: vi.fn(),
  listErrandRescueQueue: vi.fn(),
  listSecondhandDisputes: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)

// SSE 订阅在测试里截住：只拿事件回调/状态回调，不真发长连（重连定时器会污染用例）。
const mockReviewNotifications = { subscribeReviewNotifications: vi.fn() }
vi.mock('../../shared/reviewNotifications', () => mockReviewNotifications)

const mockElNotification = { info: vi.fn(), error: vi.fn() }
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>()
  return { ...actual, ElNotification: mockElNotification }
})

const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }) }))

const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function statsBody(overrides: Partial<Schemas['AdminStatsOverview']> = {}): Schemas['AdminStatsOverview'] {
  return {
    tenantId: '101',
    scope: 'CURRENT_TENANT',
    rangeDays: 7,
    generatedAt: '2026-10-08T03:00:00Z',
    from: '2026-10-01T16:00:00.000Z',
    truncated: false,
    totals: {
      publishedContentCount: 120,
      newContentCount: 33,
      activeUserCount: 456,
      newVerificationCount: 7,
      orderCount: 88,
      gmvAmountMinor: 1234500,
      currency: 'CNY',
    },
    tenants: [],
    queues: {
      pendingContentCount: 12,
      overdueContentCount: 3,
      pendingReportCount: 4,
      pendingVerificationCount: 5,
      pendingSecondhandReviewCount: 6,
      pendingApprovalCount: 8,
      openFeedbackCount: 7,
      openRescueTaskCount: 2,
      staleFeedbackCount: 2,
    },
    funnel: {
      listingCreatedCount: 100,
      orderCreatedCount: 40,
      orderPaidCount: 20,
      orderCompletedCount: 10,
      errandOrderCreatedCount: 80,
      errandOrderAcceptedCount: 60,
      errandOrderDeliveredCount: 45,
      errandOrderCompletedCount: 40,
    },
    series: [
      { date: '2026-10-07', newContentCount: 3, newVerificationCount: 1, newSessionCount: 40, newUserCount: 5, orderCount: 8, gmvAmountMinor: 15000 },
      { date: '2026-10-06', newContentCount: 0, newVerificationCount: 0, newSessionCount: 0, newUserCount: 0, orderCount: 0, gmvAmountMinor: 0 },
    ],
    ...overrides,
  }
}

function contentRow(overrides: Partial<Schemas['AdminContentRecord']> = {}): Schemas['AdminContentRecord'] {
  return {
    contentId: ID,
    tenantId: '101',
    kind: 'POST',
    state: 'UNDER_REVIEW',
    pinned: false,
    collapsed: false,
    title: '待审帖子标题',
    submittedAt: '2026-10-07T12:00:00Z',
    ...overrides,
  }
}

function reportRow(overrides: Partial<Schemas['AdminReport']> = {}): Schemas['AdminReport'] {
  return {
    id: ID,
    targetType: 'CONTENT',
    targetId: ID,
    reporterId: ID,
    reason: 'SPAM',
    status: 'PENDING',
    createdAt: '2026-10-07T09:00:00Z',
    ...overrides,
  }
}

function page<T>(items: T[]): { items: T[]; nextCursor: null; hasMore: boolean } {
  return { items, nextCursor: null, hasMore: false }
}

function disputeRow(overrides: Partial<Schemas['DisputeQueueRow']> = {}): Schemas['DisputeQueueRow'] {
  return {
    orderId: ID,
    orderNo: 'SH20261008001',
    listingId: ID,
    buyerId: ID,
    sellerId: ID,
    caseId: ID,
    claim: '货不对板',
    applicantId: ID,
    respondentId: ID,
    state: 'FILED',
    filedAt: '2026-10-07T04:00:00Z',
    evidenceDeadline: '2026-10-09T04:00:00Z',
    escrowReleased: false,
    paidAmountMinor: 19900,
    refundableCeilingMinor: 19900,
    currency: 'CNY',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

function lastStatsQuery(): { from?: string; to?: string; rangeDays?: number } {
  const calls = mockAdminApi.statsOverview.mock.calls
  return calls[calls.length - 1][0]
}

beforeEach(() => {
  vi.resetAllMocks()
  mockReviewNotifications.subscribeReviewNotifications.mockReturnValue({
    stop: vi.fn(),
    status: () => 'connecting',
  })
  mockAuthApi.me.mockResolvedValue({ nickname: '张运营' })
  mockAdminApi.statsOverview.mockResolvedValue(statsBody())
  mockAdminApi.adminSystemHealth.mockResolvedValue({
    generatedAt: '2026-10-08T03:00:00Z',
    server: {
      available: true, uptimeSeconds: 86_400, cpuCores: 4, loadAverage1m: 1.2,
      processCpuPercent: 12.5, heapUsedBytes: 512 * 1024 * 1024,
      heapMaxBytes: 1024 * 1024 * 1024, threadCount: 120,
    },
    database: {
      available: true, activeConnections: 3, idleConnections: 5, totalConnections: 10,
      pendingRequests: 0, sizeBytes: 8 * 1024 * 1024 * 1024,
    },
    storage: {
      available: true, objectCount: 1200, imageCount: 1000, usedBytes: 40 * 1024 * 1024 * 1024,
      capacityBytes: 100 * 1024 * 1024 * 1024, usedPercent: 40, avgDailyGrowthBytes: 1024 * 1024,
      projectedDaysToFull: 60_000,
    },
    cluster: {
      available: true, targetsUp: 11, targetsTotal: 12, cpuPercent: 34.5, memoryPercent: 61.2,
    },
  })
  mockAdminApi.listAdminContents.mockResolvedValue(page([contentRow()]))
  mockAdminApi.listAdminReports.mockResolvedValue(page([reportRow(), reportRow({ id: ID + '2', status: 'UPHELD' })]))
  mockAdminApi.listAdminVerifications.mockResolvedValue(page<Schemas['StudentVerification']>([
    {
      id: ID,
      status: 'PENDING',
      verificationType: 'STUDENT_CARD',
      studentNumberMasked: '2022****01',
      submittedAt: '2026-10-07T08:00:00Z',
    },
  ]))
  mockAdminApi.listSecondhandReviewQueue.mockResolvedValue(page<Schemas['SecondhandListing']>([
    {
      id: ID,
      seller: { authorId: ID, handle: '卖家甲', verification: 'VERIFIED' },
      title: '九成新自行车',
      priceAmountMinor: 19900,
      currency: 'CNY',
      state: 'REVIEWING',
      createdAt: '2026-10-07T07:00:00Z',
    },
  ]))
  mockAdminApi.listFeedback.mockResolvedValue(page<Schemas['Feedback']>([
    { id: ID, state: 'OPEN', category: 'BUG', content: '支付页白屏', createdAt: '2026-10-07T06:00:00Z' },
  ]))
  mockAdminApi.listErrandRescueQueue.mockResolvedValue(page<Schemas['AdminErrandOrderRow']>([
    {
      id: ID,
      orderNo: 'ER20261008001',
      state: 'DELIVERED_AWAITING_CONFIRMATION',
      blockReason: 'EVIDENCE_INCOMPLETE',
      riskLevel: 'HIGH',
      disputeStatus: 'NONE',
      publisherId: ID,
      rewardAmountMinor: 500,
      currency: 'CNY',
      createdAt: '2026-10-07T05:00:00Z',
      version: 1,
    },
  ]))
  mockAdminApi.listSecondhandDisputes.mockResolvedValue({
    items: [disputeRow(), disputeRow({ orderId: ID + '2' })],
    nextCursor: null,
    hasMore: true,
  })
})

describe('运营概况页（V2）', () => {
  // 首屏重挂载（echarts 真实渲染）在并行负载下单跑约 4.5s，贴 5s 默认上限会假红——显式放宽到 15s。
  it('首屏默认近7天：显式 from/to 优先于 rangeDays，六路队列参数逐一对齐契约', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.statsOverview).toHaveBeenCalledTimes(1)
    const query = lastStatsQuery()
    expect(Object.keys(query).sort()).toEqual(['from', 'to'])
    expect(isRfc3339(query.from)).toBe(true)
    expect(isRfc3339(query.to)).toBe(true)
    expect(Date.parse(query.to)).toBeGreaterThanOrEqual(Date.parse(query.from))
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({ reviewOnly: true, limit: 5 })
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledWith({ limit: 20 })
    expect(mockAdminApi.listAdminVerifications).toHaveBeenCalledWith({ status: 'PENDING', limit: 5 })
    expect(mockAdminApi.listSecondhandReviewQueue).toHaveBeenCalledWith({ state: 'REVIEWING', limit: 5 })
    expect(mockAdminApi.listFeedback).toHaveBeenCalledWith({ state: 'OPEN', limit: 5 })
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledWith({ limit: 5 })
    expect(mockAdminApi.listSecondhandDisputes).toHaveBeenCalledWith({ state: 'FILED', limit: 50 })
    expect(wrapper.vm.queues.length).toBe(6)
    wrapper.unmount()
  })

  it('KPI 卡渲染 totals 七项；缺省指标按未下发口径显示，不补造数字', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.kpiCards.map((c: { key: string }) => c.key))
      .toEqual(['activeUsers', 'newContent', 'publishedContent', 'newVerifications', 'orders', 'gmv', 'refund'])
    expect(wrapper.vm.kpiCards[0].value).toBe('456')
    expect(wrapper.vm.kpiCards[6].value).toBe('未下发')
    wrapper.unmount()
  })

  it('二手经营卡把普通付费成交、赠送订单和赠送完成量分别展示', async () => {
    mockAdminApi.statsOverview.mockResolvedValue(statsBody({
      series: [
        {
          date: '2026-10-07', newContentCount: 0, newVerificationCount: 0, newSessionCount: 0,
          newUserCount: 0, orderCount: 0, gmvAmountMinor: 0, currency: 'CNY',
          secondhandOrderCount: 2, secondhandGmvAmountMinor: 3000,
          secondhandGiftOrderCount: 3, secondhandGiftOrderCompletedCount: 1,
        },
      ],
    }))

    const wrapper = await mountPage()
    expect(wrapper.vm.bizSecondhand.todayOrdersText).toBe('2')
    expect(wrapper.vm.bizSecondhand.giftOrdersText).toBe('3')
    expect(wrapper.vm.bizSecondhand.giftCompletedText).toBe('1')
    wrapper.unmount()
  })

  it('指标字典：九项口径齐全，当前登录账号明确标为快照（不随窗口变化）', async () => {
    const wrapper = await mountPage()
    const dict = wrapper.vm.metricDictionary as Array<{ key: string; definition: string; source: string; window: string }>
    expect(dict.map((item) => item.key)).toEqual([
      'activeUsers', 'newContent', 'publishedContent', 'newVerifications',
      'orders', 'gmv', 'refund', 'newUser', 'newSession',
    ])
    expect(dict[0].window).toBe('快照')
    expect(dict[0].definition).toContain('不是窗口内活跃')
    expect(dict.find((item) => item.key === 'newUser')?.definition).toContain('新注册')
    expect(wrapper.vm.metricDictVisible).toBe(false)
    wrapper.vm.metricDictVisible = true
    await flushPromises()
    expect(wrapper.text()).toContain('指标字典')
    wrapper.unmount()
  })

  it('待办存量六格对齐 queues 契约字段：内容待审核最显眼，已超SLA>0 标红', async () => {
    const wrapper = await mountPage()
    const cards = wrapper.vm.queueCountCards
    expect(cards.map((c: { key: string }) => c.key)).toEqual([
      'pendingContentCount', 'overdueContentCount', 'pendingReportCount',
      'pendingVerificationCount', 'pendingSecondhandReviewCount', 'openFeedbackCount',
      'pendingApprovalCount',
    ])
    expect(cards.map((c: { count: number }) => c.count)).toEqual([12, 3, 4, 5, 6, 7, 8])
    expect(cards[0].prominent).toBe(true)
    expect(cards[1].danger).toBe(true)
    expect(cards[2].danger).toBe(false)
    wrapper.unmount()
  })

  it('转化漏斗：四步计数与相邻转化率；首步为 0 时比率为 —、宽度全 0 且不崩', async () => {
    const wrapper = await mountPage()
    const steps = wrapper.vm.funnelSteps
    expect(steps.map((step: { count: number }) => step.count)).toEqual([100, 40, 20, 10])
    expect(steps[1].rate).toBe('40.0%')
    expect(steps[3].rate).toBe('50.0%')
    expect(steps[0].width).toBe(100)
    expect(wrapper.text()).toContain('二手转化漏斗')
    wrapper.unmount()

    mockAdminApi.statsOverview.mockResolvedValue(statsBody({
      funnel: { listingCreatedCount: 0, orderCreatedCount: 0, orderPaidCount: 0, orderCompletedCount: 0 },
    }))
    const zero = await mountPage()
    expect(zero.vm.funnelSteps.every((step: { width: number }) => step.width === 0)).toBe(true)
    expect(zero.vm.funnelSteps[1].rate).toBe('—')
    expect(zero.text()).toContain('二手转化漏斗')
    zero.unmount()
  })

  it('跑腿履约漏斗：下单→接单→送达→完成四步与相邻转化率', async () => {
    const wrapper = await mountPage()
    const steps = wrapper.vm.errandFunnelSteps
    expect(steps.map((step: { count: number }) => step.count)).toEqual([80, 60, 45, 40])
    expect(steps[1].rate).toBe('75.0%')
    expect(steps[3].rate).toBe('88.9%')
    expect(wrapper.text()).toContain('跑腿履约漏斗')
    wrapper.unmount()
  })

  it('待审队列条目：点一条 = 带 contentId 深链到审核台那一条，而不是只跳列表', async () => {
    const wrapper = await mountPage()
    // 队列是 Promise.allSettled 之后才翻 phase，一轮 flushPromises 落不到渲染
    for (let pass = 0; pass < 4; pass += 1) await flushPromises()

    const queueItems = wrapper.findAll('[data-test="queue-item"]')
    expect(queueItems.length).toBeGreaterThan(0)
    // 队列数组顺序不是判据，逐条点、认出内容队列那一条
    let deepLinked = false
    for (const item of queueItems) {
      mockRouterPush.mockClear()
      await item.trigger('click')
      const hit = mockRouterPush.mock.calls
        .map((call) => call[0] as unknown)
        .find((arg) => typeof arg === 'object' && arg !== null
          && (arg as { path?: string }).path === '/v2/contents'
          && typeof (arg as { query?: Record<string, string> }).query?.contentId === 'string')
      if (hit !== undefined) {
        deepLinked = true
        break
      }
    }
    expect(deepLinked).toBe(true)
    wrapper.unmount()
  })

  it('待审/已超SLA 两枚计数卡带 state 收窄：点进去就是待审队列，不是全量列表', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-overview__queue-count')[0].trigger('click')
    expect(mockRouterPush).toHaveBeenCalledWith({ path: '/v2/contents', query: { state: 'UNDER_REVIEW' } })
    mockRouterPush.mockClear()
    await wrapper.findAll('.v2-overview__queue-count')[1].trigger('click')
    expect(mockRouterPush).toHaveBeenCalledWith({ path: '/v2/contents', query: { state: 'UNDER_REVIEW' } })
    wrapper.unmount()
  })

  it('存量计数卡可点击直达对应队列；queues 未下发时显示 — 并显式说明，不编数字', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-overview__queue-count')[3].trigger('click')
    expect(mockRouterPush).toHaveBeenCalledWith('/v2/verifications')
    wrapper.unmount()

    mockAdminApi.statsOverview.mockResolvedValue(statsBody({ queues: undefined, series: undefined }))
    const degraded = await mountPage()
    expect(degraded.vm.queueCountCards.every((c: { absent: boolean }) => c.absent)).toBe(true)
    expect(degraded.vm.seriesRows).toEqual([])
    expect(degraded.text()).toContain('服务端未下发队列存量计数（queues），上方计数显示为 —')
    degraded.unmount()
  })

  it('待办清零与窗口无事实：给一句确认与图表说明，而不是让人对着全 0 自己猜', async () => {
    mockAdminApi.statsOverview.mockResolvedValue(statsBody({
      queues: {
        pendingContentCount: 0, overdueContentCount: 0, pendingReportCount: 0,
        pendingVerificationCount: 0, pendingSecondhandReviewCount: 0, pendingApprovalCount: 0,
        openFeedbackCount: 0, openRescueTaskCount: 0, staleFeedbackCount: 0,
      },
      series: [
        {
          date: '2026-10-07', newContentCount: 0, newVerificationCount: 0, newSessionCount: 0,
          newUserCount: 0, orderCount: 0, gmvAmountMinor: 0, currency: 'CNY',
        },
        {
          date: '2026-10-08', newContentCount: 0, newVerificationCount: 0, newSessionCount: 0,
          newUserCount: 0, orderCount: 0, gmvAmountMinor: 0, currency: 'CNY',
        },
      ],
    }))
    mockAdminApi.listSecondhandDisputes.mockResolvedValue(page([]))
    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.vm.todoClear).toBe(true)
    expect(wrapper.find('[data-test="queue-clear"]').text()).toContain('待办已清空')
    expect(wrapper.vm.trendHasFacts).toBe(false)
    expect(wrapper.find('[data-test="trend-empty"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('客诉预警与二手仲裁两格：预警取服务端真数，仲裁计数只报取样下界（N+）', async () => {
    const wrapper = await mountPage()
    const cards = wrapper.vm.riskCards
    expect(cards.map((c: { key: string }) => c.key)).toEqual(['staleFeedback', 'pendingDispute'])
    expect(cards[0].value).toBe('2')
    expect(cards[0].danger).toBe(true)
    // 取样 2 条但 hasMore=true ⇒ 必须显示"2+"，不能把下界冒充成精确总数
    expect(cards[1].value).toBe('2+')

    const riskTiles = wrapper.findAll('.risk-card')
    expect(riskTiles.length).toBe(2)
    await riskTiles[0].trigger('click')
    expect(mockRouterPush).toHaveBeenCalledWith({ path: '/v2/feedback', query: { state: 'OPEN' } })
    mockRouterPush.mockClear()
    await riskTiles[1].trigger('click')
    expect(mockRouterPush).toHaveBeenCalledWith('/v2/disputes')
    wrapper.unmount()
  })

  it('按天明细：窗口内没发生事实的日期由前端补 0（契约约定）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.customRange = ['2026-10-05', '2026-10-09']
    await flushPromises()
    const rows = wrapper.vm.seriesRows
    const dates = rows.map((r: { date: string }) => r.date)
    // 起止两天固定落在窗口内，2026-10-08 没有服务端事实，必须补 0
    expect(dates).toContain('2026-10-07')
    const zeroed = rows.find((r: { date: string }) => r.date === '2026-10-08')
    expect(zeroed).toBeDefined()
    expect(zeroed.newContentCount).toBe(0)
    expect(zeroed.newUserCount).toBe(0)
    expect(zeroed.gmvText).toBe('¥0.00')
    const hit = rows.find((r: { date: string }) => r.date === '2026-10-07')
    expect(hit.newContentCount).toBe(3)
    expect(hit.newUserCount).toBe(5)
    expect(hit.gmvText).toBe('¥150.00')
    // 今日新增用户必须取 newUserCount（5），不能拿 newSessionCount（40）冒充
    const newUsersCard = wrapper.vm.todayCards.find((c: { key: string }) => c.key === 'newUsers')
    expect(newUsersCard.value).toBe('5')
    wrapper.unmount()
  })

  it('举报待裁决是本地筛选：只留 PENDING 行，note 必须说明', async () => {
    const wrapper = await mountPage()
    const reports = wrapper.vm.queues.find((q: { key: string }) => q.key === 'reports')
    expect(reports.items.length).toBe(1)
    expect(reports.items[0].tagText).toBe('PENDING')
    expect(reports.note).toContain('举报列表无服务端状态筛选：本地筛选最新')
    wrapper.unmount()
  })

  it('单个队列失败不拖垮整页：失败卡进 error 相位，其余照常', async () => {
    mockAdminApi.listAdminVerifications.mockRejectedValueOnce(new Error('403'))
    const wrapper = await mountPage()
    const verifications = wrapper.vm.queues.find((q: { key: string }) => q.key === 'verifications')
    const contents = wrapper.vm.queues.find((q: { key: string }) => q.key === 'contents')
    expect(verifications.phase).toBe('error')
    expect(verifications.errorText).not.toBe('')
    expect(contents.phase).toBe('success')
    expect(wrapper.vm.statsPhase).toBe('success')
    wrapper.unmount()
  })

  it('待办条目超过一屏宽度时截到 5 条，完整队列去对应页处理', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(
      page(Array.from({ length: 9 }, (_, i) => contentRow({ contentId: `${ID}${i}` }))))
    const wrapper = await mountPage()
    const contents = wrapper.vm.queues.find((q: { key: string }) => q.key === 'contents')
    expect(contents.items.length).toBe(5)
    wrapper.unmount()
  })

  it('昨天 = 昨天 00:00 → 今天 00:00（本地日界转 UTC 时刻）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.preset = 'yesterday'
    await flushPromises()
    const query = lastStatsQuery()
    expect(Object.keys(query).sort()).toEqual(['from', 'to'])
    const to = new Date(query.to)
    expect(query.to).toBe(new Date(to.getFullYear(), to.getMonth(), to.getDate()).toISOString())
    expect(query.from).toBe(new Date(to.getFullYear(), to.getMonth(), to.getDate() - 1).toISOString())
    wrapper.unmount()
  })

  it('今天 = 本地今天 00:00 → 现在；切窗口只重打指标、不动队列', async () => {
    const wrapper = await mountPage()
    mockAdminApi.statsOverview.mockClear()
    mockAdminApi.listAdminContents.mockClear()
    wrapper.vm.preset = 'today'
    await flushPromises()
    const query = lastStatsQuery()
    expect(Object.keys(query).sort()).toEqual(['from', 'to'])
    expect(Math.abs(Date.parse(query.to) - Date.now())).toBeLessThan(5_000)
    const to = new Date(query.to)
    expect(query.from).toBe(new Date(to.getFullYear(), to.getMonth(), to.getDate()).toISOString())
    expect(mockAdminApi.listAdminContents).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('自定义区间：起始 00:00 → 结束日 +1 天 00:00（终点不含），预设取消选中', async () => {
    const wrapper = await mountPage()
    wrapper.vm.customRange = ['2026-09-01', '2026-09-03']
    await flushPromises()
    expect(wrapper.vm.preset).toBe('')
    const query = lastStatsQuery()
    expect(query.from).toBe(new Date(2026, 8, 1).toISOString())
    expect(query.to).toBe(new Date(2026, 8, 4).toISOString())
    wrapper.unmount()
  })

  it('清空自定义回到默认近7天；预设与自定义都为空时回退内部 rangeDays', async () => {
    const wrapper = await mountPage()
    wrapper.vm.customRange = ['2026-09-01', '2026-09-03']
    await flushPromises()
    wrapper.vm.customRange = null
    await flushPromises()
    expect(wrapper.vm.preset).toBe('last7')
    expect(Object.keys(lastStatsQuery()).sort()).toEqual(['from', 'to'])

    wrapper.vm.preset = ''
    await wrapper.vm.reloadStats()
    expect(mockAdminApi.statsOverview).toHaveBeenLastCalledWith({ rangeDays: 7 })
    wrapper.unmount()
  })

  it('刷新按钮重打指标与全部队列；切预设只重打指标', async () => {
    const wrapper = await mountPage()
    mockAdminApi.statsOverview.mockClear()
    mockAdminApi.listAdminContents.mockClear()
    await wrapper.vm.reloadAll()
    expect(mockAdminApi.statsOverview).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledTimes(1)

    mockAdminApi.statsOverview.mockClear()
    mockAdminApi.listAdminContents.mockClear()
    wrapper.vm.preset = 'last30'
    await flushPromises()
    expect(Object.keys(lastStatsQuery()).sort()).toEqual(['from', 'to'])
    expect(mockAdminApi.listAdminContents).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('SSE 事件突发：debounce 合并成一轮队列刷新（而不是每条事件 6 个请求）', async () => {
    const wrapper = await mountPage()
    const handler = mockReviewNotifications.subscribeReviewNotifications.mock.calls[0][1] as (event: unknown) => void
    mockAdminApi.listAdminContents.mockClear()
    mockAdminApi.listAdminReports.mockClear()

    for (let i = 0; i < 5; i += 1) {
      handler({ type: 'admin.review.queue', tenantId: 101, contentId: `c-${i}` })
    }
    // 事件到达同步阶段：还没到 debounce 点，一个请求都不应发出
    expect(mockAdminApi.listAdminContents).not.toHaveBeenCalled()
    await new Promise((resolve) => setTimeout(resolve, 500))
    await flushPromises()
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminReports).toHaveBeenCalledTimes(1)
    expect(mockElNotification.info).toHaveBeenCalledTimes(5)
    wrapper.unmount()
  })

  it('队列刷新单飞：并发三次 reloadQueues 只跑两轮（首轮 + 尾随一轮）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminContents.mockClear()
    const vm = wrapper.vm as unknown as { reloadQueues: () => Promise<void> }
    await Promise.all([vm.reloadQueues(), vm.reloadQueues(), vm.reloadQueues()])
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('SSE 401：用受保护请求触发刷新/重登，恢复 true 才重连；失败时通知并停在 auth-failed', async () => {
    const wrapper = await mountPage()
    const handlers = mockReviewNotifications.subscribeReviewNotifications.mock.calls[0][2] as {
      onStatusChange?: (status: string) => void
      onAuthError?: () => Promise<boolean>
    }
    expect(handlers.onAuthError).toBeDefined()

    // 刷新成功：返回 true（订阅层据此自动重连）
    mockAuthApi.me.mockResolvedValueOnce({ nickname: '张运营' })
    await expect(handlers.onAuthError!()).resolves.toBe(true)

    // 刷新失败：返回 false 并给出可见告警，不再无限空转
    mockAuthApi.me.mockRejectedValueOnce(new Error('refresh failed'))
    await expect(handlers.onAuthError!()).resolves.toBe(false)
    expect(mockElNotification.error).toHaveBeenCalledTimes(1)

    handlers.onStatusChange?.('auth-failed')
    await flushPromises()
    expect((wrapper.vm as unknown as { reviewPushStatus: string }).reviewPushStatus).toBe('auth-failed')
    wrapper.unmount()
  })

  it('图片存储容量：MinIO 自动探测要标来源，写满按年显示（不出「10680 天」这种读不了的数）', async () => {
    mockAdminApi.adminSystemHealth.mockResolvedValue({
      generatedAt: '2026-10-08T03:00:00Z',
      server: {
        available: true, uptimeSeconds: 86_400, cpuCores: 4, loadAverage1m: 1.2,
        processCpuPercent: 12.5, heapUsedBytes: 512 * 1024 * 1024,
        heapMaxBytes: 1024 * 1024 * 1024, threadCount: 120,
      },
      database: {
        available: true, activeConnections: 3, idleConnections: 5, totalConnections: 10,
        pendingRequests: 0, sizeBytes: 8 * 1024 * 1024 * 1024,
      },
      storage: {
        available: true, objectCount: 17, imageCount: 12, usedBytes: 1_912_902,
        capacityBytes: 1_026_108_821_504, capacitySource: 'MINIO', freeBytes: 941_099_032_576,
        usedPercent: 0, avgDailyGrowthBytes: 96 * 1024, projectedDaysToFull: 10_682,
      },
      cluster: { available: true, targetsUp: 11, targetsTotal: 12, cpuPercent: 34.5, memoryPercent: 61.2 },
    })
    const wrapper = await mountPage()
    await flushPromises()

    const tiles = wrapper.vm.healthTiles as Array<{
      key: string
      rows: Array<{ label: string; value: string }>
      footnote?: string
    }>
    const storage = tiles.find((tile) => tile.key === 'storage')!
    expect(storage.rows.find((row) => row.label === '容量')?.value).toContain('自动探测')
    expect(storage.rows.find((row) => row.label === '容量')?.value).toContain('TB')
    expect(storage.footnote).toContain('年')
    expect(storage.footnote).not.toContain('10682')
    wrapper.unmount()
  })

  it('图片存储容量：配置与探测都没有时写「容量未接入」，不拿 0 算百分比', async () => {
    mockAdminApi.adminSystemHealth.mockResolvedValue({
      generatedAt: '2026-10-08T03:00:00Z',
      server: {
        available: true, uptimeSeconds: 86_400, cpuCores: 4, loadAverage1m: 1.2,
        processCpuPercent: 12.5, heapUsedBytes: 512 * 1024 * 1024,
        heapMaxBytes: 1024 * 1024 * 1024, threadCount: 120,
      },
      database: {
        available: true, activeConnections: 3, idleConnections: 5, totalConnections: 10,
        pendingRequests: 0, sizeBytes: 8 * 1024 * 1024 * 1024,
      },
      storage: {
        available: true, objectCount: 17, imageCount: 12, usedBytes: 1_912_902,
        capacityBytes: 0, capacitySource: null, freeBytes: null,
        usedPercent: null, avgDailyGrowthBytes: 96 * 1024, projectedDaysToFull: null,
      },
      cluster: { available: true, targetsUp: 11, targetsTotal: 12, cpuPercent: 34.5, memoryPercent: 61.2 },
    })
    const wrapper = await mountPage()
    await flushPromises()

    const tiles = wrapper.vm.healthTiles as Array<{
      key: string
      rows: Array<{ label: string; value: string }>
      progress: number | null
      footnote?: string
    }>
    const storage = tiles.find((tile) => tile.key === 'storage')!
    expect(storage.rows.find((row) => row.label === '容量')?.value).toBe('容量未接入')
    expect(storage.progress).toBeNull()
    expect(storage.footnote).toBe('容量未接入')
    wrapper.unmount()
  })
})
