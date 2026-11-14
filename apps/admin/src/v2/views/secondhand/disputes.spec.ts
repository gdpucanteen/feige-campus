import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Disputes from './disputes.vue'

vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessage: { success: vi.fn(), error: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  listSecondhandDisputes: vi.fn(),
  ruleSecondhandDispute: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const disputeItems = {
  items: [
    {
      orderId: '01JTEST0000000000000000001',
      orderNo: 'SH20261025001',
      listingId: '01JTEST0000000000000000002',
      buyerId: '01JTEST0000000000000000003',
      sellerId: '01JTEST0000000000000000004',
      caseId: '01JTEST0000000000000000005',
      claim: '商品与描述不符',
      applicantId: '01JTEST0000000000000000003',
      respondentId: '01JTEST0000000000000000004',
      state: 'FILED',
      filedAt: '2026-10-25T01:00:00Z',
      evidenceDeadline: '2026-10-28T01:00:00Z',
    },
  ],
  nextCursor: null,
  hasMore: false,
}

async function mountPage() {
  const wrapper = mount(Disputes, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.listSecondhandDisputes.mockResolvedValue(disputeItems as never)
  mockAdminApi.ruleSecondhandDispute.mockResolvedValue({
    orderId: disputeItems.items[0].orderId,
    caseId: disputeItems.items[0].caseId,
    state: 'RULED',
    ruling: 'REFUND_FULL',
    ruledAt: '2026-10-25T02:00:00Z',
  } as never)
})

describe('二手仲裁队列（P2-7）', () => {
  it('首屏加载未裁决纠纷列表', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('success')
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
  })

  it('裁决弹窗提交后调用 ruling 接口', async () => {
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    ;(wrapper.vm as any).openRuling(row)
    ;(wrapper.vm as any).rulingForm.judgement = 'BUYER'
    ;(wrapper.vm as any).rulingForm.reason = '商品确与描述不符，支持买家退款'
    await (wrapper.vm as any).submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).toHaveBeenCalledWith(
      row.orderId,
      expect.objectContaining({ judgement: 'BUYER', reason: expect.stringContaining('商品') }),
    )
  })

  it('调解结案（MEDIATED）：提交 judgement=MEDIATED，理由即调解记录', async () => {
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    ;(wrapper.vm as any).openRuling(row)
    ;(wrapper.vm as any).rulingForm.judgement = 'MEDIATED'
    ;(wrapper.vm as any).rulingForm.reason = '卖家自愿补偿 20 元，线下已转账'
    await (wrapper.vm as any).submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).toHaveBeenCalledWith(
      row.orderId,
      expect.objectContaining({
        judgement: 'MEDIATED',
        reason: '卖家自愿补偿 20 元，线下已转账',
      }),
    )
  })

  it('期外案件（已放款 + 到账期已结束）：默认落调解结案，判买家退款在本地就被拦下，不发请求', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      ...disputeItems,
      items: [{ ...disputeItems.items[0], escrowReleased: true, payoutHoldUntil: '2020-01-01T00:00:00Z' }],
    } as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    expect((wrapper.vm as any).refundRulingBlocked(row)).toBe(true)
    ;(wrapper.vm as any).openRuling(row)
    // 2026-11-14 起期外默认落在 MEDIATED（双方和解、不动资金），不再用"驳回申请"当调解
    expect((wrapper.vm as any).rulingForm.judgement).toBe('MEDIATED')

    ;(wrapper.vm as any).rulingForm.judgement = 'BUYER'
    ;(wrapper.vm as any).rulingForm.reason = '商品与描述不符，要求退款'
    await (wrapper.vm as any).submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).not.toHaveBeenCalled()
    expect((wrapper.vm as any).rulingForm.reason).toBe('商品与描述不符，要求退款')
  })

  it('期内案件（已放款但到账期未到）：默认判买家退款，提示带上到账期时刻', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      ...disputeItems,
      items: [{ ...disputeItems.items[0], escrowReleased: true, payoutHoldUntil: '2099-01-01T00:00:00Z' }],
    } as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    expect((wrapper.vm as any).refundRulingBlocked(row)).toBe(false)
    ;(wrapper.vm as any).openRuling(row)
    expect((wrapper.vm as any).rulingForm.judgement).toBe('BUYER')
    // 弹窗体在 element-plus 里是懒挂载的，直接验提示文案函数本身（弹窗里绑的就是它）
    const hint = (wrapper.vm as any).rulingHintOf(row) as string
    expect(hint).toContain('到账期')
    expect(hint).toContain('2099')
  })

  it('已取货案件：全额退款超过可退上限时判买家被禁，默认转调解，提示写明最多可退多少', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      ...disputeItems,
      items: [{
        ...disputeItems.items[0],
        escrowReleased: false,
        paidAmountMinor: 13556,
        refundableCeilingMinor: 13056,
      }],
    } as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    expect((wrapper.vm as any).refundExceedsCeiling(row)).toBe(true)
    expect((wrapper.vm as any).buyerRulingBlocked(row)).toBe(true)
    ;(wrapper.vm as any).openRuling(row)
    expect((wrapper.vm as any).rulingForm.judgement).toBe('MEDIATED')
    const hint = (wrapper.vm as any).rulingHintOf(row) as string
    expect(hint).toContain('运费不参与退款')
    expect(hint).toContain('135.56')

    ;(wrapper.vm as any).rulingForm.judgement = 'BUYER'
    ;(wrapper.vm as any).rulingForm.reason = '商品与描述不符，要求全额退款'
    await (wrapper.vm as any).submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).not.toHaveBeenCalled()
  })

  it('币种消费服务端下发值：金额与币种成对出场，不再硬编码 CNY（契约 currency 闭环）', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      ...disputeItems,
      items: [{
        ...disputeItems.items[0],
        escrowReleased: false,
        paidAmountMinor: 13556,
        refundableCeilingMinor: 13056,
        currency: 'USD',
      }],
    } as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    const hint = (wrapper.vm as any).rulingHintOf(row) as string
    // formatMoneyMinor 的非 CNY 币种输出 "USD 135.56" 形态；硬编码 CNY 会输出 ¥135.56
    expect(hint).toContain('USD 135.56')
    expect(hint).toContain('USD 130.56')
    expect(hint).not.toContain('¥')
  })

  it('未取货案件（上限等于实付）：判买家照常可用', async () => {
    mockAdminApi.listSecondhandDisputes.mockResolvedValue({
      ...disputeItems,
      items: [{
        ...disputeItems.items[0],
        escrowReleased: false,
        paidAmountMinor: 12800,
        refundableCeilingMinor: 12800,
      }],
    } as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    expect((wrapper.vm as any).refundExceedsCeiling(row)).toBe(false)
    ;(wrapper.vm as any).openRuling(row)
    expect((wrapper.vm as any).rulingForm.judgement).toBe('BUYER')
  })

  it('理由不足 4 字时不提交', async () => {
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    ;(wrapper.vm as any).openRuling(row)
    ;(wrapper.vm as any).rulingForm.reason = '短'
    await (wrapper.vm as any).submitRuling()
    expect(mockAdminApi.ruleSecondhandDispute).not.toHaveBeenCalled()
  })

  it('裁决失败（409/网络）不得当成成功：弹窗保持、错误可见、不刷新列表', async () => {
    mockAdminApi.ruleSecondhandDispute.mockRejectedValueOnce(new Error('409 conflict') as never)
    const wrapper = await mountPage()
    const row = wrapper.vm.list.rows.value[0]
    ;(wrapper.vm as any).openRuling(row)
    ;(wrapper.vm as any).rulingForm.judgement = 'BUYER'
    ;(wrapper.vm as any).rulingForm.reason = '商品确与描述不符，支持买家退款'
    const reload = vi.spyOn(wrapper.vm.list, 'reload')
    await (wrapper.vm as any).submitRuling()
    expect((wrapper.vm as any).rulingError).not.toBe('')
    expect((wrapper.vm as any).rulingVisible).toBe(true)
    expect(reload).not.toHaveBeenCalled()
  })
})
