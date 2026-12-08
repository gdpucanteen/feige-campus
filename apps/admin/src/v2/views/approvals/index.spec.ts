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
const session = vi.hoisted(() => ({ current: 'school-a' }))
vi.mock('../../api/session', async (original) => ({ ...(await original<typeof import('../../api/session')>()), verificationSession: () => session.current }))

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
  session.current = 'school-a'
  vi.resetAllMocks()
  mockAdminApi.listApprovals.mockResolvedValue(page([approval()]))
  mockAdminApi.getApprovalSummary.mockResolvedValue({ pendingCount: 3 })
})

describe('审批中心页（V129）', () => {
  it('切校后丢弃在途详情，并阻断提交已加载的复核', async () => {
    const row = approval({ targetType: 'errand_order' })
    const wrapper = await mountPage()
    let resolve!: (value: unknown) => void
    mockAdminApi.getApproval.mockReturnValueOnce(new Promise((done) => { resolve = done }))
    const loading = wrapper.vm.openDecision(row, 'APPROVE')
    session.current = 'school-b'
    resolve(row)
    await loading
    await wrapper.vm.submitDecision()
    expect(mockAdminApi.decideApproval).not.toHaveBeenCalled()
    mockAdminApi.getApproval.mockResolvedValueOnce(row)
    await wrapper.vm.openDecision(row, 'APPROVE')
    session.current = 'school-c'
    await wrapper.vm.submitDecision()
    expect(mockAdminApi.decideApproval).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each([true, false])('旧复核回包不改变新复核窗口，成功=%s', async (success) => {
    const wrapper = await mountPage()
    let finish!: () => void
    mockAdminApi.decideApproval.mockReturnValueOnce(new Promise((resolve, reject) => {
      finish = () => success ? resolve(approval()) : reject(new Error('old-review-error'))
    }))
    await wrapper.vm.openDecision(approval(), 'APPROVE')
    const pending = wrapper.vm.submitDecision()
    await wrapper.vm.openDecision(approval({ id: 'second' }), 'APPROVE')
    finish()
    await pending
    expect(wrapper.vm.decisionVisible).toBe(true)
    expect(wrapper.text()).not.toContain('old-review-error')
    wrapper.unmount()
  })
  it('跑腿申请仅提供可执行动作，切换类型时清除不适用的动作', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openCreate()
    wrapper.vm.createForm.action = 'ORDER_CLOSE'
    wrapper.vm.createForm.targetType = 'ERRAND_ORDER'
    await flushPromises()
    const actions = wrapper.find('[data-testid="approval-create-action"]').findAll('option')
      .map((item) => item.attributes('value'))
    expect(actions).toContain('ERRAND_CONFIRM_DISPUTE_UPHOLD')
    expect(actions).not.toContain('ERRAND_DISPUTE_RESOLVE')
    expect(actions).not.toContain('ORDER_CLOSE')
    expect(wrapper.vm.createForm.action).toBe('FORCE_REFUND')
    wrapper.unmount()
  })

  it('复核和详情显示同一冻结承诺，历史记录明确标注缺失', async () => {
    const historical = approval({ action: 'ERRAND_DISPUTE_RESOLVE', targetType: 'errand_order' })
    const frozen = approval({
      action: 'ERRAND_CONFIRM_DISPUTE_UPHOLD', targetType: 'errand_order',
      errandCommitment: { action: 'ERRAND_CONFIRM_DISPUTE_UPHOLD', orderVersion: 7, impacts: [{
        kind: 'WALLET_REFUND', amount: { minor: 1234, currency: 'CNY' },
        subjectId: 'beneficiary-42', eventId: 'refund-event-42', disposition: 'REGISTERED_NO_NEW',
      }, {
        kind: 'RIDER_DEBIT', from: 'RIDER_SETTLEMENT_ACCOUNT', to: 'ESCROW',
        subjectId: 'rider-debit-42', disposition: 'FIRST_SUBMISSION',
      }] },
    })
    let resolveReview!: (value: unknown) => void
    mockAdminApi.getApproval.mockReturnValueOnce(new Promise((resolve) => { resolveReview = resolve }))
      .mockResolvedValueOnce(frozen).mockResolvedValueOnce(historical)
    const wrapper = await mountPage()
    wrapper.vm.openDecision(approval({ action: frozen.action, targetType: 'errand_order' }), 'APPROVE')
    await wrapper.vm.submitDecision()
    expect(mockAdminApi.decideApproval).not.toHaveBeenCalled()
    expect(mockAdminApi.getApproval).toHaveBeenCalledWith(APPROVAL_ID, expect.objectContaining({ skipCache: true, assertCurrent: expect.any(Function) }))
    resolveReview(frozen)
    await flushPromises()
    expect(wrapper.text()).toContain('refund-event-42')
    expect(wrapper.text()).toContain('beneficiary-42')
    expect(wrapper.text()).toContain('资金来源骑手结算账户 · rider-debit-42')
    await wrapper.vm.openDetail(frozen)
    expect(wrapper.findAll('[data-testid="approval-frozen-impact"]')).toHaveLength(2)
    await wrapper.vm.openDetail(historical)
    expect(wrapper.text()).toContain('此历史审批未保存冻结承诺')
    wrapper.unmount()
  })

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
    }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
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
    expect(mockAdminApi.getApproval).toHaveBeenCalledWith(APPROVAL_ID, expect.objectContaining({ skipCache: true, assertCurrent: expect.any(Function) }))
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

  it('筛选变化自动重查：改状态/动作即重打服务端（新条件不带旧游标）', async () => {
    mockAdminApi.listApprovals.mockClear()
    const wrapper = await mountPage()
    await flushPromises()
    const callsAfterMount = mockAdminApi.listApprovals.mock.calls.length

    // 只改状态：watch 触发 reload，无需手点刷新
    wrapper.vm.stateFilter = 'APPROVED'
    await flushPromises()
    expect(mockAdminApi.listApprovals.mock.calls.length).toBeGreaterThan(callsAfterMount)
    expect(mockAdminApi.listApprovals).toHaveBeenLastCalledWith(expect.objectContaining({
      state: 'APPROVED', limit: 20,
    }))

    // 再改动作：同样自动重查且两个条件都进查询串
    wrapper.vm.actionFilter = 'FORCE_REFUND'
    await flushPromises()
    expect(mockAdminApi.listApprovals).toHaveBeenLastCalledWith(expect.objectContaining({
      state: 'APPROVED', action: 'FORCE_REFUND', limit: 20,
    }))
    wrapper.unmount()
  })
})
