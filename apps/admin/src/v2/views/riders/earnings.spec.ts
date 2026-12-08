/**
 * 骑手收益查看页（V2）交互测试。
 *
 * ADM-01（台账第 2 批）：骑手下拉此前写死 limit:100 且不续取——第 101 名起骑手在
 * 下拉里根本不存在，运营既搜不到也不知道名单被截。契约 GET /admin/errand/riders
 * 只有 cursor/limit/state（无关键字搜索，加参数要动契约），所以本页用 keyset 循环
 * 取全量 + filterable 前端过滤，并设页数上限做截断兜底：触顶仍有下一页时亮告警，
 * 绝不静默截断。这组测试钉的就是"续取到完、触顶必说"两个不变式。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']

const mockAdminApi = {
  listAdminRiders: vi.fn(),
  getAdminRiderEarnings: vi.fn(),
  getAdminRiderFinance: vi.fn(),
  listAdminErrandOrders: vi.fn(),
  getAdminErrandFinance: vi.fn(),
  listAdminErrandFinanceFacts: vi.fn(),
}
const mockPermissions = vi.hoisted(() => ({
  loaded: true,
  keys: ['errand.orders', 'trade.orders'],
}))
vi.mock('../../api/admin', () => mockAdminApi)
vi.mock('../../shared/permissions', () => ({
  usePermissions: () => ({ loaded: { value: mockPermissions.loaded }, has: (permission: string) => mockPermissions.keys.includes(permission) }),
}))

// element-plus 组件全量走 mount-helper 桩，这里只截 ElMessage 的调用断言
const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function rider(userId: string, handle = '骑手甲'): RiderRow {
  return {
    userId,
    handle,
    state: 'ACTIVE',
    qualificationLevel: 'BASIC',
    walletAvailableMinor: 12500,
    currency: 'CNY',
  }
}

function idAt(n: number): string {
  return `0197aaaa-7bbb-7ccc-8ddd-${String(n).padStart(12, '0')}`
}

/** 一页骑手 + keyset 游标尾巴。 */
function pageOf(items: RiderRow[], nextCursor: string | null, hasMore: boolean) {
  return { items, nextCursor, hasMore }
}

async function mountPage() {
  const mod = await import('./earnings.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockPermissions.loaded = true
  mockPermissions.keys = ['errand.orders', 'trade.orders']
  // 缺省：单页取完（hasMore=false），下拉拿到本页全部骑手且不亮截断
  mockAdminApi.listAdminRiders.mockResolvedValue(pageOf([rider(idAt(1))], null, false))
  mockAdminApi.getAdminRiderEarnings.mockResolvedValue({
    riderId: idAt(1),
    currency: 'CNY',
    lifetime: { incomeMinor: 12500, completedCount: 3 },
    walletAvailableMinor: 12500,
    walletFrozenMinor: 6789,
    withdrawals: [],
  } as Schemas['AdminRiderEarningsView'])
  mockAdminApi.getAdminRiderFinance.mockResolvedValue({
    riderId: idAt(1), pendingEarningMinor: 450, settledEarningMinor: 900,
    compensationMinor: 200, deductionMinor: 125, currency: 'CNY',
  } as Schemas['AdminErrandRiderFinanceSummary'])
  mockAdminApi.listAdminErrandOrders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.getAdminErrandFinance.mockResolvedValue({
    orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ab', orderNo: 'ERR-20261201-001', version: 1,
    serverNow: '2026-12-01T02:00:00Z', orderState: 'COMPLETED_MANUAL', paymentState: 'PAID', settlementState: 'SETTLED',
    currency: 'CNY', feeMinor: 500, paidMinor: 500, refundedMinor: 0, fundingPath: 'DIRECT', sourceKind: 'NONE',
    walletRefundPosted: { minor: 0, currency: 'CNY' }, riderIncomePosted: { minor: 300, currency: 'CNY' },
    compensationPosted: { minor: 0, currency: 'CNY' }, riderDebitPosted: { minor: 0, currency: 'CNY' },
    sellerRecoveryStatus: 'NOT_APPLICABLE', withdrawalAttribution: 'NO_ORDER_ALLOCATION', riderHistoryCoverage: 'CURRENT_CONFIRMED_HANDOFF_AND_RECORDED_MOVES',
  })
  mockAdminApi.listAdminErrandFinanceFacts.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
})

describe('骑手收益查看页（V2）— 骑手下拉名单完整性（ADM-01）', () => {
  it('单页取完：只发一次请求（limit=100、无游标），不亮截断', async () => {
    const wrapper = await mountPage()

    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledWith({ limit: 100, cursor: undefined })
    expect(wrapper.vm.riderOptions).toHaveLength(1)
    expect(wrapper.vm.ridersTruncated).toBe(false)
    wrapper.unmount()
  })

  it('keyset 续取：hasMore 页带上 nextCursor 继续取，名单跨页合并且不亮截断', async () => {
    mockAdminApi.listAdminRiders
      .mockResolvedValueOnce(pageOf([rider(idAt(1), '第 1 页骑手')], 'CUR-2', true))
      .mockResolvedValueOnce(pageOf([rider(idAt(2), '第 2 页骑手')], null, false))

    const wrapper = await mountPage()

    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listAdminRiders).toHaveBeenLastCalledWith({ limit: 100, cursor: 'CUR-2' })
    const options = wrapper.vm.riderOptions as RiderRow[]
    expect(options.map((r) => r.handle)).toEqual(['第 1 页骑手', '第 2 页骑手'])
    expect(wrapper.vm.ridersTruncated).toBe(false)
    wrapper.unmount()
  })

  it('截断兜底：连续触顶页数上限后停止取，明示名单不完整（绝不静默截断）', async () => {
    // 每页都还有下一页：模拟骑手规模超过安全上限的数据形态
    let call = 0
    mockAdminApi.listAdminRiders.mockImplementation(async () => {
      call += 1
      return pageOf([rider(idAt(call))], `CUR-${call + 1}`, true)
    })

    const wrapper = await mountPage()
    await flushPromises()

    const cap = wrapper.vm.RIDER_FETCH_PAGE_CAP as number
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledTimes(cap)
    expect((wrapper.vm.riderOptions as RiderRow[])).toHaveLength(cap)
    expect(wrapper.vm.ridersTruncated).toBe(true)
    // 页面常驻告警（el-alert 桩渲染 .el-alert 容器），不是一闪而过的 toast
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    wrapper.unmount()
  })

  it('名单接口失败：下拉为空、不亮截断，错误浮层如实提示（不伪装成空名单）', async () => {
    mockAdminApi.listAdminRiders.mockRejectedValue(new Error('network down'))

    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.vm.riderOptions).toHaveLength(0)
    expect(wrapper.vm.ridersTruncated).toBe(false)
    expect(mockElMessage.error).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('选中骑手即取收益看板（下拉值进 earnings 端点）', async () => {
    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()

    expect(mockAdminApi.getAdminRiderEarnings).toHaveBeenCalledWith(idAt(1))
    expect((wrapper.vm.earnings as unknown as { riderId: string }).riderId).toBe(idAt(1))
    wrapper.unmount()
  })

  it('仅有 trade.orders 权限时读取跨订单资金汇总，摘要按骑手切换且不复用旧骑手响应', async () => {
    let resolveOld: (value: Schemas['AdminErrandRiderFinanceSummary']) => void = () => undefined
    mockAdminApi.getAdminRiderFinance
      .mockReturnValueOnce(new Promise((resolve) => { resolveOld = resolve }) as never)
      .mockResolvedValueOnce({ riderId: idAt(2), pendingEarningMinor: 0, settledEarningMinor: 200,
        compensationMinor: 0, deductionMinor: 0, currency: 'CNY' } as never)

    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(2)
    await flushPromises()
    expect(mockAdminApi.getAdminRiderFinance).toHaveBeenCalledWith(idAt(1))
    expect(mockAdminApi.getAdminRiderFinance).toHaveBeenCalledWith(idAt(2))
    expect(wrapper.vm.riderFinanceSummary?.riderId).toBe(idAt(2))

    resolveOld({ riderId: idAt(1), pendingEarningMinor: 450, settledEarningMinor: 900,
      compensationMinor: 200, deductionMinor: 125, currency: 'CNY' })
    await flushPromises()
    expect(wrapper.vm.riderFinanceSummary?.riderId).toBe(idAt(2))
    wrapper.unmount()
  })

  it('选中骑手后按 riderId 加载近期跑腿订单，明细可用于单笔财务核对', async () => {
    const orderId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ab'
    mockAdminApi.listAdminErrandOrders.mockResolvedValue({
      items: [{ id: orderId, orderNo: 'ERR-20261201-001', state: 'COMPLETED_MANUAL', createdAt: '2026-12-01T02:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })

    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()

    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledWith({ riderId: idAt(1), limit: 20 })
    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual(['ERR-20261201-001'])
    wrapper.vm.openOrderFinance(orderId)
    expect(wrapper.vm.financeOrderId).toBe(orderId)
    expect(wrapper.vm.financeVisible).toBe(true)
    await flushPromises()
    expect(mockAdminApi.getAdminErrandFinance).toHaveBeenCalledWith(orderId)
    expect(mockAdminApi.listAdminErrandFinanceFacts).toHaveBeenCalledWith(orderId, { kind: 'PAYMENTS', limit: 20 })
    wrapper.unmount()
  })

  it('无 errand.orders 权限时不请求订单', async () => {
    mockPermissions.keys = ['trade.orders']
    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('缺少 trade.orders 权限时不请求骑手跨订单资金汇总', async () => {
    mockPermissions.keys = ['errand.orders']
    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    expect(mockAdminApi.getAdminRiderFinance).not.toHaveBeenCalled()
    expect(wrapper.vm.riderFinanceSummary).toBeNull()
    wrapper.unmount()
  })

  it('只有订单列表权限时不允许打开财务抽屉', async () => {
    mockPermissions.keys = ['errand.orders']
    const wrapper = await mountPage()
    wrapper.vm.openOrderFinance('0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ab')
    expect(wrapper.vm.financeVisible).toBe(false)
    wrapper.unmount()
  })

  it('资金汇总失败可独立重试，重试成功后清除错误', async () => {
    mockAdminApi.getAdminRiderFinance
      .mockRejectedValueOnce(new Error('finance summary unavailable'))
      .mockResolvedValueOnce({ riderId: idAt(1), pendingEarningMinor: 450, settledEarningMinor: 900,
        compensationMinor: 200, deductionMinor: 125, currency: 'CNY' } as never)
    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    expect(wrapper.vm.financeSummaryError).toContain('finance summary unavailable')

    wrapper.vm.retryRiderFinanceSummary()
    await flushPromises()
    expect(wrapper.vm.financeSummaryError).toBe('')
    expect(wrapper.vm.riderFinanceSummary?.pendingEarningMinor).toBe(450)
    expect(mockAdminApi.getAdminRiderFinance).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('近期订单游标追加且骑手切换后旧响应不能覆盖新名单', async () => {
    const oldOrder = 'ERR-OLD-RIDER'
    const newOrder = 'ERR-NEW-RIDER'
    let resolveOld: (page: { items: Array<{ id: string; orderNo: string }>; nextCursor: null; hasMore: false }) => void = () => undefined
    mockAdminApi.listAdminErrandOrders
      .mockReturnValueOnce(new Promise((resolve) => { resolveOld = resolve }) as never)
      .mockResolvedValueOnce({
        items: [{ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ac', orderNo: newOrder }], nextCursor: 'ORDERS-CURSOR-2', hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [{ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ad', orderNo: 'ERR-NEXT-PAGE' }], nextCursor: null, hasMore: false,
      })

    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(2)
    await flushPromises()
    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual([newOrder])

    resolveOld({ items: [{ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00ae', orderNo: oldOrder }], nextCursor: null, hasMore: false })
    await flushPromises()
    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual([newOrder])

    wrapper.vm.loadMoreRiderOrders()
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith({ riderId: idAt(2), limit: 20, cursor: 'ORDERS-CURSOR-2' })
    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual([newOrder, 'ERR-NEXT-PAGE'])
    wrapper.unmount()
  })

  it('后续订单页失败时保留已读行，重试仍使用原游标', async () => {
    mockAdminApi.listAdminErrandOrders
      .mockResolvedValueOnce({
        items: [{ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00af', orderNo: 'ERR-FIRST-PAGE' }], nextCursor: 'ORDER-CURSOR-2', hasMore: true,
      })
      .mockRejectedValueOnce(new Error('temporary order list failure'))
      .mockResolvedValueOnce({
        items: [{ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00b0', orderNo: 'ERR-RETRY-PAGE' }], nextCursor: null, hasMore: false,
      })

    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()
    wrapper.vm.loadMoreRiderOrders()
    await flushPromises()

    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual(['ERR-FIRST-PAGE'])
    expect(wrapper.vm.ordersError).toContain('temporary order list failure')
    wrapper.vm.retryRiderOrders()
    await flushPromises()

    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith({ riderId: idAt(1), limit: 20, cursor: 'ORDER-CURSOR-2' })
    expect((wrapper.vm.riderOrders as Array<{ orderNo: string }>).map((row) => row.orderNo)).toEqual(['ERR-FIRST-PAGE', 'ERR-RETRY-PAGE'])
    expect(wrapper.vm.ordersError).toBe('')
    wrapper.unmount()
  })

  it('收益面板分别显示已结收入、可用余额和冻结余额', async () => {
    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1)
    await flushPromises()

    expect(wrapper.text()).toContain('¥125.00')
    expect(wrapper.text()).toContain('¥67.89')
    expect(wrapper.text()).toContain('冻结')
    expect(wrapper.text()).toContain('¥4.50')
    expect(wrapper.text()).toContain('¥9.00')
    expect(wrapper.text()).toContain('¥2.00')
    expect(wrapper.text()).toContain('¥1.25')
    wrapper.unmount()
  })

  it('快速连切骑手：慢的旧收益响应不得覆盖新骑手的面板（请求代次守卫）', async () => {
    let resolveA: (value: Schemas['AdminRiderEarningsView']) => void = () => undefined
    const slowA = new Promise<Schemas['AdminRiderEarningsView']>((resolve) => { resolveA = resolve })
    mockAdminApi.getAdminRiderEarnings
      .mockReturnValueOnce(slowA as never)
      .mockResolvedValue({
        riderId: idAt(2), currency: 'CNY',
        lifetime: { incomeMinor: 99, completedCount: 1 }, withdrawals: [],
      } as never)

    const wrapper = await mountPage()
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(1) // A：响应慢
    await flushPromises() // 同 tick 连改两次会被 watcher 合并成一次——先让 A 这一拍真正发出请求
    ;(wrapper.vm as { selectedRiderId: { value: string } }).selectedRiderId = idAt(2) // B：先回
    await flushPromises()
    expect((wrapper.vm.earnings as unknown as { riderId: string }).riderId).toBe(idAt(2))

    resolveA({ riderId: idAt(1), currency: 'CNY', lifetime: { incomeMinor: 1, completedCount: 0 }, withdrawals: [] }) // A 的旧响应后到
    await flushPromises()
    // 旧骑手的收益不得盖到当前骑手的面板上（金额面板盖错人比加载慢更糟）
    expect((wrapper.vm.earnings as unknown as { riderId: string }).riderId).toBe(idAt(2))
    wrapper.unmount()
  })
})
