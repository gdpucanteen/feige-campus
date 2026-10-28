/**
 * 资金流水（只读列表）交互测试——钉子钉在契约事实上：
 * 挂载即拉本校分录；sourceType/direction 筛选服务端化（改条件带参重查）；
 * hasMore 续取带游标、refresh 回首页；金额/事件键/红冲尾缀经列模板渲染出来。
 * 表格族组件用本地 stub（列槽位以固定行求值）：列渲染属 Element Plus 行为，
 * 这里钉的是"模板对行数据求值不炸 + 文案函数真实走到"。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type LedgerRow = Schemas['AdminFundsLedgerEntry']

const mockAdminApi = {
  listAdminFundsLedger: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

/** 列 stub 的求值行：每个用例按需指派（默认第一份 fixture）。 */
let stubRow: LedgerRow

function row(overrides: Partial<LedgerRow> = {}): LedgerRow {
  return {
    entryId: '0198aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    occurredAt: '2026-10-24T03:11:22Z',
    direction: 'CREDIT',
    slot: 'AVAILABLE',
    sourceType: 'PAYMENT_CAPTURE',
    businessEventId: 'payment:0198aaaa:capture',
    amountMinor: 2500,
    currency: 'CNY',
    balanceAfterMinor: 2500,
    accountTail: 'abcd1234',
    operatorTail: undefined,
    reversalOfTail: undefined,
    ...overrides,
  }
}

async function mountPage() {
  const FundsLedger = (await import('./funds-ledger.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(FundsLedger, { global: config })
}

describe('V2 资金流水', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
  })

  it('挂载即拉本校分录，列模板渲染金额/事件键/红冲尾缀（分格式化无歧义）', async () => {
    stubRow = row({ direction: 'DEBIT', sourceType: 'WITHDRAWAL', amountMinor: 1000, reversalOfTail: 'ffff0000' })
    mockAdminApi.listAdminFundsLedger.mockResolvedValue({
      items: [stubRow],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await flushPromises()

    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenCalledWith(
      expect.objectContaining({ sourceType: undefined, direction: undefined }))
    // 金额按分格式化（1000 分 = ¥10.00）；事件键与被冲分录尾缀都出现在列输出里
    expect(wrapper.text()).toContain('¥10.00')
    expect(wrapper.text()).toContain('payment:0198aaaa:capture')
    expect(wrapper.text()).toContain('ffff0000')
    wrapper.unmount()
  }, 20_000)

  it('筛选服务端化：改来源/方向带参重查，改回空值不带参数', async () => {
    mockAdminApi.listAdminFundsLedger.mockResolvedValue({ items: [row()], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    mockAdminApi.listAdminFundsLedger.mockClear()

    wrapper.vm.sourceTypeFilter = 'WITHDRAWAL'
    await flushPromises()
    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenLastCalledWith(
      expect.objectContaining({ sourceType: 'WITHDRAWAL' }))

    wrapper.vm.directionFilter = 'DEBIT'
    await flushPromises()
    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenLastCalledWith(
      expect.objectContaining({ sourceType: 'WITHDRAWAL', direction: 'DEBIT' }))

    wrapper.vm.directionFilter = ''
    await flushPromises()
    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenLastCalledWith(
      expect.objectContaining({ sourceType: 'WITHDRAWAL', direction: undefined }))
    wrapper.unmount()
  })

  it('hasMore 渲染"加载更多"入口；refresh 不带游标回首页', async () => {
    // 游标续取的管道行为（带游标/无游标守卫）由 useCursorList.spec 专职覆盖，
    // 这里只钉页面装配：入口随 hasMore 出现、refresh 是回首页的重新拉取。
    mockAdminApi.listAdminFundsLedger.mockResolvedValue({ items: [row()], nextCursor: 'cursor-1', hasMore: true })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-funds-ledger__more').exists()).toBe(true)

    mockAdminApi.listAdminFundsLedger.mockClear()
    wrapper.vm.refresh()
    await flushPromises()
    expect(mockAdminApi.listAdminFundsLedger).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminFundsLedger.mock.calls.at(-1)?.[0]).toMatchObject(
      { sourceType: undefined, direction: undefined })
    expect('cursor' in (mockAdminApi.listAdminFundsLedger.mock.calls.at(-1)?.[0] ?? {})).toBe(false)
    wrapper.unmount()
  })

  it('文案映射：方向/槽位/九枚来源走 i18n 词条且互不串格', async () => {
    mockAdminApi.listAdminFundsLedger.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      sourceTypeText: (value: LedgerRow['sourceType']) => string
      directionText: (value: LedgerRow['direction']) => string
      slotText: (value: LedgerRow['slot']) => string
    }
    expect(vm.directionText('CREDIT')).not.toBe(vm.directionText('DEBIT'))
    expect(vm.slotText('FROZEN')).not.toBe(vm.slotText('AVAILABLE'))
    const labels = (['OPENING', 'TOP_UP', 'PAYMENT_CAPTURE', 'REFUND', 'SETTLEMENT', 'WITHDRAWAL',
      'FREEZE', 'UNFREEZE', 'REVERSAL'] as const).map(vm.sourceTypeText)
    expect(new Set(labels).size).toBe(labels.length) // 九枚来源各说各话，不串格
    wrapper.unmount()
  })

  it('空页给空态；加载失败给错误态并可重试', async () => {
    mockAdminApi.listAdminFundsLedger.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    let wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('empty')
    expect(wrapper.find('.el-table').exists()).toBe(false)
    wrapper.unmount()

    mockAdminApi.listAdminFundsLedger.mockRejectedValueOnce(new Error('boom'))
    wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.text()).toContain('boom')
    wrapper.unmount()
  })
})
