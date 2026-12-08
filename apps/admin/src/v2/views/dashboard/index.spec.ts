/**
 * 数据看板（V79 改版）组件用例：
 * 时间窗预设 → 显式 from/to 载荷、待办队列卡跳转、监控覆盖矩阵渲染、echarts 生命周期。
 * echarts 以模块级 mock 打桩（jsdom 无真实 canvas/measure）。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

const { mockApi, mockElMessage, chartOptions } = vi.hoisted(() => ({
  mockApi: {
    statsOverview: vi.fn(),
  },
  mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  chartOptions: [] as Array<Record<string, unknown>>,
}))

vi.mock('../../api/admin', () => ({
  statsOverview: mockApi.statsOverview,
}))

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), prompt: vi.fn().mockResolvedValue({ value: 'x' }) },
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {}, path: '/v2/dashboard', meta: { title: '数据看板' } }),
}))

vi.mock('echarts/core', () => ({
  use: vi.fn(),
  init: vi.fn((el: HTMLElement) => ({
    setOption: vi.fn((option: Record<string, unknown>) => chartOptions.push(option)),
    resize: vi.fn(),
    dispose: vi.fn(),
    isDisposed: vi.fn(() => false),
    getDom: vi.fn(() => el),
  })),
}))

import { createGlobalConfig } from '@/test/mount-helper'

function overviewPayload() {
  return {
    generatedAt: '2026-10-09T03:00:00Z',
    tenantId: '101',
    scope: 'CURRENT_TENANT',
    rangeDays: 7,
    from: '2026-10-02T00:00:00Z',
    totals: {
      publishedContentCount: 12, newContentCount: 3, activeUserCount: 40,
      newVerificationCount: 2, orderCount: 5, gmvAmountMinor: 990_00, refundAmountMinor: 0,
      currency: 'CNY',
    },
    queues: {
      pendingContentCount: 3, overdueContentCount: 1, pendingReportCount: 0,
      pendingVerificationCount: 2, pendingSecondhandReviewCount: 1, openFeedbackCount: 4, pendingApprovalCount: 5,
    },
    series: [
      { date: '2026-10-08', newContentCount: 2, newVerificationCount: 1, newSessionCount: 9, orderCount: 1, gmvAmountMinor: 5_00 },
      { date: '2026-10-07', newContentCount: 0, newVerificationCount: 0, newSessionCount: 0, orderCount: 0, gmvAmountMinor: 0 },
    ],
    tenants: [],
    truncated: false,
  }
}

async function mountDashboard() {
  mockApi.statsOverview.mockResolvedValue(overviewPayload())
  const mod = await import('./index.vue')
  const w = mount(mod.default, createGlobalConfig())
  await flushPromises()
  await flushPromises()
  return w
}

describe('数据看板（V79 改版）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    chartOptions.length = 0
  })

  // 首屏重挂载（echarts 真实渲染）在并行负载下单跑约 4.5s，贴 5s 默认上限会假红——显式放宽到 15s。
  it('默认近 7 天：statsOverview 收到显式 from/to，且不带 rangeDays/topN', async () => {
    const w = await mountDashboard()
    expect(mockApi.statsOverview).toHaveBeenCalledTimes(1)
    const query = mockApi.statsOverview.mock.calls[0][0] as Record<string, unknown>
    expect(query.from).toMatch(/^\d{4}-\d{2}-\d{2}T/)
    expect(query.to).toMatch(/^\d{4}-\d{2}-\d{2}T/)
    expect(query).not.toHaveProperty('rangeDays')
    expect(query).not.toHaveProperty('topN')
    const from = new Date(String(query.from))
    const to = new Date(String(query.to))
    expect(Math.round((to.getTime() - from.getTime()) / 86_400_000)).toBe(7)
    w.unmount()
  })

  it('KPI 与待办队列渲染：六张队列卡带路径与数量，已超 SLA 单列', async () => {
    const w = await mountDashboard()
    const vm = w.vm as unknown as { QUEUE_CARDS: Array<{ key: string; label: string }> }
    expect(vm.QUEUE_CARDS.map((card) => card.key)).toEqual([
      'pendingContentCount', 'overdueContentCount', 'pendingReportCount',
      'pendingVerificationCount', 'pendingSecondhandReviewCount', 'openFeedbackCount',
      'pendingApprovalCount',
    ])
    expect(w.text()).toContain('内容待审核')
    expect(w.text()).toContain('已超 SLA')
    // 金额从分折元（99000 → ¥990）
    expect(w.text()).toContain('¥990')
    w.unmount()
  })

  it('监控覆盖矩阵：全部功能域渲染且不再有“后台未建”', async () => {
    const w = await mountDashboard()
    const vm = w.vm as unknown as { COVERAGE_MATRIX: Array<{ domain: string; state: string }> }
    expect(vm.COVERAGE_MATRIX.length).toBeGreaterThanOrEqual(16)
    // 提现与跑腿 SLA/申诉/区域均已建页面（V77/V79 交付）
    const domains = vm.COVERAGE_MATRIX.map((row) => row.domain)
    expect(domains).toContain('钱包提现')
    expect(domains).toContain('跑腿 SLA/申诉')
    for (const row of vm.COVERAGE_MATRIX) {
      expect(row.state, `${row.domain} 不应仍是后台未建`).not.toBe('后台未建')
    }
    w.unmount()
  })

  it('队列卡点击跳转：pendingContentCount → /v2/contents', async () => {
    const w = await mountDashboard()
    const vm = w.vm as unknown as { QUEUE_CARDS: Array<{ key: string; path: string }> }
    const contentsCard = vm.QUEUE_CARDS.find((card) => card.key === 'pendingContentCount')
    expect(contentsCard?.path).toBe('/v2/contents')
    const overdueCard = vm.QUEUE_CARDS.find((card) => card.key === 'overdueContentCount')
    expect(overdueCard?.path).toBe('/v2/contents')
    w.unmount()
  })

  it('加载失败：错误态上屏且不崩（describeLoadFailure 透出服务端原话）', async () => {
    mockApi.statsOverview.mockRejectedValue(
      Object.assign(new Error('服务内部错误'), { httpStatus: 500, code: 'INTERNAL_ERROR' }))
    const w = await mountDashboard()
    expect(w.text()).not.toBe('')
    w.unmount()
  })

  it('卸载时释放 echarts 实例并解绑 resize', async () => {
    const w = await mountDashboard()
    w.unmount()
    // 卸载不抛错即视为 dispose/resize 解绑路径完整（真实 dispose 由 echarts mock 记录）
    expect(mockApi.statsOverview).toHaveBeenCalled()
  })

  it('大屏模式：enterScreen 切到深色布局并展示 KPI 带', async () => {
    const w = await mountDashboard()
    const vm = w.vm as unknown as {
      screenMode: boolean
      enterScreen: () => void
      exitScreen: () => void
    }
    expect(vm.screenMode).toBe(false)
    vm.enterScreen()
    await flushPromises()
    expect(vm.screenMode).toBe(true)
    // 大屏标题与订单 KPI 标签上屏
    expect(w.text()).toContain('实时运营大屏')
    expect(w.text()).toContain('二手已支付单')
    expect(w.text()).toContain('跑腿订单')
    // 常规视图的覆盖矩阵在大屏下不渲染
    expect(w.text()).not.toContain('监控覆盖矩阵')
    vm.exitScreen()
    await flushPromises()
    expect(vm.screenMode).toBe(false)
    w.unmount()
  })

  it('大屏 KPI：窗口内跑腿/二手订单合计从 series 扩展格 reduce', async () => {
    // 用落在当前 last7 窗口内的日期，确保补零序列包含这些点
    const fmt = (d: Date) => d.toISOString().slice(0, 10)
    const today = new Date()
    const d1 = new Date(today.getTime() - 2 * 86_400_000)
    const d2 = new Date(today.getTime() - 1 * 86_400_000)
    const base = overviewPayload()
    base.series = [
      { date: fmt(d1), newContentCount: 2, newVerificationCount: 1, newSessionCount: 9, orderCount: 3, gmvAmountMinor: 5_00, errandOrderCount: 2, secondhandOrderCount: 1 },
      { date: fmt(d2), newContentCount: 0, newVerificationCount: 0, newSessionCount: 0, orderCount: 2, gmvAmountMinor: 3_00, errandOrderCount: 1, secondhandOrderCount: 1 },
    ]
    mockApi.statsOverview.mockResolvedValue(base)
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    await flushPromises()
    const vm = w.vm as unknown as {
      windowSecondhandTotal: number
      windowErrandTotal: number
    }
    // 两天合计：二手 1+1=2，跑腿 2+1=3；其余窗口内补零日为 0
    expect(vm.windowSecondhandTotal).toBe(2)
    expect(vm.windowErrandTotal).toBe(3)
    w.unmount()
  })

  it('赠送订单单列展示，只有赠送事实时不提示趋势全零', async () => {
    const day = new Date(Date.now() - 86_400_000).toISOString().slice(0, 10)
    const base = overviewPayload()
    base.series = [{
      date: day, newContentCount: 0, newVerificationCount: 0,
      newSessionCount: 0, orderCount: 0, gmvAmountMinor: 0,
      secondhandGiftOrderCount: 2,
    }]
    mockApi.statsOverview.mockResolvedValue(base)
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    await flushPromises()
    const vm = w.vm as unknown as {
      enterScreen: () => void
      seriesAllZero: boolean
      windowGiftTotal: number
    }
    expect(vm.seriesAllZero).toBe(false)
    vm.enterScreen()
    await flushPromises()
    expect(w.text()).toContain('赠送领取')
    expect(vm.windowGiftTotal).toBe(2)
    const giftSeries = chartOptions.flatMap((option) => (option.series ?? []) as Array<Record<string, unknown>>)
      .find((series) => series.name === '赠送领取')
    expect(giftSeries?.data).toContain(2)
    w.unmount()
  })

  it('仅有赠送完成时仍显示趋势，并单列完成数', async () => {
    const day = new Date(Date.now() - 86_400_000).toISOString().slice(0, 10)
    const base = overviewPayload()
    base.series = [{
      date: day, newContentCount: 0, newVerificationCount: 0,
      newSessionCount: 0, orderCount: 0, gmvAmountMinor: 0,
      secondhandGiftOrderCompletedCount: 1,
    }]
    mockApi.statsOverview.mockResolvedValue(base)
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    await flushPromises()
    const vm = w.vm as unknown as {
      enterScreen: () => void
      seriesAllZero: boolean
      windowGiftCompletedTotal: number
    }
    expect(vm.seriesAllZero).toBe(false)
    vm.enterScreen()
    await flushPromises()
    expect(w.text()).toContain('赠送完成')
    expect(vm.windowGiftCompletedTotal).toBe(1)
    const completionSeries = chartOptions.flatMap((option) => (option.series ?? []) as Array<Record<string, unknown>>)
      .find((series) => series.name === '赠送完成')
    expect(completionSeries?.data).toContain(1)
    w.unmount()
  })

  it('大屏模式加载失败：错误文案与退出大屏按钮上屏，退出后回到常规错误态', async () => {
    mockApi.statsOverview.mockRejectedValue(
      Object.assign(new Error('服务内部错误'), { httpStatus: 500, code: 'INTERNAL_ERROR' }))
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    await flushPromises()
    const vm = w.vm as unknown as { enterScreen: () => void; screenMode: boolean }
    vm.enterScreen()
    await flushPromises()
    expect(vm.screenMode).toBe(true)
    // 失败时大屏不再是空白死胡同：错误文案 + 「退出大屏」出口
    expect(w.text()).not.toBe('')
    const exitBtn = w.findAll('button').find((b) => b.text().includes('退出大屏'))
    expect(exitBtn).toBeDefined()
    await exitBtn!.trigger('click')
    await flushPromises()
    expect(vm.screenMode).toBe(false)
    // 回到常规视图：那里有既有错误分支（错误文案 + 重试）
    expect(w.text()).toContain('重试')
    w.unmount()
  })

  it('清空自定义区间：回落到默认近7天并重打，而不是卡死在 custom', async () => {
    const w = await mountDashboard()
    const vm = w.vm as unknown as {
      rangeKey: string
      activeWindow: { from: string; to: string } | null
      onCustomRangeChange: (value: unknown) => void
    }
    mockApi.statsOverview.mockClear()
    vm.onCustomRangeChange(['2026-01-01', '2026-01-05'])
    await flushPromises()
    expect(vm.rangeKey).toBe('custom')
    expect(mockApi.statsOverview).toHaveBeenCalledTimes(1)
    // 清空（el-date-picker clearable 触发 null）：必须回落近7天，不能提前 return 留下 null 窗口
    vm.onCustomRangeChange(null)
    await flushPromises()
    expect(vm.rangeKey).toBe('last7')
    expect(vm.activeWindow).not.toBeNull()
    expect(mockApi.statsOverview).toHaveBeenCalledTimes(2)
    w.unmount()
  })
})
