import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  identity: 0,
  params: {} as { campaignKey?: string },
  onIdentity: undefined as (() => void) | undefined,
  onShow: undefined as (() => void) | undefined,
  navigateTo: vi.fn(() => Promise.resolve()),
  redirectTo: vi.fn(() => Promise.resolve()),
  get: vi.fn(),
  list: vi.fn(),
  reminderState: vi.fn(),
  subscribe: vi.fn(),
  cancel: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: { navigateTo: mocks.navigateTo, redirectTo: mocks.redirectTo },
  useRouter: () => ({ params: mocks.params }),
  useDidShow: (handler: () => void) => { mocks.onShow = handler },
  usePullDownRefresh: vi.fn(),
  useShareAppMessage: vi.fn(),
}))

vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => mocks.identity,
  onTokensLifecycle: (handler: () => void) => { mocks.onIdentity = handler; return () => { mocks.onIdentity = undefined } },
  V2ApiError: class extends Error { constructor(readonly httpStatus: number) { super('Request failed') } },
}))
vi.mock('../../services/api/secondhand-campaigns', () => ({
  getSecondhandCampaign: mocks.get,
  listSubscribableSecondhandCampaigns: mocks.list,
  getSecondhandCampaignReminderState: mocks.reminderState,
  subscribeSecondhandCampaign: mocks.subscribe,
  cancelSecondhandCampaignSubscription: mocks.cancel,
}))
vi.mock('../../services/api/content', () => ({ getMediaDownloadUrls: vi.fn(async () => ({ urls: {}, rejected: [] })) }))

const active = {
  campaign: { key: 'dorm-sale', title: '毕业搬宿舍', position: 'MARKET_HOME',
    startsAt: '2026-12-05T00:00:00Z', endsAt: '2026-12-06T00:00:00Z' },
  items: [{ listingId: 'first', title: '台灯', priceAmountMinor: 1500, currency: 'CNY' },
    { listingId: 'second', title: '衣架', priceAmountMinor: 0, currency: 'CNY' }],
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.identity = 0
  mocks.params = { campaignKey: 'dorm-sale' }
  mocks.get.mockReset().mockResolvedValue(active)
  mocks.list.mockReset().mockResolvedValue([active.campaign])
  mocks.reminderState.mockReset().mockResolvedValue({ subscribed: false, canSubscribe: true,
    startsAt: active.campaign.startsAt, endsAt: active.campaign.endsAt })
  mocks.subscribe.mockReset().mockResolvedValue({ subscribed: true, canSubscribe: false,
    startsAt: active.campaign.startsAt, endsAt: active.campaign.endsAt })
  mocks.cancel.mockReset().mockResolvedValue({ subscribed: false, canSubscribe: true,
    startsAt: active.campaign.startsAt, endsAt: active.campaign.endsAt })
})

async function openPage() {
  const page = (await import('./index.vue')).default
  const wrapper = mount(page, { global: { config: { warnHandler: () => undefined } } })
  mocks.onShow?.()
  await flushPromises()
  return wrapper
}

describe('校园专题页', () => {
  it('可订阅和取消专题开始提醒', async () => {
    const wrapper = await openPage()
    const button = wrapper.get('[data-test="campaign-reminder"]')
    expect(button.text()).toContain('订阅开售提醒')
    await button.trigger('tap')
    await flushPromises()
    expect(mocks.subscribe).toHaveBeenCalledWith('dorm-sale')
    expect(wrapper.get('[data-test="campaign-reminder"]').text()).toContain('取消开售提醒')
    await wrapper.get('[data-test="campaign-reminder"]').trigger('tap')
    await flushPromises()
    expect(mocks.cancel).toHaveBeenCalledWith('dorm-sale')
    wrapper.unmount()
  })

  it('预告没有精选商品时仍可订阅开场提醒', async () => {
    mocks.get.mockResolvedValueOnce({ campaign: active.campaign, items: [] })
    const wrapper = await openPage()
    expect(wrapper.findAll('.campaign-page__item')).toHaveLength(0)
    await wrapper.get('[data-test="campaign-reminder"]').trigger('tap')
    await flushPromises()
    expect(mocks.subscribe).toHaveBeenCalledWith('dorm-sale')
    expect(wrapper.get('[data-test="campaign-reminder"]').text()).toContain('取消开售提醒')
    wrapper.unmount()
  })

  it('按给定顺序显示精选，并进入普通商品详情', async () => {
    const wrapper = await openPage()
    const cards = wrapper.findAll('.campaign-page__item')
    expect(cards.map(row => row.find('.campaign-page__name').text())).toEqual(['台灯', '衣架'])
    expect(cards[1]?.text()).toContain('免费赠送')
    await cards[0]?.trigger('tap')
    expect(mocks.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?listingId=first' })
    wrapper.unmount()
  })

  it('旧分享撤展后可返回市集', async () => {
    const { V2ApiError } = await import('../../services/api/client')
    const ended = Object.setPrototypeOf(Object.assign(new Error('gone'), { httpStatus: 404 }), V2ApiError.prototype)
    mocks.get.mockRejectedValue(ended)
    const wrapper = await openPage()
    expect(wrapper.text()).toContain('专题当前未展出')
    await wrapper.find('.campaign-page__market').trigger('tap')
    expect(mocks.redirectTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?tab=DISCOVER' })
    wrapper.unmount()
  })

  it('切校后丢弃旧学校在途请求', async () => {
    let resumeOld!: (value: typeof active) => void
    mocks.get.mockImplementationOnce(() => new Promise(resolve => { resumeOld = resolve }))
      .mockResolvedValueOnce({ campaign: { ...active.campaign, title: '新校专题' }, items: [] })
    const wrapper = await openPage()
    mocks.identity++
    mocks.onIdentity?.()
    await flushPromises()
    resumeOld(active)
    await flushPromises()
    expect(wrapper.text()).toContain('新校专题')
    expect(wrapper.text()).not.toContain('台灯')
    wrapper.unmount()
  })
})
