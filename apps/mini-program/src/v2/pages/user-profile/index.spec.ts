/**
 * V2 用户主页用例：内容游标列表（首页/加载更多）、作者资料只取与参数一致的作者快照（缺省"—"）、
 * 关注按 FollowState 切换、私信建会话进 chat、本人主页隐藏关注/私信、空/错态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, identity, contentApi, tradeApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
    useReachBottom: vi.fn(),
    usePullDownRefresh: vi.fn(),
  },
  identity: { me: vi.fn() },
  contentApi: {
    userContentsPager: vi.fn(),
    // 公开资料端点（GET /users/{id}/profile）：默认“查无资料”回落作者快照，旧用例预期不变
    getPublicUserProfile: vi.fn((): Promise<unknown> => Promise.resolve(null)),
    setFollow: vi.fn(),
    createDmConversation: vi.fn(),
    // 关注/粉丝计数行进入 follows 页（2026-10-05）：主页 loadCounts 会调用，给默认空页避免未处理拒绝
    // 关注/粉丝计数行（P3-8）：total 是本轮补进契约 FollowListResponse 的必填真实总数
    listFollows: vi.fn((): Promise<{ items: unknown[]; nextCursor: string | null; hasMore: boolean; total: number }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false, total: 0 })),
    // 拉黑（V55，DM 作用域 v1）：··· 菜单打开时拉清单、动作时设置状态
    listBlockedUsers: vi.fn((): Promise<{ items: { userId: string; blockedAt: string }[]; nextCursor: null; hasMore: boolean }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false })),
    setUserBlocked: vi.fn(),
    // 举报该用户（§7.1 用户侧治理）：与内容/评论举报同一端点族，选中原因即提交
    reportUser: vi.fn(),
    // 关注/粉丝聚合（P3-8）：主页粉丝数改走关系端点的真实计数（契约既有 required 字段）
    getUserRelationship: vi.fn((): Promise<{
      targetUserId: string; following: boolean; followedBy: boolean; mutualFollow: boolean; followersCount: number
    }> => Promise.resolve({
      targetUserId: 'u-9', following: false, followedBy: false, mutualFollow: false, followersCount: 0,
    })),
    // 在售橱窗封面取链（#3）：与内容图同一短时效直链机制
    getMediaDownloadUrl: vi.fn(),
  },
  tradeApi: {
    listUserListings: vi.fn(),
    // 好评率外显（GET /users/{id}/rating）：默认空态，页面 totalCount=0 显示"暂无评价"
    getUserRating: vi.fn((): Promise<{ positiveCount: number; totalCount: number; rate: number; rating: string }> =>
      Promise.resolve({ positiveCount: 0, totalCount: 0, rate: 0, rating: '暂无评价' })),
    getSellerSummary: vi.fn(() => Promise.resolve({ sellerUserId: 'u-9', soldCount: 3 })),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: { ...taro, stopPullDownRefresh: taro.stopPullDownRefresh }, useReachBottom: taro.useReachBottom, usePullDownRefresh: taro.usePullDownRefresh }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/trade', () => tradeApi)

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
    visibility: 'PUBLIC',
    boardName: '广场',
    author: { authorId: 'u-9', handle: '同学甲', verification: 'VERIFIED' },
    title: `标题 ${id}`,
    body: `正文 ${id}`,
    accessGranted: true,
    stats: { reactionCount: 1, commentCount: 0 },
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
  taro.getCurrentInstance.mockReturnValue({ router: { params: { userId: 'u-9' } } })
  taro.getStorageSync.mockReturnValue('')
  identity.me.mockResolvedValue({ userId: 'self-1', nickname: '本人' })
  // 在售橱窗默认空页 + 封面直链就绪，橱窗相关用例单独覆写
  tradeApi.listUserListings.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  contentApi.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/cover.jpg' })
  // clearAllMocks 只清调用记录，不还原 mockResolvedValue；逐例复位“查无资料”默认
  contentApi.getPublicUserProfile.mockImplementation(() => Promise.resolve(null))
})

describe('v2 用户主页', () => {
  it('userContentsPager 首页渲染；作者资料取与参数一致的作者快照；点击内容进详情', async () => {
    const pager = makePager([{ items: [content('c-1')], hasMore: false }])
    contentApi.userContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      items: Array<{ id: string }>
      authorHandle: string
      verificationLabel: string
      openDetail: (id: string) => void
    }
    expect(contentApi.userContentsPager).toHaveBeenCalledWith('u-9', { limit: 10 })
    expect(vm.state).toBe('success')
    expect(vm.items.map((item) => item.id)).toEqual(['c-1'])
    expect(vm.authorHandle).toBe('同学甲')
    expect(vm.verificationLabel).toBe('已认证')
    expect(wrapper.text()).toContain('标题 c-1')

    vm.openDetail('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    wrapper.unmount()
  })

  it('公开资料 disabled：显示不可用提示，不渲染关注/私信按钮，也不冒充“这是你的主页”', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getPublicUserProfile.mockResolvedValue({
      userId: 'u-9', handle: '停用同学', verification: 'UNVERIFIED', verified: false, disabled: true,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { isDisabled: boolean; state: string }
    expect(vm.isDisabled).toBe(true)
    expect(vm.state).toBe('empty')
    expect(wrapper.find('.v2-user__disabled').text()).toContain('该账号当前不可用')
    expect(wrapper.find('.v2-user__btnrow').exists()).toBe(false)
    expect(wrapper.find('.v2-user__self-hint').exists()).toBe(false)
    wrapper.unmount()
  })

  it('公开资料端点：对方没有公开内容也能显示真实昵称/认证，不靠内容作者快照猜', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getPublicUserProfile.mockResolvedValue({
      userId: 'u-9', handle: '公开昵称', verification: 'VERIFIED', verified: true, disabled: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      authorHandle: string
      verificationLabel: string
      avatarInitial: string
    }
    expect(contentApi.getPublicUserProfile).toHaveBeenCalledWith('u-9')
    expect(vm.state).toBe('empty')
    expect(vm.authorHandle).toBe('公开昵称')
    expect(vm.verificationLabel).toBe('已认证')
    expect(vm.avatarInitial).toBe('公')
    wrapper.unmount()
  })

  it('游标加载更多：hasMore=true 追加第二页；结束后不再请求', async () => {
    const pager = makePager([
      { items: [content('c-1')], hasMore: true },
      { items: [content('c-2')], hasMore: false },
    ])
    contentApi.userContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      hasMore: boolean
      loadMore: () => Promise<void>
    }
    expect(vm.hasMore).toBe(true)
    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    expect(vm.hasMore).toBe(false)
    await vm.loadMore()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('作者快照缺省：列表为空 → 空态；匿名/不一致的作者快照不给昵称，显示"—"', async () => {
    contentApi.userContentsPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const empty = await mountPage()
    const emptyVm = empty.vm as unknown as { state: string; authorHandle: string }
    expect(emptyVm.state).toBe('empty')
    expect(emptyVm.authorHandle).toBe('—')
    expect(empty.text()).toContain('TA 还没有发布动态')
    empty.unmount()

    contentApi.userContentsPager.mockReturnValueOnce(makePager([{
      items: [content('c-1', { author: { authorId: 'alias-1', handle: '匿名同学', anonymous: true } })],
      hasMore: false,
    }]))
    const anonymous = await mountPage()
    const anonymousVm = anonymous.vm as unknown as { authorHandle: string; isSelf: boolean }
    expect(anonymousVm.authorHandle).toBe('—')
    expect(anonymousVm.isSelf).toBe(false)
    anonymous.unmount()
  })

  it('关注：初始"关注"，按 setFollow 返回的 FollowState 切换', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.setFollow
      .mockResolvedValueOnce({ targetUserId: 'u-9', following: true, followedAt: '2026-09-20T08:00:00Z' })
      .mockResolvedValueOnce({ targetUserId: 'u-9', following: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { following: boolean; toggleFollow: () => Promise<void> }
    expect(vm.following).toBe(false)
    await vm.toggleFollow()
    expect(contentApi.setFollow).toHaveBeenLastCalledWith({ targetUserId: 'u-9', follow: true })
    expect(vm.following).toBe(true)
    await vm.toggleFollow()
    expect(contentApi.setFollow).toHaveBeenLastCalledWith({ targetUserId: 'u-9', follow: false })
    expect(vm.following).toBe(false)
    wrapper.unmount()
  })

  it('私信：createDmConversation(source=PROFILE) → chat?id=会话ID；本人主页隐藏关注/私信', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    contentApi.createDmConversation.mockResolvedValue({ id: 'conv-1', peerUserId: 'u-9', lastMessageAt: '2026-09-20T08:00:00Z', unreadCount: 0 })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { isSelf: boolean; startDm: () => Promise<void> }
    expect(vm.isSelf).toBe(false)
    await vm.startDm()
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'u-9', source: 'PROFILE' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=conv-1' })
    wrapper.unmount()

    identity.me.mockResolvedValue({ userId: 'u-9', nickname: '本人' })
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    const self = await mountPage()
    const selfVm = self.vm as unknown as { isSelf: boolean }
    expect(selfVm.isSelf).toBe(true)
    expect(self.text()).toContain('这是你的主页')
    self.unmount()
  })

  it('加载失败 → error 展示服务端文案并可重试；缺 userId → 空态', async () => {
    contentApi.userContentsPager.mockReturnValue({
      next: vi.fn(() => Promise.reject(new V2ApiError({
        code: 'USER_NOT_FOUND', number: 10_404, httpStatus: 404,
        message: '用户不存在', traceId: 't', retryable: false, details: {}, envelope: true,
      }))),
    })
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as { state: string; errorText: string }
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('用户不存在')
    failed.unmount()

    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const missing = await mountPage()
    expect((missing.vm as unknown as { state: string }).state).toBe('empty')
    expect(contentApi.userContentsPager).toHaveBeenCalledTimes(1)
    missing.unmount()
  })
})

describe('v2 用户主页 · 拉黑（V55，DM 作用域 v1）', () => {
  async function mountWithPeer(): Promise<VueWrapper<unknown>> {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    identity.me.mockResolvedValue({ userId: 'self-1' })
    return mountPage()
  }

  it('··· 菜单：打开时查拉黑清单（未拉黑 → 动作为"拉黑"）；确认后 setUserBlocked({blocked:true})', async () => {
    const wrapper = await mountWithPeer()
    contentApi.listBlockedUsers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    contentApi.setUserBlocked.mockResolvedValue({ targetUserId: 'u-9', blocked: true })
    taro.showModal.mockResolvedValue({ confirm: true })

    const more = wrapper.findAll('.v2-user__more-btn')
    await more[0]!.trigger('tap')
    await flushPromises()
    expect(contentApi.listBlockedUsers).toHaveBeenCalled()

    const sheet = wrapper.findComponent({ name: 'FeigeActionSheet' })
    await sheet.vm.$emit('select', 'block')
    await flushPromises()
    expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({
      title: expect.stringContaining('拉黑'),
      content: expect.stringContaining('无法互发私信'),
    }))
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'u-9', blocked: true })
    wrapper.unmount()
  })

  it('拉黑确认框点取消 → 不调用 setUserBlocked（Threads 对齐：拉黑有确认框）', async () => {
    const wrapper = await mountWithPeer()
    contentApi.listBlockedUsers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    taro.showModal.mockResolvedValue({ confirm: false })

    const more = wrapper.findAll('.v2-user__more-btn')
    await more[0]!.trigger('tap')
    await flushPromises()
    const sheet = wrapper.findComponent({ name: 'FeigeActionSheet' })
    await sheet.vm.$emit('select', 'block')
    await flushPromises()
    expect(taro.showModal).toHaveBeenCalled()
    expect(contentApi.setUserBlocked).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('已在拉黑清单：动作为"解除拉黑"（blocked=false）', async () => {
    const wrapper = await mountWithPeer()
    contentApi.listBlockedUsers.mockResolvedValue({
      items: [{ userId: 'u-9', blockedAt: '2026-10-05T00:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.setUserBlocked.mockResolvedValue({ targetUserId: 'u-9', blocked: false })

    await wrapper.findAll('.v2-user__more-btn')[0]!.trigger('tap')
    await flushPromises()
    const sheet = wrapper.findComponent({ name: 'FeigeActionSheet' })
    await sheet.vm.$emit('select', 'unblock')
    await flushPromises()
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'u-9', blocked: false })
    wrapper.unmount()
  })
})

describe('v2 用户主页 · 举报该用户（§7.1 用户侧治理）', () => {
  /** 打开「更多」抽屉并保证拉黑清单已就绪（openBlockSheet 会先拉清单再开板）。 */
  async function openMore(): Promise<VueWrapper<unknown>> {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    identity.me.mockResolvedValue({ userId: 'self-1' })
    const wrapper = await mountPage()
    contentApi.listBlockedUsers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    await wrapper.findAll('.v2-user__more-btn')[0]!.trigger('tap')
    await flushPromises()
    return wrapper
  }

  /**
   * 抽屉替身的最小形状：本组用例只读它的 `actions`、并向它发 `select`。
   * （不直接复用 FeigeActionSheet 的实例类型——同页有两个实例，按名字取回的联合类型会把 props 收成 never。）
   */
  type SheetStub = {
    props: (name: 'actions') => { key: string; label: string; danger?: boolean }[]
    vm: { $emit: (event: string, key: string) => void }
  }

  /** 模板里共两个抽屉：第 0 个是拉黑/解除，第 1 个是举报原因（顺序即模板顺序）。 */
  function sheetsOf(wrapper: VueWrapper<unknown>): SheetStub[] {
    return wrapper.findAllComponents({ name: 'FeigeActionSheet' }) as unknown as SheetStub[]
  }

  it('「更多」抽屉首项即「举报该用户」，举报原因抽屉与内容/评论举报同源（8 项）', async () => {
    const wrapper = await openMore()
    const [blockSheet, reportSheet] = sheetsOf(wrapper)
    expect(blockSheet!.props('actions')[0]).toEqual({ key: 'report', label: '举报该用户', danger: true })
    expect(reportSheet!.props('actions').map((a) => a.key)).toEqual([
      'PORN', 'VIOLENCE', 'POLITICAL', 'ADVERTISEMENT', 'HARASSMENT', 'PRIVACY_LEAK', 'FRAUD', 'OTHER',
    ])
    wrapper.unmount()
  })

  it('选中原因即提交 reportUser(userId,{reason})；受理回执 → 「举报已受理」', async () => {
    const wrapper = await openMore()
    contentApi.reportUser.mockResolvedValue({ status: 'RECEIVED' })

    const reportSheet = sheetsOf(wrapper)[1]!
    await reportSheet.vm.$emit('select', 'HARASSMENT')
    await flushPromises()

    expect(contentApi.reportUser).toHaveBeenCalledTimes(1)
    expect(contentApi.reportUser).toHaveBeenCalledWith('u-9', { reason: 'HARASSMENT' })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '举报已受理', icon: 'none' })
    wrapper.unmount()
  })

  it('非 RECEIVED 回执（如已收件）回落为「举报已提交」，不谎报受理', async () => {
    const wrapper = await openMore()
    contentApi.reportUser.mockResolvedValue({ status: 'DUPLICATE' })

    await sheetsOf(wrapper)[1]!.vm.$emit('select', 'FRAUD')
    await flushPromises()

    expect(contentApi.reportUser).toHaveBeenCalledWith('u-9', { reason: 'FRAUD' })
    expect(taro.showToast).toHaveBeenCalledWith({ title: '举报已提交', icon: 'none' })
    wrapper.unmount()
  })

  it('域外原因值直接丢弃：不打端点（不把服务端枚举没有的值发出去）', async () => {
    const wrapper = await openMore()
    await sheetsOf(wrapper)[1]!.vm.$emit('select', 'NOT_A_REASON')
    await flushPromises()
    expect(contentApi.reportUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('提交失败 → 失败提示，且提交中标记复位（可再次提交）', async () => {
    const wrapper = await openMore()
    contentApi.reportUser.mockRejectedValueOnce(new Error('boom'))

    await sheetsOf(wrapper)[1]!.vm.$emit('select', 'OTHER')
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '举报提交失败', icon: 'none' })
    expect((wrapper.vm as unknown as { reportSubmitting: boolean }).reportSubmitting).toBe(false)

    contentApi.reportUser.mockResolvedValueOnce({ status: 'RECEIVED' })
    await sheetsOf(wrapper)[1]!.vm.$emit('select', 'OTHER')
    await flushPromises()
    expect(contentApi.reportUser).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })
})

describe('v2 用户主页 · 在售橱窗（#3）', () => {
  function listing(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
    return {
      id,
      seller: { authorId: 'u-9', handle: '同学甲', verification: 'VERIFIED' },
      title: `在售好物 ${id}`,
      conditionLevel: 'GOOD',
      priceAmountMinor: 12500,
      currency: 'CNY',
      state: 'ON_SALE',
      createdAt: '2026-10-01T08:00:00Z',
      ...overrides,
    }
  }

  it('橱窗渲染：调 listUserListings，封面取链、标题与简洁价签可见', async () => {
    tradeApi.listUserListings.mockResolvedValue({
      items: [listing('ls-1', { mediaIds: ['m-1'] }), listing('ls-2', { priceAmountMinor: 8 })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      showcaseItems: Array<{ id: string }>
      showcaseCoverOf: (item: Record<string, unknown>) => string
      priceYuanOfListing: (item: Record<string, unknown>) => string
      openListingDetail: (listingId: string) => void
    }
    await flushPromises()
    expect(tradeApi.listUserListings).toHaveBeenCalledWith('u-9', { limit: 10 })
    expect(vm.showcaseItems.map((item) => item.id)).toEqual(['ls-1', 'ls-2'])
    expect(vm.showcaseCoverOf({ mediaIds: ['m-1'] })).toBe('https://cdn.example.test/cover.jpg')
    expect(vm.priceYuanOfListing({ priceAmountMinor: 12500 })).toBe('125')
    expect(vm.priceYuanOfListing({ priceAmountMinor: 808 })).toBe('8.08')
    expect(wrapper.text()).toContain('Ta的在售')
    expect(wrapper.text()).toContain('在售好物 ls-1')

    vm.openListingDetail?.('ls-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/secondhand-order/index?listingId=ls-1',
    })
    wrapper.unmount()
  })

  it('关注/粉丝计数行可点：跳 follows 页并携带关系参数', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const counts = wrapper.findAll('.v2-user__count')
    // counts[0]=关注 counts[1]=粉丝 counts[2]=好评率行（只读展示，不跳 follows）
    expect(counts.length).toBe(3)
    await counts[0]!.trigger('tap')
    await counts[1]!.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/follows/index?userId=u-9&relation=FOLLOWING',
    })
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/follows/index?userId=u-9&relation=FOLLOWERS',
    })
    wrapper.unmount()
  })

  it('从二手商品进入时仅展示完成卖单数，不拉取全站好评率', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { userId: 'u-9', source: 'SECONDHAND' } } })
    const wrapper = await mountPage()
    await flushPromises()
    expect(tradeApi.getSellerSummary).toHaveBeenCalledWith('u-9')
    expect(tradeApi.getUserRating).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('已售出 3 件')
    expect(wrapper.text()).not.toContain('暂无评价')
    wrapper.unmount()
  })

  it('橱窗失败静默降级：listUserListings 拒绝时列表清空、不拖垮主页内容流', async () => {
    tradeApi.listUserListings.mockRejectedValue(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500, message: '网关异常',
      traceId: 'trace-up-1', retryable: false, details: {}, envelope: true,
    }))
    const pager = makePager([{ items: [content('c-1')], hasMore: false }])
    contentApi.userContentsPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { showcaseItems: unknown[]; state: string }
    await flushPromises()
    expect(vm.showcaseItems).toEqual([])
    expect(vm.state).toBe('success')
    expect(wrapper.text()).not.toContain('Ta的在售')
    wrapper.unmount()
  })

  it('封面取链失败按"无图"占位：卡片仍有标题与价格', async () => {
    tradeApi.listUserListings.mockResolvedValue({
      items: [listing('ls-9', { mediaIds: ['m-broken'] })],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.getMediaDownloadUrl.mockRejectedValue(new Error('直链失败'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { showcaseCoverOf: (item: Record<string, unknown>) => string }
    await flushPromises()
    expect(vm.showcaseCoverOf({ mediaIds: ['m-broken'] })).toBe('')
    expect(wrapper.text()).toContain('在售好物 ls-9')
    wrapper.unmount()
  })
})

describe('v2 用户主页 · 计数与下拉刷新（论坛 P3-8）', () => {
  // 计数与刷新用例只关心头部数据：内容流给一页最小成功响应，避免 load() 落到 error 态干扰断言
  beforeEach(() => {
    contentApi.userContentsPager.mockReturnValue(makePager([{ items: [content('c-1')], hasMore: false }]))
    tradeApi.listUserListings.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
  })

  it('粉丝数走关系端点的真实计数，不再被一页 items 上限压缩成 "99+"', async () => {
    contentApi.getUserRelationship.mockResolvedValue({
      targetUserId: 'u-9', following: false, followedBy: false, mutualFollow: false, followersCount: 137,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { followersCount: string; followingCount: string }
    await flushPromises()
    expect(contentApi.getUserRelationship).toHaveBeenCalledWith('u-9')
    expect(vm.followersCount).toBe('137')
    // 关注数同样走精确总数（默认 mock total=0）
    expect(vm.followingCount).toBe('0')
    wrapper.unmount()
  })

  it('粉丝数上万走"万"口径；关系端点失败时保持 "0" 而不是把页面拖进错误态', async () => {
    contentApi.getUserRelationship.mockResolvedValue({
      targetUserId: 'u-9', following: false, followedBy: false, mutualFollow: false, followersCount: 12_340,
    })
    const big = await mountPage()
    await flushPromises()
    expect((big.vm as unknown as { followersCount: string }).followersCount).toBe('1.2万')
    big.unmount()

    contentApi.getUserRelationship.mockRejectedValue(new Error('boom'))
    const failed = await mountPage()
    await flushPromises()
    expect((failed.vm as unknown as { followersCount: string }).followersCount).toBe('0')
    expect((failed.vm as unknown as { state: string }).state).toBe('success')
    failed.unmount()
  })

  it('关注数走契约 total 的精确值：一页装不下也不再退化成 "99+"', async () => {
    // 契约口径：total 是关系总数，与 items 长度无关（隐私不可见的人不进 items 但仍计入）
    contentApi.listFollows.mockImplementation(() => Promise.resolve({
      items: Array.from({ length: 1 }, (_, index) => ({ userId: `u-${index}` })),
      nextCursor: 'C2', hasMore: true, total: 2048,
    }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { followingCount: string }
    expect(vm.followingCount).toBe('2048')
    // 只为取计数：不需要拉一页条目
    expect(contentApi.listFollows).toHaveBeenCalledWith({ userId: 'u-9', relation: 'FOLLOWING', limit: 1 })
    wrapper.unmount()
  })

  it('关注数端点失败或 total 缺失 → 保持 "0"，不把页面拖进错误态', async () => {
    contentApi.listFollows.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { followingCount: string; state: string }
    expect(vm.followingCount).toBe('0')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('下拉刷新：内容流与计数一起重拉，并收起刷新态', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const callsBefore = contentApi.getUserRelationship.mock.calls.length
    const refresh = taro.usePullDownRefresh.mock.calls[0][0] as () => Promise<void>
    await refresh()
    await flushPromises()
    expect(contentApi.getUserRelationship.mock.calls.length).toBe(callsBefore + 1)
    expect(taro.stopPullDownRefresh).toHaveBeenCalled()
    wrapper.unmount()
  })

  // ---------- 状态标签（F2 §4.1 第 7 条） ----------

  it('非公开态内容带状态标签，公开态不带（同一条列表两种态）', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{
      items: [content('c-pending', { state: 'PENDING_REVIEW' }), content('c-pub')],
      hasMore: false,
    }]))
    const wrapper = await mountPage()
    await flushPromises()

    const tags = wrapper.findAll('.feige-post-card__state-tag')
    expect(tags).toHaveLength(1)
    expect(tags[0]!.text()).toBe('审核中')
    wrapper.unmount()
  })

  it('已下架（响应侧词汇 REMOVED）显示为「已下架」', async () => {
    contentApi.userContentsPager.mockReturnValue(makePager([{
      items: [content('c-removed', { state: 'REMOVED' })],
      hasMore: false,
    }]))
    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.find('.feige-post-card__state-tag').text()).toBe('已下架')
    wrapper.unmount()
  })
})
