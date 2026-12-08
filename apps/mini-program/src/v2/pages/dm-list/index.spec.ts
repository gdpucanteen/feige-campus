/**
 * V2 私信会话列表用例：五态、未读角标（99+ 截断）、屏蔽会话标注、进入会话路由。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
// useDidShow 在下方 vi.mock 工厂里是 vi.fn()：这里取同一个引用，手动触发已注册的页面钩子。
import { useDidShow } from '@tarojs/taro'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showActionSheet: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: {
    listDmConversationsPager: vi.fn(),
    // 通知页签（共享 NotificationsPanel）依赖：默认空页，页签用例只断言调用时机
    listNotifications: vi.fn(() => Promise.resolve({ items: [], hasMore: false, nextCursor: null })),
    markNotificationRead: vi.fn(),
    markAllNotificationsRead: vi.fn(),
    // 陌生消息请求（Threads requests 同型）行内动作
    acceptDmRequest: vi.fn(() => Promise.resolve({ id: 'c-1', pendingRequest: false })),
    hideDmRequest: vi.fn(() => Promise.resolve({ id: 'c-1', requestHidden: true })),
    unhideDmRequest: vi.fn(() => Promise.resolve({ id: 'c-1' })),
    // 未读总览（R-3）：load() 静默拉取请求角标，默认零未读
    getDmUnreadSummary: vi.fn(() => Promise.resolve({ totalUnread: 0, pendingRequests: 0 })),
    // 搜人开聊（R-6b）+ V125 置顶/免打扰
    searchUsers: vi.fn(() => Promise.resolve({ items: [] as { userId: string; handle: string }[] })),
    createDmConversation: vi.fn(() => Promise.resolve({ id: 'c-new' })),
    pinDmConversation: vi.fn(() => Promise.resolve()),
    unpinDmConversation: vi.fn(() => Promise.resolve()),
    muteDmConversation: vi.fn(() => Promise.resolve()),
    unmuteDmConversation: vi.fn(() => Promise.resolve()),
  },
}))

vi.mock('../shared/PrivacyAuthorizationSheet.vue', () => ({ default: { name: 'PrivacyAuthorizationSheetStub', render: () => null } }))
vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  useDidShow: vi.fn(),
  usePullDownRefresh: vi.fn(),
  useReachBottom: taro.useReachBottom,
}))
vi.mock('../../services/api/content', () => contentApi)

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

function conversation(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    peerUserId: `peer-${id}`,
    peerHandle: '小明',
    lastMessagePreview: '在吗？',
    lastMessageAt: '2026-09-19T08:00:00Z',
    unreadCount: 1,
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
})

describe('v2 私信会话列表', () => {
  it('旧版共享会话显示旧历史标记', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [
      conversation('legacy', { legacyMixedContext: true }),
    ], hasMore: false }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('旧版共用会话')
    expect(wrapper.find('.v2-dm-list__legacy-tag').exists()).toBe(true)
    wrapper.unmount()
  })

  it('混合会话列表按行显示学校限制，仍可读取获准会话摘要', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [
      conversation('direct', { lastMessagePreview: '允许的会话摘要' }),
      conversation('listing', { lastMessagePreview: null, listingId: 'listing', historyRestriction: {
        action: 'secondhand.dm.history', reasonCode: 'SCHOOL_POLICY', policyVersion: 5,
        verificationStatus: 'VERIFIED', recovery: 'SCHOOL_HELP',
      } }),
    ], hasMore: false }]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('允许的会话摘要')
    expect(wrapper.text()).toContain('学校已限制读取此会话的历史消息')
    await wrapper.get('.v2-dm-list__history-remedy').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/help/index' })
    wrapper.unmount()
  })

  it.each(['返回页', '续页'])('%s 收到禁读历史后清除旧摘要，并提供服务端指定的恢复入口', async (entry) => {
    const denied = new V2ApiError({
      code: 'SCHOOL_ACTION_DENIED', number: 30007, httpStatus: 403,
      message: '学校暂停读取会话历史', traceId: 'test', retryable: false, envelope: true,
      details: { action: 'dm.history.read', recovery: 'SCHOOL_HELP' },
    })
    const next = vi.fn().mockResolvedValueOnce({ items: [conversation('old')], hasMore: true }).mockRejectedValue(denied)
    contentApi.listDmConversationsPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('在吗？')
    const vm = wrapper.vm as unknown as {
      conversations: unknown[]; hasMore: boolean; loadMore(): Promise<void>; load(options: { silent: boolean }): Promise<void>
    }
    if (entry === '续页') await vm.loadMore()
    else await vm.load({ silent: true })
    await flushPromises()
    expect(vm.conversations).toEqual([])
    expect(vm.hasMore).toBe(false)
    expect(wrapper.text()).not.toContain('在吗？')
    await wrapper.get('.feige-error-phase__action').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/help/index' })
    wrapper.unmount()
  })

  it('有会话 → success 渲染对方句柄与最后一条消息；点击进入会话详情', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([
      { items: [conversation('c-1')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; openChat: (id: string) => void }
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('小明')
    expect(wrapper.text()).toContain('在吗？')

    vm.openChat('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-1' })
    wrapper.unmount()
  })

  it('空列表 → empty；失败 → error 与文案', async () => {
    contentApi.listDmConversationsPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    empty.unmount()

    contentApi.listDmConversationsPager.mockReturnValueOnce({ next: vi.fn(() => Promise.reject(new NetworkError('断网'))) })
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()
  })

  it('未读角标：>99 截断 99+；blocked 会话如实标注屏蔽', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([
      { items: [conversation('c-hot', { unreadCount: 120 }), conversation('c-blocked', { blocked: true, unreadCount: 0 })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { unreadLabel: (count: number) => string }
    expect(vm.unreadLabel(120)).toBe('99+')
    expect(vm.unreadLabel(3)).toBe('3')
    expect(wrapper.text()).toContain('会话已屏蔽')
    wrapper.unmount()
  })

  it('契约信封错误（非信封网络响应）→ 保守兜底文案', async () => {
    contentApi.listDmConversationsPager.mockReturnValueOnce({
      next: vi.fn(() => Promise.reject(new V2ApiError({
        code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500,
        message: '', traceId: 't', retryable: false, details: {}, envelope: false,
      }))),
    })
    const wrapper = await mountPage()
    expect((wrapper.vm as unknown as { errorText: string }).errorText).toBe('会话加载失败')
    wrapper.unmount()
  })

  it('游标分页：hasMore 时"加载更多"追加；追加失败不丢已有列表且可重试', async () => {
    const pager = makePager([
      { items: [conversation('c-1')], hasMore: true },
      { items: [conversation('c-2')], hasMore: false },
    ])
    contentApi.listDmConversationsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      hasMore: boolean
      conversations: Array<{ id: string }>
      loadMore: () => Promise<void>
    }
    expect(vm.hasMore).toBe(true)

    await vm.loadMore()
    expect(vm.conversations.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    expect(vm.hasMore).toBe(false)

    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()

    const failingPager = {
      next: vi.fn()
        .mockResolvedValueOnce({ items: [conversation('c-1')], hasMore: true })
        .mockRejectedValueOnce(new NetworkError('断网'))
        .mockResolvedValueOnce({ items: [conversation('c-2')], hasMore: false }),
    }
    contentApi.listDmConversationsPager.mockReturnValue(failingPager)
    const failing = await mountPage()
    const failingVm = failing.vm as unknown as { moreError: string; conversations: Array<{ id: string }>; loadMore: () => Promise<void> }
    await failingVm.loadMore()
    expect(failingVm.moreError).toBe('网络不稳定，请检查网络后重试')
    expect(failingVm.conversations.map((item) => item.id)).toEqual(['c-1'])

    await failingVm.loadMore()
    expect(failingVm.conversations.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    failing.unmount()
  })

  it('静默刷新与在途加载更多竞态（D-FA-082）：旧游标页不得拼进刷新后的新列表', async () => {
    // 第一只 pager：首屏立即返回（hasMore），第二页挂住由测试放行——模拟"在途加载更多"。
    let releaseStalePage: (page: { items: unknown[]; hasMore: boolean }) => void = vi.fn()
    let staleCall = 0
    const stalePager = {
      next: vi.fn(() => {
        staleCall += 1
        if (staleCall === 1) {
          return Promise.resolve({ items: [conversation('c-1'), conversation('c-2')], hasMore: true })
        }
        return new Promise((resolve) => { releaseStalePage = resolve })
      }),
    }
    contentApi.listDmConversationsPager.mockReturnValueOnce(stalePager)
    contentApi.listDmConversationsPager.mockReturnValueOnce(makePager([
      { items: [conversation('c-fresh')], hasMore: false },
    ]))

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      conversations: Array<{ id: string }>
      loadMore: () => Promise<void>
      load: (options?: { silent?: boolean }) => Promise<void>
    }
    expect(vm.state).toBe('success')

    const pendingMore = vm.loadMore()
    await flushPromises()
    // 切回 tab 的静默刷新：换新 pager、整列表替换
    await vm.load({ silent: true })
    expect(vm.conversations.map((item) => item.id)).toEqual(['c-fresh'])

    // 旧 pager 的挂起页此刻才回来：代际守卫必须丢弃它
    releaseStalePage({ items: [conversation('c-stale-2')], hasMore: false })
    await pendingMore
    await flushPromises()

    expect(vm.conversations.map((item) => item.id)).toEqual(['c-fresh'])
    wrapper.unmount()
  })

  it('请求双轨（Threads requests 口径）：scope 进查询、接受后静默重拉并提示', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      activeScope: string
      switchScope: (scope: 'dm' | 'requests' | 'hidden') => void
      acceptRequest: (id: string) => Promise<void>
      load: (options?: { silent?: boolean }) => Promise<void>
    }

    vm.switchScope('requests')
    await flushPromises()
    expect(vm.activeScope).toBe('requests')
    // scope 进 pager 查询（首屏拉取用 REQUESTS）
    const lastCall = contentApi.listDmConversationsPager.mock.calls.at(-1)?.[0]
    expect(lastCall).toMatchObject({ scope: 'REQUESTS' })

    await vm.acceptRequest('c-1')
    expect(contentApi.acceptDmRequest).toHaveBeenCalledWith('c-1')
    // 接受后静默重拉（列表移出请求页）
    expect(contentApi.listDmConversationsPager).toHaveBeenCalledTimes(3)

    vm.switchScope('hidden')
    await vm.load()
    expect(contentApi.listDmConversationsPager.mock.calls.at(-1)?.[0]).toMatchObject({ scope: 'HIDDEN' })
    wrapper.unmount()
  })

  it('消息 tab 双页签（Threads /messages 口径）：通知页签首开才挂载拉取，来回切换常驻不重复请求', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activeTab: string; switchTab: (tab: 'dm' | 'notify') => void }
    expect(vm.activeTab).toBe('dm')
    expect(contentApi.listNotifications).not.toHaveBeenCalled()

    vm.switchTab('notify')
    await flushPromises()
    expect(vm.activeTab).toBe('notify')
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(1)

    vm.switchTab('dm')
    vm.switchTab('notify')
    await flushPromises()
    // 面板挂载后常驻：切回来不复挂、不重复拉接口
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  // F1 任务 1：本页是 tabBar.list 登记的第 2 槽。此前默认五槽第 2 槽是「校园跑腿」，
  // 本页无对应槽位 ⇒ 只能写 active:'' ⇒ 站在消息页时底栏没有任何一槽高亮。
  it('自定义 tabBar 激活态写 dm（第 2 槽），不得写空串', async () => {
    const setData = vi.fn()
    taro.getCurrentInstance.mockReturnValue({ page: { getTabBar: () => ({ setData }) } })
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [conversation('c-1')], hasMore: false }]))
    const wrapper = await mountPage()

    const hooks = vi.mocked(useDidShow).mock.calls.map(([cb]) => cb as () => void)
    expect(hooks.length).toBeGreaterThan(0)
    hooks.forEach((cb) => cb())
    await flushPromises()

    expect(setData).toHaveBeenCalledWith({ active: 'dm' })
    expect(setData).not.toHaveBeenCalledWith({ active: '' })
    taro.getCurrentInstance.mockReturnValue(undefined)
    wrapper.unmount()
  })

  it('搜人开聊：输入关键词拉 searchUsers，点人建/复用会话进聊天', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [conversation('c-1')], hasMore: false }]))
    contentApi.searchUsers.mockResolvedValue({ items: [{ userId: 'u9', handle: '新同学' }] } as never)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      keyword: string
      startChatWith: (id: string) => Promise<void>
    }
    vm.keyword = '新同学'
    await flushPromises()
    expect(contentApi.searchUsers).toHaveBeenCalledWith({ query: '新同学', limit: 20 })
    expect(wrapper.text()).toContain('新同学')

    await vm.startChatWith('u9')
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'u9', source: 'SEARCH' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-new' })
    wrapper.unmount()
  })

  it('搜人失败 → 空结果不崩；建会话失败 → toast 不跳页', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [conversation('c-1')], hasMore: false }]))
    contentApi.searchUsers.mockRejectedValue(new Error('net'))
    contentApi.createDmConversation.mockRejectedValue(new Error('net'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { keyword: string; startChatWith: (id: string) => Promise<void> }
    vm.keyword = 'x'
    await flushPromises()
    await vm.startChatWith('u9')
    expect(taro.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('V125 长按会话行 → 动作面板置顶/免打扰分支', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([
      { items: [conversation('c-1', { pinned: true })], hasMore: false },
    ]))
    taro.showActionSheet.mockImplementation(({ success }: { success: (r: { tapIndex: number }) => void }) => {
      success({ tapIndex: 0 })
      return Promise.resolve()
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openConversationActions: (c: unknown) => void }
    vm.openConversationActions({ id: 'c-1', pinned: true, muted: false })
    await flushPromises()
    expect(contentApi.unpinDmConversation).toHaveBeenCalledWith('c-1')
    wrapper.unmount()
  })

  it('hideRequest / unhideRequest 成功静默重拉；失败 toast', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      hideRequest: (id: string) => Promise<void>
      unhideRequest: (id: string) => Promise<void>
    }
    await vm.hideRequest('c-1')
    expect(contentApi.hideDmRequest).toHaveBeenCalledWith('c-1')
    await vm.unhideRequest('c-1')
    expect(contentApi.unhideDmRequest).toHaveBeenCalledWith('c-1')
    contentApi.hideDmRequest.mockRejectedValueOnce(new Error('net'))
    await vm.hideRequest('c-9')
    expect(taro.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('动作在途闸：首个接受请求未返回前，重复触发不重复发起，返回后释放闸', async () => {
    let resolveAccept: () => void = () => undefined
    contentApi.acceptDmRequest.mockImplementationOnce(
      () => new Promise<{ id: string; pendingRequest: boolean }>((resolve) => {
        resolveAccept = () => resolve({ id: 'c-1', pendingRequest: false })
      }),
    )
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      actionPendingId: string | null
      acceptRequest: (id: string) => Promise<void>
    }
    const first = vm.acceptRequest('c-1')
    await flushPromises()
    expect(vm.actionPendingId).toBe('c-1')
    await vm.acceptRequest('c-1')
    expect(contentApi.acceptDmRequest).toHaveBeenCalledTimes(1)
    resolveAccept()
    await first
    await flushPromises()
    expect(vm.actionPendingId).toBeNull()
    wrapper.unmount()
  })

  it('未读角标 >0 时在请求页签外亮角标；点撰写进 dm-new', async () => {
    contentApi.getDmUnreadSummary.mockResolvedValueOnce({ totalUnread: 3, pendingRequests: 5 })
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { openDmNew: () => void; pendingRequests: number }
    expect(vm.pendingRequests).toBe(5)
    vm.openDmNew()
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/dm-new/index' })
    wrapper.unmount()
  })
})


describe('v2 私信会话列表 · 分支补齐', () => {
  it('陌生消息请求角标：>99 显示 99+（避免长数字挤坏子页签）', async () => {
    contentApi.getDmUnreadSummary.mockResolvedValue({ totalUnread: 0, pendingRequests: 150 })
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [conversation('c-1')], hasMore: false }]))
    const wrapper = await mountPage()
    const badge = wrapper.find('.v2-dm-list__scope-badge')
    expect(badge.exists()).toBe(true)
    expect(badge.text()).toBe('99+')
    wrapper.unmount()
  })

  it('搜人结果：句柄为空不炸头像（用 ?）且落回"同学"占位，点击直接开聊', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([{ items: [conversation('c-1')], hasMore: false }]))
    contentApi.searchUsers.mockResolvedValue({ items: [{ userId: 'u-1', handle: '' }, { userId: 'u-2', handle: '阿花' }] })
    contentApi.createDmConversation.mockResolvedValue({ id: 'c-new' })
    const wrapper = await mountPage()
    const input = wrapper.find('.v2-dm-list__search-input')
    await input.setValue('a')
    await flushPromises()
    const people = wrapper.findAll('.v2-dm-list__people .v2-dm-list__item')
    expect(people.length).toBe(2)
    expect(people[0].text()).toContain('?')
    expect(people[0].text()).toContain('同学')
    await people[0].trigger('tap')
    await flushPromises()
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'u-1', source: 'SEARCH' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-new' })
    wrapper.unmount()
  })

  it('商品咨询会话：带 listingId 才钉标签，句柄为空落回"同学"', async () => {
    contentApi.listDmConversationsPager.mockReturnValue(makePager([
      { items: [conversation('c-l', { peerHandle: '', listingId: 'listing-1' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    expect(wrapper.find('.v2-dm-list__listing-tag').exists()).toBe(true)
    expect(wrapper.text()).toContain('同学')
    wrapper.unmount()
  })

  it('卸载时清理在途会话防抖定时器：卸载后快进超时不再重载会话列表', async () => {
    const pager = makePager([{ items: [conversation('c-1')], hasMore: false }])
    contentApi.listDmConversationsPager.mockReturnValue(pager)
    contentApi.searchUsers.mockResolvedValue({ items: [] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { keyword: string }
    vi.useFakeTimers()
    try {
      const callsBefore = pager.next.mock.calls.length
      vm.keyword = '在途关键词'
      await flushPromises()
      wrapper.unmount()
      vi.advanceTimersByTime(400)
      expect(pager.next.mock.calls.length).toBe(callsBefore)
    } finally {
      vi.useRealTimers()
    }
    await flushPromises()
  })
})
