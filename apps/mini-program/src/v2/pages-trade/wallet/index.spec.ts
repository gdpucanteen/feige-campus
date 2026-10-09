/**
 * V2 钱包页用例：余额渲染、未开户合法态、账单流水（含触底加载）、
 * 充值载荷与 503 渠道未开通的诚实提示（绝不伪装成功）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import type { VueWrapper } from '@vue/test-utils'

const { taro, moneyApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    showToast: vi.fn(),
    useReachBottom: vi.fn(),
  },
  moneyApi: {
    getWallet: vi.fn(),
    topUp: vi.fn(),
    ledgerPager: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  useReachBottom: taro.useReachBottom,
}))
vi.mock('../../services/api/money', () => moneyApi)

function wallet(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    availableAmountMinor: 12500,
    frozenAmountMinor: 300,
    currency: 'CNY',
    ...overrides,
  }
}

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): { next: ReturnType<typeof vi.fn> } {
  let call = 0
  return {
    next: vi.fn(() => {
      const page = pages[Math.min(call, pages.length - 1)]
      call += 1
      return Promise.resolve(page)
    }),
  }
}

function ledgerEntry(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    entryId: id,
    occurredAt: '2026-10-06T08:00:00Z',
    businessEventId: `biz-${id}`,
    category: 'TOP_UP',
    direction: 'CREDIT',
    amountMinor: 1000,
    currency: 'CNY',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  moneyApi.getWallet.mockResolvedValue(wallet())
  moneyApi.ledgerPager.mockReturnValue(makePager([{ items: [ledgerEntry('le-1')], hasMore: false }]))
})

describe('v2 钱包页', () => {
  it('余额三栏渲染 + 账单流水（方向符号 + 分类文案）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('¥125.00')
    expect(wrapper.text()).toContain('3.00')
    expect(wrapper.text()).toContain('充值')
    expect(wrapper.text()).toContain('+¥10.00')
    expect(wrapper.text()).toContain('已经到底了')
    wrapper.unmount()
  })

  it('未开户（404）是合法态：余额区显示引导文案，账单照常', async () => {
    moneyApi.getWallet.mockRejectedValue(Object.assign(new Error('钱包不存在'), { httpStatus: 404 }))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('尚未开通钱包')
    expect((wrapper.vm as unknown as { state: string }).state).toBe('success')
    wrapper.unmount()
  })

  it('充值：元转分进载荷；渠道未开通（503 提示 tenant-merchants）如实报错不伪装', async () => {
    moneyApi.topUp.mockRejectedValue(new V2ApiError({
      code: 'CAPABILITY_NOT_CONFIGURED', number: 10008, httpStatus: 503,
      message: '租户 1 在 WECHAT 渠道上没有登记收单商户号（feige.v2.payment.wechat.tenant-merchants），拒绝猜测',
      traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      topupYuan: string
      submitTopUp: () => Promise<void>
      topupHint: string
      topupHintError: boolean
    }
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.topUp).toHaveBeenCalledWith(
      { amountMinor: 1000, currency: 'CNY', channel: 'WECHAT' },
      expect.anything(),
    )
    expect(vm.topupHint).toContain('支付渠道未开通')
    expect(vm.topupHintError).toBe(true)
    wrapper.unmount()
  })

  it('元转分按字符串分段取整数位：小数一位也必须精确成 1250，而不是先过一遍浮点', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1250, currency: 'CNY',
      state: 'PAID', expiresAt: '2026-10-07T08:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { topupYuan: string; submitTopUp: () => Promise<void> }
    vm.topupYuan = '12.5'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.topUp).toHaveBeenCalledWith(
      { amountMinor: 1250, currency: 'CNY', channel: 'WECHAT' },
      expect.anything(),
    )
    wrapper.unmount()
  })

  it('超过两位小数一律拒收：不发请求，并把原因显示出来（此前会被浮点编成一个悄悄不同的金额）', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 100, currency: 'CNY',
      state: 'PAID', expiresAt: '2026-10-07T08:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      topupYuan: string
      submitTopUp: () => Promise<void>
      topupHint: string
      topupHintError: boolean
    }
    vm.topupYuan = '1.005'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.topUp).not.toHaveBeenCalled()
    expect(vm.topupHint).toContain('金额格式')
    expect(vm.topupHintError).toBe(true)
    wrapper.unmount()
  })

  it('充值成功：提示创建回执并刷新余额与账单', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY',
      state: 'PAID', expiresAt: '2026-10-07T08:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { topupYuan: string; submitTopUp: () => Promise<void>; topupHint: string }
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(vm.topupHint).toContain('已创建充值单')
    // 刷新：getWallet/ledgerPager 各至少 2 次（首载 + 充值后刷新）
    expect(moneyApi.getWallet.mock.calls.length).toBeGreaterThanOrEqual(2)
    expect(moneyApi.ledgerPager.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })
})
