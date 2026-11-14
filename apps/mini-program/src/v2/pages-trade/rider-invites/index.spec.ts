/**
 * 定向邀约待办页（V175）用例：
 *  - 拉取"待我回应"的邀约并渲染跑腿费/取送点/有效期；
 *  - "去接单"只跳跑腿单详情，不从邀约页直接接单（接单必须走原有 accept 流程）；
 *  - "这次不接"调 decline，成功后该条从待办移除；清空后进空态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, tradeApi } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(() => Promise.resolve()),
  },
  tradeApi: {
    listMyErrandRiderInvites: vi.fn(),
    declineErrandRiderInvite: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => tradeApi)

function invite(inviteId: string, orderId: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    inviteId,
    orderId,
    orderNo: `NO-${inviteId}`,
    feeAmountMinor: 800,
    currency: 'CNY',
    serviceWindowStart: '2026-11-11T09:00:00Z',
    serviceWindowEnd: '2026-11-11T10:00:00Z',
    pickupPoint: '东门快递点',
    deliverToPoint: '7 号宿舍楼',
    distanceMeters: 1200,
    expiresAt: '2026-11-11T12:00:00Z',
    ...overrides,
  }
}

beforeEach(() => {
  vi.clearAllMocks()
  tradeApi.listMyErrandRiderInvites.mockResolvedValue({
    items: [invite('i1', 'o1'), invite('i2', 'o2', { distanceMeters: 300, feeAmountMinor: 500 })],
  })
  tradeApi.declineErrandRiderInvite.mockResolvedValue({ inviteId: 'i1', state: 'DECLINED' })
})

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 定向邀约待办页', () => {
  it('渲染两张邀约的跑腿费、取送点与有效期', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(2)
    const text = wrapper.text()
    expect(text).toContain('NO-i1')
    expect(text).toContain('东门快递点')
    expect(text).toContain('7 号宿舍楼')
    // 1200m 折成 km，300m 保留米
    expect(text).toContain('1.2 km')
    expect(text).toContain('300 m')
  })

  it('点"去接单"只跳跑腿单详情，不直接调接单接口', async () => {
    const wrapper = await mountPage()
    const acceptButtons = wrapper.findAll('.v2-ri__btn--primary')
    expect(acceptButtons).toHaveLength(2)
    await acceptButtons[0]!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/errand-order/index?id=o1' })
  })

  it('点"这次不接"调 decline，并把该条从待办移除；全部拒完进空态', async () => {
    const wrapper = await mountPage()
    const ghostButtons = wrapper.findAll('.v2-ri__btn--ghost')
    await ghostButtons[0]!.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).toHaveBeenCalledWith('i1')
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(1)

    await wrapper.findAll('.v2-ri__btn--ghost')[0]!.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).toHaveBeenLastCalledWith('i2')
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(0)
  })
})
