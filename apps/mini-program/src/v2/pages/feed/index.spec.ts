/**
 * V2 首页瀑布流用例：三 Tab 切换、游标加载更多、访问策略占位（accessGranted=false）、五态、
 * 点赞真调 react/removeReaction（乐观更新 + 失败回滚）、作者跳用户主页、评论图标进详情、卡片首图。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
import { resetReactionKindSettings } from '../shared/reaction-kinds'
import { forgetFeedScroll } from '../shared/feed-scroll-memory'
import { resetToastDedupeForTest } from '../../shared/toast'

const { taro, contentApi, badge } = vi.hoisted(() => ({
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
  // #59：刷红点的动作本体已抽到 shared/tabbar-badge.ts，页面只剩"何时触发"这一半，
  // 用替身把动作钉成可数的调用。
  badge: { refreshWeappNotifDot: vi.fn(() => Promise.resolve(false)) },
}))

vi.mock('../../shared/tabbar-badge', () => badge)

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: taro.stopPullDownRefresh, pageScrollTo: taro.pageScrollTo },
  useReachBottom: taro.useReachBottom,
  useDidShow: taro.useDidShow,
  usePullDownRefresh: taro.usePullDownRefresh,
  usePageScroll: taro.usePageScroll,
  useShareAppMessage: taro.useShareAppMessage,
}))
vi.mock('../../services/api/content', () => contentApi)
// 二维码在 jsdom 里没有画布可落脚：统一走"生成失败"降级分支，海报仍出（页面既有口径）。
vi.mock('qrcode', () => ({
  default: {
    toDataURL: vi.fn(() => Promise.reject(new Error('qr unavailable'))),
    create: vi.fn(() => { throw new Error('qr unavailable') }),
  },
}))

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

/**
 * 取底部动作面板里的某一项（按文案）。
 * 面板是 v-if + 入场动画后才落 DOM 的，整套用例并行跑（CPU 争抢）时单次 flushPromises
 * 有概率还没画出来——此前「删除失败」那条就是这样红的（单跑 51 例全绿，全量跑必红）。
 * 这里用 vi.waitFor 轮询，既修抖动，也让"菜单项真的渲染了"成为断言本身。
 */
async function findSheetItem(wrapper: VueWrapper<unknown>, label: string) {
  let found: ReturnType<VueWrapper<unknown>['find']> | undefined
  await vi.waitFor(() => {
    found = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes(label))
    if (!found) throw new Error(`动作面板项「${label}」未渲染`)
  }, { timeout: 3000, interval: 50 })
  return found!
}

beforeEach(() => {
  vi.clearAllMocks()
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  taro.getStorageSync.mockReturnValue('')
  // 档位设置 loader 是会话级单例：每个用例前重置缓存并给全默认响应
  resetReactionKindSettings()
  contentApi.getForumSettingsClient.mockResolvedValue({ values: {} })
  // 批量取链的默认：空结果。逐条端点同样留空，让「没走到取链」的用例保持安静。
  contentApi.getMediaDownloadUrls.mockResolvedValue({ urls: {}, rejected: [] })
  contentApi.listFavoriteFolders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  // 滚动位置记在**模块作用域**（要跨页面实例存活，见 feed-scroll-memory）：
  // 模块态天然跨用例存活，不清理会让"上个用例滚过 420"泄漏成下个用例的初始条件。
  forgetFeedScroll()
})

describe('v2 首页瀑布流', () => {
  it('分批渲染（P2-1）：100 条只先挂 60 张卡片上屏，items 仍保留全量', async () => {
    const many = Array.from({ length: 100 }, (_, i) => content(`c-${i + 1}`))
    contentApi.feedPager.mockReturnValue(makePager([{ items: many, hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: unknown[]; renderedItems: unknown[]; renderLimit: number }
    // 数据一条不丢（翻页/去重/撤销都按 items 走），只是不满屏都挂出来
    expect(vm.items).toHaveLength(100)
    expect(vm.renderLimit).toBe(60)
    expect(vm.renderedItems).toHaveLength(60)
    expect(wrapper.findAll('.v2-feed__post')).toHaveLength(60)
    wrapper.unmount()
  })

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

  it('F1 顶部减法：四宫格快捷卡撤下，只留一行轻量话题入口（tap 进话题广场）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-feed__quick-grid').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('帮你省一点时间')
    const topicEntry = wrapper.find('.v2-feed__topic-entry')
    expect(topicEntry.exists()).toBe(true)
    expect(topicEntry.text()).toContain('话题广场')
    await topicEntry.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/topics/index' })
    wrapper.unmount()
  })

  it('非公开内容带状态标签（F3 §5.1 第 8 条）：已发布的同行不带标签，作者自己的审核中/已下架被标注', async () => {
    // 学校信息流按租户收窄、逐条过策略：作者本人能在这里看到自己未过审/已下架的内容。
    // 不加标签的话它们与已发布的帖子长得一样，作者会以为"已经发出去了"。
    contentApi.feedPager.mockReturnValue(makePager([
      {
        items: [
          content('c-pub'),
          content('c-pending', { state: 'PENDING_REVIEW' }),
          content('c-removed', { state: 'REMOVED' }),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    // 精确等值：PUBLISHED 那条**不得**出现标签，否则等于给公开内容贴了个假状态
    expect(wrapper.findAll('.v2-feed__state-tag').map((tag) => tag.text())).toEqual(['审核中', '已下架'])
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

  it('静默刷新只按 id 合并首屏：已加载的尾部与游标保留，不坍缩回第一页', async () => {
    const initial = makePager([
      { items: [content('c-1'), content('c-2')], hasMore: true },
      { items: [content('c-3')], hasMore: false },
    ])
    const refresh = makePager([
      { items: [content('c-0'), content('c-1', { body: '更新后的 c-1' })], hasMore: true },
    ])
    contentApi.feedPager.mockReturnValueOnce(initial).mockReturnValueOnce(refresh)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; body?: string; accessGranted?: boolean }>
      exhausted: boolean
      bodyOf: (item: { body?: string; excerpt?: string; accessGranted?: boolean }) => string
      loadMore: () => Promise<void>
      load: (options?: { silent?: boolean }) => Promise<void>
    }
    await vm.loadMore()
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-2', 'c-3'])

    await vm.load({ silent: true })
    expect(vm.items.map((item) => item.id)).toEqual(['c-0', 'c-1', 'c-2', 'c-3'])
    expect(vm.bodyOf(vm.items[1]!)).toBe('更新后的 c-1')
    expect(vm.exhausted).toBe(true)
    wrapper.unmount()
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

  it('热门 Tab：feedPager 收到 tab=HOT，「为什么看到这条」给热度加权口径而非时间序话术', async () => {
    const recommendPager = makePager([{ items: [content('c-r')], hasMore: false }])
    const hotPager = makePager([{ items: [content('c-h')], hasMore: false }])
    contentApi.feedPager.mockReturnValueOnce(recommendPager).mockReturnValueOnce(hotPager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      activeTab: string
      items: Array<{ id: string }>
      whyReasonOf: (item: Record<string, unknown>) => string
      switchTab: (tab: 'HOT') => Promise<void>
    }

    await vm.switchTab('HOT')
    expect(contentApi.feedPager.mock.calls[1][0]).toMatchObject({ tab: 'HOT' })
    expect(vm.items.map((item) => item.id)).toEqual(['c-h'])
    expect(vm.whyReasonOf(content('c-h'))).toContain('按点赞和评论加权排序')
    // 热门流的解释不得串味成时间序话术
    expect(vm.whyReasonOf(content('c-h'))).not.toContain('按发布时间倒序')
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

  it('F1-h：推荐流「为什么看到这条」给规则化原因，不编造个性化话术', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { topics: [] }), content('c-2', { topics: [{ id: 'tp-1', name: '夜跑' }] })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      whyReasonOf: (item: Record<string, unknown>) => string
      activeTab: string
      switchTab: (tab: 'FOLLOWING') => Promise<void>
    }
    // 本校时间倒序：当前 RECOMMEND 与 SCHOOL 同一作用域，只能陈述来源与排序口径
    expect(vm.whyReasonOf(content('c-1', { topics: [] }))).toContain('本校最新发布')
    expect(vm.whyReasonOf(content('c-1', { topics: [] }))).toContain('按发布时间倒序')
    // 带话题时给出话题归属
    expect(vm.whyReasonOf(content('c-2', { topics: [{ id: 'tp-1', name: '夜跑' }] }))).toContain('#夜跑')
    // 关注流：陈述关注关系
    contentApi.feedPager.mockReturnValueOnce(makePager([{ items: [content('c-f')], hasMore: false }]))
    await vm.switchTab('FOLLOWING')
    expect(vm.whyReasonOf(content('c-f'))).toContain('因为你关注了')
    // 绝不出现机器学习话术（当前没有个性化候选，编造即假可解释）
    expect(vm.whyReasonOf(content('c-1'))).not.toContain('感兴趣')
    wrapper.unmount()
  })

  it('F1-h：卡片菜单有「为什么看到这条」入口，点击后弹出规则化说明', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openCardMenu: (item: Record<string, unknown>) => void; whyVisible: boolean; whyText: string }
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const labels = wrapper.findAll('.feige-sheet__label').map((node) => node.text())
    expect(labels.some((text) => text.includes('为什么看到这条'))).toBe(true)
    // 点该行 → 弹出说明面板
    const whyRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('为什么看到这条'))
    expect(whyRow).toBeDefined()
    await whyRow?.trigger('tap')
    await flushPromises()
    expect(vm.whyVisible).toBe(true)
    expect(vm.whyText).toContain('本校最新发布')
    wrapper.unmount()
  })

  it('F1-f：回切已访问过的 Tab 即时恢复列表与滚动位置，不再重拉', async () => {
    contentApi.feedPager
      .mockReturnValueOnce(makePager([{ items: [content('c-r1'), content('c-r2')], hasMore: false }]))
      .mockReturnValueOnce(makePager([{ items: [content('c-s')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      activeTab: string
      items: Array<{ id: string }>
      switchTab: (tab: 'SCHOOL' | 'RECOMMEND') => Promise<void>
      refreshing: boolean
    }
    // 模拟滚到 420rpx：usePageScroll 回调由页面注册，这里取出注册进来的处理器直接触发
    const scrollHandler = taro.usePageScroll.mock.calls[taro.usePageScroll.mock.calls.length - 1][0] as (event: { scrollTop: number }) => void
    scrollHandler({ scrollTop: 420 })

    await vm.switchTab('SCHOOL')
    expect(vm.items.map((item) => item.id)).toEqual(['c-s'])

    // 回切：命中缓存 —— 不新增 feedPager 调用、列表原样、滚动位置还原
    await vm.switchTab('RECOMMEND')
    expect(contentApi.feedPager).toHaveBeenCalledTimes(2)
    expect(vm.items.map((item) => item.id)).toEqual(['c-r1', 'c-r2'])
    expect(vm.refreshing).toBe(false)
    expect(taro.pageScrollTo).toHaveBeenLastCalledWith({ scrollTop: 420, duration: 0 })
    wrapper.unmount()
  })

  it('F1 任务 6：进详情再返回（页面重新展示）滚动位置不被归零', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1'), content('c-2')], hasMore: false }]))
    const wrapper = await mountPage()
    const scrollHandler = taro.usePageScroll.mock.calls[taro.usePageScroll.mock.calls.length - 1][0] as (event: { scrollTop: number }) => void

    // 首次 onShow（紧接挂载，用户还没滚过）：没有可恢复的位置 ⇒ 不动滚动，
    // 否则等于每次进首页都强行拉一次，会把用户自己按住的位置拖走。
    taro.pageScrollTo.mockClear()
    for (const call of taro.useDidShow.mock.calls) (call[0] as () => void)()
    expect(taro.pageScrollTo).not.toHaveBeenCalled()

    // 用户滚到 640 后点进详情、返回 → 重放记住的位置
    scrollHandler({ scrollTop: 640 })
    for (const call of taro.useDidShow.mock.calls) (call[0] as () => void)()
    expect(taro.pageScrollTo).toHaveBeenCalledWith({ scrollTop: 640, duration: 0 })
    wrapper.unmount()
  })

  it('F1-6 跨实例：H5 重挂载 feed（深链接详情返回）后位置仍能还原，且不被路由抛来的 0 抹掉', async () => {
    // 位置记在模块作用域（feed-scroll-memory），因此能在组件实例被销毁后存活——
    // 这正是此前登记为"跨实例滚动未解决"的那条缺口。
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1'), content('c-2')], hasMore: false }]))
    const first = await mountPage()
    const firstScroll = taro.usePageScroll.mock.calls[taro.usePageScroll.mock.calls.length - 1][0] as (e: { scrollTop: number }) => void
    firstScroll({ scrollTop: 880 })
    first.unmount()

    // 第二次挂载 = 新页面实例。首屏用闸门挂住，制造"页高还没到位"的真实窗口。
    let release: () => void = () => undefined
    const gate = new Promise<void>((resolve) => { release = resolve })
    contentApi.feedPager.mockReturnValue({
      next: async () => {
        await gate
        return { items: [content('c-1'), content('c-2')], hasMore: false }
      },
    })

    const showBefore = taro.useDidShow.mock.calls.length
    const scrollBefore = taro.usePageScroll.mock.calls.length
    const mod = await import('./index.vue')
    const second = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()

    // 本实例 onShow 先于首屏落定触发（Taro 页面时序：onLoad → onShow → onReady）
    for (const call of taro.useDidShow.mock.calls.slice(showBefore)) {
      if (typeof call[0] === 'function') (call[0] as () => void)()
    }
    // 新页面的 scrollTop 被路由归零：这条事件不得把记住的 880 记成 0（否则还原静默失效）
    const secondScroll = taro.usePageScroll.mock.calls[scrollBefore][0] as (e: { scrollTop: number }) => void
    secondScroll({ scrollTop: 0 })
    // 首屏未落定前还位置会被夹到骨架高度上 ⇒ 此刻必须一次都不还
    expect(taro.pageScrollTo).not.toHaveBeenCalled()

    // 首屏落定 ⇒ 列表已有页高，此时才还
    release()
    await flushPromises()
    expect(taro.pageScrollTo).toHaveBeenCalledWith({ scrollTop: 880, duration: 0 })

    // 还原之后记账必须恢复：否则"一次还原"会把后续滚动永久记不下来
    secondScroll({ scrollTop: 1200 })
    for (const call of taro.useDidShow.mock.calls.slice(showBefore)) {
      if (typeof call[0] === 'function') (call[0] as () => void)()
    }
    expect(taro.pageScrollTo).toHaveBeenLastCalledWith({ scrollTop: 1200, duration: 0 })
    second.unmount()
  })

  it('F1-f：切到未访问过的 Tab 保留旧列表 + 顶部刷新条，不闪全屏空白', async () => {
    let resolveSchool: (page: { items: unknown[]; hasMore: boolean }) => void = () => undefined
    const schoolPager = {
      next: vi.fn(() => new Promise<{ items: unknown[]; hasMore: boolean }>((resolve) => { resolveSchool = resolve })),
    }
    contentApi.feedPager
      .mockReturnValueOnce(makePager([{ items: [content('c-r')], hasMore: false }]))
      .mockReturnValueOnce(schoolPager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      state: string
      refreshing: boolean
      switchTab: (tab: 'SCHOOL') => Promise<void>
    }

    const pending = vm.switchTab('SCHOOL')
    await flushPromises()
    // 拉取期间：旧列表仍在、不是整页 loading、顶部局部刷新条可见
    expect(vm.items.map((item) => item.id)).toEqual(['c-r'])
    expect(vm.state).toBe('success')
    expect(vm.refreshing).toBe(true)
    expect(wrapper.find('.v2-feed__refreshing').exists()).toBe(true)

    resolveSchool({ items: [content('c-s')], hasMore: false })
    await flushPromises()
    await pending
    expect(vm.items.map((item) => item.id)).toEqual(['c-s'])
    expect(vm.refreshing).toBe(false)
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
      code: 'FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能操作该内容', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const failing = await mountPage()
    const failingVm = failing.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await failingVm.toggleLike(failingVm.items[0])
    expect(failingVm.items[0].stats?.reactionCount).toBe(1)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能操作该内容', icon: 'none' })
    failing.unmount()
  })

  it('表态重复（409 REACTION_DUPLICATE）→ 静默吞掉：不弹错误 toast，计数回滚', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockRejectedValueOnce(new V2ApiError({
      code: 'REACTION_DUPLICATE', number: 10_409, httpStatus: 409,
      message: '已赞过', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; stats?: { reactionCount?: number } }>
      toggleLike: (item: { id: string }) => Promise<void>
    }
    await vm.toggleLike(vm.items[0])
    expect(vm.items[0].stats?.reactionCount).toBe(1)
    expect(taro.showToast).not.toHaveBeenCalled()
    wrapper.unmount()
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

    // 失败分支：非重复类错误 → 计数回滚、面板不关、toast 服务端文案
    contentApi.react.mockRejectedValueOnce(new V2ApiError({
      code: 'FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能表态', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    vm.openReactionPanel(vm.items[0])
    await vm.pickReaction('INSIGHTFUL')
    expect(vm.items[0].stats?.reactionCount).toBe(1)
    expect(vm.reactionTarget).not.toBeNull()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能表态', icon: 'none' })
    wrapper.unmount()
  })

  it('表态重复（409 REACTION_DUPLICATE）→ 静默吞掉：面板不关、计数回滚、不弹 toast', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.react.mockResolvedValue({ id: 'r-2', targetType: 'CONTENT', targetId: 'c-1', kind: 'AGREE', createdAt: '2026-09-20T08:00:00Z' })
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

    contentApi.react.mockRejectedValueOnce(new V2ApiError({
      code: 'REACTION_DUPLICATE', number: 10_409, httpStatus: 409,
      message: '已赞过', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    vm.openReactionPanel(vm.items[0])
    await vm.pickReaction('INSIGHTFUL')
    // 乐观 +1 已回滚到失败前的计数（此前 AGREE 成功后为 2）
    expect(vm.items[0].stats?.reactionCount).toBe(2)
    expect(vm.reactionTarget).not.toBeNull()
    expect(taro.showToast).not.toHaveBeenCalled()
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

  it('匿名帖展示（§3.4）：persona 昵称 + 「匿名」角标 + 卡通头像，绝不落真实 handle；ownedByViewer 本人帖出「删除」', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      {
        items: [
          content('c-anon', {
            author: { authorId: 'alias-1', handle: '真实姓名', anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'fox' },
          }),
          content('c-mine', { ownedByViewer: true, author: { authorId: 'alias-2', handle: '秋天的柚', anonymous: true } }),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      isOwnPost: (item: { id: string; ownedByViewer?: boolean; author?: { authorId?: string; anonymous?: boolean } }) => boolean
    }
    // persona 名与角标上屏；真实 handle 不出现（含匿名快照误带 handle 的兜底）
    expect(wrapper.text()).toContain('秋天的木')
    expect(wrapper.text()).not.toContain('真实姓名')
    expect(wrapper.find('.v2-feed__anon-tag').exists()).toBe(true)
    // persona 头像：契约 key → 本地卡通 png（头像列出现 <image>），而非字母头像
    expect(wrapper.find('.v2-feed__post-avatar-col .v2-feed__avatar-img').exists()).toBe(true)
    // ownedByViewer 在场优先：本人匿名帖判为本人（别名 authorId 不参与比较）；undefined 回退旧口径
    expect(vm.isOwnPost(vm.items[1])).toBe(true)
    expect(vm.isOwnPost({ id: 'c-other', author: { authorId: 'alias-2', anonymous: true } })).toBe(false)
    wrapper.unmount()
  })

  it('转发引用块（§3.6 匿名帖被转发）：实名保留「@handle」形，匿名出 persona 名不加 @', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      {
        items: [
          content('c-repost-real', { kind: 'REPOST', author: { authorId: 'u-9', handle: '转发人' } }),
          content('c-repost-anon', { kind: 'REPOST', author: { authorId: 'alias-3', handle: '真实姓名', anonymous: true, anonymousName: '秋天的木' } }),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    const labels = wrapper.findAll('.v2-feed__repost-quote-label').map((node) => node.text())
    expect(labels[0]).toContain('@转发人')
    expect(labels[1]).toContain('秋天的木')
    expect(labels[1]).not.toContain('@')
    expect(wrapper.text()).not.toContain('真实姓名')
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

  it('媒体区双击点赞（Threads 手势）：双击 = 主档表态 + 心形爆裂且不跳详情；单击延迟跳详情', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-media', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' } },
      rejected: [],
    })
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

    // 单击：280ms 延迟后跳详情（双击窗口内的第二次点击会取消跳转）
    const single = await mountPage()
    await single.find('.v2-feed__post-cover').trigger('tap')
    await new Promise((resolve) => setTimeout(resolve, 320))
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-media' })
    single.unmount()
  })

  it('坏图优雅降级（Threads 口径）：error 后该图从轮播与计数中消失', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-err', { mediaIds: ['m-1', 'm-2'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: {
        'm-1': { url: 'https://cdn.example.com/m-1', expiresAt: '2026-09-20T09:00:00Z' },
        'm-2': { url: 'https://cdn.example.com/m-2', expiresAt: '2026-09-20T09:00:00Z' },
      },
      rejected: [],
    })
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

  it('卡片带 mediaIds → 首图经批量取链换链接渲染；无媒体不发请求', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] }), content('c-2')], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' } },
      rejected: [],
    })
    const wrapper = await mountPage()
    await flushPromises()
    // P2-7：首屏取链走批量端点一次请求，不再逐个 getMediaDownloadUrl。
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['m-1'], expect.objectContaining({ onImage: expect.any(Function) }))
    expect(contentApi.getMediaDownloadUrl).not.toHaveBeenCalled()
    expect(wrapper.find('.v2-feed__post-cover').attributes('src')).toBe('https://cdn.example.com/m-1?sig=1')
    wrapper.unmount()

    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-3')], hasMore: false }]))
    const noMedia = await mountPage()
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledTimes(1)
    expect(noMedia.find('.v2-feed__post-cover').exists()).toBe(false)
    noMedia.unmount()
  })

  it('P2-7：批量取链一次覆盖全部唯一媒体（同一媒体挂多条内容也只出现一次）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] }), content('c-2', { mediaIds: ['m-1'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' } },
      rejected: [],
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledTimes(1)
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['m-1'], expect.objectContaining({ onImage: expect.any(Function) }))
    expect(wrapper.findAll('.v2-feed__post-cover').length).toBe(2)
    wrapper.unmount()
  })

  it('P2-7：批量取链里 rejected 的媒体 → 该格不渲染首图，其余照常', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ['m-1'] }), content('c-2', { mediaIds: ['m-2'] })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockResolvedValue({
      urls: { 'm-1': { url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z' } },
      rejected: [{ mediaId: 'm-2', errorCode: 'CONTENT_DELETED' }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith(['m-1', 'm-2'], expect.objectContaining({ onImage: expect.any(Function) }))
    // 一张坏图不带垮整批：好的渲染，坏的少一张图。
    expect(wrapper.findAll('.v2-feed__post-cover').length).toBe(1)
    wrapper.unmount()
  })

  it('P2-7：批量端点失败时退化到逐条取链（老后端不认识该路由也不丢图）', async () => {
    const ids = Array.from({ length: 8 }, (_, index) => `m-${index + 1}`)
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { mediaIds: ids })], hasMore: false },
    ]))
    contentApi.getMediaDownloadUrls.mockRejectedValue(new Error('404'))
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
    // 退化路径仍受在飞上限约束：护栏没有因为批量主路径的存在而消失。
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledTimes(8)
    expect(peak).toBeLessThanOrEqual(6)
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

  // #59 之后"刷红点"这个动作本体在 shared/tabbar-badge.ts（实时帧与这里的轮询共用一份），
  // 页面这一侧只剩触发条件：weapp + 已登录 + 60 秒窗口外。漏掉任一条都是一次注定 401 的
  // 请求，或一次"切回 tab 就重复拉未读"的抖动，所以逐条钉住。
  it('weapp 未读红点：登录态 + 60 秒节流；未登录一次都不请求', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    // 环境变量是本用例唯一的"全局态"，断言中途红也必须还原——否则后面每个用例
    // 都跑在 weapp 分支上，第一红因会被 collateral 淹掉。
    const envBefore = process.env.TARO_ENV
    process.env.TARO_ENV = 'weapp'
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    const wrapper = await mountPage()
    const fire = () => {
      for (const call of taro.useDidShow.mock.calls) {
        if (typeof call[0] === 'function') (call[0] as () => void)()
      }
    }
    try {
      fire()
      expect(badge.refreshWeappNotifDot).toHaveBeenCalledTimes(1)
      // 窗口内再切回来：不重复请求
      fire()
      expect(badge.refreshWeappNotifDot).toHaveBeenCalledTimes(1)

      const realNow = Date.now()
      const nowSpy = vi.spyOn(Date, 'now').mockReturnValue(realNow + 61_000)
      fire()
      nowSpy.mockRestore()
      expect(badge.refreshWeappNotifDot).toHaveBeenCalledTimes(2)

      // 登出（storage 里没有令牌）：即便窗口已过也不再请求，避免一次注定 401 的请求
      taro.getStorageSync.mockReturnValue('')
      const nowLater = vi.spyOn(Date, 'now').mockReturnValue(realNow + 122_000)
      fire()
      nowLater.mockRestore()
      expect(badge.refreshWeappNotifDot).toHaveBeenCalledTimes(2)
    } finally {
      process.env.TARO_ENV = envBefore
      wrapper.unmount()
    }
  })
})

/**
 * jsdom 不带画布实现：海报绘制要落到 2d 上下文与 toDataURL 上。
 * 这里只替换这两个原型方法，并在用例结束后原样还原——不引入新的运行时依赖。
 */
const realGetContext = HTMLCanvasElement.prototype.getContext
const realToDataURL = HTMLCanvasElement.prototype.toDataURL

function installCanvasStub(): void {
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
  HTMLCanvasElement.prototype.getContext = vi.fn(() => ctx) as never
  HTMLCanvasElement.prototype.toDataURL = vi.fn(() => 'data:image/png;base64,STUB') as never
}

function restoreCanvas(): void {
  HTMLCanvasElement.prototype.getContext = realGetContext
  HTMLCanvasElement.prototype.toDataURL = realToDataURL
}

describe('v2 首页瀑布流 · 入口与分享', () => {
  it('顶部搜索钮、话题行、宽屏面板三项各自跳对路由', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()

    await wrapper.find('.v2-feed__search-entry').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/search/index?scope=all' })

    await wrapper.find('.v2-feed__topic-entry').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/topics/index' })

    await wrapper.find('.v2-feed__aside-search').trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/search/index?scope=all' })

    const asideItems = wrapper.findAll('.v2-feed__aside-item')
    expect(asideItems).toHaveLength(3)
    await asideItems[0]!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/errand-order/index' })
    await asideItems[1]!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/secondhand-order/index' })
    await asideItems[2]!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages-trade/notifications/index' })
    wrapper.unmount()
  })

  it('空态「去发布」进发布页；H5 端不出顶部发布胶囊（底栏已有发布槽）', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-feed__publish-pill').exists()).toBe(false)
    await wrapper.find('.v2-feed__retry').trigger('tap')
    // 2026-10-24 组局发布闭环恢复：openPublish 先弹二选一面板（发帖/发布组局），
    // 选"发帖"才跳 publish 页。
    const vm = wrapper.vm as unknown as { publishSheetOpen: boolean; onPublishPick: (key: string) => void }
    expect(vm.publishSheetOpen).toBe(true)
    vm.onPublishPick('post')
    expect(taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/publish/index' })
    wrapper.unmount()
  })

  it('分享面板·复制链接：成功收起面板；失败给"长按选择"的可执行指引且不收面板', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()

    const copyRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('复制链接'))
    expect(copyRow).toBeDefined()
    await copyRow!.trigger('tap')
    await flushPromises()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: expect.stringContaining('c-1') })
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '链接已复制', icon: 'none' })
    // 收起：分享内容区随退出动画结束摘除（面板壳有 200ms 退场）
    await vi.waitFor(() => expect(wrapper.find('.v2-feed__share-wrap').exists()).toBe(false))

    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    taro.setClipboardData.mockRejectedValueOnce(new Error('denied'))
    const copyRow2 = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('复制链接'))
    await copyRow2!.trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '复制失败；请长按选择文本后复制', icon: 'none' })
    wrapper.unmount()
  })

  it('分享面板·保存海报：产物未就绪不下载；产物就绪后触发下载并提示，H5「朋友圈」同路', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    const wrapper = await mountPage()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()

    // 产物未就绪（无画布）：点「保存海报」直接返回，不下载也不提示
    const posterRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('保存海报'))
    await posterRow!.trigger('tap')
    expect(clickSpy).not.toHaveBeenCalled()
    expect(taro.showToast).not.toHaveBeenCalledWith({ title: '海报已保存', icon: 'none' })

    // 装上画布替身：二维码生成失败走降级分支，海报仍出（不伪装成功，也不空白）
    installCanvasStub()
    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    await flushPromises()
    expect(wrapper.find('.v2-feed__share-poster-img').exists()).toBe(true)

    const posterRow2 = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('保存海报'))
    await posterRow2!.trigger('tap')
    expect(clickSpy).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '海报已保存', icon: 'none' })

    // H5「朋友圈」没有原生入口：与「保存海报」同一条路径
    const momentsRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('朋友圈'))
    await momentsRow!.trigger('tap')
    expect(clickSpy).toHaveBeenCalledTimes(2)
    clickSpy.mockRestore()
    wrapper.unmount()
  })

  afterEach(() => {
    restoreCanvas()
  })
})

describe('v2 首页瀑布流 · 卡片菜单（收藏选夹 / 没兴趣 / 删除 / 举报）', () => {
  it('「收藏」先弹选夹面板；选定后写入并提示；失败提示服务端文案；无目标不请求', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1'), content('c-2')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openCardMenu: (item: Record<string, unknown>) => void
      favoriteSheetOpen: boolean
      pendingFavoriteId: string
      onFavoriteFolderSelected: (folderId: string, folderName: string) => Promise<void>
    }

    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const favRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('收藏'))
    await favRow!.trigger('tap')
    await flushPromises()
    expect(vm.favoriteSheetOpen).toBe(true)
    expect(vm.pendingFavoriteId).toBe('c-1')

    contentApi.addFavoriteItem.mockResolvedValueOnce({ id: 'fi-1' })
    await vm.onFavoriteFolderSelected('f-1', '默认收藏夹')
    expect(contentApi.addFavoriteItem).toHaveBeenCalledWith('f-1', { targetType: 'CONTENT', targetId: 'c-1' })
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已收藏到「默认收藏夹」', icon: 'none' })
    expect(vm.pendingFavoriteId).toBe('')
    expect(vm.favoriteSheetOpen).toBe(false)

    // 失败：toast 服务端文案，且目标 id 同样被清掉（不会误落到下一条）
    vm.openCardMenu(content('c-2'))
    await flushPromises()
    const favRow2 = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('收藏'))
    await favRow2!.trigger('tap')
    await flushPromises()
    contentApi.addFavoriteItem.mockRejectedValueOnce(new V2ApiError({
      code: 'CONFLICT', number: 10_409, httpStatus: 409,
      message: '收藏夹已满', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.onFavoriteFolderSelected('f-1', '默认收藏夹')
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '收藏夹已满', icon: 'none' })
    expect(vm.pendingFavoriteId).toBe('')

    // 无目标：直接返回，不发起请求
    const before = contentApi.addFavoriteItem.mock.calls.length
    await vm.onFavoriteFolderSelected('f-1', '默认收藏夹')
    expect(contentApi.addFavoriteItem.mock.calls.length).toBe(before)
    wrapper.unmount()
  })

  it('「没兴趣」本地隐藏并移出列表', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1'), content('c-2')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openCardMenu: (item: Record<string, unknown>) => void
      items: Array<{ id: string }>
      hiddenIds: Set<string>
    }
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const hideRow = await findSheetItem(wrapper, '没兴趣')
    await hideRow!.trigger('tap')
    await flushPromises()
    expect(vm.items.map((entry) => entry.id)).toEqual(['c-2'])
    expect(vm.hiddenIds.has('c-1')).toBe(true)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已减少此类内容', icon: 'none' })
    wrapper.unmount()
  })

  it('本人帖子菜单出「删除」：确认后真删并移出；取消不删；失败提示服务端文案', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      selfUserId: string
      openCardMenu: (item: Record<string, unknown>) => void
      items: Array<{ id: string }>
    }
    vm.selfUserId = 'u-1'
    await flushPromises()
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const deleteRow = await findSheetItem(wrapper, '删除')
    expect(deleteRow).toBeDefined()
    // 本人帖不再出「举报」，只出「删除」
    expect(wrapper.findAll('.feige-sheet__item').some((node) => node.text().includes('举报'))).toBe(false)

    // 取消确认：不发请求
    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await deleteRow!.trigger('tap')
    await flushPromises()
    expect(contentApi.deleteContent).not.toHaveBeenCalled()
    expect(vm.items.map((entry) => entry.id)).toEqual(['c-1'])

    // 确认：删除成功并移出列表
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    contentApi.deleteContent.mockResolvedValueOnce(undefined)
    await deleteRow!.trigger('tap')
    await flushPromises()
    expect(contentApi.deleteContent).toHaveBeenCalledWith('c-1')
    expect(vm.items).toHaveLength(0)
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '已删除', icon: 'none' })
    wrapper.unmount()
  })

  it('删除失败：提示服务端文案且条目留在列表', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      selfUserId: string
      openCardMenu: (item: Record<string, unknown>) => void
      items: Array<{ id: string }>
    }
    vm.selfUserId = 'u-1'
    await flushPromises()
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    contentApi.deleteContent.mockRejectedValueOnce(new V2ApiError({
      code: 'FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能删除该内容', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const deleteRow = await findSheetItem(wrapper, '删除')
    await deleteRow!.trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '不能删除该内容', icon: 'none' })
    expect(vm.items.map((entry) => entry.id)).toEqual(['c-1'])
    wrapper.unmount()
  })

  it('举报向导：选原因 → 提交成功收起面板；失败提示服务端文案', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openCardMenu: (item: Record<string, unknown>) => void }
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const reportRow = await findSheetItem(wrapper, '举报')
    await reportRow!.trigger('tap')
    await flushPromises()

    // 未选原因：提交钮此时还没渲染（面板停在分类步），确认文案也不出现
    expect(wrapper.find('.v2-feed__report-submit').exists()).toBe(false)

    const reasonRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('垃圾广告'))
    expect(reasonRow).toBeDefined()
    await reasonRow!.trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('确定以「垃圾广告」为由举报这条内容？')

    contentApi.reportContent.mockResolvedValueOnce(undefined)
    await wrapper.find('.v2-feed__report-submit').trigger('tap')
    await flushPromises()
    expect(contentApi.reportContent).toHaveBeenCalledWith('c-1', { reason: 'ADVERTISEMENT' })
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '举报已提交，感谢你的反馈', icon: 'none' })
    // 收起：确认文案随 closeReportSheet 与退场动画一起消失
    await vi.waitFor(() => expect(wrapper.text()).not.toContain('确定以「垃圾广告」为由举报'))

    // 失败：提示服务端文案，面板留在确认步
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const reportRow2 = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('举报'))
    await reportRow2!.trigger('tap')
    await flushPromises()
    const reasonRow2 = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('欺诈诈骗'))
    await reasonRow2!.trigger('tap')
    await flushPromises()
    contentApi.reportContent.mockRejectedValueOnce(new V2ApiError({
      code: 'REPORT_DUPLICATE', number: 10_409, httpStatus: 409,
      message: '你已举报过这条内容', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await wrapper.find('.v2-feed__report-submit').trigger('tap')
    await flushPromises()
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '你已举报过这条内容', icon: 'none' })
    expect(wrapper.text()).toContain('确定以「欺诈诈骗」为由举报这条内容？')
    wrapper.unmount()
  })

  it('卡片菜单「复制链接」：构造成功即复制并提示', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openCardMenu: (item: Record<string, unknown>) => void }
    vm.openCardMenu(content('c-1'))
    await flushPromises()
    const copyRow = wrapper.findAll('.feige-sheet__item').find((node) => node.text().includes('复制链接'))
    await copyRow!.trigger('tap')
    await flushPromises()
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: expect.stringContaining('c-1') })
    expect(taro.showToast).toHaveBeenLastCalledWith({ title: '链接已复制', icon: 'none' })
    wrapper.unmount()
  })

  it('微信转发卡片按帖携带：点过分享的帖带标题与详情路径；未点过回退信息流本页', async () => {
    contentApi.feedPager.mockReturnValue(makePager([
      { items: [content('c-1', { title: '今天食堂新菜', body: '很长的一段正文' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const build = taro.useShareAppMessage.mock.calls[0]![0] as () => { title: string; path: string }
    // 未点过具体帖（右上角菜单转发）：回退本页
    expect(build()).toEqual({ title: '校园圈子', path: '/v2/pages/feed/index' })

    await wrapper.find('.v2-feed__share-btn').trigger('tap')
    await flushPromises()
    expect(build()).toEqual({ title: '今天食堂新菜', path: '/v2/pages/content-detail/index?id=c-1' })
    wrapper.unmount()
  })

  it('表态面板可关闭；组局卡时间/满员判定按契约摘要口径', async () => {
    contentApi.feedPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openReactionPanel: (item: Record<string, unknown>) => void
      closeReactionPanel: () => void
      reactionTarget: unknown
      partyWhenOf: (item: Record<string, unknown>) => string
      partyFullOf: (item: Record<string, unknown>) => boolean
    }
    vm.openReactionPanel(content('c-1'))
    expect(vm.reactionTarget).not.toBeNull()
    vm.closeReactionPanel()
    expect(vm.reactionTarget).toBeNull()

    // 时间：缺省/非法都如实说"时间待定"，不编造
    expect(vm.partyWhenOf(content('c-1'))).toBe('时间待定')
    expect(vm.partyWhenOf(content('c-1', { party: { partyAt: 'not-a-date' } }))).toBe('时间待定')
    // 满员：缺 capacity 视为未满（不臆造），达到上限才算满
    expect(vm.partyFullOf(content('c-1'))).toBe(false)
    expect(vm.partyFullOf(content('c-1', { party: { signedUpCount: 9 } }))).toBe(false)
    expect(vm.partyFullOf(content('c-1', { party: { signedUpCount: 8, capacity: 8 } }))).toBe(true)
    wrapper.unmount()
  })
})
