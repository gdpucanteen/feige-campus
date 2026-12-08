/**
 * 定向邀约待办页（V175）用例：
 *  - 拉取"待我回应"的邀约并渲染跑腿费/取送点/有效期；
 *  - 接受先确认并采集定位，复用原子 accept API，成功后按 RIDER 参与方进入订单详情；
 *  - "这次不接"调 decline，成功后该条从待办移除；清空后进空态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, tradeApi, toast, subscribe, identity } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(() => Promise.resolve()),
    showModal: vi.fn(() => Promise.resolve({ confirm: true, cancel: false })),
    getLocation: vi.fn(() => Promise.resolve({ latitude: 30.65, longitude: 104.06, accuracy: 15 })),
  },
  toast: { feigeToast: vi.fn() },
  subscribe: { requestSubscribe: vi.fn() },
  identity: { generation: 0, listeners: [] as Array<(event: 'saved' | 'cleared') => void> },
  tradeApi: {
    listMyErrandRiderInvites: vi.fn(),
    declineErrandRiderInvite: vi.fn(),
    acceptErrandOrder: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../shared/toast', () => toast)
vi.mock('../../shared/subscribe', () => subscribe)
vi.mock('../../services/api/trade', () => tradeApi)
vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => identity.generation,
  onTokensLifecycle: (listener: (event: 'saved' | 'cleared') => void) => {
    identity.listeners.push(listener)
    return () => { identity.listeners = identity.listeners.filter((current) => current !== listener) }
  },
}))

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
    distanceMeters: 1200,
    expiresAt: '2026-11-11T12:00:00Z',
    ...overrides,
  }
}

beforeEach(() => {
  identity.generation = 0
  identity.listeners = []
  vi.clearAllMocks()
  taro.navigateTo.mockReset().mockResolvedValue(undefined)
  taro.showToast.mockReset().mockResolvedValue(undefined)
  taro.showModal.mockReset().mockResolvedValue({ confirm: true, cancel: false })
  taro.getLocation.mockReset().mockResolvedValue({ latitude: 30.65, longitude: 104.06, accuracy: 15 })
  tradeApi.listMyErrandRiderInvites.mockReset()
  tradeApi.declineErrandRiderInvite.mockReset()
  tradeApi.acceptErrandOrder.mockReset()
  tradeApi.listMyErrandRiderInvites.mockResolvedValue({
    items: [invite('i1', 'o1'), invite('i2', 'o2', { distanceMeters: 300, feeAmountMinor: 500 })],
  })
  tradeApi.declineErrandRiderInvite.mockResolvedValue({ inviteId: 'i1', state: 'DECLINED' })
  tradeApi.acceptErrandOrder.mockResolvedValue({ orderId: 'o1', state: 'ACCEPTED' })
})

function switchIdentity(): void {
  identity.generation += 1
  for (const listener of identity.listeners) listener('saved')
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

describe('v2 定向邀约待办页', () => {
  it('渲染两张邀约的跑腿费、取货点与有效期；收件地址不下发（ER-10）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(2)
    const text = wrapper.text()
    expect(text).toContain('NO-i1')
    expect(text).toContain('东门快递点')
    // 收件地址不再出现在邀约列表（ER-10）：契约、后端出参与本页都已移除 deliverToPoint
    expect(text).not.toContain('7 号宿舍楼')
    // 1200m 折成公里，300m 保留米；单位随语言包（AC-6）
    expect(text).toContain('1.2 公里')
    expect(text).toContain('300 米')
  })

  it('接受先确认并提交定位同意，通过原接单 API 后以 RIDER 视角进入详情', async () => {
    const wrapper = await mountPage()
    const acceptButtons = wrapper.findAll('.v2-ri__btn--primary')
    expect(acceptButtons).toHaveLength(2)
    await acceptButtons[0]!.trigger('tap')
    await flushPromises()
    expect(taro.showModal).toHaveBeenCalled()
    expect(taro.getLocation).toHaveBeenCalledWith({ type: 'gcj02' })
    expect(tradeApi.acceptErrandOrder).toHaveBeenCalledWith({
      orderId: 'o1',
      consentVersion: 1,
      consentTextVersion: 'rider-location-consent-v1',
      latitude: 30.65,
      longitude: 104.06,
      accuracyMeters: 15,
      capturedAt: expect.any(String),
    }, { assertCurrent: expect.any(Function) })
    expect(subscribe.requestSubscribe).toHaveBeenCalledWith(['ERRAND_ACCEPTED'])
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/errand-order/index?id=o1&role=RIDER',
    })
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(1)
  })

  it('骑手取消接单确认时不采集定位、不写接单命令', async () => {
    taro.showModal.mockResolvedValue({ confirm: false, cancel: true })
    const wrapper = await mountPage()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    await flushPromises()
    expect(taro.getLocation).not.toHaveBeenCalled()
    expect(tradeApi.acceptErrandOrder).not.toHaveBeenCalled()
    expect(taro.navigateTo).not.toHaveBeenCalled()
  })

  it('确认框尚未返回时页面已卸载，则不再申请定位', async () => {
    let finishModal!: (value: { confirm: boolean; cancel: boolean }) => void
    taro.showModal.mockReturnValueOnce(new Promise((resolve) => { finishModal = resolve }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    wrapper.unmount()
    finishModal({ confirm: true, cancel: false })
    await flushPromises()
    expect(taro.getLocation).not.toHaveBeenCalled()
  })

  it('账号切换后清空旧邀约，旧账号迟到的列表响应不能覆盖新账号列表', async () => {
    let releaseOld!: (value: { items: Record<string, unknown>[] }) => void
    tradeApi.listMyErrandRiderInvites
      .mockReturnValueOnce(new Promise((resolve) => { releaseOld = resolve }))
      .mockResolvedValueOnce({ items: [invite('new-invite', 'new-order')] })
    const wrapper = await mountPage()
    expect(wrapper.text()).not.toContain('ORD-1')

    switchIdentity()
    await flushPromises()
    expect(wrapper.text()).toContain('new-invite')

    releaseOld({ items: [invite('old-invite', 'old-order')] })
    await flushPromises()
    expect(wrapper.text()).toContain('new-invite')
    expect(wrapper.text()).not.toContain('old-invite')
  })

  it('账号切换后定位请求的迟到结果不得用新账号令牌接受旧账号邀约', async () => {
    let releaseLocation!: (value: { latitude: number; longitude: number; accuracy: number }) => void
    taro.getLocation.mockReturnValueOnce(new Promise((resolve) => { releaseLocation = resolve }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    await flushPromises()

    switchIdentity()
    releaseLocation({ latitude: 30.65, longitude: 104.06, accuracy: 15 })
    await flushPromises()
    expect(tradeApi.acceptErrandOrder).not.toHaveBeenCalled()
    expect(taro.navigateTo).not.toHaveBeenCalled()
  })

  it('接单与拒绝 API 都收到身份代次守卫选项', async () => {
    let releaseAcceptRefresh!: () => void
    let releaseDeclineRefresh!: () => void
    tradeApi.acceptErrandOrder.mockImplementationOnce(async (_payload, options) => {
      await new Promise<void>((resolve) => { releaseAcceptRefresh = resolve })
      options?.assertCurrent?.()
      return { orderId: 'o1', state: 'ACCEPTED' }
    })
    tradeApi.declineErrandRiderInvite.mockImplementationOnce(async (_inviteId, options) => {
      await new Promise<void>((resolve) => { releaseDeclineRefresh = resolve })
      options?.assertCurrent?.()
      return { inviteId: 'i1', state: 'DECLINED' }
    })
    const wrapper = await mountPage()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    await flushPromises()
    expect(tradeApi.acceptErrandOrder).toHaveBeenCalledTimes(1)
    tradeApi.listMyErrandRiderInvites.mockResolvedValueOnce({ items: [invite('new-id', 'new-order')] })
    switchIdentity()
    releaseAcceptRefresh()
    await flushPromises()
    expect(taro.navigateTo).not.toHaveBeenCalled()

    const declineButton = wrapper.find('.v2-ri__btn--ghost')!
    await declineButton.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).toHaveBeenCalledWith('new-id', { assertCurrent: expect.any(Function) })
    tradeApi.listMyErrandRiderInvites.mockResolvedValueOnce({ items: [invite('other-new-id', 'other-new-order')] })
    switchIdentity()
    releaseDeclineRefresh()
    await flushPromises()
    expect(wrapper.text()).not.toContain('NO-i1')
  })

  it('旧账号接单迟到完成时，不清除新账号正在执行的操作锁', async () => {
    let releaseOld!: (value: { orderId: string; state: string }) => void
    let releaseNew!: (value: { orderId: string; state: string }) => void
    tradeApi.acceptErrandOrder
      .mockReturnValueOnce(new Promise((resolve) => { releaseOld = resolve }))
      .mockReturnValueOnce(new Promise((resolve) => { releaseNew = resolve }))
    const wrapper = await mountPage()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    await flushPromises()

    tradeApi.listMyErrandRiderInvites.mockResolvedValueOnce({ items: [invite('new-id', 'new-order')] })
    switchIdentity()
    await flushPromises()
    await wrapper.find('.v2-ri__btn--primary')!.trigger('tap')
    await flushPromises()
    expect(tradeApi.acceptErrandOrder).toHaveBeenCalledTimes(2)

    releaseOld({ orderId: 'o1', state: 'ACCEPTED' })
    await flushPromises()
    await wrapper.find('.v2-ri__btn--ghost')!.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).not.toHaveBeenCalled()

    releaseNew({ orderId: 'new-order', state: 'ACCEPTED' })
    await flushPromises()
  })

  it('点"这次不接"调 decline，并把该条从待办移除；全部拒完进空态', async () => {
    const wrapper = await mountPage()
    const ghostButtons = wrapper.findAll('.v2-ri__btn--ghost')
    await ghostButtons[0]!.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).toHaveBeenCalledWith('i1', { assertCurrent: expect.any(Function) })
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(1)

    await wrapper.findAll('.v2-ri__btn--ghost')[0]!.trigger('tap')
    await flushPromises()
    expect(tradeApi.declineErrandRiderInvite).toHaveBeenLastCalledWith('i2', { assertCurrent: expect.any(Function) })
    expect(wrapper.findAll('.v2-ri__card')).toHaveLength(0)
  })
})
