/**
 * V2 发布跑腿单页用例：表单必填校验、金额元→分换算（非法输入拦截）、
 * 成功发布（201 UNPAID → 跳订单详情如实展示待支付）、
 * 本校未开通 503 CAPABILITY_NOT_CONFIGURED 与登录过期 401 的如实呈现。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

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
  },
  trade: {
    createErrandOrder: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)

function apiError(code: string, message: string, httpStatus = 400): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_001,
    httpStatus,
    message,
    traceId: 'trace-epub-1',
    retryable: false,
    details: {},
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
    expect(body.campusId).toBe('01900000-0000-7000-8000-000000000001')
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
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>)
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

  it('本地草稿：输入自动保存，重进页面恢复；发布成功即清除', async () => {
    // 第一趟：填写 → 触发 watch 自动落草稿
    const first = await mountPage()
    await fillForm(first as unknown as VueWrapper<unknown>, '8')
    await flushPromises()
    expect(taro.setStorageSync).toHaveBeenCalled()
    const savedKey = taro.setStorageSync.mock.calls[0]?.[0] as string
    const saved = JSON.parse(taro.setStorageSync.mock.calls.at(-1)?.[1] as string) as Record<string, unknown>
    expect(savedKey).toBe('v2:errand:publish:draft')
    expect(saved.pickUpPoint).toBe('一号宿舍楼驿站')
    expect(saved.itemType).toBe('CATERING')
    first.unmount()

    // 第二趟：重进页面恢复草稿（不再依赖外部 mock 返回——storage 读回刚存的内容）
    taro.getStorageSync.mockReturnValue(JSON.stringify(saved))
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
    expect(taro.removeStorageSync).toHaveBeenCalledWith('v2:errand:publish:draft')
    second.unmount()

    taro.getStorageSync.mockReturnValue('')
    const third = await mountPage()
    expect((third.vm as unknown as ErrandPublishVm).pickUpPoint).toBe('')
    third.unmount()
  })
})
