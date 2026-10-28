/**
 * V2 首页深层补测（覆盖率棘轮第二轮）：
 *  - 转发附言三分支：空附言拦截（"转发必须填写附言"）→ 带附言成功（repostContent 被调 + 关闭弹层）
 *    → 失败 toast；
 *  - 已转发过的卡片再点转发 → "已转发过这条内容"，不重复请求。
 * 不改变业务行为，只补未覆盖分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { resetReactionKindSettings } from '../shared/reaction-kinds'
import { forgetFeedScroll } from '../shared/feed-scroll-memory'

const { taro, contentApi } = vi.hoisted(() => ({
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
    pageScrollTo: vi.fn(() => Promise.resolve()),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    useShareAppMessage: vi.fn(),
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
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: taro.stopPullDownRefresh, pageScrollTo: taro.pageScrollTo },
  useReachBottom: taro.useReachBottom,
  useDidShow: taro.useDidShow,
  usePullDownRefresh: taro.usePullDownRefresh,
  usePageScroll: taro.usePageScroll,
  useShareAppMessage: taro.useShareAppMessage,
}))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('qrcode', () => ({
  default: {
    toDataURL: vi.fn(() => Promise.reject(new Error('qr unavailable'))),
    create: vi.fn(() => { throw new Error('qr unavailable') }),
  },
}))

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

async function mountFeed(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type FeedVm = {
  items: Record<string, unknown>[]
  openRepostSheet: (item: Record<string, unknown>) => void
  confirmRepost: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
  contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: {}, rejected: [] })
  contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  forgetFeedScroll()
})

describe('v2 首页深层 · 转发附言', () => {
  it('空附言拦截 → 带附言成功 → 失败 toast', async () => {
    contentApi.feedPager.mockReturnValue({ next: vi.fn(() => Promise.resolve({ items: [content('c-r1')], hasMore: false })) })
    contentApi.repostContent.mockResolvedValue({ id: 'repost-1' })
    const wrapper = await mountFeed()
    const vm = wrapper.vm as unknown as FeedVm
    const item = vm.items[0] ?? {}

    await vm.openRepostSheet(item)
    await flushPromises()

    // 空附言 → 拦截
    await vm.confirmRepost()
    await flushPromises()
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '转发必须填写附言' }))

    // 填附言 → 成功
    const editor = wrapper.find('textarea')
    expect(editor.exists()).toBe(true)
    await editor.setValue('好帖转了')
    await vm.confirmRepost()
    await flushPromises()
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-r1', { rootContentId: 'c-r1', comment: '好帖转了' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已转发到我的主页' }))
    wrapper.unmount()
  })

  it('转发失败 → toast "转发失败，请稍后重试"', async () => {
    contentApi.feedPager.mockReturnValue({ next: vi.fn(() => Promise.resolve({ items: [content('c-r3')], hasMore: false })) })
    contentApi.repostContent.mockRejectedValue(new Error('boom'))
    const wrapper = await mountFeed()
    const vm = wrapper.vm as unknown as FeedVm
    await vm.openRepostSheet(vm.items[0] ?? {})
    await flushPromises()
    const editor = wrapper.find('textarea')
    await editor.setValue('失败路径')
    await vm.confirmRepost()
    await flushPromises()
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-r3', { rootContentId: 'c-r3', comment: '失败路径' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '转发失败，请稍后重试' }))
    wrapper.unmount()
  })

  it('已转发过的卡片再点 → toast "已转发过这条内容"，不发请求', async () => {
    contentApi.feedPager.mockReturnValue({ next: vi.fn(() => Promise.resolve({ items: [content('c-r2', { __reposted: true })], hasMore: false })) })
    const wrapper = await mountFeed()
    const vm = wrapper.vm as unknown as FeedVm
    await vm.openRepostSheet(vm.items[0] ?? {})
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已转发过这条内容' }))
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
