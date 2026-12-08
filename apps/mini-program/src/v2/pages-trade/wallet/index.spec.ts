/**
 * V2 钱包页用例：余额渲染、未开户合法态、账单流水（含触底加载）、
 * 充值载荷与 503 渠道未开通的诚实提示（绝不伪装成功）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetPaymentFlowCache } from '../../payments/payment-flow'
import type { VueWrapper } from '@vue/test-utils'

const { taro, moneyApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    getStorageInfoSync: vi.fn(() => ({keys: [] as string[]})),
    removeStorageSync: vi.fn(),
    navigateBack: vi.fn(() => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    navigateTo: vi.fn(() => Promise.resolve()),
    requestPayment: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(),
    useReachBottom: vi.fn(),
  },
  moneyApi: {
    getWallet: vi.fn(),
    topUp: vi.fn(),
    getPayment: vi.fn(),
    getWithdrawalCapability: vi.fn(),
    ledgerPager: vi.fn(),
  },
}))

vi.mock('../../services/api/identity', async (original) => ({
  ...await original<typeof import('../../services/api/identity')>(),
  me: async () => ({ userId: 'payer', tenantId: 'school' }),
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
  resetPaymentFlowCache()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  moneyApi.getWallet.mockResolvedValue(wallet())
  moneyApi.getWithdrawalCapability.mockResolvedValue({ enabled: true })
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
      state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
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
      state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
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

  it('首响无收银台参数：轮询到 AUTHORIZED 后调起 requestPayment，并刷新余额与账单', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY',
      state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
    })
    moneyApi.getPayment.mockResolvedValue({
      id: 'pay-1', bizType: 'WALLET_TOP_UP', bizId: 'w-1', amountMinor: 1000, currency: 'CNY',
      channel: 'WECHAT', status: 'PAYING', createdAt: '2026-10-07T08:00:00Z',
      gatewayParams: {
        timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc',
      },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { topupYuan: string; submitTopUp: () => Promise<void>; topupHint: string }
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.getPayment).toHaveBeenCalledWith('pay-1', { skipCache: true })
    expect(taro.requestPayment).toHaveBeenCalled()
    expect(vm.topupHint).toContain('结果以服务端订单状态为准')
    // 刷新：getWallet/ledgerPager 各至少 2 次（首载 + 充值后刷新）
    expect(moneyApi.getWallet.mock.calls.length).toBeGreaterThanOrEqual(2)
    expect(moneyApi.ledgerPager.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })
})

/** 按运行环境挂载（isH5/feigeWeappRuntime 是模块级常量，须 stubEnv 后重置模块再 import）。 */
async function mountPageWithEnv(env: 'h5' | 'weapp'): Promise<VueWrapper<unknown>> {
  vi.stubEnv('TARO_ENV', env)
  vi.resetModules()
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

/** 取最新一次挂载注册的触底回调。 */
function reachBottomCallback(): () => void {
  const calls = vi.mocked(taro.useReachBottom).mock.calls
  expect(calls.length).toBeGreaterThan(0)
  return calls[calls.length - 1]?.[0] as unknown as () => void
}

type WalletVm = {
  state: string
  errorKind: string
  exhausted: boolean
  moreError: string
  topupYuan: string
  topupHint: string
  topupHintError: boolean
  goBack: () => void
  submitTopUp: () => Promise<void>
}

afterEach(() => {
  vi.unstubAllEnvs()
})

describe('v2 钱包页 · 补测（导航 / 分页 / 错误态 / 收银台）', () => {
  it('页头返回键：navigateBack 成功直接返回，不回落 switchTab', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.feige-topbar__back').trigger('tap')
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    expect(taro.switchTab).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('页头返回键：navigateBack 失败（无历史栈）回落到 profile tab', async () => {
    vi.mocked(taro.navigateBack).mockRejectedValueOnce(new Error('navigateBack:fail'))
    const wrapper = await mountPage()
    await wrapper.find('.feige-topbar__back').trigger('tap')
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/profile/index' })
    wrapper.unmount()
  })

  it('余额区加载相位：拉取中显示 spinner，完成后让位余额', async () => {
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    expect(wrapper.find('.v2-wallet__balance .feige-phase').exists()).toBe(true)
    await flushPromises()
    expect(wrapper.find('.v2-wallet__balance .feige-phase').exists()).toBe(false)
    expect(wrapper.text()).toContain('¥125.00')
    wrapper.unmount()
  })

  it('钱包拉取失败（非 404，网络错）：余额区如实展示网络错误文案', async () => {
    moneyApi.getWallet.mockRejectedValue(new NetworkError('socket reset'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('网络不稳定，请检查网络后重试')
    expect(wrapper.find('.v2-wallet__balance-error').exists()).toBe(true)
    wrapper.unmount()
  })

  it('账单错误态：error-phase 展示错误文案，点重新加载重拉', async () => {
    const next = vi.fn()
      .mockRejectedValueOnce(new Error('boom'))
      .mockResolvedValue({ items: [ledgerEntry('le-1')], hasMore: false })
    moneyApi.ledgerPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    expect(vm.state).toBe('error')
    expect(wrapper.text()).toContain('加载失败了')
    expect(wrapper.text()).toContain('请求失败，请稍后重试')
    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    expect(next).toHaveBeenCalledTimes(2)
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('账单认证类错误：errorKind=auth，错误相位给登录引导而不是重试', async () => {
    moneyApi.ledgerPager.mockReturnValue({
      next: vi.fn().mockRejectedValue(new V2ApiError({
        code: 'AUTH_TOKEN_EXPIRED', number: 401, httpStatus: 401,
        message: '登录状态已过期，请重新登录', traceId: 't', retryable: false, details: {}, envelope: true,
      })),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    expect(vm.state).toBe('error')
    expect(vm.errorKind).toBe('auth')
    expect(wrapper.text()).toContain('需要登录')
    wrapper.unmount()
  })

  it('分页首页即空（null 页）：账单区回落暂无账单空态', async () => {
    moneyApi.ledgerPager.mockReturnValue({ next: vi.fn().mockResolvedValue(undefined) })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    expect(vm.state).toBe('empty')
    expect(wrapper.text()).toContain('暂无账单')
    wrapper.unmount()
  })

  it('触底加载更多：追加第二页条目并标记到底；连续触底被 loadingMore 守卫拦住', async () => {
    moneyApi.ledgerPager.mockReturnValue(makePager([
      { items: [ledgerEntry('le-1')], hasMore: true },
      { items: [ledgerEntry('le-2', { category: 'PAYMENT', amountMinor: 2500 })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    expect(vm.state).toBe('success')
    expect(vm.exhausted).toBe(false)
    expect(wrapper.findAll('.v2-wallet__ledger-row')).toHaveLength(1)

    const onReachBottom = reachBottomCallback()
    onReachBottom()
    onReachBottom() // 第二次被 loadingMore / 重复触发守卫吞掉
    await flushPromises()

    const nextFn = vi.mocked(moneyApi.ledgerPager).mock.results[0]?.value as { next: ReturnType<typeof vi.fn> }
    expect(nextFn.next).toHaveBeenCalledTimes(2)
    expect(wrapper.findAll('.v2-wallet__ledger-row')).toHaveLength(2)
    expect(wrapper.text()).toContain('支付')
    expect(wrapper.text()).toContain('¥25.00')
    expect(vm.exhausted).toBe(true)
    expect(wrapper.text()).toContain('已经到底了')
    wrapper.unmount()
  })

  it('触底守卫：state 非 success（错误态）时触底不翻页', async () => {
    const next = vi.fn().mockRejectedValue(new Error('boom'))
    moneyApi.ledgerPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    expect(vm.state).toBe('error')
    reachBottomCallback()()
    await flushPromises()
    expect(next).toHaveBeenCalledTimes(1) // 只有首载那次
    wrapper.unmount()
  })

  it('loadMore 分页返回空页（null）：保持现有列表不变，不报错', async () => {
    const next = vi.fn()
      .mockResolvedValueOnce({ items: [ledgerEntry('le-1')], hasMore: true })
      .mockResolvedValueOnce(undefined)
    moneyApi.ledgerPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    reachBottomCallback()()
    await flushPromises()
    expect(next).toHaveBeenCalledTimes(2)
    expect(wrapper.findAll('.v2-wallet__ledger-row')).toHaveLength(1)
    expect(vm.exhausted).toBe(false)
    expect(vm.moreError).toBe('')
    wrapper.unmount()
  })

  it('加载更多失败：展示重试入口，点击后重试成功并追加', async () => {
    const next = vi.fn()
      .mockResolvedValueOnce({ items: [ledgerEntry('le-1')], hasMore: true })
      .mockRejectedValueOnce(new Error('boom'))
      .mockResolvedValueOnce({ items: [ledgerEntry('le-2', { category: 'PAYMENT', amountMinor: 2500 })], hasMore: false })
    moneyApi.ledgerPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm

    reachBottomCallback()()
    await flushPromises()
    expect(vm.moreError).toBe('加载更多失败')
    expect(wrapper.text()).toContain('加载更多失败 · 点击重试')

    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(next).toHaveBeenCalledTimes(3)
    expect(vm.moreError).toBe('')
    expect(wrapper.findAll('.v2-wallet__ledger-row')).toHaveLength(2)
    expect(wrapper.text()).toContain('¥25.00')
    wrapper.unmount()
  })

  it('未知分类回落原值；DEBIT 方向渲染 − 符号与扣减样式', async () => {
    moneyApi.ledgerPager.mockReturnValue(makePager([{
      items: [
        ledgerEntry('le-1', { category: 'MYSTERY_CAT', direction: 'DEBIT' }),
        ledgerEntry('le-2', { category: 'PAYMENT', direction: 'CREDIT' }),
      ],
      hasMore: false,
    }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('MYSTERY_CAT')
    expect(wrapper.text()).toContain('−¥10.00')
    expect(wrapper.text()).toContain('+¥10.00')
    const outRow = wrapper.findAll('.v2-wallet__ledger-amount')[0]
    expect(outRow.classes()).toContain('v2-wallet__ledger-amount--out')
    wrapper.unmount()
  })

  it('充值金额非法（非数字 / 0）：提示格式错误且不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '12.999'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.topUp).not.toHaveBeenCalled()
    expect(vm.topupHint).toBe('金额格式不对：最多两位小数，且必须大于 0')
    expect(vm.topupHintError).toBe(true)

    vm.topupYuan = '0'
    await vm.submitTopUp()
    await flushPromises()
    expect(moneyApi.topUp).not.toHaveBeenCalled()
    expect(vm.topupHint).toBe('金额格式不对：最多两位小数，且必须大于 0')
    wrapper.unmount()
  })

  it('充值中重复提交被 busy 守卫拦住（只发一次请求）', async () => {
    let resolveTopUp: (value: unknown) => void = () => undefined
    moneyApi.topUp.mockReturnValue(new Promise((resolve) => { resolveTopUp = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    const first = vm.submitTopUp()
    const second = vm.submitTopUp()
    resolveTopUp({ paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z' })
    await Promise.all([first, second])
    await flushPromises()
    expect(moneyApi.topUp).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('充值失败（普通错误）：如实展示服务端文案', async () => {
    moneyApi.topUp.mockRejectedValue(new V2ApiError({
      code: 'PAYMENT_CHANNEL_BUSY', number: 10009, httpStatus: 503,
      message: '渠道繁忙，请稍后重试', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(vm.topupHint).toBe('渠道繁忙，请稍后重试')
    expect(vm.topupHintError).toBe(true)
    wrapper.unmount()
  })

  it('weapp 收银台：五要素齐备 → 调起 requestPayment，成功提示并清空输入', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc' },
    })
    const wrapper = await mountPageWithEnv('weapp')
    expect(wrapper.find('page-meta').exists()).toBe(true)
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(taro.requestPayment).toHaveBeenCalledWith({
      timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc',
    })
    expect(vm.topupHint).toContain('结果以服务端订单状态为准')
    expect(vm.topupYuan).toBe('10')
    wrapper.unmount()
  })

  it('weapp 收银台：requestPayment 被拒（用户取消）→ 支付未完成提示，不假装成功', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc' },
    })
    vi.mocked(taro.requestPayment).mockRejectedValueOnce(new Error('requestPayment:fail cancel'))
    const wrapper = await mountPageWithEnv('weapp')
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(vm.topupHint).toContain('支付未完成')
    expect(vm.topupHintError).toBe(true)
    wrapper.unmount()
  })

  it('weapp 收银台：非 Error 拒绝 → 归因为"用户取消或渠道失败"', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc' },
    })
    vi.mocked(taro.requestPayment).mockRejectedValueOnce('cancelled')
    const wrapper = await mountPageWithEnv('weapp')
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(vm.topupHint).toContain('用户取消或渠道失败')
    wrapper.unmount()
  })

  it('收银台参数缺项 / signType 非法：不调起支付，回落"已创建充值单"', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'RSA2', paySign: 'sign-abc' },
    })
    const wrapper = await mountPageWithEnv('weapp')
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.topupHint).toContain('已创建充值单')
    wrapper.unmount()
  })

  it('H5 口径：有 gatewayParams 也不伪造调起，只提示完成支付', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-1', amountMinor: 1000, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc' },
    })
    const wrapper = await mountPageWithEnv('h5')
    const vm = wrapper.vm as unknown as WalletVm
    vm.topupYuan = '10'
    await vm.submitTopUp()
    await flushPromises()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.topupHint).toContain('已创建充值单')
    wrapper.unmount()
  })

  it('模板事件面：输入框填金额 → 点充值按钮走完整提交流', async () => {
    moneyApi.topUp.mockResolvedValue({
      paymentId: 'pay-11', amountMinor: 1100, currency: 'CNY', state: 'PAYING', expiresAt: '2026-10-07T08:00:00Z',
      gatewayParams: { timeStamp: '1730000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc' },
    })
    const wrapper = await mountPage()
    const input = wrapper.find('input.v2-wallet__topup-input')
    const el = input.element as HTMLInputElement
    el.value = '11'
    await input.trigger('input')
    await wrapper.find('button.v2-wallet__topup-btn').trigger('tap')
    await flushPromises()
    expect(moneyApi.topUp).toHaveBeenCalledWith(
      { amountMinor: 1100, currency: 'CNY', channel: 'WECHAT' },
      expect.anything(),
    )
    expect(wrapper.find('.v2-wallet__topup-hint').text()).toContain('充值')
    wrapper.unmount()
  })
})

describe('v2 钱包页 · 提现入口与账单筛选（2026-10-28）', () => {
  it('提现/记录入口分别 navigateTo 到对应页', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { goWithdraw: () => void; goWithdrawals: () => void }
    vm.goWithdraw()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/wallet-withdraw/index' })
    vm.goWithdrawals()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/withdrawals/index' })
    wrapper.unmount()
  })

  it('提现能力未接通：入口隐藏（不留必 503 的假入口），点击不导航并展示原因', async () => {
    moneyApi.getWithdrawalCapability.mockResolvedValue({
      enabled: false, reason: 'SELF_WITHDRAWAL_DISABLED',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { goWithdraw: () => void }
    vm.goWithdraw()
    expect(taro.navigateTo).not.toHaveBeenCalledWith({ url: '/v2/pages-trade/wallet-withdraw/index' })
    expect(wrapper.text()).toContain('自助提现暂不可用')
    // 入口只剩"提现记录 + 支付记录"两个只读入口；提现申请入口不渲染（D1 首发关闭）
    expect(wrapper.findAll('.v2-wallet__action')).toHaveLength(2)
    wrapper.unmount()
  })

  it('分类切换：用 category 重建 pager（服务端下推），同分类不重复拉取', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      categoryFilter: string
      onCategoryChange: (v: 'TOP_UP' | 'PAYMENT' | 'REFUND' | 'ADJUSTMENT' | '') => void
    }
    const before = moneyApi.ledgerPager.mock.calls.length
    vm.onCategoryChange('REFUND')
    await flushPromises()
    expect(vm.categoryFilter).toBe('REFUND')
    expect(moneyApi.ledgerPager.mock.calls.length).toBe(before + 1)
    expect(moneyApi.ledgerPager).toHaveBeenLastCalledWith(expect.objectContaining({ category: 'REFUND' }))
    wrapper.unmount()
  })

  it('流水代次守卫：切分类后旧分类慢回包不得覆盖新筛选结果', async () => {
    let resolveOld: (value: unknown) => void = () => undefined
    const oldNext = vi.fn(() => new Promise((resolve) => { resolveOld = resolve }))
    const newNext = vi.fn(() => Promise.resolve({
      items: [ledgerEntry('le-refund', { category: 'REFUND' })], hasMore: false,
    }))
    moneyApi.ledgerPager
      .mockReturnValueOnce({ next: oldNext })
      .mockReturnValue({ next: newNext })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      ledger: Array<{ entryId: string }>
      onCategoryChange: (v: 'REFUND') => void
    }

    vm.onCategoryChange('REFUND')
    await flushPromises()
    expect(vm.ledger.map((row) => row.entryId)).toEqual(['le-refund'])

    resolveOld({ items: [ledgerEntry('le-old-all')], hasMore: false })
    await flushPromises()
    // 过期代次的旧回包被丢弃，流水仍是退款筛选结果
    expect(vm.ledger.map((row) => row.entryId)).toEqual(['le-refund'])
    wrapper.unmount()
  })

  it('分类筛选覆盖服务端可下推的全部五类：结算也有 chip，且点击按 category=SETTLEMENT 下推', async () => {
    const wrapper = await mountPage()
    const chips = wrapper.findAll('.v2-wallet__filter').map((chip) => chip.text())
    // 服务端 sourceTypesOf 只认 TOP_UP/PAYMENT/REFUND/SETTLEMENT/ADJUSTMENT；少一类就等于那类流水筛不出来
    expect(chips).toEqual(['全部', '充值', '支付', '退款', '结算', '调整'])
    const vm = wrapper.vm as unknown as {
      categoryFilter: string
      onCategoryChange: (v: 'TOP_UP' | 'PAYMENT' | 'REFUND' | 'SETTLEMENT' | 'ADJUSTMENT' | '') => void
    }
    vm.onCategoryChange('SETTLEMENT')
    await flushPromises()
    expect(vm.categoryFilter).toBe('SETTLEMENT')
    expect(moneyApi.ledgerPager).toHaveBeenLastCalledWith(expect.objectContaining({ category: 'SETTLEMENT' }))
    wrapper.unmount()
  })

  it('时间范围切换只改前端 cutoff，不重建 pager；展示列表被窗口过滤', async () => {
    const old = new Date(Date.now() - 40 * 86_400_000).toISOString()
    const recent = new Date().toISOString()
    moneyApi.ledgerPager.mockReturnValue(makePager([{
      items: [
        ledgerEntry('le-old', { occurredAt: old, category: 'TOP_UP' }),
        ledgerEntry('le-new', { occurredAt: recent, category: 'PAYMENT' }),
      ],
      hasMore: false,
    }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { rangeFilter: string; onRangeChange: (v: '7d' | '30d' | '') => void; displayedLedger: unknown[] }
    expect(vm.displayedLedger).toHaveLength(2)
    vm.onRangeChange('30d')
    await flushPromises()
    expect(vm.rangeFilter).toBe('30d')
    // 40 天前的旧条目被窗口隐藏，只留近 30 天内的新条目
    expect(vm.displayedLedger).toHaveLength(1)
    wrapper.unmount()
  })
})
it('drops old wallet and ledger data after account ABA on a retained page', async () => {
  const { createTaroTokenStore } = await import('../../services/api/client')
  const wrapper = await mountPage()
  const vm = wrapper.vm as unknown as {loadWallet:()=>Promise<void>;loadLedger:()=>Promise<void>;wallet:Record<string,unknown>;ledger:unknown[]}
  let balance!: (value: unknown) => void
  let ledger!: (value: unknown) => void
  moneyApi.getWallet.mockImplementationOnce(() => new Promise(resolve => { balance = resolve }))
  moneyApi.ledgerPager.mockReturnValueOnce({next:()=>new Promise(resolve=>{ledger=resolve})})
  const loads = [vm.loadWallet(),vm.loadLedger()]
  const store = createTaroTokenStore()
  store.clear()
  store.saveTokens({accessToken:'a',refreshToken:'r',tokenType:'Bearer',expiresInSeconds:60})
  await flushPromises()
  balance(wallet({stale:true}))
  ledger({items:[ledgerEntry('stale')],hasMore:false})
  await Promise.all(loads)
  expect(vm.wallet.stale).toBeUndefined()
  expect(vm.ledger).not.toContainEqual(expect.objectContaining({entryId:'stale'}))
  wrapper.unmount()
})
it('充值后重挂载查旧单期间再次充值原金额，回执来自第二次 POST', async () => {
  const rows = new Map<string,string>()
  taro.getStorageSync.mockImplementation(key=>rows.get(key))
  taro.setStorageSync.mockImplementation((key,value)=>rows.set(key,value))
  taro.getStorageInfoSync.mockImplementation(()=>({keys:[...rows.keys()]}))
  moneyApi.topUp.mockResolvedValueOnce({paymentId:'old-pay',state:'SUCCEEDED'}).mockResolvedValueOnce({paymentId:'new-pay',state:'SUCCEEDED'})
  const first=await mountPage()
  const one=first.vm as unknown as WalletVm
  one.topupYuan='10'
  await one.submitTopUp()
  first.unmount()
  let release!: (value: unknown)=>void
  moneyApi.getPayment.mockImplementationOnce(()=>new Promise(resolve=>{release=resolve}))
  const second=await mountPage()
  expect(moneyApi.getPayment).toHaveBeenCalledWith('old-pay',{skipCache:true})
  const two=second.vm as unknown as WalletVm
  two.topupYuan='10'
  const purchase=two.submitTopUp()
  await flushPromises()
  release({id:'old-pay',status:'SUCCEEDED'})
  await purchase
  expect(moneyApi.topUp).toHaveBeenCalledTimes(2)
  expect(moneyApi.topUp.mock.calls[0]![1].idempotencyKey).not.toBe(moneyApi.topUp.mock.calls[1]![1].idempotencyKey)
  expect([...rows.values()].some(value=>JSON.parse(value).paymentId==='new-pay')).toBe(true)
  second.unmount()
})
