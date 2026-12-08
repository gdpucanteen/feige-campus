/**
 * P1-11：通知类目首屏过滤为空但 hasMore=true 时，不能进入 empty 死路——
 * 必须保持 success，让底部"加载更多"可点；翻到到底仍为空才允许 empty。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import NotificationsPanel from './NotificationsPanel.vue'
import { __setAbilitiesForTest } from './abilities'
import Taro from '@tarojs/taro'
import { resetToastDedupeForTest } from '../../shared/toast'

const { contentApi } = vi.hoisted(() => ({
  contentApi: {
    listNotifications: vi.fn(),
    listPlatformNotifications: vi.fn(),
    getNotificationUnreadCounts: vi.fn(),
    markNotificationRead: vi.fn(),
    markAllNotificationsRead: vi.fn(),
    markNotificationBatchRead: vi.fn(),
    markPlatformNotificationRead: vi.fn(),
    markAllPlatformNotificationsRead: vi.fn(),
    setFollow: vi.fn(),
    getMediaDownloadUrl: vi.fn(() => Promise.resolve({ url: '' })),
  },
}))

vi.mock('../../services/api/content', () => contentApi)
type FrameHandler = (n: { notificationId: string; kind?: string; route?: string }) => void
const { realtime, unsubscribeSpy } = vi.hoisted(() => {
  const unsubscribeSpy = vi.fn()
  return {
    unsubscribeSpy,
    realtime: {
      startRealtimeNotifications: vi.fn(),
      onRealtimeNotification: vi.fn((_handler: FrameHandler) => unsubscribeSpy),
    },
  }
})
vi.mock('../../services/realtime-notify', () => realtime)
vi.mock('../../i18n', () => ({
  useMiniI18n: () => ({ t: (key: string) => key }),
  t: (key: string) => key,
}))
vi.mock('@tarojs/taro', () => ({
  default: {
    navigateTo: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(),
  },
}))

function platformPage(items: unknown[], hasMore: boolean, nextCursor: string | null) {
  return { items, hasMore, nextCursor, unreadCount: 0 }
}

async function mountPanel() {
  const wrapper = mount(NotificationsPanel)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  resetToastDedupeForTest()
  contentApi.listNotifications.mockResolvedValue(platformPage([], false, null))
  contentApi.listPlatformNotifications.mockResolvedValue(platformPage([], false, null))
  contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: {}, total: 0 })
})

describe('通知面板（P1-11 类目空页 + hasMore）', () => {
  it('首屏为空但 hasMore=true：保持 success，底部出现加载更多，loadMore 后可继续翻页', async () => {
    const wrapper = await mountPanel()
    contentApi.listPlatformNotifications
      .mockResolvedValueOnce(platformPage([], true, 'cursor-1'))
      .mockResolvedValueOnce(platformPage([{
        id: 'n-1',
        category: 'TRADE',
        title: '订单已支付',
        createdAt: '2026-11-03T01:00:00Z',
        read: false,
      }], false, null))

    await wrapper.vm.switchCategory('TRADE')
    await flushPromises()

    expect(wrapper.vm.state).toBe('success')
    expect(wrapper.vm.platformHasMore).toBe(true)
    expect(wrapper.text()).toContain('mini.common.loadMore')

    await wrapper.vm.loadMore()
    await flushPromises()
    expect(wrapper.vm.platformItems).toHaveLength(1)
    expect(wrapper.vm.platformHasMore).toBe(false)
    expect(wrapper.text()).not.toContain('mini.common.loadMore')
    wrapper.unmount()
  })

  it('翻到到底仍为空：此时才进入 empty', async () => {
    const wrapper = await mountPanel()
    contentApi.listPlatformNotifications
      .mockResolvedValueOnce(platformPage([], true, 'cursor-1'))
      .mockResolvedValueOnce(platformPage([], false, null))

    await wrapper.vm.switchCategory('VERIFICATION')
    await flushPromises()
    expect(wrapper.vm.state).toBe('success')

    await wrapper.vm.loadMore()
    await flushPromises()
    expect(wrapper.vm.state).toBe('empty')
    wrapper.unmount()
  })
})

/**
 * P2-10：未读数按类目。角标数字必须来自聚合端点（社交 + 平台两源、九类恒在），
 * 不能拿当前页的局部统计冒充；聚合失败只牺牲角标，列表照常可用。
 */
describe('通知面板按类目未读角标（P2-10）', () => {
  const COUNTS = {
    COMMENT: 2, REPLY: 1, REACTION: 0, FOLLOW: 0, DM: 0,
    SYSTEM: 3, TRADE: 4, VERIFICATION: 0, REMINDER: 0,
  }

  it('胶囊只给有未读的类目挂角标，工具栏总数用聚合值', async () => {
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: COUNTS, total: 10 })
    const wrapper = await mountPanel()

    const badges = wrapper.findAll('.v2-notify__chip-badge').map((node) => node.text())
    expect(badges.sort()).toEqual(['1', '2', '3', '4'])
    expect(wrapper.vm.unreadCount).toBe(10)
    wrapper.unmount()
  })

  it.each([3, 0])('计数回源失败时使用本批实际标读 %i 条', async markedCount => {
    contentApi.listNotifications.mockResolvedValue({ items: [{ id: 'a', category: 'REACTION', read: false,
      memberIds: ['a', 'b', 'c'], unreadMemberCount: 3 }], nextCursor: null, hasMore: false })
    contentApi.getNotificationUnreadCounts.mockResolvedValueOnce({ counts: { REACTION: 5 }, total: 8 })
      .mockRejectedValue(new Error('offline'))
    const wrapper = await mountPanel()
    contentApi.markNotificationBatchRead.mockResolvedValue({ markedCount })
    await wrapper.vm.markRead(wrapper.vm.items[0])
    expect(wrapper.vm.unreadCount).toBe(8 - markedCount)
    expect(wrapper.vm.categoryUnread.REACTION).toBe(5 - markedCount)
    wrapper.unmount()
  })

  it('聚合只置读所展示成员，新到的第三条保留未读', async () => {
    contentApi.listNotifications.mockResolvedValue({ items: [{ id: 'a', category: 'REACTION', read: false,
      memberIds: ['a', 'b'], unreadMemberCount: 2 }], nextCursor: null, hasMore: false })
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: { REACTION: 2 }, total: 2 })
    const wrapper = await mountPanel()
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: { REACTION: 1 }, total: 1 })
    contentApi.markNotificationBatchRead.mockResolvedValue({ markedCount: 2 })
    await wrapper.vm.markRead(wrapper.vm.items[0])
    expect(contentApi.markNotificationBatchRead).toHaveBeenCalledWith(['a', 'b'])
    expect(wrapper.vm.unreadCount).toBe(1)
    wrapper.unmount()
  })

  it('点开一条未读后，该类目角标与总数各减一', async () => {
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: COUNTS, total: 10 })
    contentApi.listNotifications.mockResolvedValue({
      items: [{ id: 'n-comment', category: 'COMMENT', title: '有人评论', createdAt: '2026-11-03T01:00:00Z', read: false }],
      hasMore: false,
      nextCursor: null,
      unreadCount: 3,
    })
    contentApi.markNotificationRead.mockResolvedValue({ id: 'n-comment', read: true })
    const wrapper = await mountPanel()

    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: { ...COUNTS, COMMENT: 1 }, total: 9 })
    await wrapper.vm.markRead(wrapper.vm.items[0])
    await flushPromises()

    expect(wrapper.vm.categoryUnread.COMMENT).toBe(1)
    expect(wrapper.vm.unreadCount).toBe(9)
    const badges = wrapper.findAll('.v2-notify__chip-badge').map((node) => node.text())
    expect(badges.sort()).toEqual(['1', '1', '3', '4'])
    wrapper.unmount()
  })

  it('聚合端点失败：列表照常成功，角标不显示，总数退回列表响应口径', async () => {
    contentApi.getNotificationUnreadCounts.mockRejectedValue(new Error('counts down'))
    contentApi.listNotifications.mockResolvedValue({
      items: [{ id: 'n-1', category: 'COMMENT', title: '有人评论', createdAt: '2026-11-03T01:00:00Z', read: false }],
      hasMore: false,
      nextCursor: null,
      unreadCount: 5,
    })
    const wrapper = await mountPanel()

    expect(wrapper.vm.state).toBe('success')
    expect(wrapper.findAll('.v2-notify__chip-badge')).toHaveLength(0)
    expect(wrapper.vm.unreadCount).toBe(5)
    wrapper.unmount()
  })

  /**
   * 2.32（2026-11-20 H5 实测）：切到"交易"这类只有平台事实的类目时，列表可能一条未读都没有，
   * 头部却仍写"未读 10 条"（服务端 total 是全局口径）。筛选态必须改用该类目自己的未读数。
   */
  it('类目筛选下头部未读数用该类目口径，不用全局 total', async () => {
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: COUNTS, total: 10 })
    contentApi.listPlatformNotifications.mockResolvedValue(platformPage([{
      id: 'n-trade',
      category: 'TRADE',
      title: '你的二手交易已确认收货',
      createdAt: '2026-11-03T01:00:00Z',
      read: true,
    }], false, null))
    const wrapper = await mountPanel()
    expect(wrapper.vm.unreadCount).toBe(10)

    await wrapper.vm.switchCategory('TRADE')
    await flushPromises()

    expect(wrapper.vm.unreadCount).toBe(COUNTS.TRADE)
    expect(wrapper.text()).toContain(String(COUNTS.TRADE))
    wrapper.unmount()
  })

  it('切回"全部"后头部恢复全局总数', async () => {
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: COUNTS, total: 10 })
    const wrapper = await mountPanel()
    await wrapper.vm.switchCategory('COMMENT')
    await flushPromises()
    expect(wrapper.vm.unreadCount).toBe(COUNTS.COMMENT)

    await wrapper.vm.switchCategory('')
    await flushPromises()
    expect(wrapper.vm.unreadCount).toBe(10)
    wrapper.unmount()
  })
})

/**
 * 第十二轮：管理待办入口是"只有拿到管理能力的人看得到"的一行（`adminWorkVisible`），
 * 前十一轮走查从未命中这条分支——它的两行文案当时写的是 `mini.tpl.pending-work*`
 * （词典里没有该路径），真机上会原样印出 key。这里钉住"能力驱动 + 文案取词典里真实存在的键"。
 */
describe('通知面板的管理待办入口（第十二轮）', () => {
  it('无管理能力不渲染；有 trade.orders 才出现；文案 key 落在 mini.common 下', async () => {
    __setAbilitiesForTest([])
    const without = await mountPanel()
    expect(without.find('.v2-notify__work').exists()).toBe(false)
    without.unmount()

    __setAbilitiesForTest(['trade.orders'])
    const withAbility = await mountPanel()
    const work = withAbility.find('.v2-notify__work')
    expect(work.exists()).toBe(true)
    // 测试环境的 t 按 key 原样返回，所以这里能直接读到组件传进来的 key
    const labels = work.text()
    expect(labels).toContain('mini.common.pending-work')
    expect(labels).not.toContain('mini.tpl.')
    withAbility.unmount()
    __setAbilitiesForTest([])
  })
})

/**
 * #55：通知实时帧的消费端。服务端一直把通知扇进那条 socket（负载里就有 route），
 * 但全仓没人读 ⇒ 面板只能等下一次进页/下拉。这里钉住"帧到即回源"这条新行为与合并窗——
 * 不钉的话，通道接通了也没人消费，缺陷原样存在。
 */
describe('通知面板接上实时帧（#55）', () => {
  it('挂载即启动通道并订阅；卸载时退订句柄可调用（不留没人收的 socket 回调）', async () => {
    vi.useRealTimers()
    const wrapper = await mountPanel()
    expect(realtime.startRealtimeNotifications).toHaveBeenCalledTimes(1)
    expect(realtime.onRealtimeNotification).toHaveBeenCalledTimes(1)
    expect(typeof realtime.onRealtimeNotification.mock.calls[0][0]).toBe('function')
    expect(unsubscribeSpy).not.toHaveBeenCalled()
    wrapper.unmount()
    expect(unsubscribeSpy).toHaveBeenCalledTimes(1)
  })

  it('帧到之后合并窗内只回源一次（连号通知不得打出一串列表请求）', async () => {
    vi.useFakeTimers()
    try {
      const wrapper = await mountPanel()
      expect(contentApi.listNotifications).toHaveBeenCalledTimes(1)
      const onFrame = realtime.onRealtimeNotification.mock.calls[0][0]

      onFrame({ notificationId: 'n-1', kind: 'REPORT_OUTCOME', route: '/v2/pages/reports/index' })
      onFrame({ notificationId: 'n-2', kind: 'FOLLOW', route: '' })
      // 合并窗未到：一次请求都不该发出去
      expect(contentApi.listNotifications).toHaveBeenCalledTimes(1)

      await vi.advanceTimersByTimeAsync(800)
      await flushPromises()
      expect(contentApi.listNotifications).toHaveBeenCalledTimes(2)

      await vi.advanceTimersByTimeAsync(5_000)
      await flushPromises()
      expect(contentApi.listNotifications).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('通知面板"全部已读"逐源结算（第十四轮）', () => {
  const unread = (id: string, category: string, title: string) => ({
    id, category, title, createdAt: '2026-11-03T01:00:00Z', read: false,
  })

  it('一侧失败：成功那侧立即转已读并扣减，失败侧保留未读点，提示"部分成功"', async () => {
    contentApi.getNotificationUnreadCounts
      .mockResolvedValueOnce({ counts: { COMMENT: 1, TRADE: 1 }, total: 2 })
      .mockResolvedValue({ counts: { COMMENT: 1, TRADE: 0 }, total: 1 })
    contentApi.listNotifications.mockResolvedValue({
      items: [unread('n-comment', 'COMMENT', '有人评论')], hasMore: false, nextCursor: null, unreadCount: 1,
    })
    contentApi.listPlatformNotifications
      .mockResolvedValueOnce(platformPage([unread('n-trade', 'TRADE', '订单已支付')], false, null))
      // 回源时平台侧已是已读：服务端事实与本地读态一致，不得被回源"改回未读"
      .mockResolvedValue(platformPage([{ ...unread('n-trade', 'TRADE', '订单已支付'), read: true }], false, null))
    contentApi.markAllNotificationsRead.mockRejectedValue(new Error('social read-all 500'))
    contentApi.markAllPlatformNotificationsRead.mockResolvedValue({ markedCount: 1 })

    const wrapper = await mountPanel()
    expect(wrapper.vm.unreadCount).toBe(2)

    await wrapper.vm.markAll()
    await flushPromises()

    expect(wrapper.vm.items[0]?.read).toBe(false)
    expect(wrapper.vm.platformItems[0]?.read).toBe(true)
    expect(wrapper.vm.unreadCount).toBe(1)
    expect(Taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: 'mini.tpl.partially-marked-read' }))
    expect(Taro.showToast).not.toHaveBeenCalledWith(expect.objectContaining({ title: 'mini.tpl.p1-marked-read' }))
    wrapper.unmount()
  })

  it('两侧都失败：不动任何读态与未读数，只报失败（不把没成功画成已清空）', async () => {
    contentApi.getNotificationUnreadCounts.mockResolvedValue({ counts: { COMMENT: 1 }, total: 1 })
    contentApi.listNotifications.mockResolvedValue({
      items: [unread('n-comment', 'COMMENT', '有人评论')], hasMore: false, nextCursor: null, unreadCount: 1,
    })
    contentApi.listPlatformNotifications.mockResolvedValue(platformPage([unread('n-trade', 'TRADE', '订单已支付')], false, null))
    contentApi.markAllNotificationsRead.mockRejectedValue(new Error('social down'))
    contentApi.markAllPlatformNotificationsRead.mockRejectedValue(new Error('platform down'))

    const wrapper = await mountPanel()
    await wrapper.vm.markAll()
    await flushPromises()

    expect(wrapper.vm.items.every((item) => item.read === false)).toBe(true)
    expect(wrapper.vm.platformItems.every((item) => item.read === false)).toBe(true)
    expect(wrapper.vm.unreadCount).toBe(1)
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(1) // 只首屏那次，失败不进回源
    expect(Taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: 'mini.tpl.failed-to-mark-all-read' }))
    wrapper.unmount()
  })

  it('两侧都成功：两源都转已读、未读数归零，提示"已读 N 条"', async () => {
    contentApi.getNotificationUnreadCounts
      .mockResolvedValueOnce({ counts: { COMMENT: 1, TRADE: 1 }, total: 2 })
      .mockResolvedValue({ counts: { COMMENT: 0, TRADE: 0 }, total: 0 })
    contentApi.listNotifications.mockResolvedValue({
      items: [unread('n-comment', 'COMMENT', '有人评论')], hasMore: false, nextCursor: null, unreadCount: 1,
    })
    contentApi.listPlatformNotifications.mockResolvedValue(platformPage([unread('n-trade', 'TRADE', '订单已支付')], false, null))
    contentApi.markAllNotificationsRead.mockResolvedValue({ markedCount: 1 })
    contentApi.markAllPlatformNotificationsRead.mockResolvedValue({ markedCount: 1 })

    const wrapper = await mountPanel()
    await wrapper.vm.markAll()
    await flushPromises()

    expect(wrapper.vm.items[0]?.read).toBe(true)
    expect(wrapper.vm.platformItems[0]?.read).toBe(true)
    expect(wrapper.vm.unreadCount).toBe(0)
    expect(Taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: 'mini.tpl.p1-marked-read' }))
    wrapper.unmount()
  })
})

/**
 * 第十五轮：翻页也必须逐源结算。
 * 旧实现顺序 await 两源：社交流第二页 5xx 时平台流那一页根本没发请求，游标也不前进，
 * 点"重试"只会再撞同一个错误——健康的数据源被另一条的故障锁死。
 */
describe('通知面板翻页逐源结算（第十五轮）', () => {
  const row = (id: string, category: string, title: string, read = true) => ({
    id, category, title, read, createdAt: '2026-11-19T09:00:00Z',
  })

  it('社交流第二页失败：平台照常追加、失败侧游标保留；重试只补社交流', async () => {
    contentApi.listNotifications
      .mockResolvedValueOnce({ items: [row('s1', 'COMMENT', '第一页评论', false)], hasMore: true, nextCursor: 'c1', unreadCount: 1 })
      .mockRejectedValueOnce(new Error('social paging 500'))
      .mockResolvedValueOnce({ items: [row('s2', 'COMMENT', '第二页评论')], hasMore: false, nextCursor: null, unreadCount: 0 })
    contentApi.listPlatformNotifications
      .mockResolvedValueOnce(platformPage([row('p1', 'TRADE', '第一页交易')], true, 'pc1'))
      .mockResolvedValueOnce(platformPage([row('p2', 'TRADE', '第二页交易')], false, null))

    const wrapper = await mountPanel()
    await wrapper.vm.loadMore()
    await flushPromises()

    expect(wrapper.vm.platformItems).toHaveLength(2)
    expect(wrapper.vm.platformHasMore).toBe(false)
    expect(wrapper.vm.hasMore).toBe(true) // 社交流游标没前进，可以重试
    expect(wrapper.vm.moreError).toContain('mini.common.loadMoreFailed')

    await wrapper.vm.loadMore()
    await flushPromises()

    // 平台侧游标已经是 null：第二次翻页只发社交流，不重复请求平台
    expect(contentApi.listPlatformNotifications).toHaveBeenCalledTimes(2)
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(3)
    expect(wrapper.vm.items).toHaveLength(2)
    expect(wrapper.vm.hasMore).toBe(false)
    expect(wrapper.vm.moreError).toBe('')
    wrapper.unmount()
  })
})

/**
 * 第十六轮（2026-11-22 实测）：点"XX 评论了你的帖子"必须落到**那一条评论**。
 * 旧实现把 targetId（评论 ID）整个丢掉，只跳 contentId，用户点进去停在帖子开头，
 * 找不到通知里说的那条评论，只能怀疑"是不是被删了"。
 */
describe('通知面板评论/回复落点（第十六轮）', () => {
  const comment = (overrides: Record<string, unknown> = {}) => ({
    id: 'n-comment',
    category: 'COMMENT',
    title: '陈嘉树 评论了你的帖子',
    read: true,
    createdAt: '2026-11-20T03:20:00Z',
    contentId: 'ct-1',
    targetType: 'COMMENT',
    targetId: 'cm-7',
    ...overrides,
  })

  beforeEach(() => {
    contentApi.markNotificationRead.mockResolvedValue({ id: 'n-comment', read: true })
  })

  it('服务端 route 带 #c- 锚点：转成 commentId 查询参数（H5 hash 路由会吞掉片段）', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [comment({ route: '/v2/pages/content-detail/index?id=ct-1#c-cm-7' })],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&commentId=cm-7' })
    wrapper.unmount()
  })

  it('route 缺席：按 targetType=COMMENT 把 targetId 作为 commentId 派生', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [comment()],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&commentId=cm-7' })
    wrapper.unmount()
  })

  it('REPLY 同口径；targetType 不是 COMMENT 时不硬塞评论锚点', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [
        comment({ id: 'n-reply', category: 'REPLY', targetId: 'cm-8', title: 'linxiaoman 回复了你的评论' }),
        comment({ id: 'n-plain', targetType: undefined, targetId: 'cm-9', title: '有人评论' }),
      ],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&commentId=cm-8' })
    await wrapper.vm.openNotification(wrapper.vm.items[1])
    expect(Taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1' })
    wrapper.unmount()
  })
})

/**
 * 2026-11-22 实测：赞/表态通知只有 contentId、没有 targetId 时，旧实现不派生任何落点，
 * 点"有 7 人赞了你的帖子"毫无反应。缺失 targetId 必须回退 contentId，并直达互动名单。
 */
describe('通知面板赞/表态落点（第十七轮）', () => {
  it('REACTION 缺 targetId：回退 contentId 并带 focus=actors', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [{
        id: 'n-reaction',
        category: 'REACTION',
        title: '有 7 人赞了你的帖子',
        read: true,
        createdAt: '2026-11-19T20:10:00Z',
        contentId: 'ct-1',
        actorIds: ['u-1'],
      }],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&focus=actors' })
    wrapper.unmount()
  })

  it('评论被赞（targetType=COMMENT）：仍落到承载帖子并定位到该评论', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [{
        id: 'n-reaction-comment',
        category: 'REACTION',
        title: '有人赞了你的评论',
        read: true,
        createdAt: '2026-11-19T20:10:00Z',
        contentId: 'ct-1',
        targetType: 'COMMENT',
        targetId: 'cm-7',
      }],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&commentId=cm-7' })
    wrapper.unmount()
  })

  it('服务端已给 route：帖子被赞仍补 focus=actors，不被裸详情页截断', async () => {
    contentApi.listNotifications.mockResolvedValue({
      items: [{
        id: 'n-reaction-route',
        category: 'REACTION',
        title: '有 7 人赞了你的帖子',
        read: true,
        createdAt: '2026-11-19T20:10:00Z',
        route: '/v2/pages/content-detail/index?id=ct-1',
      }],
      hasMore: false,
      nextCursor: null,
      unreadCount: 0,
    })
    const wrapper = await mountPanel()
    await wrapper.vm.openNotification(wrapper.vm.items[0])
    expect(Taro.navigateTo).toHaveBeenLastCalledWith({ url: '/v2/pages/content-detail/index?id=ct-1&focus=actors' })
    wrapper.unmount()
  })

  it('行内关注在途闸：首请求未返回前重复触发只调一次 setFollow，返回后释放 busyId', async () => {
    const followItem = {
      id: 'n-follow', category: 'FOLLOW', title: '有人关注了你', read: false,
      createdAt: '2026-11-19T20:10:00Z', actorIds: ['u-1'],
      actors: [{ actorId: 'u-1', handle: '张三', following: false }],
    }
    contentApi.listNotifications.mockResolvedValue(platformPage([followItem], false, null))
    let resolveFollow: (value: unknown) => void = () => undefined
    contentApi.setFollow.mockImplementation(() => new Promise((resolve) => { resolveFollow = resolve }))
    const wrapper = await mountPanel()
    const vm = wrapper.vm as unknown as {
      followPendingId: string
      toggleFollow: (item: Record<string, unknown>) => Promise<void>
    }

    const first = vm.toggleFollow(followItem)
    await flushPromises()
    expect(vm.followPendingId).toBe('u-1')
    await vm.toggleFollow(followItem)
    expect(contentApi.setFollow).toHaveBeenCalledTimes(1)

    resolveFollow({ targetUserId: 'u-1', following: true })
    await first
    await flushPromises()
    expect(vm.followPendingId).toBe('')
    wrapper.unmount()
  })
})
/**
 * 2026-11-22：通知页顶部 12 枚类目胶囊横着挤成一条，owner 判"选项太多、样式丑"。
 * 后台 notifications.layoutMode 提供 4 种版式；默认 4×2 宫格把低频类目收进「更多」。
 */
describe('通知中心类目入口版式（2026-11-22）', () => {
  async function mountWith(layout: 'chips' | 'grid' | 'bento' | 'dock') {
    const wrapper = mount(NotificationsPanel, { props: { layout } })
    await flushPromises()
    return wrapper
  }

  it('默认 4×2 宫格：7 个高频类目 + 更多，低频类目不在首屏铺开', async () => {
    const wrapper = await mountWith('grid')
    expect(wrapper.find('.v2-notify__palette--grid').exists()).toBe(true)
    expect(wrapper.findAll('.v2-notify__tile')).toHaveLength(8)
    expect(wrapper.find('.v2-notify__tile--more').exists()).toBe(true)
    expect(wrapper.find('.v2-notify__more-grid').exists()).toBe(false)
    wrapper.unmount()
  })

  it('宫格「更多」打开底部抽屉，隐藏类目以 4 列矩阵补齐', async () => {
    const wrapper = await mountWith('grid')
    await wrapper.find('.v2-notify__tile--more').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.v2-notify__more-tile')).toHaveLength(4)
    expect(wrapper.find('.v2-notify__more-grid').text()).toContain('mini.common.dmLabel')
    wrapper.unmount()
  })

  it('5×2 Dock 放 9 个高频类目 + 更多', async () => {
    const wrapper = await mountWith('dock')
    expect(wrapper.find('.v2-notify__palette--dock').exists()).toBe(true)
    expect(wrapper.findAll('.v2-notify__tile')).toHaveLength(10)
    wrapper.unmount()
  })

  it('旧版横滚胶囊仍可由后台切回，不丢任何类目', async () => {
    const wrapper = await mountWith('chips')
    expect(wrapper.findAll('.v2-notify__chip')).toHaveLength(11)
    wrapper.unmount()
  })
})

/**
 * 2026-11-30：通知落点归一化的边界分支。
 * 服务端 route 可能是旧微信路径、带 #c- 锚点、带/不带 id、已带 commentId；
 * 这里逐形态钉住归一化结果，避免改一行前缀就静默点空。
 */
describe('通知落点归一化（2026-11-30）', () => {
  type RouteHelpers = {
    normalizedRoute: (item: Record<string, unknown>) => string
    derivedDestination: (item: Record<string, unknown>) => string
    withReactionActorsFocus: (item: Record<string, unknown>, route: string) => string
    navigateSafely: (url: string) => void
    categoryLabel: (category: string) => string
    initialOf: (handle: string) => string
  }

  async function helpers(): Promise<RouteHelpers> {
    const wrapper = await mountPanel()
    const vm = wrapper.vm as unknown as RouteHelpers
    return vm
  }

  it('服务端 route：旧路径映射、空 id、未知路径与评论锚点各形态', async () => {
    const vm = await helpers()

    expect(vm.normalizedRoute({})).toBe('')
    expect(vm.normalizedRoute({ route: '' })).toBe('')

    expect(vm.normalizedRoute({ route: '/pages/errand/order-detail/index?id=eo-1' }))
      .toBe('/v2/pages-trade/errand-order/index?id=eo-1')
    expect(vm.normalizedRoute({ route: '/pages/errand/order-detail/index' })).toBe('')
    expect(vm.normalizedRoute({ route: '/pages/secondhand/order-detail/index?orderId=so-1' }))
      .toBe('/v2/pages-trade/secondhand-order/index?tab=BUYER')
    expect(vm.normalizedRoute({ route: '/pages/profile/rider-cert/index' }))
      .toBe('/v2/pages-trade/rider-onboarding/index')
    expect(vm.normalizedRoute({ route: '/pages/unknown/index' })).toBe('')

    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index?id=ct-1' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index#c-cm-7' }))
      .toBe('/v2/pages/content-detail/index')
    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index?id=ct-1#c-' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index?id=ct-1&commentId=cm-9#c-cm-8' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1&commentId=cm-9')
    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index?id=ct%2D1#c-cm-7' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1&commentId=cm-7')
    expect(vm.normalizedRoute({ route: '/v2/pages/content-detail/index#c-cm-7' }))
      .toBe('/v2/pages/content-detail/index')
  })

  it('route 缺席时的类目派生：组局/私信/关注/交易与无落点', async () => {
    const vm = await helpers()

    expect(vm.derivedDestination({ category: 'PARTY', contentId: 'ct-1' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.derivedDestination({ category: 'DM', targetId: 'cv-1' }))
      .toBe('/v2/pages/chat/index?id=cv-1')
    expect(vm.derivedDestination({ category: 'FOLLOW', actorIds: ['u-1'] }))
      .toBe('/v2/pages/user-profile/index?userId=u-1')
    expect(vm.derivedDestination({ category: 'FOLLOW', actorIds: [] })).toBe('')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'ERRAND_ORDER', targetId: 'eo-1' }))
      .toBe('/v2/pages-trade/errand-order/index?id=eo-1')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'ERRAND_ORDER' })).toBe('')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'SECONDHAND_ORDER' }))
      .toBe('/v2/pages-trade/secondhand-order/index?tab=BUYER')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'legacy_comment', targetId: 'cm-1' }))
      .toBe('/v2/pages-trade/legacy-comments/index')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'legacy_forum_comment', targetId: 'cm-2' }))
      .toBe('/v2/pages-trade/legacy-forum-comments/index')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'legacy_listing', targetId: 'ls-1' }))
      .toBe('/v2/pages-trade/secondhand-order/index?tab=MINE')
    expect(vm.derivedDestination({ category: 'REMINDER', targetType: 'listing', targetId: 'ls-2' }))
      .toBe('/v2/pages-trade/secondhand-order/index?listingId=ls-2&__lc=native')
    expect(vm.derivedDestination({ category: 'TRADE', targetType: 'UNKNOWN' })).toBe('')
    expect(vm.derivedDestination({ category: 'SYSTEM' })).toBe('')

    expect(vm.derivedDestination({ category: 'COMMENT', contentId: 'ct-1', targetType: 'COMMENT' }))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.derivedDestination({ category: 'PARTY' })).toBe('')
    expect(vm.derivedDestination({ category: 'DM' })).toBe('')
    expect(vm.derivedDestination({ category: 'FOLLOW' })).toBe('')
    expect(vm.derivedDestination({ category: 'REACTION' })).toBe('')

    expect(vm.withReactionActorsFocus({ category: 'COMMENT' }, '')).toBe('')
    expect(vm.withReactionActorsFocus({ category: 'COMMENT' }, '/v2/pages/content-detail/index?id=ct-1'))
      .toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.withReactionActorsFocus({ category: 'REACTION', targetType: 'COMMENT' },
      '/v2/pages/content-detail/index?id=ct-1')).toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(vm.withReactionActorsFocus({ category: 'REACTION' }, '/v2/pages/chat/index?id=cv-1'))
      .toBe('/v2/pages/chat/index?id=cv-1')
    expect(vm.withReactionActorsFocus({ category: 'REACTION' },
      '/v2/pages/content-detail/index?id=ct-1&focus=actors'))
      .toBe('/v2/pages/content-detail/index?id=ct-1&focus=actors')
    expect(vm.withReactionActorsFocus({ category: 'REACTION' }, '/v2/pages/content-detail/index?id=ct-1'))
      .toBe('/v2/pages/content-detail/index?id=ct-1&focus=actors')
  })

  it('跑腿 TRADE 通知点击后标记已读并按 ERRAND_ORDER targetId 进入订单详情', async () => {
    const item = {
      id: 'notify-urge-1', category: 'TRADE', targetType: 'ERRAND_ORDER', targetId: 'errand-order-1',
      read: false, createdAt: '2026-11-30T10:00:00Z', title: '骑手收到催单提醒',
    }
    contentApi.listPlatformNotifications.mockResolvedValueOnce(platformPage([item], false, null))
    const wrapper = await mountPanel()
    contentApi.markPlatformNotificationRead.mockResolvedValue(undefined)

    wrapper.vm.openNotification(item as never)
    await flushPromises()

    expect(Taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/errand-order/index?id=errand-order-1' })
    expect(contentApi.markPlatformNotificationRead).toHaveBeenCalledWith('notify-urge-1')
    wrapper.unmount()
  })

  it('定向邀约通知优先按服务端路由进入骑手邀约待办并标记已读', async () => {
    const item = {
      id: 'notify-rider-invite-1', category: 'TRADE', targetType: 'ERRAND_ORDER', targetId: 'errand-order-2',
      read: false, createdAt: '2026-11-30T10:00:00Z', title: '有人点名请你接单',
      route: '/v2/pages-trade/rider-invites/index',
    }
    contentApi.listPlatformNotifications.mockResolvedValueOnce(platformPage([item], false, null))
    contentApi.markPlatformNotificationRead.mockResolvedValue(undefined)
    const wrapper = await mountPanel()

    wrapper.vm.openNotification(item as never)
    await flushPromises()

    expect(Taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/rider-invites/index' })
    expect(contentApi.markPlatformNotificationRead).toHaveBeenCalledWith('notify-rider-invite-1')
    wrapper.unmount()
  })

  it('空路由、未登记类目与空昵称的兜底', async () => {
    const vm = await helpers()

    expect(vm.categoryLabel('UNKNOWN')).toBe('UNKNOWN')
    expect(vm.initialOf('')).toBe('?')
    vm.navigateSafely('')
    expect(Taro.navigateTo).not.toHaveBeenCalled()
  })
})
