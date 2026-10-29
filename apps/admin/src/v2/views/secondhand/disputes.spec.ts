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
