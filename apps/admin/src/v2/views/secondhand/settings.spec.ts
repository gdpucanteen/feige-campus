import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '../../../test/mount-helper'
import Settings from './settings.vue'
import { V2ApiError } from '../../api/client'


vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: { alert: vi.fn(), confirm: vi.fn() } }
})

vi.mock('../../api/admin', () => ({
  getSecondhandGlobalSettings: vi.fn(),
  listSecondhandCategories: vi.fn(),
  updateSecondhandGlobalSettings: vi.fn(),
  previewSecondhandChannelFee: vi.fn(),
  previewSecondhandSellerCount: vi.fn(),
  // V173 售后冻结：页面 reload 会顺带读一次 → 仍走真实的 saveHold 路径
  getSecondhandPayoutHoldSettings: vi.fn(),
  updateSecondhandPayoutHoldSettings: vi.fn(),
  getSecondhandOrderImageRetentionSettings: vi.fn(),
  updateSecondhandOrderImageRetentionSettings: vi.fn(),
  // V182 议价时限：页面 reload 会顺带读一次 → 仍走真实的 saveTiming 路径
  getSecondhandTradeTiming: vi.fn(),
  updateSecondhandTradeTiming: vi.fn(),
  // V183 交易节点时限：同上，走真实的 saveNodes 路径
  getSecondhandTradeNodes: vi.fn(),
  updateSecondhandTradeNodes: vi.fn(),
  getSecondhandLegacyNoticePolicy: vi.fn(),
  updateSecondhandLegacyNoticePolicy: vi.fn(),
  getErrandConfig: vi.fn(),
  getSecondhandErrandPricing: vi.fn(),
  saveSecondhandErrandPricing: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)
vi.mock('../../api/secondhandCampuses', () => ({
  getSecondhandCampuses: vi.fn(async () => ({ version: 0, campuses: [] })),
}))
vi.mock('../../api/secondhandCampaigns', () => ({ previewSecondhandCampaigns: vi.fn(), listCampaignListingCandidates: vi.fn() }))
const mockCampaignApi = vi.mocked(await import('../../api/secondhandCampaigns'), true)

const settingsView = {
  version: 2,
  currency: 'CNY',
  updatedAt: '2026-09-30T03:00:00Z',
  quota: { freeListingQuota: 4, freeUnlimited: false, membershipTriggerEnabled: true },
  membership: {
    plans: [
      { planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, currency: 'CNY', bonusQuota: 10,
        durationDays: 30 },
    ],
  },
  graduationSeason: {
    enabled: false, quota: 20, unlimited: false, title: '毕业季清仓', announcement: '公告',
  },
  imRetention: { retentionDays: 90, destroyEnabled: true },
  moderation: { reviewEnabled: false, photoReview: {
    defaults: { enabled: true, windowHours: 24, sampleLimit: 100 }, categoryOverrides: [],
  }, lowPriceReview: { defaults: { lowPriceEnabled: false, thresholdMinor: 1000, fullSetPhrases: [], currency: 'CNY' },
    categoryOverrides: [] } },
  operational: {
    restockNoticeEnabled: true,
    priceDropNoticeEnabled: true,
    supportResponseHours: 24,
    supportResolutionHours: 168,
    exclusiveOffersEnabled: false,
    searchAliases: { enabled: false, rules: [] },
    homeDisplay: { featuredCount: 0, sellerWindow: 20, sellerCap: 0, fillFeatured: false },
    buyerReservationLimit: 0,
    buyerCancellationCooldownMinutes: 0,
    freeGiftPolicy: { enabled: true, disabledCategories: [] },
    saleReminder: { enabled: false, firstAfterDays: 30, repeatEveryDays: 7, maxReminders: 3,
      graceDays: 7, expiryAction: 'REMIND_ONLY', categories: [] },
    creditRewards: { completedDelta: 2, arbitrationLossDelta: -10, ruleVersion: 1 },
    wantControls: { enabled: true, unlimited: true, dailyLimit: null, cooldownSeconds: 0 },
    reviewSla: { reviewSlaHours: null },
    publishBounds: {
      priceMinAmountMinor: 0, priceMaxAmountMinor: null, maxMedia: 9,
      maxWeightGrams: 1000000, maxCommentCodePoints: 500, maxRatingChars: 500,
      maxOfferMessageChars: 200,
    },
    sellerCountPolicy: { includeFullyRefunded: false, includePartiallyRefunded: true,
      includeFreeGifts: true },
  },
  expiryHandling: { overQuotaStrategy: 'KEEP_ALL', keepRecentN: 0 },
  feePolicy: { buyerServiceFeeBps: 250, sellerCommissionBps: 500, memberServiceFeeDiscountBps: 10000,
    memberCommissionDiscountBps: 2500, channelFeeRules: [{ channel: 'WECHAT', enabled: false, rateBps: 0,
      fixedCostMinor: 0, feeBasis: 'PRE_CHANNEL_CHARGE', buyerShareBps: 0, sellerShareBps: 0,
      platformShareBps: 10000, minimumPlatformMarginMinor: 0 }] },
  notificationTemplates: [],
}

async function mountPage() {
  const wrapper = mount(Settings, createGlobalConfig())
  await flushPromises()
  return wrapper
}

it('新订单图片保留策略默认永久保留，保存只更新学校策略版本', async () => {
  mockAdminApi.getSecondhandOrderImageRetentionSettings.mockResolvedValueOnce({
    retentionDays: 0, configured: false, revision: 0,
  } as never)
  const wrapper = await mountPage()
  expect(wrapper.vm.imageRetentionDays).toBe(0)
  wrapper.vm.imageRetentionDays = 3650
  wrapper.vm.imageRetentionReason = '设置订单图片保留期限'
  mockAdminApi.updateSecondhandOrderImageRetentionSettings.mockResolvedValueOnce({
    retentionDays: 3650, configured: true, revision: 1,
  } as never)

  await wrapper.vm.saveImageRetention()

  expect(mockAdminApi.updateSecondhandOrderImageRetentionSettings).toHaveBeenCalledWith({
    retentionDays: 3650, expectedRevision: 0, reason: '设置订单图片保留期限',
  })
  expect(wrapper.vm.imageRetentionRevision).toBe(1)
  wrapper.unmount()
})

it('按学校版本保存面交核验开关与适用品类', async () => {
  const wrapper = await mountPage()
  expect(wrapper.get('[data-test="handoff-policy-settings"]').exists()).toBe(true)
  expect(wrapper.vm.form.handoffPolicy).toEqual({ enabled: false, categoryCodes: [] })
  const handoffPolicy = { enabled: true, categoryCodes: ['BOOKS'] }
  wrapper.vm.form.handoffPolicy = handoffPolicy
  wrapper.vm.reason = '启用教材面交核验'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView, version: 3,
    handoffPolicy,
  } as never)

  await wrapper.vm.save()

  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, handoffPolicy,
  }))
  expect(wrapper.vm.form.handoffPolicy).toEqual(handoffPolicy)
  wrapper.unmount()
})

it('校园专题按运营调整后的精选顺序预览并随学校设置保存', async () => {
  const campusId = '0197a000-0000-7000-8000-000000000020'
  const campusApi = vi.mocked(await import('../../api/secondhandCampuses'))
  campusApi.getSecondhandCampuses.mockResolvedValueOnce({
    version: 1, campuses: [{ id: campusId, name: '东校区', enabled: true }],
  })
  const campaigns = [{ key: 'dorm-sale', title: '毕业搬宿舍', position: 'MARKET_HOME', enabled: true,
    startsAt: '2026-12-05T12:00:00Z', endsAt: '2026-12-05T23:00:00Z',
    categoryCodes: ['BOOKS'], itemKind: 'ALL', campusId,
    listingIds: ['0197a000-0000-7000-8000-000000000001', '0197a000-0000-7000-8000-000000000002'],
    subsidy: { currency: 'CNY', enabled: true, totalBudgetMinor: 50000, discountType: 'FIXED', discountValue: 300,
      perOrderCapMinor: 300, perBuyerCapMinor: 1000 },
  }] as const
  mockAdminApi.getSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView, campaigns,
    confirmedPlatformRevenueAvailableMinor: 75000,
    campaignSubsidyBudgets: [{ campaignKey: 'dorm-sale', currency: 'CNY', allocatedMinor: 50000, availableMinor: 42000,
      reservedMinor: 3000, redeemedMinor: 3000, disbursedMinor: 1000, pendingRestorationMinor: 1000 }],
  } as never)
  mockCampaignApi.previewSecondhandCampaigns.mockResolvedValueOnce([{ campaign: campaigns[0], items: [{
    listingId: campaigns[0].listingIds[1], title: '课本第二版', priceAmountMinor: 1500, currency: 'CNY',
  }] }])
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  const wrapper = mount(Settings, createGlobalConfig({ stubs: { ElButton: defineComponent({
    emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>',
  }) } }))
  await flushPromises()
  const settings = wrapper.get('[data-test="campus-campaign-settings"]')
  expect(settings.find('[data-test="subsidy-budget-summary"]').exists()).toBe(true)
  await settings.findAll('[data-test="campaign-move-up"]')[1]!.trigger('click')
  await settings.get('[data-test="preview-campaigns"]').trigger('click')
  await flushPromises()

  const listingIds = [...campaigns[0].listingIds].reverse()
  expect(mockCampaignApi.previewSecondhandCampaigns).toHaveBeenCalledWith({ at: expect.any(String),
    campaigns: [expect.objectContaining({ listingIds, campusId })] })
  expect(settings.text()).toContain('课本第二版')
  expect(settings.findAll('[data-test="campaign-excluded"]')).toHaveLength(1)

  const inStock = { id: '0197a000-0000-7000-8000-000000000003', title: '教材练习册', stockRemaining: 1 }
  const soldOut = { id: '0197a000-0000-7000-8000-000000000004', title: '库存已清空', stockRemaining: 0 }
  mockCampaignApi.listCampaignListingCandidates.mockResolvedValueOnce({ items: [inStock, soldOut],
    nextCursor: null, hasMore: false } as never)
  await settings.get('[data-test="open-campaign-picker"]').trigger('click')
  await flushPromises()
  expect(mockCampaignApi.listCampaignListingCandidates).toHaveBeenCalledWith({ cursor: undefined, keyword: undefined, campusId, limit: 20 })
  expect(settings.findAll('[data-test="add-campaign-listing"]')).toHaveLength(1)
  await settings.get('[data-test="add-campaign-listing"]').trigger('click')
  listingIds.push(inStock.id)

  wrapper.vm.reason = '校园专题测试保存'
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView, version: 3,
    campaigns: [{ ...campaigns[0], listingIds }] } as never)
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, campaigns: [expect.objectContaining({ listingIds, campusId,
      subsidy: expect.objectContaining({ enabled: true, totalBudgetMinor: 50000, discountValue: 300 }),
    })],
  }))
  wrapper.unmount()
})

it('校园专题补贴配置无效时提示运营人员并保留输入，不提交设置', async () => {
  const { ElMessageBox } = await import('element-plus')
  const wrapper = await mountPage()
  wrapper.vm.form.campaigns = [{
    key: 'dorm-sale', title: '毕业搬宿舍', position: 'MARKET_HOME', enabled: true,
    startsAt: '2026-12-05T12:00:00Z', endsAt: '2026-12-05T23:00:00Z',
    categoryCodes: [], itemKind: 'ALL', listingIds: [],
    subsidy: { currency: 'CNY', enabled: true, totalBudgetMinor: 10000, discountType: 'PERCENT_BPS',
      discountValue: 10001, perOrderCapMinor: 2000, perBuyerCapMinor: 3000 },
  }]
  wrapper.vm.reason = '设置毕业季补贴'

  await wrapper.vm.save()

  expect(ElMessageBox.alert).toHaveBeenCalledWith(
    expect.stringContaining('专题补贴金额或折扣配置无效'),
    expect.stringContaining('专题补贴配置无效'),
  )
  expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
  expect(wrapper.vm.form.campaigns[0]?.subsidy?.discountValue).toBe(10001)
  expect(wrapper.vm.reason).toBe('设置毕业季补贴')
  wrapper.unmount()
})

it('专题补贴设置保存失败时保留折扣草稿、理由和当前版本', async () => {
  const { ElMessageBox } = await import('element-plus')
  const wrapper = await mountPage()
  wrapper.vm.form.campaigns = [{
    key: 'dorm-sale', title: '毕业搬宿舍', position: 'MARKET_HOME', enabled: true,
    startsAt: '2026-12-05T12:00:00Z', endsAt: '2026-12-05T23:00:00Z',
    categoryCodes: [], itemKind: 'ALL', listingIds: [],
    subsidy: { currency: 'CNY', enabled: true, totalBudgetMinor: 10000, discountType: 'FIXED',
      discountValue: 500, perOrderCapMinor: 600, perBuyerCapMinor: 2000 },
  }]
  wrapper.vm.reason = '设置毕业季补贴'
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockRejectedValueOnce(new Error('预算调整冲突'))

  await wrapper.vm.save()

  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    campaigns: [expect.objectContaining({ subsidy: expect.objectContaining({ discountValue: 500 }) })],
  }))
  expect(wrapper.vm.form.campaigns[0]?.subsidy?.discountValue).toBe(500)
  expect(wrapper.vm.form.campaigns[0]?.subsidy?.perOrderCapMinor).toBe(600)
  expect(wrapper.vm.version).toBe(2)
  expect(wrapper.vm.reason).toBe('设置毕业季补贴')
  wrapper.unmount()
})

it('保存本校首页精选数量、卖家曝光上限和补位方式', async () => {
  const wrapper = await mountPage()
  expect(wrapper.get('[data-test="home-display-settings"]').exists()).toBe(true)
  const homeDisplay = { featuredCount: 4, sellerWindow: 12, sellerCap: 2, fillFeatured: true }
  Object.assign(wrapper.vm.form.operational.homeDisplay, homeDisplay)
  wrapper.vm.reason = '设置首页精选和卖家曝光'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView, version: 3,
    operational: { ...settingsView.operational, homeDisplay },
  } as never)

  await wrapper.vm.save()

  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ homeDisplay }),
  }))
  expect(wrapper.vm.form.operational.homeDisplay).toEqual(homeDisplay)
  wrapper.unmount()
})

it('校级降价提醒总开关保存、回显并覆盖旧请求缺失值', async () => {
  const wrapper = await mountPage()
  expect(wrapper.vm.form.operational.priceDropNoticeEnabled).toBe(true)
  expect(wrapper.get('[data-test="price-drop-notice-enabled"]').exists()).toBe(true)
  wrapper.vm.form.operational.priceDropNoticeEnabled = false
  wrapper.vm.reason = '暂停本校降价订阅提醒'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({
    ...settingsView, version: 3, operational: { ...settingsView.operational, priceDropNoticeEnabled: false },
  } as never)

  await wrapper.vm.save()

  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ priceDropNoticeEnabled: false }),
  }))
  expect(wrapper.vm.form.operational.priceDropNoticeEnabled).toBe(false)
  wrapper.unmount()
})

it('校级可选提醒默认即时触达，保存跨午夜窗口后回显', async () => {
  const wrapper = await mountPage()
  expect(wrapper.vm.form.operational.marketingQuietHours).toEqual({
    enabled: false, startsAt: '22:00', endsAt: '08:00',
  })
  const marketingQuietHours = { enabled: true, startsAt: '23:30', endsAt: '07:00' }
  wrapper.vm.form.operational.marketingQuietHours = marketingQuietHours
  wrapper.vm.reason = '配置学校营销通知时段'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValueOnce(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({
    ...settingsView, version: 3, operational: { ...settingsView.operational, marketingQuietHours },
  } as never)
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ marketingQuietHours }),
  }))
  expect(wrapper.vm.form.operational.marketingQuietHours).toEqual(marketingQuietHours)
  wrapper.unmount()
})

it('保存本校商品搜索词表并回显失效时间', async () => {
  const wrapper = await mountPage()
  expect(wrapper.get('[data-test="search-alias-settings"]').exists()).toBe(true)
  const searchAliases = {
    enabled: true,
    rules: [{ alias: '线代', kind: 'TITLE' as const, value: '线性代数', expiresAt: '2099-01-01T00:00:00Z' }],
  }
  Object.assign(wrapper.vm.form.operational.searchAliases, searchAliases)
  wrapper.vm.reason = '学期初更新教材简称'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView, version: 3,
    operational: { ...settingsView.operational, searchAliases },
  } as never)

  await wrapper.vm.save()

  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ searchAliases }),
  }))
  expect(wrapper.vm.form.operational.searchAliases).toEqual(searchAliases)
  wrapper.unmount()
})

it('按学校保存首次提醒、提醒间隔和次数上限', async () => {
  const defaults = settingsView.operational.saleReminder
  mockAdminApi.getSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView,
    operational: { ...settingsView.operational, saleReminder: undefined },
  } as never)
  const wrapper = await mountPage()
  expect(wrapper.vm.form.operational.saleReminder).toEqual(defaults)
  expect(wrapper.find('[data-test="sale-reminder-settings"]').exists()).toBe(true)
  const selected = { enabled: true, firstAfterDays: 14, repeatEveryDays: 4, maxReminders: 2 }
  Object.assign(wrapper.vm.form.operational.saleReminder, selected)
  wrapper.vm.reason = '启用校园商品在售提醒'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ saleReminder: expect.objectContaining(selected) }),
  }))
  wrapper.unmount()
})

it('保存赠送总开关和停用类目，后端回显已保存版本', async () => {
  mockAdminApi.getSecondhandGlobalSettings.mockResolvedValueOnce({ ...settingsView,
    operational: { ...settingsView.operational, freeGiftPolicy: undefined },
  } as never)
  const wrapper = await mountPage()
  const freeGiftPolicy = { enabled: false, disabledCategories: ['BOOKS'] }
  expect(wrapper.find('[data-test="free-gift-policy-settings"]').exists()).toBe(true)
  expect(wrapper.vm.form.operational.freeGiftPolicy).toEqual({ enabled: true, disabledCategories: [] })
  Object.assign(wrapper.vm.form.operational.freeGiftPolicy, freeGiftPolicy)
  wrapper.vm.form.operational.buyerReservationLimit = 2
  wrapper.vm.form.operational.buyerCancellationCooldownMinutes = 15
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3,
    operational: { ...settingsView.operational, freeGiftPolicy, buyerReservationLimit: 2, buyerCancellationCooldownMinutes: 15 },
  } as never)
  wrapper.vm.reason = '暂停本校免费赠送'
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({
      freeGiftPolicy, buyerReservationLimit: 2, buyerCancellationCooldownMinutes: 15,
    }),
  }))
  expect(wrapper.vm.form.operational.freeGiftPolicy).toEqual(freeGiftPolicy)
  expect(wrapper.vm.form.operational.buyerReservationLimit).toBe(2)
  expect(wrapper.vm.form.operational.buyerCancellationCooldownMinutes).toBe(15)
  wrapper.unmount()
})

it('独占议价默认关闭，学校管理员可保存开启状态', async () => {
  const wrapper = await mountPage()
  expect(wrapper.get('[data-test="exclusive-offers-enabled"]').exists()).toBe(true)
  expect(wrapper.vm.form.operational.exclusiveOffersEnabled).toBe(false)
  wrapper.vm.form.operational.exclusiveOffersEnabled = true
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3,
    operational: { ...settingsView.operational, exclusiveOffersEnabled: true },
  } as never)
  wrapper.vm.reason = '启用议价独占购买'
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    expectedVersion: 2, operational: expect.objectContaining({ exclusiveOffersEnabled: true }),
  }))
  expect(wrapper.vm.form.operational.exclusiveOffersEnabled).toBe(true)
  wrapper.unmount()
})

it('保存学校宽限期、到期动作和类目独立规则', async () => {
  const wrapper = await mountPage()
  expect(wrapper.find('[data-test="sale-expiry-settings"]').exists()).toBe(true)
  const rule = wrapper.vm.form.operational.saleReminder
  Object.assign(rule, { enabled: true, graceDays: 5, expiryAction: 'HIDE', categories: [{
    category: 'BOOKS', rule: { enabled: true, firstAfterDays: 7, repeatEveryDays: 2, maxReminders: 2,
      graceDays: 3, expiryAction: 'REMIND_ONLY' },
  }] })
  wrapper.vm.reason = '为教材设置独立在售周期'
  const { ElMessageBox } = await import('element-plus')
  vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
  mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
  await wrapper.vm.save()
  expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
    operational: expect.objectContaining({ saleReminder: expect.objectContaining({
      expiryAction: 'HIDE', graceDays: 5, categories: [expect.objectContaining({
        category: 'BOOKS', rule: expect.objectContaining({ firstAfterDays: 7 }),
      })],
    }) }),
  }))
  wrapper.unmount()
})

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getSecondhandGlobalSettings.mockResolvedValue(settingsView as never)
  mockAdminApi.listSecondhandCategories.mockResolvedValue({ items: [
    { code: 'BOOKS', name: '图书', enabled: true, sortOrder: 20 },
  ] })
  // 默认口径：未配置 → 显示代码默认 1 天（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandPayoutHoldSettings.mockResolvedValue(
    { holdDays: 1, configured: false, revision: 1 } as never)
  // V182 默认口径：未配置 → 显示代码默认 24 小时 / 2 小时（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandTradeTiming.mockResolvedValue(
    { offerTtlHours: 24, acceptedTtlHours: 2, configured: false, revision: 1 } as never)
  // V183 默认口径：未配置 → 显示代码默认 7 天 / 48 小时 / 48 小时（与服务端 configured=false 一致）
  mockAdminApi.getSecondhandTradeNodes.mockResolvedValue(
    { autoReleaseGraceDays: 7, evidenceHours: 48, giftClaimHours: 48, checkoutQuoteMinutes: 10, configured: false, revision: 1 } as never)
  mockAdminApi.getSecondhandLegacyNoticePolicy.mockResolvedValue({
    enabled: true, reminderIntervalHours: 168, maxReminderCount: 3,
    responseWindowDays: 30, overdueAction: 'KEEP_PRIVATE', configured: false, revision: 0,
  } as never)
  mockAdminApi.getSecondhandErrandPricing.mockResolvedValue({
    tiers: [
      { tierNo: 1, maxWeightGrams: 1000, feeMinor: 300 },
      { tierNo: 2, maxWeightGrams: 3000, feeMinor: 500 },
      { tierNo: 3, maxWeightGrams: 5000, feeMinor: 800 },
    ], enabled: true, defaultFeeBearer: 'SELLER', revision: 0,
  } as never)
})

describe('二手闲置全局设置（V2）', () => {
  const feeQuote = {
    currency: 'CNY' as const, buyerServiceFeeMinor: 0, sellerCommissionMinor: 50,
    channelCostMinor: 60, buyerShareMinor: 12, sellerShareMinor: 18, platformShareMinor: 30,
    buyerChargeMinor: 10512, sellerReceivesMinor: 9932, platformMarginMinor: 20,
  }

  it('用未保存的渠道参数试算，展示分摊和毛利，切换参数后清除旧结果', async () => {
    const wrapper = await mountPage()
    mockAdminApi.previewSecondhandChannelFee.mockResolvedValue(feeQuote)
    Object.assign(wrapper.vm.feePreviewInputs, { channel: 'WECHAT', itemAmountMinor: 10000,
      errandFeeMinor: 500, member: true })
    wrapper.vm.form.feePolicy.sellerCommissionBps = 100
    await wrapper.vm.previewChannelFee()
    expect(mockAdminApi.previewSecondhandChannelFee).toHaveBeenCalledWith(expect.objectContaining({
      channel: 'WECHAT', itemAmountMinor: 10000, errandFeeMinor: 500, member: true,
      feePolicy: expect.objectContaining({ sellerCommissionBps: 100,
        channelFeeRules: [expect.objectContaining({ enabled: false })] }),
    }))
    const result = wrapper.get('[data-test="channel-fee-preview-result"]')
    expect(result.text()).toContain('¥105.12')
    expect(result.text()).toContain('¥0.20')
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    wrapper.vm.feePreviewInputs.itemAmountMinor = 20000
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-test="channel-fee-preview-result"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('参数改动后即使恢复原值，迟到的试算也不显示', async () => {
    const wrapper = await mountPage()
    let resolveQuote!: (quote: typeof feeQuote) => void
    mockAdminApi.previewSecondhandChannelFee.mockReturnValue(new Promise((resolve) => { resolveQuote = resolve }))
    Object.assign(wrapper.vm.feePreviewInputs, { channel: 'WECHAT', itemAmountMinor: 10000 })
    const pending = wrapper.vm.previewChannelFee()
    wrapper.vm.feePreviewInputs.itemAmountMinor = 20000
    wrapper.vm.feePreviewInputs.itemAmountMinor = 10000
    resolveQuote(feeQuote)
    await pending
    expect(wrapper.find('[data-test="channel-fee-preview-result"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('单方承担的快捷按钮仅修改选中渠道的草稿', async () => {
    const wrapper = await mountPage()
    const rules = wrapper.vm.form.feePolicy.channelFeeRules
    rules.push({ ...rules[0], channel: 'TIANQUE' })
    wrapper.vm.feePreviewInputs.channel = 'TIANQUE'
    await wrapper.vm.$nextTick()
    const buttons = wrapper.get('[data-test="channel-fee-share-presets"]').findAll('button')
    for (const [index, shares] of [[10000, 0, 0], [0, 10000, 0], [0, 0, 10000]].entries()) {
      await buttons[index].trigger('click')
      expect([rules[1].buyerShareBps, rules[1].sellerShareBps, rules[1].platformShareBps]).toEqual(shares)
      expect([rules[0].buyerShareBps, rules[0].sellerShareBps, rules[0].platformShareBps]).toEqual([0, 0, 10000])
    }
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('成交次数预览展示受影响订单，修改候选口径后隐藏旧结果', async () => {
    const wrapper = await mountPage()
    mockAdminApi.previewSecondhandSellerCount.mockResolvedValue({
      version: 2, currentCount: 3, proposedCount: 2, affectedOrders: 3,
    } as never)
    wrapper.vm.form.operational.sellerCountPolicy.includeFullyRefunded = true
    await wrapper.vm.previewSellerCount()
    expect(mockAdminApi.previewSecondhandSellerCount).toHaveBeenCalledWith({
      expectedVersion: 2, includeFullyRefunded: true, includePartiallyRefunded: true,
      includeFreeGifts: true,
    })
    expect(wrapper.find('[data-test="seller-count-preview-result"]').text()).toContain('3')
    wrapper.vm.form.operational.sellerCountPolicy.includeFreeGifts = false
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-test="seller-count-preview-result"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('成交次数口径从学校设置回显并随全量保存上送', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.form.operational.sellerCountPolicy).toEqual(settingsView.operational.sellerCountPolicy)
    wrapper.vm.form.operational.sellerCountPolicy.includeFullyRefunded = true
    wrapper.vm.form.operational.sellerCountPolicy.includeFreeGifts = false
    wrapper.vm.reason = '调整公开成交次数统计口径'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      operational: expect.objectContaining({ sellerCountPolicy: {
        includeFullyRefunded: true, includePartiallyRefunded: true, includeFreeGifts: false,
      } }),
    }))
    wrapper.unmount()
  })
  it('二手设置入口加载独立跑腿价目并保留 revision 事实', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.getSecondhandErrandPricing).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.getErrandConfig).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="secondhand-errand-pricing"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('3')
    wrapper.unmount()
  })

  it('首屏读取当前版本：四组配置 + 审核组就位', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.version).toBe(2)
    expect(wrapper.vm.form.freeListingQuota).toBe(4)
    expect(wrapper.vm.form.reviewEnabled).toBe(false)
    expect(wrapper.vm.form.plans).toHaveLength(1)
    expect(wrapper.vm.form.retentionDays).toBe(90)
    expect(wrapper.vm.form.feePolicy).toEqual(settingsView.feePolicy)
    // V173：售后冻结天数同屏读入，未配置时显示默认 1 天
    expect(wrapper.vm.holdDays).toBe(1)
    expect(wrapper.vm.holdConfigured).toBe(false)
    // V182：议价时限同屏读入，未配置时显示默认 24/2 小时
    expect(wrapper.vm.offerTtlHours).toBe(24)
    expect(wrapper.vm.acceptedTtlHours).toBe(2)
    expect(wrapper.vm.timingConfigured).toBe(false)
    // V183：交易节点时限同屏读入，未配置时显示默认 7 天 / 48 小时
    expect(wrapper.vm.autoReleaseGraceDays).toBe(7)
    expect(wrapper.vm.evidenceHours).toBe(48)
    expect(wrapper.vm.nodeConfigured).toBe(false)
    expect(wrapper.vm.legacyNoticePolicy).toEqual({
      enabled: true, reminderIntervalHours: 168, maxReminderCount: 3,
      responseWindowDays: 30, overdueAction: 'KEEP_PRIVATE',
    })
    expect(wrapper.vm.legacyNoticeRevision).toBe(0)
  })

  it('逐校历史匿名提醒策略可以加载并按版本和理由保存', async () => {
    const wrapper = await mountPage()
    wrapper.vm.legacyNoticePolicy.reminderIntervalHours = 72
    wrapper.vm.legacyNoticeReason = '调整历史匿名内容提醒频率'
    await wrapper.vm.saveLegacyNoticePolicy()
    expect(mockAdminApi.updateSecondhandLegacyNoticePolicy).toHaveBeenCalledWith(expect.objectContaining({
      enabled: true, reminderIntervalHours: 72, maxReminderCount: 3,
      responseWindowDays: 30, overdueAction: 'KEEP_PRIVATE', expectedVersion: 0,
      reason: '调整历史匿名内容提醒频率',
    }))
  })

  it('IM 留存天数与销毁开关可自定义：表单值原样上送（不再被 90/true 覆盖）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-sh-settings__im-policy').exists()).toBe(true)
    expect(wrapper.find('.v2-sh-settings__days').exists()).toBe(true)
    expect(wrapper.find('.v2-sh-settings__im-policy').text()).toContain('不支持导出')

    wrapper.vm.form.retentionDays = 30
    wrapper.vm.form.destroyEnabled = false
    expect(wrapper.find('.el-alert').exists()).toBe(true)
    wrapper.vm.reason = '把 IM 保留期改为 30 天并关闭自动销毁'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(
      expect.objectContaining({ imRetention: {
        retentionDays: 30, destroyEnabled: false, consultationFollowUpCooldownSeconds: 0, consultationFirstContactDailyLimit: 0,
      } }),
    )
  })

  it('商品咨询限频由学校管理员修改，保存后回显新值', async () => {
    const wrapper = await mountPage()
    expect(wrapper.get('[data-test="consultation-cooldown"]').attributes('label')).toBe('商品咨询催问间隔（秒）')
    expect(wrapper.get('[data-test="first-contact-daily-limit"]').attributes('label')).toBe('陌生商品咨询每日上限')
    expect(wrapper.vm.form.consultationFollowUpCooldownSeconds).toBe(0)
    expect(wrapper.vm.form.consultationFirstContactDailyLimit).toBe(0)
    wrapper.vm.form.consultationFollowUpCooldownSeconds = 120
    wrapper.vm.form.consultationFirstContactDailyLimit = 10
    wrapper.vm.reason = '设定商品催问间隔'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    const imRetention = { ...settingsView.imRetention, consultationFollowUpCooldownSeconds: 120,
      consultationFirstContactDailyLimit: 10 }
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3, imRetention } as never)

    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      expectedVersion: 2, imRetention,
    }))
    expect(wrapper.vm.form.consultationFollowUpCooldownSeconds).toBe(120)
    expect(wrapper.vm.form.consultationFirstContactDailyLimit).toBe(10)
    wrapper.unmount()
  })

  it('IM 留存天数越界：本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.form.retentionDays = 0
    wrapper.vm.reason = '把 IM 保留期改为 0 天'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })
  it('通知模板键只能从真实发送清单里选：默认落在第一个未用键，重复键在下拉里置灰', async () => {
    const wrapper = await mountPage()
    wrapper.vm.addTemplate()
    expect(wrapper.vm.form.templates[0].templateKey).toBe('secondhand.order.created')
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 0)).toBe(false)

    wrapper.vm.addTemplate()
    expect(wrapper.vm.form.templates[1].templateKey).toBe('secondhand.order.paid')
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 1)).toBe(true)
    expect(wrapper.vm.templateKeyTaken('secondhand.order.created', 0)).toBe(false)
  })

  it('未知模板键：本地拦截并说明原因，不发请求（避免"存了但永远不生效"）', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.form.templates = [{ templateKey: 'secondhand.order.paid2', title: '买家已付款', body: '' }]
    wrapper.vm.reason = '修正模板键为真实键'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
    expect(wrapper.vm.reason).toBe('修正模板键为真实键')
  })

  it('加载失败进错误相位并可重试；不伪装成功', async () => {
    mockAdminApi.getSecondhandGlobalSettings.mockRejectedValueOnce(new Error('设置读取失败'))
    const failed = await mountPage()
    expect(failed.vm.phase).toBe('error')
    expect(failed.vm.errorText).toContain('设置读取失败')

    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
  })

  it('刷新并发：reload 期间按钮置灰；迟到的旧请求不得覆盖新数据（generation 兜底）', async () => {
    let resolveStale: (view: unknown) => void = () => undefined
    const staleRequest = new Promise((resolve) => { resolveStale = resolve })
    mockAdminApi.getSecondhandGlobalSettings
      // 第一次 reload（onMounted）卡在旧请求上
      .mockImplementationOnce(() => staleRequest as never)
      // 第二次 reload 快速返回新数据
      .mockResolvedValueOnce({
        ...settingsView,
        quota: { ...settingsView.quota, freeListingQuota: 6 },
      } as never)
    const wrapper = mount(Settings, createGlobalConfig())
    await flushPromises()

    // 第一次 reload 在途：刷新按钮置灰，reloading 打开
    expect(wrapper.vm.reloading).toBe(true)
    expect(wrapper.find('.v2-sh-settings__bar button').attributes('disabled')).toBeDefined()

    await wrapper.vm.reload()
    expect(wrapper.vm.form.freeListingQuota).toBe(6)

    // 旧请求这时才晚到：不得把整屏数据覆盖回旧视图
    resolveStale({ ...settingsView, quota: { ...settingsView.quota, freeListingQuota: 9 } })
    await flushPromises()
    expect(wrapper.vm.form.freeListingQuota).toBe(6)
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.reloading).toBe(false)
    wrapper.unmount()
  })

  it('保存：理由不足拦截；成功后版本推进并清空理由', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    wrapper.vm.reason = 'abc'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()

    wrapper.vm.reason = '毕业季前将免费额度调整为 6 件'
    wrapper.vm.form.operational.creditRewards.completedDelta = 88
    wrapper.vm.form.operational.creditRewards.arbitrationLossDelta = -88
    wrapper.vm.form.operational.creditRewards.ruleVersion = 8
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({
      ...settingsView, version: 3,
    } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(
      expect.objectContaining({
        expectedVersion: 2,
        moderation: { ...settingsView.moderation, photoReview: {
          ...settingsView.moderation.photoReview,
          defaults: { ...settingsView.moderation.photoReview.defaults, minimumMatches: 1, bundleExclusionPhrases: [] },
        } },
        expiryHandling: { overQuotaStrategy: 'KEEP_ALL', keepRecentN: 0 },
        feePolicy: settingsView.feePolicy,
        notificationTemplates: [],
        operational: expect.objectContaining({
          creditRewards: { completedDelta: 2, arbitrationLossDelta: -10, ruleVersion: 1 },
        }),
      }),
    )
    expect(wrapper.vm.version).toBe(3)
    expect(wrapper.vm.reason).toBe('')
  })

  it('同图组复核可以设置本校规则和类目覆盖，保存请求携带完整规则', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    expect(wrapper.find('[data-test="photo-review-settings"]').exists()).toBe(true)
    const defaults = { enabled: false, windowHours: 12, sampleLimit: 40, minimumMatches: 2, bundleExclusionPhrases: ['自用合售'] }
    const books = { enabled: true, windowHours: 48, sampleLimit: 50, minimumMatches: 3, bundleExclusionPhrases: ['教材套装'] }
    wrapper.vm.form.photoReview.defaults = defaults
    wrapper.vm.addPhotoReviewCategory('BOOKS')
    wrapper.vm.addPhotoReviewCategory('BOOKS')
    expect(wrapper.vm.form.photoReview.categoryOverrides).toHaveLength(1)
    wrapper.vm.form.photoReview.categoryOverrides[0]!.rule = books
    const photoReview = {
      defaults,
      categoryOverrides: [{ categoryCode: 'BOOKS', rule: books }],
    }
    wrapper.vm.reason = '调整同图组复核规则'
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({
      ...settingsView, moderation: { reviewEnabled: false, photoReview }, version: 3,
    } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      expectedVersion: 2, moderation: expect.objectContaining({ reviewEnabled: false, photoReview }),
    }))
    expect(wrapper.vm.form.photoReview).toEqual(photoReview)
    wrapper.unmount()
  })

  it('低价和全套短语只保存审核提示规则并支持类目覆盖', async () => {
    const wrapper = await mountPage()
    expect(wrapper.find('[data-test="low-price-review-settings"]').exists()).toBe(true)
    wrapper.vm.form.lowPriceReview.defaults = {
      lowPriceEnabled: true, thresholdMinor: 1500, fullSetPhrases: ['全套', '整套'], currency: 'CNY',
    }
    wrapper.vm.addLowPriceCategory('BOOKS')
    expect(wrapper.vm.form.lowPriceReview.categoryOverrides).toHaveLength(1)
    const lowPriceReview = {
      defaults: { lowPriceEnabled: true, thresholdMinor: 1500, fullSetPhrases: ['全套', '整套'], currency: 'CNY' },
      categoryOverrides: [{ categoryCode: 'BOOKS', rule: {
        lowPriceEnabled: true, thresholdMinor: 1500, fullSetPhrases: ['全套', '整套'], currency: 'CNY',
      } }],
    }
    wrapper.vm.reason = '配置低价和全套审核提示'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({
      ...settingsView, moderation: { ...settingsView.moderation, lowPriceReview }, version: 3,
    } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      moderation: expect.objectContaining({ lowPriceReview }),
    }))
    wrapper.unmount()
  })

  it('样本上限超界时不提交同图组复核配置', async () => {
    const wrapper = await mountPage()
    wrapper.vm.form.photoReview.defaults.sampleLimit = 101
    wrapper.vm.reason = '测试超界复核配置'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('渠道费率：按校配置渠道费基、三方承担比例和毛利底线，并在保存请求中完整提交', async () => {
    const wrapper = mount(Settings, createGlobalConfig({
      stubs: { ElAlert: defineComponent({ props: ['title'], template: '<div>{{ title }}</div>' }) },
    }))
    await flushPromises()
    expect(wrapper.text()).toContain('渠道合同成本与承担方式')
    expect(wrapper.text()).toContain('添加渠道规则')
    expect(wrapper.text()).toContain('实际收付仍按基础订单费用执行')
    await wrapper.vm.$nextTick()
    wrapper.vm.form.feePolicy.channelFeeRules[0] = {
      channel: 'WECHAT', enabled: false, rateBps: 60, fixedCostMinor: 3,
      feeBasis: 'FINAL_BUYER_CHARGE', buyerShareBps: 5000, sellerShareBps: 3000,
      platformShareBps: 2000, minimumPlatformMarginMinor: 100,
    }
    wrapper.vm.reason = '配置渠道费成本和分摊比例'
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      feePolicy: expect.objectContaining({ channelFeeRules: [expect.objectContaining({
        channel: 'WECHAT', enabled: false, rateBps: 60, fixedCostMinor: 3,
        feeBasis: 'FINAL_BUYER_CHARGE', buyerShareBps: 5000, sellerShareBps: 3000,
        platformShareBps: 2000, minimumPlatformMarginMinor: 100,
      })] }),
    }))
    wrapper.unmount()
  })

  it('保存：确认框取消时静默返回——不发请求、不留未处理拒绝、理由不清空', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()

    wrapper.vm.reason = '毕业季前将免费额度调整为 6 件'
    // 真实 ElMessageBox 取消时以 'cancel' reject；裸 await 会让它变成未处理的 Promise 拒绝
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel')
    await wrapper.vm.save()

    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    // 未成功：理由不清空（一次性输入只在成功后清，与全仓约定一致）
    expect(wrapper.vm.reason).toBe('毕业季前将免费额度调整为 6 件')
  })

  it('售后冻结天数：改 0 也发得出去（0 = 关闭冻结，服务端按 0 保存）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandPayoutHoldSettings.mockResolvedValue(
      { holdDays: 0, configured: true, revision: 2 } as never)
    wrapper.vm.holdDays = 0
    wrapper.vm.holdReason = '先关闭冻结，观察一周争议量'
    await wrapper.vm.saveHold()
    expect(mockAdminApi.updateSecondhandPayoutHoldSettings).toHaveBeenCalledWith(
      { holdDays: 0, expectedVersion: 1, reason: '先关闭冻结，观察一周争议量' })
    expect(wrapper.vm.holdConfigured).toBe(true)
    expect(wrapper.vm.holdRevision).toBe(2)
    expect(wrapper.vm.holdReason).toBe('')
  })

  it('409 冲突：先回源最新基线再提示，旧 revision 不会留在本地（AZ-3）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandPayoutHoldSettings.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409, message: '版本已过期',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    // 冲突后服务端已经是 2 天 / revision 9，loadHold 必须把本地基线换成这一份
    mockAdminApi.getSecondhandPayoutHoldSettings.mockResolvedValue(
      { holdDays: 2, configured: true, revision: 9 } as never)
    wrapper.vm.holdDays = 5
    wrapper.vm.holdReason = '冲突回源后重新提交'

    await wrapper.vm.saveHold()
    await flushPromises()

    expect(mockAdminApi.updateSecondhandPayoutHoldSettings).toHaveBeenCalledWith(
      { holdDays: 5, expectedVersion: 1, reason: '冲突回源后重新提交' })
    expect(mockAdminApi.getSecondhandPayoutHoldSettings).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.holdDays).toBe(2)
    expect(wrapper.vm.holdRevision).toBe(9)
    const { ElMessageBox } = await import('element-plus')
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenLastCalledWith(
      expect.stringContaining('已刷新最新版本'), '并发冲突')
  })

  it('全局保存 409：整页基线一起回源（版本与四张卡），不做半截刷新（AZ-3）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandGlobalSettings.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409, message: '版本已过期',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    const { ElMessageBox } = await import('element-plus')
    vi.mocked(ElMessageBox.confirm).mockResolvedValue('confirm' as never)
    // 冲突后服务端已到 v7：reload 必须把 version 和子卡 revision 全部换新
    mockAdminApi.getSecondhandGlobalSettings.mockResolvedValue(
      { ...settingsView, version: 7 } as never)
    mockAdminApi.getSecondhandPayoutHoldSettings.mockResolvedValue(
      { holdDays: 2, configured: true, revision: 21 } as never)
    wrapper.vm.reason = '冲突回源后重新提交'

    await wrapper.vm.save()
    await flushPromises()

    expect(mockAdminApi.getSecondhandGlobalSettings).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.version).toBe(7)
    expect(wrapper.vm.holdRevision).toBe(21)
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenLastCalledWith(
      expect.stringContaining('已刷新最新版本'), '并发冲突')
  })

  it('议价时限 409：只回源议价卡，不动全局与其它卡（AZ-3）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeTiming.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409, message: '版本已过期',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    mockAdminApi.getSecondhandTradeTiming.mockResolvedValue(
      { offerTtlHours: 12, acceptedTtlHours: 4, configured: true, revision: 8 } as never)
    wrapper.vm.offerTtlHours = 48
    wrapper.vm.acceptedTtlHours = 6
    wrapper.vm.timingReason = '冲突回源后重新提交'

    await wrapper.vm.saveTiming()
    await flushPromises()

    expect(mockAdminApi.getSecondhandTradeTiming).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.getSecondhandGlobalSettings).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.offerTtlHours).toBe(12)
    expect(wrapper.vm.timingRevision).toBe(8)
  })

  it('交易节点 409：只回源节点卡，保留到账期卡已有值（AZ-3）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeNodes.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409, message: '版本已过期',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    mockAdminApi.getSecondhandTradeNodes.mockResolvedValue(
      { autoReleaseGraceDays: 10, evidenceHours: 72, giftClaimHours: 48, checkoutQuoteMinutes: 10, configured: true, revision: 6 } as never)
    wrapper.vm.autoReleaseGraceDays = 20
    wrapper.vm.evidenceHours = 100
    wrapper.vm.nodeReason = '冲突回源后重新提交'

    await wrapper.vm.saveNodes()
    await flushPromises()

    expect(mockAdminApi.getSecondhandTradeNodes).toHaveBeenCalledTimes(2)
    expect(mockAdminApi.getSecondhandPayoutHoldSettings).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.autoReleaseGraceDays).toBe(10)
    expect(wrapper.vm.evidenceHours).toBe(72)
    expect(wrapper.vm.nodeRevision).toBe(6)
  })

  it('议价时限：改 48/6 小时保存成功，回填与 configured 一并更新', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeTiming.mockResolvedValue(
      { offerTtlHours: 48, acceptedTtlHours: 6, configured: true, revision: 2 } as never)
    wrapper.vm.offerTtlHours = 48
    wrapper.vm.acceptedTtlHours = 6
    wrapper.vm.timingReason = '毕业季议价节奏放慢'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).toHaveBeenCalledWith(
      { offerTtlHours: 48, acceptedTtlHours: 6, expectedVersion: 1, reason: '毕业季议价节奏放慢' })
    expect(wrapper.vm.timingConfigured).toBe(true)
    expect(wrapper.vm.timingRevision).toBe(2)
    expect(wrapper.vm.timingReason).toBe('')
  })

  it('议价时限越界：73 小时本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.offerTtlHours = 73
    wrapper.vm.timingReason = '测试越界拦截'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('议价时限理由不足：本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.timingReason = 'abc'
    await wrapper.vm.saveTiming()
    expect(mockAdminApi.updateSecondhandTradeTiming).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('售后冻结读取失败：卡内告警，不再伪装成"当前为系统默认"', async () => {
    mockAdminApi.getSecondhandPayoutHoldSettings.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.holdLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(2)
  })

  it('议价时限读取失败：卡内告警，不再挂"默认配置"标签', async () => {
    mockAdminApi.getSecondhandTradeTiming.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.timingLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(2)
  })

  it('交易节点时限可自定义：表单值原样上送，保存后标已配置并清空理由', async () => {
    const wrapper = await mountPage()
    mockAdminApi.updateSecondhandTradeNodes.mockResolvedValue(
      { autoReleaseGraceDays: 15, evidenceHours: 72, giftClaimHours: 36, checkoutQuoteMinutes: 25, configured: true, revision: 2 } as never)
    wrapper.vm.autoReleaseGraceDays = 15
    wrapper.vm.evidenceHours = 72
    wrapper.vm.giftClaimHours = 36
    expect(wrapper.vm.checkoutQuoteMinutes).toBe(10)
    wrapper.vm.checkoutQuoteMinutes = 25
    wrapper.vm.nodeReason = '结算故障兜底期延长'
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandTradeNodes).toHaveBeenCalledWith(
      { autoReleaseGraceDays: 15, evidenceHours: 72, giftClaimHours: 36, checkoutQuoteMinutes: 25, expectedVersion: 1,
        reason: '结算故障兜底期延长' })
    expect(wrapper.vm.nodeConfigured).toBe(true)
    expect(wrapper.vm.nodeRevision).toBe(2)
    expect(wrapper.vm.nodeReason).toBe('')
  })

  it('交易节点时限越界：31 天本地拦截、不发请求', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.autoReleaseGraceDays = 31
    wrapper.vm.nodeReason = '测试越界拦截'
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandTradeNodes).not.toHaveBeenCalled()
    expect(vi.mocked(ElMessageBox.alert)).toHaveBeenCalled()
  })

  it('报价有效期超过 60 分钟时不提交设置', async () => {
    const wrapper = await mountPage()
    wrapper.vm.checkoutQuoteMinutes = 61
    wrapper.vm.nodeReason = '测试报价越界'
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandTradeNodes).not.toHaveBeenCalled()
  })

  it('交易节点时限读取失败：卡内告警，不再挂"默认配置"标签', async () => {
    mockAdminApi.getSecondhandTradeNodes.mockRejectedValueOnce(new Error('库连接超时'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.nodeLoadFailed).toBe(true)
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(2)
  })

  it('运营规则随全局设置原样读写，允许 SLA 与最高价留空', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    const expectedOperational = {
      ...settingsView.operational, marketingQuietHours: { enabled: false, startsAt: '22:00', endsAt: '08:00' },
    }
    expect(wrapper.vm.form.operational).toEqual(expectedOperational)
    expect(wrapper.vm.form.operational.supportResponseHours).toBe(24)
    expect(wrapper.vm.form.operational.supportResolutionHours).toBe(168)
    wrapper.vm.form.operational.supportResolutionHours = 96
    wrapper.vm.form.operational.wantControls = {
      enabled: true, unlimited: false, dailyLimit: 3, cooldownSeconds: 60,
    }
    wrapper.vm.form.operational.reviewSla.reviewSlaHours = 24
    wrapper.vm.form.operational.publishBounds.priceMaxAmountMinor = 5000
    wrapper.vm.reason = '调整审核提醒和发布边界'
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockResolvedValue({ ...settingsView, version: 3 } as never)
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).toHaveBeenCalledWith(expect.objectContaining({
      operational: {
        ...expectedOperational,
        wantControls: { enabled: true, unlimited: false, dailyLimit: 3, cooldownSeconds: 60 },
        reviewSla: { reviewSlaHours: 24 },
        supportResolutionHours: 96,
        publishBounds: { ...settingsView.operational.publishBounds, priceMaxAmountMinor: 5000 },
      },
    }))
  })

  it('运营规则校验失败不发请求，输入保持不变', async () => {
    const wrapper = await mountPage()
    wrapper.vm.form.operational.wantControls = {
      enabled: true, unlimited: false, dailyLimit: null, cooldownSeconds: 0,
    }
    wrapper.vm.reason = '检查每日想要次数校验'
    await wrapper.vm.save()
    expect(mockAdminApi.updateSecondhandGlobalSettings).not.toHaveBeenCalled()
    expect(wrapper.vm.form.operational.wantControls.dailyLimit).toBeNull()
    expect(wrapper.vm.reason).toBe('检查每日想要次数校验')
  })

  it('保存失败不覆盖运营输入，也不推进版本', async () => {
    const { ElMessageBox } = await import('element-plus')
    const wrapper = await mountPage()
    wrapper.vm.form.operational.wantControls.cooldownSeconds = 90
    wrapper.vm.reason = '延长想要冷却时间'
    vi.mocked(ElMessageBox.confirm).mockResolvedValue(true)
    mockAdminApi.updateSecondhandGlobalSettings.mockRejectedValueOnce(new Error('版本冲突'))
    await wrapper.vm.save()
    expect(wrapper.vm.form.operational.wantControls.cooldownSeconds).toBe(90)
    expect(wrapper.vm.version).toBe(2)
    expect(wrapper.vm.reason).toBe('延长想要冷却时间')
  })

  it('独立设置全部读取失败时清空数值并禁止保存', async () => {
    mockAdminApi.getSecondhandPayoutHoldSettings.mockRejectedValueOnce(new Error('hold failed'))
    mockAdminApi.getSecondhandTradeTiming.mockRejectedValueOnce(new Error('timing failed'))
    mockAdminApi.getSecondhandTradeNodes.mockRejectedValueOnce(new Error('nodes failed'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.vm.holdDays).toBeUndefined()
    expect(wrapper.vm.offerTtlHours).toBeUndefined()
    expect(wrapper.vm.autoReleaseGraceDays).toBeUndefined()
    expect(wrapper.vm.holdRevision).toBeUndefined()
    expect(wrapper.vm.timingRevision).toBeUndefined()
    expect(wrapper.vm.nodeRevision).toBeUndefined()
    await wrapper.vm.saveHold()
    await wrapper.vm.saveTiming()
    await wrapper.vm.saveNodes()
    expect(mockAdminApi.updateSecondhandPayoutHoldSettings).not.toHaveBeenCalled()
    expect(mockAdminApi.updateSecondhandTradeTiming).not.toHaveBeenCalled()
    expect(mockAdminApi.updateSecondhandTradeNodes).not.toHaveBeenCalled()
    expect(wrapper.findAll('.v2-sh-settings__load-warning')).toHaveLength(4)
  })

})
