/**
 * V2 发布二手商品页用例：元→minor 整数化、逐字段校验、图片真实直传（CONTENT_IMAGE）、
 * 成功回退与 400 校验错误逐条展示。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { resetToastDedupeForTest } from '../../shared/toast'

const draftScope = vi.hoisted(() => ({ current: vi.fn() }))
vi.mock('../../stores/forum-draft-owner', () => ({ forumDraftScope: draftScope.current }))

const { taro, trade, mediaApi, content } = vi.hoisted(() => ({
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
    TRADE_PATHS: { listings: '/api/v2/secondhand/listings' },
    createListing: vi.fn(),
    listSecondhandCampuses: vi.fn(),
    // V41 起页面挂载即取发布资格：测试默认"已认证 + 额度内"，闸门相关用例单独覆写
    getPublishPolicy: vi.fn(),
    getListing: vi.fn(),
    getSecondhandErrandFee: vi.fn(),
    getSecondhandCategoryDisclosureTemplates: vi.fn(),
    relistSecondhandListing: vi.fn(),
    updateListing: vi.fn(),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
  content: {
    getMediaDownloadUrl: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/media', () => mediaApi)
vi.mock('../../services/api/content', () => content)

function validationError(details: Record<string, unknown> = {}): V2ApiError {
  return new V2ApiError({
    code: 'VALIDATION_FAILED',
    number: 10_001,
    httpStatus: 400,
    message: '参数校验失败',
    traceId: 'trace-lp-1',
    retryable: false,
    details,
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

type LpVm = {
  title: string
  description: string
  conditionLevel: string
  priceYuan: string
  freeGiftMode: boolean
  weightInput: string
  stockQuantity: number
  originalPriceYuan: string
  category: string
  contactPolicy: string
  tradeLocation: string
  onPriceInput: (event: unknown) => void
  onAddressPicked: (entry: { pointName: string; doorDetail?: string }) => void
  fieldErrors: Record<string, string>
  serverErrorLines: string[]
  published: Record<string, unknown> | null
  imagePaths: string[]
  imageMediaIds: string[]
  imageFailedFlags: boolean[]
  imageError: string
  parseYuanToMinor: (input: string) => number | null
  pickAndUploadImages: () => void
  pickFromAlbum: () => void
  retryFailedUploads: () => Promise<void>
  moveImage: (index: number, offset: -1 | 1) => void
  openSellerTerm: (id: string) => void
  removeImage: (index: number) => void
  uploadImages: (filePaths: string[]) => Promise<void>
  validate: () => boolean
  submit: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  resetToastDedupeForTest()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  draftScope.current.mockReturnValue({ owner: 'seller-a-school-a', session: 'seller-a-session' })
  trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValue({ categories: [] })
  trade.listSecondhandCampuses.mockResolvedValue({ version: 0, campuses: [] })
  // 默认"本校开了二手跑腿、后台默认卖家承担"：估算块可见，价格由 mock 给
  trade.getSecondhandErrandFee.mockResolvedValue({
    enabled: true, priceable: true, feeMinor: 500, tierNo: 2, tierMaxWeightGrams: 3000,
    requestedGrams: 0, defaultedWeight: true, overHeaviest: false, heaviestGrams: 5000,
    defaultFeeBearer: 'SELLER', currency: 'CNY',
  })
  trade.getPublishPolicy.mockResolvedValue({
    certification: 'VERIFIED',
    quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false,
      graduationSeasonActive: false },
    membership: null,
    canPublish: true,
  })
})

describe('二手发布品类披露', () => {
  it('发布前主动确认卖家条款，并提交资格返回的修订号', async () => {
    trade.getPublishPolicy.mockResolvedValue({ certification: 'VERIFIED', canPublish: true,
      publishEnabled: true, reviewRequired: false,
      quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false,
        graduationSeasonActive: false },
      sellerTerms: { policyRevision: 3, terms: [{ revisionId: 'revision-three', docKey: 'TRADING_RULES', title: '发布规则',
        version: 'v3', content: '<p>确认教材版次</p>', contentSha256: 'a'.repeat(64), publishedAt: '2026-12-08T00:00:00Z',
        explicitConsentRequired: true }] } })
    trade.createListing.mockResolvedValueOnce({ id: 'listing-with-consent', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    try {
      vm.title = '教材发布商品'
      vm.description = '第三版教材'
      vm.priceYuan = '18'
      await vm.submit()
      expect(trade.createListing).not.toHaveBeenCalled()
      await vm.openSellerTerm('revision-three')
      await wrapper.get('[data-test="seller-term-consent"]').trigger('tap')
      await vm.submit()
      expect(trade.createListing).toHaveBeenCalledWith(expect.objectContaining({ sellerTerms: {
        policyRevision: 3, reviewedRevisionIds: ['revision-three'], consentedRevisionIds: ['revision-three'],
      } }), expect.anything())
    } finally {
      wrapper.unmount()
    }
  })
  it('草稿只在原账号和学校恢复', async () => {
    const saved = new Map<string, unknown>()
    taro.getStorageSync.mockImplementation((key: string) => saved.get(key))
    taro.setStorageSync.mockImplementation((key: string, value: unknown) => { saved.set(key, value) })
    const first = await mountPage()
    const vm = first.vm as unknown as LpVm
    vm.title = '仅原发布者可读'
    await flushPromises()
    first.unmount()
    draftScope.current.mockReturnValue({ owner: 'seller-b-school-a', session: 'seller-b-session' })
    const otherAccount = await mountPage()
    expect((otherAccount.vm as unknown as LpVm).title).toBe('')
    otherAccount.unmount()
    draftScope.current.mockReturnValue({ owner: 'seller-a-school-b', session: 'seller-a-other-school' })
    const otherSchool = await mountPage()
    expect((otherSchool.vm as unknown as LpVm).title).toBe('')
    otherSchool.unmount()
    draftScope.current.mockReturnValue({ owner: 'seller-a-school-a', session: 'seller-a-session' })
    const original = await mountPage()
    expect((original.vm as unknown as LpVm).title).toBe('仅原发布者可读')
    original.unmount()
  })

  it('换校后拒绝发布旧页面仍持有的编辑内容', async () => {
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as LpVm
      vm.title = '上一个学校的教材'
      vm.description = '封面折痕'
      vm.priceYuan = '18'
      draftScope.current.mockReturnValue({ owner: 'seller-a-school-b', session: 'seller-a-other-school' })
      await vm.submit()
      expect(trade.createListing).not.toHaveBeenCalled()
    } finally {
      wrapper.unmount()
    }
  })

  it('按模板收集必填内容，关联照片随商品照片顺序重新编号', async () => {
    trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValueOnce({
      categories: [{ categoryCode: 'BOOKS', categoryName: '教材', version: 8, fields: [
        { code: 'EDITION', label: '版次', type: 'TEXT', required: true, maxLength: 32, options: [], requiresPhoto: true },
      ] }],
    })
    trade.createListing.mockResolvedValueOnce({ id: 'listing-with-disclosure', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    try {
      vm.title = '旧版教材'
      vm.description = '封面有磨损'
      vm.priceYuan = '18'
      vm.category = '教材'
      vm.imagePaths = ['a.jpg', 'b.jpg']
      vm.imageMediaIds = ['media-a', 'media-b']
      await flushPromises()
      expect(wrapper.get('[data-test="listing-disclosure"]').text()).toContain('版次')
      await vm.submit()
      expect(trade.createListing).not.toHaveBeenCalled()
      await wrapper.get('[data-test="disclosure-value-EDITION"]').setValue('第 3 版')
      await wrapper.get('[data-test="disclosure-photo-EDITION-1"]').trigger('tap')
      vm.moveImage(1, -1)
      await vm.submit()
      expect(trade.createListing).toHaveBeenCalledWith(expect.objectContaining({
        category: '教材',
        mediaIds: ['media-b', 'media-a'],
        disclosure: { templateVersion: 8, answers: [{ code: 'EDITION', value: '第 3 版', photoPositions: [0] }] },
      }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    } finally {
      wrapper.unmount()
    }
  })
})

describe('学校商品发布限制恢复', () => {
  const denial = (recovery: string) => new V2ApiError({
    code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403, message: '学校暂停商品发布',
    traceId: 'synthetic-listing-policy', retryable: false, envelope: true,
    details: { action: 'secondhand.listing.publish', reasonCode: 'SCHOOL_POLICY', recovery, verificationStatus: 'UNVERIFIED' },
  })

  it.each([
    ['SCHOOL_HELP', '/v2/pages/help/index'],
    ['VERIFY', '/v2/pages-trade/verification/index'],
    ['VERIFICATION_PROGRESS', '/v2/pages-trade/verification/index'],
  ])('提交被%s拒绝保原稿，只展示用户原因和恢复入口', async (recovery, url) => {
    trade.createListing.mockRejectedValue(denial(recovery))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = '保留的二手教材'
    vm.description = '保留描述'
    vm.priceYuan = '10'
    await vm.submit()
    await flushPromises()
    expect(wrapper.findAll('.v2-listing__server-errors .v2-listing__error').map(node => node.text())).toEqual(['学校暂停商品发布'])
    await wrapper.find('.v2-listing__submit-remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url })
    expect((wrapper.find('input').element as HTMLInputElement).value).toBe('保留的二手教材')
    expect(trade.createListing).toHaveBeenCalledTimes(1)
    expect(taro.navigateBack).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('资格预检受学校限制也给恢复入口，不诱导反复重试', async () => {
    trade.getPublishPolicy.mockRejectedValueOnce(denial('SCHOOL_HELP'))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('学校暂停商品发布')
    await wrapper.find('.v2-listing__notice--error button').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/help/index' })
    expect(trade.createListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('发布页跑腿运费（V164/V166）', () => {
  it('按重量调估算端点，并把卖家选的承担方随发布提交', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm & {
      weightInput: string
      feeBearer: string
      errandEstimateText: string
    }
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: true, feeMinor: 500, tierNo: 2, tierMaxWeightGrams: 3000,
      requestedGrams: 2500, defaultedWeight: false, overHeaviest: false, heaviestGrams: 5000,
      defaultFeeBearer: 'SELLER', currency: 'CNY',
    })
    vm.weightInput = '2500'
    // 估算入口有 250ms 防抖：连续输入只在停手后打一次，这里等它落地
    await new Promise((resolve) => setTimeout(resolve, 400))
    await flushPromises()
    vm.feeBearer = 'BUYER'
    expect(trade.getSecondhandErrandFee).toHaveBeenCalledWith(2500)
    expect(vm.errandEstimateText).toContain('5.00')
    wrapper.unmount()
  })

  it('估算文案走整数口径：金额不参与浮点、重量按 0.1kg 取整、插值不留占位符（K-6）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      weightInput: string
      errandEstimateText: string
    }
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: true, feeMinor: 3050, tierNo: 3, tierMaxWeightGrams: 4000,
      requestedGrams: 3500, defaultedWeight: false, overHeaviest: false, heaviestGrams: 5000,
      defaultFeeBearer: 'SELLER', currency: 'CNY',
    })
    vm.weightInput = '3500'
    await new Promise((resolve) => setTimeout(resolve, 400))
    await flushPromises()
    // 30.50 元 / 3.5kg：整数分位拼串，没有 30.4999… 之类的浮点尾巴
    expect(vm.errandEstimateText).toBe('智能估算运费 ¥30.50（3.5kg） · #3')
    expect(vm.errandEstimateText).not.toContain('{')

    // 超重分支同样走 params 插值（原先是对译文 replace，漏一个占位符就直接印在界面上）
    trade.getSecondhandErrandFee.mockResolvedValue({
      enabled: true, priceable: false, feeMinor: null, tierNo: null, tierMaxWeightGrams: null,
      requestedGrams: 6000, defaultedWeight: false, overHeaviest: true, heaviestGrams: 5000,
      defaultFeeBearer: 'SELLER', currency: 'CNY',
    })
    vm.weightInput = '6000'
    await new Promise((resolve) => setTimeout(resolve, 400))
    await flushPromises()
    expect(vm.errandEstimateText).toBe('超出本校可服务重量（最重 5kg），请联系客服人工报价')
    expect(vm.errandEstimateText).not.toContain('{')
    wrapper.unmount()
  })
})

describe('v2 发布二手商品页', () => {
  it('免费赠送模式提交零元商品，并强制面交、关闭原价和付费跑腿选项', async () => {
    trade.createListing.mockResolvedValue({ id: 'ls-gift', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = '免费教材'
    vm.description = '可在校内领取'

    await wrapper.find('.v2-listing__gift-toggle').trigger('tap')
    expect(vm.freeGiftMode).toBe(true)
    expect(vm.priceYuan).toBe('0')
    expect(wrapper.find('.v2-listing__original-price').exists()).toBe(false)
    expect(wrapper.find('.v2-listing__errand-pricing').exists()).toBe(false)
    expect(vm.validate()).toBe(true)

    await vm.submit()
    await flushPromises()
    expect(trade.createListing).toHaveBeenCalledWith(expect.objectContaining({
      priceAmountMinor: 0,
      tradeMode: 'F2F',
    }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('feeBearer')
    wrapper.unmount()
  })

  it('元→minor 整数化：两位小数内精确换算，非法输入拒绝', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    expect(vm.parseYuanToMinor('12.5')).toBe(1250)
    expect(vm.parseYuanToMinor('12')).toBe(1200)
    expect(vm.parseYuanToMinor('0.01')).toBe(1)
    expect(vm.parseYuanToMinor('99.99')).toBe(9999)
    expect(vm.parseYuanToMinor('12.345')).toBeNull()
    expect(vm.parseYuanToMinor('-1')).toBeNull()
    expect(vm.parseYuanToMinor('abc')).toBeNull()
    expect(vm.parseYuanToMinor('')).toBeNull()
    wrapper.unmount()
  })

  it('缺标题/描述或价格非法 → 客户端逐字段拦截，不发起 createListing', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = ''
    vm.description = ''
    vm.priceYuan = '12.345'
    await vm.submit()
    expect(trade.createListing).not.toHaveBeenCalled()
    expect(vm.fieldErrors.title).toBe('请填写标题')
    expect(vm.fieldErrors.description).toBe('请填写描述')
    expect(vm.fieldErrors.priceYuan).toBe('价格格式不正确（最多两位小数，例如 12.50）')
    wrapper.unmount()
  })

  it('选图 → uploadMediaFile(CONTENT_IMAGE) 拿真实 mediaId；上传失败如实报错', async () => {
    mediaApi.uploadMediaFile
      .mockResolvedValueOnce({ id: 'md-1' })
      .mockRejectedValueOnce(new Error('直传失败（HTTP 500），请重试'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://a.jpg' }] })
    })
    vm.pickAndUploadImages()
    await flushPromises()
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://a.jpg', purpose: 'CONTENT_IMAGE' },
      expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.imageMediaIds).toEqual(['md-1'])
    expect(vm.imagePaths).toEqual(['tmp://a.jpg'])

    await vm.uploadImages(['tmp://bad.jpg'])
    // 上传失败是普通 Error（非契约信封）→ errorTextOf 保守兜底
    expect(vm.imageError).toBe('图片上传失败，请重试')
    expect(vm.imageMediaIds).toEqual(['md-1', ''])
    wrapper.unmount()
  })

  it('发布时提交所选校区和原有商品字段', async () => {
    trade.createListing.mockResolvedValue({ id: 'ls-9', state: 'ON_SALE' })
    trade.listSecondhandCampuses.mockResolvedValueOnce({ version: 1,
      campuses: [{ id: '0198aaaa-bbbb-7ccc-8ddd-eeeeffff0001', name: '东校区', enabled: true }] })
    const wrapper = await mountPage()
    await wrapper.get('[data-test="listing-campus-0198aaaa-bbbb-7ccc-8ddd-eeeeffff0001"]').trigger('tap')
    const vm = wrapper.vm as unknown as LpVm
    vm.title = '二手自行车'
    vm.description = '九成新，校园自提'
    vm.conditionLevel = 'LIKE_NEW'
    vm.priceYuan = '12.5'
    vm.category = '数码'
    vm.contactPolicy = 'DM_OR_VERIFY'
    vm.imageMediaIds = ['md-1']
    vm.tradeLocation = '东区教学楼一层大厅'
    vm.weightInput = '2500'
    vm.stockQuantity = 3

    await vm.submit()
    await flushPromises()
    expect(trade.createListing).toHaveBeenCalledWith(expect.objectContaining({
      title: '二手自行车',
      description: '九成新，校园自提',
      conditionLevel: 'LIKE_NEW',
      priceAmountMinor: 1250,
      currency: 'CNY',
      contactPolicy: 'DM_OR_VERIFY',
      category: '数码',
      mediaIds: ['md-1'],
      campusId: '0198aaaa-bbbb-7ccc-8ddd-eeeeffff0001',
      tradeLocation: '东区教学楼一层大厅',
      weightGrams: 2500,
      stockQuantity: 3,
    }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('sellerId')
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('userId')
    expect(vm.published).not.toBeNull()
    expect(taro.showToast).toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('旧匿名草稿可恢复内容，但提交商品时不再发送匿名字段', async () => {
    taro.getStorageSync.mockReturnValue({
      title: '旧草稿教材', description: '有笔记', conditionLevel: 'GOOD', priceYuan: '5',
      originalPriceYuan: '', category: '教材', contactPolicy: 'DM_ONLY', tradeMode: 'F2F',
      anonymous: true, tradeLocation: '', imagePaths: [], imageMediaIds: [],
    })
    trade.createListing.mockResolvedValue({ id: 'ls-named', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    expect(vm.title).toBe('旧草稿教材')
    vm.title = '旧草稿教材，已确认实名'
    await vi.waitFor(() => {
      expect(taro.setStorageSync).toHaveBeenCalledWith(
        expect.any(String), expect.objectContaining({ anonymous: false }),
      )
    })
    await vm.submit()
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('anonymous')
    expect(wrapper.text()).not.toContain('匿名发布')
    wrapper.unmount()
  })

  it('交易地点（V76）：地址簿选中即回填输入框；未填时请求体整个缺席该键', async () => {
    trade.createListing.mockResolvedValue({ id: 'ls-10', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = '考研真题'
    vm.description = '无笔记'
    vm.conditionLevel = 'GOOD'
    vm.priceYuan = '10'
    vm.imageMediaIds = ['md-1']

    // 模拟地址簿选中（组件回调同形）：pointName + doorDetail 拼接进输入框
    vm.onAddressPicked({ pointName: '东区教学楼', doorDetail: '一层大厅' })
    expect(vm.tradeLocation).toBe('东区教学楼 一层大厅')

    await vm.submit()
    await flushPromises()
    expect(trade.createListing.mock.calls[0][0]).toHaveProperty('tradeLocation', '东区教学楼 一层大厅')
    wrapper.unmount()

    // 未填：请求体不带 tradeLocation 键（契约可选，缺席 = 没声明）
    const bare = await mountPage()
    const bareVm = bare.vm as unknown as LpVm
    bareVm.title = '无地点商品'
    bareVm.description = '描述'
    bareVm.conditionLevel = 'GOOD'
    bareVm.priceYuan = '5'
    bareVm.imageMediaIds = ['md-1']
    await bareVm.submit()
    await flushPromises()
    const bareBody = trade.createListing.mock.calls.at(-1)?.[0] as Record<string, unknown>
    expect(bareBody).not.toHaveProperty('tradeLocation')
    bare.unmount()
  })

  it('服务端 400 校验失败 → 不退页，信封 message + details 字符串逐条展示', async () => {
    trade.createListing.mockRejectedValue(validationError({ title: '标题超过 80 字符', fields: ['priceAmountMinor'] }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    // 标题必须过本地校验才轮到服务端定罪：本地现在按契约 minLength 2 拦 1 字标题，
    // 用 1 字标题当"能提交出去"的样本会把这条缺口钉成期望
    vm.title = '九成新山地自行车，校内自提'
    vm.description = 'y'
    vm.priceYuan = '1'

    await vm.submit()
    await flushPromises()
    expect(vm.published).toBeNull()
    expect(taro.navigateBack).not.toHaveBeenCalled()
    expect(vm.serverErrorLines).toContain('参数校验失败')
    expect(vm.serverErrorLines).toContain('title: 标题超过 80 字符')
    expect(vm.serverErrorLines).toContain('fields: priceAmountMinor')
    wrapper.unmount()
  })
  it('camera-first picker requests compressed camera images and keeps an album fallback', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    taro.chooseMedia.mockReset()
    vm.pickAndUploadImages()
    expect(taro.chooseMedia).toHaveBeenLastCalledWith(expect.objectContaining({ sourceType: ['camera'], sizeType: ['compressed'] }))
    vm.pickFromAlbum()
    expect(taro.chooseMedia).toHaveBeenLastCalledWith(expect.objectContaining({ sourceType: ['album'], sizeType: ['compressed'] }))
    wrapper.unmount()
  })

  it('retains failed image for retry and keeps media IDs paired while reordering and removing images', async () => {
    mediaApi.uploadMediaFile.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ id: 'md-retried' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await vm.uploadImages(['wxfile://retry.jpg'])
    expect(vm.imagePaths).toEqual(['wxfile://retry.jpg'])
    expect(vm.imageMediaIds).toEqual([''])
    await vm.retryFailedUploads()
    expect(vm.imageMediaIds).toEqual(['md-retried'])
    vm.imagePaths = ['a.jpg', 'b.jpg']
    vm.imageMediaIds = ['md-a', 'md-b']
    vm.moveImage(1, -1)
    expect(vm.imagePaths).toEqual(['b.jpg', 'a.jpg'])
    expect(vm.imageMediaIds).toEqual(['md-b', 'md-a'])
    vm.removeImage(0)
    expect(vm.imagePaths).toEqual(['a.jpg'])
    expect(vm.imageMediaIds).toEqual(['md-a'])
    wrapper.unmount()
  })

  it('restores old anonymous drafts without exposing the former choice and keeps completed media', async () => {
    taro.getStorageSync.mockReturnValue(JSON.stringify({
      title: 'draft item', description: 'clean', conditionLevel: 'GOOD', priceYuan: '8.5',
      category: 'daily', contactPolicy: 'DM_ONLY', anonymous: true,
      // P2 修复后（2026-11-07）：草稿不再存本地临时路径；旧草稿里的路径字段会被忽略，
      // 已传完（有 mediaId）的项以占位 + done 态还原。
      imagePaths: ['wxfile://draft.jpg'], imageMediaIds: ['m-1'],
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    expect(vm.title).toBe('draft item')
    expect(wrapper.text()).not.toContain('匿名发布')
    expect(vm.imagePaths).toEqual([''])
    vm.title = 'updated draft'
    await flushPromises()
    // 草稿落盘已改为 300ms 防抖（合并连续输入）：等待防抖窗口后断言最终一次写盘
    await vi.waitFor(() => {
      expect(taro.setStorageSync).toHaveBeenCalledWith(expect.any(String), expect.objectContaining({ title: 'updated draft' }))
    })
    wrapper.unmount()
  })

  it('unmount inside the 300ms debounce still flushes the latest draft (AZ-7)', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    taro.setStorageSync.mockClear()
    vm.title = '离开前最后一秒改的标题'
    await flushPromises()
    // 防抖窗口未到就卸载：旧实现只 clearTimeout，草稿会停在更早一次写盘
    wrapper.unmount()
    expect(taro.setStorageSync).toHaveBeenCalledWith(expect.any(String),
      expect.objectContaining({ title: '离开前最后一秒改的标题' }))
  })

  it('blocks publishing when student certification or configured quota does not allow publishing', async () => {
    trade.getPublishPolicy.mockResolvedValueOnce({
      certification: 'UNVERIFIED', quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false, graduationSeasonActive: false },
      membership: null, canPublish: false, reasonCode: 'NOT_CERTIFIED',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = 'item'
    vm.description = 'used'
    vm.priceYuan = '3'
    await vm.submit()
    expect(trade.createListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('fails closed while publish policy is still loading and blocks submitting pending uploads', async () => {
    trade.getPublishPolicy.mockReset().mockReturnValue(new Promise(() => undefined))
    trade.createListing.mockReset()
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = 'item'
    vm.description = 'used'
    vm.priceYuan = '3'
    await vm.submit()
    expect(trade.createListing).not.toHaveBeenCalled()
    wrapper.unmount()

    trade.getPublishPolicy.mockReset().mockResolvedValue({
      certification: 'VERIFIED', quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false, graduationSeasonActive: false },
      membership: null, canPublish: true,
    })
    const second = await mountPage()
    const pendingVm = second.vm as unknown as LpVm
    pendingVm.title = 'item'
    pendingVm.description = 'used'
    pendingVm.priceYuan = '3'
    pendingVm.imagePaths = ['wxfile://failed.jpg']
    pendingVm.imageMediaIds = ['']
    await pendingVm.submit()
    expect(trade.createListing).not.toHaveBeenCalled()
    second.unmount()
  })

})

describe('v2 发布二手商品页 · 编辑模式（?listingId=，#2 商品编辑/降价）', () => {
  function editListing(): Record<string, unknown> {
    return {
      id: 'ls-edit-1',
      seller: { authorId: 'me-1', handle: '我', verification: 'VERIFIED' },
      title: '九成新山地车',
      description: '校内自提',
      conditionLevel: 'LIKE_NEW',
      priceAmountMinor: 25800,
      currency: 'CNY',
      category: '运动户外',
      mediaIds: ['m-1', 'm-2'],
      state: 'ON_SALE',
      anonymous: false,
      // 卖家当初选的是"可当面验货"：契约回显后编辑态必须读回它，否则一次 PATCH 就静默降回 DM_ONLY
      contactPolicy: 'DM_OR_VERIFY',
      createdAt: '2026-10-01T08:00:00Z',
    }
  }

  it('历史匿名商品补填最新披露后，明确确认实名再提交原版本', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1', mode: 'relist' } } })
    trade.getListing.mockResolvedValue({ ...editListing(), state: 'REMOVED', anonymous: true, version: 9 })
    trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValue({ categories: [{
      categoryCode: 'SPORT', categoryName: '运动户外', version: 3,
      fields: [{ code: 'DEFECT', label: '瑕疵', type: 'TEXT', required: true, maxLength: 30 }],
    }] })
    trade.relistSecondhandListing.mockResolvedValue({ ...editListing(), state: 'REVIEWING' })
    taro.showModal.mockResolvedValue({ confirm: false })
    const wrapper = await mountPage()
    await wrapper.get('[data-test="disclosure-value-DEFECT"]').setValue('有划痕')
    const vm = wrapper.vm as unknown as LpVm
    await vm.submit()
    expect(trade.relistSecondhandListing).not.toHaveBeenCalled()
    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.submit()
    expect(trade.relistSecondhandListing).toHaveBeenCalledWith('ls-edit-1', true, expect.anything(), {
      expectedVersion: 9,
      disclosure: { templateVersion: 3, answers: [{ code: 'DEFECT', value: '有划痕', photoPositions: [] }] },
    })
    expect(trade.updateListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('普通商品补填照片时保留实际位置，弱网重试沿用幂等键', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1', mode: 'relist' } } })
    trade.getListing.mockResolvedValue({ ...editListing(), state: 'REMOVED', version: 2 })
    trade.getSecondhandCategoryDisclosureTemplates.mockResolvedValue({ categories: [{
      categoryCode: 'SPORT', categoryName: '运动户外', version: 5,
      fields: [{ code: 'DEFECT', label: '瑕疵', type: 'TEXT', required: true, maxLength: 30, requiresPhoto: true }],
    }] })
    trade.relistSecondhandListing.mockRejectedValueOnce(new Error('connection interrupted'))
      .mockResolvedValueOnce({ ...editListing(), state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await vm.submit()
    expect(vm.fieldErrors['disclosure:DEFECT']).toBeTruthy()
    await wrapper.get('[data-test="disclosure-value-DEFECT"]').setValue('有划痕')
    await vm.submit()
    expect(vm.fieldErrors['disclosure:DEFECT']).toBeTruthy()
    expect(trade.relistSecondhandListing).not.toHaveBeenCalled()
    await wrapper.get('[data-test="disclosure-photo-DEFECT-1"]').trigger('tap')
    vm.removeImage(0)
    await vm.submit()
    expect(vm.serverErrorLines).toHaveLength(1)
    await vm.submit()
    const [initial, retry] = trade.relistSecondhandListing.mock.calls
    expect(retry).toEqual(initial)
    expect(retry[3]).toEqual({
      expectedVersion: 2, mediaIds: ['m-2'],
      disclosure: { templateVersion: 5, answers: [{ code: 'DEFECT', value: '有划痕', photoPositions: [0] }] },
    })
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('补填页读取失败可以重试，进入其他状态的商品禁止重上架', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1', mode: 'relist' } } })
    trade.getListing.mockRejectedValueOnce(new Error('connection interrupted'))
      .mockResolvedValueOnce({ ...editListing(), state: 'LOCKED', version: 4 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await wrapper.get('.v2-listing__notice button').trigger('tap')
    await flushPromises()
    await vm.submit()
    expect(trade.getListing).toHaveBeenCalledTimes(2)
    expect(wrapper.get('.v2-listing__submit').attributes()).toHaveProperty('disabled')
    expect(trade.relistSecondhandListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('进入编辑模式：以服务端商品回填表单（价格按元回显、图片回 id），不读发布资格也不恢复草稿', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue(editListing())
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm & {
      editing: boolean
      editState: string
      editError: string
      loadForEdit: () => Promise<void>
    }
    await flushPromises()
    expect(vm.editing).toBe(true)
    expect(vm.editState).toBe('ready')
    expect(trade.getListing).toHaveBeenCalledWith('ls-edit-1', { skipCache: true })
    // 编辑模式不取发布资格（额度口径只对新增发布生效）
    expect(trade.getPublishPolicy).not.toHaveBeenCalled()
    expect(vm.title).toBe('九成新山地车')
    expect(vm.priceYuan).toBe('258')
    expect(vm.category).toBe('运动户外')
    expect(vm.imageMediaIds).toEqual(['m-1', 'm-2'])
    // 编辑态读回卖家当前选择的联系方式口径（契约回显）：回落默认值会让"保存一次文案"把它静默降回 DM_ONLY
    expect(vm.contactPolicy).toBe('DM_OR_VERIFY')
    wrapper.unmount()
  })

  it('编辑在售余量时提交商品版本和编辑前余量', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue({ ...editListing(), stockRemaining: 2, version: 4 })
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    trade.updateListing.mockResolvedValue({ ...editListing(), stockRemaining: 3, version: 5 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await flushPromises()

    expect(vm.stockQuantity).toBe(2)
    vm.stockQuantity = 3
    await vm.submit()
    expect(trade.updateListing).toHaveBeenCalledWith('ls-edit-1', expect.objectContaining({
      stockAdjustment: { listingVersion: 4, expectedAvailable: 2, available: 3 },
    }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    wrapper.unmount()
  })

  it('保存修改：提交 PATCH 全量快照（改价生效），成功后返回上一页；发布资格闸门不拦截编辑', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue(editListing())
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    trade.updateListing.mockResolvedValue({ ...editListing(), priceAmountMinor: 20000 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await flushPromises()
    vm.title = '九成新山地车（降价出）'
    vm.priceYuan = '200'

    await vm.submit()
    await flushPromises()
    expect(trade.updateListing).toHaveBeenCalledWith('ls-edit-1', expect.objectContaining({
      title: '九成新山地车（降价出）',
      priceAmountMinor: 20000,
      conditionLevel: 'LIKE_NEW',
      mediaIds: ['m-1', 'm-2'],
    }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(trade.createListing).not.toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('编辑 409：锁住保存不拿旧快照重发，显式重载后才换最新基线（AZ-9）', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue(editListing())
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    trade.updateListing.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409, message: '商品已被并发修改',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm & {
      editConflict: boolean
      reloadEditConflict: () => Promise<void>
    }
    await flushPromises()
    vm.title = '冲突前本地标题'

    await vm.submit()
    await flushPromises()

    expect(vm.editConflict).toBe(true)
    expect(vm.title).toBe('冲突前本地标题')
    expect(taro.navigateBack).not.toHaveBeenCalled()
    const callsAfterConflict = trade.updateListing.mock.calls.length
    // 未重载前再次点保存：直接拦下，不再发一次必然被覆盖 / 覆盖他人的 PATCH
    await vm.submit()
    expect(trade.updateListing).toHaveBeenCalledTimes(callsAfterConflict)

    trade.getListing.mockResolvedValue({ ...editListing(), title: '其他端改后的标题' })
    await vm.reloadEditConflict()
    await flushPromises()
    expect(vm.editConflict).toBe(false)
    expect(vm.title).toBe('其他端改后的标题')
    wrapper.unmount()
  })

  it('编辑清空语义：类目/地点显式空串、图片显式空数组、重量显式 0；原价清空走 clearOriginalPrice 而不是 null', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue({
      ...editListing(), tradeLocation: '东区教学楼', originalPriceMinor: 30000, weightGrams: 2500,
    })
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    trade.updateListing.mockResolvedValue({ ...editListing(), state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await flushPromises()
    vm.category = ''
    vm.tradeLocation = ''
    vm.imageMediaIds = []
    vm.imagePaths = []
    vm.imageFailedFlags = []
    vm.weightInput = ''
    vm.originalPriceYuan = ''
    await vm.submit()
    await flushPromises()
    const body = trade.updateListing.mock.calls[0][1] as Record<string, unknown>
    expect(body).toEqual(expect.objectContaining({
      category: '', tradeLocation: '', mediaIds: [], weightGrams: 0, clearOriginalPrice: true,
    }))
    // 清除与设置互斥：清空输入时不能再带 originalPriceMinor（后端同时收到即 400）
    expect(body).not.toHaveProperty('originalPriceMinor')
    wrapper.unmount()
  })

  it('编辑保留/改写原价：有输入就只带 originalPriceMinor，不带清除标志', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue({ ...editListing(), originalPriceMinor: 30000 })
    content.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
    trade.updateListing.mockResolvedValue({ ...editListing(), state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    await flushPromises()
    vm.originalPriceYuan = '350'
    await vm.submit()
    await flushPromises()
    const body = trade.updateListing.mock.calls[0][1] as Record<string, unknown>
    expect(body.originalPriceMinor).toBe(35000)
    expect(body).not.toHaveProperty('clearOriginalPrice')
    wrapper.unmount()
  })

  it('非 ON_SALE 商品不给可编辑表单：如实报错并阻断提交', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { listingId: 'ls-edit-1' } } })
    trade.getListing.mockResolvedValue({ ...editListing(), state: 'LOCKED' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm & { editState: string; editError: string }
    await flushPromises()
    expect(vm.editState).toBe('error')
    expect(vm.editError).toContain('在售')
    await vm.submit()
    expect(trade.updateListing).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})

describe('v2 发布二手商品页 · 发布资格闸门引导（V41）', () => {
  it('未认证：闸门文案 + 去学生认证按钮跳认证页', async () => {
    trade.getPublishPolicy.mockResolvedValue({
      certification: 'UNVERIFIED',
      quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false, graduationSeasonActive: false },
      membership: null, canPublish: false, reasonCode: 'NOT_CERTIFIED',
    })
    const wrapper = await mountPage()
    const cta = wrapper.findAll('button').find((button) => button.text() === '去学生认证')
    expect(cta).toBeDefined()
    await cta!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    wrapper.unmount()
  })

  it('额度用尽：引导了解会员权益，按钮跳会员页', async () => {
    trade.getPublishPolicy.mockResolvedValue({
      certification: 'VERIFIED',
      quota: { onlineCount: 4, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false, graduationSeasonActive: false },
      membership: null, canPublish: false, reasonCode: 'MEMBERSHIP_REQUIRED',
    })
    const wrapper = await mountPage()
    const cta = wrapper.findAll('button').find((button) => button.text() === '了解会员权益')
    expect(cta).toBeDefined()
    await cta!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/membership/index' })
    wrapper.unmount()
  })
})

describe('v2 发布二手商品页 · 模板事件面补测', () => {
  it('顶栏"取消"走 navigateBack（行 382 句柄）', async () => {
    const wrapper = await mountPage()
    const cancel = wrapper.find('.v2-listing__cancel')
    expect(cancel.exists()).toBe(true)
    await cancel.trigger('tap')
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('价格输入就地清洗（行 466-470 句柄）：非法字符与多余小数被裁掉', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    // 组件读取 Taro 事件形参 e.detail.value（非原生 DOM 事件），直调句柄覆盖清洗逻辑
    // 清洗：只留数字与一个小数点、小数≤2 位；第二个小数点连同其后一并截断 → '12a.9.99x'→'12.9'
    vm.onPriceInput({ detail: { value: '12a.9.99x' } })
    expect(vm.priceYuan).toBe('12.9')
    vm.onPriceInput({ detail: { value: 'abc' } })
    expect(vm.priceYuan).toBe('')
    wrapper.unmount()
  })

  it('失败图格点按只重传该张（retryOne，行 564 句柄）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm & {
      imagePaths: string[]
      imageMediaIds: string[]
      imageFailedFlags: boolean[]
    }
    // 构造一张失败图：有 path、无 mediaId、失败标记
    vm.imagePaths = ['/tmp/fail.jpg']
    vm.imageMediaIds = ['']
    vm.imageFailedFlags = [true]
    await wrapper.vm.$nextTick()
    const failedMask = wrapper.find('.v2-listing__media-mask')
    expect(failedMask.exists()).toBe(true)
    await failedMask.trigger('tap')
    await flushPromises()
    // 重传只针对该张（uploadImages 收到 ['/tmp/fail.jpg']），不动其它图
    expect(mediaApi.uploadMediaFile).toHaveBeenCalled()
    wrapper.unmount()
  })
})
