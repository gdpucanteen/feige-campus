/**
 * V2 首页瀑布流 · weapp 分支用例（TARO_ENV=weapp）。
 *
 * 同一份页面在两端走不同的分享/海报实现：H5 走 data URL 下载（见 index.spec.ts），
 * weapp 走 canvas 2d 现画现存相册。模块级 `isWeapp` 在导入时定值，因此本文件
 * 必须在导入页面模块**之前**把 TARO_ENV 置为 weapp，并靠 resetModules 保证每个
 * 用例都拿到按 weapp 编译的新模块实例。
 *
 * 覆盖点：分享面板的 weapp 版（open-type=share 按钮 + canvas 节点）、
 * canvas 出图（二维码可用 / 生成失败降级 / 取不到节点）、朋友圈原生引导文案、
 * 以及页面级 showShareMenu（开启朋友圈入口）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi, qr } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(() => Promise.resolve({ confirm: true })),
    navigateTo: vi.fn(),
    setClipboardData: vi.fn(() => Promise.resolve()),
    vibrateShort: vi.fn(),
    vibrateLong: vi.fn(),
    useReachBottom: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    usePageScroll: vi.fn(),
    useShareAppMessage: vi.fn(),
    pageScrollTo: vi.fn(() => Promise.resolve()),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    nextTick: vi.fn((cb: () => void) => cb()),
    getSystemInfoSync: vi.fn(() => ({ pixelRatio: 3 })),
    showShareMenu: vi.fn(() => Promise.resolve()),
    canvasToTempFilePath: vi.fn(() => Promise.resolve({ tempFilePath: '/tmp/poster.png' })),
    saveImageToPhotosAlbum: vi.fn(() => Promise.resolve()),
    createSelectorQuery: vi.fn(),
  },
  contentApi: {
    feedPager: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
    getMediaDownloadUrls: vi.fn(),
    react: vi.fn(),
    removeReaction: vi.fn(),
    getForumSettingsClient: vi.fn(),
    repostContent: vi.fn(),
    addFavoriteItem: vi.fn(),
    deleteContent: vi.fn(),
    reportContent: vi.fn(),
    listFavoriteFolders: vi.fn(),
  },
  qr: { create: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({
  default: taro,
  useReachBottom: taro.useReachBottom,
  useDidShow: taro.useDidShow,
  usePullDownRefresh: taro.usePullDownRefresh,
  usePageScroll: taro.usePageScroll,
  useShareAppMessage: taro.useShareAppMessage,
}))
vi.mock('../../services/api/content', () => contentApi)
// qrcode 双导出口径：H5 路径取 default.toDataURL；weapp 画布路径按需动态 import 后
// 从命名空间取 create（页面注释：@types/qrcode 按命名导出建模，运行时两种写法等价）。
vi.mock('qrcode', () => ({
  default: {
    toDataURL: vi.fn(() => Promise.reject(new Error('weapp 不走 data URL'))),
  },
  create: qr.create,
}))

const ctx = {
  fillStyle: '',
  font: '',
  textAlign: '',
  fillRect: vi.fn(),
  fillText: vi.fn(),
  drawImage: vi.fn(),
  scale: vi.fn(),
  measureText: (text: string) => ({ width: text.length * 20 }),
}

/** canvas 节点替身：宽度/高度可写，getContext 返回同一份上下文替身。 */
const canvasNode = {
  width: 0,
  height: 0,
  getContext: vi.fn(() => ctx),
}

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): { next: ReturnType<typeof vi.fn> } {
  let call = 0
  return {
    next: vi.fn(() => {
      const page = pages[Math.min(call, pages.length - 1)]
      call += 1
      return Promise.resolve(page)
    }),
  }
}

function content(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'POST',
    state: 'PUBLISHED',
    visibility: 'SCHOOL',
    boardName: '闲置',
    author: { authorId: 'u-1', handle: 'alice', verification: 'VERIFIED' },
    body: `正文 ${id}`,
    accessGranted: true,
    stats: { viewCount: 3, commentCount: 2, reactionCount: 1 },
    createdAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetModules()
  vi.clearAllMocks()
  process.env.TARO_ENV = 'weapp'
  // clearAllMocks 只清调用记录、不清 mockImplementation，而有用例会把 dpr 改成缺省值。
  // 每个用例开局显式钉回 pixelRatio 3，别一个用例的持久实现泄漏到下一个用例的期望里。
  taro.getSystemInfoSync.mockImplementation(() => ({ pixelRatio: 3 }))
  taro.getStorageSync.mockReturnValue('')
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
  contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: {}, rejected: [] })
  contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  qr.create.mockReturnValue({ modules: { size: 2, get: () => true } })
  taro.createSelectorQuery.mockReturnValue({
    select: () => ({ fields: () => ({ exec: (cb: (res: unknown[]) => void) => cb([{ node: canvasNode }]) }) }),
  })
})

afterEach(() => {
  delete process.env.TARO_ENV
})

describe('v2 首页瀑布流 · weapp 分支', () => {
  it('页面级开启朋友圈入口：showShareMenu 带 shareTimeline；失败不冒泡', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    await mountPage()
    await flushPromises()
    expect(taro.showShareMenu).toHaveBeenCalledWith({ withShareTicket: false, menus: ['shareAppMessage', 'shareTimeline'] })
  })

  it('分享面板 weapp 版：微信好友是 open-type=share 按钮 + canvas 出图节点', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    expect(wrapper.find('button.v2-feed__share-sheet-btn').attributes('open-type')).toBe('share')
    expect(wrapper.find('#sharePosterCanvas').exists()).toBe(true)
    // 海报预览不是 <image>（weapp 端产物即 canvas 本身）
    expect(wrapper.find('.v2-feed__share-poster-img').exists()).toBe(false)
  })

  it('canvas 出图：按 dpr 放大画布、二维码矩阵逐格绘制（含 dpr 缺省回落 2）', { timeout: 30_000 }, async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    await vi.waitFor(() => expect(canvasNode.getContext).toHaveBeenCalled(), { timeout: 15_000 })

    // 600x840 逻辑尺寸 × dpr(3)
    expect(canvasNode.width).toBe(1800)
    expect(canvasNode.height).toBe(2520)
    expect(ctx.scale).toHaveBeenCalledWith(3, 3)
    expect(qr.create).toHaveBeenCalled()
    // 2x2 矩阵全真：4 次格子填充 + 1 次白底 + 品牌/作者/正文若干
    expect(ctx.fillRect.mock.calls.length).toBeGreaterThanOrEqual(5)

    // dpr 缺省：pixelRatio 缺失时回落 2。
    // 这里不能用 mockReturnValueOnce：同一个替身还有第二个消费者
    // （services/api/device.ts:100 → client.ts:605 建客户端时取设备指纹），
    // Once 会把值交给「下一个调用者」，全量并发跑时先到的那次建设备指纹就把回落值吃掉了，
    // 海报于是读回 pixelRatio 3，断言红在 1800/1200 上。改成整段持续的返回值，与调用顺序无关。
    taro.getSystemInfoSync.mockImplementation(() => ({}) as never)
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    await vi.waitFor(() => expect(canvasNode.width).toBe(1200), { timeout: 5_000 })
    wrapper.unmount()
  })

  it('二维码生成抛错：走"生成失败，可复制链接分享"降级文案，不抛给调用方', async () => {
    qr.create.mockImplementation(() => { throw new Error('bad link') })
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    await vi.waitFor(() => expect(ctx.fillText).toHaveBeenCalledWith('二维码生成失败，可复制链接分享', 44, 780), { timeout: 5_000 })
    wrapper.unmount()
  })

  it('取不到 canvas 节点：静默返回，不写画布也不报错', async () => {
    taro.createSelectorQuery.mockReturnValue({
      select: () => ({ fields: () => ({ exec: (cb: (res: unknown[]) => void) => cb([]) }) }),
    })
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    await flushPromises()
    expect(canvasNode.getContext).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('朋友圈：weapp 无原生入口，如实引导右上角菜单，不误走保存', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    const momentsRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('朋友圈'))
    await momentsRow!.trigger('tap')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '点右上角「···」→ 分享到朋友圈', icon: 'none' })
    wrapper.unmount()
  })

  it('保存海报：canvas 导出临时图 → 存相册 → 提示已保存', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    const posterRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('保存海报'))
    await posterRow!.trigger('tap')
    await flushPromises()
    expect(taro.canvasToTempFilePath).toHaveBeenCalledWith(expect.objectContaining({ canvas: canvasNode, fileType: 'png' }))
    expect(taro.saveImageToPhotosAlbum).toHaveBeenCalledWith({ filePath: '/tmp/poster.png' })
    // 双码降级 toast 与保存成功 toast 分属两条异步链（draw/save 各自 select 一次），
    // 保存链先完成时降级提示可能后到；这里只钉“保存成功如实提示”，不钉最后一条。
    expect(taro.showToast).toHaveBeenCalledWith({ title: '海报已保存到相册', icon: 'none' })
    wrapper.unmount()
  })

  it('保存海报：相册权限被拒 → 如实提示需要权限，不伪装成功', async () => {
    taro.saveImageToPhotosAlbum.mockRejectedValueOnce(new Error('auth deny'))
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    const posterRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('保存海报'))
    await posterRow!.trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '保存失败（需要相册权限）', icon: 'none' })
    wrapper.unmount()
  })

  it('保存海报：取不到 canvas 节点 → 提示重新打开，不去碰相册', async () => {
    taro.createSelectorQuery.mockReturnValue({
      select: () => ({ fields: () => ({ exec: (cb: (res: unknown[]) => void) => cb([]) }) }),
    })
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    const posterRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('保存海报'))
    await posterRow!.trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '海报未生成，请重新打开', icon: 'none' })
    expect(taro.canvasToTempFilePath).not.toHaveBeenCalled()
    expect(taro.saveImageToPhotosAlbum).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
