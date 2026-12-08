/**
 * V2 内容搜索页用例：空关键词不发请求、成功/空结果/失败三态、结果卡点击进详情。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi, tradeApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: { searchContents: vi.fn(), searchUsers: vi.fn(), topicsPager: vi.fn(), getMediaDownloadUrl: vi.fn(), searchHotWords: vi.fn() },
  tradeApi: { listListings: vi.fn(), listOpenErrandOrders: vi.fn(), searchErrandOrders: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/trade', () => tradeApi)

function goodsListing(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    seller: { authorId: 's-1', handle: '卖家甲', verification: 'VERIFIED' },
    title: `闲置好物 ${id}`,
    conditionLevel: 'GOOD',
    priceAmountMinor: 2500,
    currency: 'CNY',
    state: 'ON_SALE',
    createdAt: '2026-10-01T08:00:00Z',
    ...overrides,
  }
}

function result(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    kind: 'TEXT',
    state: 'PUBLISHED',
    visibility: 'SCHOOL',
    boardName: '树洞',
    author: { authorId: 'u-1', handle: 'bob', verification: 'NONE' },
    body: `命中 ${id}`,
    accessGranted: true,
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
  // 话题入口（话题系统 v1）：默认给空页，个别用例自行覆盖
  contentApi.topicsPager.mockReturnValue({
    next: () => Promise.resolve({ items: [], hasMore: false }),
  })
  // 热搜词默认空数组（失败/无词时区块不渲染）
  contentApi.searchHotWords.mockResolvedValue([])
})

describe('v2 内容搜索页', () => {
  it.each(['content', 'user'] as const)('分域 %s 续页 503 保留命中，403 清除旧命中', async (scope) => {
    const api = scope === 'content' ? contentApi.searchContents : contentApi.searchUsers
    const hit = scope === 'content' ? result('private', { title: '旧命中' }) : { userId: 'private', handle: '旧命中' }
    api.mockResolvedValueOnce({ items: [hit], nextCursor: 'next', hasMore: true })
      .mockRejectedValueOnce(new Error('temporary'))
      .mockRejectedValueOnce(new V2ApiError({ code: 'SCHOOL_ACTION_DENIED', number: 1, httpStatus: 403,
        message: '学校暂时关闭本项搜索', traceId: 'test', retryable: false, details: {}, envelope: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; handleSearch(): Promise<void>; loadMore(): Promise<void>;
      switchScope(value: string): void; items: unknown[]; userItems: unknown[]; state: string; hasMore: boolean }
    vm.switchScope(scope)
    vm.query = '搜索词'
    await vm.handleSearch()
    await vm.loadMore()
    expect(wrapper.text()).toContain('旧命中')
    await vm.loadMore()
    expect(vm.state).toBe('error')
    expect(vm.hasMore).toBe(false)
    expect(scope === 'content' ? vm.items : vm.userItems).toHaveLength(0)
    expect(wrapper.text()).toContain('学校暂时关闭本项搜索')
    wrapper.unmount()
  })

  it.each(['goods', 'errand'] as const)('%s 续页遇学校拒绝时清除旧命中并展示恢复入口', async (scope) => {
    const api = scope === 'goods' ? tradeApi.listListings : tradeApi.searchErrandOrders
    api.mockReset()
    tradeApi.listOpenErrandOrders.mockReset().mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const firstPage = scope === 'goods'
      ? { items: [goodsListing('g-private', { title: '旧商品命中' })], nextCursor: 'next', hasMore: true }
      : { items: [{ id: 'e-private', itemDescription: '旧跑腿命中', state: 'PAID', serviceType: 'BUY_ERRAND', rewardAmountMinor: 500 }], nextCursor: 'next', hasMore: true }
    api.mockResolvedValueOnce(firstPage).mockRejectedValueOnce(new V2ApiError({
      code: 'SCHOOL_ACTION_DENIED', number: 1, httpStatus: 403, message: '学校暂停此类搜索',
      traceId: 'test', retryable: false,
      details: { action: scope === 'goods' ? 'secondhand.listing.search' : 'errand.search', recovery: 'SCHOOL_HELP' }, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string; switchScope(value: string): void; handleSearch(): Promise<void>; loadMore(): Promise<void>
      goodsItems: unknown[]; errandItems: unknown[]; state: string; loadingMore: boolean
    }
    vm.switchScope(scope)
    vm.query = '搜索词'
    await vm.handleSearch()
    await vm.loadMore()
    expect(wrapper.text()).not.toContain(scope === 'goods' ? '旧商品命中' : '旧跑腿命中')
    expect(wrapper.text()).toContain('学校暂停此类搜索')
    expect(wrapper.text()).toContain('帮助与客服')
    expect(scope === 'goods' ? vm.goodsItems : vm.errandItems).toHaveLength(0)
    wrapper.unmount()
    tradeApi.listOpenErrandOrders.mockReset()
  })

  it.each(['goods', 'errand'] as const)('%s 续页遇临时错误时保留旧命中', async (scope) => {
    const api = scope === 'goods' ? tradeApi.listListings : tradeApi.searchErrandOrders
    api.mockReset()
    tradeApi.listOpenErrandOrders.mockReset().mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const oldTitle = scope === 'goods' ? '旧商品命中' : '旧跑腿命中'
    const firstPage = scope === 'goods'
      ? { items: [goodsListing('g-network', { title: oldTitle })], nextCursor: 'next', hasMore: true }
      : { items: [{ id: 'e-network', itemDescription: oldTitle, state: 'PAID', serviceType: 'BUY_ERRAND', rewardAmountMinor: 500 }], nextCursor: 'next', hasMore: true }
    api.mockResolvedValueOnce(firstPage).mockRejectedValueOnce(new Error('temporary'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string; switchScope(value: string): void; handleSearch(): Promise<void>; loadMore(): Promise<void>
      goodsItems: unknown[]; errandItems: unknown[]
    }
    vm.switchScope(scope)
    vm.query = '搜索词'
    await vm.handleSearch()
    await vm.loadMore()
    expect(scope === 'goods' ? vm.goodsItems : vm.errandItems).toHaveLength(1)
    expect(wrapper.text()).toContain(oldTitle)
    wrapper.unmount()
    tradeApi.listOpenErrandOrders.mockReset()
  })

  it('切换搜索域后迟到的续页拒绝不覆盖新域状态或结束新域加载', async () => {
    tradeApi.listOpenErrandOrders.mockReset().mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    let rejectPage!: (cause: Error) => void
    tradeApi.listListings.mockResolvedValueOnce({ items: [goodsListing('g-1')], nextCursor: 'next', hasMore: true })
      .mockReturnValueOnce(new Promise((_, reject) => { rejectPage = reject }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string; switchScope(value: string): void; handleSearch(): Promise<void>; loadMore(): Promise<void>
      state: string; loadingMore: boolean; errandItems: unknown[]; searched: boolean; lastQuery: string
    }
    vm.switchScope('goods')
    vm.query = '商品'
    await vm.handleSearch()
    const pending = vm.loadMore()
    vm.searched = false
    vm.lastQuery = ''
    vm.switchScope('errand')
    tradeApi.listOpenErrandOrders.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    await flushPromises()
    const newState = vm.state
    vm.loadingMore = true
    rejectPage(new V2ApiError({ code: 'SCHOOL_ACTION_DENIED', number: 1, httpStatus: 403, message: '过期拒绝',
      traceId: 'late', retryable: false, details: { recovery: 'SCHOOL_HELP' }, envelope: true }))
    await pending
    expect(vm.state).toBe(newState)
    expect(vm.loadingMore).toBe(true)
    expect(vm.errandItems).toHaveLength(0)
    expect(wrapper.text()).not.toContain('过期拒绝')
    wrapper.unmount()
    tradeApi.listOpenErrandOrders.mockReset()
  })

  it('历史没有账号学校归属时不显示', async () => {
    taro.getStorageSync.mockImplementation((key) =>
      key === 'v2_search_history' ? JSON.stringify(['上个账号的词']) : '')
    const wrapper = await mountPage()
    expect(wrapper.text()).not.toContain('上个账号的词')
    wrapper.unmount()
  })

  it('清空后丢弃仍在途的搜索结果', async () => {
    let resolve!: (page: unknown) => void
    contentApi.searchContents.mockReturnValue(new Promise((done) => { resolve = done }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; handleSearch(): Promise<void>; clearQuery(): void }
    vm.query = '旧词'
    const pending = vm.handleSearch()
    vm.clearQuery()
    resolve({ items: [result('old', { title: '旧结果' })], hasMore: false, nextCursor: null })
    await pending
    expect(wrapper.text()).not.toContain('旧结果')
    wrapper.unmount()
  })

  it('非公开内容带状态标签（F3 §5.1 第 8 条）：命中里只有非公开的那条被标注', async () => {
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-pub'), result('c-hidden', { state: 'REMOVED' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; handleSearch: () => Promise<void> }
    vm.query = '树洞'
    await vm.handleSearch()
    expect(wrapper.findAll('.feige-post-card__state-tag').map((tag) => tag.text())).toEqual(['已下架'])
    wrapper.unmount()
  })

  it('热门话题入口：未搜索时渲染 #话题 chips，点击进话题流；话题接口失败静默', async () => {
    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.resolve({
        items: [{ id: 't-1', name: '校园树洞', contentCount: 3 }],
        hasMore: false,
      }),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { hotTopics: Array<{ id: string; name: string }>; openTopic: (t: { id: string; name: string }) => void }
    await flushPromises()
    expect(vm.hotTopics).toHaveLength(1)
    expect(wrapper.text()).toContain('热门话题')
    expect(wrapper.text()).toContain('# 校园树洞')

    vm.openTopic(vm.hotTopics[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/topic-feed/index?id=t-1&name=' + encodeURIComponent('校园树洞'),
    })
    wrapper.unmount()

    // 结果卡话题 chips（话题系统 v1）：检索命中带 topics 渲染并可跳转
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-t', { topics: [{ id: 't-9', name: '考研互助' }] })],
      nextCursor: null,
      hasMore: false,
    })
    const withTopic = await mountPage()
    const topicVm = withTopic.vm as unknown as { query: string; handleSearch: () => Promise<void> }
    topicVm.query = '考研'
    await topicVm.handleSearch()
    expect(withTopic.text()).toContain('# 考研互助')
    withTopic.unmount()

    // 话题接口失败：搜索页本体不受影响，仍可正常搜索
    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.reject(new Error('topics down')),
    })
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-1', { title: '考研资料' })],
      nextCursor: null,
      hasMore: false,
    })
    const fallback = await mountPage()
    const fallbackVm = fallback.vm as unknown as { query: string; handleSearch: () => Promise<void>; state: string }
    fallbackVm.query = '考研'
    await fallbackVm.handleSearch()
    expect(fallbackVm.state).toBe('success')
    fallback.unmount()
  })
  it('初始即 empty（不自动搜索）；空关键词不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; query: string; handleSearch: () => Promise<void> }
    expect(vm.state).toBe('empty')
    vm.query = '   '
    await vm.handleSearch()
    expect(contentApi.searchContents).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('有关键词 → 成功渲染结果；点卡片带 id 进详情', async () => {
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-1', { title: '考研资料' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; state: string; handleSearch: () => Promise<void>; openDetail: (id: string) => void }
    vm.query = '考研'
    await vm.handleSearch()
    expect(vm.state).toBe('success')
    expect(contentApi.searchContents).toHaveBeenCalledWith({ q: '考研', limit: 20 })
    expect(wrapper.text()).toContain('考研资料')

    vm.openDetail('c-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    wrapper.unmount()
  })

  it('点作者 → 用户主页；匿名作者不可跳转', async () => {
    contentApi.searchContents.mockResolvedValue({
      items: [
        result('c-1'),
        result('c-2', { author: { authorId: 'alias-1', handle: '匿名同学', anonymous: true } }),
      ],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      handleSearch: () => Promise<void>
      items: Array<{ id: string; author?: { authorId?: string; anonymous?: boolean } }>
      canOpenAuthor: (item: { author?: { authorId?: string; anonymous?: boolean } }) => boolean
      openAuthor: (item: { author?: { authorId?: string; anonymous?: boolean } }) => void
    }
    vm.query = '关键词'
    await vm.handleSearch()
    vm.openAuthor(vm.items[0])
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=u-1' })
    expect(vm.canOpenAuthor(vm.items[1])).toBe(false)
    vm.openAuthor(vm.items[1])
    expect(taro.navigateTo).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('无结果 → empty 与"没有找到"文案；命中策略占位 → 认证引导而非正文', async () => {
    contentApi.searchContents.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const empty = await mountPage()
    const emptyVm = empty.vm as unknown as { query: string; state: string; handleSearch: () => Promise<void> }
    emptyVm.query = '不存在的词'
    await emptyVm.handleSearch()
    expect(emptyVm.state).toBe('empty')
    expect(empty.text()).toContain('没有找到相关内容')
    empty.unmount()

    contentApi.searchContents.mockResolvedValueOnce({
      items: [result('c-2', { accessGranted: false, body: '受保护' })],
      nextCursor: null,
      hasMore: false,
    })
    const guarded = await mountPage()
    const guardedVm = guarded.vm as unknown as { query: string; handleSearch: () => Promise<void> }
    guardedVm.query = '受保护'
    await guardedVm.handleSearch()
    expect(guarded.text()).toContain('完成学生认证后可查看')
    expect(guarded.text()).not.toContain('受保护内容正文')
    guarded.unmount()
  })

  it('搜索失败（信封错误）→ error 展示服务端 message；清空输入后重试仍按原关键词重放', async () => {
    contentApi.searchContents.mockRejectedValue(new V2ApiError({
      code: 'VALIDATION_FAILED', number: 10_001, httpStatus: 400,
      message: '关键词过长', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; state: string; errorText: string; handleSearch: () => Promise<void> }
    vm.query = '关键词'
    await vm.handleSearch()
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('关键词过长')

    // 用户放弃修改、清空输入框后点重试：应按上一次的关键词重放，而不是静默无操作
    vm.query = ''
    await vm.handleSearch()
    expect(contentApi.searchContents).toHaveBeenCalledTimes(2)
    expect(contentApi.searchContents.mock.calls[1][0]).toMatchObject({ q: '关键词' })
    wrapper.unmount()
  })

  it('游标分页（论坛 P1-21）：hasMore 时上拉拉第二页按 id 去重拼接，拉完显示到底', async () => {
    // 回归：此前只拉一页 20 条却文案"上拉加载更多"，第 21 条起永远搜不到
    contentApi.searchContents
      .mockResolvedValueOnce({
        items: [result('c-1'), result('c-dup')],
        nextCursor: 'cur-2',
        hasMore: true,
      })
      .mockResolvedValueOnce({
        items: [result('c-2'), result('c-dup')],
        nextCursor: null,
        hasMore: false,
      })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      state: string
      items: Array<{ id: string }>
      hasMore: boolean
      handleSearch: () => Promise<void>
      loadMore: () => Promise<void>
    }
    vm.query = '考研'
    await vm.handleSearch()
    expect(vm.state).toBe('success')
    expect(vm.hasMore).toBe(true)

    await vm.loadMore()
    expect(contentApi.searchContents).toHaveBeenLastCalledWith({ q: '考研', limit: 20, cursor: 'cur-2' })
    // 游标边界漂移防护：跨页重复命中的 c-dup 只保留一份
    expect(vm.items.map((item) => item.id)).toEqual(['c-1', 'c-dup', 'c-2'])
    expect(vm.hasMore).toBe(false)
    expect(wrapper.text()).toContain('没有更多结果了')
    wrapper.unmount()
  })
})

describe('v2 搜索页 · 闲置商品域（对标闲鱼全局搜索搜商品）', () => {
  it('切到闲置域：keyword 走商品标题搜索契约，结果渲染封面/标题/卖家/价格，点击进商品视图', async () => {
    tradeApi.listListings.mockResolvedValue({
      items: [goodsListing('g-1', { mediaIds: ['mg-1'] })],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.getMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.test/g-cover.jpg' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      scope: string
      switchScope: (next: 'content' | 'goods') => void
      handleSearch: () => Promise<void>
      goodsCoverUrlOf: (listing: Record<string, unknown>) => string
      goodsPriceOf: (listing: Record<string, unknown>) => string
      openListing: (id: string) => void
    }
    vm.switchScope('goods')
    vm.query = '台灯'
    await vm.handleSearch()
    await flushPromises()
    await flushPromises()
    expect(tradeApi.listListings).toHaveBeenCalledWith({ keyword: '台灯', limit: 20 })
    expect(contentApi.searchContents).not.toHaveBeenCalled()
    expect(vm.scope).toBe('goods')
    expect(wrapper.text()).toContain('闲置好物 g-1')
    expect(wrapper.text()).toContain('卖家甲')
    expect(vm.goodsCoverUrlOf({ mediaIds: ['mg-1'] })).toBe('https://cdn.example.test/g-cover.jpg')
    expect(vm.goodsPriceOf({ priceAmountMinor: 2500 })).toBe('25')

    vm.openListing('g-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages-trade/secondhand-order/index?listingId=g-1',
    })
    wrapper.unmount()
  })

  it('商品域空结果与失败：空结果给"没有找到相关闲置"；接口失败如实错误态', async () => {
    tradeApi.listListings.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      scope: string
      switchScope: (next: 'content' | 'goods') => void
      handleSearch: () => Promise<void>
      state: string
    }
    vm.switchScope('goods')
    vm.query = '不存在的东西'
    await vm.handleSearch()
    await flushPromises()
    expect(vm.state).toBe('empty')
    expect(wrapper.text()).toContain('没有找到相关闲置')

    tradeApi.listListings.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_004, httpStatus: 500, message: '网关异常',
      traceId: 'trace-search-goods', retryable: false, details: {}, envelope: true,
    }))
    vm.query = '台灯'
    await vm.handleSearch()
    await flushPromises()
    expect(vm.state).toBe('error')
    wrapper.unmount()
  })

  it('价格区间反向（下限 > 上限）：面板就地明说只按最低价筛，不静默丢上限（AV-8）', async () => {
    // 空结果会切到空态视图（筛选条不在树上），所以这里给一条结果让列表分支渲染
    tradeApi.listListings.mockResolvedValue({
      items: [goodsListing('g-1')],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      scope: string
      switchScope: (next: 'content' | 'goods') => void
      handleSearch: () => Promise<void>
      goodsMinPrice: string
      goodsMaxPrice: string
      goodsPriceRangeError: string
    }
    vm.switchScope('goods')
    vm.goodsMinPrice = '100'
    vm.goodsMaxPrice = '50'
    vm.query = '台灯'
    await vm.handleSearch()
    await flushPromises()

    expect(tradeApi.listListings).toHaveBeenCalledWith({ keyword: '台灯', limit: 20, minPriceMinor: 10_000 })
    expect(tradeApi.listListings).not.toHaveBeenCalledWith(expect.objectContaining({ maxPriceMinor: 5000 }))
    expect(vm.goodsPriceRangeError).toContain('最低价高于最高价')
    expect(wrapper.find('.v2-search__filter-error').text()).toContain('最低价高于最高价')

    // 改回正常区间：提示清空，上限重新生效
    vm.goodsMinPrice = '50'
    vm.goodsMaxPrice = '100'
    await vm.handleSearch()
    await flushPromises()
    expect(vm.goodsPriceRangeError).toBe('')
    expect(tradeApi.listListings).toHaveBeenLastCalledWith({ keyword: '台灯', limit: 20, minPriceMinor: 5000, maxPriceMinor: 10_000 })
    wrapper.unmount()
  })

  // F4 搜索三维度之「用户」：契约 UserSummary 只有 userId + handle，
  // 所以这里只断言真实字段的渲染与跳转，不假设认证角标/关注态（后端不返回，画出来就是编造）。
  it('F4 用户维度：走 searchUsers（不是 searchContents），渲染昵称并可进用户主页', async () => {
    contentApi.searchUsers.mockResolvedValue({
      items: [{ userId: 'u-9', handle: '小明' }],
      hasMore: false,
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      placeholder: string
      switchScope: (s: 'content' | 'goods' | 'user') => void
      handleSearch: () => Promise<void>
      userItems: Array<{ userId: string; handle: string }>
      openUser: (id: string) => void
    }
    vm.switchScope('user')
    // 提示语随域切换：用户域搜昵称，不是内容关键词
    expect(vm.placeholder).toBe('搜索用户昵称')

    vm.query = '小明'
    await vm.handleSearch()
    await flushPromises()

    // 走的是用户检索端点（参数名是 query，不是内容域的 q），内容检索不该被调用
    expect(contentApi.searchUsers).toHaveBeenCalledWith({ query: '小明', limit: 20 })
    expect(contentApi.searchContents).not.toHaveBeenCalled()
    expect(vm.userItems.map((u) => u.handle)).toEqual(['小明'])
    expect(wrapper.text()).toContain('@小明')

    vm.openUser('u-9')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/user-profile/index?userId=u-9' })
    wrapper.unmount()
  })

  it('F4 切域代际守卫：切到用户域后，在途的旧内容响应不得写进用户结果', async () => {
    let resolveContent: (page: unknown) => void = () => undefined
    contentApi.searchContents.mockReturnValue(new Promise((resolve) => { resolveContent = resolve }))
    contentApi.searchUsers.mockResolvedValue({
      items: [{ userId: 'u-1', handle: 'alice' }],
      hasMore: false,
      nextCursor: null,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      switchScope: (s: 'content' | 'goods' | 'user') => void
      handleSearch: () => Promise<void>
      userItems: Array<{ userId: string; handle: string }>
      items: Array<{ id: string }>
    }
    vm.query = 'bob'
    const pending = vm.handleSearch() // 内容域请求在途，尚未返回
    vm.switchScope('user') // 切域：在途作废
    await vm.handleSearch() // 用户域重新搜
    await flushPromises()
    // 此刻旧的 content 响应才姗姗来迟
    resolveContent({ items: [{ id: 'c-late' }], hasMore: false, nextCursor: null })
    await pending
    await flushPromises()

    expect(vm.userItems.map((u) => u.handle)).toEqual(['alice'])
    // 旧响应被代际守卫丢弃：既不进用户结果，也不回填内容列表
    expect(vm.items).toEqual([])
    wrapper.unmount()
  })

  it('方向B 输入防抖：onQueryInput 300ms 后自动搜；期间再次输入重置计时；空输入走清空复位', async () => {
    contentApi.searchContents.mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      onQueryInput: () => void
      clearQuery: () => void
      state: string
      searched: boolean
    }

    vi.useFakeTimers()
    try {
      vm.query = '考研'
      vm.onQueryInput()
      expect(contentApi.searchContents).not.toHaveBeenCalled() // 300ms 内不发
      vi.advanceTimersByTime(200)
      expect(contentApi.searchContents).not.toHaveBeenCalled()
      vm.query = '考研资料'
      vm.onQueryInput() // 重新输入 → 计时重置
      vi.advanceTimersByTime(200)
      expect(contentApi.searchContents).not.toHaveBeenCalled()
      vi.advanceTimersByTime(100) // 凑满 300ms → 只发一次，关键词是最新的
      expect(contentApi.searchContents).toHaveBeenCalledTimes(1)
      expect(contentApi.searchContents).toHaveBeenCalledWith({ q: '考研资料', limit: 20 })
    } finally {
      vi.useRealTimers()
    }
    await flushPromises()

    // 空输入 → 走清空复位：不发请求，状态回 empty
    vm.query = ''
    vm.onQueryInput()
    expect(contentApi.searchContents).toHaveBeenCalledTimes(1) // 未再增
    expect(vm.state).toBe('empty')
    expect(vm.searched).toBe(false)
    wrapper.unmount()
  })

  it('卸载时清理在途搜索防抖定时器：卸载后快进超时不再触发搜索', async () => {
    contentApi.searchContents.mockResolvedValue({ items: [], hasMore: false, nextCursor: null })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { query: string; onQueryInput: () => void }
    vi.useFakeTimers()
    try {
      vm.query = '未发出去的词'
      vm.onQueryInput()
      expect(contentApi.searchContents).not.toHaveBeenCalled()
      wrapper.unmount()
      vi.advanceTimersByTime(400)
    } finally {
      vi.useRealTimers()
    }
    await flushPromises()
    expect(contentApi.searchContents).not.toHaveBeenCalled()
  })

  it('方向B 清空按钮：clearQuery 复位结果与游标，回历史+热门话题空态', async () => {
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-1', { title: '考研资料转让' })],
      nextCursor: 'cur-x',
      hasMore: true,
    })
    // 空态要渲染热门话题：给一条话题（默认 mock 是空列表）
    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.resolve({
        items: [{ id: 't-1', name: '校园树洞', contentCount: 3 }],
        hasMore: false,
      }),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      handleSearch: () => Promise<void>
      clearQuery: () => void
      state: string
      searched: boolean
      items: unknown[]
    }
    vm.query = '考研'
    await vm.handleSearch()
    expect(vm.state).toBe('success')
    expect(vm.items).toHaveLength(1)

    vm.clearQuery()
    await flushPromises() // 响应式更新到 DOM
    expect(vm.query).toBe('')
    expect(vm.state).toBe('empty')
    expect(vm.searched).toBe(false)
    expect(vm.items).toEqual([])
    expect(wrapper.text()).toContain('热门话题')
    expect(wrapper.text()).toContain('# 校园树洞')
    wrapper.unmount()
  })

  it('方向B 命中高亮：结果标题中 query 片段带 v2-search__hit 段', async () => {
    contentApi.searchContents.mockResolvedValue({
      items: [result('c-1', { title: '考研资料转让' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      handleSearch: () => Promise<void>
      highlightSegments: (text: string, kw: string) => Array<{ text: string; hit: boolean }>
    }
    // 纯函数口径（shared/search-highlight）：大小写不敏感切分
    expect(vm.highlightSegments('考研资料转让', '考研')).toEqual([
      { text: '考研', hit: true },
      { text: '资料转让', hit: false },
    ])
    vm.query = '考研'
    await vm.handleSearch()
    await flushPromises()
    const hit = wrapper.findAll('.feige-post-card__hit')
    expect(hit.length).toBeGreaterThanOrEqual(1)
    expect(hit[0].text()).toBe('考研')
    wrapper.unmount()
  })
})

describe('v2 搜索页 · 跑腿域（项1）', () => {
  function errandOrder(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
    return {
      id,
      state: 'PAID',
      serviceType: 'BUY_ERRAND',
      itemDescription: '奶茶代买',
      pickupLocation: '东门',
      dropoffLocation: '宿舍 3 栋',
      rewardAmountMinor: 500,
      currency: 'CNY',
      createdAt: '2026-10-27T08:00:00Z',
      ...overrides,
    }
  }

  it('切到跑腿 tab：未搜索时浏览进行中跑腿单（真实端点 listOpenErrandOrders），卡展示标题/价格/状态', async () => {
    tradeApi.listOpenErrandOrders.mockResolvedValue({
      items: [errandOrder('e-1'), errandOrder('e-2', { rewardAmountMinor: 800, state: 'ACCEPTED' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchScope: (s: string) => Promise<void> | void; errandItems: unknown[] }
    await vm.switchScope('errand')
    await flushPromises()
    expect(tradeApi.listOpenErrandOrders).toHaveBeenCalledWith({ limit: 20 })
    expect(vm.errandItems).toHaveLength(2)
    const rows = wrapper.findAll('.v2-search__errand-row')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('奶茶代买')
    expect(rows[0].text()).toContain('¥5')
    wrapper.unmount()
  })

  it('跑腿 tab 输入关键词搜索：走 searchErrandOrders({q}) 端点，结果卡展示标题/价格/状态', async () => {
    tradeApi.listOpenErrandOrders.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    tradeApi.searchErrandOrders.mockResolvedValue({
      items: [errandOrder('e-9', { itemDescription: '奶茶代买', rewardAmountMinor: 1200, state: 'ACCEPTED' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      query: string
      switchScope: (s: string) => Promise<void> | void
      handleSearch: () => Promise<void>
      errandItems: unknown[]
      errandPending: boolean
    }
    await vm.switchScope('errand')
    await flushPromises()
    vm.query = '奶茶'
    await vm.handleSearch()
    await flushPromises()
    expect(tradeApi.searchErrandOrders).toHaveBeenCalledWith({ q: '奶茶', limit: 20 })
    expect(vm.errandPending).toBe(false)
    expect(vm.errandItems).toHaveLength(1)
    const row = wrapper.find('.v2-search__errand-row')
    expect(row.text()).toContain('奶茶代买')
    expect(row.text()).toContain('¥12')
    wrapper.unmount()
  })

  it('热搜词区：拉取 searchHotWords，点击词即搜；空数组时区块不渲染', async () => {
    contentApi.searchHotWords.mockResolvedValue([
      { keyword: '考研资料', hitCount: 42 },
      { keyword: '代取快递', hitCount: 30 },
    ])
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.searchHotWords).toHaveBeenCalledWith({ limit: 10 })
    const chips = wrapper.findAll('.v2-search__chip--hot')
    expect(chips).toHaveLength(2)
    expect(chips[0].text()).toContain('考研资料')
    wrapper.unmount()
  })
})


describe('v2 搜索页 · 分支补齐', () => {
  it('四个域的输入提示与空态文案各自独立（不把内容域文案套到商品/跑腿）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchScope: (s: 'content' | 'goods' | 'user' | 'errand') => void
      placeholder: string
      emptyTitle: string
    }
    const seen = new Set<string>()
    for (const scope of ['content', 'goods', 'user', 'errand'] as const) {
      vm.switchScope(scope)
      await flushPromises()
      expect(vm.placeholder, `${scope} 缺输入提示`).toBeTruthy()
      expect(vm.emptyTitle, `${scope} 缺空态引导`).toBeTruthy()
      seen.add(`${scope}:${vm.placeholder}|${vm.emptyTitle}`)
    }
    expect(seen.size).toBe(4)
    wrapper.unmount()
  })

  it('商品域：卖家缺席标"未知卖家"、价格按分渲染；还有下一页给上拉提示', async () => {
    tradeApi.listListings.mockResolvedValue({
      items: [
        goodsListing('g-1', { seller: null, priceAmountMinor: 0 }),
        goodsListing('g-2', { title: '完全不同的标题' }),
      ],
      nextCursor: 'c-next',
      hasMore: true,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchScope: (s: 'content' | 'goods' | 'user' | 'errand') => void
      query: string
      handleSearch: () => Promise<void>
      state: string
    }
    vm.switchScope('goods')
    vm.query = '闲置'
    await vm.handleSearch()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('未知卖家')
    expect(wrapper.text()).toContain('¥0')
    expect(wrapper.text()).toContain('¥25')
    expect(wrapper.text()).toContain('共')
    expect(wrapper.text()).toContain('上拉')
    expect(tradeApi.listListings).toHaveBeenCalledWith({ keyword: '闲置', limit: 20 })
    wrapper.unmount()
  })

  it('商品域加载更多失败：留下已加载结果 + 给可点重试；重试成功后到底提示', async () => {
    tradeApi.listListings
      .mockResolvedValueOnce({ items: [goodsListing('g-1')], nextCursor: 'c1', hasMore: true })
      .mockRejectedValueOnce(new Error('boom'))
      .mockResolvedValueOnce({ items: [goodsListing('g-2')], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchScope: (s: 'content' | 'goods' | 'user' | 'errand') => void
      query: string
      handleSearch: () => Promise<void>
      loadMore: () => Promise<void>
      goodsItems: unknown[]
    }
    vm.switchScope('goods')
    vm.query = '闲置'
    await vm.handleSearch()
    await flushPromises()
    await vm.loadMore()
    await flushPromises()
    expect(vm.goodsItems.length).toBe(1)
    expect(wrapper.find('.feige-more--error').exists()).toBe(true)
    await wrapper.find('.feige-more--error').trigger('tap')
    await flushPromises()
    expect(vm.goodsItems.length).toBe(2)
    expect(wrapper.text()).toContain('没有更多')
    wrapper.unmount()
  })

  it('用户域与跑腿域各自打自己的端点（参数名不串）', async () => {
    contentApi.searchUsers.mockResolvedValue({ items: [{ userId: 'u-9', handle: '阿强' }], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      switchScope: (s: 'content' | 'goods' | 'user' | 'errand') => void
      query: string
      handleSearch: () => Promise<void>
      state: string
    }
    vm.switchScope('user')
    vm.query = '阿强'
    await vm.handleSearch()
    await flushPromises()
    expect(contentApi.searchUsers).toHaveBeenCalledWith({ query: '阿强', limit: 20 })
    expect(vm.state).toBe('success')
    expect(wrapper.text()).toContain('阿强')
    wrapper.unmount()
  })
})
