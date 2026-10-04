/**
 * V2 首页瀑布流用例：三 Tab 切换、游标加载更多、访问策略占位（accessGranted=false）、五态、
 * 点赞真调 react/removeReaction（乐观更新 + 失败回滚）、作者跳用户主页、评论图标进详情、卡片首图。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showActionSheet: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
    useDidShow: vi.fn(),
    usePullDownRefresh: vi.fn(),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
  },
  contentApi: {
    feedPager: vi.fn(),
    getMediaDownloadUrl: vi.fn(),
    react: vi.fn(),
    removeReaction: vi.fn(),
    repostContent: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: taro.stopPullDownRefresh },
  useReachBottom: taro.useReachBottom,
  useDidShow: taro.useDidShow,
  usePullDownRefresh: taro.usePullDownRefresh,
  useShareAppMessage: vi.fn(),
}))
vi.mock('../../services/api/content', () => contentApi)

function makePager(pages: Array<{ items: unknown[]; hasMore: boolean }>): {
  next: ReturnType<typeof vi.fn>
} {
  let call = 0
  return {
    next: vi.fn(() => {
      const page = pages[Math.min(call, pages.length - 1)]
      call += 1
      return Promise.resolve(page)
    }),
  }
}

/** 手工了结的 promise：用于「请求在飞」这类需要显式放行的用例。 */
function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolve: (value: T) => void = () => undefined
  const promise = new Promise<T>((res) => { resolve = res })
  return { promise, resolve }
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
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

// 微信端是本页的主目标平台，转发/引用的 ActionSheet + editable 弹窗都只在 weapp 分支存在；
// 默认按 weapp 跑，H5 分支单独用一条用例钉住（afterEach 还原，避免污染别的文件）
const taroEnvBefore = process.env.TARO_ENV
beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  process.env.TARO_ENV = 'weapp'
})
afterEach(() => {
  process.env.TARO_ENV = taroEnvBefore
})

describe('v2 首页瀑布流', () => {
  it('首屏成功 → success；accessGranted=false 渲染认证引导而不是正文', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1'), content('c-2', { accessGranted: false, body: '机密' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; items: unknown[]; bodyOf: (item: { body?: string; excerpt?: string; accessGranted?: boolean }) => string }
    expect(vm.state).toBe('success')
    expect(vm.items).toHaveLength(2)
    expect(vm.bodyOf({ accessGranted: false, body: '机密' })).toBe('完成学生认证后可查看')
    expect(wrapper.text()).not.toContain('机密')
    // 分享是 open-type=share 的真按钮（论坛审查 Phase 2：此前"↗ 分享"是死文案）
    expect(wrapper.find('.v2-feed__share-btn').attributes('open-type')).toBe('share')
    wrapper.unmount()
  })

  it('空结果 → empty；网络中断 → error 与网络文案', async () => {
    contentApi.feedPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    empty.unmount()

    const failingPager = { next: vi.fn(() => Promise.reject(new NetworkError('断网'))) }
    contentApi.feedPager.mockReturnValueOnce(failingPager)
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()
  })

  it('加载更多：hasMore=true 时追加成功；翻页失败只提示不丢已有列表', async () => {
    const pager = makePager([
      { items: [content('c-1')], hasMore: true },
      { items: [content('c-2')], hasMore: false },
    ])
    contentApi.feedPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      exhausted: boolean
      loadingMore: boolean
      loadMore: () => Promise<void>
    }
    expect(vm.exhausted).toBe(false)

    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    expect(vm.exhausted).toBe(true)

    // exhausted 后不再发请求
    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()

    const errorPager = { next: vi.fn().mockResolvedValueOnce({ items: [content('c-1')], hasMore: true }).mockRejectedValueOnce(new NetworkError('断网')) }
    contentApi.feedPager.mockReturnValue(errorPager)
    const failing = await mountPage()
    const failingVm = failing.vm as unknown as { moreError: string; items: Array<{ id: string }>; loadMore: () => Promise<void> }
    await failingVm.loadMore()
    expect(failingVm.moreError).toBe('网络不稳定，请检查网络后重试')
    expect(failingVm.items.map((item) => item.id)).toEqual(['c-1'])
    failing.unmount()
  })

  it('切 Tab 重建游标：feedPager 收到新 tab，列表回到新 Tab 的第一页', async () => {
    const recommendPager = makePager([{ items: [content('c-r')], hasMore: false }])
    const schoolPager = makePager([{ items: [content('c-s')], hasMore: false }])
    contentApi.feedPager.mockReturnValueOnce(recommendPager).mockReturnValueOnce(schoolPager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activeTab: string; items: Array<{ id: string }>; switchTab: (tab: 'SCHOOL') => Promise<void> }

    await vm.switchTab('SCHOOL')
    expect(contentApi.feedPager).toHaveBeenCalledTimes(2)
    expect(contentApi.feedPager.mock.calls[1][0]).toMatchObject({ tab: 'SCHOOL' })
    expect(vm.items.map((item) => item.id)).toEqual(['c-s'])
    wrapper.unmount()
  })

  it('竞态防护：慢的旧 Tab 响应晚于新 Tab 返回时，不得覆盖新列表', async () => {
    // 旧 Tab 的响应挂起，新 Tab 立即返回
    let resolveOld: (page: { items: unknown[]; hasMore: boolean }) => void = () => undefined
    const oldPager = { next: vi.fn(() => new Promise<{ items: unknown[]; hasMore: boolean }>((resolve) => { resolveOld = resolve })) }
    const schoolPager = makePager([{ items: [content('c-school')], hasMore: false }])
    contentApi.feedPager.mockReturnValueOnce(oldPager).mockReturnValueOnce(schoolPager)

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; switchTab: (tab: 'SCHOOL') => Promise<void> }

    const switchPromise = vm.switchTab('SCHOOL')
    await flushPromises()
    expect(vm.items.map((item) => item.id)).toEqual(['c-school'])

    // 旧 Tab 的响应此刻才回来：不得把 RECOMMEND 的结果写进 SCHOOL 列表
    resolveOld({ items: [content('c-stale')], hasMore: false })
    await flushPromises()
    await switchPromise
    expect(vm.items.map((item) => item.id)).toEqual(['c-school'])
    expect((vm as unknown as { state: string }).state).toBe('success')
    wrapper.unmount()
  })

  it('竞态防护：Tab 切换后在飞的 loadMore 旧分页不得追加进新列表', async () => {
    let resolveMore: (page: { items: unknown[]; hasMore: boolean }) => void = () => undefined
    const oldPager = {
      next: vi.fn()
        .mockResolvedValueOnce({ items: [content('c-old-1')], hasMore: true })
        // 旧 Tab 的第二页挂起（不 await，模拟慢网）
        .mockImplementationOnce(() => new Promise<{ items: unknown[]; hasMore: boolean }>((resolve) => { resolveMore = resolve })),
    }
    contentApi.feedPager.mockReturnValueOnce(oldPager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; loadMore: () => Promise<void>; switchTab: (tab: 'FOLLOWING') => Promise<void> }
    expect(vm.items.map((item) => item.id)).toEqual(['c-old-1'])

    const pending = vm.loadMore()
    await flushPromises()

    // 期间切走：新 Tab 立即返回
    contentApi.feedPager.mockReturnValueOnce(makePager([{ items: [content('c-new')], hasMore: false }]))
    const switchPromise = vm.switchTab('FOLLOWING')
    await flushPromises()
    expect(vm.items.map((item) => item.id)).toEqual(['c-new'])

    // 旧 Tab 的第二页此刻才回来：不得追加
    resolveMore({ items: [content('c-stale-more')], hasMore: false })
    await flushPromises()
    await pending
    await switchPromise
    expect(vm.items.map((item) => item.id)).toEqual(['c-new'])
    wrapper.unmount()
  })

  it('点赞：乐观 +1 并真调 react(CONTENT/LIKE)；失败回滚计数并 toast 服务端文案', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValueOnce({ id: 'r-1', targetType: 'CONTENT', targetId: 'c-1', kind: 'LIKE', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      reactionIds: Record<string, string>
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await vm.toggleLike(vm.items[0])
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'c-1', kind: 'LIKE' })
    expect(vm.items[0].stats?.reactionCount).toBe(2)
    expect(vm.reactionIds['c-1:LIKE']).toBe('r-1')
    wrapper.unmount()

    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockRejectedValueOnce(new V2ApiError({
      code: 'REACTION_DUPLICATE', number: 10_409, httpStatus: 409,
      message: '已赞过', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const failing = await mountPage()
    const failingVm = failing.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await failingVm.toggleLike(failingVm.items[0])
    expect(failingVm.items[0].stats?.reactionCount).toBe(1)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已赞过', icon: 'none' })
    failing.unmount()
  })

  it('已赞（会话内）再点 → removeReaction(reactionId) 取消赞，计数 -1', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValue({ id: 'r-9', targetType: 'CONTENT', targetId: 'c-1', kind: 'LIKE', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.removeReaction.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      likedOf: (item: { id: string }) => boolean
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await vm.toggleLike(vm.items[0])
    expect(vm.likedOf(vm.items[0])).toBe(true)
    await vm.toggleLike(vm.items[0])
    expect(contentApi.removeReaction).toHaveBeenCalledWith('r-9')
    expect(vm.items[0].stats?.reactionCount).toBe(1)
    expect(vm.likedOf(vm.items[0])).toBe(false)
    wrapper.unmount()
  })

  it('表态面板：长按点赞键弹出，选 AGREE 档真调 react(kind=AGREE) 且关闭面板', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValueOnce({ id: 'r-2', targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      reactionTarget: unknown
      reactionIds: Record<string, string>
      openReactionPanel: (item: { id: string }) => void
      closeReactionPanel: () => void
      pickReaction: (kind: string) => Promise<void>
    }
    vm.openReactionPanel(vm.items[0])
    expect(vm.reactionTarget).not.toBeNull()
    await vm.pickReaction('AGREE')
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE' })
    expect(vm.reactionIds['c-1:AGREE']).toBe('r-2')
    expect(vm.reactionTarget).toBeNull()
    wrapper.unmount()
  })

  it('表态面板：同一档再选 = 取消（removeReaction），失败回滚计数且面板保持打开', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValueOnce({ id: 'r-2', targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE', createdAt: '2026-09-20T08:00:00Z' })
    contentApi.removeReaction.mockResolvedValueOnce(undefined)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      reactionTarget: unknown
      reactionIds: Record<string, string>
      openReactionPanel: (item: { id: string }) => void
      pickReaction: (kind: string) => Promise<void>
    }
    vm.openReactionPanel(vm.items[0])
    await vm.pickReaction('AGREE')
    expect(vm.reactionIds['c-1:AGREE']).toBe('r-2')

    // 再选同档 → 取消
    vm.openReactionPanel(vm.items[0])
    await vm.pickReaction('AGREE')
    expect(contentApi.removeReaction).toHaveBeenCalledWith('r-2')
    expect(vm.reactionIds['c-1:AGREE']).toBeUndefined()
    expect(vm.reactionTarget).toBeNull()

    // 失败分支：计数回滚、面板不关
    contentApi.react.mockRejectedValueOnce(new V2ApiError({
      code: 'REACTION_DUPLICATE', number: 10_409, httpStatus: 409,
      message: '已赞过', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    vm.openReactionPanel(vm.items[0])
    await vm.pickReaction('INSIGHTFUL')
    expect(vm.items[0].stats?.reactionCount).toBe(1)
    expect(vm.reactionTarget).not.toBeNull()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已赞过', icon: 'none' })
    wrapper.unmount()
  })

  it('作者可点进用户主页；匿名作者不可跳转', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1'), content('c-2', { author: { authorId: 'alias-1', handle: '匿名同学', anonymous: true } })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; author?: { authorId?: string; anonymous?: boolean } }>
      canOpenAuthor: (item: { author?: { authorId?: string; anonymous?: boolean } }) => boolean
      openAuthor: (item: { author?: { authorId?: string; anonymous?: boolean } }) => void
    }
    vm.openAuthor(vm.items[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=u-1' })
    expect(vm.canOpenAuthor(vm.items[1])).toBe(false)
    vm.openAuthor(vm.items[1])
    expect(taro.navigateTo).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('评论图标点击 → 进内容详情页', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openDetail: (id: string) => void }
    vm.openDetail('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    wrapper.unmount()
  })

  it('卡片带 mediaIds → 首图经 getMediaDownloadUrl 换链接渲染；无媒体不渲染', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] }), content('c-2')], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockResolvedValue({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' })
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')
    expect(wrapper.find('.v2-feed__post-cover').attributes('src')).toBe('https://cdn.example.com/m-1?sig=1')
    wrapper.unmount()

    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-3')], hasMore: false }]))
    const noMedia = await mountPage()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledTimes(1)
    expect(noMedia.find('.v2-feed__post-cover').exists()).toBe(false)
    noMedia.unmount()
  })

  // ---------- 媒体呈现（规格书 §3：单图限高不限宽、多图等高横向胶片条、无宫格、无 +N 蒙层）----------

  it('五图卡片 → 一条横向胶片条含全部五格，且不出现宫格类与 +N 蒙层', async () => {
    const many = ['m-1', 'm-2', 'm-3', 'm-4', 'm-5']
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: many })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockImplementation((id: string) =>
      Promise.resolve({ mediaId: id, url: `https://cdn.example.com/${id}`, expiresAt: '2026-09-20T09:00:00Z' }),
    )
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-feed__strip-cell')).toHaveLength(5)
    expect(wrapper.find('.v2-feed__strip').exists()).toBe(true)
    // 旧形状必须彻底消失：2×2 宫格、三列 + 蒙层、以及任何 v2-feed__grid* 类
    expect(wrapper.find('.v2-feed__grid').exists()).toBe(false)
    expect(wrapper.find('.v2-feed__grid-more').exists()).toBe(false)
    expect(wrapper.html()).not.toContain('v2-feed__grid')
    wrapper.unmount()
  })

  it('两图卡片 → 走同一条胶片条且两格都在（不再折成双列宫格）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1', 'm-2'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockImplementation((id: string) =>
      Promise.resolve({ mediaId: id, url: `https://cdn.example.com/${id}`, expiresAt: '2026-09-20T09:00:00Z' }),
    )
    const wrapper = await mountPage()
    expect(wrapper.findAll('.v2-feed__strip-cell')).toHaveLength(2)
    expect(wrapper.find('.v2-feed__strip').exists()).toBe(true)
    expect(wrapper.find('.v2-feed__post-cover').exists()).toBe(false)
    wrapper.unmount()
  })

  it('单图卡片 → 限高不限宽的单图容器，不进胶片条', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockResolvedValue({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1', expiresAt: '2026-09-20T09:00:00Z' })
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-feed__strip').exists()).toBe(false)
    expect(wrapper.find('.v2-feed__post-cover').exists()).toBe(true)
    wrapper.unmount()
  })

  // ---------- 时间即链接（规格书 §13 第 1 条）----------

  it('点时间戳进原帖详情，而不是进作者主页', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-time-1')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__post-time').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-time-1' })
    expect(taro.navigateTo).not.toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=u-1' })
    wrapper.unmount()
  })

  // ---------- 转发位（Threads 操作行第四键：赞/回复/转发/分享）----------

  it('转发位：卡片渲染转发键与 repostCount，ActionSheet 选「转发」→ repostContent(id,{rootContentId}) 且计数乐观 +1', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { stats: { commentCount: 2, reactionCount: 1, repostCount: 4 } })], hasMore: false },
    ]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    contentApi.repostContent.mockResolvedValue({ id: 'c-repost-1' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    expect(wrapper.find('.v2-feed__act-repost').exists()).toBe(true)
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-1', { rootContentId: 'c-1' })
    expect(vm.items[0].stats?.repostCount).toBe(5)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已转发', icon: 'none' })
    wrapper.unmount()
  })

  it('转发链：转发的是别人的转发 → rootContentId 取 repostRoot，与服务端按根聚合口径一致', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-2', { repostOf: 'c-1', repostRoot: 'root-9' })], hasMore: false },
    ]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    contentApi.repostContent.mockResolvedValue({ id: 'c-repost-2' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-2', { rootContentId: 'root-9' })
    wrapper.unmount()
  })

  it('引用转发：ActionSheet 第二项 → editable 弹窗按语随 comment 下发，成功 toast「已引用转发」', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 1 })
    taro.showModal.mockResolvedValue({ confirm: true, content: '这句写得实在' })
    contentApi.repostContent.mockResolvedValue({ id: 'c-repost-3' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-1', { rootContentId: 'c-1', comment: '这句写得实在' })
    expect(vm.items[0].stats?.repostCount).toBe(1)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已引用转发', icon: 'none' })
    wrapper.unmount()
  })

  it('引用转发：空按语与超长按语都不发起请求（契约 comment maxLength=2000，按码点预检）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1'), content('c-2'), content('c-3')], hasMore: false },
    ]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 1 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    taro.showModal.mockResolvedValue({ confirm: true, content: '   ' })
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '引用需要写一句话', icon: 'none' })
    expect(vm.items[0].stats?.repostCount).toBeUndefined()

    taro.showModal.mockResolvedValue({ confirm: true, content: '长'.repeat(2001) })
    await vm.repostFromFeed(vm.items[1])
    expect(contentApi.repostContent).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true, content: '🧋'.repeat(2000) })
    await vm.repostFromFeed(vm.items[2])
    expect(contentApi.repostContent).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('转发：弹窗取消（confirm=false）不发请求；转发失败只回滚计数并 toast 服务端文案', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { stats: { commentCount: 2, reactionCount: 1, repostCount: 4 } }), content('c-2', { stats: { commentCount: 1, reactionCount: 0, repostCount: 0 } })], hasMore: false },
    ]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 1 })
    taro.showModal.mockResolvedValue({ confirm: false, content: '' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    expect(vm.items[0].stats?.repostCount).toBe(4)

    contentApi.repostContent.mockRejectedValueOnce(new V2ApiError({
      code: 'CONTENT_NOT_FOUND', number: 10_404, httpStatus: 404,
      message: '内容已被作者删除', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    // 失败分支走「转发」（第一项）：上一段的 confirm=false 只作用于取消那一次调用
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    await vm.repostFromFeed(vm.items[1])
    expect(contentApi.repostContent).toHaveBeenCalledTimes(1)
    expect(vm.items[1].stats?.repostCount).toBe(0)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '内容已被作者删除', icon: 'none' })
    wrapper.unmount()
  })

  it('转发：取消 ActionSheet 不是失败——不发请求、不 toast、计数不动', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { stats: { commentCount: 2, reactionCount: 1, repostCount: 7 } })], hasMore: false },
    ]))
    taro.showActionSheet.mockRejectedValue({ errMsg: 'showActionSheet:fail cancel' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    expect(taro.showToast).not.toHaveBeenCalled()
    expect(vm.items[0].stats?.repostCount).toBe(7)
    wrapper.unmount()
  })

  it('转发：同一卡片在飞时重复点击不再发第二条请求', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    taro.showActionSheet.mockResolvedValue({ tapIndex: 0 })
    const pending = deferred<{ id: string }>()
    contentApi.repostContent.mockImplementation(() => pending.promise)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    const first = vm.repostFromFeed(vm.items[0])
    await vi.waitFor(() => expect(contentApi.repostContent).toHaveBeenCalledTimes(1))
    await vm.repostFromFeed(vm.items[0])
    expect(contentApi.repostContent).toHaveBeenCalledTimes(1)
    expect(vm.items[0].stats?.repostCount).toBe(1)
    pending.resolve({ id: 'c-repost-4' })
    await first
    expect(vm.items[0].stats?.repostCount).toBe(1)
    wrapper.unmount()
  })

  it('H5 端：showModal 没有 editable，转发键直转且不弹选单（不给按不动的引用档）', async () => {
    process.env.TARO_ENV = 'h5'
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.repostContent.mockResolvedValue({ id: 'c-repost-h5' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { repostCount?: number } }>
      repostFromFeed: (item: { id: string }) => Promise<void>
    }
    await vm.repostFromFeed(vm.items[0])
    expect(taro.showActionSheet).not.toHaveBeenCalled()
    expect(taro.showModal).not.toHaveBeenCalled()
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-1', { rootContentId: 'c-1' })
    expect(vm.items[0].stats?.repostCount).toBe(1)
    wrapper.unmount()
  })
})
