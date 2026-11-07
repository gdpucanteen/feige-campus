/**
 * V2 提现申请表单用例（2026-10-28）：余额渲染、金额校验（>0 / ≥1元 / ≤可用）、
 * 全部提现、二次确认后提交；出款轨道未接通（503）时如实展示 channelNotOpen，绝不伪装成功。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, moneyApi, contentApi } = vi.hoisted(() => ({
  taro: {
    navigateBack: vi.fn(() => Promise.resolve()),
    navigateTo: vi.fn(() => Promise.resolve()),
    showModal: vi.fn(() => Promise.resolve({ confirm: true, cancel: false })),
    showToast: vi.fn(),
  },
  moneyApi: {
    getWallet: vi.fn(),
    getWithdrawalCapability: vi.fn(),
    createWithdrawal: vi.fn(),
  },
  contentApi: {
    getForumSettingsClient: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/money', () => moneyApi)
vi.mock('../../services/api/content', () => contentApi)

function wallet(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    accountId: 'wal-1', availableAmountMinor: 12500, frozenAmountMinor: 0, currency: 'CNY', updatedAt: '2026-10-28T00:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  moneyApi.getWallet.mockResolvedValue(wallet())
  moneyApi.getWithdrawalCapability.mockResolvedValue({ enabled: true })
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
})

describe('v2 提现申请表单', () => {
  it('提现能力未接通：CTA 禁用，submit 不发请求，展示原因', async () => {
    moneyApi.getWithdrawalCapability.mockResolvedValue({
      enabled: false, reason: 'SELF_WITHDRAWAL_DISABLED',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void>; canSubmit: boolean }
    vm.yuan = '10'
    expect(vm.canSubmit).toBe(false)
    await vm.onSubmit()
    expect(moneyApi.createWithdrawal).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('自助提现暂不可用')
    wrapper.unmount()
  })

  it('门槛热读（money.withdrawalMinAmountMinor 下发）：低于下发门槛拒绝，达到即放行', async () => {
    contentApi.getForumSettingsClient.mockResolvedValue({ values: { 'money.withdrawalMinAmountMinor': 500 } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void>; canSubmit: boolean }
    vm.yuan = '3'
    expect(vm.canSubmit).toBe(false)
    await vm.onSubmit()
    expect(moneyApi.createWithdrawal).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('单笔提现最低 5 元')
    vm.yuan = '5'
    moneyApi.createWithdrawal.mockResolvedValue({ id: 'wd-min', amountMinor: 500, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-11-08T00:00:00Z' })
    expect(vm.canSubmit).toBe(true)
    await vm.onSubmit()
    expect(moneyApi.createWithdrawal).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('设置拉取失败回退出厂 100：1 元可提，0.99 元拒', async () => {
    contentApi.getForumSettingsClient.mockRejectedValue(new Error('network down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; canSubmit: boolean }
    vm.yuan = '0.99'
    expect(vm.canSubmit).toBe(false)
    vm.yuan = '1'
    expect(vm.canSubmit).toBe(true)
    wrapper.unmount()
  })

  it('渲染可用余额', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('¥125.00')
    wrapper.unmount()
  })

  it('未开户：余额区显示空态文案', async () => {
    moneyApi.getWallet.mockRejectedValue(Object.assign(new Error('no wallet'), { httpStatus: 404 }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('尚未开通钱包')
    wrapper.unmount()
  })

  it('金额非法 / 低于 1 元 / 超过可用余额：不发请求，提示原因', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void>; hint: string; hintError: boolean; canSubmit: boolean }

    vm.yuan = '1.005'
    await vm.onSubmit()
    expect(moneyApi.createWithdrawal).not.toHaveBeenCalled()
    expect(vm.hint).toContain('金额格式')
    expect(vm.hintError).toBe(true)

    vm.yuan = '0.5'
    await vm.onSubmit()
    expect(vm.hint).toContain('最低 1 元')

    vm.yuan = '999'
    await vm.onSubmit()
    expect(vm.hint).toContain('不能超过可用余额')
    wrapper.unmount()
  })

  it('全部提现：按可用余额回填', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { fillAll: () => void; yuan: string }
    vm.fillAll()
    expect(vm.yuan).toBe('125.00')
    wrapper.unmount()
  })

  it('二次确认被取消：不发请求', async () => {
    vi.mocked(taro.showModal).mockResolvedValueOnce({ confirm: false, cancel: true })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void> }
    vm.yuan = '10'
    await vm.onSubmit()
    await flushPromises()
    expect(moneyApi.createWithdrawal).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('出款轨道未接通（503）：如实展示 channelNotOpen，绝不伪装成功', async () => {
    moneyApi.createWithdrawal.mockRejectedValue(new V2ApiError({
      code: 'CAPABILITY_NOT_CONFIGURED', number: 10008, httpStatus: 503,
      message: '自助提现出款轨道未接通', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void>; hint: string; hintError: boolean }
    vm.yuan = '10'
    await vm.onSubmit()
    await flushPromises()
    expect(moneyApi.createWithdrawal).toHaveBeenCalledWith({ amountMinor: 1000, currency: 'CNY' }, expect.anything())
    expect(vm.hint).toContain('暂不可用')
    expect(vm.hintError).toBe(true)
    wrapper.unmount()
  })

  it('提交成功：弹成功回执并刷新余额', async () => {
    moneyApi.createWithdrawal.mockResolvedValue({ id: 'wd-1', amountMinor: 1000, currency: 'CNY', status: 'REQUESTED', createdAt: '2026-10-28T00:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void> }
    vm.yuan = '10'
    await vm.onSubmit()
    await flushPromises()
    expect(moneyApi.createWithdrawal).toHaveBeenCalledTimes(1)
    expect(moneyApi.getWallet.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('幂等键固定（SL-02）：失败重试复用同一 Idempotency-Key，金额变更才轮换', async () => {
    moneyApi.createWithdrawal.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10000, httpStatus: 500,
      message: '网络抖动', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { yuan: string; onSubmit: () => Promise<void> }
    vm.yuan = '10'
    await vm.onSubmit()
    await flushPromises()
    const first = (moneyApi.createWithdrawal.mock.calls[0][1] as { idempotencyKey?: string }).idempotencyKey
    expect(first).toBeTruthy()
    // 失败重试：同一金额 → 同一键（服务端据此去重，手动重试不再变成新提现单）
    await vm.onSubmit()
    await flushPromises()
    const second = (moneyApi.createWithdrawal.mock.calls[1][1] as { idempotencyKey?: string }).idempotencyKey
    expect(second).toBe(first)
    // 金额变更 → 轮换新键（这是用户有意发起的新提现）
    vm.yuan = '20'
    await vm.onSubmit()
    await flushPromises()
    const third = (moneyApi.createWithdrawal.mock.calls[2][1] as { idempotencyKey?: string }).idempotencyKey
    expect(third).not.toBe(first)
    wrapper.unmount()
  })
})
