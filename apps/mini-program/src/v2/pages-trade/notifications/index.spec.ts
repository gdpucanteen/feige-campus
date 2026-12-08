/**
 * V2 通知中心用例：列表渲染（未读标识/分类中文标签/时间）、点未读条目走
 * markNotificationRead 后本地置已读并扣减未读数、"只看未读"走服务端 unreadOnly 参数、
 * 游标加载更多、空/错态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
    usePullDownRefresh: vi.fn(),
    stopPullDownRefresh: vi.fn(() => Promise.resolve()),
  },
  contentApi: {
    listNotifications: vi.fn(),
    listPlatformNotifications: vi.fn(),
    getNotificationUnreadCounts: vi.fn(),
    markNotificationRead: vi.fn(),
    markPlatformNotificationRead: vi.fn(),
    markAllNotificationsRead: vi.fn(),
    markAllPlatformNotificationsRead: vi.fn(),
    getMediaDownloadUrl: vi.fn(() => Promise.resolve({ url: 'https://media.example/short-live' })),
    setFollow: vi.fn(() => Promise.resolve({ targetUserId: 'a-1', following: true })),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro },
  useReachBottom: taro.useReachBottom,
  usePullDownRefresh: taro.usePullDownRefresh,
}))
vi.mock('../../services/api/content', () => contentApi)

function notification(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    category: 'COMMENT',
    title: `通知 ${id}`,
    read: false,
    createdAt: '2026-09-28T08:00:00Z',
    ...overrides,
  }
}

function page(items: unknown[], hasMore = false, nextCursor: string | null = null, unreadCount?: number) {
  return unreadCount === undefined
    ? { items, hasMore, nextCursor }
    : { items, hasMore, nextCursor, unreadCount }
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
  contentApi.listPlatformNotifications.mockResolvedValue(page([]))
  // P2-10 聚合端点在本文件挡掉：这些用例钉的是列表信封口径（unreadCount 缺失/非法时退回本地统计），
  // 聚合成功后 total 会覆盖该口径，与本文件的判据冲突；角标行为由 NotificationsPanel.spec 钉。
  contentApi.getNotificationUnreadCounts.mockRejectedValue(new Error('counts unavailable'))
  contentApi.markPlatformNotificationRead.mockResolvedValue(notification('p-1', { read: true }))
  contentApi.markAllPlatformNotificationsRead.mockResolvedValue({ markedCount: 0 })
})

describe('v2 通知中心 · 头像堆叠（Threads 活动页同构）', () => {
  it('有 actors：渲染 ≤3 个彩色圆（昵称首字）+"+N"计数；同一 actor 颜色稳定', async () => {
    const actors = [
      { actorId: 'a-1', handle: '同学甲' },
      { actorId: 'a-2', handle: '同学乙' },
      { actorId: 'a-3', handle: '同学丙' },
      { actorId: 'a-4', handle: '同学丁' },
    ]
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-1', { category: 'REACTION', actorIds: actors.map((a) => a.actorId), actors }),
    ]))
    const wrapper = await mountPage()
    const circles = wrapper.findAll('.v2-notify__stack-avatar')
    expect(circles).toHaveLength(3)
    expect(circles[0]!.text()).toBe('同')
    expect(circles[1]!.text()).toBe('同')
    expect(wrapper.find('.v2-notify__stack-more').text()).toBe('+1')
    // 颜色由 actorId 哈希决定，同一 id 恒同色（用 style 内联断言）
    const color = (circles[0]!.element as HTMLElement).style.background
    expect(color).toBeTruthy()
    wrapper.unmount()
  })

  it('handle 缺失/空白的 actor 不入叠；无 actors 的系统通知显示铃铛占位', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-2', {
        category: 'REACTION',
        actorIds: ['a-1', 'a-2'],
        actors: [{ actorId: 'a-1', handle: '  ' }, { actorId: 'a-2', handle: '' }],
      }),
      notification('n-3', { category: 'SYSTEM' }),
    ]))
    const wrapper = await mountPage()
    // 全部 handle 不合格 → 无堆叠，走铃铛占位
    expect(wrapper.findAll('.v2-notify__stack-avatar')).toHaveLength(0)
    expect(wrapper.find('.v2-notify__bell').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('v2 通知中心', () => {
  it('点击通知：标记已读 + 按类目跳转（评论→contentId 详情、DM→会话、其余类目不跳）', async () => {
    // 回归（论坛 P1-20）：此前点击只标已读，通知不可到达，回访链路断裂
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-c', { category: 'COMMENT', contentId: 'ct-9', targetId: 'cm-9' }),
      notification('n-d', { category: 'DM', targetId: 'conv-3' }),
      notification('n-s', { category: 'SYSTEM', targetId: 'whatever' }),
    ]))
    contentApi.markNotificationRead.mockResolvedValue(notification('n-c', { read: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; read: boolean }>
      openNotification: (item: { id: string; read?: boolean; category?: string; targetId?: string; contentId?: string; actorIds?: string[] }) => void
    }
    vm.openNotification({ id: 'n-c', category: 'COMMENT', contentId: 'ct-9', targetId: 'cm-9' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-9' })

    vm.openNotification({ id: 'n-d', category: 'DM', targetId: 'conv-3' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=conv-3' })

    const callsBefore = (taro.navigateTo as ReturnType<typeof vi.fn>).mock.calls.length
    vm.openNotification({ id: 'n-s', category: 'SYSTEM', targetId: 'whatever' })
    expect((taro.navigateTo as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsBefore)
    wrapper.unmount()
  })

  it('Threads 活动行三件套：snippet 灰色摘要、首图缩略换短时链、FOLLOW 行内关注以 setFollow 返回为准', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-s', { category: 'COMMENT', snippet: '今天食堂二楼上新了', mediaId: 'm-1' }),
      notification('n-f', {
        category: 'FOLLOW',
        actorIds: ['a-1'],
        actors: [{ actorId: 'a-1', handle: '同学甲', following: false }],
      }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('今天食堂二楼上新了')
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')

    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; category?: string; actors?: Array<{ actorId: string; handle: string; following?: boolean }> }>
      toggleFollow: (item: unknown) => Promise<void>
    }
    const followRow = vm.items.find((item) => item.id === 'n-f')
    await vm.toggleFollow(followRow)
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'a-1', follow: true })
    expect(followRow?.actors?.[0]?.following).toBe(true)
    wrapper.unmount()
  })

  it('首图短时链拉取失败：该行省略缩略图，列表照常渲染（不打断）', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-t', { category: 'COMMENT', mediaId: 'm-broken' }),
    ]))
    contentApi.getMediaDownloadUrl.mockRejectedValueOnce(new Error('media offline'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('通知 n-t')
    expect(wrapper.findAll('.v2-notify__thumb')).toHaveLength(0)
    wrapper.unmount()
  })

  it('点击通知：评论被赞跳承载帖并定位评论，内容被赞直达互动名单', async () => {
    // 回归（论坛审查 2026-10-01 P1-N5）：此前 REACTION 一律跳 targetId——评论被赞拿评论 ID
    // 当内容 ID，落"内容不存在或已删除"。
    // 2026-11-22：帖子被赞必须带 focus=actors 打开"谁赞过"，否则只落到详情页、看起来点了没反应。
    contentApi.listNotifications.mockResolvedValueOnce(page([]))
    contentApi.markNotificationRead.mockResolvedValue(notification('n-x', { read: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openNotification: (item: { id: string; category: string; targetId?: string; contentId?: string; targetType?: string }) => void
    }
    vm.openNotification({ id: 'n-rc', category: 'REACTION', targetType: 'COMMENT', targetId: 'cm-7', contentId: 'ct-7' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-7&commentId=cm-7' })
    vm.openNotification({ id: 'n-rct', category: 'REACTION', targetType: 'CONTENT', targetId: 'ct-8' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-8&focus=actors' })
    wrapper.unmount()
  })

  it('渲染列表：未读标识/分类中文标签/时间；unreadCount 按已加载条目统计', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([
      notification('n-1'),
      // body 是契约删除的幻影字段（服务端从未下发）——服务端语义是 title 承载全文（templateOf）
      notification('n-2', { read: true, category: 'TRADE', title: '订单已发货' }),
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; unreadCount: number; categoryLabel: (category: string) => string }
    expect(vm.state).toBe('success')
    expect(vm.unreadCount).toBe(1)
    expect(wrapper.text()).toContain('通知 n-1')
    expect(wrapper.text()).toContain('订单已发货')
    expect(wrapper.text()).toContain('评论')
    expect(wrapper.text()).toContain('交易')
    expect(wrapper.text()).toContain('未读 1 条（已加载范围）')
    expect(vm.categoryLabel('DM')).toBe('私信')
    wrapper.unmount()
  })

  it('信封带 unreadCount → 以服务端口径为准（全量未读，去掉"已加载范围"标注），标记已读后扣减', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1')], false, null, 4))
    contentApi.markNotificationRead.mockResolvedValueOnce(notification('n-1', { read: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      unreadCount: number
      serverUnreadCount: number | null
      items: Array<{ id: string; read: boolean }>
      markRead: (item: { id: string; read: boolean }) => Promise<void>
    }
    expect(vm.serverUnreadCount).toBe(4)
    expect(vm.unreadCount).toBe(4)
    expect(wrapper.text()).toContain('未读 4 条')
    expect(wrapper.text()).not.toContain('（已加载范围）')

    await vm.markRead(vm.items[0])
    expect(vm.serverUnreadCount).toBe(3)
    wrapper.unmount()
  })

  it('信封 unreadCount 非法（负数/字符串）→ 不采用，退回已加载条目本地统计口径', async () => {
    contentApi.listNotifications.mockResolvedValueOnce({
      items: [notification('n-1')],
      hasMore: false,
      nextCursor: null,
      unreadCount: 'many',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { serverUnreadCount: number | null; unreadCount: number }
    expect(vm.serverUnreadCount).toBeNull()
    expect(vm.unreadCount).toBe(1)
    expect(wrapper.text()).toContain('（已加载范围）')
    wrapper.unmount()
  })

  it('类目筛选胶囊：交易类目走平台通知端点，不再请求社交流', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchCategory: (category: string) => void }
    contentApi.listNotifications.mockClear()
    contentApi.listPlatformNotifications.mockClear()
    vm.switchCategory('TRADE')
    await flushPromises()
    expect(contentApi.listPlatformNotifications).toHaveBeenCalledWith({ limit: 20, category: 'TRADE' })
    expect(contentApi.listNotifications).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('平台交易通知：渲染标题/摘要，点击走平台置读并用后端 route 跳转', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchCategory: (category: string) => void }
    contentApi.listPlatformNotifications.mockResolvedValueOnce(page([
      notification('p-1', {
        category: 'TRADE',
        title: '订单已发货',
        snippet: '卖家已发货，点击查看',
        route: '/v2/pages-trade/secondhand-order/index?tab=BUYER',
        createdAt: '2026-09-28T09:00:00Z',
      }),
    ]))
    vm.switchCategory('TRADE')
    await flushPromises()
    expect(wrapper.text()).toContain('订单已发货')
    expect(wrapper.text()).toContain('卖家已发货，点击查看')

    await wrapper.find('.v2-notify__item').trigger('tap')
    await flushPromises()
    expect(contentApi.markPlatformNotificationRead).toHaveBeenCalledWith('p-1')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?tab=BUYER' })
    wrapper.unmount()
  })

  it('点击未读条目 → markNotificationRead(id) 成功后本地置已读并扣减未读数；已读条目点击不发请求', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1'), notification('n-2', { read: true })]))
    contentApi.markNotificationRead.mockResolvedValueOnce(notification('n-1', { read: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string; read: boolean }>
      unreadCount: number
      markRead: (item: { id: string; read: boolean }) => Promise<void>
    }
    await vm.markRead(vm.items[0])
    expect(contentApi.markNotificationRead).toHaveBeenCalledTimes(1)
    expect(contentApi.markNotificationRead).toHaveBeenCalledWith('n-1')
    expect(vm.items[0].read).toBe(true)
    expect(vm.unreadCount).toBe(0)

    // 已读条目：不发请求
    await vm.markRead(vm.items[1])
    expect(contentApi.markNotificationRead).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('标记已读失败：静默保留未读态，不弹 toast（弹窗会晚于页面跳转才出现）', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1')]))
    contentApi.markNotificationRead.mockRejectedValueOnce(new V2ApiError({
      code: 'NOTIFICATION_FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能操作他人通知', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string; read: boolean }>; markRead: (item: { id: string; read: boolean }) => Promise<void> }
    await vm.markRead(vm.items[0])
    expect(taro.showToast).not.toHaveBeenCalled()
    expect(vm.items[0].read).toBe(false)
    wrapper.unmount()
  })

  it('"只看未读"走服务端 unreadOnly 参数并重载；过滤结果为空时如实给空态文案', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1', { read: true })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { unreadOnly: boolean; toggleUnreadOnly: () => Promise<void>; state: string }

    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-9')]))
    await vm.toggleUnreadOnly()
    expect(vm.unreadOnly).toBe(true)
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20, unreadOnly: true })
    expect(vm.state).toBe('success')

    contentApi.listNotifications.mockResolvedValueOnce(page([]))
    await vm.toggleUnreadOnly()
    expect(vm.unreadOnly).toBe(false)
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20 })
    wrapper.unmount()

    contentApi.listNotifications.mockResolvedValue(page([]))
    const filtered = await mountPage()
    const filteredVm = filtered.vm as unknown as { toggleUnreadOnly: () => Promise<void>; state: string }
    await filteredVm.toggleUnreadOnly()
    await flushPromises()
    expect(filteredVm.state).toBe('empty')
    expect(filtered.text()).toContain('没有未读通知了')
    filtered.unmount()
  })

  it('游标加载更多：hasMore 时追加第二页；到底后不再请求', async () => {
    contentApi.listNotifications
      .mockResolvedValueOnce(page([notification('n-1')], true, 'cur-2'))
      .mockResolvedValueOnce(page([notification('n-2')], false, null))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string }>; hasMore: boolean; loadMore: () => Promise<void> }
    expect(vm.hasMore).toBe(true)

    await vm.loadMore()
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cur-2' })
    expect(vm.items.map((item) => item.id)).toEqual(['n-1', 'n-2'])
    expect(vm.hasMore).toBe(false)

    await vm.loadMore()
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('空态与错误态：加载失败渲染服务端文案并可重试', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([]))
    const empty = await mountPage()
    expect((empty.vm as unknown as { state: string }).state).toBe('empty')
    expect(empty.text()).toContain('暂无通知')
    empty.unmount()

    contentApi.listNotifications.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_401, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const failed = await mountPage()
    const failedVm = failed.vm as unknown as { state: string; errorText: string; load: () => Promise<void> }
    expect(failedVm.state).toBe('error')
    expect(failedVm.errorText).toBe('登录已过期')

    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')]))
    await failedVm.load()
    expect((failed.vm as unknown as { state: string }).state).toBe('success')
    failed.unmount()
  })
})

describe('v2 通知中心 · 页面壳转发层（useReachBottom / usePullDownRefresh / defineExpose 委托）', () => {
  it('useReachBottom 注册回调 → 触发转发 panel.loadMore()（触底加载更多，带游标）', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')], true, 'cur-b'))
    const wrapper = await mountPage()
    const cb = taro.useReachBottom.mock.calls.at(-1)?.[0] as (() => void) | undefined
    expect(typeof cb).toBe('function')
    contentApi.listNotifications.mockClear()
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-2')], false, null))
    await cb!()
    await flushPromises()
    expect(contentApi.listNotifications).toHaveBeenCalledWith({ limit: 20, cursor: 'cur-b' })
    wrapper.unmount()
  })

  it('usePullDownRefresh 注册回调 → 转发 panel.load() 并在 finally 调 stopPullDownRefresh', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')]))
    const wrapper = await mountPage()
    const cb = taro.usePullDownRefresh.mock.calls.at(-1)?.[0] as (() => void) | undefined
    expect(typeof cb).toBe('function')
    contentApi.listNotifications.mockClear()
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-2')]))
    await cb!()
    await flushPromises()
    expect(contentApi.listNotifications).toHaveBeenCalledTimes(1)
    expect(taro.stopPullDownRefresh).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('defineExpose 转发层：markAll 转发 contentApi.markAllNotificationsRead；loadingMore/moreError/markingAll getter 透传 panel 态', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      markAll: () => Promise<void>
      loadingMore: boolean
      moreError: string
      markingAll: boolean
    }
    expect(vm.loadingMore).toBe(false)
    expect(vm.moreError).toBe('')
    expect(vm.markingAll).toBe(false)
    contentApi.markAllNotificationsRead.mockResolvedValueOnce(undefined)
    await vm.markAll()
    expect(contentApi.markAllNotificationsRead).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('categoryLabel 经 defineExpose 透传 panel 的中文类目标签（COMMENT→评论）', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { categoryLabel: (c: string) => string }
    expect(vm.categoryLabel('COMMENT')).toBe('评论')
    wrapper.unmount()
  })
})
