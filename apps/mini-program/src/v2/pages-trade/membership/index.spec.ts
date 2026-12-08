/**
 * V2 二手会员页用例：三请求并发装载、预览失败不挡主链、1970 占位时刻不渲染、
 * 超额清单按策略分支、好评率无评价显示"暂无评价"而非 0%、套餐按 enabled 筛选与选中态、
 * 金额纯整数折算、购买只建支付意图（成功 ≠ 已开通）、失败分行展示、错误相位重试与登录引导。
 *
 * 断言一律打在 DOM 上（wrapper.text() / find），不打在 defineExpose 出来的视图模型上：
 * 后者在"数据到了但没通知视图"时照样绿——本仓 2026-10-11 admin 运营概况就是这么把
 * 一整页停在"加载中"而断言全绿的。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { resetPaymentFlowCache } from '../../payments/payment-flow'

const { taro, trade, money } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    getStorageInfoSync: vi.fn(() => ({keys: [] as string[]})),
    removeStorageSync: vi.fn(),
    navigateTo: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    requestPayment: vi.fn(),
  },
  trade: {
    getMembership: vi.fn(),
    getMyRating: vi.fn(),
    getMySecondhandCreditScore: vi.fn(),
    getExpiryPreview: vi.fn(),
    purchaseMembership: vi.fn(),
  },
  money: {
    getPayment: vi.fn(),
  },
}))

vi.mock('../../services/api/identity', async (original) => ({
  ...await original<typeof import('../../services/api/identity')>(),
  me: async () => ({ userId: 'payer', tenantId: 'school' }),
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/money', () => money)

function plan(planCode: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { planCode, enabled: true, priceAmountMinor: 3900, currency: 'CNY', bonusQuota: 10, durationDays: 30, ...overrides }
}

function membershipView(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { plans: [plan('MONTHLY'), plan('QUARTERLY', { priceAmountMinor: 9900, durationDays: 90 })], ...overrides }
}

function rating(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { positiveRate: 90, positiveCount: 9, totalCount: 10, rate: 90, updatedAt: '2026-10-01T00:00:00Z', ...overrides }
}

function preview(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    strategy: 'DELIST_OLDEST',
    membershipExpiresAt: '2026-11-01T16:00:00Z',
    freeQuotaAfterExpiry: 3,
    onlineCount: 5,
    affected: [
      { id: 'l-1', title: '旧商品A', state: 'ON_SALE', createdAt: '2026-09-01T00:00:00Z' },
      { id: 'l-2', title: '旧商品B', state: 'LOCKED', createdAt: '2026-09-02T00:00:00Z' },
    ],
    ...overrides,
  }
}

function apiError(code: string, message: string, httpStatus = 409, details: Record<string, unknown> = {}): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-mv-1',
    retryable: false,
    details,
    envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

/** 默认三请求都成功：单测只覆写自己关心的那一路。 */
function happyPaths(): void {
  trade.getMembership.mockResolvedValue(membershipView())
  trade.getMyRating.mockResolvedValue(rating())
  trade.getExpiryPreview.mockResolvedValue(preview())
}

beforeEach(() => {
  resetPaymentFlowCache()
  taro.showModal.mockResolvedValue({ confirm: true })
  happyPaths()
})

describe('装载：三个只读请求并发，预览那一路坏了不许拖垮整页', () => {
  it('就绪后加载相位从 DOM 消失，无权益时如实写"当前无生效会员"', async () => {
    const wrapper = await mountPage()

    expect(trade.getMembership).toHaveBeenCalledTimes(1)
    expect(trade.getMyRating).toHaveBeenCalledTimes(1)
    expect(trade.getExpiryPreview).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.feige-phase').exists()).toBe(false)
    expect(wrapper.text()).toContain('当前无生效会员')
    expect(wrapper.find('.v2-mv__card--active').exists()).toBe(false)
  })

  it('不展示二手信用分，也不请求信用分接口', async () => {
    const wrapper = await mountPage()

    expect(wrapper.text()).not.toContain('信用分')
    expect(wrapper.text()).not.toContain('暂无足够交易数据')
    expect(trade.getMySecondhandCreditScore).not.toHaveBeenCalled()
  })

  it('权益卡只按服务端下发的 entitlement 渲染，到期日取日期部分', async () => {
    trade.getMembership.mockResolvedValue(membershipView({
      entitlement: { planCode: 'SEMESTER', startsAt: '2026-05-01T00:00:00Z', expiresAt: '2026-11-01T16:00:00Z', status: 'ACTIVE' },
    }))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('学期会员生效中')
    // 标签本身以"会员"结尾，模板再拼一个"会员"就是叠字（这一条钉的是 2026-10-11 实测到的 DOM 原文）
    expect(wrapper.text()).not.toContain('会员会员')
    expect(wrapper.find('.v2-mv__card--active').exists()).toBe(true)
    expect(wrapper.text()).toContain('有效期至 2026-11-01')
    expect(wrapper.text()).not.toContain('当前无生效会员')
  })

  it('四档周期都按后台标签渲染，页面不写死周期或价格', async () => {
    trade.getMembership.mockResolvedValue(membershipView({
      plans: [plan('MONTHLY'), plan('QUARTERLY'), plan('SEMESTER'), plan('YEARLY')],
    }))

    const wrapper = await mountPage()

    for (const label of ['月度会员', '季度会员', '学期会员', '年度会员']) {
      expect(wrapper.text()).toContain(label)
    }
  })

  it('契约里出现页面没标签的 planCode 时原样回显，不编一个中文名', async () => {
    trade.getMembership.mockResolvedValue(membershipView({
      plans: [plan('ANNUAL')],
    }))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('ANNUAL')
    expect(wrapper.text()).not.toContain('年度会员')
  })

  it('预览请求失败只置空那一卡，会员页仍进入就绪态', async () => {
    trade.getExpiryPreview.mockRejectedValue(apiError('INTERNAL_ERROR', '预览服务暂不可用', 500))

    const wrapper = await mountPage()

    expect(wrapper.find('.feige-phase--error').exists()).toBe(false)
    expect(wrapper.text()).toContain('会员套餐')
    expect(wrapper.text()).not.toContain('到期影响预览')
  })

  it('无会员时的 1970 占位到期时刻不渲染预览卡', async () => {
    trade.getExpiryPreview.mockResolvedValue(preview({ membershipExpiresAt: '1970-01-01T00:00:00Z' }))

    const wrapper = await mountPage()

    expect(wrapper.text()).not.toContain('到期影响预览')
  })
})

describe('到期影响预览：策略分支与受影响清单', () => {
  it('KEEP_ALL 给"全部保留、停止新增"口径且不列下架清单', async () => {
    trade.getExpiryPreview.mockResolvedValue(preview({ strategy: 'KEEP_ALL', affected: [] }))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('到期影响预览')
    expect(wrapper.text()).toContain('超额商品将全部保留')
    expect(wrapper.text()).not.toContain('从旧到新下架')
    expect(wrapper.findAll('.v2-mv__card').length).toBeGreaterThan(0)
  })

  it('DELIST_OLDEST 写出件数并逐条列出受影响商品', async () => {
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('从旧到新下架 2 件')
    expect(wrapper.text()).toContain('· 旧商品A')
    expect(wrapper.text()).toContain('· 旧商品B')
    expect(wrapper.text()).not.toContain('超额商品将全部保留')
  })

  it('额度与在线数直接取响应字段，前端不自行推导', async () => {
    trade.getExpiryPreview.mockResolvedValue(preview({ freeQuotaAfterExpiry: 2, onlineCount: 7, affected: [] }))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('免费额度 2 件')
    expect(wrapper.text()).toContain('当前在线')
    expect(wrapper.text()).toContain('7 件')
  })
})

describe('好评率与套餐卡', () => {
  it('无评价时显示"暂无评价"，不把 0% 当事实展示', async () => {
    trade.getMyRating.mockResolvedValue(rating({ rate: 0, positiveCount: 0, totalCount: 0 }))

    const wrapper = await mountPage()

    // 好评率卡：标题卡内的 meta 才是"暂无评价"，页面其他卡片也用 .v2-mv__meta
    const ratingCard = wrapper.findAll('.v2-mv__card').find((c) => c.text().includes('好评率'))
    expect(ratingCard?.find('.v2-mv__meta').text()).toBe('暂无评价')
    expect(wrapper.text()).not.toContain('0%')
  })

  it('有评价时展示好评率百分比与评价数', async () => {
    const wrapper = await mountPage()

    expect(wrapper.find('.v2-mv__score').text()).toBe('好评率 90%（10 条评价）')
    expect(wrapper.text()).not.toContain('暂无评价')
  })

  it('只渲染 enabled 的套餐，并默认选中第一张可购', async () => {
    trade.getMembership.mockResolvedValue(membershipView({
      plans: [plan('MONTHLY', { enabled: false }), plan('QUARTERLY'), plan('YEARLY')],
    }))

    const wrapper = await mountPage()

    const cards = wrapper.findAll('.v2-mv__card--plan')
    expect(cards).toHaveLength(2)
    expect(cards[0]?.classes()).toContain('v2-mv__card--selected')
    expect(cards[1]?.classes()).not.toContain('v2-mv__card--selected')
    expect(wrapper.text()).not.toContain('月度会员')
  })

  it('点另一张套餐卡把选中态移过去', async () => {
    const wrapper = await mountPage()

    await wrapper.findAll('.v2-mv__card--plan')[1]?.trigger('tap')

    const cards = wrapper.findAll('.v2-mv__card--plan')
    expect(cards[0]?.classes()).not.toContain('v2-mv__card--selected')
    expect(cards[1]?.classes()).toContain('v2-mv__card--selected')
  })

  it('价格由分折算成元，两位补零、不出现浮点尾巴', async () => {
    trade.getMembership.mockResolvedValue(membershipView({
      plans: [plan('MONTHLY', { priceAmountMinor: 5 }), plan('QUARTERLY', { priceAmountMinor: 12345 }), plan('YEARLY', { priceAmountMinor: 1050 })],
    }))

    const wrapper = await mountPage()

    const prices = wrapper.findAll('.v2-mv__price').map((node) => node.text())
    expect(prices).toEqual(['¥0.05', '¥123.45', '¥10.50'])
  })

  it('一张可购套餐都没有时购买按钮禁用，点击也不会发购买请求', async () => {
    trade.getMembership.mockResolvedValue(membershipView({ plans: [plan('MONTHLY', { enabled: false })] }))

    const wrapper = await mountPage()
    const cta = wrapper.find('.v2-mv__primary')

    expect(cta.attributes('disabled')).toBeDefined()
    await cta.trigger('tap')
    expect(trade.purchaseMembership).not.toHaveBeenCalled()
  })

  it('同一状态下直接调 purchase 也不发单：disabled 只是 DOM 那道闸，函数自己还得挡一层', async () => {
    // 上面那条挡不住实现：test-utils 对带 disabled 的元素根本不分发事件，
    // 把函数里的 !selectedPlan 判断删掉它照样绿（M7 变异实测）。
    trade.getMembership.mockResolvedValue(membershipView({ plans: [plan('MONTHLY', { enabled: false })] }))

    const wrapper = await mountPage()
    await (wrapper.vm as unknown as { purchase: () => Promise<void> }).purchase()

    expect(trade.purchaseMembership).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('支付意图已创建')
  })
})

describe('购买：只创建支付意图，成功不等于已开通', () => {
  it('下单带上选中的 planCode，文案给单号与状态并重新拉取会员视图', async () => {
    trade.purchaseMembership.mockResolvedValue({
      id: 'pay-9', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 9900, currency: 'CNY',
      channel: 'WALLET', status: 'AUTHORIZED', createdAt: '2026-10-11T00:00:00Z',
    })
    const wrapper = await mountPage()

    await wrapper.findAll('.v2-mv__card--plan')[1]?.trigger('tap')
    await wrapper.find('.v2-mv__primary').trigger('tap')
    await flushPromises()

    expect(trade.purchaseMembership).toHaveBeenCalledTimes(1)
    expect(trade.purchaseMembership.mock.calls[0]?.[0]).toEqual({ planCode: 'QUARTERLY' })
    expect(wrapper.text()).toContain('支付意图已创建（单号 pay-9，状态 AUTHORIZED）')
    expect(wrapper.text()).not.toContain('会员已开通')
    expect(trade.getMembership).toHaveBeenCalledTimes(2)
  })

  it('首响无收银台参数：轮询到 AUTHORIZED 后调起 requestPayment', async () => {
    trade.purchaseMembership.mockResolvedValue({
      id: 'pay-10', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 3900, currency: 'CNY',
      channel: 'WECHAT', status: 'PAYING', createdAt: '2026-10-11T00:00:00Z',
    })
    money.getPayment.mockResolvedValue({
      id: 'pay-10', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 3900, currency: 'CNY',
      channel: 'WECHAT', status: 'PAYING', createdAt: '2026-10-11T00:00:00Z',
      gatewayParams: { timeStamp: '1758000000', nonceStr: 'n', package: 'prepay_id=p', signType: 'RSA', paySign: 's' },
    })
    taro.requestPayment.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    await wrapper.find('.v2-mv__primary').trigger('tap')
    await flushPromises()
    await new Promise((resolve) => setTimeout(resolve, 900))
    await flushPromises()
    expect(money.getPayment).toHaveBeenCalledWith('pay-10', { skipCache: true })
    expect(taro.requestPayment).toHaveBeenCalled()
    expect(wrapper.text()).toContain('结果以服务端订单状态为准')
    wrapper.unmount()
  })

  it('响应没有 status 时按 PAYING 口径写，不编一个"成功"状态', async () => {
    trade.purchaseMembership.mockResolvedValue({
      id: 'pay-8', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 3900, currency: 'CNY',
      channel: 'WALLET', createdAt: '2026-10-11T00:00:00Z',
    })
    const wrapper = await mountPage()

    await wrapper.find('.v2-mv__primary').trigger('tap')
    await flushPromises()

    expect(wrapper.text()).toContain('状态 PAYING')
  })

  it('请求在途时按钮禁用，连点两次只发一单', async () => {
    let release: (order: Record<string, unknown>) => void = () => undefined
    trade.purchaseMembership.mockImplementation(() => new Promise((resolve) => {
      release = resolve
    }))
    const wrapper = await mountPage()
    const cta = wrapper.find('.v2-mv__primary')

    await cta.trigger('tap')
    await cta.trigger('tap')

    expect(wrapper.find('.v2-mv__primary').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('创建支付中…')
    expect(trade.purchaseMembership).toHaveBeenCalledTimes(1)

    release({
      id: 'pay-7', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 3900, currency: 'CNY',
      channel: 'WALLET', status: 'PAYING', createdAt: '2026-10-11T00:00:00Z',
    })
    await flushPromises()

    expect(wrapper.find('.v2-mv__primary').attributes('disabled')).toBeUndefined()
    expect(wrapper.text()).toContain('单号 pay-7')
  })

  it('在途时再直接调一次 purchase 也只发一单（重复扣款的第一道闸在函数里）', async () => {
    let release: (order: Record<string, unknown>) => void = () => undefined
    trade.purchaseMembership.mockImplementation(() => new Promise((resolve) => {
      release = resolve
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { purchase: () => Promise<void> }

    const first = vm.purchase()
    const second = vm.purchase()
    await flushPromises()

    expect(trade.purchaseMembership).toHaveBeenCalledTimes(1)

    release({
      id: 'pay-6', bizType: 'SECONDHAND', bizId: 'o-1', amountMinor: 3900, currency: 'CNY',
      channel: 'WALLET', status: 'PAYING', createdAt: '2026-10-11T00:00:00Z',
    })
    await Promise.all([first, second])

    expect(trade.purchaseMembership).toHaveBeenCalledTimes(1)
  })

  it('下单失败：主文案加 details 里的非空字符串逐行展示，空值不占行', async () => {
    trade.purchaseMembership.mockRejectedValue(
      apiError('QUOTA_EXCEEDED', '当前在线商品已达额度上限', 409, { guide: '先下架再购买', blank: '', count: 12 }),
    )
    const wrapper = await mountPage()

    await wrapper.find('.v2-mv__primary').trigger('tap')
    await flushPromises()

    const lines = wrapper.findAll('.v2-mv__error').map((node) => node.text())
    expect(lines).toEqual(['当前在线商品已达额度上限', 'guide: 先下架再购买'])
    expect(wrapper.text()).not.toContain('支付意图已创建')
    expect(wrapper.find('.v2-mv__primary').attributes('disabled')).toBeUndefined()
  })
})

describe('学校购买限制恢复', () => {
  it.each([
    ['SCHOOL_HELP', '/v2/pages/help/index'],
    ['VERIFY', '/v2/pages-trade/verification/index'],
    ['VERIFICATION_PROGRESS', '/v2/pages-trade/verification/index'],
  ])('按%s给真实入口，保留套餐且不显示协议字段', async (recovery, url) => {
    trade.purchaseMembership.mockRejectedValue(apiError('SCHOOL_ACTION_DENIED', '学校暂停会员购买', 403, {
      action: 'secondhand.membership.purchase', reasonCode: 'SCHOOL_POLICY', recovery,
      policyVersion: 8, verificationStatus: 'UNVERIFIED',
    }))
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-mv__card--plan')[1]?.trigger('tap')
    await wrapper.find('.v2-mv__primary').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-mv__error').map(node => node.text())).toEqual(['学校暂停会员购买'])
    await wrapper.find('.v2-mv__remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url })
    expect(wrapper.find('.v2-mv__card--selected').text()).toContain('季度会员')
    expect(trade.purchaseMembership).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})

describe('装载失败：错误相位按错误家族分支', () => {
  it('普通失败给"重新加载"，点它会把三请求再发一遍', async () => {
    trade.getMembership.mockRejectedValueOnce(apiError('INTERNAL_ERROR', '会员服务暂不可用', 500))

    const wrapper = await mountPage()

    expect(wrapper.find('.feige-phase--error').exists()).toBe(true)
    expect(wrapper.text()).toContain('会员服务暂不可用')

    await wrapper.find('.feige-error-phase__action').trigger('tap')
    await flushPromises()

    expect(trade.getMembership).toHaveBeenCalledTimes(2)
    expect(wrapper.find('.feige-phase--error').exists()).toBe(false)
    expect(wrapper.text()).toContain('会员套餐')
  })

  it('认证类失败给"需要登录"，文案是登录引导而不是术语', async () => {
    trade.getMembership.mockRejectedValue(apiError('TENANT_CONTEXT_MISSING', '租户上下文缺失', 401))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('需要登录')
    expect(wrapper.text()).toContain('登录后即可查看内容，请先登录')
    expect(wrapper.text()).not.toContain('租户上下文缺失')
  })
})
it('rejects an old membership refresh after account ABA and releases a pending purchase confirmation', async () => {
  const { createTaroTokenStore } = await import('../../services/api/client')
  const wrapper = await mountPage()
  const vm = wrapper.vm as unknown as {load:()=>Promise<void>;purchase:()=>Promise<void>;view: Record<string, unknown>}
  let complete!: (value: unknown) => void
  trade.getMembership.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
  const oldLoad = vm.load()
  let confirm!: (value: unknown) => void
  taro.showModal.mockImplementationOnce(() => new Promise(resolve => { confirm = resolve }))
  const oldPurchase = vm.purchase()
  const store = createTaroTokenStore()
  store.clear()
  store.saveTokens({accessToken:'a',refreshToken:'r',tokenType:'Bearer',expiresInSeconds:60})
  await flushPromises()
  complete(membershipView({ stale: true }))
  confirm({confirm:true})
  await Promise.all([oldLoad,oldPurchase])
  expect(vm.view.stale).toBeUndefined()
  expect(trade.purchaseMembership).not.toHaveBeenCalled()
  taro.showModal.mockResolvedValueOnce({confirm:false})
  await vm.purchase()
  expect(taro.showModal).toHaveBeenCalledTimes(2)
  wrapper.unmount()
})
it('恢复已完成的旧会员单时确认同方案购买，保存新支付单与新键', async () => {
  const rows = new Map<string,string>()
  taro.getStorageSync.mockImplementation(key=>rows.get(key))
  taro.setStorageSync.mockImplementation((key,value)=>rows.set(key,value))
  taro.getStorageInfoSync.mockImplementation(()=>({keys:[...rows.keys()]}))
  trade.purchaseMembership.mockResolvedValueOnce({id:'old-pay',status:'SUCCEEDED'}).mockResolvedValueOnce({id:'new-pay',status:'SUCCEEDED'})
  const first=await mountPage()
  await (first.vm as unknown as {purchase:()=>Promise<void>}).purchase()
  first.unmount()
  let release!: (value:unknown)=>void
  money.getPayment.mockImplementationOnce(()=>new Promise(resolve=>{release=resolve}))
  const second=await mountPage()
  expect(money.getPayment).toHaveBeenCalledWith('old-pay',{skipCache:true})
  const purchase=(second.vm as unknown as {purchase:()=>Promise<void>}).purchase()
  await flushPromises()
  release({id:'old-pay',status:'SUCCEEDED'})
  await purchase
  expect(trade.purchaseMembership).toHaveBeenCalledTimes(2)
  expect(trade.purchaseMembership.mock.calls[0]![1].idempotencyKey).not.toBe(trade.purchaseMembership.mock.calls[1]![1].idempotencyKey)
  expect([...rows.values()].some(value=>JSON.parse(value).paymentId==='new-pay')).toBe(true)
  second.unmount()
})
