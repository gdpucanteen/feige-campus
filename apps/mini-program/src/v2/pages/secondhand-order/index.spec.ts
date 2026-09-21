/**
 * V2 二手订单页用例：商品/订单加载五态、下单不可支付错误分支、退款可操作性来自服务端退款事实。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, money, trade } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  money: {
    createPayment: vi.fn(),
    getPayment: vi.fn(),
  },
  trade: {
    TRADE_PATHS: { secondhandOrders: '/api/v2/secondhand/orders' },
    confirmSecondhandOrder: vi.fn(),
    createSecondhandOrder: vi.fn(),
    getListing: vi.fn(),
    getSecondhandOrder: vi.fn(),
    requestSecondhandRefund: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/money', () => money)
vi.mock('../../services/api/trade', () => trade)

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 409,
    message,
    traceId: 'trace-sh-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function listing(): Record<string, unknown> {
  return {
    id: 'ls-1',
    seller: { authorId: 's-1', handle: '卖家', verification: 'VERIFIED' },
    title: '二手自行车',
    priceAmountMinor: 25800,
    currency: 'CNY',
    state: 'ON_SALE',
    createdAt: '2026-09-18T08:00:00Z',
  }
}

function shOrder(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'so-1',
    listingId: 'ls-1',
    state: 'AWAITING_PAYMENT',
    amountMinor: 25800,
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
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'ls-1' } } })
  taro.getStorageSync.mockReturnValue('')
})

describe('v2 二手订单页', () => {
  it('商品加载失败 → error 态展示契约信封 message；无参数 → empty', async () => {
    trade.getListing.mockRejectedValue(apiError('NOT_FOUND', '商品不存在'))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as { state: string; errorText: string }
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('商品不存在')
    failed.unmount()

    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    expect(trade.getListing).toHaveBeenCalledTimes(1)
    empty.unmount()
  })

  it('下单金额取商品价（amountMinor=25800）；PAYMENT_ORDER_NOT_PAYABLE → 专属文案', async () => {
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockRejectedValue(apiError('PAYMENT_ORDER_NOT_PAYABLE', '不可支付'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      feedback: string
      actionOk: boolean
      handleCreateOrder: () => Promise<void>
    }
    await vm.handleCreateOrder()
    await flushPromises()
    expect(trade.createSecondhandOrder).toHaveBeenCalledWith(expect.objectContaining({
      listingId: 'ls-1',
      amountMinor: 25800,
      currency: 'CNY',
    }), expect.anything())
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('商品当前不可下单（可能已被锁定/售出）')
    wrapper.unmount()
  })

  it('退款可操作性来自服务端退款事实：有 refundId → canRefund=false；无 → true', async () => {
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'SHIPPED', refundId: 'rf-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      order: { refundId?: string } | null
      canRefund: boolean
      handleCreateOrder: () => Promise<void>
    }
    await vm.handleCreateOrder()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(vm.canRefund).toBe(false)

    if (vm.order !== null) delete (vm.order as { refundId?: string }).refundId
    expect(vm.canRefund).toBe(true)
    wrapper.unmount()
  })

  it('确认收货成功 → 订单状态更新为服务端返回值并反馈成功文案', async () => {
    trade.getListing.mockResolvedValue(listing())
    trade.createSecondhandOrder.mockResolvedValue(shOrder({ state: 'SHIPPED' }))
    trade.confirmSecondhandOrder.mockResolvedValue(shOrder({ state: 'COMPLETED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      feedback: string
      actionOk: boolean
      stateLabel: string
      handleCreateOrder: () => Promise<void>
      handleConfirm: () => Promise<void>
    }
    await vm.handleCreateOrder()
    await vm.handleConfirm()
    await flushPromises()
    expect(vm.stateLabel).toBe('已完成')
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('已确认收货')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })
})
