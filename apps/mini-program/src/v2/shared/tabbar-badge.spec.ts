/**
 * #59：weapp 自定义 tabBar 的未读红点动作本体。
 *
 * 钉的是"红点只在真的核实到未读时才亮"这一条：
 * 轮询到点与实时帧到达共用这一个实现，所以它的口径就是两处触发器的口径。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { api } = vi.hoisted(() => ({
  api: {
    listNotifications: vi.fn(),
    getDmUnreadSummary: vi.fn(),
  },
}))

vi.mock('../stores/forum-draft-owner', () => ({ forumDraftScope: () => ({ session: 'current' }) }))
vi.mock('../services/api/content', () => api)

let currentPage: unknown = null
vi.mock('@tarojs/taro', () => ({
  default: {
    getCurrentInstance: () => ({ page: currentPage }),
  },
}))

import { refreshWeappNotifDot } from './tabbar-badge'

beforeEach(() => {
  vi.clearAllMocks()
  api.getDmUnreadSummary.mockResolvedValue({ unreadConversations: 0, pendingRequests: 0 })
  currentPage = null
  api.listNotifications.mockResolvedValue({ items: [], hasMore: false, nextCursor: null, unreadCount: 0 })
})

describe('weapp 未读红点（refreshWeappNotifDot）', () => {
  it('51 条消息只计一个未读会话，导航合并两个布尔值', async () => {
    api.getDmUnreadSummary.mockResolvedValueOnce({ totalUnread: 51, unreadConversations: 1, pendingRequests: 0 })
    const setData = vi.fn()
    currentPage = { getTabBar: () => ({ setData }) }
    await expect(refreshWeappNotifDot()).resolves.toBe(true)
    expect(setData).toHaveBeenCalledWith({ notifDot: true, dmDot: true })
  })
  it('服务端说有条未读：点亮并回 true', async () => {
    api.listNotifications.mockResolvedValueOnce({ items: [], hasMore: false, nextCursor: null, unreadCount: 3 })
    const setData = vi.fn()
    currentPage = { getTabBar: () => ({ setData }) }

    await expect(refreshWeappNotifDot()).resolves.toBe(true)
    expect(setData).toHaveBeenCalledWith({ notifDot: true, dmDot: false })
  })

  it('unreadCount 为 0：熄灭；缺席（不是数字）同样不点亮，不靠"列表非空"猜', async () => {
    const setData = vi.fn()
    currentPage = { getTabBar: () => ({ setData }) }
    await expect(refreshWeappNotifDot()).resolves.toBe(false)
    expect(setData).toHaveBeenCalledWith({ notifDot: false, dmDot: false })

    const setData2 = vi.fn()
    currentPage = { getTabBar: () => ({ setData: setData2 }) }
    api.listNotifications.mockResolvedValueOnce({ items: [{ id: 'n-1' }], hasMore: false, nextCursor: null })
    await expect(refreshWeappNotifDot()).resolves.toBe(false)
    expect(setData2).toHaveBeenCalledWith({ notifDot: false, dmDot: false })
  })

  it('取不到 tabBar（非 tab 页/组件未就绪）：直接返回 null，且一次请求都不发', async () => {
    currentPage = {}
    await expect(refreshWeappNotifDot()).resolves.toBeNull()
    expect(api.listNotifications).not.toHaveBeenCalled()

    currentPage = { getTabBar: () => undefined }
    await expect(refreshWeappNotifDot()).resolves.toBeNull()
    expect(api.listNotifications).not.toHaveBeenCalled()
  })

  it('请求失败（未登录/离线）：静默返回 null，不把"没核实"写成"已核实为空"', async () => {
    const setData = vi.fn()
    currentPage = { getTabBar: () => ({ setData }) }
    api.listNotifications.mockRejectedValueOnce(new Error('401'))

    await expect(refreshWeappNotifDot()).resolves.toBeNull()
    expect(setData).not.toHaveBeenCalled()
  })
})
