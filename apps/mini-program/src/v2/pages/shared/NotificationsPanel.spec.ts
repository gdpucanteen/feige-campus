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
    markNotificationRead: vi.fn(),
    markAllNotificationsRead: vi.fn(),
    markPlatformNotificationRead: vi.fn(),
    markAllPlatformNotificationsRead: vi.fn(),
    setFollow: vi.fn(),
    getMediaDownloadUrl: vi.fn(() => Promise.resolve({ url: '' })),
  },
}))

vi.mock('../../services/api/content', () => contentApi)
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
