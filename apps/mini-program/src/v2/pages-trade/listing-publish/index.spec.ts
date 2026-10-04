/**
 * V2 发布二手商品页用例：元→minor 整数化、逐字段校验、图片真实直传（CONTENT_IMAGE）、
 * 成功回退与 400 校验错误逐条展示。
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
    TRADE_PATHS: { listings: '/api/v2/secondhand/listings' },
    createListing: vi.fn(),
    // V41 起页面挂载即取发布资格：测试默认"已认证 + 额度内"，闸门相关用例单独覆写
    getPublishPolicy: vi.fn(),
  },
  mediaApi: {
    uploadMediaFile: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => trade)
vi.mock('../../services/api/media', () => mediaApi)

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
  category: string
  contactPolicy: string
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
  trade.getPublishPolicy.mockResolvedValue({
    certification: 'VERIFIED',
    quota: { onlineCount: 0, freeQuota: 4, memberBonusQuota: 0, effectiveQuota: 4, unlimited: false,
      graduationSeasonActive: false },
    membership: null,
    canPublish: true,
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

  it('提交成功 → createListing 收到契约体（priceAmountMinor=1250、mediaIds）→ showToast + navigateBack', async () => {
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
    }))
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('sellerId')
    expect(trade.createListing.mock.calls[0][0]).not.toHaveProperty('userId')
    expect(vm.published).not.toBeNull()
    expect(taro.showToast).toHaveBeenCalled()
    expect(taro.navigateBack).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('服务端 400 校验失败 → 不退页，信封 message + details 字符串逐条展示', async () => {
    trade.createListing.mockRejectedValue(validationError({ title: '标题超过 64 字符', fields: ['priceAmountMinor'] }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    vm.title = 'x'
    vm.description = 'y'
    vm.priceYuan = '1'

    await vm.submit()
    await flushPromises()
    expect(vm.published).toBeNull()
    expect(taro.navigateBack).not.toHaveBeenCalled()
    expect(vm.serverErrorLines).toContain('参数校验失败')
    expect(vm.serverErrorLines).toContain('title: 标题超过 64 字符')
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
      imagePaths: ['wxfile://draft.jpg'], imageMediaIds: [''],
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LpVm
    expect(vm.title).toBe('draft item')
    expect(vm.anonymous).toBe(true)
    expect(vm.imagePaths).toEqual(['wxfile://draft.jpg'])
    vm.title = 'updated draft'
    await flushPromises()
    expect(taro.setStorageSync).toHaveBeenCalledWith(expect.any(String), expect.objectContaining({ title: 'updated draft' }))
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
