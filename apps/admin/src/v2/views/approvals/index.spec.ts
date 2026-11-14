/**
 * 审批中心页（V129）：申请 → 复核 → 详情。
 *
 * 钉住三件事：筛选参数真的进了查询、驳回必须写意见、服务端拒绝（申请人自审/重复表决）
 * 原话上屏而不是伪装成功。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = {
  listApprovals: vi.fn(),
  createApproval: vi.fn(),
  decideApproval: vi.fn(),
  getApproval: vi.fn(),
  getApprovalSummary: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

const APPROVAL_ID = '0197cccc-7bbb-7ccc-8ddd-eeeeffff00aa'
const TARGET_ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const REQUESTER = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c1'

function approval(overrides: Record<string, unknown> = {}) {
  return {
    id: APPROVAL_ID,
    state: 'PENDING',
    action: 'FORCE_REFUND',
    targetType: 'secondhand_order',
    targetId: TARGET_ID,
    amountMinor: 50_000,
    currency: 'CNY',
    reason: '买家投诉商品破损',
    requiredApprovals: 1,
    approvedCount: 0,
    requestedBy: REQUESTER,
    requestedRole: 'SCHOOL_ADMIN',
    requestedAt: '2026-10-31T02:00:00Z',
    expiresAt: '2026-11-01T02:00:00Z',
    decisions: [],
    ...overrides,
  }
}

function page(items: ReturnType<typeof approval>[]) {
  return { items, nextCursor: null, hasMore: false }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listApprovals.mockResolvedValue(page([approval()]))
  mockAdminApi.getApprovalSummary.mockResolvedValue({ pendingCount: 3 })
})

describe('审批中心页（V129）', () => {
  it('列表：挂载即拉取；状态/动作筛选进查询串', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listApprovals).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))

    wrapper.vm.stateFilter = 'APPROVED'
    wrapper.vm.actionFilter = 'FORCE_REFUND'
    await wrapper.vm.list.reload()
    await flushPromises()
    expect(mockAdminApi.listApprovals).toHaveBeenLastCalledWith(expect.objectContaining({
      state: 'APPROVED', action: 'FORCE_REFUND', limit: 20,
    }))
    wrapper.unmount()
  })

  it('发起申请：目标/理由不全不发请求；金额与币种成对提交，成功后重拉', async () => {
    mockAdminApi.createApproval.mockResolvedValue(approval())
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    expect(wrapper.vm.createValid).toBe(false)

    wrapper.vm.createForm.targetId = TARGET_ID
    wrapper.vm.createForm.reason = '买家投诉商品破损，凭证号 2026-1031'
    wrapper.vm.createForm.amountMinor = '50000'
    expect(wrapper.vm.createValid).toBe(true)
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createApproval).toHaveBeenCalledWith({
      action: 'FORCE_REFUND',
      targetType: 'SECONDHAND_ORDER',
      targetId: TARGET_ID,
      amountMinor: 50_000,
      currency: 'CNY',
      reason: '买家投诉商品破损，凭证号 2026-1031',
    })
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.vm.createVisible).toBe(false)

    // 不涉及资金的动作用省略金额：不能给服务端发 amountMinor=0
    mockAdminApi.createApproval.mockClear()
    wrapper.vm.openCreate()
    wrapper.vm.createForm.action = 'ORDER_CLOSE'
    await flushPromises()
    expect(wrapper.vm.createForm.amountMinor).toBe('')
    wrapper.vm.createForm.targetId = TARGET_ID
    wrapper.vm.createForm.reason = '关闭未成交订单'
    await wrapper.vm.submitCreate()
    await flushPromises()
    expect(mockAdminApi.createApproval).toHaveBeenCalledWith(expect.not.objectContaining({ amountMinor: expect.anything() }))
    wrapper.unmount()
  })

  it('复核：驳回必须写意见；通过可直接提交；服务端拒绝原话上屏', async () => {
    mockAdminApi.decideApproval.mockResolvedValue(approval({ state: 'REJECTED', approvedCount: 0 }))
    const wrapper = await mountPage()
    const row = approval()

    wrapper.vm.openDecision(row, 'REJECT')
    wrapper.vm.decisionComment = '短'
    expect(wrapper.vm.decisionValid).toBe(false)
    wrapper.vm.decisionComment = '证据不足，补充物流凭证后再申请'
    expect(wrapper.vm.decisionValid).toBe(true)
    await wrapper.vm.submitDecision()
    await flushPromises()
    expect(mockAdminApi.decideApproval).toHaveBeenCalledWith(APPROVAL_ID, {
      decision: 'REJECT', comment: '证据不足，补充物流凭证后再申请',
    })
    expect(wrapper.vm.decisionVisible).toBe(false)

    // 申请人自审：服务端 409 原话留在弹窗里
    mockAdminApi.decideApproval.mockRejectedValue(new Error('申请人不得复核自己的审批单（四眼原则），请由其他管理员复核'))
    wrapper.vm.openDecision(row, 'APPROVE')
    await wrapper.vm.submitDecision()
    await flushPromises()
    expect(wrapper.vm.decisionError).toContain('四眼原则')
    expect(wrapper.vm.decisionVisible).toBe(true)
    wrapper.unmount()
  })

  it('详情：按 id 拉取并展示复核记录；失败关闭抽屉并提示', async () => {
    mockAdminApi.getApproval.mockResolvedValue(approval({
      state: 'APPROVED',
      approvedCount: 1,
      decisions: [{
        id: '0197eeee-7bbb-7ccc-8ddd-eeeeffff00d1',
        actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c2',
        actorRole: 'SCHOOL_ADMIN',
        decision: 'APPROVE',
        comment: '同意退款',
        decidedAt: '2026-10-31T03:00:00Z',
      }],
    }))
    const wrapper = await mountPage()
    await wrapper.vm.openDetail(approval())
    await flushPromises()
    expect(mockAdminApi.getApproval).toHaveBeenCalledWith(APPROVAL_ID)
    expect(wrapper.vm.detail?.decisions[0].decision).toBe('APPROVE')

    mockAdminApi.getApproval.mockRejectedValue(new Error('审批单不存在或不属于当前学校'))
    await wrapper.vm.openDetail(approval())
    await flushPromises()
    expect(wrapper.vm.detailVisible).toBe(false)
    expect(mockElMessage.error).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('待复核存量卡：进页面即取汇总，复核后重取；读失败不显示 0', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.getApprovalSummary).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.getApprovalSummary).toHaveBeenCalledWith({ skipCache: true })
    expect(wrapper.vm.summary?.pendingCount).toBe(3)

    mockAdminApi.decideApproval.mockResolvedValue(approval({ state: 'APPROVED', approvedCount: 1 }))
    wrapper.vm.openDecision(approval(), 'APPROVE')
    await wrapper.vm.submitDecision()
    await flushPromises()
    expect(mockAdminApi.getApprovalSummary).toHaveBeenCalledTimes(2)

    mockAdminApi.getApprovalSummary.mockRejectedValue(new Error('汇总不可用'))
    await wrapper.vm.loadSummary()
    // 失败时 summary 置 null 且留错误码：0 会被读成"没有待办了"。
    expect(wrapper.vm.summary).toBeNull()
    expect(wrapper.vm.summaryError).toContain('汇总不可用')
    wrapper.unmount()
  })
})
