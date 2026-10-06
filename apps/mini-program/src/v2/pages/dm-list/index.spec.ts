/**
 * V2 私信会话列表用例：五态、未读角标（99+ 截断）、屏蔽会话标注、进入会话路由。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  contentApi: { listDmConversationsPager: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  useDidShow: vi.fn(),
  usePullDownRefresh: vi.fn(),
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
})
