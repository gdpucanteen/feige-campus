/**
 * V2 用户主页用例：内容游标列表（首页/加载更多）、作者资料只取与参数一致的作者快照（缺省"—"）、
 * 关注按 FollowState 切换、私信建会话进 chat、本人主页隐藏关注/私信、空/错态。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, identity, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    useReachBottom: vi.fn(),
  },
  identity: { me: vi.fn() },
  contentApi: {
    userContentsPager: vi.fn(),
    setFollow: vi.fn(),
    createDmConversation: vi.fn(),
    // 关注/粉丝计数行进入 follows 页（2026-10-05）：主页 loadCounts 会调用，给默认空页避免未处理拒绝
    listFollows: vi.fn((): Promise<{ items: unknown[]; nextCursor: null; hasMore: boolean }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false })),
    // 拉黑（V55，DM 作用域 v1）：··· 菜单打开时拉清单、动作时设置状态
    listBlockedUsers: vi.fn((): Promise<{ items: { userId: string; blockedAt: string }[]; nextCursor: null; hasMore: boolean }> =>
      Promise.resolve({ items: [], nextCursor: null, hasMore: false })),
    setUserBlocked: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, useReachBottom: taro.useReachBottom }))
vi.mock('../../services/api/identity', () => identity)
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
    expect(empty.text()).toContain('TA 还没有发布过内容')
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

  it('··· 菜单：打开时查拉黑清单（未拉黑 → 动作为"拉黑"）；选择后 setUserBlocked({blocked:true})', async () => {
    const wrapper = await mountWithPeer()
    contentApi.listBlockedUsers.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    contentApi.setUserBlocked.mockResolvedValue({ targetUserId: 'u-9', blocked: true })

    const more = wrapper.findAll('button').filter((button) => button.text() === '···')
    await more[0]!.trigger('tap')
    await flushPromises()
    expect(contentApi.listBlockedUsers).toHaveBeenCalled()

    const sheet = wrapper.findComponent({ name: 'FeigeActionSheet' })
    await sheet.vm.$emit('select', 'block')
    await flushPromises()
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'u-9', blocked: true })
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

    await wrapper.findAll('button').filter((button) => button.text() === '···')[0]!.trigger('tap')
    await flushPromises()
    const sheet = wrapper.findComponent({ name: 'FeigeActionSheet' })
    await sheet.vm.$emit('select', 'unblock')
    await flushPromises()
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'u-9', blocked: false })
    wrapper.unmount()
  })
})
