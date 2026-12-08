/**
 * 二手仲裁工作台用例（2026-11-28 重写后）。
 *
 * 钉的是"会不会判错钱"的分级口径在页面上的落法：
 *  - 缺省页签按待裁决（FILED）取队列；选案件加载订单详情；
 *  - 不动钱的裁决（调解）凭理由直接提交——不带审批单、不发动态码；
 *  - 退款类裁决：没选审批单时在页面把住不发；带审批单提交时金额与动态码齐全；
 *  - 待执行页签的执行走订单强操作端点（EXECUTE_ARBITRATION）；
 *  - 举证在无媒体权限时不出图片位（gate 文案），不发签发请求。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Workbench from './disputes.vue'

const mockAdminApi = vi.hoisted(() => ({
  listSecondhandDisputes: vi.fn(),
  ruleSecondhandDispute: vi.fn(),
  getAdminOrderDetail: vi.fn(),
  getSecondhandDisputeTerms: vi.fn(),
  listOrderConversation: vi.fn(),
  getAdminMediaAuditUrl: vi.fn(),
  listApprovals: vi.fn(),
  createApproval: vi.fn(),
  actOnOrder: vi.fn(),
}))
vi.mock('@/v2/api/admin', () => mockAdminApi)

// media.review 权限门用例要控制有效权限集：mock shared/permissions 的数据源（api/auth）
const mockAuthApi = vi.hoisted(() => ({ myPermissions: vi.fn() }))
vi.mock('@/v2/api/auth', () => mockAuthApi)

const mockElMessage = vi.hoisted(() => ({
  success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn(),
}))
const mockElMessageBox = vi.hoisted(() => ({ prompt: vi.fn(), confirm: vi.fn(), alert: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return {
    ...mod,
    ElMessage: mockElMessage,
    ElMessageBox: mockElMessageBox,
  }
})

const CASE_ID = '018f0000-0000-7000-8000-00000000c1a1'
const ORDER_ID = '018f0000-0000-7000-8000-00000000c2b2'
const APPROVAL_ID = '018f0000-0000-7000-8000-00000000c3c3'
const MEDIA_ID = '018f0000-0000-7000-8000-00000000c4d4'

function queueRow(overrides: Record<string, unknown> = {}) {
  return {
    orderId: ORDER_ID,
    orderNo: 'SH-2027-0001',
    listingId: '018f0000-0000-7000-8000-00000000c5e5',
    buyerId: '018f0000-0000-7000-8000-00000000c6f6',
    sellerId: '018f0000-0000-7000-8000-00000000c7a7',
    caseId: CASE_ID,
    claim: '商品与描述不符',
    applicantId: '018f0000-0000-7000-8000-00000000c6f6',
    respondentId: '018f0000-0000-7000-8000-00000000c7a7',
    state: 'FILED',
    filedAt: '2027-01-15T02:00:00Z',
    evidenceDeadline: '2027-01-17T02:00:00Z',
    escrowReleased: false,
    paidAmountMinor: 12_800,
    refundableCeilingMinor: 12_300,
    currency: 'CNY',
    ...overrides,
  } as never
}

function orderDetail(overrides: Record<string, unknown> = {}) {
  return {
    id: ORDER_ID,
    orderNo: 'SH-2027-0001',
    listingTitle: '九成新机械键盘',
    buyerId: '018f0000-0000-7000-8000-00000000c6f6',
    sellerId: '018f0000-0000-7000-8000-00000000c7a7',
    orderState: 'SHIPPED',
    paymentState: 'PAID',
    shippingState: 'SHIPPED',
    escrowState: 'HELD',
    settlementState: 'NOT_SETTLED',
    priceMinor: 12_800,
    paidMinor: 12_800,
    refundedMinor: 0,
    currency: 'CNY',
    version: 5,
    createdAt: '2027-01-15T01:00:00Z',
    timeline: [],
    refundableMinor: 12_300,
    arbitrations: [{
      caseId: CASE_ID,
      applicantId: '018f0000-0000-7000-8000-00000000c6f6',
      respondentId: '018f0000-0000-7000-8000-00000000c7a7',
      claim: '商品与描述不符',
      state: 'FILED',
      filedAt: '2027-01-15T02:00:00Z',
      evidenceDeadline: '2027-01-17T02:00:00Z',
      evidences: [{
        evidenceId: '018f0000-0000-7000-8000-00000000c8b8',
        submittedBy: '018f0000-0000-7000-8000-00000000c6f6',
        fileReference: MEDIA_ID,
        description: '开箱即破损',
        submittedAt: '2027-01-15T03:00:00Z',
        lateSubmission: false,
      }],
    }],
    ...overrides,
  } as never
}

async function mountPage() {
  const wrapper = mount(Workbench, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(async () => {
  vi.clearAllMocks()
  const { resetPermissions } = await import('@/v2/shared/permissions')
  resetPermissions()
  mockAdminApi.listSecondhandDisputes.mockResolvedValue({
    items: [queueRow()], nextCursor: null, hasMore: false,
  } as never)
  mockAdminApi.getAdminOrderDetail.mockResolvedValue(orderDetail())
  mockAdminApi.listApprovals.mockResolvedValue({ items: [], nextCursor: null, hasMore: false } as never)
  // 缺省权限集：有 media.review（举证预览用例再显式关掉）
  mockAuthApi.myPermissions.mockResolvedValue({
    keys: ['media.review'], permissions: [], source: 'BUILTIN',
  })
})

describe('二手仲裁工作台', () => {
  it('按选中案件和理由读取下单存档，提示不可用的原图', async () => {
    mockAdminApi.getSecondhandDisputeTerms.mockResolvedValue({
      terms: [],
      listingSnapshot: {
        listingVersion: 6, description: '左耳有裂痕', conditionLevel: 'FAIR', imageCount: 2,
        images: [{ mediaId: MEDIA_ID, url: 'https://signed/original' }],
      },
    })
    const wrapper = await mountPage()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getSecondhandDisputeTerms).not.toHaveBeenCalled()

    wrapper.vm.termsReason = '核实下单时的商品说明'
    await wrapper.vm.loadOrderTerms()
    await flushPromises()
    expect(mockAdminApi.getSecondhandDisputeTerms)
      .toHaveBeenCalledExactlyOnceWith(ORDER_ID, CASE_ID, '核实下单时的商品说明')
    expect(wrapper.vm.orderEvidence?.listingSnapshot?.description).toBe('左耳有裂痕')
    expect(wrapper.find('.v2-sh-disputes__snapshot-description').text()).toBe('左耳有裂痕')
    expect(wrapper.text()).toContain('部分原图暂不可查看')
    wrapper.unmount()
  })

  it('聊天取证可按游标加载更早消息，并在失败后保留已加载记录', async () => {
    mockElMessageBox.prompt.mockResolvedValue({ value: '仲裁取证' })
    const first = { id: 'first', body: '最新证据', sentAt: '2027-01-15T04:00:00Z' }
    const older = { id: 'older', body: '更早证据', sentAt: '2027-01-15T03:00:00Z' }
    mockAdminApi.listOrderConversation.mockResolvedValueOnce({ messages: [first], nextCursor: 'first', hasMore: true })
      .mockRejectedValueOnce(new Error('网络错误'))
      .mockResolvedValueOnce({ messages: [older, first], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await wrapper.vm.wb.openConversation()
    expect(wrapper.vm.wb.conversation.value.messages).toEqual([first])
    await wrapper.vm.wb.loadOlderConversation()
    expect(wrapper.vm.wb.conversation.value.messages).toEqual([first])
    expect(wrapper.vm.wb.conversationPhase.value).toBe('error')
    await wrapper.vm.wb.loadOlderConversation()
    expect(mockAdminApi.listOrderConversation).toHaveBeenLastCalledWith(
      ORDER_ID, '仲裁取证', { skipCache: true }, 'first')
    expect(wrapper.vm.wb.conversation.value.messages).toEqual([older, first])
    expect(wrapper.vm.wb.conversation.value.hasMore).toBe(false)
    wrapper.unmount()
  })

  it('缺省页签按待裁决（FILED）取队列；选中案件加载订单详情与举证签名地址', async () => {
    mockAdminApi.getAdminMediaAuditUrl.mockResolvedValue({
      mediaId: MEDIA_ID, url: 'https://signed/audit', expiresAt: '2027-01-15T04:00:00Z',
    } as never)
    const wrapper = await mountPage()
    expect(mockAdminApi.listSecondhandDisputes).toHaveBeenCalledWith(
      expect.objectContaining({ state: 'FILED' }), expect.anything())
    expect(wrapper.vm.wb.list.rows.value).toHaveLength(1)

    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getAdminOrderDetail).toHaveBeenCalledWith(ORDER_ID, expect.anything())
    expect(mockAdminApi.getAdminMediaAuditUrl).toHaveBeenCalledWith(MEDIA_ID, expect.anything())
    expect(wrapper.vm.evidenceList).toHaveLength(1)
    wrapper.unmount()
  })

  it('不动钱的裁决（调解）：凭理由直接提交，不带审批单也不发动态码', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()
    wrapper.vm.wb.ruling.value = 'MEDIATED'
    wrapper.vm.wb.reason.value = '双方已线下和解，卖家自愿补发配件'
    await wrapper.vm.wb.submitRuling()
    await flushPromises()

    expect(mockAdminApi.ruleSecondhandDispute).toHaveBeenCalledTimes(1)
    const [, body, otp] = mockAdminApi.ruleSecondhandDispute.mock.calls[0]
    expect(body.ruling).toBe('MEDIATED')
    expect(body.approvalId).toBeUndefined()
    expect(otp).toBe('')
    expect(mockElMessage.success).toHaveBeenCalled()
    // 裁决成功后就地转入待执行页签
    expect(wrapper.vm.wb.tab.value).toBe('RULED')
    wrapper.unmount()
  })

  it('退款类裁决：没选审批单时页面把住不发；选了审批单则金额与动态码齐全', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()
    wrapper.vm.wb.ruling.value = 'REFUND_PARTIAL'
    wrapper.vm.wb.reason.value = '商品破损，双方各让一步'
    wrapper.vm.wb.refundAmountText.value = '30'

    // 没有审批单与动态码：页面拦截，请求不出门
    await wrapper.vm.wb.submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="ruling-problem"]').exists()).toBe(true)

    // 补齐审批单与动态码：请求带金额，动态码经参数透传（进 X-MFA-Code 头）
    wrapper.vm.wb.approvalId.value = APPROVAL_ID
    wrapper.vm.wb.otpCode.value = '123456'
    mockAdminApi.ruleSecondhandDispute.mockResolvedValue({
      orderId: ORDER_ID, caseId: CASE_ID, state: 'RULED', ruling: 'REFUND_PARTIAL', ruledAt: '2027-01-15T05:00:00Z',
    } as never)
    await wrapper.vm.wb.submitRuling()
    await flushPromises()
    expect(mockAdminApi.ruleSecondhandDispute).toHaveBeenCalledTimes(1)
    const [calledOrderId, body, otp] = mockAdminApi.ruleSecondhandDispute.mock.calls[0]
    expect(calledOrderId).toBe(ORDER_ID)
    expect(body.refundAmountMinor).toBe(3_000)
    expect(body.approvalId).toBe(APPROVAL_ID)
    expect(otp).toBe('123456')
    wrapper.unmount()
  })

  it('待执行页签：执行走订单强操作端点（EXECUTE_ARBITRATION）；动钱的结论要审批单与动态码', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      items: [queueRow({ state: 'RULED', ruling: 'REFUND_PARTIAL', refundAmountMinor: 3_000,
        ruledAt: '2027-01-15T05:00:00Z' })],
      nextCursor: null, hasMore: false,
    } as never)
    const base = orderDetail() as Record<string, unknown>
    const firstCase = (base.arbitrations as Array<Record<string, unknown>>)[0]
    mockAdminApi.getAdminOrderDetail.mockResolvedValue(orderDetail({
      arbitrations: [firstCase, {
        caseId: CASE_ID, state: 'RULED', ruling: 'REFUND_PARTIAL',
        refundAmountMinor: 3_000, currency: 'CNY',
        applicantId: '018f0000-0000-7000-8000-00000000c6f6',
        respondentId: '018f0000-0000-7000-8000-00000000c7a7',
        claim: '商品与描述不符', filedAt: '2027-01-15T02:00:00Z',
        evidenceDeadline: '2027-01-17T02:00:00Z', ruledAt: '2027-01-15T05:00:00Z', evidences: [],
      }],
    }))
    mockAdminApi.actOnOrder.mockResolvedValue({
      receiptId: ORDER_ID, action: 'EXECUTE_ARBITRATION', state: 'APPLIED',
      auditLogId: 'audit-1', tenantId: '101', message: 'ok', occurredAt: '2027-01-15T06:00:00Z',
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.wb.changeTab('RULED')
    await flushPromises()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()

    // 动钱的执行：没审批单时页面把住
    wrapper.vm.wb.reason.value = '按裁决执行退款'
    await wrapper.vm.wb.executeRuling()
    expect(mockAdminApi.actOnOrder).not.toHaveBeenCalled()

    wrapper.vm.wb.approvalId.value = APPROVAL_ID
    wrapper.vm.wb.otpCode.value = '654321'
    await wrapper.vm.wb.executeRuling()
    await flushPromises()
    expect(mockAdminApi.actOnOrder).toHaveBeenCalledTimes(1)
    const [body, otp] = mockAdminApi.actOnOrder.mock.calls[0]
    expect(body.action).toBe('EXECUTE_ARBITRATION')
    expect(body.caseId).toBe(CASE_ID)
    expect(body.approvalId).toBe(APPROVAL_ID)
    expect(otp).toBe('654321')
    wrapper.unmount()
  })

  it('无 media.review 权限：举证不出图片位（gate 文案），也不发签发请求', async () => {
    mockAuthApi.myPermissions.mockResolvedValue({ keys: [], permissions: [], source: 'BUILTIN' })
    const { reloadPermissions } = await import('@/v2/shared/permissions')
    await reloadPermissions(true)
    const wrapper = await mountPage()
    await wrapper.vm.wb.select(wrapper.vm.wb.list.rows.value[0])
    await flushPromises()
    expect(mockAdminApi.getAdminMediaAuditUrl).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="media-gate"]').exists()).toBe(true)
    wrapper.unmount()
  })
})
