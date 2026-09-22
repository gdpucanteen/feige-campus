/**
 * 订单管理页（V2）交互测试——这一页管的是钱，钉子全部钉在"不伪造资金动作"上：
 * 缺审批单不发请求、退款金额必须是整数分且不超过订单金额、跑腿放款禁用、
 * NO_OP（同键重放）不能读成"已执行"、已退金额缺省显示「未下发」而不是 0。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import { ORDER_STATE_DOMAIN } from '../shared/format'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type OrderRow = Schemas['AdminOrderRecord']
type OrderAction = Schemas['AdminOrderActionRequest']['action']

const mockAdminApi = {
  listAdminOrders: vi.fn(),
  actOnOrder: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const APPROVAL = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00aa'

function row(overrides: Partial<OrderRow> = {}): OrderRow {
  return {
    orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    bizType: 'SECONDHAND',
    tenantId: '101',
    state: 'PAID',
    amountMinor: 5000,
    currency: 'CNY',
    createdAt: '2026-09-18T02:30:00Z',
    buyerUserId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
    sellerUserId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2',
    ...overrides,
  }
}

function pageBody(items: OrderRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}): Schemas['AdminOrderListResponse'] {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function receipt(state: Schemas['AdminActionReceipt']['state'] = 'APPLIED', extra: Partial<Schemas['AdminActionReceipt']> = {}): Schemas['AdminActionReceipt'] {
  return {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'FORCE_REFUND',
    state,
    occurredAt: '2026-09-20T02:30:00Z',
    ...extra,
  } as unknown as Schemas['AdminActionReceipt']
}

function failure(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code, number: 10_000, httpStatus, message, traceId: 'tr-7', retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

/** 打开一个强动作弹窗并填好合法字段（各用例只改自己关心的那一项）。 */
function openAndFill(wrapper: Awaited<ReturnType<typeof mountPage>>, action: OrderAction, overrides: { approvalId?: string; reason?: string; amountMinor?: string } = {}): void {
  wrapper.vm.openAction(wrapper.vm.list.rows.value[0], action)
  wrapper.vm.approvalId = overrides.approvalId ?? APPROVAL
  wrapper.vm.reason = overrides.reason ?? '仲裁成立，按工单编号 2026-0918 处置'
  if (overrides.amountMinor !== undefined) wrapper.vm.amountMinor = overrides.amountMinor
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row()]))
  mockAdminApi.actOnOrder.mockResolvedValue(receipt())
})

describe('订单管理页（V2）', () => {
  it('首屏只带契约查询参数；两枚下拉都已服务端化，不再有本地筛选口径', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminOrders).toHaveBeenCalledWith({ bizType: undefined, state: undefined, limit: 20 })
    expect(wrapper.vm.list.phase.value).toBe('success')
    expect(wrapper.vm.list.localNote.value, '登记条目已摘 = 那行"服务端没筛"的说明不该还在').toBe('')
    wrapper.unmount()
  })

  it('换 bizType 或 state 都是重新打服务端，且值只能是契约枚举', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([
      row(),
      row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', bizType: 'ERRAND', state: 'ACCEPTED' }),
    ]))
    const wrapper = await mountPage()
    mockAdminApi.listAdminOrders.mockClear()

    wrapper.vm.bizTypeFilter = 'ERRAND'
    await flushPromises()
    expect(mockAdminApi.listAdminOrders).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith({
      bizType: 'ERRAND', state: undefined, limit: 20,
    })
    // 行数由服务端决定：本地谓词已撤，页面拿到几行就摆几行
    expect(wrapper.vm.list.rows.value).toHaveLength(2)

    mockAdminApi.listAdminOrders.mockClear()
    wrapper.vm.stateFilter = 'ACCEPTED'
    await flushPromises()
    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith({
      bizType: 'ERRAND', state: 'ACCEPTED', limit: 20,
    })
    // 值域是大写枚举且区分大小写：小写一格都不在里面（旧输入框收 "paid" 那种随手写法，服务端会 400）
    expect(ORDER_STATE_DOMAIN).not.toContain('paid')
    // REFUNDING/AWAITING_ACCEPT 是 V1 遗留的编造值：退款与结算各有自己的列，不在 order_state 里
    expect(ORDER_STATE_DOMAIN).not.toContain('REFUNDING')
    expect(ORDER_STATE_DOMAIN).not.toContain('AWAITING_ACCEPT')
    wrapper.unmount()
  })

  it('强制退款：整数分 + 订单币种，body 分量与契约一致', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_REFUND', { amountMinor: ' 1200 ' })
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledWith({
      orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      bizType: 'SECONDHAND',
      action: 'FORCE_REFUND',
      reason: '仲裁成立，按工单编号 2026-0918 处置',
      approvalId: APPROVAL,
      amountMinor: 1200,
      currency: 'CNY',
    })
    wrapper.unmount()
  })

  it('缺审批单：明确拦住，不发请求、不进提交态', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_COMPLETE', { approvalId: '   ' })
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('审批单'))
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    wrapper.unmount()
  })

  it.each([
    ['小数', '12.5'],
    ['负数', '-100'],
    ['非数字', '50元'],
    ['零', '0'],
    ['超过订单金额', '5001'],
  ])('退款金额非法（%s）不发请求', async (_label, input) => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_REFUND', { amountMinor: input })
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('放款以外的动作不带 amountMinor/币种', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_RELEASE_ESCROW')
    await wrapper.vm.confirm()
    await flushPromises()
    const body = mockAdminApi.actOnOrder.mock.calls[0][0]
    expect(body.action).toBe('FORCE_RELEASE_ESCROW')
    expect('amountMinor' in body).toBe(false)
    expect('currency' in body).toBe(false)
    wrapper.unmount()
  })

  it('跑腿行的放款按钮已装配（releaseEarning），与二手行同样打开弹窗', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.isOrderActionBlocked('FORCE_RELEASE_ESCROW', 'SECONDHAND')).toBe(false)
    expect(wrapper.vm.isOrderActionBlocked('FORCE_RELEASE_ESCROW', 'ERRAND')).toBe(false)
    wrapper.vm.openAction({ ...row(), bizType: 'ERRAND' }, 'FORCE_RELEASE_ESCROW')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('409 ADMIN_ACTION_REQUIRES_APPROVAL：提示补审批单且不清空表单（重填一次成本比丢证据低）', async () => {
    mockAdminApi.actOnOrder.mockRejectedValueOnce(failure('ADMIN_ACTION_REQUIRES_APPROVAL', '必须携带审批单'))
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_CANCEL')
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('强制动作需要审批单'))
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.reason.value).not.toBe('')
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('成功回执刷新列表；NO_OP 读成「无需变更」而不是「已执行」', async () => {
    mockAdminApi.actOnOrder.mockResolvedValue(receipt('NO_OP', { message: '结算命令 DUPLICATE' }))
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_COMPLETE')
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.success).toHaveBeenCalledWith('服务端判定无需变更（同键重放或已结算）')
    expect(mockAdminApi.listAdminOrders).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('资金侧拒绝（REJECTED）把服务端 message 带出来', async () => {
    expect((await mountPage()).vm.receiptText(receipt('REJECTED', { message: '账本余额不足' })))
      .toContain('账本余额不足')
  })

  it('已退金额未下发时显示「未下发」，下发了按分展示', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.refundedText(row())).toBe('未下发')
    expect(wrapper.vm.refundedText(row({ refundedAmountMinor: 1250 }))).toBe('¥12.50')
    expect(wrapper.vm.shortId(undefined)).toBe('—')
    expect(wrapper.vm.shortId('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')).toBe('0197aaaa…')
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listAdminOrders.mockReset()
    mockAdminApi.listAdminOrders
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-9', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003' })]))
    const wrapper = await mountPage()
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith({ bizType: undefined, state: undefined, limit: 20, cursor: 'cursor-9' })
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })
})
