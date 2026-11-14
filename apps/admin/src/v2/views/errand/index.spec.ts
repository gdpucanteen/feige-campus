/**
 * 跑腿工作台（V2）交互测试——钉子钉在"不伪造敏感操作"上：
 * 六枚筛选全部服务端化、救援队列按需加载且不提供必然空页的 NONE 选项、
 * 重置收货码缺审批单不发请求、码值永远不出现在界面、联系方式查看的 auditLogId 必须回显、
 * phone 缺席按事实呈现而不是伪装成功。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import {
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_STATE_DOMAIN,
  elapsedText,
  remainingText,
} from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ErrandRow = Schemas['AdminErrandOrderRow']
type ErrandDetail = Schemas['AdminErrandOrderDetail']

const mockAdminApi = {
  listAdminErrandOrders: vi.fn(),
  getAdminErrandOrder: vi.fn(),
  getAdminErrandOrderRating: vi.fn(),
  resetErrandReceiptCode: vi.fn(),
  viewAdminErrandContact: vi.fn(),
  listErrandRescueQueue: vi.fn(),
  // P0-2 补齐的三个裁决/风险/违约动作（此前应用层有实现、前端零入口）
  resolveErrandDispute: vi.fn(),
  resolveErrandPostCompletionDispute: vi.fn(),
  markErrandRisk: vi.fn(),
  declareErrandRiderDefault: vi.fn(),
  // V175 定向邀约：详情打开时会并行拉「已请名单」，可接单态还会拉骑手候选池
  listErrandRiderInvites: vi.fn(),
  listAdminRiders: vi.fn(),
  inviteErrandRider: vi.fn(),
}

function appliedReceipt(action: string): Schemas['AdminActionReceipt'] {
  return {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action,
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '已受理',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminActionReceipt']
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockConfirm = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: (...args: unknown[]) => mockConfirm(...args) },
}))

const APPROVAL = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00aa'
const ORDER_ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const RIDER_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'
const PUBLISHER_ID = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2'

function row(overrides: Partial<ErrandRow> = {}): ErrandRow {
  return {
    id: ORDER_ID,
    orderNo: 'E202609180001',
    state: 'DELIVERED_AWAITING_CONFIRMATION',
    blockReason: 'NONE',
    riskLevel: 'LOW',
    disputeStatus: 'NONE',
    autoCompleteDeadlineAt: '2026-09-19T02:30:00Z',
    publisherId: PUBLISHER_ID,
    riderId: RIDER_ID,
    rewardAmountMinor: 800,
    currency: 'CNY',
    createdAt: '2026-09-18T02:30:00Z',
    version: 3,
    ...overrides,
  }
}

function detail(overrides: Partial<ErrandDetail> = {}): ErrandDetail {
  return {
    ...row(),
    evidence: [
      {
        evidenceId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0e01',
        stage: 'PICKUP',
        mediaId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0m01',
        status: 'ACCEPTED',
        capturedAt: '2026-09-18T03:00:00Z',
        createdAt: '2026-09-18T03:00:05Z',
      },
      {
        evidenceId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0e02',
        stage: 'DELIVERY',
        mediaId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff0m02',
        status: 'REJECTED',
        rejectReason: '照片模糊，无法辨认交接事实',
        uploadedBy: RIDER_ID,
        capturedAt: '2026-09-18T04:00:00Z',
        createdAt: '2026-09-18T04:00:05Z',
      },
    ],
    dispute: { status: 'NONE' },
    location: { status: 'ACTIVE', displayLatitude: 31.23, displayLongitude: 121.47, consented: true },
    phoneWindow: { visibleUntil: '2026-09-19T04:00:00Z' },
    receipt: { attempts: 1, maxAttempts: 5, resetCount: 0 },
    ...overrides,
  }
}

function pageBody(items: ErrandRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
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

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminErrandOrders.mockResolvedValue(pageBody([row()]))
  mockAdminApi.listErrandRescueQueue.mockResolvedValue(pageBody([]))
  mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
  mockAdminApi.getAdminErrandOrderRating.mockResolvedValue([])
  mockAdminApi.listErrandRiderInvites.mockResolvedValue({ items: [] })
  mockAdminApi.listAdminRiders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  mockAdminApi.resetErrandReceiptCode.mockResolvedValue({
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'RECEIPT_CODE_RESET',
    state: 'APPLIED',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    message: '收货码已重置，新码仅下单用户可见',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminActionReceipt'])
  mockAdminApi.viewAdminErrandContact.mockResolvedValue({
    phone: '138****0001',
    masked: true,
    hidden: false,
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00au',
    occurredAt: '2026-09-20T02:30:00Z',
  } as Schemas['AdminErrandContactView'])
  mockAdminApi.resolveErrandDispute.mockResolvedValue(appliedReceipt('ERRAND_DISPUTE_RESOLVE'))
  mockAdminApi.resolveErrandPostCompletionDispute.mockResolvedValue(appliedReceipt('ERRAND_DISPUTE_RESOLVE'))
  mockAdminApi.markErrandRisk.mockResolvedValue(appliedReceipt('ERRAND_RISK_MARK'))
  mockAdminApi.declareErrandRiderDefault.mockResolvedValue(appliedReceipt('ERRAND_RIDER_DEFAULT'))
  mockConfirm.mockResolvedValue(true)
})

describe('跑腿工作台（V2）', () => {
  it('首屏只打订单列表，查询参数全是契约枚举；没有本地筛选口径', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandRescueQueue).not.toHaveBeenCalled()
    expect(wrapper.vm.orders.phase.value).toBe('success')
    expect(wrapper.vm.orders.localNote.value).toBe('')
    wrapper.unmount()
  })

  it('五枚筛选都走服务端参数：布尔开关只在打开时下发', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminErrandOrders.mockClear()

    // completionMethod 不设筛选：它与 state 一一对应（COMPLETED_MANUAL/AUTO/ADMIN）
    wrapper.vm.stateFilter = 'DELIVERED_AWAITING_CONFIRMATION'
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      state: 'DELIVERED_AWAITING_CONFIRMATION',
    }))

    wrapper.vm.blockReasonFilter = 'EVIDENCE_INCOMPLETE'
    wrapper.vm.riskLevelFilter = 'HIGH'
    wrapper.vm.disputeOpenOnly = true
    wrapper.vm.pendingConfirmationOnly = true
    await flushPromises()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({
      blockReason: 'EVIDENCE_INCOMPLETE',
      riskLevel: 'HIGH',
      disputeOpen: true,
      pendingConfirmation: true,
    }))
    wrapper.unmount()
  })

  it('跑腿状态下拉是 AdminOrderState 的真子集：不含二手机器的状态', () => {
    expect(ERRAND_STATE_DOMAIN).not.toContain('RESERVED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('SHIPPED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('CLOSED')
    expect(ERRAND_STATE_DOMAIN).toContain('COMPLETED_AUTO')
    // 值域钉住契约枚举：小写或旧词（DELIVERED/EXPIRED 已废止）都不在
    expect(ERRAND_STATE_DOMAIN).not.toContain('DELIVERED')
    expect(ERRAND_STATE_DOMAIN).not.toContain('EXPIRED')
  })

  it('切到救援队列才第一次打服务端；blockReason 下拉不含必然空页的 NONE', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandRescueQueue).not.toHaveBeenCalled()

    wrapper.vm.activeTab = 'rescue'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenLastCalledWith({ blockReason: undefined, limit: 20 })

    // 再切回订单再切过来，不重复首翻
    wrapper.vm.activeTab = 'orders'
    await flushPromises()
    wrapper.vm.activeTab = 'rescue'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenCalledTimes(1)

    expect(wrapper.vm.queueReasonOptions).toEqual(ERRAND_BLOCK_REASON_DOMAIN.filter((value) => value !== 'NONE'))
    wrapper.vm.queueReason = 'EVIDENCE_INCOMPLETE'
    await flushPromises()
    expect(mockAdminApi.listErrandRescueQueue).toHaveBeenLastCalledWith({ blockReason: 'EVIDENCE_INCOMPLETE', limit: 20 })
    wrapper.unmount()
  })

  it('倒计时与队列年龄：到期如实说已到期，时长按天/小时/分钟折算', () => {
    const now = Date.parse('2026-09-20T02:30:00Z')
    expect(remainingText('2026-09-20T05:30:00Z', now)).toBe('3小时0分')
    expect(remainingText('2026-09-23T02:30:00Z', now)).toBe('3天0小时')
    expect(remainingText('2026-09-20T02:29:00Z', now)).toBe('已到期')
    expect(remainingText(undefined, now)).toBe('—')
    expect(elapsedText('2026-09-20T02:00:00Z', now)).toBe('30分钟')
    expect(elapsedText('2026-09-18T02:30:00Z', now)).toBe('2天0小时')
    expect(elapsedText(undefined, now)).toBe('—')
  })

  it('行点击打开详情抽屉：按行 id 拉详情，证据按阶段分组', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledWith(ORDER_ID)
    expect(wrapper.vm.drawerVisible).toBe(true)
    expect(wrapper.vm.detailPhase).toBe('success')
    const groups = wrapper.vm.evidenceGroups
    expect(groups).toHaveLength(2)
    expect(groups[0].stage).toBe('PICKUP')
    expect(groups[0].items[0].status).toBe('ACCEPTED')
    expect(groups[1].stage).toBe('DELIVERY')
    expect(groups[1].items[0].rejectReason).toContain('照片模糊')
    wrapper.unmount()
  })

  it('详情抽屉渲染 V74 物品与路线事实（取送地点/物品类型/价值声明/要求送达）', async () => {
    // V74 事实随 getAdminErrandOrder 的 mock 响应进入 detail（openDetail 只用 row.id）
    const fixture = detail({
      pickupPoint: '一号宿舍楼菜鸟驿站',
      deliverToPoint: '图书馆二楼自习区',
      itemType: 'CATERING',
      itemDescription: '一杯热奶茶',
      itemValueMinor: 2500,
      serviceWindowEnd: '2026-09-19T04:00:00Z',
    })
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(fixture)
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    // el-drawer 传送门渲染挂 body：V74 字段经 detail 状态流入抽屉，按状态断言
    const d = wrapper.vm.detail as Record<string, unknown> | undefined
    expect(d?.pickupPoint).toBe('一号宿舍楼菜鸟驿站')
    expect(d?.deliverToPoint).toBe('图书馆二楼自习区')
    expect(d?.itemType).toBe('CATERING')
    expect(d?.itemDescription).toBe('一杯热奶茶')
    expect(d?.itemValueMinor).toBe(2500)
    expect(d?.serviceWindowEnd).toBe('2026-09-19T04:00:00Z')
    wrapper.unmount()
  })

  it('详情读取失败进错误相位并带 traceId，可重试', async () => {
    mockAdminApi.getAdminErrandOrder.mockRejectedValueOnce(failure('INTERNAL_ERROR', '服务内部错误', 500))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('error')
    expect(wrapper.vm.detailErrorText).toContain('tr-7')

    mockAdminApi.getAdminErrandOrder.mockResolvedValueOnce(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('success')
    wrapper.unmount()
  })

  it('重置收货码：缺审批单或理由过短都不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()

    wrapper.vm.resetApprovalId = '   '
    wrapper.vm.resetReason = '用户申请，仲裁成立'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('审批单'))

    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '重'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).not.toHaveBeenCalled()
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('重置收货码：确认后按契约 body 提交，回执刷新详情与列表', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = ` ${APPROVAL} `
    wrapper.vm.resetReason = ' 用户申请，仲裁成立 '
    await wrapper.vm.confirmReset()
    await flushPromises()

    expect(mockConfirm).toHaveBeenCalledWith(expect.stringContaining('收货码'), '重置收货码', expect.anything())
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledWith(ORDER_ID, {
      reason: '用户申请，仲裁成立',
      approvalId: APPROVAL,
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('审计'))
    // 详情就地重拉 + 列表刷新
    expect(mockAdminApi.getAdminErrandOrder).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('重置收货码：二次确认取消就不发请求', async () => {
    mockConfirm.mockRejectedValueOnce(new Error('cancelled'))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立，按工单处置'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('重置收货码：409 需审批时提示补审批单且对话框留在原位', async () => {
    mockAdminApi.resetErrandReceiptCode.mockRejectedValueOnce(failure('ADMIN_ACTION_REQUIRES_APPROVAL', '必须携带审批单'))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立，按工单处置'
    await wrapper.vm.confirmReset()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('审批单'))
    expect(wrapper.vm.resetDialogVisible).toBe(true)
    expect(wrapper.vm.resetReason).not.toBe('')
    wrapper.unmount()
  })

  it('receipt=null（未签发收货码）时按钮禁用；直连 confirmReset 不再加第二道客户端闸', async () => {
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ receipt: null }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    // 模板按事实禁用重置按钮（:disabled="submitting || detail.receipt === null"）；
    // confirmReset 本身不做 receipt 判断——"这单能不能重置"的裁决权在服务端，客户端不重复裁决
    wrapper.vm.openReset()
    wrapper.vm.resetApprovalId = APPROVAL
    wrapper.vm.resetReason = '仲裁成立'
    await wrapper.vm.confirmReset()
    expect(mockAdminApi.resetErrandReceiptCode).toHaveBeenCalledWith(ORDER_ID, { reason: '仲裁成立', approvalId: APPROVAL })
    wrapper.unmount()
  })

  it('敏感查看联系方式：选骑手但未接单时拦截；正常路径带 publisherId 与理由', async () => {
    // 用户与理由都以**详情**为准（抽屉动作的事实源是详情，不是列表行）
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ riderId: undefined }))
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openContact()

    wrapper.vm.contactParty = 'rider'
    wrapper.vm.contactReason = '联系骑手核实送达争议'
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('没有骑手'))

    wrapper.vm.contactParty = 'publisher'
    await wrapper.vm.confirmContact()
    await flushPromises()
    expect(mockAdminApi.viewAdminErrandContact).toHaveBeenCalledWith(ORDER_ID, {
      userId: PUBLISHER_ID,
      reason: '联系骑手核实送达争议',
    })
    expect(wrapper.vm.contactResult?.auditLogId).toBeTruthy()
    wrapper.unmount()
  })

  it('敏感查看联系方式：approvalId 填了才带上；理由越界拦截', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openContact()

    wrapper.vm.contactReason = '查'
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()

    wrapper.vm.contactReason = 'x'.repeat(201)
    await wrapper.vm.confirmContact()
    expect(mockAdminApi.viewAdminErrandContact).not.toHaveBeenCalled()

    wrapper.vm.contactReason = '用户来电核实送达地址'
    wrapper.vm.contactApprovalId = APPROVAL
    await wrapper.vm.confirmContact()
    await flushPromises()
    const body = mockAdminApi.viewAdminErrandContact.mock.calls[0][1]
    expect(body.approvalId).toBe(APPROVAL)
    wrapper.unmount()
  })

  it('联系方式回执：号码展示并注明脱敏；缺席按事实呈现并仍显示已审计', async () => {
    const wrapper = await mountPage()
    const shown = wrapper.vm.contactResultText({
      phone: '138****0001', masked: true, hidden: false,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(shown).toBe('138****0001')

    const policyHidden = wrapper.vm.contactResultText({
      phone: undefined, masked: false, hidden: true,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(policyHidden).toContain('策略隐藏')

    const missing = wrapper.vm.contactResultText({
      phone: undefined, masked: false, hidden: false,
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminErrandContactView'])
    expect(missing).toContain('事实缺失')
    wrapper.unmount()
  })

  it('回执文案：NO_OP 不是已执行，REJECTED 带服务端 message', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.receiptText({
      receiptId: 'r', action: 'RECEIPT_CODE_RESET', state: 'NO_OP',
      auditLogId: 'au', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminActionReceipt'])).toContain('同键重放')
    expect(wrapper.vm.receiptText({
      receiptId: 'r', action: 'RECEIPT_CODE_RESET', state: 'REJECTED',
      auditLogId: 'au', message: '策略拒绝', occurredAt: '2026-09-20T02:30:00Z',
    } as Schemas['AdminActionReceipt'])).toContain('策略拒绝')
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listAdminErrandOrders.mockReset()
    mockAdminApi.listAdminErrandOrders
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-9', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002' })]))
    const wrapper = await mountPage()
    await wrapper.vm.orders.loadMore()
    expect(mockAdminApi.listAdminErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cursor-9' }))
    expect(wrapper.vm.orders.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('列表读取失败进错误相位并可重试', async () => {
    mockAdminApi.listAdminErrandOrders.mockRejectedValueOnce(failure('RATE_LIMITED', '请求过快', 429))
    const wrapper = await mountPage()
    expect(wrapper.vm.orders.phase.value).toBe('error')
    expect(wrapper.vm.orders.errorText.value).toContain('tr-7')

    mockAdminApi.listAdminErrandOrders.mockResolvedValueOnce(pageBody([row()]))
    wrapper.vm.refreshActive()
    await flushPromises()
    expect(wrapper.vm.orders.phase.value).toBe('success')
    wrapper.unmount()
  })

  // ------------------------------------------------------------------ P0-2 裁决 / 风险 / 违约回退

  it('裁决按钮只在争议 OPEN 时可用；未开争议时按钮禁用', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    expect(wrapper.vm.disputeOpen).toBe(false)

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.disputeOpen).toBe(true)
    wrapper.unmount()
  })

  it('裁决争议：缺审批单或结论过短都不发请求', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDispute()

    wrapper.vm.disputeApprovalId = '   '
    wrapper.vm.disputeNote = '证据显示骑手超时'
    wrapper.vm.disputeReason = '核实后支持用户'
    await wrapper.vm.confirmDispute()
    expect(mockAdminApi.resolveErrandDispute).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('审批单'))

    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeNote = '短'
    await wrapper.vm.confirmDispute()
    expect(mockAdminApi.resolveErrandDispute).not.toHaveBeenCalled()
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('裁决争议：待确认期走 resolveErrandDispute，售后期走 resolvePostCompletionDispute（不互相串台）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'AWAITING_CONFIRMATION' } }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDispute()
    wrapper.vm.disputeUpholdUser = true
    wrapper.vm.disputeNote = '证据显示骑手超时'
    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeReason = '核实后支持用户'
    await wrapper.vm.confirmDispute()
    await flushPromises()

    expect(mockAdminApi.resolveErrandDispute).toHaveBeenCalledWith(ORDER_ID, {
      upholdUser: true,
      resolutionNote: '证据显示骑手超时',
      approvalId: APPROVAL,
      reason: '核实后支持用户',
    })
    expect(mockAdminApi.resolveErrandPostCompletionDispute).not.toHaveBeenCalled()

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(
      detail({ dispute: { status: 'OPEN', kind: 'POST_SALE' } }))
    wrapper.vm.reopenDetail()
    await flushPromises()
    wrapper.vm.openDispute()
    wrapper.vm.disputeNote = '售后成立'
    wrapper.vm.disputeApprovalId = APPROVAL
    wrapper.vm.disputeReason = '客户举证成功'
    await wrapper.vm.confirmDispute()
    await flushPromises()
    expect(mockAdminApi.resolveErrandPostCompletionDispute).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('登记风险：缺审批单不发请求；确认后按契约 body 提交', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openRisk()

    wrapper.vm.riskTarget = 'HIGH'
    wrapper.vm.riskApprovalId = ''
    wrapper.vm.riskReason = '轨迹异常，疑似刷单'
    await wrapper.vm.confirmRisk()
    expect(mockAdminApi.markErrandRisk).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('审批单'))

    wrapper.vm.riskApprovalId = APPROVAL
    await wrapper.vm.confirmRisk()
    await flushPromises()
    expect(mockAdminApi.markErrandRisk).toHaveBeenCalledWith(ORDER_ID, {
      risk: 'HIGH',
      approvalId: APPROVAL,
      reason: '轨迹异常，疑似刷单',
    })
    wrapper.unmount()
  })

  it('违约回退：无骑手事实不发请求；有骑手且带审批单才提交', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ riderId: undefined }))
    wrapper.vm.openDetail(row())
    await flushPromises()
    wrapper.vm.openDefault()
    wrapper.vm.defaultApprovalId = APPROVAL
    wrapper.vm.defaultReason = '骑手失联未送达'
    await wrapper.vm.confirmDefault()
    expect(mockAdminApi.declareErrandRiderDefault).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('骑手'))

    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    wrapper.vm.openDefault()
    wrapper.vm.defaultApprovalId = APPROVAL
    wrapper.vm.defaultReason = '骑手失联未送达'
    await wrapper.vm.confirmDefault()
    await flushPromises()
    expect(mockAdminApi.declareErrandRiderDefault).toHaveBeenCalledWith(ORDER_ID, {
      approvalId: APPROVAL,
      reason: '骑手失联未送达',
    })
    wrapper.unmount()
  })

  it('定向邀约：只有"已付款且没人接"才挂入口；选了 6 小时档就按 360 分钟提交，名单就地插入不整表重拉', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.listAdminRiders.mockResolvedValue({
      items: [{ userId: RIDER_ID, handle: '骑手小李', state: 'ACTIVE', qualificationLevel: 'VERIFIED' }],
      nextCursor: null, hasMore: false,
    })
    mockAdminApi.inviteErrandRider.mockResolvedValue({
      inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i1', riderId: RIDER_ID, state: 'PENDING',
      expired: false, expiresAt: '2026-09-18T12:00:00Z', updatedAt: '2026-09-18T06:00:00Z',
    })

    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    expect(wrapper.vm.detailPhase).toBe('success')
    // 入口只在"待接单"出现；有骑手的那一刻就不该再出现
    expect(wrapper.vm.inviteOpenable).toBe(true)
    expect(mockAdminApi.listErrandRiderInvites).toHaveBeenCalledWith(ORDER_ID)
    expect(mockAdminApi.listAdminRiders).toHaveBeenCalledWith({ limit: 50, state: 'ACTIVE' })

    wrapper.vm.inviteRiderId = RIDER_ID
    wrapper.vm.inviteTtlMinutes = 360
    await wrapper.vm.submitInvite()
    await flushPromises()
    expect(mockAdminApi.inviteErrandRider).toHaveBeenCalledWith(ORDER_ID, {
      riderId: RIDER_ID, ttlMinutes: 360,
    })
    expect(wrapper.vm.invites.map((invite) => invite.riderId)).toEqual([RIDER_ID])
    expect(wrapper.vm.inviteRiderId).toBe('')
    expect(mockElMessage.success).toHaveBeenCalled()

    // 有骑手 → 入口消失（请了也接不了）
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail())
    wrapper.vm.reopenDetail()
    await flushPromises()
    expect(wrapper.vm.inviteOpenable).toBe(false)
    wrapper.unmount()
  })

  it('定向邀约：缺省 2 小时不显式传 ttlMinutes（走服务端缺省，避免契约与默认值两处漂移）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminErrandOrder.mockResolvedValue(detail({ state: 'PAID', riderId: undefined }))
    mockAdminApi.inviteErrandRider.mockResolvedValue({
      inviteId: '0197ffff-7bbb-7ccc-8ddd-eeeeffff00i2', riderId: RIDER_ID, state: 'PENDING',
      expired: false, expiresAt: '2026-09-18T10:00:00Z', updatedAt: '2026-09-18T08:00:00Z',
    })
    wrapper.vm.openDetail(row({ state: 'PAID', riderId: undefined }))
    await flushPromises()
    wrapper.vm.inviteRiderId = RIDER_ID
    await wrapper.vm.submitInvite()
    await flushPromises()
    expect(mockAdminApi.inviteErrandRider).toHaveBeenCalledWith(ORDER_ID, {
      riderId: RIDER_ID, ttlMinutes: undefined,
    })
    wrapper.unmount()
  })
})
