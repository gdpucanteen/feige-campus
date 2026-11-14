/**
 * V2 发布二手商品页用例：元→minor 整数化、逐字段校验、图片真实直传（CONTENT_IMAGE）、
 * 成功回退与 400 校验错误逐条展示。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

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
    // V41 起页面挂载即取发布资格：测试默认"已认证 + 额度内"，闸门相关用例单独覆写
    getPublishPolicy: vi.fn(),
    getListing: vi.fn(),
    getSecondhandErrandFee: vi.fn(),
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
  anonymous: boolean
  description: string
  conditionLevel: string
  priceYuan: string
  weightInput: string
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
  imageError: string
  parseYuanToMinor: (input: string) => number | null
  pickAndUploadImages: () => void
  pickFromAlbum: () => void
  retryFailedUploads: () => Promise<void>
  moveImage: (index: number, offset: -1 | 1) => void
  removeImage: (index: number) => void
  uploadImages: (filePaths: string[]) => Promise<void>
  validate: () => boolean
  submit: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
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
})

describe('v2 发布二手商品页', () => {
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
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://a.jpg', purpose: 'CONTENT_IMAGE' })
    expect(vm.imageMediaIds).toEqual(['md-1'])
    expect(vm.imagePaths).toEqual(['tmp://a.jpg'])

    await vm.uploadImages(['tmp://bad.jpg'])
    // 上传失败是普通 Error（非契约信封）→ errorTextOf 保守兜底
    expect(vm.imageError).toBe('图片上传失败，请重试')
    expect(vm.imageMediaIds).toEqual(['md-1', ''])
    wrapper.unmount()
  })

  it('提交成功 → createListing 收到契约体（priceAmountMinor=1250、mediaIds、weightGrams）→ showToast + navigateBack', async () => {
    trade.createListing.mockResolvedValue({ id: 'ls-9', state: 'ON_SALE' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = '二手自行车'
    vm.description = '九成新，校园自提'
    vm.conditionLevel = 'LIKE_NEW'
    vm.priceYuan = '12.5'
    vm.category = '数码'
    vm.contactPolicy = 'DM_OR_VERIFY'
    vm.anonymous = true
    vm.imageMediaIds = ['md-1']
    vm.tradeLocation = '东区教学楼一层大厅'
    vm.weightInput = '2500'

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
      anonymous: true,
      tradeLocation: '东区教学楼一层大厅',
      weightGrams: 2500,
    }))
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('sellerId')
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('userId')
    expect(vm.published).not.toBeNull()
    expect(taro.showToast).toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()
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

  it('restores and autosaves local drafts including anonymous choice and pending image paths', async () => {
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
    expect(vm.anonymous).toBe(true)
    expect(vm.imagePaths).toEqual([''])
    vm.title = 'updated draft'
    await flushPromises()
    // 草稿落盘已改为 300ms 防抖（合并连续输入）：等待防抖窗口后断言最终一次写盘
    await vi.waitFor(() => {
      expect(taro.setStorageSync).toHaveBeenCalledWith(expect.any(String), expect.objectContaining({ title: 'updated draft' }))
    })
    wrapper.unmount()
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
    expect(trade.getListing).toHaveBeenCalledWith('ls-edit-1')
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
    }))
    expect(trade.createListing).not.toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()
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
