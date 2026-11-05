/**
 * P1-11：通知类目首屏过滤为空但 hasMore=true 时，不能进入 empty 死路——
 * 必须保持 success，让底部"加载更多"可点；翻到到底仍为空才允许 empty。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import NotificationsPanel from './NotificationsPanel.vue'

const { contentApi } = vi.hoisted(() => ({
  contentApi: {
    listNotifications: vi.fn(),
    listPlatformNotifications: vi.fn(),
    getNotificationUnreadCounts: vi.fn(),
    markNotificationRead: vi.fn(),
    markAllNotificationsRead: vi.fn(),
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
