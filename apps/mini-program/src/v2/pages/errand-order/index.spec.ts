/**
 * V2 跑腿订单页用例：订单定位（列表游标翻页）+ 金额输入校验 + 抢单冲突错误分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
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
    navigateTo: vi.fn(),
  },
  trade: {
    TRADE_PATHS: { errandOrders: '/api/v2/errand/orders' },
    acceptErrandOrder: vi.fn(),
    cancelErrandOrder: vi.fn(),
    completeErrandOrder: vi.fn(),
    createErrandOrder: vi.fn(),
    deliverErrandOrder: vi.fn(),
    listErrandOrders: vi.fn(),
    pickupErrandOrder: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 409,
    message,
    traceId: 'trace-errand-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function errandOrder(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'eo-1',
    serviceType: 'PICKUP_PACKAGE',
    state: 'OPEN',
    pickupLocation: '东门快递柜',
    dropoffLocation: '5 号楼',
    rewardAmountMinor: 500,
    currency: 'CNY',
    createdAt: '2026-09-19T08:00:00Z',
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
  taro.getStorageSync.mockReturnValue('')
})

describe('v2 跑腿订单页', () => {
  it('无订单参数 → empty 态，不查列表', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('empty')
    expect(trade.listErrandOrders).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('订单定位：第一页未命中时按游标翻第二页，命中即 success；翻尽未命中 → empty', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-2', role: 'PUBLISHER' } } })
    trade.listErrandOrders
      .mockResolvedValueOnce({ items: [errandOrder({ id: 'eo-other' })], nextCursor: 'cur-2', hasMore: true })
      .mockResolvedValueOnce({ items: [errandOrder({ id: 'eo-2', state: 'ACCEPTED' })], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      stateLabel: string
      order: { id: string } | null
      role: string
    }
    expect(vm.state).toBe('success')
    expect(vm.order?.id).toBe('eo-2')
    expect(vm.stateLabel).toBe('已接单')
    expect(vm.role).toBe('PUBLISHER')
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith({ role: 'PUBLISHER', limit: 50, cursor: 'cur-2' })
    wrapper.unmount()

    trade.listErrandOrders.mockReset()
    trade.listErrandOrders.mockResolvedValue({ items: [errandOrder({ id: 'eo-other' })], nextCursor: null, hasMore: false })
    const notFound = await mountPage()
    expect((notFound.vm as unknown as { state: string }).state).toBe('empty')
    notFound.unmount()
  })

  it('悬赏输入校验：非整数元（12.5 / 空）→ rewardMinor=-1 不可发布；整数 12 → 1200 分可发布', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      rewardYuanText: string
      rewardMinor: number
      canCreate: boolean
      form: { pickupLocation: string; dropoffLocation: string }
    }
    vm.form.pickupLocation = '东门'
    vm.form.dropoffLocation = '5 号楼'
    vm.rewardYuanText = '12.5'
    expect(vm.rewardMinor).toBe(-1)
    expect(vm.canCreate).toBe(false)
    vm.rewardYuanText = ''
    expect(vm.canCreate).toBe(false)
    vm.rewardYuanText = '12'
    expect(vm.rewardMinor).toBe(1200)
    expect(vm.canCreate).toBe(true)
    wrapper.unmount()
  })

  it('骑手抢单撞 ERRAND_ALREADY_TAKEN → 专属文案；TRADE_STATE_TRANSITION_DENIED → 状态刷新提示', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-1', role: 'RIDER' } } })
    trade.listErrandOrders.mockResolvedValue({ items: [errandOrder()], nextCursor: null, hasMore: false })
    trade.acceptErrandOrder.mockRejectedValue(apiError('ERRAND_ALREADY_TAKEN', '冲突'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      feedback: string
      actionOk: boolean
      handleAccept: () => Promise<void>
    }
    await vm.handleAccept()
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('手慢了，该单已被其他骑手接走')
    expect(vm.state).toBe('success')

    trade.acceptErrandOrder.mockRejectedValue(apiError('TRADE_STATE_TRANSITION_DENIED', '状态冲突'))
    await vm.handleAccept()
    await flushPromises()
    expect(vm.feedback).toBe('订单状态已变化，请刷新后查看最新状态')
    wrapper.unmount()
  })
})
