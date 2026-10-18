/**
 * V2 会员页用例：权益/预览/信用分三卡渲染口径、套餐筛选与默认选中、
 * 购买（意图创建 → 收银台调起 → 结果提示，H5 不伪造调起）、失败明细、
 * 金额/日期格式化、错误态与重试。
 *
 * 注：页面模块级 ref 跨测试共享，beforeEach resetModules 保证隔离；
 * resetModules 后 V2ApiError 需动态取同源实例。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import type { VueWrapper } from '@vue/test-utils'

const { taro, tradeApi, freshClient } = vi.hoisted(() => ({
  taro: {
    requestPayment: vi.fn(),
    showToast: vi.fn(),
    getCurrentInstance: vi.fn(),
  },
  tradeApi: {
    getMembership: vi.fn(),
    getCreditScore: vi.fn(),
    getExpiryPreview: vi.fn(),
    purchaseMembership: vi.fn(),
  },
  freshClient: { V2ApiError: null as unknown as new (init: Record<string, unknown>) => Error },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => tradeApi)

function plan(planCode: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    planCode,
    priceAmountMinor: 990,
    durationDays: 30,
    bonusQuota: 5,
    enabled: true,
    ...overrides,
  }
}

function membership(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    plans: [plan('MONTHLY'), plan('QUARTERLY', { enabled: false }), plan('YEARLY')],
    entitlement: null,
    ...overrides,
  }
}

function intent(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'pay-1',
    status: 'PAYING',
    gatewayParams: undefined,
    ...overrides,
  }
}

function cashierParams(): Record<string, string> {
  return {
    timeStamp: '1758000000',
    nonceStr: 'n-1',
    package: 'prepay_id=wx123',
    signType: 'MD5',
    paySign: 'sign-abc',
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

type Vm = {
  state: string
  errorText: string
  errorLines: string[]
  purchaseNotice: string
  entitlement: unknown
  expiryPreview: unknown
  selectedPlan: string
  purchasablePlans: Array<{ planCode: string; enabled: boolean }>
  load: () => Promise<void>
  purchase: () => Promise<void>
  formatYuan: (minor: number | undefined) => string
  formatDate: (value: string | undefined) => string
}

function vmOf(wrapper: VueWrapper<unknown>): Vm {
  return wrapper.vm as unknown as Vm
}

beforeEach(async () => {
  vi.resetModules()
  vi.clearAllMocks()
  freshClient.V2ApiError = (await import('../../services/api/client')).V2ApiError as never
  taro.requestPayment.mockResolvedValue(undefined)
  tradeApi.getMembership.mockResolvedValue(membership())
  tradeApi.getCreditScore.mockResolvedValue({ score: 88, sufficientData: true, updatedAt: '2026-10-01T00:00:00Z' })
  tradeApi.getExpiryPreview.mockResolvedValue(null)
  tradeApi.purchaseMembership.mockResolvedValue(intent())
})

afterEach(() => {
  if (process.env.TARO_ENV) delete process.env.TARO_ENV
})

describe('v2 会员页 · 加载与三卡渲染', () => {
  it('加载成功：权益卡/信用分/套餐渲染，默认选中首个可用套餐', async () => {
    tradeApi.getMembership.mockResolvedValueOnce(membership({
      entitlement: { planCode: 'YEARLY', startsAt: '2026-01-01T00:00:00Z', expiresAt: '2026-12-31T00:00:00Z', status: 'ACTIVE' },
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('ready')
    expect(vm.entitlement).not.toBeNull()
    expect(wrapper.text()).toContain('年度会员')
    expect(wrapper.text()).toContain('会员生效中')
    expect(wrapper.text()).toContain('有效期至 2026-12-31')
    // 信用分 sufficientData=true → 直出分值
    expect(wrapper.find('.v2-mv__score').text()).toBe('88')
    // 可用套餐只有 MONTHLY 与 YEARLY（QUARTERLY 被禁用过滤）
    expect(vm.purchasablePlans.map((p) => p.planCode)).toEqual(['MONTHLY', 'YEARLY'])
    expect(vm.selectedPlan).toBe('MONTHLY')
    expect(wrapper.findAll('.v2-mv__card--plan')).toHaveLength(2)
    expect(wrapper.text()).toContain('¥9.90') // 990 分
    wrapper.unmount()
  })

  it('无生效会员：展示空权益卡，不推导会员状态', async () => {
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('当前无生效会员')
    expect(wrapper.text()).not.toContain('会员生效中')
    wrapper.unmount()
  })

  it('信用分数据不足：显示"暂无足够交易数据"而非初始分', async () => {
    tradeApi.getCreditScore.mockResolvedValueOnce({ score: 80, sufficientData: false, updatedAt: '2026-10-01T00:00:00Z' })
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-mv__score').text()).toBe('暂无足够交易数据')
    wrapper.unmount()
  })

  it('到期预览：1970 占位不渲染；KEEP_ALL 与 DELIST_OLDEST 两种策略口径', async () => {
    // 1970 占位（无会员）→ 不渲染预览卡
    tradeApi.getExpiryPreview.mockResolvedValueOnce({
      strategy: 'KEEP_ALL', membershipExpiresAt: '1970-01-01T00:00:00Z',
      freeQuotaAfterExpiry: 3, onlineCount: 5, affected: [],
    })
    const noPreview = await mountPage()
    expect(noPreview.text()).not.toContain('到期影响预览')
    noPreview.unmount()

    tradeApi.getExpiryPreview.mockResolvedValueOnce({
      strategy: 'KEEP_ALL', membershipExpiresAt: '2026-12-31T00:00:00Z',
      freeQuotaAfterExpiry: 3, onlineCount: 5, affected: [],
    })
    const keepAll = await mountPage()
    expect(keepAll.text()).toContain('到期影响预览')
    expect(keepAll.text()).toContain('会员到期后免费额度 3 件')
    expect(keepAll.text()).toContain('超额商品将全部保留（停止新增发布，不静默删除）。')
    keepAll.unmount()

    tradeApi.getExpiryPreview.mockResolvedValueOnce({
      strategy: 'DELIST_OLDEST', membershipExpiresAt: '2026-12-31T00:00:00Z',
      freeQuotaAfterExpiry: 3, onlineCount: 5,
      affected: [{ id: 'l-1', title: '旧书' }, { id: 'l-2', title: '台灯' }],
    })
    const delist = await mountPage()
    expect(delist.text()).toContain('到期后按策略从旧到新下架 2 件（交易占用除外）。')
    expect(delist.text()).toContain('· 旧书')
    expect(delist.text()).toContain('· 台灯')
    delist.unmount()
  })

  it('预览接口失败不挡会员页：如实置空，页面照常 ready', async () => {
    tradeApi.getExpiryPreview.mockRejectedValueOnce(new Error('preview offline'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('ready')
    expect(vm.expiryPreview).toBeNull()
    expect(wrapper.text()).not.toContain('到期影响预览')
    wrapper.unmount()
  })

  it('加载失败：错误态 + 服务端文案，重试恢复', async () => {
    tradeApi.getMembership.mockRejectedValueOnce(new freshClient.V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_500, httpStatus: 500,
      message: '会员服务不可用', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('会员服务不可用')

    tradeApi.getMembership.mockResolvedValueOnce(membership())
    wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()
    expect(vm.state).toBe('ready')
    wrapper.unmount()
  })

  it('点套餐卡切换选中态', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    const cards = wrapper.findAll('.v2-mv__card--plan')
    cards[1]!.trigger('tap')
    await nextTick()
    expect(vm.selectedPlan).toBe('YEARLY')
    expect(cards[1]!.classes()).toContain('v2-mv__card--selected')
    expect(cards[0]!.classes()).not.toContain('v2-mv__card--selected')
    wrapper.unmount()
  })
})

describe('v2 会员页 · 购买流程', () => {
  it('收银台五要素齐备：调起微信支付，成功提示"生效以回调为准"', async () => {
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({
      id: 'pay-9', status: 'PAYING', gatewayParams: cashierParams(),
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(tradeApi.purchaseMembership).toHaveBeenCalledWith({ planCode: 'MONTHLY' })
    expect(taro.requestPayment).toHaveBeenCalledWith({
      timeStamp: '1758000000', nonceStr: 'n-1', package: 'prepay_id=wx123', signType: 'MD5', paySign: 'sign-abc',
    })
    expect(vm.purchaseNotice).toBe('支付已调起完成，会员将在支付成功后自动生效。')
    // 调起后重新拉取会员态
    expect(tradeApi.getMembership).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('支付被取消/失败：如实提示未完成，意图仍保留可重试', async () => {
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({ id: 'pay-9', gatewayParams: cashierParams() }))
    taro.requestPayment.mockRejectedValueOnce(new Error('requestPayment:fail cancel'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(vm.purchaseNotice).toBe('支付未完成：requestPayment:fail cancel。支付意图已创建（单号 pay-9），可稍后重试。')
    wrapper.unmount()
  })

  it('支付失败且无 message：兜底"用户取消或渠道失败"', async () => {
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({ id: 'pay-9', gatewayParams: cashierParams() }))
    taro.requestPayment.mockRejectedValueOnce('cancelled')
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(vm.purchaseNotice).toBe('支付未完成：用户取消或渠道失败。支付意图已创建（单号 pay-9），可稍后重试。')
    wrapper.unmount()
  })

  it('H5 无收银台：不伪造调起，如实提示意图已创建', async () => {
    process.env.TARO_ENV = 'h5'
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({ id: 'pay-h5', gatewayParams: cashierParams() }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.purchaseNotice).toBe('支付意图已创建（单号 pay-h5，状态 PAYING）。完成支付后会员自动生效。')
    wrapper.unmount()
  })

  it('gatewayParams 缺项/非法 signType：按无收银台处理（不伪造调起）', async () => {
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({
      id: 'pay-x', status: 'PAYING',
      gatewayParams: { timeStamp: '1758000000', nonceStr: 'n-1', package: 'prepay_id=wx123', paySign: 'sign-abc', signType: 'WEIRD' },
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.purchaseNotice).toContain('支付意图已创建（单号 pay-x')

    // 缺 timeStamp
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({
      id: 'pay-y', gatewayParams: { nonceStr: 'n-1', package: 'p', paySign: 's', signType: 'MD5' },
    }))
    await vm.purchase()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.purchaseNotice).toContain('支付意图已创建（单号 pay-y')

    // gatewayParams 整个缺失（新单为空）
    tradeApi.purchaseMembership.mockResolvedValueOnce(intent({ id: 'pay-z', gatewayParams: undefined }))
    await vm.purchase()
    expect(taro.requestPayment).not.toHaveBeenCalled()
    expect(vm.purchaseNotice).toContain('支付意图已创建（单号 pay-z')
    wrapper.unmount()
  })

  it('购买接口失败：错误行 + V2ApiError details 明细逐行展示', async () => {
    tradeApi.purchaseMembership.mockRejectedValueOnce(new freshClient.V2ApiError({
      code: 'PLAN_NOT_PURCHASABLE', number: 10_422, httpStatus: 422,
      message: '套餐暂不可购买', traceId: 't', retryable: false,
      details: { planCode: 'QUARTERLY 已下架', note: '' }, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(vm.errorLines).toEqual(['套餐暂不可购买', 'planCode: QUARTERLY 已下架'])
    expect(vm.purchaseNotice).toBe('')
    expect(wrapper.findAll('.v2-mv__error').map((e) => e.text())).toEqual(['套餐暂不可购买', 'planCode: QUARTERLY 已下架'])
    wrapper.unmount()
  })

  it('购买接口失败（非 V2ApiError）：只有兜底一行', async () => {
    tradeApi.purchaseMembership.mockRejectedValueOnce(new Error('offline'))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    await vm.purchase()
    expect(vm.errorLines).toEqual(['购买失败，请稍后重试'])
    wrapper.unmount()
  })

  it('进行中互斥 + 未选套餐时点击不发生请求', async () => {
    let release: (v: unknown) => void = () => undefined
    tradeApi.purchaseMembership.mockImplementationOnce(() => new Promise((r) => { release = r }))
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    vm.selectedPlan = '' // 未选套餐
    await vm.purchase()
    expect(tradeApi.purchaseMembership).not.toHaveBeenCalled()

    vm.selectedPlan = 'MONTHLY'
    const first = vm.purchase()
    await vm.purchase() // purchasing=true 互斥
    expect(tradeApi.purchaseMembership).toHaveBeenCalledTimes(1)
    release(intent({ id: 'pay-lock' }))
    await first
    wrapper.unmount()
  })
})

describe('v2 会员页 · 格式化口径', () => {
  it('formatYuan：分 → 元字符串（补零/整除/缺省）', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.formatYuan(undefined)).toBe('-')
    expect(vm.formatYuan(990)).toBe('9.90')
    expect(vm.formatYuan(5)).toBe('0.05')
    expect(vm.formatYuan(100)).toBe('1.00')
    expect(vm.formatYuan(12345)).toBe('123.45')
    wrapper.unmount()
  })

  it('formatDate：缺省 "-"，否则截断到日', async () => {
    const wrapper = await mountPage()
    const vm = vmOf(wrapper)
    expect(vm.formatDate(undefined)).toBe('-')
    expect(vm.formatDate('2026-12-31T23:59:59Z')).toBe('2026-12-31')
    wrapper.unmount()
  })
})
