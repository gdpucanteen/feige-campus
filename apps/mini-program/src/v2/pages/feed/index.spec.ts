/**
 * V2 首页瀑布流用例：三 Tab 切换、游标加载更多、访问策略占位（accessGranted=false）、五态、
 * 点赞真调 react/removeReaction（乐观更新 + 失败回滚）、作者跳用户主页、评论图标进详情、卡片首图。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetReactionKindSettings } from '../shared/reaction-kinds'

const { taro, contentApi, identity } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(() => Promise.resolve({ confirm: true })),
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
    getForumSettingsClient: vi.fn(),
    repostContent: vi.fn(),
    getUserRelationship: vi.fn(),
    setFollow: vi.fn(),
    deleteContent: vi.fn(),
  },
  identity: {
    me: vi.fn(),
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
vi.mock('../../services/api/identity', () => identity)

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

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
  // 档位设置 loader 是会话级单例：每个用例前重置缓存并给全默认响应
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
  // 本人视角：默认 me() 返回 u-self，快速关注徽章据此排除自己作者
  identity.me.mockResolvedValue({ userId: 'u-self', handle: 'me', verification: 'VERIFIED' })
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
    // 分享入口：卡片钮弹分享面板；面板含 微信好友/朋友圈/保存海报/复制链接 四行（论坛审查 Phase 2：此前"↗ 分享"是死文案）
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    const shareLabels = wrapper.findAll('.feige-sheet__label').map((l) => l.text())
    expect(shareLabels.some((t) => t.includes('微信好友'))).toBe(true)
    expect(shareLabels.some((t) => t.includes('朋友圈'))).toBe(true)
    expect(shareLabels.some((t) => t.includes('保存海报'))).toBe(true)
    expect(shareLabels.some((t) => t.includes('复制链接'))).toBe(true)
    wrapper.unmount()
  })

  it('话题 chips：列表项带 topics 时渲染 # 话题名，tap 进话题流（stop 冒泡不触发卡片详情）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', {
        topics: [{ id: 't-1', name: '校园树洞' }],
      }), content('c-2')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openTopic: (id: string, name: string) => void }
    expect(wrapper.text()).toContain('# 校园树洞')
    expect(wrapper.findAll('.v2-feed__post-topic')).toHaveLength(1)

    vm.openTopic('t-1', '校园树洞')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/topic-feed/index?id=t-1&name=' + encodeURIComponent('校园树洞'),
    })
    wrapper.unmount()
  })

  it('转发（运行后端口径：必带附言）：↻ 弹附言面板，空附言拦截，带附言确认后立即执行', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-r')], hasMore: false },
    ]))
    contentApi.repostContent.mockResolvedValue({ id: 'ct-repost', kind: 'REPOST' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      openRepostSheet: (item: { id: string }) => void
      confirmRepost: () => Promise<void>
      repostSheetOpen: boolean
      repostComment: string
      repostedOf: (item: { id: string }) => boolean
    }
    // 第一步：点 ↻ 弹附言面板，不发请求
    vm.openRepostSheet(vm.items[0] ?? { id: 'c-r' })
    expect(vm.repostSheetOpen).toBe(true)
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    // 空附言确认：本地拦截（运行后端要求转发必带附言）
    await vm.confirmRepost()
    expect(contentApi.repostContent).not.toHaveBeenCalled()
    // 第二步：填附言后确认 → 带 comment 提交
    vm.repostComment = '好帖，帮顶'
    await vm.confirmRepost()
    expect(contentApi.repostContent).toHaveBeenCalledWith('c-r', { rootContentId: 'c-r', comment: '好帖，帮顶' })
    expect(vm.repostedOf(vm.items[0] ?? {})).toBe(true)
    // 已转再点 ↻：直接 toast，不弹面板不重复转发
    vm.openRepostSheet(vm.items[0] ?? {})
    expect(vm.repostSheetOpen).toBe(false)
    expect(contentApi.repostContent).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已转发过这条内容' }))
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

  it('主档设置（B7-2）：tap 走 reaction.primaryKind，面板只渲染可见档位', async () => {
    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': 'AGREE,INSIGHTFUL', 'reaction.primaryKind': 'AGREE' },
    })
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValue({ id: 'rx-agree', targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE', createdAt: '2026-09-20T08:00:00Z' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      reactionIds: Record<string, string>
      panelKinds: Array<{ kind: string }>
      primaryKind: string
      likedOf: (item: { id: string }) => boolean
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await flushPromises()
    expect(vm.panelKinds.map((entry) => entry.kind)).toEqual(['AGREE', 'INSIGHTFUL'])
    expect(vm.primaryKind).toBe('AGREE')
    await vm.toggleLike(vm.items[0])
    expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE' })
    expect(vm.reactionIds['c-1:AGREE']).toBe('rx-agree')
    expect(vm.likedOf(vm.items[0])).toBe(true)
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

  it('媒体区双击点赞（Threads 手势）：双击 = 主档表态 + 心形爆裂且不进详情；单击延迟开全屏查看器', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-media', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockResolvedValue({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' })
    contentApi.react.mockResolvedValue({ id: 'r-1', kind: 'LIKE' })
    const wrapper = await mountPage()
    await flushPromises()
    const cover = wrapper.find('.v2-feed__post-cover')
    expect(cover.exists()).toBe(true)
      // 双击（同一窗口内两连击）：立即表态 + 爆裂动画，不跳详情
      await cover.trigger('tap')
      await cover.trigger('tap')
      expect(wrapper.find('.v2-feed__burst').exists()).toBe(true)
      await flushPromises()
      expect(contentApi.react).toHaveBeenCalledWith({ targetType: 'CONTENT', targetId: 'c-media', kind: 'LIKE' })
      expect(taro.navigateTo).not.toHaveBeenCalled()
      // 爆裂 700ms 后自动消散
      await new Promise((resolve) => setTimeout(resolve, 760))
      expect(wrapper.find('.v2-feed__burst').exists()).toBe(false)
      wrapper.unmount()

    // 单击：280ms 延迟后打开全屏媒体查看器（Threads 口径：点图进查看器，不进详情）
    const single = await mountPage()
    await flushPromises()
    await single.find('.v2-feed__post-cover').trigger('tap')
    await new Promise((resolve) => setTimeout(resolve, 320))
    const singleVm = single.vm as unknown as { mediaViewerOpen: boolean; mediaViewerUrls: string[]; mediaViewerIndex: number }
    expect(singleVm.mediaViewerOpen).toBe(true)
    expect(singleVm.mediaViewerUrls).toEqual(['https://cdn.example.com/m-1?sig=1'])
    expect(singleVm.mediaViewerIndex).toBe(0)
    expect(taro.navigateTo).not.toHaveBeenCalled()
    single.unmount()
  })

  it('全屏媒体查看器（Threads 实测）：点图开查看器并定位到所点那张；✕ 关闭', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-multi', { mediaIds: ['m-1', 'm-2'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockImplementation(async (mediaId: string) => ({ mediaId, url: `https://cdn.example.com/${mediaId}?sig=1`, expiresAt: '2026-09-20T09:00:00Z' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      items: unknown[]
      openFeedMediaViewer: (item: unknown, index: number) => void
      mediaViewerOpen: boolean
      mediaViewerIndex: number
      mediaViewerUrls: string[]
    }
    vm.openFeedMediaViewer(vm.items[0], 1)
    await wrapper.vm.$nextTick()
    expect(vm.mediaViewerOpen).toBe(true)
    expect(vm.mediaViewerIndex).toBe(1)
    expect(vm.mediaViewerUrls).toHaveLength(2)
    // 查看器渲染：左上 ✕ 关闭钮存在；多图出现边界禁用箭头（首图左箭头禁用）
    const viewer = wrapper.findComponent({ name: 'FeigeMediaViewer' })
    expect(viewer.props('visible')).toBe(true)
    expect(viewer.props('startIndex')).toBe(1)
    expect(wrapper.find('.feige-mv__close').exists()).toBe(true)
    expect(wrapper.findAll('.feige-mv__nav')).toHaveLength(2)
    await wrapper.find('.feige-mv__close').trigger('tap')
    await wrapper.vm.$nextTick()
    expect(vm.mediaViewerOpen).toBe(false)
    wrapper.unmount()
  })

  it('坏图优雅降级（Threads 口径）：error 后该图从轮播与计数中消失', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-err', { mediaIds: ['m-1', 'm-2'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl
      .mockResolvedValueOnce({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1', expiresAt: '2026-09-20T09:00:00Z' })
      .mockResolvedValueOnce({ mediaId: 'm-2', url: 'https://cdn.example.com/m-2', expiresAt: '2026-09-20T09:00:00Z' })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.findAll('.v2-feed__carousel-cell')).toHaveLength(2)
    expect(wrapper.find('.v2-feed__carousel-counter').text()).toBe('1/2')
    // 第一张加载失败：轮播自动降级为单图全宽卡（设计系统分支），计数胶囊消失
    await wrapper.findAll('.v2-feed__carousel-img')[0]!.trigger('error')
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-feed__carousel').exists()).toBe(false)
    expect(wrapper.find('.v2-feed__post-cover').exists()).toBe(true)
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

  it('P2-7：同一媒体挂在多条内容上只取一次链（扇出前跨卡片去重）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] }), content('c-2', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrl.mockResolvedValue({ mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' })
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('.v2-feed__post-cover').length).toBe(2)
    wrapper.unmount()
  })

  it('P2-7：取链扇出受在飞上限约束，单次在飞不超过 6', async () => {
    const ids = Array.from({ length: 8 }, (_, index) => `m-${index + 1}`)
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ids })], hasMore: false },
    ]))
    let inFlight = 0
    let peak = 0
    contentApi.getMediaDownloadUrl.mockImplementation(async (mediaId: string) => {
      inFlight += 1
      peak = Math.max(peak, inFlight)
      await new Promise((resolve) => { setTimeout(resolve, 0) })
      inFlight -= 1
      return { mediaId, url: `https://cdn.example.com/${mediaId}?sig=1`, expiresAt: '2026-09-20T09:00:00Z' }
    })
    const wrapper = await mountPage()
    await flushPromises()
    await new Promise((resolve) => { setTimeout(resolve, 0) })
    await flushPromises()
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledTimes(8)
    expect(peak).toBeLessThanOrEqual(6)
    wrapper.unmount()
  })

  it('快速关注徽章（Threads 头像"+"/2026-10-13 实测）：未关注作者亮徽章、已关注/本人/匿名不亮', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [
        content('c-1', { author: { authorId: 'u-other', handle: 'bob', verification: 'VERIFIED' } }),
        content('c-2', { author: { authorId: 'u-self', handle: 'me', verification: 'VERIFIED' } }),
        content('c-3', { author: { authorId: 'u-anon', handle: 'anon', anonymous: true } }),
      ], hasMore: false },
    ]))
    // u-other 未关注（following=false）→ 亮；本人 / 匿名 → 不亮
    contentApi.getUserRelationship.mockImplementation(async (userId: string) => ({ following: userId === 'u-followed' }))
    const wrapper = await mountPage()
    // me() → selfUserId → ensureFollowStates → relationship：多段微任务，多 flush 几轮
    await flushPromises()
    await flushPromises()
    const vm = wrapper.vm as unknown as { items: unknown[]; quickFollowBadgeOf: (item: unknown) => boolean }
    expect(vm.quickFollowBadgeOf(vm.items[0])).toBe(true)
    expect(vm.quickFollowBadgeOf(vm.items[1])).toBe(false)
    expect(vm.quickFollowBadgeOf(vm.items[2])).toBe(false)
    expect(wrapper.findAll('.v2-feed__follow-badge')).toHaveLength(1)
    wrapper.unmount()
  })

  it('快速关注徽章：关系查询失败保持 undefined（不把"查不到"伪装成"未关注"，不亮徽章）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { author: { authorId: 'u-other', handle: 'bob', verification: 'VERIFIED' } })], hasMore: false },
    ]))
    contentApi.getUserRelationship.mockRejectedValue(new NetworkError('断网'))
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()
    const vm = wrapper.vm as unknown as { items: unknown[]; quickFollowBadgeOf: (item: unknown) => boolean }
    expect(vm.quickFollowBadgeOf(vm.items[0])).toBe(false)
    expect(wrapper.find('.v2-feed__follow-badge').exists()).toBe(false)
    wrapper.unmount()
  })

  it('点头像"+"：乐观消徽章 → setFollow 提交 → toast 已关注；失败回滚并如实提示', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { author: { authorId: 'u-other', handle: 'bob', verification: 'VERIFIED' } })], hasMore: false },
    ]))
    contentApi.getUserRelationship.mockResolvedValue({ following: false })
    contentApi.setFollow.mockResolvedValue({ following: true })
    const wrapper = await mountPage()
    await flushPromises()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      items: unknown[]
      quickFollow: (item: unknown) => Promise<void>
      quickFollowingOf: (item: unknown) => boolean
      quickFollowBadgeOf: (item: unknown) => boolean
    }
    const item = vm.items[0]
    await vm.quickFollow(item)
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'u-other', follow: true })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已关注' }))
    // 关注成功后徽章消失（followState 置 true）
    expect(vm.quickFollowBadgeOf(item)).toBe(false)
    expect(vm.quickFollowingOf(item)).toBe(false)
    wrapper.unmount()

    // 失败分支：乐观置位后回滚，不残留"关注中"
    contentApi.setFollow.mockRejectedValue(new V2ApiError({
      code: 'FOLLOW_FAILED', number: 10_500, httpStatus: 500,
      message: '关注失败', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const failing = await mountPage()
    await flushPromises()
    await flushPromises()
    const vmFail = failing.vm as unknown as {
      items: unknown[]
      quickFollow: (item: unknown) => Promise<void>
      quickFollowingOf: (item: unknown) => boolean
    }
    await vmFail.quickFollow(vmFail.items[0])
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '关注失败' }))
    expect(vmFail.quickFollowingOf(vmFail.items[0])).toBe(false)
    failing.unmount()
  })

  it('删除卡片：菜单删除 → 统一确认弹窗（标题 + 后果一句话）→ 确认后才调 deleteContent', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-del', { author: { authorId: 'u-self', handle: 'me', verification: 'VERIFIED' } })], hasMore: false },
    ]))
    contentApi.deleteContent.mockResolvedValue(undefined)
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      openCardMenu: (item: unknown) => void
      deleteTarget: unknown
      confirmDeleteContent: () => Promise<void>
    }
    vm.openCardMenu(vm.items[0])
    await wrapper.vm.$nextTick()
    // 菜单里点「删除」→ 弹确认框而不是直接删
    const deleteRow = wrapper.findAll('.feige-sheet__label').find((n) => n.text().includes('删除'))
    expect(deleteRow).toBeTruthy()
    await deleteRow!.trigger('tap')
    await wrapper.vm.$nextTick()
    expect(vm.deleteTarget).not.toBeNull()
    expect(contentApi.deleteContent).not.toHaveBeenCalled()

    const dialog = wrapper.findComponent({ name: 'FeigeConfirmDialog' })
    expect(dialog.props('visible')).toBe(true)
    expect(dialog.props('danger')).toBe(true)
    await dialog.vm.$emit('confirm')
    await flushPromises()
    expect(contentApi.deleteContent).toHaveBeenCalledWith('c-del')
    expect(vm.deleteTarget).toBeNull()
    wrapper.unmount()
  })
})

describe('v2 首页瀑布流：下拉刷新绕过读缓存（P2-8）', () => {
  it('下拉刷新：首页用 skipCache 建翻页器（否则被 5 秒读缓存吞成假刷新）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()

    // 首屏（onMounted）不强制回源：默认吃读缓存
    expect(contentApi.feedPager).toHaveBeenCalledTimes(1)
    expect(contentApi.feedPager.mock.calls[0][1]).toBeUndefined()

    const refresh = taro.usePullDownRefresh.mock.calls[0][0] as () => Promise<void>
    await refresh()
    await flushPromises()

    // 刷新这一次必须显式声明 skipCache: true，且只影响这一次建的翻页器
    expect(contentApi.feedPager).toHaveBeenCalledTimes(2)
    expect(contentApi.feedPager.mock.calls[1][1]).toEqual({ skipCache: true })
    expect(taro.stopPullDownRefresh).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('静默刷新（useDidShow）不强制回源：5 秒 TTL 就是它的新鲜度上界', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    // 页面注册了多个 useDidShow（tabBar 激活态 / 未读红点 / 静默刷新），逐个触发
    for (const call of taro.useDidShow.mock.calls) {
      if (typeof call[0] === 'function') (call[0] as () => void)()
    }
    await flushPromises()
    expect(contentApi.feedPager.mock.calls.every((call) => call[1] === undefined)).toBe(true)
    wrapper.unmount()
  })
})
