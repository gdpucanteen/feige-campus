/**
 * V2 发布跑腿单页用例：表单必填校验、金额元→分换算（非法输入拦截）、
 * 成功发布（201 UNPAID → 跳订单详情如实展示待支付）、
 * 本校未开通 503 CAPABILITY_NOT_CONFIGURED 与登录过期 401 的如实呈现。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

enableAutoUnmount(afterEach)

const { taro, trade } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    redirectTo: vi.fn(),
    navigateBack: vi.fn(),
    useRouter: vi.fn(() => ({ params: {} })),
  },
  trade: {
    createErrandOrder: vi.fn(),
    getErrandQuote: vi.fn(),
    getErrandCampus: vi.fn(),
    getListing: vi.fn(),
    getSecondhandOrder: vi.fn(),
    getSecondhandErrandFee: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)

const identity = vi.hoisted(() => ({ me: vi.fn(), viewer: { userId: 'student-a', tenantId: 'school-a' } }))
const disk = vi.hoisted(() => new Map<string, string>())
vi.mock('../../services/api/identity', async original => ({
  ...await original<typeof import('../../services/api/identity')>(), me: identity.me,
}))

function apiError(code: string, message: string, httpStatus = 400, details: Record<string, unknown> = {}): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_001,
    httpStatus,
    message,
    traceId: 'trace-epub-1',
    retryable: false,
    details,
    envelope: true,
  })
}

function quoteView(overrides: Record<string, unknown> = {}) {
  return {
    suggestedFeeMinor: 500,
    minFeeMinor: 200,
    maxFeeMinor: 10_000_000,
    distanceKmBilled: 1,
    formulaVersion: 'V1',
    etaMinutes: 20,
    currency: 'CNY',
    itemValueCeilingMinor: 500_000,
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

type ErrandPublishVm = {
  pickUpPoint: string
  deliverToPoint: string
  feeYuanText: string
  windowHours: number
  distanceMeters: number
}

/**
 * 新表单（V74 物品事实）输入顺序：[0]取货 [1]送达 [2]物品描述 [3]价值声明 [4]悬赏金额；
 * 物品类型是 chip 网格（词表第一项 = 餐饮外卖），单独点选。
 */
async function fillForm(wrapper: VueWrapper<unknown>, feeYuan = '12.5'): Promise<void> {
  const inputs = wrapper.findAll('input')
  await inputs[0]?.setValue('一号宿舍楼驿站')
  await inputs[1]?.setValue('图书馆自习区')
  await wrapper.find('.v2-epub__chip').trigger('tap')
  await inputs[4]?.setValue(feeYuan)
}

describe('发布跑腿单页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    disk.clear()
    taro.getStorageSync.mockReset().mockImplementation(key => disk.get(key) ?? '')
    taro.setStorageSync.mockReset().mockImplementation((key, value) => disk.set(key, value))
    taro.removeStorageSync.mockReset().mockImplementation(key => disk.delete(key))
    taro.useRouter.mockReturnValue({ params: {} })
    trade.createErrandOrder.mockReset()
    identity.viewer = { userId: 'student-a', tenantId: 'school-a' }
    identity.me.mockImplementation(async () => identity.viewer)
    trade.getErrandQuote.mockResolvedValue(quoteView())
    // 校区事实由服务端下发（M2-2）：默认返回本校校区名，用于页面展示
    trade.getErrandCampus.mockResolvedValue({
      campusId: '01900000-0000-7000-8000-000000000001',
      name: '飞哥大学',
    })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('空表单提交被本地拦截：提示取货地点必填，不发起请求', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('取货地点')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it.each([
    ['SCHOOL_HELP', '/v2/pages/help/index'],
    ['VERIFY', '/v2/pages-trade/verification/index'],
    ['VERIFICATION_PROGRESS', '/v2/pages-trade/verification/index'],
  ])('学校发单限制%s保留路线并提供恢复，不自动重发', async (recovery, url) => {
    trade.createErrandOrder.mockRejectedValue(apiError('SCHOOL_ACTION_DENIED', '学校暂停跑腿发布', 403, {
      action: 'errand.order.place', reasonCode: 'SCHOOL_POLICY', recovery, verificationStatus: 'UNVERIFIED',
    }))
    const wrapper = await mountPage()
    await fillForm(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('学校暂停跑腿发布')
    await wrapper.find('.v2-epub__submit-remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url })
    expect((wrapper.findAll('input')[0]?.element as HTMLInputElement).value).toBe('一号宿舍楼驿站')
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    expect(taro.redirectTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('学校估价限制显示实际原因和恢复入口，不以静态价格代替授权报价', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper)
    trade.getErrandQuote.mockRejectedValueOnce(apiError('SCHOOL_ACTION_DENIED', '学校暂停跑腿估价', 403, {
      action: 'errand.quote', reasonCode: 'SCHOOL_POLICY', recovery: 'SCHOOL_HELP',
    }))
    ;(wrapper.vm as unknown as { distanceMeters: number }).distanceMeters = 2000
    await flushPromises()
    expect(wrapper.text()).toContain('学校暂停跑腿估价')
    expect(wrapper.findAll('.v2-epub__hint').map(node => node.text())).not.toContain('运费估算失败，请稍后重试')
    expect(wrapper.text().split('学校暂停跑腿估价').length - 1).toBe(1)
    await wrapper.find('.v2-epub__quote-remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/help/index' })

    trade.getErrandQuote.mockRejectedValueOnce(apiError('SCHOOL_ACTION_DENIED', '学校暂停跑腿估价', 403, {
      action: 'errand.quote', reasonCode: 'SCHOOL_POLICY', recovery: 'SCHOOL_HELP',
    }))
    await (wrapper.vm as unknown as { submit: () => Promise<void> }).submit()
    await flushPromises()
    expect(trade.getErrandQuote).toHaveBeenCalledTimes(3)
    expect(wrapper.findAll('.v2-epub__error').filter(node => node.text() === '学校暂停跑腿估价')).toHaveLength(1)
    expect(wrapper.text().split('学校暂停跑腿估价').length - 1).toBe(1)
    expect(wrapper.findAll('.v2-epub__remedy')).toHaveLength(1)
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('物品类型必填：路线和金额都填了但没选类型，本地拦截不发起请求', async () => {
    const wrapper = await mountPage()
    const inputs = wrapper.findAll('input')
    await inputs[0]?.setValue('一号宿舍楼驿站')
    await inputs[1]?.setValue('图书馆自习区')
    await inputs[4]?.setValue('12.5')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('请选择物品类型')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it('非法金额（0 元）被本地拦截：不发起请求', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '0')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('跑腿费')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it('低于起送价 ¥2 被本地拦截：不发起请求', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '1')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('起送价')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it('超过上限 ¥100000 被本地拦截：不发起请求（与后端 MAX_FEE_MINOR / 契约 maximum 同口径）', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '100001')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('不得超过 ¥100000')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it('三位小数被本地拦截：不发起请求（UI 承诺"最多两位小数"，代码此前会浮点编成另一个金额）', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '1.005')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('跑腿费')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
  })

  it('发布成功：金额换算为分、物品事实与送达时限随单提交，跳转订单详情如实展示', async () => {
    vi.useFakeTimers()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandPublishVm
    // 把时限切到 4 小时档，验证选择确实进请求
    vm.windowHours = 4
    await flushPromises()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '12.5')
    const inputs = wrapper.findAll('input')
    await inputs[2]?.setValue('一杯热奶茶')
    await inputs[3]?.setValue('25')

    trade.createErrandOrder.mockResolvedValue({ id: 'order-epub-1', state: 'UNPAID' })
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    const body = trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>
    // M2-2：校区不再由客户端自报，服务端按租户解析（页面只展示名称）
    expect(body.campusId).toBeUndefined()
    expect(wrapper.text()).toContain('飞哥大学')
    expect(body.pickUpPoint).toBe('一号宿舍楼驿站')
    expect(body.deliverToPoint).toBe('图书馆自习区')
    // 物品事实（V74）：类型随 chip 选择进请求，描述/价值声明换算随单
    expect(body.itemType).toBe('CATERING')
    expect(body.itemDescription).toBe('一杯热奶茶')
    expect(body.itemValueMinor).toBe(2500)
    // 元 → 分：12.5 元 = 1250 分（币种锁 CNY，服务端裁决）
    expect(body.feeAmountMinor).toBe(1250)
    expect(body.distanceMeters).toBe(1000)
    const start = new Date(body.serviceWindowStart as string)
    const end = new Date(body.serviceWindowEnd as string)
    expect(Number.isNaN(start.getTime())).toBe(false)
    expect(end.getTime() - start.getTime()).toBe(4 * 3_600_000)

    expect(taro.showToast).toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(700)
    expect(taro.redirectTo).toHaveBeenCalledWith(
      expect.objectContaining({ url: expect.stringContaining('/v2/pages-trade/errand-order/index?id=order-epub-1') }),
    )
  })

  it('距离档选择随单上报：切到 2 公里后 distanceMeters=2000', async () => {
    // 报价按请求距离回 billed 公里数：2 公里档必须回 2，否则端侧按距离校验拒绝采用
    trade.getErrandQuote.mockImplementation((meters: number) =>
      quoteView({ distanceKmBilled: Math.max(1, Math.ceil(meters / 1000)) }))
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    trade.getErrandQuote.mockResolvedValue(quoteView({ distanceKmBilled: 2 }))
    // chips 顺序：物品类型(9) → 送达时限(4) → 预估距离(4)；2 公里 = 第 16 个
    const chips = wrapper.findAll('.v2-epub__chip')
    await chips[15]!.trigger('tap')

    trade.createErrandOrder.mockResolvedValue({ id: 'order-epub-2', state: 'UNPAID' })
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    const body = trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>
    expect(body.distanceMeters).toBe(2000)
  })

  it('本校未发布履约策略 503：如实提示尚未开通，不伪装成功', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    trade.createErrandOrder.mockRejectedValue(
      apiError('CAPABILITY_NOT_CONFIGURED', '该能力未在当前环境配置', 503),
    )
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('本校尚未开通')
    expect(taro.redirectTo).not.toHaveBeenCalled()
  })

  it('登录过期 401：提示重新登录，不静默重试', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    trade.createErrandOrder.mockRejectedValue(apiError('TENANT_CONTEXT_MISSING', '未认证', 401))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('重新登录')
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
  })

  it('超时后保持原表单和幂等键，核对原结果前不再接受新单输入', async () => {
    const rows = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => rows.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    trade.createErrandOrder.mockRejectedValue(new Error('network down'))

    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const firstKey = (trade.createErrandOrder.mock.calls[0]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(firstKey).toBeTruthy()

    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const retryKey = (trade.createErrandOrder.mock.calls[1]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(retryKey, '同一表单快照的重试必须复用同一把键').toBe(firstKey)

    expect(wrapper.findAll('input')).toHaveLength(0)
    expect(wrapper.find('.v2-epub__recovery').text()).toContain('12.50')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const changedKey = (trade.createErrandOrder.mock.calls[2]?.[1] as { idempotencyKey?: string })?.idempotencyKey
    expect(changedKey).toBe(firstKey)
    wrapper.unmount()
  })

  it('durable creation recovery replays the frozen request after restart and school quote failure', async () => {
    const rows = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => rows.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
    taro.removeStorageSync.mockImplementation(key => rows.delete(key))
    taro.useRouter.mockReturnValue({ params: {} })
    trade.createErrandOrder.mockRejectedValueOnce(new Error('response lost'))
    const first = await mountPage()
    await fillForm(first)
    await first.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const [body, options] = trade.createErrandOrder.mock.calls[0]!
    first.unmount()
    trade.getErrandQuote.mockRejectedValue(new Error('school quote unavailable'))
    trade.createErrandOrder.mockResolvedValueOnce({ id: 'original-order', state: 'UNPAID' })
    const restarted = await mountPage()
    await restarted.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(2)
    expect(trade.createErrandOrder.mock.calls[1]![0]).toEqual(body)
    expect(trade.createErrandOrder.mock.calls[1]![1]).toMatchObject({ idempotencyKey: options.idempotencyKey, skipRetry: true })
    restarted.unmount()
  })

  it('isolates private route drafts by the verified account and school', async () => {
    const rows = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => rows.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
    taro.useRouter.mockReturnValue({ params: {} })
    const first = await mountPage()
    await fillForm(first)
    await new Promise(resolve => setTimeout(resolve, 600))
    first.unmount()
    identity.viewer = { userId: 'student-b', tenantId: 'school-a' }
    const otherAccount = await mountPage()
    expect((otherAccount.vm as unknown as ErrandPublishVm).pickUpPoint).toBe('')
    otherAccount.unmount()
    identity.viewer = { userId: 'student-a', tenantId: 'school-b' }
    const otherSchool = await mountPage()
    expect((otherSchool.vm as unknown as ErrandPublishVm).pickUpPoint).toBe('')
    otherSchool.unmount()
  })

  it('refuses order creation when the original request cannot be durably saved', async () => {
    taro.getStorageSync.mockReturnValue('')
    taro.setStorageSync.mockImplementation(() => { throw new Error('storage full') })
    taro.useRouter.mockReturnValue({ params: {} })
    const wrapper = await mountPage()
    await fillForm(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('ignores a late create receipt after the composing identity has changed', async () => {
    const rows = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => rows.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => rows.set(key, value))
    taro.useRouter.mockReturnValue({ params: {} })
    let finish!: (value: unknown) => void
    trade.createErrandOrder.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = await mountPage()
    await fillForm(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    identity.viewer = { userId: 'student-b', tenantId: 'school-a' }
    const { createTaroTokenStore } = await import('../../services/api/client')
    createTaroTokenStore().clear()
    finish({ id: 'old-identity-order', state: 'UNPAID' })
    await flushPromises()
    expect(taro.showToast).not.toHaveBeenCalledWith(expect.objectContaining({ icon: 'success' }))
    expect((wrapper.vm as unknown as ErrandPublishVm).pickUpPoint).toBe('')
    expect(taro.redirectTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each([false, true])('releases only a known first rejection; an earlier unknown result=%s keeps its original key', async uncertain => {
    const wrapper = await mountPage()
    await fillForm(wrapper)
    trade.createErrandOrder.mockRejectedValueOnce(uncertain ? new Error('response lost') : apiError('VALIDATION_FAILED', 'invalid'))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const firstKey = trade.createErrandOrder.mock.calls[0]![1].idempotencyKey
    trade.createErrandOrder.mockRejectedValueOnce(apiError('VALIDATION_FAILED', 'cannot create'))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    const retryKey = trade.createErrandOrder.mock.calls[1]![1].idempotencyKey
    if (uncertain) {
      expect(retryKey).toBe(firstKey)
      expect(wrapper.find('.v2-epub__recovery').exists()).toBe(true)
    } else {
      expect(retryKey).not.toBe(firstKey)
      expect(wrapper.find('.v2-epub__recovery').exists()).toBe(false)
    }
  })

  it('reuses the saved success receipt if navigation fails and never posts a second order', async () => {
    vi.useFakeTimers()
    const wrapper = await mountPage()
    await fillForm(wrapper)
    trade.createErrandOrder.mockResolvedValue({ id: 'already-created', state: 'UNPAID' })
    taro.redirectTo.mockRejectedValueOnce(new Error('navigation failed')).mockResolvedValueOnce(undefined)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    await vi.advanceTimersByTimeAsync(700)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    await vi.advanceTimersByTimeAsync(700)
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    expect(taro.redirectTo).toHaveBeenCalledTimes(2)
    expect(taro.redirectTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/errand-order/index?id=already-created' })
    expect([...disk.keys()].some(key => key.startsWith('v2:errand:publish:attempt:'))).toBe(false)
  })

  it('refuses submission until a failed identity check can establish the private compose scope', async () => {
    identity.me.mockRejectedValueOnce(new Error('identity unavailable'))
    const wrapper = await mountPage()
    await fillForm(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('正在确认登录信息')
  })

  it('ignores a previous account campus response arriving after the new account campus', async () => {
    let finish!: (value: unknown) => void
    trade.getErrandCampus.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = await mountPage()
    identity.viewer = { userId: 'student-b', tenantId: 'school-b' }
    trade.getErrandCampus.mockResolvedValue({ name: 'new-school' })
    const { createTaroTokenStore } = await import('../../services/api/client')
    createTaroTokenStore().clear()
    await flushPromises()
    finish({ name: 'old-school' })
    await flushPromises()
    expect(wrapper.text()).toContain('new-school')
    expect(wrapper.text()).not.toContain('old-school')
  })

  it('本地草稿：输入自动保存，重进页面恢复；发布成功即清除', async () => {
    // 第一趟：填写 → 触发 watch 自动落草稿
    const first = await mountPage()
    await fillForm(first as unknown as VueWrapper<unknown>, '8')
    await flushPromises()
    // P2 修复后（2026-11-07）：草稿落盘 500ms 防抖——等防抖窗口过去再断言写盘
    await new Promise((resolve) => setTimeout(resolve, 600))
    expect(taro.setStorageSync).toHaveBeenCalled()
    const savedKey = taro.setStorageSync.mock.calls[0]?.[0] as string
    const saved = JSON.parse(taro.setStorageSync.mock.calls.at(-1)?.[1] as string) as Record<string, unknown>
    expect(savedKey).toBe('v2:errand:publish:draft:["student-a","school-a",null]')
    expect(saved.pickUpPoint).toBe('一号宿舍楼驿站')
    expect(saved.itemType).toBe('CATERING')
    first.unmount()

    // 第二趟：重进页面恢复草稿（不再依赖外部 mock 返回——storage 读回刚存的内容）
    const second = await mountPage()
    const vm = second.vm as unknown as ErrandPublishVm
    expect(vm.pickUpPoint).toBe('一号宿舍楼驿站')
    expect(vm.feeYuanText).toBe('8')
    const itemTypeVm = second.vm as unknown as { itemType: string }
    expect(itemTypeVm.itemType).toBe('CATERING')

    // 发布成功：草稿清除（removeStorageSync 被调），重进不再恢复
    trade.createErrandOrder.mockResolvedValue({ id: 'order-draft-1', state: 'UNPAID' })
    await second.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(taro.removeStorageSync).toHaveBeenCalledWith(savedKey)
    second.unmount()

    taro.getStorageSync.mockReturnValue('')
    const third = await mountPage()
    expect((third.vm as unknown as ErrandPublishVm).pickUpPoint).toBe('')
    third.unmount()
  })

  it('低代码 form-submit 预填：query 参数写入表单字段，非法 itemType 丢弃', async () => {
    taro.useRouter.mockReturnValue({
      params: {
        pickupPoint: '宿舍楼 A 栋',
        deliverToPoint: '图书馆',
        itemType: 'CATERING',
        itemDescription: '一袋奶茶',
        itemValueYuanText: '30',
        tipYuanText: '5',
      },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandPublishVm & {
      itemDescription: string
      itemValueYuanText: string
      itemType: string
    }
    expect(vm.pickUpPoint).toBe('宿舍楼 A 栋')
    expect(vm.deliverToPoint).toBe('图书馆')
    expect(vm.itemType).toBe('CATERING')
    expect(vm.itemDescription).toBe('一袋奶茶')
    expect(vm.itemValueYuanText).toBe('30')
    expect(vm.feeYuanText).toBe('5')
    wrapper.unmount()

    // 非法 itemType / 超长文本：预填丢弃/截断，不进入表单
    taro.useRouter.mockReturnValue({
      params: { itemType: 'HACK_TYPE', pickupPoint: 'x'.repeat(300) },
    })
    const wrapper2 = await mountPage()
    const vm2 = wrapper2.vm as unknown as ErrandPublishVm & { itemType: string }
    expect(vm2.itemType).toBe('')
    expect(vm2.pickUpPoint).toBe('x'.repeat(120))
    wrapper2.unmount()
  })

  it('预览开关：默认原生表单；切到低代码版渲染 errand-publish-v1 模板区域', async () => {
    taro.useRouter.mockReturnValue({ params: {} })
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-epub__submit').exists()).toBe(true)
    expect(wrapper.find('.v2-epub__preview').exists()).toBe(false)

    // 点击"低代码版预览"
    const labels = wrapper.findAll('.v2-epub__mode-label')
    await labels[1]?.trigger('tap')
    await flushPromises()
    expect((wrapper.vm as unknown as { previewLowcode: boolean }).previewLowcode).toBe(true)
    expect(wrapper.find('.v2-epub__preview').exists()).toBe(true)
    expect(wrapper.find('.v2-epub__submit').exists()).toBe(false)
    wrapper.unmount()
  })

  it('预览态下单闭环：表单输入收集 → 预览 form-submit → 带 query 跳原生页预填（不破坏原生下单）', async () => {
    taro.useRouter.mockReturnValue({ params: {} })
    taro.navigateTo.mockClear()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      previewLowcode: boolean
      onPreviewFormField: (payload: { key: string; value: string }) => void
      onPreviewAction: (payload: { actionId: string }) => void
    }
    expect(vm.previewLowcode).toBe(false)

    // 切到低代码版预览
    const labels = wrapper.findAll('.v2-epub__mode-label')
    await labels[1]?.trigger('tap')
    await flushPromises()
    expect(vm.previewLowcode).toBe(true)

    // 预览态填写表单（form-field 事件 → previewFormValues）
    vm.onPreviewFormField({ key: 'errandPickupPoint', value: '宿舍楼 A 栋' })
    vm.onPreviewFormField({ key: 'errandDeliverToPoint', value: '图书馆' })

    // 点"立即下单"（模板 go-errand-form → form-submit → 收集预览值带 query 跳本页原生表单预填）
    vm.onPreviewAction({ actionId: 'go-errand-form' })
    await flushPromises()
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/errand-publish/index?pickupPoint=%E5%AE%BF%E8%88%8D%E6%A5%BC%20A%20%E6%A0%8B&deliverToPoint=%E5%9B%BE%E4%B9%A6%E9%A6%86',
    })
    wrapper.unmount()
  })

  it('地址簿：取/送两点可从地址簿带入（门牌拼接+截断），支持一键交换，取消不发单', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      addressPickerVisible: boolean
      openAddressPicker: (slot: 'pickup' | 'dropoff') => void
      onAddressPicked: (entry: { pointName: string; doorDetail?: string }) => void
      swapPoints: () => void
      cancelCompose: () => void
      // 脚本 setup 内部绑定经 VTU 开发代理可读（无 defineExpose），TS 需显式声明
      pickUpPoint: string
      deliverToPoint: string
    }
    // 打开地址簿（取件槽位）→ 选中带门牌地址 → 文本快照写入取件框（120 截断）
    vm.openAddressPicker('pickup')
    await flushPromises()
    expect(vm.addressPickerVisible).toBe(true)
    vm.onAddressPicked({ pointName: '一号宿舍楼', doorDetail: 'A 栋 301（电话 13800000000，请走南门）' })
    await flushPromises()
    expect(vm.pickUpPoint).toBe('一号宿舍楼 A 栋 301（电话 13800000000，请走南门）'.slice(0, 120))

    // 送件槽位带入 + 一键交换
    vm.openAddressPicker('dropoff')
    vm.onAddressPicked({ pointName: '图书馆' })
    await flushPromises()
    expect(vm.deliverToPoint).toBe('图书馆')
    vm.swapPoints()
    await flushPromises()
    expect(vm.pickUpPoint).toBe('图书馆')
    expect(vm.deliverToPoint).toBe('一号宿舍楼 A 栋 301（电话 13800000000，请走南门）'.slice(0, 120))

    // 顶栏取消：直接退出发单器（表单已防抖落草稿）
    vm.cancelCompose()
    await flushPromises()
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('草稿恢复：非法 itemType 丢弃、字段逐一恢复（词表白名单外不进入表单）', async () => {
    taro.getStorageSync.mockImplementation(key => key.startsWith('v2:errand:publish:draft:') ? JSON.stringify({
      pickUpPoint: '宿舍楼 A 栋',
      deliverToPoint: '图书馆',
      itemType: 'HACK_TYPE',
      itemDescription: '一袋奶茶',
      itemValueYuanText: '30',
      feeYuanText: '5',
    }) : '')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandPublishVm & {
      itemType: string
      itemDescription: string
      itemValueYuanText: string
    }
    expect(vm.pickUpPoint).toBe('宿舍楼 A 栋')
    expect(vm.deliverToPoint).toBe('图书馆')
    expect(vm.itemType).toBe('')
    expect(vm.itemDescription).toBe('一袋奶茶')
    expect(vm.itemValueYuanText).toBe('30')
    expect(vm.feeYuanText).toBe('5')
    wrapper.unmount()
  })

  it('价值声明校验：非法金额与非正数被本地拦截（不入请求）', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    const inputs = wrapper.findAll('input')
    await inputs[3]?.setValue('abc')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-epub__error').text()).toContain('不小于 0 的金额')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()

    await inputs[3]?.setValue('-1')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()

    await inputs[3]?.setValue('5001')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-epub__error').text()).toContain('5000')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('本校价值声明上限为 0 时拒绝正数申报并允许留空', async () => {
    trade.getErrandQuote.mockResolvedValueOnce({
      suggestedFeeMinor: 300, minFeeMinor: 200, maxFeeMinor: 10000000,
      distanceKmBilled: 1, formulaVersion: 'V1', etaMinutes: 20, currency: 'CNY', itemValueCeilingMinor: 0,
    })
    trade.createErrandOrder.mockResolvedValue({ id: 'order-value-zero-1', state: 'UNPAID' })
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    const valueInput = wrapper.findAll('input')[3]
    await valueInput?.setValue('1')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-epub__error').text()).toContain('本校未开放物品价值声明')
    expect(trade.createErrandOrder).not.toHaveBeenCalled()

    await valueInput?.setValue('')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    expect(trade.createErrandOrder.mock.calls[0]?.[0]).not.toHaveProperty('itemValueMinor')
    wrapper.unmount()
  })

  it('发布失败：VALIDATION_FAILED 透出服务端原话；未知错误给通用失败提示（不伪装成功）', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    trade.createErrandOrder.mockRejectedValueOnce(apiError('VALIDATION_FAILED', '送达时限需晚于发单时刻'))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-epub__error').text()).toContain('送达时限需晚于发单时刻')
    expect(taro.redirectTo).not.toHaveBeenCalled()

    trade.createErrandOrder.mockRejectedValueOnce(new Error('boom'))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-epub__error').text()).toContain('发布失败')
    expect(taro.redirectTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('提交防重入：请求未返回时重复点击不重复发单', async () => {
    let resolve!: (value: { id: string; state: string }) => void
    const pending = new Promise<{ id: string; state: string }>((r) => { resolve = r })
    trade.createErrandOrder.mockReturnValue(pending)
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
    const submitBtn = wrapper.find('.v2-epub__submit')
    await submitBtn.trigger('tap')
    await submitBtn.trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    resolve({ id: 'order-dup-1', state: 'UNPAID' })
    await flushPromises()
    wrapper.unmount()
  })

  it('建议价：服务端报价成功展示报价与 ETA；不可达时回退静态参考价（显式降级不阻塞）', async () => {
    trade.getErrandQuote.mockRejectedValueOnce(new Error('quote unavailable'))
    const wrapper = await mountPage()
    await flushPromises()
    expect((wrapper.vm as unknown as { suggestedEtaText: string }).suggestedEtaText).toBe('')

    trade.getErrandQuote.mockResolvedValue(quoteView({ suggestedFeeMinor: 1250, etaMinutes: 30 }))
    const wrapper2 = await mountPage()
    await flushPromises()
    const vm2 = wrapper2.vm as unknown as { suggestedFeeText: string; suggestedEtaText: string }
    expect(vm2.suggestedFeeText).toContain('12.50')
    expect(vm2.suggestedEtaText).toContain('30')
    wrapper2.unmount()
    wrapper.unmount()
  })

  it('提交前重取最新报价并用动态上下限拦截，边界金额可发布', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper, '3.49')
    trade.getErrandQuote.mockResolvedValueOnce(quoteView({ minFeeMinor: 350, maxFeeMinor: 950 }))

    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(trade.getErrandQuote).toHaveBeenCalledTimes(2)
    expect(trade.getErrandQuote).toHaveBeenLastCalledWith(1000)
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    expect(wrapper.find('.v2-epub__error').text()).toContain('3.5')

    await wrapper.findAll('input')[4]?.setValue('9.50')
    trade.getErrandQuote.mockResolvedValueOnce(quoteView({ minFeeMinor: 350, maxFeeMinor: 950 }))
    trade.createErrandOrder.mockResolvedValueOnce({ id: 'order-quote-boundary', state: 'UNPAID' })
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    expect((trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>).feeAmountMinor).toBe(950)
    wrapper.unmount()
  })

  it('最新报价不可达、币种或距离不匹配时 fail-closed，不创建普通跑腿单', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper)
    trade.getErrandQuote.mockRejectedValueOnce(new Error('报价暂不可用'))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()

    trade.getErrandQuote.mockResolvedValueOnce(quoteView({ currency: 'USD' }))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()

    trade.getErrandQuote.mockResolvedValueOnce(quoteView({ distanceKmBilled: 2 }))
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

/**
 * 卖家「备好货 → 叫跑腿」（V172）：从二手订单进来时，价格由后台档位决定，
 * 卖家没有输入框；确认弹窗必须出现；取不到价就停在原地并说明原因。
 */
describe('二手来源：智能估算运费与备货确认', () => {
  async function mountFromOrder(sourceOrderId = 'ORDER-SH-1', listingId = 'LISTING-SH-1',
                                errandFeeMinor = 0): Promise<VueWrapper<unknown>> {
    taro.useRouter.mockReturnValue({ params: { sourceOrderId, listingId } })
    trade.getSecondhandOrder.mockResolvedValue({
      id: sourceOrderId, listingId, state: 'PAID', currency: 'CNY',
      feeBreakdown: { errandFeeMinor },
    })
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()
    return wrapper
  }

  async function fillRoute(wrapper: VueWrapper<unknown>): Promise<void> {
    // 来源模式下没有"悬赏金额"输入框：地址 0/1、描述 2、价值声明 3
    const inputs = wrapper.findAll('input')
    await inputs[0]?.setValue('一号宿舍楼驿站')
    await inputs[1]?.setValue('图书馆自习区')
    const chips = wrapper.findAll('.v2-epub__chip')
    await chips[0]!.trigger('tap')
  }

  it('按商品重量取档位价：提交的金额就是后台价，且带来源声明', async () => {
    trade.getListing.mockResolvedValue({ weightGrams: 2_500 })
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: true, feeMinor: 500, tierMaxWeightGrams: 3_000, requestedGrams: 2_500,
    })
    taro.showModal.mockResolvedValue({ confirm: true, cancel: false })
    trade.createErrandOrder.mockResolvedValue({ id: 'order-epub-src-1', state: 'PAID' })

    const wrapper = await mountFromOrder()
    const vm = wrapper.vm as unknown as { secondhandFeeText: string; secondhandFeeBlocked: string }
    expect(trade.getSecondhandErrandFee).toHaveBeenCalledWith(2_500)
    expect(vm.secondhandFeeBlocked).toBe('')
    expect(vm.secondhandFeeText).toContain('5')

    await fillRoute(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    // 确认弹窗必须解释来源订单承担事实；提交金额仍由服务端重新裁定。
    expect(taro.showModal).toHaveBeenCalledTimes(1)
    const modal = taro.showModal.mock.calls[0]?.[0] as { content: string }
    expect(modal.content).toContain('当前重量价目')
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    const body = trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>
    expect(body.feeAmountMinor).toBe(500)
    expect(body.source).toEqual({ kind: 'SECONDHAND_ORDER', id: 'ORDER-SH-1' })
    wrapper.unmount()
  })

  it('买家已合票支付的运费使用订单冻结快照，不按后来修改的价目重算或再次收取', async () => {
    trade.getSecondhandOrder.mockResolvedValue({
      id: 'ORDER-SH-FROZEN', listingId: 'LISTING-SH-FROZEN', state: 'PAID', currency: 'CNY',
      feeBreakdown: { errandFeeMinor: 500 },
    })
    trade.getListing.mockRejectedValue(new Error('商品已删除，但订单快照仍有效'))
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: true, feeMinor: 900, tierMaxWeightGrams: 5000, requestedGrams: 2500,
      defaultedWeight: false, overHeaviest: false, heaviestGrams: 5000, defaultFeeBearer: 'SELLER', currency: 'CNY',
    })
    taro.showModal.mockResolvedValue({ confirm: true, cancel: false })
    trade.createErrandOrder.mockResolvedValue({ id: 'order-frozen-fee', state: 'PAID' })

    const wrapper = await mountFromOrder('ORDER-SH-FROZEN', 'LISTING-SH-FROZEN', 500)
    const vm = wrapper.vm as unknown as {
      secondhandFeeText: string
      secondhandFeeEstimate: { currency?: string }
    }
    expect(vm.secondhandFeeText).toContain('5')
    expect(vm.secondhandFeeEstimate?.currency).toBe('CNY')
    expect(trade.getListing).not.toHaveBeenCalled()
    expect(trade.getSecondhandErrandFee).not.toHaveBeenCalled()

    await fillRoute(wrapper)
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    const modal = taro.showModal.mock.calls[0]?.[0] as { content: string }
    expect(modal.content).toContain('不会重复收取')
    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    expect((trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>).feeAmountMinor).toBe(500)
    wrapper.unmount()
  })

  it('超最重档：停在原地并给出人工报价提示，不发起请求', async () => {
    trade.getListing.mockResolvedValue({ weightGrams: 90_000 })
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: false, overHeaviest: true, heaviestGrams: 5_000,
    })
    const wrapper = await mountFromOrder('ORDER-SH-2', 'LISTING-SH-2')
    const vm = wrapper.vm as unknown as { secondhandFeeBlocked: string }
    expect(vm.secondhandFeeBlocked).toContain('5')
    expect(vm.secondhandFeeBlocked).toContain('人工')

    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()
    expect(trade.createErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('商品没填重量：明确拦下，不让用户以为"填个价就行"', async () => {
    trade.getListing.mockResolvedValue({ weightGrams: 0 })
    const wrapper = await mountFromOrder('ORDER-SH-3', 'LISTING-SH-3')
    const vm = wrapper.vm as unknown as { secondhandFeeBlocked: string }
    expect(trade.getSecondhandErrandFee).not.toHaveBeenCalled()
    expect(vm.secondhandFeeBlocked).toContain('重量')
    wrapper.unmount()
  })
})

})
