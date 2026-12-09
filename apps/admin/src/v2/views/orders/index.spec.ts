/**
 * 订单管理页（V2）交互测试——这一页管的是钱，钉子全部钉在"不伪造资金动作"上：
 * 缺审批单不发请求、退款金额必须是整数分且不超过订单金额、跑腿放款禁用、
 * NO_OP（同键重放）不能读成"已执行"、已退金额缺省显示「未下发」而不是 0。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, reactive } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError, type CursorPage } from '../../api/client'
import { ORDER_STATE_DOMAIN } from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type OrderRow = Schemas['AdminOrderRecord']
type OrderAction = Schemas['AdminOrderActionRequest']['action']

const mockAdminApi = {
  listAdminOrders: vi.fn(),
  actOnOrder: vi.fn(),
  listOrderConversation: vi.fn(),
  fileErrandRiskAppeal: vi.fn(),
  getAdminErrandFinance: vi.fn(),
  listAdminErrandFinanceFacts: vi.fn(),
  getAdminErrandFinanceAction: vi.fn(),
  getAdminOrderDetail: vi.fn(),
  getSecondhandReportingClassification: vi.fn(),
  updateSecondhandReportingClassification: vi.fn(),
  listAdminErrandOrders: vi.fn(),
  listApprovals: vi.fn(),
  getAdminErrandActionPreview: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)
const mockFinancePermission = reactive({ loaded: false, allowed: false })
vi.mock('../../shared/permissions', async () => {
  const { toRef } = await import('vue')
  return { usePermissions: () => ({
    loaded: toRef(mockFinancePermission, 'loaded'),
    has: (permission: string) => permission === 'trade.orders' && mockFinancePermission.allowed,
  }) }
})
const operatorSession=vi.hoisted(() => ({ current: 'operator:101:session' }))
vi.mock('../../api/session', async (original) => ({ ...(await original<typeof import('../../api/session')>()), verificationSession: () => operatorSession.current }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockPrompt = vi.fn()
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { prompt: mockPrompt } }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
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

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((done) => { resolve = done })
  return { promise, resolve }
}

function detailBody(orderId: string, orderNo: string): Schemas['AdminOrderDetail'] {
  return {
    id: orderId, orderNo, listingTitle: orderNo, buyerId: 'buyer', sellerId: 'seller',
    orderState: 'PAID', paymentState: 'PAID', shippingState: 'NOT_SHIPPED', escrowState: 'HELD',
    settlementState: 'NOT_SETTLED', priceMinor: 5000, paidMinor: 5000, refundedMinor: 0,
    currency: 'CNY', version: 1, createdAt: '2026-09-18T02:30:00Z', timeline: [],
  } as Schemas['AdminOrderDetail']
}

async function mountPage(config = createGlobalConfig()) {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, config)
  await flushPromises()
  return wrapper
}

function financeMenuConfig(target: OrderRow) {
  return createGlobalConfig({ stubs: {
    ElTableColumn: defineComponent({
      setup: () => ({ row: target }),
      template: '<div><slot :row="row" /></div>',
    }),
    ElDropdown: defineComponent({
      emits: ['command'],
      template: '<div @click="$emit(\'command\', $event.target.dataset.command)"><slot /><slot name="dropdown" /></div>',
    }),
    ElDropdownItem: defineComponent({
      props: ['command'],
      template: '<button :data-command="command"><slot /></button>',
    }),
  } })
}

/** 打开一个强动作弹窗并填好合法字段（各用例只改自己关心的那一项）。 */
function openAndFill(wrapper: Awaited<ReturnType<typeof mountPage>>, action: OrderAction, overrides: { approvalId?: string; reason?: string; amountMinor?: string; otpCode?: string } = {}): void {
  wrapper.vm.openAction(wrapper.vm.list.rows.value[0], action)
  wrapper.vm.approvalId = overrides.approvalId ?? APPROVAL
  wrapper.vm.otpCode = overrides.otpCode ?? '123456'
  wrapper.vm.reason = overrides.reason ?? '仲裁成立，按工单编号 2026-0918 处置'
  if (overrides.amountMinor !== undefined) wrapper.vm.amountMinor = overrides.amountMinor
}

beforeEach(() => {
  vi.resetAllMocks()
  mockFinancePermission.loaded = false
  mockFinancePermission.allowed = false
  operatorSession.current='operator:101:session'
  localStorage.clear()
  const queues=new Map<string,Promise<unknown>>()
  Object.defineProperty(navigator,'locks',{configurable:true,value:{
    request: (name: string, optionsOrCallback: unknown, callback?: () => Promise<unknown>) => {
      const task=(callback ?? optionsOrCallback) as () => Promise<unknown>
      const run=(queues.get(name) ?? Promise.resolve()).catch(() => undefined).then(() => task())
      queues.set(name,run)
      return run
    },
  }})
  mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row()]))
  mockAdminApi.getSecondhandReportingClassification.mockResolvedValue({ testOrder: false, version: 0, canChange: false })
  mockAdminApi.actOnOrder.mockResolvedValue(receipt())
  mockAdminApi.listApprovals.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.listAdminErrandOrders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.getAdminErrandFinance.mockResolvedValue({})
  mockAdminApi.listAdminErrandFinanceFacts.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.getAdminErrandFinanceAction.mockResolvedValue({})
  mockAdminApi.getAdminErrandActionPreview.mockImplementation(async (orderId: string, action: string) => ({
    orderId, action, orderVersion: 1, impactRevision: 'a'.repeat(64), feasible: true,
    approvalRequired: true, mfaRequired: true, requiredReviewers: 1, impacts: [],
  }))
})
describe('订单管理页（V2）', () => {
  it('二手详情可标记和撤销测试状态，并携带分类版本和原因', async () => {
    mockFinancePermission.allowed = true
    const orderId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
    mockAdminApi.getAdminOrderDetail.mockResolvedValue({ id: orderId, timeline: [] })
    mockAdminApi.getSecondhandReportingClassification.mockResolvedValue({ testOrder: false, version: 4, canChange: true })
    mockAdminApi.updateSecondhandReportingClassification
      .mockResolvedValueOnce({ testOrder: true, version: 5, canChange: true })
      .mockResolvedValueOnce({ testOrder: false, version: 6, canChange: true })
    mockPrompt.mockResolvedValue({ value: '  运营验收记录  ' })
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.list.rows.value[0])
    await flushPromises()
    const button = wrapper.get('[data-test="change-reporting-classification"]')
    await button.trigger('click')
    await flushPromises()
    expect(mockAdminApi.updateSecondhandReportingClassification).toHaveBeenNthCalledWith(1, orderId,
      { testOrder: true, expectedVersion: 4, reason: '运营验收记录' })
    await button.trigger('click')
    await flushPromises()
    expect(mockAdminApi.updateSecondhandReportingClassification).toHaveBeenNthCalledWith(2, orderId,
      { testOrder: false, expectedVersion: 5, reason: '运营验收记录' })
    wrapper.unmount()
  })

  it('明确标识免费赠送单，并避免将零元展示为普通应付金额', async () => {
    const gift = row({ freeGift: true, state: 'RESERVED', amountMinor: 0 })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([gift]))
    const wrapper = await mountPage(financeMenuConfig(gift))
    expect(wrapper.text()).toContain('免费赠送')
    expect(wrapper.text()).not.toContain('¥0.00')
    wrapper.unmount()
  })

  it('赠送类型筛选自动限定二手业务并重新请求服务端', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminOrders.mockClear()
    wrapper.vm.freeGiftFilter = 'true'
    await flushPromises()
    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith({
      bizType: 'SECONDHAND', state: undefined, freeGift: true, limit: 20,
    })
    mockAdminApi.listAdminOrders.mockClear()
    wrapper.vm.bizTypeFilter = 'ERRAND'
    await flushPromises()
    expect(mockAdminApi.listAdminOrders).toHaveBeenLastCalledWith({
      bizType: 'ERRAND', state: undefined, limit: 20,
    })
    wrapper.unmount()
  })

  it.each([
    ['权限尚未加载', 'ERRAND', false, true],
    ['没有 trade.orders', 'ERRAND', true, false],
    ['二手订单', 'SECONDHAND', true, true],
    ['会员订单', 'VIP', true, true],
  ] as const)('%s 时隐藏财务菜单且不会发出财务请求', async (_name, bizType, loaded, allowed) => {
    Object.assign(mockFinancePermission, { loaded, allowed })
    const target = row({ bizType })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([target]))
    const wrapper = await mountPage(financeMenuConfig(target))
    expect(wrapper.find('[data-command="FINANCE"]').exists()).toBe(false)
    wrapper.vm.rowCommand(target)('FINANCE')
    await flushPromises()
    expect(mockAdminApi.getAdminErrandFinance).not.toHaveBeenCalled()
    expect(mockAdminApi.listAdminErrandFinanceFacts).not.toHaveBeenCalled()
    expect(mockAdminApi.getAdminErrandFinanceAction).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有权限时点击跑腿行财务菜单只打开财务抽屉并读取本单摘要', async () => {
    Object.assign(mockFinancePermission, { loaded: true, allowed: true })
    const target = row({ bizType: 'ERRAND' })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([target]))
    mockAdminApi.getAdminErrandFinance.mockReturnValue(new Promise(() => undefined))
    const wrapper = await mountPage(financeMenuConfig(target))
    await wrapper.get('[data-command="FINANCE"]').trigger('click')
    expect(wrapper.get('[data-test="finance-errand-badge"]').text()).toContain('ERRAND')
    expect(mockAdminApi.getAdminErrandFinance).toHaveBeenCalledWith(target.orderId)
    expect(mockAdminApi.getAdminOrderDetail).not.toHaveBeenCalled()
    expect(mockAdminApi.listAdminErrandOrders).not.toHaveBeenCalled()
    Object.assign(mockFinancePermission, { allowed: false })
    await flushPromises()
    expect(wrapper.get('[data-test="finance-permission-error"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('未付款跑腿关闭按服务端实时预览免审批和 MFA，弹窗展示无资金影响', async () => {
    const unpaid = row({ bizType: 'ERRAND', state: 'UNPAID' })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([unpaid]))
    mockAdminApi.getAdminErrandActionPreview.mockResolvedValue({
      orderId: unpaid.orderId, action: 'ORDER_CLOSE', orderVersion: 4,
      impactRevision: 'b'.repeat(64), feasible: true, approvalRequired: false,
      mfaRequired: false, requiredReviewers: 0, impacts: [],
      noEffectReason: 'NO_PENDING_REFUND_OR_RIDER_COMPENSATION',
    })
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'CLOSE')
    await flushPromises()
    expect(wrapper.find('[data-testid="approval-frozen-impact"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('NO_PENDING_REFUND_OR_RIDER_COMPENSATION')
    wrapper.vm.reason = '未付款订单关闭'
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledWith(
      expect.objectContaining({ action: 'CLOSE', reason: '未付款订单关闭', expectedVersion: 4, impactRevision: 'b'.repeat(64) }),
      undefined, expect.objectContaining({ idempotencyKey: expect.any(String) }),
    )
    expect(mockAdminApi.actOnOrder.mock.calls[0][0].approvalId).toBeUndefined()
    wrapper.unmount()
  })

  it('跑腿执行前资金影响变化时刷新展示并拒绝本次提交', async () => {
    const target = row({ bizType: 'ERRAND' })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([target]))
    mockAdminApi.getAdminErrandActionPreview
      .mockResolvedValueOnce({ orderId: target.orderId, action: 'ORDER_FORCE_CANCEL', orderVersion: 3,
        impactRevision: 'c'.repeat(64), feasible: true, approvalRequired: true,
        mfaRequired: true, requiredReviewers: 1, impacts: [] })
      .mockResolvedValueOnce({ orderId: target.orderId, action: 'ORDER_FORCE_CANCEL', orderVersion: 4,
        impactRevision: 'd'.repeat(64), feasible: true, approvalRequired: true,
        mfaRequired: true, requiredReviewers: 1, impacts: [] })
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_CANCEL')
    await flushPromises()
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(wrapper.vm.errandPreview?.orderVersion).toBe(4)
    wrapper.unmount()
  })

  it('首发预览版本冲突后能重新核对并用新版本提交，不再锁住旧记录', async () => {
    const unpaid = row({ bizType: 'ERRAND', state: 'UNPAID' })
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([unpaid]))
    const preview = { orderId: unpaid.orderId, action: 'ORDER_CLOSE', orderVersion: 1,
      impactRevision: 'a'.repeat(64), feasible: true, approvalRequired: false,
      mfaRequired: false, requiredReviewers: 0, impacts: [] }
    mockAdminApi.getAdminErrandActionPreview.mockResolvedValue(preview)
    mockAdminApi.actOnOrder.mockRejectedValueOnce(failure('OPTIMISTIC_LOCK_CONFLICT', 'preview changed', 409))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'CLOSE')
    await flushPromises()
    wrapper.vm.reason = '重新核对未付款单'
    await wrapper.vm.confirm()
    expect(wrapper.vm.pendingRecovery).toBe(false)
    const first = mockAdminApi.actOnOrder.mock.calls[0]
    mockAdminApi.getAdminErrandActionPreview.mockResolvedValue({ ...preview,
      orderVersion: 2, impactRevision: 'b'.repeat(64) })
    await wrapper.vm.refreshCurrentPreview()
    await wrapper.vm.confirm()
    const second = mockAdminApi.actOnOrder.mock.calls[1]
    expect(second[0]).toMatchObject({ expectedVersion: 2, impactRevision: 'b'.repeat(64) })
    expect(second[2].idempotencyKey).not.toBe(first[2].idempotencyKey)
    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.unmount()
  })

  it('未知结果的原请求恢复不受新的预览故障阻断', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({ bizType: 'ERRAND' })]))
    mockAdminApi.actOnOrder.mockRejectedValueOnce(new TypeError('response lost'))
    const first = await mountPage()
    openAndFill(first, 'FORCE_CANCEL')
    await first.vm.confirm()
    first.unmount()

    mockAdminApi.getAdminErrandActionPreview.mockRejectedValue(new TypeError('preview unavailable'))
    const reopened = await mountPage()
    reopened.vm.openAction(reopened.vm.list.rows.value[0], 'FORCE_CANCEL')
    await flushPromises()
    expect(reopened.vm.pendingRecovery).toBe(true)
    expect(reopened.vm.canConfirm).toBe(true)
    await reopened.vm.confirm()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.actOnOrder.mock.calls[1][2].idempotencyKey)
      .toBe(mockAdminApi.actOnOrder.mock.calls[0][2].idempotencyKey)
    reopened.unmount()
  })

  it('切换登录会话后迟到的跑腿预览不能回填旧资金事实', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({ bizType: 'ERRAND' })]))
    const pending = deferred<Schemas['AdminErrandActionPreview']>()
    mockAdminApi.getAdminErrandActionPreview.mockReturnValueOnce(pending.promise)
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'FORCE_CANCEL')
    operatorSession.current = 'operator:102:new-session'
    pending.resolve({ orderId: row().orderId, action: 'ORDER_FORCE_CANCEL', orderVersion: 1,
      impactRevision: 'a'.repeat(64), feasible: true, approvalRequired: true,
      mfaRequired: true, requiredReviewers: 1, impacts: [] })
    await flushPromises()
    expect(wrapper.vm.errandPreview).toBeNull()
    expect(wrapper.vm.canConfirm).toBe(false)
    wrapper.unmount()
  })

  it('跑腿预览读取失败可在原弹窗重试，未读到可行预览前禁止执行', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({ bizType: 'ERRAND' })]))
    mockAdminApi.getAdminErrandActionPreview.mockRejectedValueOnce(new TypeError('preview unavailable'))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'FORCE_CANCEL')
    await flushPromises()
    expect(wrapper.vm.canConfirm).toBe(false)
    await wrapper.vm.refreshCurrentPreview()
    expect(wrapper.vm.canConfirm).toBe(true)
    wrapper.unmount()
  })
  it('跑腿资金未知结果重开页面后复用原请求体和原 key，不能用修改后的输入另发', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({bizType:'ERRAND'})]))
    mockAdminApi.actOnOrder.mockRejectedValueOnce(new TypeError('network response lost'))
    const first=await mountPage()
    openAndFill(first,'FORCE_CANCEL')
    await first.vm.confirm()
    const original=mockAdminApi.actOnOrder.mock.calls[0]
    expect(original[2]?.idempotencyKey).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    first.unmount()
    const reopened=await mountPage()
    openAndFill(reopened,'FORCE_CANCEL',{reason:'changed after unknown',approvalId:'another-approval'})
    await reopened.vm.confirm()
    expect(mockAdminApi.actOnOrder.mock.calls[1][0]).toEqual(original[0])
    expect(mockAdminApi.actOnOrder.mock.calls[1][2]?.idempotencyKey).toBe(original[2].idempotencyKey)
    reopened.unmount()
  })

  it('跑腿恢复遇到新的权限拒绝仍保留原键，当前错误不能证明首请求没执行', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({bizType:'ERRAND'})]))
    mockAdminApi.actOnOrder.mockRejectedValueOnce(new TypeError('response lost'))
    const wrapper=await mountPage()
    openAndFill(wrapper,'FORCE_CANCEL')
    await wrapper.vm.confirm()
    const original=mockAdminApi.actOnOrder.mock.calls[0]
    mockAdminApi.actOnOrder.mockRejectedValueOnce(failure('ACCESS_DENIED','permission revoked',403))
    await wrapper.vm.confirm()
    mockAdminApi.actOnOrder.mockResolvedValueOnce(receipt())
    wrapper.vm.reason='edited after failure'
    await wrapper.vm.confirm()
    for(const call of mockAdminApi.actOnOrder.mock.calls) {
      expect(call[0]).toEqual(original[0])
      expect(call[2].idempotencyKey).toBe(original[2].idempotencyKey)
    }
    wrapper.unmount()
  })

  it('跑腿资金发出后立刻清空验证码并使用掩码输入，失败不能保留原码', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([row({bizType:'ERRAND'})]))
    const pending=deferred<ReturnType<typeof receipt>>()
    mockAdminApi.actOnOrder.mockReturnValueOnce(pending.promise)
    const wrapper=await mountPage()
    openAndFill(wrapper,'FORCE_CANCEL')
    const submitting=wrapper.vm.confirm()
    await flushPromises()
    expect(wrapper.vm.otpCode).toBe('')
    expect(wrapper.get('input[maxlength="16"]').attributes('type')).toBe('password')
    pending.resolve(receipt())
    await submitting
    wrapper.unmount()
  })

  it('跑腿资金迟到回执不能关闭新订单弹窗，切身份会中止原提交', async () => {
    const a=row({bizType:'ERRAND'});const b=row({bizType:'ERRAND',orderId:'0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'})
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([a,b]))
    const pending=deferred<ReturnType<typeof receipt>>()
    mockAdminApi.actOnOrder.mockReturnValueOnce(pending.promise)
    const wrapper=await mountPage()
    openAndFill(wrapper,'FORCE_CANCEL')
    const submitting=wrapper.vm.confirm()
    await flushPromises()
    const options=mockAdminApi.actOnOrder.mock.calls[0][2]
    expect(options?.assertCurrent).toBeTypeOf('function')
    wrapper.vm.openAction(b,'FORCE_CANCEL')
    pending.resolve(receipt())
    await submitting
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.activeRow.orderId).toBe(b.orderId)
    operatorSession.current='operator:another-school:session'
    expect(() => options.assertCurrent()).toThrow()
    wrapper.unmount()
  })


  it('订单详情：二手行按订单号取五轴+时间线；跑腿行不发请求；失败如实显示', async () => {
    mockAdminApi.getAdminOrderDetail.mockResolvedValue({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      orderNo: 'NO-DETAIL-1',
      listingTitle: '九成新键盘',
      campaignSubsidy: { campaignKey: 'winter-books', currency: 'CNY', netConsumedMinor: 600,
        sellerDisbursedMinor: 1000, refundReversedMinor: 400, pendingRestorationMinor: 250, restoredMinor: 150 },
      buyerId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
      sellerId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2',
      orderState: 'PAID',
      paymentState: 'PAID',
      shippingState: 'NOT_SHIPPED',
      escrowState: 'HELD',
      settlementState: 'NOT_SETTLED',
      priceMinor: 5000,
      paidMinor: 5000,
      refundedMinor: 0,
      currency: 'CNY',
      version: 3,
      createdAt: '2026-09-18T02:30:00Z',
      timeline: [
        {
          action: 'secondhand.place', orderStateFrom: 'CREATED', orderStateTo: 'CREATED',
          paymentStateFrom: 'UNPAID', paymentStateTo: 'UNPAID', settlementStateFrom: 'NOT_SETTLED',
          settlementStateTo: 'NOT_SETTLED', operatorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
          operatorRole: 'STUDENT', reason: '买家下单', movedAt: '2026-09-18T02:30:00Z', toVersion: 1,
        },
      ],
    })
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getAdminOrderDetail).toHaveBeenCalledWith('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    expect(wrapper.vm.detail.orderNo).toBe('NO-DETAIL-1')
    expect(wrapper.vm.detail.timeline[0].action).toBe('secondhand.place')
    // 详情抽屉：业务线取列表行（AdminOrderDetail 不带 bizType），商品标题有自己的标签，不再互冒
    expect(wrapper.vm.detailBizType).toBe('SECONDHAND')
    expect(wrapper.text()).toContain('九成新键盘')
    expect(wrapper.text()).toContain('winter-books')

    await wrapper.vm.openDetail(row({ bizType: 'ERRAND' }))
    expect(mockAdminApi.getAdminOrderDetail).toHaveBeenCalledTimes(1)

    mockAdminApi.getAdminOrderDetail.mockRejectedValueOnce(new Error('boom'))
    await wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.detailError).not.toBe('')
    expect(wrapper.vm.detail).toBeNull()
    wrapper.unmount()
  })


  it('详情抽屉展示资金与履约、仲裁案卷：缺席格显示 ——，有值按契约格渲染', async () => {
    mockAdminApi.getAdminOrderDetail.mockResolvedValue({
      ...detailBody('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003', 'NO-FUNDS-1'),
      refundableMinor: 3000,
      payoutHoldUntil: '2026-09-25T02:30:00Z',
      deliveryMode: 'CAMPUS_PICKUP',
      trackingNo: 'SF1234567890',
      pickupAddress: '南门快递柜 3 号格',
      remark: '周末取件',
      arbitrationCaseId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00c1',
      arbitrations: [
        {
          caseId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00c1',
          applicantId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
          respondentId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2',
          claim: '收到的键盘少两个键帽',
          state: 'RULED',
          ruling: 'REFUND_PARTIAL',
          refundAmountMinor: 3000,
          currency: 'CNY',
          filedAt: '2026-09-20T02:30:00Z',
          evidenceDeadline: '2026-09-23T02:30:00Z',
          ruledAt: '2026-09-24T02:30:00Z',
          evidences: [
            {
              evidenceId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00e1',
              submittedBy: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
              fileReference: 'media-1',
              submittedAt: '2026-09-20T03:00:00Z',
              lateSubmission: false,
            },
          ],
        },
      ],
    })
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(wrapper.vm.list.rows.value[0])
    await flushPromises()
    // 有值格：交付方式、自取点、备注、可退余额、仲裁案由都要落进抽屉
    expect(wrapper.text()).toContain('CAMPUS_PICKUP')
    expect(wrapper.text()).toContain('南门快递柜 3 号格')
    expect(wrapper.text()).toContain('周末取件')
    expect(wrapper.text()).toContain('30.00')
    expect(wrapper.text()).toContain('收到的键盘少两个键帽')
    expect(wrapper.text()).toContain('REFUND_PARTIAL')
    // 缺席格（在途退款）显示 ——，不是 undefined
    expect(wrapper.text()).not.toContain('undefined')
    expect(wrapper.text()).not.toContain('null')
    wrapper.unmount()
  })

  it('详情竞态：A 的慢主体及关联跑腿响应不得覆盖 B 的最新详情', async () => {
    const idA = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
    const idB = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'
    const slowA = deferred<Schemas['AdminOrderDetail']>()
    const slowB = deferred<Schemas['AdminOrderDetail']>()
    mockAdminApi.getAdminOrderDetail
      .mockReturnValueOnce(slowA.promise)
      .mockReturnValueOnce(slowB.promise)
    const wrapper = await mountPage()
    const openingA = wrapper.vm.openDetail(row({ orderId: idA }))
    const openingB = wrapper.vm.openDetail(row({ orderId: idB }))
    expect(wrapper.vm.detailLoading).toBe(true)

    slowB.resolve(detailBody(idB, 'NO-DETAIL-B'))
    await openingB
    expect(wrapper.vm.detail?.orderNo).toBe('NO-DETAIL-B')
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledWith({ sourceOrderId: idB, limit: 20 })

    slowA.resolve(detailBody(idA, 'NO-DETAIL-A'))
    await openingA
    expect(wrapper.vm.detail?.orderNo).toBe('NO-DETAIL-B')
    expect(mockAdminApi.listAdminErrandOrders).not.toHaveBeenCalledWith({ sourceOrderId: idA, limit: 20 })
    expect(wrapper.vm.detailLoading).toBe(false)
    wrapper.unmount()
  })

  it('关联跑腿竞态：A 的慢反查不得覆盖 B，旧 finally 不得提前清掉 B 的加载态', async () => {
    const idA = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
    const idB = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'
    const slowA = deferred<CursorPage<Schemas['AdminErrandOrderRow']>>()
    const slowB = deferred<CursorPage<Schemas['AdminErrandOrderRow']>>()
    mockAdminApi.getAdminOrderDetail
      .mockResolvedValueOnce(detailBody(idA, 'NO-DETAIL-A'))
      .mockResolvedValueOnce(detailBody(idB, 'NO-DETAIL-B'))
    mockAdminApi.listAdminErrandOrders
      .mockReturnValueOnce(slowA.promise)
      .mockReturnValueOnce(slowB.promise)
    const wrapper = await mountPage()
    const openingA = wrapper.vm.openDetail(row({ orderId: idA }))
    await flushPromises()
    const openingB = wrapper.vm.openDetail(row({ orderId: idB }))
    await flushPromises()
    expect(wrapper.vm.linkedErrandLoading).toBe(true)

    const errandB = { orderNo: 'ERRAND-B', state: 'DELIVERED', sourceKind: 'SECONDHAND', rewardAmountMinor: 500, currency: 'CNY', createdAt: '2026-09-18T02:30:00Z' }
    slowB.resolve({ items: [errandB], nextCursor: null, hasMore: false } as CursorPage<Schemas['AdminErrandOrderRow']>)
    await openingB
    slowA.resolve({ items: [{ ...errandB, orderNo: 'ERRAND-A' }], nextCursor: null, hasMore: false } as CursorPage<Schemas['AdminErrandOrderRow']>)
    await openingA
    expect(wrapper.vm.detail?.orderNo).toBe('NO-DETAIL-B')
    expect(wrapper.vm.linkedErrands.map((item: Schemas['AdminErrandOrderRow']) => item.orderNo)).toEqual(['ERRAND-B'])
    expect(wrapper.vm.linkedErrandLoading).toBe(false)
    expect(wrapper.vm.linkedErrandError).toBe('')
    wrapper.unmount()
  })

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
    }, '123456')
    wrapper.unmount()
  })

  it('P1-05：未填 MFA 验证码时本地拦截，不发订单强操作', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'FORCE_REFUND', { amountMinor: '1200', otpCode: '   ' })
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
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
    // defineExpose 的 ref 在 vm 上已解包：断言字符串本身在拒绝提交后原样保留
    expect(wrapper.vm.reason).toBe('仲裁成立，按工单编号 2026-0918 处置')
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

  it('列表竞态：旧筛选的慢首屏不得覆盖新筛选结果', async () => {
    const slowPaid = deferred<Schemas['AdminOrderListResponse']>()
    mockAdminApi.listAdminOrders
      .mockResolvedValueOnce(pageBody([row()]))
      .mockReturnValueOnce(slowPaid.promise)
      .mockResolvedValueOnce(pageBody([row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'ACCEPTED' })]))
    const wrapper = await mountPage()
    wrapper.vm.stateFilter = 'PAID'
    await flushPromises()
    wrapper.vm.stateFilter = 'ACCEPTED'
    await flushPromises()
    expect(wrapper.vm.list.rows.value.map((item: OrderRow) => item.state)).toEqual(['ACCEPTED'])
    slowPaid.resolve(pageBody([row({ state: 'PAID' })]))
    await flushPromises()
    expect(wrapper.vm.list.rows.value.map((item: OrderRow) => item.state)).toEqual(['ACCEPTED'])
    wrapper.unmount()
  })

  it('翻页竞态：旧条件慢续页不得追加到新筛选首屏', async () => {
    const slowPage = deferred<Schemas['AdminOrderListResponse']>()
    mockAdminApi.listAdminOrders
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'paid-page-2', hasMore: true }))
      .mockReturnValueOnce(slowPage.promise)
      .mockResolvedValueOnce(pageBody([row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'ACCEPTED' })]))
    const wrapper = await mountPage()
    const paging = wrapper.vm.list.loadMore()
    wrapper.vm.stateFilter = 'ACCEPTED'
    await flushPromises()
    slowPage.resolve(pageBody([row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003' })]))
    await paging
    expect(wrapper.vm.list.rows.value.map((item: OrderRow) => item.orderId)).toEqual(['0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'])
    expect(wrapper.vm.list.nextCursor.value).toBeNull()
    wrapper.unmount()
  })

  it('RULING_OPTIONS 与契约枚举（openapi ArbitrationRuling）逐字同序', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.RULING_OPTIONS.map((option: { value: string }) => option.value)).toEqual([
      'CONTINUE_PERFORMANCE', 'REFUND_FULL', 'REFUND_PARTIAL', 'RELEASE_ESCROW', 'DISMISS_CLAIM', 'MEDIATED',
    ])
    wrapper.unmount()
  })

  it('仲裁裁决：案号与裁决结论缺一不发；退款类结论带金额，body 与契约七分量一致', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'RULE_ARBITRATION')

    // 缺案号 → 拦在本地
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('案号'))

    // 有案号、缺裁决结论 → 仍不发
    wrapper.vm.caseId = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1'
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenLastCalledWith(expect.stringContaining('裁决结论'))

    // 补齐结论与金额（整数分，含空白）→ 发出
    wrapper.vm.ruling = 'REFUND_PARTIAL'
    wrapper.vm.amountMinor = ' 800 '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledWith({
      orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      bizType: 'SECONDHAND',
      action: 'RULE_ARBITRATION',
      reason: '仲裁成立，按工单编号 2026-0918 处置',
      approvalId: APPROVAL,
      caseId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1',
      ruling: 'REFUND_PARTIAL',
      amountMinor: 800,
      currency: 'CNY',
    }, '123456')
    wrapper.unmount()
  })

  it('非退款类裁决（驳回/继续履行/放款/调解）不得携带 amountMinor —— 带了服务端按"不产生退款"400', async () => {
    const wrapper = await mountPage()
    for (const ruling of ['DISMISS_CLAIM', 'CONTINUE_PERFORMANCE', 'RELEASE_ESCROW', 'MEDIATED'] as const) {
      mockAdminApi.actOnOrder.mockClear()
      openAndFill(wrapper, 'RULE_ARBITRATION')
      wrapper.vm.caseId = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1'
      // 金额框此时不该影响请求：金额默认是订单全额，仍不得进入 body
      wrapper.vm.amountMinor = String(row().amountMinor)
      wrapper.vm.ruling = ruling
      await wrapper.vm.confirm()
      await flushPromises()
      const body = mockAdminApi.actOnOrder.mock.calls[0][0]
      expect(body.ruling, ruling).toBe(ruling)
      expect('amountMinor' in body, ruling).toBe(false)
      expect('currency' in body, ruling).toBe(false)
    }
    wrapper.unmount()
  })

  it('执行裁决：只带案号（裁决结论与金额都不属于这一格）', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'EXECUTE_ARBITRATION')
    wrapper.vm.caseId = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1'
    await wrapper.vm.confirm()
    await flushPromises()
    const body = mockAdminApi.actOnOrder.mock.calls[0][0]
    expect(body.action).toBe('EXECUTE_ARBITRATION')
    expect(body.caseId).toBe('0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1')
    expect('ruling' in body).toBe(false)
    expect('amountMinor' in body).toBe(false)
    wrapper.unmount()
  })

  it('裁决退款额与强制退款同口径：小数/零/超额一律拦在本地', async () => {
    const wrapper = await mountPage()
    for (const input of ['12.5', '0', '5001']) {
      mockAdminApi.actOnOrder.mockClear()
      openAndFill(wrapper, 'RULE_ARBITRATION', { amountMinor: input })
      wrapper.vm.caseId = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1'
      wrapper.vm.ruling = 'REFUND_FULL'
      await wrapper.vm.confirm()
      expect(mockAdminApi.actOnOrder, input).not.toHaveBeenCalled()
    }
    wrapper.unmount()
  })

  it('跑腿行没有仲裁用例：两枚仲裁按钮按住（服务端对该 bizType 直接 400）；二手行可用', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.isOrderActionBlocked('RULE_ARBITRATION', 'ERRAND')).toBe(true)
    expect(wrapper.vm.isOrderActionBlocked('EXECUTE_ARBITRATION', 'ERRAND')).toBe(true)
    expect(wrapper.vm.isOrderActionBlocked('RULE_ARBITRATION', 'SECONDHAND')).toBe(false)
    expect(wrapper.vm.isOrderActionBlocked('EXECUTE_ARBITRATION', 'SECONDHAND')).toBe(false)
    wrapper.unmount()
  })

  it('会员支付单（bizType=VIP）没有订单处置动作：所有动作键都按住，订单动作请求的契约枚举也不含 VIP', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.isOrderActionBlocked('CLOSE', 'VIP')).toBe(true)
    expect(wrapper.vm.isOrderActionBlocked('FORCE_REFUND', 'VIP')).toBe(true)
    expect(wrapper.vm.isOrderActionBlocked('FORCE_RELEASE_ESCROW', 'VIP')).toBe(true)
    expect(wrapper.vm.isOrderActionBlocked('CLOSE', 'SECONDHAND')).toBe(false)
    wrapper.unmount()
  })

  it('重新打开弹窗时案号与裁决结论被清空（不把上一单的案号带进这一单）', async () => {
    const wrapper = await mountPage()
    openAndFill(wrapper, 'RULE_ARBITRATION')
    wrapper.vm.caseId = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00c1'
    wrapper.vm.ruling = 'REFUND_FULL'
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'EXECUTE_ARBITRATION')
    expect(wrapper.vm.caseId).toBe('')
    expect(wrapper.vm.ruling).toBe('')
    wrapper.unmount()
  })

  // ── 沟通记录查看器（IM 打磨 2026-10-24）：理由闸先行（查看即审计），失败如实展示 ──

  it('沟通记录：理由闸先行——不填理由不发请求；填好理由后带 orderId+reason 拉取并渲染买家/卖家标注', async () => {
    const buyer = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'
    mockAdminApi.listOrderConversation.mockResolvedValue({
      conversationId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff00d1',
      buyerUserId: buyer,
      sellerUserId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2',
      messages: [
        { id: '0197eeee-7bbb-7ccc-8ddd-eeeeffff00m1', senderId: buyer, body: '什么时候发货？', sentAt: '2026-09-18T03:00:00Z', readAt: '2026-09-18T03:05:00Z' },
        { id: '0197eeee-7bbb-7ccc-8ddd-eeeeffff00m2', senderId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2', sentAt: '2026-09-18T04:00:00Z', destroyedAt: '2026-10-18T04:00:00Z' },
      ],
    })
    const wrapper = await mountPage()
    wrapper.vm.openConversation(wrapper.vm.list.rows.value[0])
    expect(wrapper.vm.conversationVisible).toBe(true)
    expect(wrapper.vm.conversationUnlocked).toBe(false)
    expect(mockAdminApi.listOrderConversation).not.toHaveBeenCalled()

    wrapper.vm.conversationReason = '客'
    await wrapper.vm.loadConversation().catch(() => undefined)
    expect(wrapper.vm.conversationUnlocked, '理由不足由按钮禁用挡住；即便绕过 UI 也不得发请求').toBe(false)
    expect(mockAdminApi.listOrderConversation).not.toHaveBeenCalled()

    wrapper.vm.conversationReason = '  客诉取证：买家举报未发货  '
    await wrapper.vm.loadConversation()
    await flushPromises()
    expect(mockAdminApi.listOrderConversation).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listOrderConversation).toHaveBeenCalledWith('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', '客诉取证：买家举报未发货')
    expect(wrapper.vm.conversationUnlocked).toBe(true)
    expect(wrapper.vm.conversationMessages).toHaveLength(2)
    // 已销毁消息只回元数据：正文为空、行带 destroyed 标记；已读消息带 read 标记
    expect(wrapper.vm.conversationMessages[0].body).toBe('什么时候发货？')
    expect(wrapper.vm.conversationMessages[1].body).toBeUndefined()
    expect(wrapper.vm.conversationMessages[1].destroyedAt).toBeDefined()
    expect(wrapper.text()).toContain('什么时候发货？')
    wrapper.unmount()
  })

  it('沟通记录：拉取失败如实展示错误态，不伪装成"无沟通记录"', async () => {
    mockAdminApi.listOrderConversation.mockRejectedValue(failure('ACCESS_DENIED', '无权限', 403))
    const wrapper = await mountPage()
    wrapper.vm.openConversation(wrapper.vm.list.rows.value[0])
    wrapper.vm.conversationReason = '仲裁取证'
    await wrapper.vm.loadConversation()
    await flushPromises()
    expect(wrapper.vm.conversationUnlocked).toBe(false)
    expect(wrapper.vm.conversationError).toContain('无权限')
    wrapper.unmount()
  })

  it('沟通记录：跑腿行没有买卖家对，入口不打开', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([
      row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009', bizType: 'ERRAND' }),
    ]))
    const wrapper = await mountPage()
    wrapper.vm.openConversation(wrapper.vm.list.rows.value[0])
    expect(wrapper.vm.conversationVisible).toBe(false)
    expect(mockAdminApi.listOrderConversation).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('风险申诉：理由先过 2~500 字本地闸；成功登记后关闭弹窗，失败原话上屏', async () => {
    mockAdminApi.listAdminOrders.mockResolvedValue(pageBody([
      row({ orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009', bizType: 'ERRAND' }),
    ]))
    mockAdminApi.fileErrandRiskAppeal.mockResolvedValue({ id: 'ap-1' })
    const wrapper = await mountPage()

    wrapper.vm.openAppeal(wrapper.vm.list.rows.value[0])
    expect(wrapper.vm.appealVisible).toBe(true)
    wrapper.vm.appealReason = '短'
    await wrapper.vm.submitAppeal()
    expect(mockAdminApi.fileErrandRiskAppeal).not.toHaveBeenCalled()
    expect(wrapper.vm.appealError).toContain('2~500')

    wrapper.vm.appealReason = '骑手按时送达，风险标注为误判'
    await wrapper.vm.submitAppeal()
    await flushPromises()
    expect(mockAdminApi.fileErrandRiskAppeal).toHaveBeenCalledWith(
      '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0009',
      { reason: '骑手按时送达，风险标注为误判' },
    )
    expect(mockElMessage.success).toHaveBeenCalledWith('风险申诉已登记')
    expect(wrapper.vm.appealVisible).toBe(false)

    // 409（一单一申诉）：错误原话留在弹窗里，不伪装成功
    wrapper.vm.openAppeal(wrapper.vm.list.rows.value[0])
    wrapper.vm.appealReason = '重复提交'
    mockAdminApi.fileErrandRiskAppeal.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 40_900, httpStatus: 409, message: '该订单已有申诉',
      traceId: 'tr-o', retryable: false, details: {}, envelope: true,
    }))
    await wrapper.vm.submitAppeal()
    await flushPromises()
    expect(wrapper.vm.appealError).toContain('该订单已有申诉')
    wrapper.unmount()
  })

  it('审批单候选（V129）：按本单+动作拉 APPROVED 单；金额不一致本地拦截，一致才发强操作', async () => {
    mockAdminApi.listApprovals.mockResolvedValue({
      items: [{
        id: APPROVAL,
        state: 'APPROVED',
        action: 'FORCE_REFUND',
        targetType: 'secondhand_order',
        targetId: row().orderId,
        amountMinor: 5000,
        currency: 'CNY',
        reason: '买家投诉商品破损',
        requiredApprovals: 1,
        approvedCount: 1,
        requestedBy: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c1',
        requestedRole: 'SCHOOL_ADMIN',
        requestedAt: '2026-09-20T02:00:00Z',
        expiresAt: '2026-09-21T02:00:00Z',
        decisions: [],
      }],
      nextCursor: null,
      hasMore: false,
    })

    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'FORCE_REFUND')
    await flushPromises()
    expect(mockAdminApi.listApprovals).toHaveBeenCalledWith(expect.objectContaining({
      state: 'APPROVED', action: 'FORCE_REFUND', targetId: row().orderId,
    }))

    wrapper.vm.approvalId = APPROVAL
    wrapper.vm.otpCode = '123456'
    wrapper.vm.reason = '买家投诉商品破损，凭证号 2026-0920'
    wrapper.vm.amountMinor = '6000'
    await wrapper.vm.confirm()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()

    wrapper.vm.amountMinor = '5000'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledWith(expect.objectContaining({
      approvalId: APPROVAL, amountMinor: 5000,
    }), '123456')
    wrapper.unmount()
  })

  it('沟通记录：可加载更早消息，失败时保留已加载证据并允许重试', async () => {
    const first = { id: 'first', body: '最新证据', sentAt: '2026-09-18T04:00:00Z' }
    const older = { id: 'older', body: '更早证据', sentAt: '2026-09-18T03:00:00Z' }
    mockAdminApi.listOrderConversation.mockResolvedValueOnce({ messages: [first], nextCursor: 'first', hasMore: true })
      .mockRejectedValueOnce(failure('NETWORK_ERROR', '网络错误', 503))
      .mockResolvedValueOnce({ messages: [older, first], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    wrapper.vm.openConversation(wrapper.vm.list.rows.value[0])
    wrapper.vm.conversationReason = '仲裁取证'
    await wrapper.vm.loadConversation()
    expect(wrapper.vm.conversationCursor).toBe('first')
    await wrapper.vm.loadOlderConversation()
    expect(wrapper.vm.conversationMessages.map((message: { id: string }) => message.id)).toEqual(['first'])
    expect(wrapper.vm.conversationError).toContain('网络错误')
    await wrapper.vm.loadOlderConversation()
    expect(mockAdminApi.listOrderConversation).toHaveBeenLastCalledWith(
      wrapper.vm.list.rows.value[0].orderId, '仲裁取证', { skipCache: true }, 'first')
    expect(wrapper.vm.conversationMessages.map((message: { id: string }) => message.id)).toEqual(['older', 'first'])
    expect(wrapper.vm.conversationCursor).toBeNull()
    wrapper.unmount()
  })

  it('切换订单后迟到的旧取证响应不能覆盖当前订单', async () => {
    let resolveOld!: (view: unknown) => void
    mockAdminApi.listOrderConversation.mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve }))
      .mockResolvedValueOnce({ messages: [{ id: 'current', body: '当前订单' }], hasMore: false })
    const wrapper = await mountPage()
    const original = wrapper.vm.list.rows.value[0]
    wrapper.vm.openConversation(original)
    wrapper.vm.conversationReason = '旧单取证'
    const oldRequest = wrapper.vm.loadConversation()
    wrapper.vm.openConversation({ ...original, orderId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0099' })
    expect(wrapper.vm.conversationLoading).toBe(false)
    wrapper.vm.conversationReason = '新单取证'
    await wrapper.vm.loadConversation()
    resolveOld({ messages: [{ id: 'stale', body: '旧订单' }], hasMore: false })
    await oldRequest
    expect(wrapper.vm.conversationMessages.map((message: { id: string }) => message.id)).toEqual(['current'])
    wrapper.unmount()
  })

  it('行内「更多操作」菜单：命令分发到沟通记录/风险申诉/订单动作三条通道', async () => {
    const wrapper = await mountPage()
    const target = wrapper.vm.list.rows.value[0]

    wrapper.vm.rowCommand(target)('CONVERSATION')
    expect(wrapper.vm.conversationVisible).toBe(true)

    // 申诉只对跑腿行开放：用一条 ERRAND 行验证命令路由，而不是让二手行误开申诉弹窗
    wrapper.vm.rowCommand({ ...target, bizType: 'ERRAND' })('APPEAL')
    expect(wrapper.vm.appealVisible).toBe(true)

    wrapper.vm.rowCommand(target)('FORCE_REFUND')
    expect(wrapper.vm.activeAction).toBe('FORCE_REFUND')
    expect(wrapper.vm.dialogVisible).toBe(true)

    // 菜单里不存在的命令不能误开任何弹窗（避免把未知 command 当订单动作）
    const before = { dialog: wrapper.vm.dialogVisible, conversation: wrapper.vm.conversationVisible }
    wrapper.vm.rowCommand(target)('UNKNOWN_COMMAND')
    expect(wrapper.vm.dialogVisible).toBe(before.dialog)
    expect(wrapper.vm.conversationVisible).toBe(before.conversation)
    wrapper.unmount()
  })
})
