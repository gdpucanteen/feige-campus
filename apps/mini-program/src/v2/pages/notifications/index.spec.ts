/**
 * V2 通知中心用例：列表渲染（未读标识/分类中文标签/时间）、点未读条目走
 * markNotificationRead 后本地置已读并扣减未读数、"只看未读"走服务端 unreadOnly 参数、
 * 游标加载更多、空/错态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { formatDateTime } from '../shared/page-utils'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  contentApi: {
    listNotifications: vi.fn(),
    markNotificationRead: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  useReachBottom: taro.useReachBottom,
  usePullDownRefresh: vi.fn(),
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

/** 手工了结的 promise：竞态用例要控制"慢的那一发"何时落地。 */
function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void } {
  let resolve: (value: T) => void = () => undefined
  const promise = new Promise<T>((res) => { resolve = res })
  return { promise, resolve }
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

  it('点击通知：评论被赞（REACTION+COMMENT）跳 contentId 承载帖，内容被赞（REACTION+CONTENT）跳 targetId', async () => {
    // 回归（论坛审查 2026-10-01 P1-N5）：此前 REACTION 一律跳 targetId——评论被赞拿评论 ID
    // 当内容 ID，落"内容不存在或已删除"
    contentApi.listNotifications.mockResolvedValueOnce(page([]))
    contentApi.markNotificationRead.mockResolvedValue(notification('n-x', { read: true }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openNotification: (item: { id: string; category: string; targetId?: string; contentId?: string; targetType?: string }) => void
    }
    vm.openNotification({ id: 'n-rc', category: 'REACTION', targetType: 'COMMENT', targetId: 'cm-7', contentId: 'ct-7' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-7' })
    vm.openNotification({ id: 'n-rct', category: 'REACTION', targetType: 'CONTENT', targetId: 'ct-8' })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=ct-8' })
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
    expect(wrapper.text()).toContain(formatDateTime('2026-09-28T08:00:00Z'))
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

  it('标记已读失败：toast 服务端文案，条目保持未读', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1')]))
    contentApi.markNotificationRead.mockRejectedValueOnce(new V2ApiError({
      code: 'NOTIFICATION_FORBIDDEN', number: 10_403, httpStatus: 403,
      message: '不能操作他人通知', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { items: Array<{ id: string; read: boolean }>; markRead: (item: { id: string; read: boolean }) => Promise<void> }
    await vm.markRead(vm.items[0])
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能操作他人通知', icon: 'none' })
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

  // ---------- 分类 chips（Threads 口径：顶部一行分类切换，走服务端 category 参数）----------

  it('首屏默认全部：不下发 category；chip 轨渲染全部 + 契约九档且「全部」高亮', async () => {
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-1')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { activeCategory: string }
    expect(contentApi.listNotifications).toHaveBeenCalledWith({ limit: 20 })
    expect(vm.activeCategory).toBe('ALL')
    expect(wrapper.findAll('.v2-notify__chip').map((chip) => chip.text())).toEqual([
      '全部', '评论', '回复', '赞与表态', '关注', '私信', '系统通知', '交易', '认证', '提醒',
    ])
    expect(wrapper.find('.v2-notify__chip--on').text()).toBe('全部')
    wrapper.unmount()
  })

  it('点「评论」：带 category=COMMENT 重取第一页，列表整页替换、游标按新类重置', async () => {
    contentApi.listNotifications
      .mockResolvedValueOnce(page([notification('n-all-1'), notification('n-all-2')], true, 'cur-all-1'))
      .mockResolvedValueOnce(page([notification('n-c-1', { category: 'COMMENT' })], true, 'cur-c-1'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      nextCursor: string | null
      activeCategory: string
      switchCategory: (category: string) => Promise<void>
    }
    await vm.switchCategory('COMMENT')
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20, category: 'COMMENT' })
    expect(vm.items.map((item) => item.id)).toEqual(['n-c-1'])
    expect(vm.nextCursor).toBe('cur-c-1')
    expect(vm.activeCategory).toBe('COMMENT')
    expect(wrapper.find('.v2-notify__chip--on').text()).toBe('评论')
    wrapper.unmount()
  })

  it('chip 与只看未读共存：两个参数一起下发；重复点当前 chip 不再发请求', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      toggleUnreadOnly: () => Promise<void>
      switchCategory: (category: string) => Promise<void>
    }
    await vm.toggleUnreadOnly()
    await vm.switchCategory('REPLY')
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20, unreadOnly: true, category: 'REPLY' })
    const calls = (contentApi.listNotifications as ReturnType<typeof vi.fn>).mock.calls.length
    await vm.switchCategory('REPLY')
    expect((contentApi.listNotifications as ReturnType<typeof vi.fn>).mock.calls.length).toBe(calls)
    wrapper.unmount()
  })

  it('翻页沿用当前分类：加载更多带上 category，不把全量列表的游标接到分类页', async () => {
    contentApi.listNotifications
      .mockResolvedValueOnce(page([notification('n-all')], true, 'cur-all'))
      .mockResolvedValueOnce(page([notification('n-f-1')], true, 'cur-f-1'))
      .mockResolvedValueOnce(page([notification('n-f-2')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      switchCategory: (category: string) => Promise<void>
      loadMore: () => Promise<void>
    }
    await vm.switchCategory('FOLLOW')
    await vm.loadMore()
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cur-f-1', category: 'FOLLOW' })
    expect(vm.items.map((item) => item.id)).toEqual(['n-f-1', 'n-f-2'])
    wrapper.unmount()
  })

  it('竞态：切分类后，慢的全量首屏响应晚到不得覆盖分类列表', async () => {
    const slow = deferred<ReturnType<typeof page>>()
    contentApi.listNotifications.mockImplementationOnce(() => slow.promise)
    contentApi.listNotifications.mockResolvedValueOnce(page([notification('n-reply-1', { category: 'REPLY' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      items: Array<{ id: string }>
      switchCategory: (category: string) => Promise<void>
    }
    await vm.switchCategory('REPLY')
    expect(vm.items.map((item) => item.id)).toEqual(['n-reply-1'])
    slow.resolve(page([notification('n-stale-1'), notification('n-stale-2')]))
    await flushPromises()
    expect(vm.items.map((item) => item.id)).toEqual(['n-reply-1'])
    wrapper.unmount()
  })

  it('未读口径：服务端 unreadCount 不分类目，分类激活时必须标明「不限当前分类」', async () => {
    contentApi.listNotifications.mockResolvedValue(page([notification('n-1')], false, null, 12))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { switchCategory: (category: string) => Promise<void> }
    expect(wrapper.find('.v2-notify__unread').text()).toBe('未读 12 条')
    await vm.switchCategory('TRADE')
    expect(wrapper.find('.v2-notify__unread').text()).toContain('不限当前分类')
    wrapper.unmount()
  })

  it('分类下空态：文案给出路子（该分类暂无，可切回全部），切回后不带 category 重取', async () => {
    contentApi.listNotifications
      .mockResolvedValueOnce(page([notification('n-1')]))
      .mockResolvedValueOnce(page([]))
      .mockResolvedValueOnce(page([notification('n-1')]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      switchCategory: (category: string) => Promise<void>
    }
    await vm.switchCategory('SYSTEM')
    expect(vm.state).toBe('empty')
    expect(wrapper.text()).toContain('该分类暂无通知')
    await vm.switchCategory('ALL')
    expect(contentApi.listNotifications).toHaveBeenLastCalledWith({ limit: 20 })
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })
})
