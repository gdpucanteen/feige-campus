/**
 * V2 跑腿订单页用例：列表模式（我发布的/我接的）、骑手资格闸门、真实送达凭证上传、
 * 订单动作状态机（接单/取件/送达/完成/取消）与 ?id= 详情定位。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, trade, mediaApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    chooseMedia: vi.fn(),
  },
  trade: {
    TRADE_PATHS: { errandOrders: '/api/v2/errand/orders' },
    acceptErrandOrder: vi.fn(),
    cancelErrandOrder: vi.fn(),
    completeErrandOrder: vi.fn(),
    deliverErrandOrder: vi.fn(),
    getMyRiderEligibility: vi.fn(),
    listErrandOrders: vi.fn(),
    listOpenErrandOrders: vi.fn(),
    pickupErrandOrder: vi.fn(),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/media', () => mediaApi)

function apiError(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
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

function eligibility(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { eligible: true, evaluatedAt: '2026-09-19T08:00:00Z', ...overrides }
}

function page(items: Record<string, unknown>[], extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { items, nextCursor: null, hasMore: false, ...extra }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

type ErrandVm = {
  state: string
  errorText: string
  feedback: string
  actionOk: boolean
  view: string
  activeTab: string
  role: string
  order: Record<string, unknown> | null
  publisherOrders: Record<string, unknown>[]
  riderOrders: Record<string, unknown>[]
  openOrders: Record<string, unknown>[]
  visibleOrders: Record<string, unknown>[]
  showGate: boolean
  showCards: boolean
  squareMode: boolean
  squareFeedbackVisible: boolean
  riderGate: string
  riderGateReasons: string[]
  proofIdsByOrder: Record<string, string[]>
  pickupFormOf: (orderId: string) => { code: string }
  publisherCanCancel: (order: Record<string, unknown>) => boolean
  switchTab: (tab: string) => Promise<void>
  goRiderOnboarding: () => void
  handleAccept: (order: Record<string, unknown>) => Promise<void>
  handlePickup: (order: Record<string, unknown>) => Promise<void>
  handleDeliver: (order: Record<string, unknown>) => Promise<void>
  handleComplete: (order: Record<string, unknown>) => Promise<void>
  handleCancel: (order: Record<string, unknown>) => Promise<void>
  handleChooseProof: (order: Record<string, unknown>) => void
  uploadProofs: (order: Record<string, unknown>, filePaths: string[]) => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  trade.listErrandOrders.mockResolvedValue(page([]))
})

describe('v2 跑腿订单页 · 列表模式', () => {
  it('默认"我发布的"：无 ?id= 也加载列表（role=PUBLISHER），不再依赖 ?id=', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder()]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.view).toBe('list')
    expect(vm.activeTab).toBe('PUBLISHER')
    expect(vm.state).toBe('success')
    expect(vm.visibleOrders).toHaveLength(1)
    expect(trade.listErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ role: 'PUBLISHER', limit: 20 }))
    wrapper.unmount()
  })

  it('骑手 tab 未入驻（eligibility 404）→ 闸门卡片 + 去入驻，不拉"我接的"列表', async () => {
    trade.getMyRiderEligibility.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '未找到骑手档案', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('not-onboarded')
    expect(vm.showGate).toBe(true)
    expect(vm.visibleOrders).toHaveLength(0)
    expect(trade.listErrandOrders).not.toHaveBeenCalledWith(expect.objectContaining({ role: 'RIDER' }))

    vm.goRiderOnboarding()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/rider-onboarding/index' })
    wrapper.unmount()
  })

  it('骑手 tab 资格未通过 → 展示服务端原因；资格通过 → role=RIDER 拉单', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm

    trade.getMyRiderEligibility.mockResolvedValue(eligibility({ eligible: false, reasons: ['学生认证已过期'] }))
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('ineligible')
    expect(vm.riderGateReasons).toEqual(['学生认证已过期'])
    expect(trade.listErrandOrders).not.toHaveBeenCalledWith(expect.objectContaining({ role: 'RIDER' }))

    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r1', state: 'ACCEPTED' })]))
    await vm.switchTab('RIDER')
    await flushPromises()
    expect(vm.riderGate).toBe('ok')
    expect(vm.visibleOrders).toHaveLength(1)
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith(expect.objectContaining({ role: 'RIDER', limit: 20 }))
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 接单广场', () => {
  it('未入驻（eligibility 404）→ 广场同样停在闸门卡片，不拉 OPEN 池', async () => {
    trade.getMyRiderEligibility.mockRejectedValue(apiError('RESOURCE_NOT_FOUND', '未找到骑手档案', 404))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()
    expect(vm.activeTab).toBe('OPEN')
    expect(vm.riderGate).toBe('not-onboarded')
    expect(vm.showGate).toBe(true)
    expect(vm.squareMode).toBe(true)
    expect(vm.visibleOrders).toHaveLength(0)
    expect(trade.listOpenErrandOrders).not.toHaveBeenCalled()

    vm.goRiderOnboarding()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/rider-onboarding/index' })
    wrapper.unmount()
  })

  it('资格通过 → listOpenErrandOrders 拉本校 OPEN 池，广场单有"接单"按钮', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-1' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()
    expect(vm.riderGate).toBe('ok')
    expect(trade.listOpenErrandOrders).toHaveBeenCalledWith(expect.objectContaining({ limit: 20 }))
    expect(vm.visibleOrders).toHaveLength(1)
    expect(vm.showCards).toBe(true)
    // 广场单渲染"接单"按钮，不渲染发布者取消按钮
    expect(wrapper.find('.v2-errand__primary').exists()).toBe(true)
    expect(wrapper.text()).toContain('接单')
    wrapper.unmount()
  })

  it('广场接单成功 → 从广场移除 + 广场级反馈提示切到"我接的"', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-2' })]))
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-open-2', state: 'ACCEPTED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()

    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.acceptErrandOrder).toHaveBeenCalledWith('eo-open-2', expect.anything())
    expect(vm.openOrders).toHaveLength(0)
    expect(vm.squareFeedbackVisible).toBe(true)
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toContain('我接的')
    wrapper.unmount()
  })

  it('广场抢单撞 ERRAND_ALREADY_TAKEN → 专属文案且卡片保留（可刷新再看）', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listOpenErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-open-3' })]))
    trade.acceptErrandOrder.mockRejectedValue(apiError('ERRAND_ALREADY_TAKEN', '冲突'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('OPEN')
    await flushPromises()

    await vm.handleAccept(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('手慢了，该单已被其他骑手接走')
    expect(vm.openOrders).toHaveLength(1)
    expect(vm.squareFeedbackVisible).toBe(false)
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · 动作', () => {
  it('发布者取消需二次确认：取消弹窗不请求；确认后按契约 reason=PUBLISHER_CANCEL', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ state: 'PAID' })]))
    trade.cancelErrandOrder.mockResolvedValue(errandOrder({ state: 'CANCELLED' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.publisherCanCancel(vm.visibleOrders[0] ?? {})).toBe(true)

    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.handleCancel(vm.visibleOrders[0] ?? {})
    expect(trade.cancelErrandOrder).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.handleCancel(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.cancelErrandOrder).toHaveBeenCalledWith('eo-1', { reason: 'PUBLISHER_CANCEL' }, expect.anything())
    expect(vm.feedback).toBe('订单已取消')
    wrapper.unmount()
  })

  it('骑手接单撞 ERRAND_ALREADY_TAKEN → 专属文案；取件缺取件码被拦截', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r1', state: 'OPEN' })]))
    trade.acceptErrandOrder.mockRejectedValue(apiError('ERRAND_ALREADY_TAKEN', '冲突'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()

    const target = vm.visibleOrders[0] ?? {}
    await vm.handleAccept(target)
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('手慢了，该单已被其他骑手接走')
    expect(vm.state).toBe('success')

    await vm.handlePickup(target)
    expect(trade.pickupErrandOrder).not.toHaveBeenCalled()

    vm.pickupFormOf('eo-r1').code = '8899'
    trade.pickupErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-r1', state: 'PICKED_UP' }))
    await vm.handlePickup(target)
    await flushPromises()
    expect(trade.pickupErrandOrder).toHaveBeenCalledWith('eo-r1', { pickupCode: '8899' }, expect.anything())
    wrapper.unmount()
  })

  it('送达凭证必须真实上传：chooseMedia → uploadMediaFile(ERRAND_PROOF) → proofMediaIds；未上传不许送达', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r2', state: 'PICKED_UP' })]))
    mediaApi.uploadMediaFile
      .mockResolvedValueOnce({ id: 'md-1' })
      .mockResolvedValueOnce({ id: 'md-2' })
    trade.deliverErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-r2', state: 'DELIVERED', proofMediaIds: ['md-1', 'md-2'] }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()
    const target = vm.visibleOrders[0] ?? {}

    await vm.handleDeliver(target)
    expect(trade.deliverErrandOrder).not.toHaveBeenCalled()
    expect(vm.feedback).toBe('请先上传送达凭证')

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://p1.jpg' }, { tempFilePath: 'tmp://p2.png' }] })
    })
    vm.handleChooseProof(target)
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://p1.jpg', purpose: 'ERRAND_PROOF' })
    expect(vm.proofIdsByOrder['eo-r2']).toEqual(['md-1', 'md-2'])

    await vm.handleDeliver(target)
    await flushPromises()
    expect(trade.deliverErrandOrder).toHaveBeenCalledWith('eo-r2', { proofMediaIds: ['md-1', 'md-2'] }, expect.anything())
    expect(vm.feedback).toBe('送达已登记')
    // 送达成功后本地凭证暂存清空，不会把旧凭证带进下一单
    expect(vm.proofIdsByOrder['eo-r2']).toBeUndefined()
    wrapper.unmount()
  })

  it('凭证上传失败 → 如实报错，不得进入送达', async () => {
    trade.getMyRiderEligibility.mockResolvedValue(eligibility())
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-r3', state: 'PICKED_UP' })]))
    mediaApi.uploadMediaFile.mockRejectedValue(new Error('直传失败（HTTP 500），请重试'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    await vm.switchTab('RIDER')
    await flushPromises()

    await vm.uploadProofs(vm.visibleOrders[0] ?? {}, ['tmp://bad.jpg'])
    // 上传失败是普通 Error（非契约信封）→ errorTextOf 保守兜底，绝不能进入可送达状态
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('凭证上传失败，请重试')
    expect(vm.proofIdsByOrder['eo-r3']).toBeUndefined()

    await vm.handleDeliver(vm.visibleOrders[0] ?? {})
    expect(trade.deliverErrandOrder).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页 · ?id= 详情兼容', () => {
  it('订单定位：第一页未命中时按游标翻第二页，命中即 success；翻尽未命中 → empty', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-2', role: 'PUBLISHER' } } })
    trade.listErrandOrders
      .mockResolvedValueOnce(page([errandOrder({ id: 'eo-other' })], { nextCursor: 'cur-2', hasMore: true }))
      .mockResolvedValueOnce(page([errandOrder({ id: 'eo-2', state: 'ACCEPTED' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.state).toBe('success')
    expect(vm.view).toBe('detail')
    expect(vm.order?.id).toBe('eo-2')
    expect(vm.role).toBe('PUBLISHER')
    expect(trade.listErrandOrders).toHaveBeenLastCalledWith({ role: 'PUBLISHER', limit: 50, cursor: 'cur-2' })
    wrapper.unmount()

    trade.listErrandOrders.mockReset()
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-other' })]))
    const notFound = await mountPage()
    expect((notFound.vm as unknown as ErrandVm).state).toBe('empty')
    notFound.unmount()
  })

  it('骑手角色详情：接单成功 → 服务端状态回填', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'eo-1', role: 'RIDER' } } })
    trade.listErrandOrders.mockResolvedValue(page([errandOrder()]))
    trade.acceptErrandOrder.mockResolvedValue(errandOrder({ state: 'ACCEPTED', rider: { authorId: 'r-1', handle: '骑手' } }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ErrandVm
    expect(vm.role).toBe('RIDER')
    await vm.handleAccept(vm.order ?? {})
    await flushPromises()
    expect(vm.order?.state).toBe('ACCEPTED')
    expect(vm.feedback).toBe('接单成功')
    wrapper.unmount()
  })
})
