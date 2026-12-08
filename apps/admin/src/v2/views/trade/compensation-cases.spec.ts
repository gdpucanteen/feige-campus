import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import { V2ApiError } from '../../api/client'
import CompensationCases from './compensation-cases.vue'

const { prompt, confirm } = vi.hoisted(() => ({ prompt: vi.fn(), confirm: vi.fn(() => Promise.resolve()) }))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return {
    ...mod,
    ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
    ElMessageBox: { prompt, confirm },
  }
})

vi.mock('../../api/admin', () => ({
  listAdminCompensationCases: vi.fn(),
  listAdminCompensationOriginalEvents: vi.fn(),
  getAdminCompensationCase: vi.fn(),
  resolveAdminCompensationCase: vi.fn(),
  reverseAdminCompensationCase: vi.fn(),
  retryAdminRefund: vi.fn(),
  releaseAdminRefundReservation: vi.fn(),
}))

const api = vi.mocked(await import('../../api/admin'), true)

type AdminCompensationCase = Awaited<ReturnType<typeof api.listAdminCompensationCases>>['items'][number]

const row: AdminCompensationCase = {
  id: '01JTEST0000000000000000001',
  kind: 'REFUND_RETRIES_EXHAUSTED',
  subjectType: 'refund_order',
  subjectId: '01JTEST0000000000000000002',
  amountMinor: 3500,
  currency: 'CNY',
  detail: '退款重试 8 次仍失败，资金仍挂在待退科目',
  state: 'OPEN',
  openedAt: '2026-10-29T00:00:00Z',
  updatedAt: '2026-10-29T00:00:00Z',
  version: 0,
} as AdminCompensationCase

async function mountPage() {
  const wrapper = mount(CompensationCases, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  api.listAdminCompensationCases.mockResolvedValue({ items: [row], nextCursor: null, hasMore: false } as never)
})

describe('资金补偿工单页', () => {
  it('首屏加载：OPEN 工单进入列表，退款类工单提供重试/释放入口', async () => {
    const wrapper = await mountPage()
    expect(api.listAdminCompensationCases).toHaveBeenCalledWith({ state: 'OPEN', limit: 20 })
    expect(wrapper.vm.list.rows.value).toHaveLength(1)
    expect(wrapper.vm.isOpen(row)).toBe(true)
    wrapper.unmount()
  })

  it('操作列分频：红冲/重试/释放进「更多操作」，未知命令不触发任何资金动作', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.overflowActions(row)).toEqual(['REVERSE', 'RETRY', 'RELEASE'])
    expect(wrapper.vm.overflowActions({ ...row, state: 'RESOLVED' })).toEqual(['RETRY', 'RELEASE'])
    expect(wrapper.vm.overflowActions({ ...row, state: 'RESOLVED', subjectType: 'order' })).toEqual([])

    wrapper.vm.rowCommand(row)('UNKNOWN')
    expect(api.reverseAdminCompensationCase).not.toHaveBeenCalled()
    expect(api.retryAdminRefund).not.toHaveBeenCalled()
    expect(api.releaseAdminRefundReservation).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('裁决通过：带 expectedVersion 调 resolve，成功后刷新', async () => {
    prompt.mockResolvedValue({ value: '已与渠道核对，确认赔付' })
    api.resolveAdminCompensationCase.mockResolvedValue({ ...row, state: 'RESOLVED', version: 1 } as never)
    const wrapper = await mountPage()
    await wrapper.vm.resolve(row, true)
    await flushPromises()
    expect(api.resolveAdminCompensationCase).toHaveBeenCalledWith(row.id, {
      approved: true,
      note: '已与渠道核对，确认赔付',
      expectedVersion: 0,
    })
    expect(api.listAdminCompensationCases).toHaveBeenCalledTimes(2)
  })

  it('409 冲突：报错后就地重拉列表，不把陈旧行留给下一次提交', async () => {
    prompt.mockResolvedValue({ value: '已与渠道核对，确认赔付' })
    api.resolveAdminCompensationCase.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 40900, httpStatus: 409, message: '工单已被他人处置',
      traceId: 'tr-409', retryable: false, details: {}, envelope: true,
    }) as never)
    const wrapper = await mountPage()
    await wrapper.vm.resolve(row, true)
    await flushPromises()
    const { ElMessage } = await import('element-plus')
    expect(vi.mocked(ElMessage.error)).toHaveBeenCalled()
    // 首屏 + 409 后的重拉：与 orders/ratings 页同一口径
    expect(api.listAdminCompensationCases).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('非 409 失败：只报错不重拉（不虚报"列表已刷新"）', async () => {
    prompt.mockResolvedValue({ value: '已与渠道核对，确认赔付' })
    api.resolveAdminCompensationCase.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 40300, httpStatus: 403, message: '无权处置该工单',
      traceId: 'tr-403', retryable: false, details: {}, envelope: true,
    }) as never)
    const wrapper = await mountPage()
    await wrapper.vm.resolve(row, true)
    await flushPromises()
    expect(api.listAdminCompensationCases).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('处置文本上界与契约同源：resolve note 1024、release reason 500（超长不发请求）', async () => {
    const wrapper = await mountPage()

    prompt.mockResolvedValue({ value: 'ok' } as never)
    await wrapper.vm.resolve(row, true)
    const resolveValidator = prompt.mock.calls.at(-1)?.[2] as { inputValidator: (v: string) => boolean | string }
    expect(resolveValidator.inputValidator('x'.repeat(1024))).toBe(true)
    expect(resolveValidator.inputValidator('x'.repeat(1025))).not.toBe(true)
    expect(resolveValidator.inputValidator('x')).not.toBe(true)

    prompt.mockResolvedValue({ value: '释放' } as never)
    api.releaseAdminRefundReservation.mockResolvedValue(undefined as never)
    await wrapper.vm.releaseRefund(row)
    const releaseValidator = prompt.mock.calls.at(-1)?.[2] as { inputValidator: (v: string) => boolean | string }
    expect(releaseValidator.inputValidator('x'.repeat(500))).toBe(true)
    expect(releaseValidator.inputValidator('x'.repeat(501))).not.toBe(true)
    expect(api.releaseAdminRefundReservation).toHaveBeenCalledWith(row.subjectId, { reason: '释放' })
    wrapper.unmount()
  })

  it('红冲原因上界 500：超长在本地拦下，不发红冲请求', async () => {
    api.listAdminCompensationOriginalEvents.mockResolvedValue({
      items: [{
        businessEventId: 'refund:01JTEST0000000000000000002:payout',
        sourceType: 'REFUND',
        amountMinor: 3500,
        currency: 'CNY',
        occurredAt: '2026-10-29T00:00:00Z',
      }],
    } as never)
    const wrapper = await mountPage()
    await wrapper.vm.reverse(row)
    await flushPromises()
    wrapper.vm.reverseReason = 'x'.repeat(501)
    await wrapper.vm.confirmReverse()
    await flushPromises()
    expect(api.reverseAdminCompensationCase).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('P0-05 红冲：原事件只能从候选里选，提交选中事件并刷新', async () => {
    api.listAdminCompensationOriginalEvents.mockResolvedValue({
      items: [
        {
          businessEventId: 'refund:01JTEST0000000000000000002:payout',
          sourceType: 'REFUND',
          amountMinor: 3500,
          currency: 'CNY',
          occurredAt: '2026-10-29T00:00:00Z',
        },
      ],
    } as never)
    api.reverseAdminCompensationCase.mockResolvedValue(undefined as never)
    const wrapper = await mountPage()

    await wrapper.vm.reverse(row)
    await flushPromises()
    expect(api.listAdminCompensationOriginalEvents).toHaveBeenCalledWith(row.id)
    expect(wrapper.vm.reverseVisible).toBe(true)
    expect(wrapper.vm.reverseOriginal).toBe('refund:01JTEST0000000000000000002:payout')

    wrapper.vm.reverseReason = '渠道已确认失败，红冲原退款'
    await wrapper.vm.confirmReverse()
    await flushPromises()
    expect(api.reverseAdminCompensationCase).toHaveBeenCalledWith(row.id, expect.objectContaining({
      originalBusinessEventId: 'refund:01JTEST0000000000000000002:payout',
      reason: '渠道已确认失败，红冲原退款',
    }))
    expect(wrapper.vm.reverseVisible).toBe(false)
    expect(api.listAdminCompensationCases).toHaveBeenCalledTimes(2)
  })

  it('P0-05 红冲：主体在本校账本里没有候选事件时不发红冲请求', async () => {
    api.listAdminCompensationOriginalEvents.mockResolvedValue({ items: [] } as never)
    const wrapper = await mountPage()

    await wrapper.vm.reverse(row)
    await flushPromises()
    expect(wrapper.vm.reverseVisible).toBe(false)
    expect(api.reverseAdminCompensationCase).not.toHaveBeenCalled()
  })

  it('工单详情：单条读取才拿得到处置人与裁决意见；读失败如实报错、不拿列表行冒充', async () => {
    api.getAdminCompensationCase.mockResolvedValue({
      ...row,
      assigneeId: '01JTEST0000000000000000009',
      resolutionNote: '已与渠道核对，确认赔付',
      version: 1,
    } as never)
    const wrapper = await mountPage()

    await wrapper.vm.openDetail(row)
    await flushPromises()
    expect(api.getAdminCompensationCase).toHaveBeenCalledWith(row.id)
    expect(wrapper.vm.detailVisible).toBe(true)
    expect(wrapper.vm.detailRow?.resolutionNote).toBe('已与渠道核对，确认赔付')

    api.getAdminCompensationCase.mockRejectedValueOnce(new Error('boom'))
    await wrapper.vm.openDetail(row)
    await flushPromises()
    expect(wrapper.vm.detailRow).toBeNull()
    expect(wrapper.vm.detailError).not.toBe('')
  })

  it('W2-S-P1-003：释放资金确认框必须显示金额（撤销前先看清这笔钱）', async () => {
    prompt.mockResolvedValueOnce(undefined)
    const wrapper = await mountPage()

    await wrapper.vm.releaseRefund(row)
    await flushPromises()
    expect(prompt).toHaveBeenCalledWith(expect.stringContaining('¥35.00'),
      expect.stringContaining('¥35.00'), expect.anything())
    expect(api.releaseAdminRefundReservation).not.toHaveBeenCalled()
  })

  it('W2-S-P1-003：重试退款确认框同样带金额', async () => {
    confirm.mockRejectedValueOnce(new Error('cancel'))
    const wrapper = await mountPage()

    await wrapper.vm.retryRefund(row)
    await flushPromises()
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('¥35.00'),
      expect.stringContaining('¥35.00'))
    expect(api.retryAdminRefund).not.toHaveBeenCalled()
  })
})