/**
 * 提现队列（V77 裁决台）交互测试——钉子钉在契约事实上：
 * state 筛选服务端化、理由必填（2-512）不发空请求、放款/驳回按契约 body { reason } 提交并刷新、
 * 409（他人已处置）就地刷新并明说、只有 PENDING 行可裁决（终态行不渲染动作）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type WithdrawalRow = Schemas['AdminWithdrawalRecord']

const mockAdminApi = {
  listAdminWithdrawals: vi.fn(),
  completeAdminWithdrawal: vi.fn(),
  rejectAdminWithdrawal: vi.fn(),
  confirmAdminWithdrawalPayoutSucceeded: vi.fn(),
  confirmAdminWithdrawalPayoutFailed: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockPrompt = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => mockPrompt(...args) },
}))

const WITHDRAWAL_ID = '0198cccc-7bbb-7ccc-8ddd-eeeeffff0001'
const WALLET_ID = '0198cccc-7bbb-7ccc-8ddd-eeeeffff0002'

function row(overrides: Partial<WithdrawalRow> = {}): WithdrawalRow {
  return {
    withdrawalId: WITHDRAWAL_ID,
    walletAccountId: WALLET_ID,
    amountMinor: 12800,
    currency: 'CNY',
    state: 'PENDING',
    requestedAt: '2026-10-09T08:00:00Z',
    settledAt: undefined,
    failureReason: undefined,
    channelRef: undefined,
    channelAcceptedAt: undefined,
    version: 1,
    ...overrides,
  }
}

function acceptedRow(overrides: Partial<WithdrawalRow> = {}): WithdrawalRow {
  return row({
    state: 'PAYOUT_ACCEPTED',
    channelRef: 'batch-CH-1',
    channelAcceptedAt: '2026-10-09T08:01:00Z',
    ...overrides,
  })
}

function view(state: Schemas['AdminWithdrawalState']): Schemas['AdminWithdrawalView'] {
  return {
    withdrawalId: WITHDRAWAL_ID,
    walletAccountId: WALLET_ID,
    amountMinor: 12800,
    currency: 'CNY',
    state,
  }
}

function pageBody(items: WithdrawalRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function failure(httpStatus: number, message: string): V2ApiError {
  return new V2ApiError({
    code: 'CONFLICT', number: 10_000, httpStatus, message, traceId: 'tr-withdrawal',
    retryable: false, details: {}, envelope: true,
  })
}

async function mountPage() {
  const mod = await import('./withdrawals.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminWithdrawals.mockResolvedValue(pageBody([row()]))
  mockPrompt.mockRejectedValue(new Error('cancelled'))
})

describe('提现队列（V2 提现裁决台）', () => {
  it('首屏拉提现队列（游标页），默认不带 state', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: undefined, limit: 20 }))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('state 筛选服务端化：改条件重打服务端', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAdminWithdrawals.mockClear()

    wrapper.vm.stateFilter = 'SETTLED'
    await flushPromises()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: 'SETTLED' }))

    wrapper.vm.stateFilter = 'FAILED'
    await flushPromises()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: 'FAILED' }))
    wrapper.unmount()
  })

  it('只有 PENDING 行可裁决：终态行 canAct=false，动作入口直接不渲染', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.canAct(row({ state: 'PENDING' }))).toBe(true)
    expect(wrapper.vm.canAct(row({ state: 'PAYOUT_ACCEPTED' }))).toBe(false)
    expect(wrapper.vm.canAct(row({ state: 'STUCK' }))).toBe(false)
    expect(wrapper.vm.canAct(row({ state: 'SETTLED' }))).toBe(false)
    expect(wrapper.vm.canAct(row({ state: 'FAILED' }))).toBe(false)
    expect(wrapper.vm.canAct(row({ state: 'REVERSED' }))).toBe(false)

    // 终态行调用裁决入口：警告拦截，不发任何请求
    await wrapper.vm.settleWithdrawal(row({ state: 'SETTLED' }), 'complete')
    expect(mockAdminApi.completeAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockAdminApi.rejectAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('PENDING'))
    wrapper.unmount()
  })

  it('P0-04：已受理待对账/待人工核实只能确认渠道结果，不再走放款/驳回', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.canConfirmChannel(acceptedRow())).toBe(true)
    expect(wrapper.vm.canConfirmChannel(row({ state: 'STUCK' }))).toBe(true)
    expect(wrapper.vm.canConfirmChannel(row({ state: 'PENDING' }))).toBe(false)
    expect(wrapper.vm.canConfirmChannel(row({ state: 'SETTLED' }))).toBe(false)

    // 非受理态调用确认入口：警告拦截，不发请求
    await wrapper.vm.confirmChannel(row({ state: 'PENDING' }), 'succeeded')
    expect(mockAdminApi.confirmAdminWithdrawalPayoutSucceeded).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('已受理'))
    wrapper.unmount()
  })

  it('确认到账：按契约 body { reason } 提交并刷新，不再调用放款端点', async () => {
    mockAdminApi.confirmAdminWithdrawalPayoutSucceeded.mockResolvedValue(view('SETTLED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '渠道回执已确认到账' })
    await wrapper.vm.confirmChannel(acceptedRow(), 'succeeded')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('到账依据'),
      expect.stringContaining(WITHDRAWAL_ID), expect.anything())
    expect(mockAdminApi.confirmAdminWithdrawalPayoutSucceeded)
      .toHaveBeenCalledWith(WITHDRAWAL_ID, '渠道回执已确认到账', '123456')
    expect(mockAdminApi.completeAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('W2-S-P1-002：放款确认框标题必须带上这笔钱的金额（不能让管理员盲签）', async () => {
    mockAdminApi.completeAdminWithdrawal.mockResolvedValue(view('SETTLED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '人工核对：已放款' })
    await wrapper.vm.settleWithdrawal(row({ state: 'PENDING' }), 'complete')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('放款'),
      expect.stringContaining('¥128.00'), expect.anything())
    expect(mockAdminApi.completeAdminWithdrawal)
      .toHaveBeenCalledWith(WITHDRAWAL_ID, '人工核对：已放款', '123456')
    wrapper.unmount()
  })

  it('W2-S-P1-002：驳回确认框标题同样带金额（驳回也不该盲签）', async () => {
    mockAdminApi.rejectAdminWithdrawal.mockResolvedValue(view('FAILED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '核验失败：账户信息不符' })
    await wrapper.vm.settleWithdrawal(row({ state: 'PENDING' }), 'reject')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('驳回'),
      expect.stringContaining('¥128.00'), expect.anything())
    wrapper.unmount()
  })

  it('确认失败（唯一解冻出口）：按契约 body { reason } 提交并刷新', async () => {
    mockAdminApi.confirmAdminWithdrawalPayoutFailed.mockResolvedValue(view('FAILED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '渠道回执：转账失败' })
    await wrapper.vm.confirmChannel(row({ state: 'STUCK' }), 'failed')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('失败依据'),
      expect.stringContaining(WITHDRAWAL_ID), expect.anything())
    expect(mockAdminApi.confirmAdminWithdrawalPayoutFailed)
      .toHaveBeenCalledWith(WITHDRAWAL_ID, '渠道回执：转账失败', '123456')
    expect(mockAdminApi.rejectAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('放款：取消 prompt 或理由过短都不发请求', async () => {
    const wrapper = await mountPage()
    // 取消
    mockPrompt.mockRejectedValueOnce(new Error('cancelled'))
    await wrapper.vm.settleWithdrawal(row(), 'complete')
    expect(mockAdminApi.completeAdminWithdrawal).not.toHaveBeenCalled()

    // 理由过短（prompt 正则被 mock 绕过，本地下限兜底）
    mockPrompt.mockResolvedValueOnce({ value: '准' })
    await wrapper.vm.settleWithdrawal(row(), 'complete')
    expect(mockAdminApi.completeAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('理由'))
    wrapper.unmount()
  })

  it('放款成功：按契约 body { reason } 提交并刷新队列', async () => {
    mockAdminApi.completeAdminWithdrawal.mockResolvedValue(view('SETTLED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: ' 已核对银行回单，打款完成 ' })
    await wrapper.vm.settleWithdrawal(row(), 'complete')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('放款说明'),
      expect.stringContaining(WITHDRAWAL_ID), expect.anything())
    expect(mockAdminApi.completeAdminWithdrawal).toHaveBeenCalledWith(WITHDRAWAL_ID, '已核对银行回单，打款完成', '123456')
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('放款'))
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('P1-05：未填 MFA 验证码时本地拦截，不发任何资金请求', async () => {
    const wrapper = await mountPage()
    mockPrompt.mockResolvedValueOnce({ value: '已核对银行回单，打款完成' })
    await wrapper.vm.settleWithdrawal(row(), 'complete')
    expect(mockAdminApi.completeAdminWithdrawal).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('MFA'))
    wrapper.unmount()
  })

  it('驳回成功：按契约 body { reason } 提交并刷新队列', async () => {
    mockAdminApi.rejectAdminWithdrawal.mockResolvedValue(view('FAILED'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '实名校验不通过，冻结金额退回可用余额' })
    await wrapper.vm.settleWithdrawal(row(), 'reject')
    await flushPromises()

    expect(mockPrompt).toHaveBeenCalledWith(expect.stringContaining('驳回理由'),
      expect.stringContaining(WITHDRAWAL_ID), expect.anything())
    expect(mockAdminApi.rejectAdminWithdrawal).toHaveBeenCalledWith(WITHDRAWAL_ID, '实名校验不通过，冻结金额退回可用余额', '123456')
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('驳回'))
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('裁决 409（他人已处置/终态再动）：明说并就地刷新，不再对着旧行反复点', async () => {
    mockAdminApi.completeAdminWithdrawal.mockRejectedValueOnce(failure(409, '提现单已被他人处置'))
    const wrapper = await mountPage()
    wrapper.vm.mfaCode = '123456'
    mockPrompt.mockResolvedValueOnce({ value: '放款说明' })
    await wrapper.vm.settleWithdrawal(row(), 'complete')
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('已被他人处置'))
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('刷新'))
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listAdminWithdrawals
      .mockReset()
      .mockResolvedValueOnce(pageBody([row()], { nextCursor: 'cursor-withdrawal', hasMore: true }))
      .mockResolvedValueOnce(pageBody([row({ withdrawalId: '0198cccc-7bbb-7ccc-8ddd-eeeeffff0009' })]))
    const wrapper = await mountPage()
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listAdminWithdrawals).toHaveBeenLastCalledWith(
      expect.objectContaining({ cursor: 'cursor-withdrawal' }))
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('队列读取失败进错误相位并带 traceId，可重试', async () => {
    mockAdminApi.listAdminWithdrawals.mockRejectedValueOnce(failure(500, '服务内部错误'))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('tr-withdrawal')

    mockAdminApi.listAdminWithdrawals.mockResolvedValueOnce(pageBody([row()]))
    wrapper.vm.refresh()
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })
})
