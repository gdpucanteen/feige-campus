/**
 * PMX-P1-12：举报结果通知在收件箱里自己把结论说完。
 *
 * 契约事实（GET /api/v2/notifications 的 Notification）：
 *  - title 由服务端渲染，成立/驳回写在标题里（不是「系统通知」）；
 *  - outcome / decisionReason 只在举报结果行且该行已终态裁决时下发，其余类目缺席；
 *  - route 是服务端下发的 /v2/pages/reports/index（举报结果页），点击直接落在那里。
 * 前端不再从 category 猜结论：缺席就照常渲染标题，不给编一个"已处理"。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import NotificationsPanel from './NotificationsPanel.vue'

const { contentApi, taro } = vi.hoisted(() => ({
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
  taro: {
    navigateTo: vi.fn(() => Promise.resolve()),
    showToast: vi.fn(),
  },
}))

vi.mock('../../services/api/content', () => contentApi)
// 面板自 #55 起挂了一条实时通知通道；本用例只判举报结果的渲染与跳转，
// 通道在这里必须挡掉——它默认实现会去读 Taro.storage，而本文件的 taro 桩只给了导航与提示。
vi.mock('../../services/realtime-notify', () => ({
  startRealtimeNotifications: vi.fn(),
  onRealtimeNotification: vi.fn(() => vi.fn()),
}))
vi.mock('../../i18n', () => ({
  useMiniI18n: () => ({ t: (key: string) => key }),
  t: (key: string) => key,
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

const REPORTS_ROUTE = '/v2/pages/reports/index'

function socialPage(items: unknown[]) {
  return { items, hasMore: false, nextCursor: null, unreadCount: items.filter((item) => !(item as { read?: boolean }).read).length }
}

function reportNotification(overrides: Record<string, unknown>) {
  return {
    id: '0198ab12-0000-7000-8000-0000000000a1',
    category: 'SYSTEM',
    targetType: 'COMMENT',
    targetId: '0198ab12-0000-7000-8000-0000000000b2',
    route: REPORTS_ROUTE,
    read: false,
    createdAt: '2026-11-04T01:00:00Z',
    ...overrides,
  }
}

async function mountPanel(items: unknown[]) {
  contentApi.listNotifications.mockResolvedValue(socialPage(items))
  contentApi.listPlatformNotifications.mockResolvedValue(socialPage([]))
  // P2-10 聚合端点挡掉：本文件只判举报结论/路由渲染，角标口径另由 NotificationsPanel.spec 钉。
  contentApi.getNotificationUnreadCounts.mockRejectedValue(new Error('counts unavailable'))
  const wrapper = mount(NotificationsPanel)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  contentApi.listNotifications.mockResolvedValue(socialPage([]))
  contentApi.listPlatformNotifications.mockResolvedValue(socialPage([]))
})

describe('举报结果通知（PMX-P1-12 结论与路由）', () => {
  it('成立：标题写出「成立」，灰色摘要行显示裁决理由', async () => {
    const wrapper = await mountPanel([reportNotification({
      title: '你的举报已核实成立',
      outcome: 'UPHELD',
      decisionReason: '确认构成违规导流',
    })])

    const text = wrapper.text()
    expect(text).toContain('成立')
    expect(text).toContain('确认构成违规导流')
    expect(text).not.toContain('系统通知')
    wrapper.unmount()
  })

  it('驳回：标题写出「驳回」，与成立是两种可读的结论', async () => {
    const wrapper = await mountPanel([reportNotification({
      title: '你的举报未通过核实（已驳回）',
      outcome: 'REJECTED',
      decisionReason: '复核不构成违规',
    })])

    const text = wrapper.text()
    expect(text).toContain('驳回')
    expect(text).toContain('复核不构成违规')
    wrapper.unmount()
  })

  it('没有裁决理由时不摆空行（缺席就是缺席，不渲染一条空摘要）', async () => {
    const wrapper = await mountPanel([reportNotification({ title: '你的举报已核实成立', outcome: 'UPHELD' })])

    expect(wrapper.findAll('.v2-notify__snippet')).toHaveLength(0)
    expect(wrapper.text()).toContain('你的举报已核实成立')
    wrapper.unmount()
  })

  it('点击举报结果通知：跳服务端 route 的举报结果页，并标已读', async () => {
    const wrapper = await mountPanel([reportNotification({
      title: '你的举报已核实成立',
      outcome: 'UPHELD',
      decisionReason: '确认构成违规导流',
    })])
    contentApi.markNotificationRead.mockResolvedValue({ read: true })

    const item = wrapper.vm.items[0]
    wrapper.vm.openNotification(item)
    await flushPromises()

    expect(taro.navigateTo).toHaveBeenCalledWith({ url: REPORTS_ROUTE })
    expect(contentApi.markNotificationRead).toHaveBeenCalledWith(item.id)
    wrapper.unmount()
  })

  it('历史行没有 route：举报类通知不猜落地页（其余类目口径不变）', async () => {
    const wrapper = await mountPanel([reportNotification({ title: '系统通知', route: undefined })])

    wrapper.vm.openNotification(wrapper.vm.items[0])
    await flushPromises()

    expect(taro.navigateTo).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
