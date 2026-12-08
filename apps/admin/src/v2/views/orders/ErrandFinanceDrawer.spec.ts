import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'
import { V2ApiError } from '../../api/client'

const mockApi = vi.hoisted(() => ({
  getAdminErrandFinance: vi.fn(),
  listAdminErrandFinanceFacts: vi.fn(),
  getAdminErrandFinanceAction: vi.fn(),
}))
vi.mock('../../api/admin', () => mockApi)

type Schemas = components['schemas']
type Summary = Schemas['AdminErrandFinanceSummary']
type Fact = Schemas['AdminErrandFinanceFact']

function summary(orderId = 'order-1'): Summary {
  return {
    orderId, orderNo: orderId.replace('order-', 'E-2026-'), version: 7, serverNow: '2026-11-30T08:00:00Z',
    orderState: 'PAID', paymentState: 'PAID', settlementState: 'NOT_SETTLED', currency: 'CNY',
    feeMinor: 1200, paidMinor: 1200, refundedMinor: 0, fundingPath: 'DIRECT', sourceKind: 'NONE',
    sourceOrderId: undefined, pricingRevision: undefined, sourceFeeShare: undefined, currentRiderId: 'rider-1',
    riderIncomeDue: { minor: 900, currency: 'CNY' }, riderDebitAssessed: { minor: 0, currency: 'CNY' },
    walletRefundPosted: { minor: 0, currency: 'CNY' }, riderIncomePosted: { minor: 0, currency: 'CNY' },
    compensationPosted: { minor: 0, currency: 'CNY' }, riderDebitPosted: { minor: 0, currency: 'CNY' },
    sellerRecoveryStatus: 'UNVERIFIED', withdrawalAttribution: 'NO_ORDER_ALLOCATION',
    riderHistoryCoverage: 'CURRENT_CONFIRMED_HANDOFF_AND_RECORDED_MOVES',
  }
}

function fact(overrides: Partial<Fact> = {}): Fact {
  return {
    factType: 'PAYMENT', factId: 'receipt-1', scope: 'ERRAND_ORDER', state: 'CONFIRMED',
    occurredAt: '2026-11-29T08:00:00Z', amountMinor: 1200, currency: 'CNY', referenceId: 'ref-1',
    businessEventId: 'event-1', category: 'WECHAT', relatedRiderId: 'rider-1', channelReceiptId: 'channel-1',
    confirmedAt: '2026-11-29T08:01:00Z', paymentRefunded: { minor: 0, currency: 'CNY' },
    balanceSlot: 'AVAILABLE', compensationCaseId: 'case-1', compensationCaseState: 'OPEN', domainReceipt: 'RECORDED',
    ...overrides,
  }
}

async function mountDrawer(props: { modelValue?: boolean; orderId?: string; permitted?: boolean } = {}) {
  const mod = await import('./ErrandFinanceDrawer.vue')
  const wrapper = mount(mod.default, {
    ...createGlobalConfig({ stubs: {
      ElDrawer: {
        name: 'ElDrawer',
        props: ['modelValue'],
        emits: ['close', 'update:modelValue'],
        template: '<div v-if="modelValue" data-test="drawer"><slot /></div>',
      },
    } }),
    props: { modelValue: true, orderId: 'order-1', permitted: true, ...props },
  })
  await flushPromises()
  return wrapper
}

function valueFor(wrapper: Awaited<ReturnType<typeof mountDrawer>>, label: string): string | null | undefined {
  return wrapper.findAll('dt').find(term => term.text() === label)?.element.nextElementSibling?.textContent
}

beforeEach(() => {
  vi.resetAllMocks()
  mockApi.getAdminErrandFinance.mockResolvedValue(summary())
  mockApi.listAdminErrandFinanceFacts.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockApi.getAdminErrandFinanceAction.mockResolvedValue({ auditLogId: 'audit-1', action: 'ORDER_CLOSE', occurredAt: '2026-11-29T08:00:00Z' })
})

describe('跑腿财务事实抽屉', () => {
  it('显示摘要原始状态和金额，并区分本域登记供资与渠道票据收款', async () => {
    const wrapper = await mountDrawer()
    expect(mockApi.getAdminErrandFinance).toHaveBeenCalledWith('order-1')
    expect(wrapper.text()).toContain('E-2026-1')
    expect(valueFor(wrapper, '本域登记供资')).toBe('¥12.00')
    expect(valueFor(wrapper, '来源快照原始跑腿费')).toBe('未记录或未核实')
    expect(wrapper.text()).toContain('渠道实际收款以对应范围内已确认的支付票据为准')
    expect(wrapper.text()).toContain('未核实')
    expect(wrapper.text()).toContain('未分配到订单')
    wrapper.unmount()
  })

  it('来源快照跑腿费和来源整票金额按各自事实展示', async () => {
    mockApi.getAdminErrandFinance.mockResolvedValue({
      ...summary(), fundingPath: 'SOURCE_TICKET', sourceKind: 'SECONDHAND_ORDER',
      sourceOrderId: 'source-order', pricingRevision: 0, sourceFeeShare: { minor: 1234, currency: 'CNY' },
      sellerRecoveryStatus: 'NOT_APPLICABLE',
    } satisfies Summary)
    mockApi.listAdminErrandFinanceFacts.mockResolvedValue({
      items: [fact({ scope: 'SOURCE_TICKET', amountMinor: 5000 })], hasMore: false,
    })
    const wrapper = await mountDrawer()
    expect(valueFor(wrapper, '来源快照原始跑腿费')).toBe('¥12.34')
    expect(valueFor(wrapper, '本域登记供资')).toBe('¥12.00')
    expect(valueFor(wrapper, '支付票据金额')).toBe('¥50.00')
    expect(valueFor(wrapper, '事实范围')).toBe('来源整票 (SOURCE_TICKET)')
    expect(valueFor(wrapper, '来源计价版本')).toBe('0')
    expect(valueFor(wrapper, '已核实来源订单 ID')).toBe('source-order')
    wrapper.unmount()
  })

  it('按六种服务端 kind 读取分类事实并保留 cursor 加载更多', async () => {
    mockApi.listAdminErrandFinanceFacts.mockImplementation(async (_id, query) => query.kind === 'AUDIT'
      ? query.cursor
        ? { items: [fact({ factType: 'AUDIT', factId: 'audit-2' })], hasMore: false }
        : { items: [fact({ factType: 'AUDIT', factId: 'audit-1' })], nextCursor: 'page-2', hasMore: true }
      : { items: [], hasMore: false })
    const wrapper = await mountDrawer()
    for (const kind of ['PAYMENTS', 'REFUNDS', 'SETTLEMENTS', 'LEDGER', 'RIDERS', 'AUDIT']) {
      await wrapper.find(`[data-test="finance-kind-${kind}"]`).trigger('click')
      await flushPromises()
    }
    expect(mockApi.listAdminErrandFinanceFacts.mock.calls.map(([id, query]) => [id, query.kind]))
      .toEqual(['PAYMENTS', 'REFUNDS', 'SETTLEMENTS', 'LEDGER', 'RIDERS', 'AUDIT'].map(kind => ['order-1', kind]))
    await wrapper.find('[data-test="finance-load-more"]').trigger('click')
    await flushPromises()
    expect(mockApi.listAdminErrandFinanceFacts).toHaveBeenLastCalledWith('order-1',
      { kind: 'AUDIT', cursor: 'page-2', limit: 20 })
    expect(wrapper.text()).toContain('audit-1')
    expect(wrapper.text()).toContain('audit-2')
    expect(wrapper.find('[data-test="finance-load-more"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('空事实明确显示空态，读取失败提供可重试入口', async () => {
    mockApi.listAdminErrandFinanceFacts.mockRejectedValueOnce(new Error('network down'))
      .mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountDrawer()
    expect(wrapper.text()).toContain('network down')
    await wrapper.find('[data-test="finance-retry-facts"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="finance-empty"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('切单后旧摘要及事实响应不能回填当前订单', async () => {
    let resolveOld!: (value: Summary) => void
    let resolveOldFacts!: (value: Schemas['AdminErrandFinancePage']) => void
    mockApi.getAdminErrandFinance.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
      .mockResolvedValueOnce(summary('order-2'))
    mockApi.listAdminErrandFinanceFacts.mockImplementationOnce(() => new Promise(resolve => { resolveOldFacts = resolve }))
      .mockResolvedValueOnce({ items: [fact({ factId: 'current-order-payment' })], hasMore: false })
    const wrapper = await mountDrawer({ modelValue: true })
    await wrapper.setProps({ orderId: 'order-2' })
    await flushPromises()
    resolveOld(summary('order-1'))
    resolveOldFacts({ items: [fact({ factId: 'stale-order-payment' })], hasMore: false })
    await flushPromises()
    expect(wrapper.text()).toContain('E-2026-2')
    expect(wrapper.text()).not.toContain('E-2026-1')
    expect(wrapper.text()).toContain('current-order-payment')
    expect(wrapper.text()).not.toContain('stale-order-payment')
    wrapper.unmount()
  })

  it.each(['close', 'update:modelValue'] as const)('收到 %s 关闭事件时立即作废尚未返回的数据', async (event) => {
    let resolveSummary!: (value: Summary) => void
    mockApi.getAdminErrandFinance.mockImplementationOnce(() => new Promise(resolve => { resolveSummary = resolve }))
    const wrapper = await mountDrawer()
    wrapper.getComponent({ name: 'ElDrawer' }).vm.$emit(event, false)
    resolveSummary(summary())
    await flushPromises()
    expect(wrapper.text()).not.toContain('E-2026-1')
    await wrapper.setProps({ modelValue: false })
    expect(wrapper.find('[data-test="errand-finance-drawer"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('加载中显示进度，403 显示失败，恢复授权后可重试', async () => {
    let rejectSummary!: (cause: unknown) => void
    mockApi.getAdminErrandFinance.mockImplementationOnce(() => new Promise((_resolve, reject) => { rejectSummary = reject }))
    const wrapper = await mountDrawer()
    expect(wrapper.text()).toContain('正在读取财务事实')
    rejectSummary(new V2ApiError({
      code: 'ACCESS_DENIED', number: 10_000, httpStatus: 403, message: '无权访问该订单',
      traceId: 'trace-retry', retryable: false, details: {}, envelope: true,
    }))
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('无权访问该订单')
    await wrapper.get('[data-test="finance-retry-summary"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('E-2026-1')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('切类别时立即读取新 kind，旧类别迟包不能覆盖本页', async () => {
    let resolvePayments!: (value: Schemas['AdminErrandFinancePage']) => void
    mockApi.listAdminErrandFinanceFacts
      .mockImplementationOnce(() => new Promise(resolve => { resolvePayments = resolve }))
      .mockResolvedValueOnce({ items: [fact({ factId: 'current-refund', factType: 'REFUND' })], hasMore: false })
    const wrapper = await mountDrawer()
    await wrapper.get('[data-test="finance-kind-REFUNDS"]').trigger('click')
    await flushPromises()
    expect(mockApi.listAdminErrandFinanceFacts).toHaveBeenLastCalledWith('order-1', { kind: 'REFUNDS', limit: 20 })
    resolvePayments({ items: [fact({ factId: 'stale-payment' })], hasMore: false })
    await flushPromises()
    expect(wrapper.text()).toContain('current-refund')
    expect(wrapper.text()).not.toContain('stale-payment')
    wrapper.unmount()
  })

  it('AUDIT 只有显式动作才查结果，缺 outcome 显示历史未记录', async () => {
    mockApi.listAdminErrandFinanceFacts.mockResolvedValueOnce({ items: [], hasMore: false }).mockResolvedValueOnce({
      items: [fact({ factType: 'AUDIT', factId: 'audit-1', category: 'ORDER_CLOSE' })], nextCursor: null, hasMore: false,
    })
    mockApi.getAdminErrandFinanceAction.mockResolvedValueOnce({
      auditLogId: 'audit-1', action: 'ORDER_CLOSE', occurredAt: '2026-11-29T08:00:00Z',
    })
    const wrapper = await mountDrawer()
    expect(mockApi.getAdminErrandFinanceAction).not.toHaveBeenCalled()
    await wrapper.find('[data-test="finance-kind-AUDIT"]').trigger('click')
    await flushPromises()
    expect(mockApi.getAdminErrandFinanceAction).not.toHaveBeenCalled()
    await wrapper.find('[data-test="finance-read-audit-audit-1"]').trigger('click')
    await flushPromises()
    expect(mockApi.getAdminErrandFinanceAction).toHaveBeenCalledWith('order-1', 'audit-1')
    expect(valueFor(wrapper, '原审计动作')).toContain('ORDER_CLOSE')
    expect(wrapper.text()).toContain('2026-11-29T08:00:00Z')
    expect(wrapper.text()).toContain('历史未记录')
    wrapper.unmount()
  })

  it('审计结果读取失败后可针对该 auditLogId 重试', async () => {
    mockApi.listAdminErrandFinanceFacts.mockResolvedValueOnce({ items: [], hasMore: false }).mockResolvedValueOnce({
      items: [fact({ factType: 'AUDIT', factId: 'audit-retry', category: 'ORDER_CLOSE' })], hasMore: false,
    })
    mockApi.getAdminErrandFinanceAction.mockRejectedValueOnce(new Error('audit unavailable'))
      .mockResolvedValueOnce({
        auditLogId: 'audit-retry', action: 'ORDER_CLOSE', occurredAt: '2026-11-29T08:00:00Z', outcome: 'APPLIED',
      })
    const wrapper = await mountDrawer()
    await wrapper.find('[data-test="finance-kind-AUDIT"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-test="finance-read-audit-audit-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('audit unavailable')
    await wrapper.find('[data-test="finance-retry-audit-audit-retry"]').trigger('click')
    await flushPromises()
    expect(mockApi.getAdminErrandFinanceAction).toHaveBeenCalledTimes(2)
    expect(valueFor(wrapper, '原审计结论')).toContain('APPLIED')
    wrapper.unmount()
  })

  it('支付票据事实保留金额和渠道回执字段', async () => {
    mockApi.listAdminErrandFinanceFacts.mockResolvedValueOnce({ items: [fact()], nextCursor: null, hasMore: false })
    const wrapper = await mountDrawer()
    await wrapper.find('[data-test="finance-kind-PAYMENTS"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('channel-1')
    expect(wrapper.text()).toContain('event-1')
    expect(wrapper.text()).toContain('12.00')
    wrapper.unmount()
  })
})
