/**
 * V2 私聊会话页深层补测（覆盖率棘轮第二轮）：
 * 菜单 onMenuSelect 全分支（主页/关注/免打扰/已读/拉黑/解除/限制/举报）、
 * toggleMute 双向、showReadState（有/无已读时间）、toggleFollowPeer 成功与失败、
 * toggleBlockPeer / toggleRestrictPeer 确认与取消、submitReport 成功与失败、
 * loadPeerCard 关系聚合（互关文案 + 失败重置）。
 * 不改变业务行为，只补未覆盖分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { resetToastDedupeForTest } from '../../shared/toast'

const { taro, identity, contentApi, sockets } = vi.hoisted(() => ({
  sockets: { created: [] as Array<{ handlers: Record<string, (p?: unknown) => void>; task: Record<string, unknown> }> },
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    redirectTo: vi.fn(),
    connectSocket: vi.fn(() => {
      const handlers: Record<string, (p?: unknown) => void> = {}
      const task = {
        onOpen: (cb: (p?: unknown) => void) => { handlers.open = cb },
        onMessage: (cb: (p?: unknown) => void) => { handlers.message = cb },
        onError: (cb: (p?: unknown) => void) => { handlers.error = cb },
        onClose: (cb: (p?: unknown) => void) => { handlers.close = cb },
        send: vi.fn(),
        close: vi.fn(),
      }
      sockets.created.push({ handlers, task })
      return task
    }),
  },
  identity: { me: vi.fn() },
  contentApi: {
    getDmConversation: vi.fn(),
    getDmMessageContext: vi.fn(),
    dmMessagesPager: vi.fn(),
    markDmMessageRead: vi.fn(),
    recallDmMessage: vi.fn(),
    sendDmMessage: vi.fn(),
    createDmConversation: vi.fn(() => Promise.resolve({ id: 'c-new', peerUserId: 'peer-u-1', lastMessageAt: '', unreadCount: 0, pendingRequest: false })),
    getDmUnreadSummary: vi.fn(() => Promise.resolve({ totalUnread: 0, pendingRequests: 0 })),
    listDmConversations: vi.fn(() => Promise.resolve({ items: [{ id: 'c-1', peerUserId: 'peer-u-1', peerHandle: '同学小李', pendingRequest: false, muted: false }] as unknown[] })),
    getUserRelationship: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', following: false, followedBy: false, mutualFollow: false, followersCount: 3 })),
    setFollow: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', following: true })),
    listBlockedUsers: vi.fn(() => Promise.resolve({ items: [] as unknown[] })),
    setUserBlocked: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', blocked: true })),
    listUserRestricts: vi.fn(() => Promise.resolve({ items: [] as unknown[] })),
    setUserRestricted: vi.fn((body: { targetUserId: string; restricted: boolean }) => Promise.resolve({ targetUserId: body.targetUserId, restricted: body.restricted })),
    reportUser: vi.fn(() => Promise.resolve({ reportId: 'r-1', status: 'RECEIVED' })),
    forwardDmMessage: vi.fn(() => Promise.resolve({ id: 'f-1' })),
    getDmReadState: vi.fn(() => Promise.resolve({ conversationId: 'c-1', peerReadAt: '2026-09-19T08:10:00Z', readMessageCount: 5, unreadByPeer: 1 })),
    muteDmConversation: vi.fn(() => Promise.resolve({ conversationId: 'c-1', muted: true })),
    unmuteDmConversation: vi.fn(() => Promise.resolve({ conversationId: 'c-1', muted: false })),
    searchDmMessages: vi.fn(() => Promise.resolve({ items: [], hasMore: false })),
    getMediaDownloadUrl: vi.fn(() => Promise.resolve({ url: 'https://img' })),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  usePullDownRefresh: vi.fn(),
  // 同 index.spec：chat-bottom-slot 的 LowcodeShell 需要这两个生命周期钩子。
  useDidShow: vi.fn(),
  useDidHide: vi.fn(),
  usePageScroll: vi.fn(),
}))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/trade', () => ({ getListing: vi.fn(() => Promise.resolve({ id: 'l-1' })) }))

function message(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    conversationId: 'c-1',
    kind: 'TEXT',
    body: '你好',
    senderUserId: 'peer-u-1',
    sentAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

async function mountChat(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: {
      config: { warnHandler: () => undefined },
      // 同 index.spec：两个低代码壳（chat-shell + chat-bottom-slot）在本文件只做占位，
      // 避免它们的异步取数占用聊天 API 的 mock 序列。
      stubs: { LowcodeShell: true },
    },
  })
  await flushPromises()
  return wrapper
}

type ChatVm = {
  state: string
  messages: Record<string, unknown>[]
  peerHandle: string
  peerUserId: string
  peerBlocked: boolean
  peerRestricted: boolean
  mutualText: string
  peerFollowersText: string
  reportSheetOpen: boolean
  muted: boolean
  onMenuSelect: (key: string) => Promise<void>
  toggleFollowPeer: () => Promise<void>
  toggleBlockPeer: (block: boolean) => Promise<void>
  toggleRestrictPeer: (restrict: boolean) => Promise<void>
  submitReport: (reason: string) => Promise<void>
  loadPeerCard: () => Promise<void>
}

beforeEach(async () => {
  const { stopRealtimeNotifications } = await import('../../services/realtime-notify')
  stopRealtimeNotifications()
  contentApi.getDmConversation.mockResolvedValue({ id: 'c-1', peerUserId: 'peer-u-1', peerHandle: '同学小李',
    pendingRequest: false, requestRole: 'NONE', muted: false })
  vi.clearAllMocks()
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1' } } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  identity.me.mockResolvedValue({ userId: 'u-me', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: 't-1' })
  contentApi.markDmMessageRead.mockResolvedValue({ messageId: 'm-x', readAt: '2026-09-19T08:01:00Z' })
  contentApi.dmMessagesPager.mockReturnValue({
    next: vi.fn(() => Promise.resolve({ items: [message('m-1')], hasMore: false })),
  })
})

describe('v2 私聊深层 · 菜单 onMenuSelect 全分支', () => {
  it('profile → 跳对方主页；follow → setFollow；readState → showModal 已读回执', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm

    await vm.onMenuSelect('profile')
    expect(taro.navigateTo).toHaveBeenCalled()

    await vm.onMenuSelect('follow')
    expect(contentApi.setFollow).toHaveBeenCalled()

    await vm.onMenuSelect('readState')
    expect(contentApi.getDmReadState).toHaveBeenCalledWith('c-1')
    const modal = (taro.showModal.mock.calls.at(-1)?.[0] as { content?: string }) ?? {}
    expect(modal.content).toContain('对方已读 5 条')
    wrapper.unmount()
  })

  it('readState 无已读时间 → "对方还没读过你的消息"；失败 → toast', async () => {
    // 契约里 peerReadAt 是可选格（未读时服务端省略，而不是显式 null）：按缺省模拟"没读过"。
    contentApi.getDmReadState.mockResolvedValueOnce(
      { conversationId: 'c-1', readMessageCount: 0, unreadByPeer: 3 } as never,
    )
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.onMenuSelect('readState')
    const modal = (taro.showModal.mock.calls.at(-1)?.[0] as { content?: string }) ?? {}
    expect(modal.content).toContain('对方还没读过你的消息')

    contentApi.getDmReadState.mockRejectedValue(new Error('boom'))
    await vm.onMenuSelect('readState')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已读信息加载失败' }))
    wrapper.unmount()
  })

  it('mute → muteDmConversation 成功 toast；再次 → unmute；失败 → muteFailed', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.onMenuSelect('mute')
    expect(contentApi.muteDmConversation).toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已开启免打扰' }))

    await vm.onMenuSelect('mute')
    expect(contentApi.unmuteDmConversation).toHaveBeenCalled()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已关闭免打扰' }))

    contentApi.muteDmConversation.mockRejectedValue(new Error('boom'))
    await vm.onMenuSelect('mute')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '设置免打扰失败' }))
    wrapper.unmount()
  })

  it('block → 确认拉黑；取消则不发请求；失败 toast', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    taro.showModal.mockResolvedValue({ confirm: false })
    await vm.onMenuSelect('block')
    expect(contentApi.setUserBlocked).not.toHaveBeenCalled()

    taro.showModal.mockResolvedValue({ confirm: true })
    await vm.onMenuSelect('block')
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith(expect.objectContaining({ targetUserId: 'peer-u-1', blocked: true }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已拉黑，双方将无法互发私信' }))

    contentApi.setUserBlocked.mockRejectedValue(new Error('boom'))
    await vm.onMenuSelect('block')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '拉黑失败' }))
    wrapper.unmount()
  })

  it('restrict → 确认限制；失败 toast；report → 打开举报弹层', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.onMenuSelect('restrict')
    expect(contentApi.setUserRestricted).toHaveBeenCalledWith(expect.objectContaining({ targetUserId: 'peer-u-1', restricted: true }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已限制' }))

    contentApi.setUserRestricted.mockRejectedValue(new Error('boom'))
    await vm.onMenuSelect('restrict')
    // 首次成功后 peerRestricted=true，第二次"取消限制"失败 → unrestrictFailed
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '取消限制失败' }))

    await vm.onMenuSelect('report')
    expect(vm.reportSheetOpen).toBe(true)
    wrapper.unmount()
  })

  it('submitReport 成功 → 关闭弹层 + toast；失败 → toast', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.submitReport('HARASSMENT')
    expect(contentApi.reportUser).toHaveBeenCalledWith('peer-u-1', expect.objectContaining({ reason: 'HARASSMENT' }), expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '举报已提交，我们会尽快处理' }))

    contentApi.reportUser.mockRejectedValue(new Error('boom'))
    await vm.submitReport('FRAUD')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '举报提交失败' }))
    wrapper.unmount()
  })
})

describe('v2 私聊深层 · 关系聚合', () => {
  it('互相关注 → "你们互相关注"；粉丝数文案；关系拉取失败 → 文案清空', async () => {
    contentApi.getUserRelationship.mockResolvedValue({ targetUserId: 'peer-u-1', following: true, followedBy: true, mutualFollow: true, followersCount: 12 })
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.loadPeerCard()
    await flushPromises()
    expect(vm.mutualText).toBe('你们互相关注')
    expect(vm.peerFollowersText).toContain('12 位粉丝')

    contentApi.getUserRelationship.mockRejectedValue(new Error('boom'))
    await vm.loadPeerCard()
    await flushPromises()
    expect(vm.mutualText).toBe('')
    expect(vm.peerFollowersText).toBe('')
    wrapper.unmount()
  })

  it('toggleFollowPeer 成功 → toast 已关注；失败 → followFailed', async () => {
    const wrapper = await mountChat()
    const vm = wrapper.vm as unknown as ChatVm
    await vm.toggleFollowPeer()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已关注' }))

    contentApi.setFollow.mockRejectedValue(new Error('boom'))
    await vm.toggleFollowPeer()
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '关注操作失败' }))
    wrapper.unmount()
  })
})
