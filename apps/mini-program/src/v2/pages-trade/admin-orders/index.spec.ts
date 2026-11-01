/**
 * V2 管理员订单处置页用例：
 *  - 非管理员拒绝（如实"无权访问"，不发任何管理请求）；
 *  - 列表渲染（tab/bizType 进查询、状态字典、金额只读契约）；
 *  - 处置成功 → 动作体（approvalId+reason 必收）+ toast + 重拉当前页；
 *  - 失败原样上屏（契约信封 message 不吞不改写）；
 *  - 理由必填 / 审批单必填 / 退款整数分金额拦截（先挡住必然 400/409 的那一类）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, adminApi, identityApi } = vi.hoisted(() => ({
  taro: {
    navigateBack: vi.fn(),
    navigateTo: vi.fn(),
    showToast: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    getCurrentInstance: vi.fn(),
  },
  adminApi: {
    adminOrdersPager: vi.fn(),
    listAdminOrderApprovals: vi.fn(),
    adminActOnOrder: vi.fn(),
  },
  identityApi: {
    me: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: vi.fn() }))
vi.mock('../../services/api/admin', () => adminApi)
vi.mock('../../services/api/identity', () => identityApi)

/** 契约信封错误（errorTextOf 对 envelope 原样透出 message）。 */
function apiError(code: string, httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code, number: 10_009, httpStatus, message, traceId: 't',
    retryable: false, details: {}, envelope: true,
  })
}

/** AdminOrderRecord 形状（只读 admin 契约；字段名逐字对齐 openapi.yaml）。 */
function orderRow(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    orderId: '018f0000-0000-7000-8000-000000000001',
    bizType: 'SECONDHAND',
    tenantId: '101',
    state: 'PAID',
    amountMinor: 1800,
    currency: 'CNY',
    buyerUserId: '018f0000-0000-7000-8000-0000000000b1',
    sellerUserId: '018f0000-0000-7000-8000-0000000000s1',
    createdAt: '2026-10-30T08:00:00Z',
    ...overrides,
  }
}

/** adminOrdersPager 每次调用返回一个全新 pager（load() 重拉 = 新建一个），可按次断言刷新。 */
function mockPager(pages: Record<string, unknown>[][], hasMore = false): void {
  adminApi.adminOrdersPager.mockImplementation(() => {
    let index = 0
    return {
      next: vi.fn(() => {
        const items = pages[Math.min(index, pages.length - 1)] ?? []
        index += 1
        return Promise.resolve({ items, nextCursor: null, hasMore: index < pages.length || hasMore })
      }),
      collected: [],
      exhausted: index >= pages.length && !hasMore,
    }
  })
}

const APPROVAL_ID = '018f0000-0000-7000-8000-0000000000a1'

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

interface PageVm {
  state: string
  items: Record<string, unknown>[]
  accessChecked: boolean
  accessError: string
  isAdminViewer: boolean
  tab: string
  actionSheetVisible: boolean
  formVisible: boolean
  formError: string
  submitting: boolean
  reason: string
  approvalId: string
  amountInput: string
  approvalOptions: Record<string, unknown>[]
  openDispose: (row: Record<string, unknown>) => void
  onDisposeSelect: (key: string) => Promise<void>
  onStateFilterSelect: (value: string) => void
  confirmAction: () => Promise<void>
  prepare: () => { ok: boolean; body?: Record<string, unknown>; warning?: string }
  receiptText: (receipt: Record<string, unknown>) => string
  switchTab: (biz: 'SECONDHAND' | 'ERRAND') => Promise<void>
  stateLabel: (value: string) => string
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  identityApi.me.mockResolvedValue({
    userId: 'u-1', nickname: '管理员', role: 'PLATFORM_ADMIN', tenantId: '101',
  })
  mockPager([[]])
  adminApi.listAdminOrderApprovals.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
})

describe('v2 管理员订单处置页', () => {
  it('非管理员 → 渲染"无权访问"，不伪造空列表，也不发任何订单/审批请求', async () => {
    identityApi.me.mockResolvedValueOnce({ userId: 'u-2', nickname: '小明', role: 'STUDENT', tenantId: '101' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.accessChecked).toBe(true)
    expect(vm.isAdminViewer).toBe(false)
    expect(wrapper.text()).toContain('无权访问')
    expect(wrapper.text()).toContain('仅对管理员开放')
    expect(adminApi.adminOrdersPager).not.toHaveBeenCalled()
    expect(adminApi.listAdminOrderApprovals).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('me() 失败 → 错误态如实展示原因，不冒充"无权访问"也不冒充空列表', async () => {
    identityApi.me.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_001, httpStatus: 401, message: '登录已过期', traceId: 't',
      retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.accessError).toBe('登录已过期')
    expect(wrapper.text()).not.toContain('无权访问')
    expect(adminApi.adminOrdersPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('管理员 → 列表渲染：bizType 进查询、状态字典/金额按契约只读展示', async () => {
    mockPager([[orderRow(), orderRow({ orderId: '018f0000-0000-7000-8000-000000000002', state: 'DISPUTED', bizType: 'SECONDHAND' })]])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.isAdminViewer).toBe(true)
    expect(vm.state).toBe('success')
    expect(adminApi.adminOrdersPager).toHaveBeenCalledWith(
      expect.objectContaining({ bizType: 'SECONDHAND', limit: 20 }),
    )
    expect(wrapper.text()).toContain('018f0000…')
    expect(wrapper.text()).toContain('已支付')
    expect(wrapper.text()).toContain('¥18.00')
    expect(wrapper.text()).toContain('异议处理中')
    // 处置按钮在每一行都存在
    expect(wrapper.findAll('.v2-ado__dispose')).toHaveLength(2)
    wrapper.unmount()
  })

  it('tab 切换到跑腿 → 以 bizType=ERRAND 重拉；状态筛选进查询', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.switchTab('ERRAND')
    expect(adminApi.adminOrdersPager).toHaveBeenLastCalledWith(
      expect.objectContaining({ bizType: 'ERRAND' }),
    )
    vm.onStateFilterSelect('DISPUTED')
    await flushPromises()
    expect(adminApi.adminOrdersPager).toHaveBeenLastCalledWith(
      expect.objectContaining({ bizType: 'ERRAND', state: 'DISPUTED' }),
    )
    wrapper.unmount()
  })

  it('处置成功 → 动作体携带 approvalId+reason，toast + 重拉当前页（pager 第二次创建）', async () => {
    const row = orderRow()
    mockPager([[row]])
    adminApi.listAdminOrderApprovals.mockResolvedValue({
      items: [{ id: APPROVAL_ID, state: 'APPROVED', action: 'ORDER_FORCE_COMPLETE', targetId: row.orderId, requestedBy: '018f0000-0000-7000-8000-0000000000r1' }],
      nextCursor: null, hasMore: false,
    })
    adminApi.adminActOnOrder.mockResolvedValue({
      receiptId: 'r-1', action: 'FORCE_COMPLETE', state: 'APPLIED', auditLogId: 'a-1',
      occurredAt: '2026-11-01T00:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    const disposeButtons = wrapper.findAll('.v2-ado__dispose')
    await disposeButtons[0].trigger('tap')
    expect(vm.actionSheetVisible).toBe(true)
    await vm.onDisposeSelect('FORCE_COMPLETE')
    await flushPromises()

    // 审批单候选按「本单 + 当前动作 + APPROVED」拉取（与 PC 端同口径）
    expect(adminApi.listAdminOrderApprovals).toHaveBeenCalledWith({
      state: 'APPROVED', action: 'ORDER_FORCE_COMPLETE', targetId: row.orderId, limit: 100,
    })
    vm.reason = '客诉核实，卖家不发货'
    vm.approvalId = APPROVAL_ID
    await vm.confirmAction()
    await flushPromises()

    expect(adminApi.adminActOnOrder).toHaveBeenCalledTimes(1)
    expect(adminApi.adminActOnOrder.mock.calls[0][0]).toMatchObject({
      orderId: row.orderId,
      bizType: 'SECONDHAND',
      action: 'FORCE_COMPLETE',
      reason: '客诉核实，卖家不发货',
      approvalId: APPROVAL_ID,
    })
    expect(taro.showToast).toHaveBeenCalled()
    expect(vm.formVisible).toBe(false)
    // 成功后刷新当前页：初始 + 重拉
    expect(adminApi.adminOrdersPager).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('失败原样上屏：服务端信封 message 不吞不改写，留在表单错误行', async () => {
    const row = orderRow()
    mockPager([[row]])
    adminApi.adminActOnOrder.mockRejectedValueOnce(
      apiError('REFUND_INSUFFICIENT_BALANCE', 409, '可退余额不足，无法退款'),
    )
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDispose(row)
    await vm.onDisposeSelect('FORCE_REFUND')
    await flushPromises()
    vm.approvalId = APPROVAL_ID
    vm.reason = '买家付款未发货，全额退款'
    await vm.confirmAction()
    await flushPromises()

    expect(adminApi.adminActOnOrder).toHaveBeenCalledTimes(1)
    expect(vm.formError).toBe('可退余额不足，无法退款')
    expect(wrapper.text()).toContain('可退余额不足，无法退款')
    expect(vm.formVisible).toBe(true)
    wrapper.unmount()
  })

  it('理由必填拦截：空理由不发请求；理由 OK 但缺审批单同样拦截', async () => {
    const row = orderRow()
    mockPager([[row]])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDispose(row)
    await vm.onDisposeSelect('FORCE_CANCEL')
    await flushPromises()

    // 审批单已填、理由空白 → 理由拦截
    vm.approvalId = APPROVAL_ID
    vm.reason = '  '
    await vm.confirmAction()
    expect(adminApi.adminActOnOrder).not.toHaveBeenCalled()
    expect(vm.formError).toContain('至少 2 个字符')

    // 理由 OK、审批单空白 → 审批单拦截（服务端缺位即 409，本页不发这种请求）
    vm.reason = '重复下单，强制取消'
    vm.approvalId = ''
    await vm.confirmAction()
    expect(adminApi.adminActOnOrder).not.toHaveBeenCalled()
    expect(vm.formError).toContain('审批单')
    wrapper.unmount()
  })

  it('强制退款金额校验：非整数分 / 超过订单金额都拦在本地', async () => {
    const row = orderRow({ amountMinor: 1800 })
    mockPager([[row]])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openDispose(row)
    await vm.onDisposeSelect('FORCE_REFUND')
    await flushPromises()
    // 默认整单金额预填
    expect(vm.amountInput).toBe('1800')

    vm.approvalId = APPROVAL_ID
    vm.reason = '部分退款，双方协商一致'
    vm.amountInput = '10.5'
    await vm.confirmAction()
    expect(adminApi.adminActOnOrder).not.toHaveBeenCalled()
    expect(vm.formError).toContain('整数分')

    vm.amountInput = '1801'
    await vm.confirmAction()
    expect(adminApi.adminActOnOrder).not.toHaveBeenCalled()
    expect(vm.formError).toContain('¥18.00')

    vm.amountInput = '500'
    adminApi.adminActOnOrder.mockResolvedValueOnce({
      receiptId: 'r-2', action: 'FORCE_REFUND', state: 'APPLIED', auditLogId: 'a-2',
      occurredAt: '2026-11-01T00:00:00Z',
    })
    await vm.confirmAction()
    await flushPromises()
    expect(adminApi.adminActOnOrder.mock.calls[0][0]).toMatchObject({
      action: 'FORCE_REFUND', amountMinor: 500, currency: 'CNY',
    })
    wrapper.unmount()
  })

  it('回执文案：NO_OP 必须显式说"未产生新变更"，REJECTED 透出资金侧 detail', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.receiptText({ state: 'NO_OP' })).toContain('无需变更')
    expect(vm.receiptText({ state: 'REJECTED', message: '结算通道拒绝' })).toBe('资金侧拒绝：结算通道拒绝')
    expect(vm.receiptText({ state: 'APPLIED' })).toContain('APPLIED')
    wrapper.unmount()
  })
})
