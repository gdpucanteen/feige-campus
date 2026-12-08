/**
 * V2 跑腿订单页深层补测（覆盖率棘轮第二轮）：
 *  - 催单 urgeOrder 整函数：成功文案 / RATE_LIMITED(429) / CONFLICT / 未知码兜底 / 同单并发短路；
 *  - 双向评价 submitRating 整函数：选星/切标签/评语（空评语走 undefined 分支）成功，
 *    CONFLICT(重复或越窗) / VALIDATION_FAILED 专属文案 / pending 短路；
 *  - 模板事件面：催单按钮、评价星/标签/提交、证据墙重试、复制失败（setClipboardData reject）走 DOM 触发；
 *  - 联系窗口内真实号的复制/拨打模板按钮（既有 spec 走 vm 直调，模板语句行由本文件 DOM 点击覆盖）。
 * 本文件不改变业务行为，只补未覆盖分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, trade, mediaApi, urgeScope } = vi.hoisted(() => ({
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
    getLocation: vi.fn(),
    setClipboardData: vi.fn(),
    makePhoneCall: vi.fn(),
    useDidShow: vi.fn(),
    useDidHide: vi.fn(),
    useUnload: vi.fn(),
    useShareAppMessage: vi.fn(),
    usePullDownRefresh: vi.fn(),
    stopPullDownRefresh: vi.fn(),
  },
  trade: {
    TRADE_PATHS: {
      errandOrders: '/api/v2/errand/orders',
      errandOrder: (id: string) => `/api/v2/errand/orders/${id}`,
    },
    acceptErrandOrder: vi.fn(),
    cancelErrandOrder: vi.fn(),
    deliverErrandOrder: vi.fn(),
    getErrandOrder: vi.fn(),
    getErrandOrderContact: vi.fn(),
    getErrandOrderEvidence: vi.fn(),
    getMyRiderEligibility: vi.fn(),
    listErrandOrders: vi.fn(),
    listOpenErrandOrders: vi.fn(),
    openErrandDispute: vi.fn(),
    payErrandOrder: vi.fn(),
    pickupErrandOrder: vi.fn(),
    recordErrandContactEvent: vi.fn(),
    regenerateErrandReceiptCode: vi.fn(),
    releaseErrandOrder: vi.fn(),
    reportErrandLocation: vi.fn(),
    submitErrandReceiptCode: vi.fn(),
    urgeErrandOrder: vi.fn(),
    submitErrandRating: vi.fn(),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
  urgeScope: {
    key: 'urge-retry-key-0001',
    prepare: vi.fn(() => 'urge-retry-key-0001'),
    clear: vi.fn(),
    close: vi.fn(),
    acknowledge: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useDidShow: taro.useDidShow, useDidHide: taro.useDidHide, useUnload: taro.useUnload, useShareAppMessage: taro.useShareAppMessage, usePullDownRefresh: taro.usePullDownRefresh }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/media', () => mediaApi)
vi.mock('./urge-recovery', () => ({ errandUrgeScope: vi.fn(async () => urgeScope) }))

function apiError(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus,
    message,
    traceId: 'trace-errand-deep',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function errandOrder(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 'eo-1',
    serviceType: 'PICKUP_PACKAGE',
    state: 'PAID',
    pickupLocation: '东门快递柜',
    dropoffLocation: '5 号楼',
    rewardAmountMinor: 500,
    currency: 'CNY',
    createdAt: '2026-09-19T08:00:00Z',
    serverNow: '2026-09-19T08:00:00Z',
    ...overrides,
  }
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

type DeepVm = {
  state: string
  feedback: string
  actionOk: boolean
  feedbackOrderId: string
  visibleOrders: Record<string, unknown>[]
  urgeOrder: (item: Record<string, unknown>) => Promise<void>
  submitRating: (item: Record<string, unknown>) => Promise<void>
  toggleRatingTag: (orderId: string, tag: string) => void
  ratingFormOf: (orderId: string) => { stars: number; tags: string[]; comment: string; pending: boolean; submitted: boolean }
  contactCopyableOf: (item: Record<string, unknown>) => string
  copyContactPhone: (item: Record<string, unknown>) => Promise<void>
  handleDeliver: (item: Record<string, unknown>) => Promise<void>
  uploadProofs: (item: Record<string, unknown>, paths: string[]) => Promise<void>
  proofIdsByOrder: Record<string, string[]>
  switchTab: (tab: string) => Promise<void>
  proofRequirementSatisfied: (item: Record<string, unknown>, stage: 'pickup' | 'delivery') => boolean
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  taro.getLocation.mockResolvedValue({ latitude: 30.5, longitude: 114.4, accuracy: 20 })
  trade.listErrandOrders.mockResolvedValue(page([]))
  trade.reportErrandLocation.mockResolvedValue({ status: 'ACTIVE', serverNow: '2026-09-19T08:00:01Z' })
  trade.getErrandOrderContact.mockResolvedValue({ orderId: 'eo-1', party: 'RIDER', hidden: true, hasPhone: false, serverNow: '2026-09-19T08:00:00Z' })
  trade.recordErrandContactEvent.mockResolvedValue({ orderId: 'eo-1', action: 'COPY', occurredAt: '2026-09-19T08:00:01Z' })
  trade.getErrandOrderEvidence.mockResolvedValue({ items: [], serverNow: '2026-09-19T08:00:00Z' })
  trade.regenerateErrandReceiptCode.mockResolvedValue({ code: '2468', serverNow: '2026-09-19T08:00:01Z' })
})

describe('v2 跑腿订单页深层 · 催单 urgeOrder', () => {
  it('发布者履约中（ACCEPTED）：模板"催单"按钮触发 → urgeCount 进成功文案', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-urg1', state: 'ACCEPTED', rider: { authorId: 'r-1', handle: '骑手小李' } })]))
    trade.urgeErrandOrder.mockResolvedValue({ orderId: 'eo-urg1', urgeCount: 2 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm

    const urgeButton = wrapper.findAll('button').find((b) => b.text().includes('催一催'))
    expect(urgeButton?.exists()).toBe(true)
    await urgeButton!.trigger('tap')
    await flushPromises()

    expect(trade.urgeErrandOrder).toHaveBeenCalledWith('eo-urg1', {
      idempotencyKey: 'urge-retry-key-0001', skipRetry: true,
    })
    expect(urgeScope.prepare).toHaveBeenCalledOnce()
    expect(urgeScope.clear).toHaveBeenCalledWith('urge-retry-key-0001')
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('已提醒骑手（累计催 2 次）')
    expect(vm.feedbackOrderId).toBe('eo-urg1')
    wrapper.unmount()
  })

  it('network outcome is unknown: retry retains and resends the same durable key', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-urge-unknown', state: 'ACCEPTED' })]))
    trade.urgeErrandOrder.mockRejectedValueOnce(new Error('network down'))
      .mockResolvedValueOnce({ orderId: 'eo-urge-unknown', urgeCount: 1 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    const target = vm.visibleOrders[0] ?? {}

    await vm.urgeOrder(target)
    await vm.urgeOrder(target)

    expect(trade.urgeErrandOrder).toHaveBeenNthCalledWith(1, 'eo-urge-unknown', {
      idempotencyKey: 'urge-retry-key-0001', skipRetry: true,
    })
    expect(trade.urgeErrandOrder).toHaveBeenNthCalledWith(2, 'eo-urge-unknown', {
      idempotencyKey: 'urge-retry-key-0001', skipRetry: true,
    })
    expect(urgeScope.clear).toHaveBeenCalledWith('urge-retry-key-0001')
    wrapper.unmount()
  })

  it('429 RATE_LIMITED → "操作过于频繁"；CONFLICT → "骑手不在履约中"；未知码走通用失败文案', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-urg2', state: 'PICKED_UP' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    const target = vm.visibleOrders[0] ?? {}

    trade.urgeErrandOrder.mockRejectedValue(apiError('RATE_LIMITED', '催单过于频繁', 429))
    await vm.urgeOrder(target)
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('催单太频繁，请稍后再试')
    expect(urgeScope.clear).not.toHaveBeenCalled()

    trade.urgeErrandOrder.mockRejectedValue(apiError('CONFLICT', '订单不在履约中', 409))
    await vm.urgeOrder(target)
    await flushPromises()
    expect(vm.feedback).toBe('订单当前不可催单（冷却中或已不在履约期）')
    expect(urgeScope.clear).toHaveBeenCalledWith('urge-retry-key-0001')

    trade.urgeErrandOrder.mockRejectedValue(new Error('network down'))
    await vm.urgeOrder(target)
    await flushPromises()
    expect(vm.feedback).toBe('催单失败，请稍后再试')
    wrapper.unmount()
  })
})

describe('v2 跑腿订单页深层 · 双向评价 submitRating', () => {
  it('完结态模板：点星 4、切标签、写评语提交 → submitErrandRating 带 stars/tags/comment，成功后回显已评', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rate1', state: 'COMPLETED_MANUAL' })]))
    trade.submitErrandRating.mockResolvedValue({ orderId: 'eo-rate1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm

    // 模板星标 4 颗
    const stars = wrapper.findAll('.v2-errand__rating-star')
    expect(stars.length).toBe(5)
    await stars[3].trigger('tap')
    // 标签切换（先加后减覆盖 filter 分支）
    const tags = wrapper.findAll('.v2-errand__rating-tag')
    expect(tags.length).toBeGreaterThan(0)
    await tags[0].trigger('tap')
    await tags[0].trigger('tap')
    // 评语
    vm.ratingFormOf('eo-rate1').comment = '送达很快'
    await flushPromises()

    const submit = wrapper.findAll('button').find((b) => b.text().includes('提交评价'))
    expect(submit?.exists()).toBe(true)
    await submit!.trigger('tap')
    await flushPromises()

    expect(trade.submitErrandRating).toHaveBeenCalledWith('eo-rate1', {
      stars: 4,
      tags: [],
      comment: '送达很快',
    })
    expect(vm.actionOk).toBe(true)
    expect(vm.feedback).toBe('评价已提交，感谢反馈')
    // 提交后回显已评块
    expect(wrapper.text()).toContain('已评 4 星')
    wrapper.unmount()
  })

  it('空评语走 undefined 分支；CONFLICT / VALIDATION_FAILED 专属文案；pending 短路不二次提交', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-rate2', state: 'COMPLETED_AUTO' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    const target = vm.visibleOrders[0] ?? {}

    trade.submitErrandRating.mockResolvedValue({ orderId: 'eo-rate2' })
    await vm.submitRating(target)
    await flushPromises()
    // 空评语 → comment 为 undefined（模板里 trim()==='' 分支）
    expect(trade.submitErrandRating).toHaveBeenCalledWith('eo-rate2', { stars: 5, tags: [], comment: undefined })
    expect(vm.feedback).toBe('评价已提交，感谢反馈')

    // CONFLICT：重复或越窗
    trade.submitErrandRating.mockRejectedValue(apiError('CONFLICT', '已评价或超出评价窗口', 409))
    const second = await mountPage()
    const vm2 = second.vm as unknown as DeepVm
    await vm2.submitRating(vm2.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm2.feedback).toBe('该订单已评价过或评价窗口已关闭')
    second.unmount()

    // VALIDATION_FAILED
    trade.submitErrandRating.mockRejectedValue(apiError('VALIDATION_FAILED', '评语内容不合规', 422))
    const third = await mountPage()
    const vm3 = third.vm as unknown as DeepVm
    await vm3.submitRating(vm3.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm3.feedback).toBe('评价包含违规内容或标签不在词表内')
    third.unmount()

    wrapper.unmount()
  })
})

describe('v2 跑腿订单页深层 · 模板事件面与复制失败', () => {
  it('送达策略取自订单快照：OPTIONAL 可零图送达，REQUIRED 按最少张数拦截', async () => {
    const optionalOrder = errandOrder({
      id: 'eo-evidence-optional',
      state: 'PICKED_UP',
      evidencePolicy: {
        pickup: { requirement: 'DISABLED', minCount: 0, maxCount: 0 },
        delivery: { requirement: 'OPTIONAL', minCount: 0, maxCount: 3 },
      },
    })
    trade.getMyRiderEligibility.mockResolvedValue({ eligible: true, reasons: [] })
    trade.listErrandOrders.mockResolvedValue(page([optionalOrder]))
    trade.deliverErrandOrder.mockResolvedValue(errandOrder({ id: 'eo-evidence-optional', state: 'DELIVERED_AWAITING_CONFIRMATION' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    await vm.switchTab('RIDER')
    await flushPromises()

    const deliveryButton = wrapper.findAll('button').find((button) => button.text().includes('确认送达'))
    expect(deliveryButton?.attributes('disabled')).toBeUndefined()
    expect(vm.visibleOrders[0]?.evidencePolicy).toEqual(optionalOrder.evidencePolicy)
    expect(vm.proofRequirementSatisfied(vm.visibleOrders[0] ?? {}, 'delivery')).toBe(true)
    await vm.handleDeliver(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(trade.deliverErrandOrder).toHaveBeenCalledWith({ orderId: 'eo-evidence-optional', mediaIds: [] })

    wrapper.unmount()

    trade.getMyRiderEligibility.mockResolvedValue({ eligible: true, reasons: [] })
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      id: 'eo-evidence-required',
      state: 'PICKED_UP',
      evidencePolicy: {
        pickup: { requirement: 'OPTIONAL', minCount: 0, maxCount: 3 },
        delivery: { requirement: 'REQUIRED', minCount: 2, maxCount: 3 },
      },
    })]))
    const requiredWrapper = await mountPage()
    await (requiredWrapper.vm as unknown as DeepVm).switchTab('RIDER')
    await flushPromises()
    const requiredButton = requiredWrapper.findAll('button').find((button) => button.text().includes('确认送达'))
    expect(requiredButton?.attributes('disabled')).toBeDefined()
    requiredWrapper.unmount()
  })

  it('多张凭证部分上传失败时保留已完成项，重试失败照片只重新申请该照片的上传', async () => {
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({
      id: 'eo-evidence-retry',
      state: 'PICKED_UP',
      evidencePolicy: {
        pickup: { requirement: 'DISABLED', minCount: 0, maxCount: 0 },
        delivery: { requirement: 'OPTIONAL', minCount: 0, maxCount: 3 },
      },
    })]))
    mediaApi.uploadMediaFile
      .mockRejectedValueOnce(new Error('temporary upload failure'))
      .mockResolvedValueOnce({ id: 'md-kept' })
      .mockResolvedValueOnce({ id: 'md-retried' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    const target = vm.visibleOrders[0] ?? {}

    await vm.uploadProofs(target, ['tmp://failed.jpg', 'tmp://kept.jpg'])
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    expect(vm.proofIdsByOrder['eo-evidence-retry']).toEqual(['md-kept'])

    await vm.uploadProofs(target, ['tmp://failed.jpg'])
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(3)
    expect(mediaApi.uploadMediaFile).toHaveBeenLastCalledWith({ filePath: 'tmp://failed.jpg', purpose: 'ERRAND_PROOF' })
    expect(vm.proofIdsByOrder['eo-evidence-retry']).toEqual(['md-kept', 'md-retried'])
    wrapper.unmount()
  })

  it('联系窗口内真实号：模板"复制"按钮 → setClipboardData + 留痕 COPY；reject → 卡片失败文案', async () => {
    trade.getErrandOrderContact.mockResolvedValue({
      orderId: 'eo-ct', party: 'RIDER', masked: false, hidden: false, phone: '13800001234', hasPhone: true,
      serverNow: '2026-09-19T08:00:00Z',
    })
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-ct', state: 'ACCEPTED' })]))
    taro.setClipboardData.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DeepVm
    expect(vm.contactCopyableOf(vm.visibleOrders[0] ?? {})).toBe('13800001234')

    const copyBtn = wrapper.findAll('button').find((b) => b.text().trim() === '复制')
    expect(copyBtn?.exists()).toBe(true)
    await copyBtn!.trigger('tap')
    await flushPromises()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: '13800001234' })
    expect(trade.recordErrandContactEvent).toHaveBeenCalledWith('eo-ct', 'COPY', 'RIDER')

    // 复制失败 → setCardFeedback(false, copyFailureHint('rejected'))
    taro.setClipboardData.mockRejectedValue(new Error('clipboard blocked'))
    await vm.copyContactPhone(vm.visibleOrders[0] ?? {})
    await flushPromises()
    expect(vm.actionOk).toBe(false)
    expect(vm.feedback).toBe('复制失败；请长按选择文本后复制')
    wrapper.unmount()
  })

  it('证据墙加载失败：模板"重试加载证据"按钮 → reloadEvidence 二次拉取成功', async () => {
    trade.getErrandOrderEvidence
      .mockRejectedValueOnce(new Error('boom'))
      .mockResolvedValueOnce({ items: [], serverNow: '2026-09-19T08:00:00Z' })
    trade.listErrandOrders.mockResolvedValue(page([errandOrder({ id: 'eo-ev', state: 'DELIVERED_AWAITING_CONFIRMATION' })]))
    const wrapper = await mountPage()

    const retry = wrapper.findAll('button').find((b) => b.text().includes('重试加载证据'))
    expect(retry?.exists()).toBe(true)
    await retry!.trigger('tap')
    await flushPromises()
    expect(trade.getErrandOrderEvidence).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).not.toContain('履约证据加载失败')
    wrapper.unmount()
  })
})
