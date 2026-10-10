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

async function fillForm(wrapper: VueWrapper<unknown>, feeYuan = '12.5'): Promise<void> {
  const inputs = wrapper.findAll('input')
  await inputs[0]?.setValue('一号宿舍楼驿站')
  await inputs[1]?.setValue('图书馆自习区')
  await inputs[2]?.setValue(feeYuan)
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

  it('非法金额（0 元）被本地拦截：不发起请求', async () => {
    const wrapper = await mountPage()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '0')
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-epub__error').text()).toContain('跑腿费')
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

  it('发布成功：金额换算为分、服务时段为 ISO 区间，跳转订单详情如实展示', async () => {
    vi.useFakeTimers()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandPublishVm
    // 把时限切到 4 小时档，验证选择确实进请求
    vm.windowHours = 4
    await flushPromises()
    await fillForm(wrapper as unknown as VueWrapper<unknown>, '12.5')

    trade.createErrandOrder.mockResolvedValue({ id: 'order-epub-1', state: 'UNPAID' })
    await wrapper.find('.v2-epub__submit').trigger('tap')
    await flushPromises()

    expect(trade.createErrandOrder).toHaveBeenCalledTimes(1)
    const body = trade.createErrandOrder.mock.calls[0]?.[0] as Record<string, unknown>
    expect(body.campusId).toBe('01900000-0000-7000-8000-000000000001')
    expect(body.pickUpPoint).toBe('一号宿舍楼驿站')
    expect(body.deliverToPoint).toBe('图书馆自习区')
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
})
