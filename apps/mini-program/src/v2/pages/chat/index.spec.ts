/**
 * V2 私聊会话页用例：加载五态 + 发送幂等（clientMessageId 复用）+ 私信准入稳定码
 * + 已读回执（进入会话即上报对端未读）+ 历史分页前插 + 撤回确认流。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'
// R-15 收尾：chat 登录态只读自 session store（WS 子协议令牌仍走 client 既有读取）
import { useSessionStore } from '../../stores/session'

const { taro, identity, contentApi, sockets } = vi.hoisted(() => {
  const sockets: { created: Array<{ handlers: Record<string, (payload?: unknown) => void>; task: Record<string, unknown> }> } = { created: [] }
  return {
    sockets,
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
        const handlers: Record<string, (payload?: unknown) => void> = {}
        const task = {
          onOpen: (cb: (payload?: unknown) => void) => { handlers.open = cb },
          onMessage: (cb: (payload?: unknown) => void) => { handlers.message = cb },
          onError: (cb: (payload?: unknown) => void) => { handlers.error = cb },
          onClose: (cb: (payload?: unknown) => void) => { handlers.close = cb },
          send: vi.fn(),
          close: vi.fn(),
        }
        sockets.created.push({ handlers, task })
        return task
      }),
    },
    identity: { me: vi.fn() },
  contentApi: {
    dmMessagesPager: vi.fn(),
    markDmMessageRead: vi.fn(),
    recallDmMessage: vi.fn(),
    sendDmMessage: vi.fn(),
    // 深链开聊（targetUserId 无会话 id 时先建/复用会话再原地重定向）
    createDmConversation: vi.fn(() => Promise.resolve({ id: 'c-new', peerUserId: 'peer-u-1', lastMessageAt: '2026-09-19T08:00:00Z', unreadCount: 0, pendingRequest: false })),
    // tabBar 红点（R-3）：load() 进会话同步一次未读总览
    getDmUnreadSummary: vi.fn(() => Promise.resolve({ totalUnread: 0, pendingRequests: 0 })),
    // 名片卡依赖（Threads 会话页口径）：反查会话、关系聚合、关注写操作
    // （默认实现给宽松数组类型，避免 vi.fn 推导把 mockResolvedValue 收窄成 never）
    listDmConversations: vi.fn(() => Promise.resolve({ items: [] as unknown[] })),
    getUserRelationship: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', following: false, followedBy: false, mutualFollow: false, followersCount: 0 })),
    setFollow: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', following: true })),
    // ⋯ 菜单（Threads 限制/拉黑/举报）：拉黑/限制清单与写操作（V55/V68 状态设置范式）+ 用户举报
    listBlockedUsers: vi.fn(() => Promise.resolve({ items: [] as unknown[] })),
    setUserBlocked: vi.fn(() => Promise.resolve({ targetUserId: 'peer-u-1', blocked: true })),
    listUserRestricts: vi.fn(() => Promise.resolve({ items: [] as unknown[] })),
    setUserRestricted: vi.fn((body: { targetUserId: string; restricted: boolean }) => Promise.resolve({ targetUserId: body.targetUserId, restricted: body.restricted })),
    reportUser: vi.fn(() => Promise.resolve({ reportId: 'r-1', status: 'RECEIVED', createdAt: '2026-09-19T08:00:00Z' })),
    },
  }
})

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  usePullDownRefresh: vi.fn(),
}))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../services/api/content', () => contentApi)

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 403,
    message,
    traceId: 'trace-chat-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function message(id: string, senderUserId: string, body: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    conversationId: 'c-1',
    kind: 'TEXT',
    body,
    senderUserId,
    sentAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
}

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
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1' } } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  identity.me.mockResolvedValue({ userId: 'u-me', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: 't-1' })
  contentApi.markDmMessageRead.mockResolvedValue({ messageId: 'm-x', readAt: '2026-09-19T08:01:00Z' })
})

describe('v2 私聊会话页', () => {
  it('无会话参数 → empty 态，不请求消息列表', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('empty')
    expect(contentApi.dmMessagesPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('加载失败（网络中断）→ error 态展示网络文案；空会话 → empty 态', async () => {
    contentApi.dmMessagesPager.mockReturnValueOnce({ next: vi.fn(() => Promise.reject(new NetworkError('断网'))) })
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()

    contentApi.dmMessagesPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const emptyChat = await mountPage()
    expect((emptyChat.vm as unknown as { state: string }).state).toBe('empty')
    emptyChat.unmount()
  })

  it('引用回复（V130）：长按选引用后发送带 replyToMessageId，成功后清空引用', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-quote-1', 'u-other', '被引用的原消息')], hasMore: false },
    ]))
    contentApi.sendDmMessage.mockResolvedValueOnce(
      message('m-quote-2', 'u-me', '回复你', { replyToMessageId: 'm-quote-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<Record<string, unknown>>
      draft: string
      replyTarget: Record<string, unknown> | null
      onMessageLongPress: (message: Record<string, unknown>) => void
      onMessageSheetSelect: (key: string) => Promise<void>
      handleSend: () => Promise<void>
    }
    vm.onMessageLongPress(vm.messages[0])
    await vm.onMessageSheetSelect('quote')
    expect(vm.replyTarget?.id).toBe('m-quote-1')

    vm.draft = '回复你'
    await vm.handleSend()
    await flushPromises()
    const body = contentApi.sendDmMessage.mock.calls[0][1] as { replyToMessageId?: string }
    expect(body.replyToMessageId).toBe('m-quote-1')
    expect(vm.replyTarget).toBeNull()
    expect(wrapper.text()).toContain('被引用的原消息')
    wrapper.unmount()
  })

  it('有历史消息 → success；发送失败入列失败气泡（R-6a），点击重试复用同一 clientMessageId 幂等重发', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'u-other', '在吗', { readAt: '2026-09-19T08:00:30Z' })], hasMore: false },
    ]))
    contentApi.sendDmMessage
      .mockRejectedValueOnce(new NetworkError('弱网'))
      .mockResolvedValueOnce(message('m-2', 'u-me', '在的'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      draft: string
      messages: Array<{ id: string; body: string; failed?: boolean; senderUserId: string }>
      sendError: string
      handleSend: () => Promise<void>
      retryFailed: (target: { id: string }) => Promise<void>
    }
    expect(vm.state).toBe('success')

    vm.draft = '在的'
    await vm.handleSend()
    await flushPromises()
    // NetworkError 走网络专属文案；失败消息以占位入列（红叹号 + 点击重试），不再只靠红字
    expect(vm.sendError).toBe('网络不稳定，请检查网络后重试')
    const failedRow = vm.messages.find((item) => item.failed)
    expect(failedRow).toBeDefined()
    const firstClientMessageId = failedRow!.id
    expect(failedRow!.body).toBe('在的')
    expect(vm.draft).toBe('')

    // 点击失败气泡重试：复用原 clientMessageId 与原文（幂等去重，不会出现第二条）
    await vm.retryFailed(failedRow!)
    await flushPromises()
    const calls = contentApi.sendDmMessage.mock.calls
    expect(calls[0][1].clientMessageId).toBe(firstClientMessageId)
    expect(calls[1][1].clientMessageId).toBe(firstClientMessageId)
    expect(calls[1][1].body).toBe('在的')
    // REST 与 WS 跨传输幂等（IM 打磨 2026-10-24）：REST 必须显式带同一 clientMessageId 作
    // Idempotency-Key——服务端 REST 幂等只认头，不带键的回退/重试会产生第二条消息事实。
    expect(calls[0][2]?.idempotencyKey).toBe(firstClientMessageId)
    expect(calls[1][2]?.idempotencyKey).toBe(firstClientMessageId)
    // 重试成功：占位移除，落服务端消息
    expect(vm.messages.find((item) => item.failed)).toBeUndefined()
    expect(vm.messages.some((item) => item.id === 'm-2')).toBe(true)
    wrapper.unmount()
  })

  it('ACCESS_DENIED 发送失败（§13.3 私信准入统一码）→ 专属文案且不入列失败气泡（重试无意义）', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'u-other', '在吗')], hasMore: false },
    ]))
    contentApi.sendDmMessage.mockRejectedValue(apiError('ACCESS_DENIED', '对方设置了私信准入范围'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      draft: string
      sendError: string
      messages: Array<{ failed?: boolean }>
      handleSend: () => Promise<void>
    }
    vm.draft = '你好'
    await vm.handleSend()
    await flushPromises()
    // 准入拒绝不入列：草稿保留（用户换个对象还能发），只显专属红字
    expect(vm.draft).toBe('你好')
    expect(vm.sendError).toBe('对方设置了私信权限，无法发送')
    expect(vm.messages.some((item) => item.failed)).toBe(false)
    wrapper.unmount()
  })

  it('已读回执：位点式整读——对端多条未读只发 1 个 PUT（取最新未读），整批回填 readAt', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      {
        items: [
          message('m-peer-old', 'u-other', '早的没读', { sentAt: '2026-09-19T07:58:00Z' }),
          message('m-peer-new', 'u-other', '晚的没读'),
          message('m-peer-read', 'u-other', '读过的', { readAt: '2026-09-19T08:00:30Z' }),
          message('m-self', 'u-me', '我自己发的'),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    // 服务端 markConversationRead 是整会话置读：客户端逐条扇出 N 个 PUT 是纯浪费（IM 打磨 2026-10-24）
    expect(contentApi.markDmMessageRead).toHaveBeenCalledTimes(1)
    expect(contentApi.markDmMessageRead.mock.calls[0][0]).toBe('m-peer-new')
    const vm = wrapper.vm as unknown as { messages: Array<{ id: string; readAt?: string }> }
    expect(vm.messages.find((item) => item.id === 'm-peer-old')?.readAt).toBeDefined()
    expect(vm.messages.find((item) => item.id === 'm-peer-new')?.readAt).toBeDefined()
    wrapper.unmount()
  })

  it('深链开聊：无会话 id 但带 targetUserId → 建会话后原地重定向到 ?id 形态', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { targetUserId: 'peer-u-1' } } })
    const wrapper = await mountPage()
    await flushPromises()
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'peer-u-1', source: 'PROFILE' })
    expect(taro.redirectTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-new' })
    expect(contentApi.dmMessagesPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('商品上下文：入口带 listingId/listingTitle → 顶部钉住商品条，点击回商品页', async () => {
    taro.getCurrentInstance.mockReturnValue({
      router: { params: { id: 'c-1', listingId: 'l-9', listingTitle: '九成新自行车' } },
    })
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'u-other', '还在吗', { readAt: '2026-09-19T08:00:30Z' })], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).toContain('九成新自行车')
    await wrapper.find('.v2-chat__listing').trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?listingId=l-9' })
    wrapper.unmount()
  })

  it('历史分页：hasMore 时"加载更早"前插旧页并保持正序', async () => {
    const pager = makePager([
      { items: [message('m-new', 'u-other', '新消息')], hasMore: true },
      { items: [message('m-old', 'u-other', '旧消息', { readAt: '2026-09-19T08:00:30Z' })], hasMore: false },
    ])
    contentApi.dmMessagesPager.mockReturnValue(pager)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      hasEarlier: boolean
      messages: Array<{ id: string }>
      loadEarlier: () => Promise<void>
    }
    expect(vm.hasEarlier).toBe(true)

    await vm.loadEarlier()
    expect(vm.messages.map((item) => item.id)).toEqual(['m-old', 'm-new'])
    expect(vm.hasEarlier).toBe(false)

    // 没有更早之后不再发请求
    await vm.loadEarlier()
    expect(pager.next).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('首屏装载：服务端"最新优先"倒序返回 → 渲染归位为时间升序（最新在底部）', async () => {
    // 服务端口径：首页即最新一页且页内倒序（id desc）。前端必须归位成升序，否则会以倒序渲染、
    // 且 newestMessageId 取到的是最旧一条（入场动画挂错气泡）。
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      {
        items: [
          message('m-late', 'u-other', '后发的', { sentAt: '2026-09-19T08:05:00Z' }),
          message('m-early', 'u-other', '先发的', { sentAt: '2026-09-19T08:00:00Z' }),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<{ id: string }>
    }
    expect(vm.messages.map((item) => item.id)).toEqual(['m-early', 'm-late'])
    wrapper.unmount()
  })

  it('撤回：确认后调服务端并本地转已撤回；取消不调', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-mine', 'u-me', '我说的话')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<{ id: string; recalled?: boolean }>
      onRecall: (message: { id: string; senderUserId: string; recalled?: boolean }) => Promise<void>
    }
    const mine = { id: 'm-mine', senderUserId: 'u-me' }

    // 取消：不调用
    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await vm.onRecall(mine)
    expect(contentApi.recallDmMessage).not.toHaveBeenCalled()

    // 确认：服务端撤回 + 本地替换为已撤回形态
    contentApi.recallDmMessage.mockResolvedValueOnce(message('m-mine', 'u-me', '', { recalled: true }))
    await vm.onRecall(mine)
    expect(contentApi.recallDmMessage).toHaveBeenCalledWith('m-mine')
    expect(vm.messages[0].recalled).toBe(true)
    wrapper.unmount()
  })

  it('对方名片卡（Threads 会话页口径）：反查会话得昵称/对端 ID、粉丝数 99+ 口径；关注以 setFollow 返回为准', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.listDmConversations.mockResolvedValue({
      items: [{
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
      }],
    })
    // 契约无 total：拉一页 items 计数，满 99 即 "99+"（与 user-profile 同口径）
    contentApi.getUserRelationship.mockResolvedValue({
      targetUserId: 'peer-u-1', following: false, followedBy: true, mutualFollow: false, followersCount: 1066,
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      peerHandle: string
      peerUserId: string
      peerFollowersText: string
      followingPeer: boolean
      toggleFollowPeer: () => Promise<void>
    }
    expect(vm.peerHandle).toBe('yuki_12_13')
    expect(vm.peerUserId).toBe('peer-u-1')
    // 粉丝数走关系聚合端点真实计数；互关文案随 followedBy/mutualFollow 投影
    expect(vm.peerFollowersText).toBe('1066 位粉丝')
    expect(wrapper.text()).toContain('yuki_12_13')
    expect(wrapper.text()).toContain('1066 位粉丝')
    expect(wrapper.text()).toContain('你们没有互相关注')

    await vm.toggleFollowPeer()
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', follow: true })
    expect(vm.followingPeer).toBe(true)
    wrapper.unmount()
  })

  it('实时通道（GET /api/v2/ws/chat）：无令牌兜底轮询；有令牌以子协议握手、推送按 eventId 去重对账、WS 打开暂停轮询、1008 延迟重连', async () => {
    // ── 无令牌：通道 fallback，不发起连接 ──
    const noToken = await mountPage()
    expect((taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length).toBe(0)
    expect((noToken.vm as unknown as { channelState: string }).channelState).toBe('fallback')
    // 未登录：session store 只读判定为未认证（不建立 WS，轮询兜底）
    expect(useSessionStore().authenticated).toBe(false)
    noToken.unmount()

    // ── 有令牌：握手参数 + 推送去重对账 ──
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'peer-1', '推送前消息')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    // 已登录：登录态只读自 session store 为已认证，WS 仍用既有 token 读取完成子协议握手
    expect(useSessionStore().authenticated).toBe(true)
    expect((taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls[0]?.[0]).toMatchObject({
      url: 'ws://localhost:8092/api/v2/ws/chat',
      protocols: ['tok-1'],
    })
    const socket = sockets.created.at(-1)!
    const vm = wrapper.vm as unknown as { channelState: string; pollingActive: boolean }

    socket.handlers.open?.()
    expect(vm.channelState).toBe('open')
    // WS 已接通：15s 轮询必须暂停（旧实现双通道常开，长连正常时仍每 15s 拉 50 条）。
    expect(vm.pollingActive).toBe(false)
    const pagerCallsAfterOpen = (contentApi.dmMessagesPager as ReturnType<typeof vi.fn>).mock.calls.length

    // 同会话新推送 → 触发一次对账（pager 再取一页 merge）
    socket.handlers.message?.({ data: JSON.stringify({ type: 'chat.message', eventId: 'e-1', message: { conversationId: 'c-1' } }) })
    await flushPromises()
    const callsAfterFirst = (contentApi.dmMessagesPager as ReturnType<typeof vi.fn>).mock.calls.length
    expect(callsAfterFirst).toBeGreaterThan(pagerCallsAfterOpen)

    // 同 eventId 重复投递 → 不再对账；异会话帧 → 忽略
    socket.handlers.message?.({ data: JSON.stringify({ type: 'chat.message', eventId: 'e-1', message: { conversationId: 'c-1' } }) })
    await flushPromises()
    expect((contentApi.dmMessagesPager as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsAfterFirst)
    socket.handlers.message?.({ data: JSON.stringify({ type: 'chat.message', eventId: 'e-2', message: { conversationId: 'other' } }) })
    await flushPromises()
    expect((contentApi.dmMessagesPager as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsAfterFirst)

    // 1008 鉴权关闭：轮询兜底恢复；30s 后用新令牌重试长连（旧实现永久不再重连）。
    vi.useFakeTimers()
    try {
      socket.handlers.close?.({ code: 1008 })
      expect(vm.channelState).toBe('fallback')
      expect(vm.pollingActive).toBe(true)
      const callsAtClose = (taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length
      vi.advanceTimersByTime(29_000)
      await flushPromises()
      expect((taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsAtClose)
      vi.advanceTimersByTime(2_000)
      await flushPromises()
      expect((taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length).toBe(callsAtClose + 1)
    } finally {
      vi.useRealTimers()
    }
    wrapper.unmount()

    // ── 非 1008 关闭（网络断）：按退避调度重连，到点二次握手 ──
    vi.useFakeTimers()
    try {
      const reconnect = await mountPage()
      await flushPromises()
      const rSocket = sockets.created.at(-1)!
      const reconnectVm = reconnect.vm as unknown as { channelState: string; pollingActive: boolean }
      const rCalls = (taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length
      rSocket.handlers.close?.({ code: 1006 })
      expect(reconnectVm.channelState).toBe('fallback')
      expect(reconnectVm.pollingActive).toBe(true)
      vi.advanceTimersByTime(2_000) // 退避 = 1s × 2^generation（首次重连为 2s）
      await flushPromises()
      expect((taro.connectSocket as ReturnType<typeof vi.fn>).mock.calls.length).toBe(rCalls + 1)
      reconnect.unmount()
    } finally {
      vi.useRealTimers()
    }
  })

  it('WS 发送（通道开着）：chat.send 帧 + ack 后经对账落消息并清草稿；error 帧映射文案', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'peer-1', '历史')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    const socket = sockets.created.at(-1)!
    socket.handlers.open?.()
    const vm = wrapper.vm as unknown as {
      draft: string
      sendingId: string
      handleSend: () => Promise<void>
      messages: Array<Record<string, unknown>>
    }

    vm.draft = '走通道的消息'
    const sendPromise = vm.handleSend()
    // 帧已发出：chat.send + 会话 + clientMessageId(=sendingId) + body
    expect(sockets.created.at(-1)!.task.send).toHaveBeenCalled()
    const sentFrame = JSON.parse((sockets.created.at(-1)!.task.send as ReturnType<typeof vi.fn>).mock.calls[0][0].data)
    expect(sentFrame.type).toBe('chat.send')
    expect(sentFrame.conversationId).toBe('c-1')
    expect(sentFrame.clientMessageId).toBe(vm.sendingId)
    expect(sentFrame.body).toBe('走通道的消息')

    // ack：经 REST 对账落消息、清草稿、清 sendingId
    socket.handlers.message?.({ data: JSON.stringify({
      type: 'chat.ack', clientMessageId: sentFrame.clientMessageId, messageId: 'm-ws-1',
    }) })
    await sendPromise
    await flushPromises()
    expect(vm.draft).toBe('')
    expect(vm.sendingId).toBe('')
    wrapper.unmount()
  })

  it('WS 发送错误帧：ACCESS_DENIED 映射权限文案，草稿与 sendingId 保留可重试', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    await flushPromises()
    const socket = sockets.created.at(-1)!
    socket.handlers.open?.()
    const vm = wrapper.vm as unknown as {
      draft: string
      sendingId: string
      sendError: string
      handleSend: () => Promise<void>
    }
    vm.draft = '会被拒的消息'
    const sendPromise = vm.handleSend()
    const sentFrame = JSON.parse((sockets.created.at(-1)!.task.send as ReturnType<typeof vi.fn>).mock.calls[0][0].data)
    socket.handlers.message?.({ data: JSON.stringify({
      type: 'chat.error', clientMessageId: sentFrame.clientMessageId,
      code: 'ACCESS_DENIED', message: '对方设置了私信准入范围',
    }) })
    await sendPromise
    expect(vm.sendError).toBe('对方设置了私信权限，无法发送')
    expect(vm.draft).toBe('会被拒的消息')
    expect(vm.sendingId).toBe(sentFrame.clientMessageId)
    // 确定性拒绝不回退 REST
    expect(contentApi.sendDmMessage).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('WS 发送超时无 ack：回退 REST 重发（同一 clientMessageId，跨传输去重）', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.sendDmMessage.mockResolvedValueOnce(message('m-rest', 'u-me', '超时回退'))
    const wrapper = await mountPage()
    await flushPromises()
    const socket = sockets.created.at(-1)!
    socket.handlers.open?.()
    const vm = wrapper.vm as unknown as {
      draft: string
      sendingId: string
      handleSend: () => Promise<void>
    }
    vm.draft = '超时回退的消息'
    const sending = vm.handleSend()
    // 3s ack 超时（真实等待）→ 回退 REST
    await new Promise((resolve) => setTimeout(resolve, 3_400))
    await sending
    await flushPromises()
    expect(contentApi.sendDmMessage).toHaveBeenCalledTimes(1)
    const restBody = contentApi.sendDmMessage.mock.calls[0][1] as { clientMessageId: string }
    const wsFrame = JSON.parse((sockets.created.at(-1)!.task.send as ReturnType<typeof vi.fn>).mock.calls[0][0].data)
    // 同一 clientMessageId：服务端跨传输去重，不会产生第二条消息
    expect(restBody.clientMessageId).toBe(wsFrame.clientMessageId)
    expect(vm.draft).toBe('')
    wrapper.unmount()
  })

  it('⋯ 菜单（Threads 限制/拉黑/举报口径）：拉黑/限制走确认框+状态设置范式；解除立即执行；举报走理由抽屉', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.listDmConversations.mockResolvedValue({
      items: [{
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
      }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      peerBlocked: boolean
      peerRestricted: boolean
      reportSheetOpen: boolean
      menuActions: Array<{ key: string; label: string; danger?: boolean }>
      onMenuSelect: (key: string) => Promise<void>
      toggleBlockPeer: (block: boolean) => Promise<void>
      toggleRestrictPeer: (restrict: boolean) => Promise<void>
      submitReport: (reason: string) => Promise<void>
    }
    expect(vm.peerBlocked).toBe(false)
    expect(vm.menuActions.map((action) => action.key)).toEqual(['profile', 'follow', 'mute', 'readState', 'restrict', 'block', 'report'])

    // 拉黑：确认框取消 → 不写；确认 → setUserBlocked(true) 且状态翻转
    taro.showModal.mockResolvedValueOnce({ confirm: false })
    await vm.toggleBlockPeer(true)
    expect(contentApi.setUserBlocked).not.toHaveBeenCalled()
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.toggleBlockPeer(true)
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', blocked: true })
    expect(vm.peerBlocked).toBe(true)
    expect(vm.menuActions.some((action) => action.key === 'unblock')).toBe(true)

    // 解除拉黑：立即执行（无确认框）
    await vm.toggleBlockPeer(false)
    expect(contentApi.setUserBlocked).toHaveBeenLastCalledWith({ targetUserId: 'peer-u-1', blocked: false })
    expect(vm.peerBlocked).toBe(false)

    // 限制（V68）：确认框取消不写；确认后 setUserRestricted(true) 且菜单翻转为"取消限制"
    expect(vm.menuActions.some((action) => action.key === 'restrict' && action.label === '限制')).toBe(true)
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.toggleRestrictPeer(true)
    expect(contentApi.setUserRestricted).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', restricted: true })
    expect(vm.peerRestricted).toBe(true)
    expect(vm.menuActions.some((action) => action.key === 'restrict' && action.label === '取消限制')).toBe(true)

    // 解除限制：立即执行（无确认框）
    await vm.toggleRestrictPeer(false)
    expect(contentApi.setUserRestricted).toHaveBeenLastCalledWith({ targetUserId: 'peer-u-1', restricted: false })
    expect(vm.peerRestricted).toBe(false)

    // 举报：菜单开理由抽屉；选中理由即提交并回执
    await vm.onMenuSelect('report')
    expect(vm.reportSheetOpen).toBe(true)
    await vm.submitReport('FRAUD')
    expect(contentApi.reportUser).toHaveBeenCalledWith('peer-u-1', { reason: 'FRAUD' })
    wrapper.unmount()
  })

  it('限制/举报失败路径：服务端拒绝如实 toast，状态不翻转、不伪装成功', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.listDmConversations.mockResolvedValue({
      items: [{
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
      }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      peerRestricted: boolean
      toggleRestrictPeer: (restrict: boolean) => Promise<void>
      submitReport: (reason: string) => Promise<void>
    }

    contentApi.setUserRestricted.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 30_001, httpStatus: 403,
      message: '不能限制自己', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.toggleRestrictPeer(true)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能限制自己', icon: 'none' })
    expect(vm.peerRestricted).toBe(false)

    contentApi.reportUser.mockRejectedValueOnce(new V2ApiError({
      code: 'REPORT_FORBIDDEN', number: 30_002, httpStatus: 403,
      message: '不能重复举报', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    await vm.submitReport('FRAUD')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '不能重复举报', icon: 'none' })
    wrapper.unmount()
  })

  it('陌生消息请求门槛（Threads 口径）：pendingRequest 会话按剩余名额折算，3 条用尽锁发送', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.listDmConversations.mockResolvedValue({
      items: [{
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
        pendingRequest: true,
      }],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      messages: Array<Record<string, unknown>>
      draft: string
      sendError: string
      selfUserId: string
      pendingOpener: boolean
      requestRemaining: number
      handleSend: () => Promise<void>
    }
    expect(vm.pendingOpener).toBe(true)
    // 未发消息：剩余 3
    expect(vm.requestRemaining).toBe(3)

    // 我已发 3 条（在架）：剩余 0，发送被守卫拦下
    vm.messages.push(
      message('m-1', 'u-me', '一'),
      message('m-2', 'u-me', '二'),
      message('m-3', 'u-me', '三'),
    )
    expect(vm.requestRemaining).toBe(0)
    vm.draft = '第四条'
    await vm.handleSend()
    expect(contentApi.sendDmMessage).not.toHaveBeenCalled()
    expect(vm.sendError).toBe('已发送 3 条 · 对方接受后才能继续发送')
    wrapper.unmount()
  })
})

describe('v2 私聊会话页 · Threads 对齐补充', () => {
  it('红心快捷发送（IG DM 口径）：未输入时点红心直发 ❤️ 真实消息；有草稿时红心隐藏不抢', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.sendDmMessage.mockResolvedValue(message('m-heart', 'u-me', '❤️'))
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.find('.v2-chat__heart').exists()).toBe(true)

    await wrapper.find('.v2-chat__heart').trigger('tap')
    await flushPromises()
    expect(contentApi.sendDmMessage).toHaveBeenCalledWith(
      'c-1',
      expect.objectContaining({ kind: 'TEXT', body: '❤️' }),
      expect.anything(),
    )
    const vm = wrapper.vm as unknown as { draft: string; messages: Array<Record<string, unknown>> }
    expect(vm.draft).toBe('')
    expect(vm.messages.at(-1)?.body).toBe('❤️')
    wrapper.unmount()

    // 有草稿：红心隐藏，不抢用户输入
    const second = await mountPage()
    await flushPromises()
    const vm2 = second.vm as unknown as { draft: string }
    vm2.draft = '先打几个字'
    await second.vm.$nextTick()
    expect(second.find('.v2-chat__heart').exists()).toBe(false)
    second.unmount()
  })

  it('最新消息气泡挂入场动画标记（仅 newest 一条）', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{
      items: [message('m-1', 'u-peer', '在吗'), message('m-2', 'u-me', '在的')],
      hasMore: false,
    }]))
    const wrapper = await mountPage()
    await flushPromises()
    const rows = wrapper.findAll('.v2-chat__bubble-row')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.classes()).not.toContain('v2-chat__bubble-row--enter')
    expect(rows[1]!.classes()).toContain('v2-chat__bubble-row--enter')
    wrapper.unmount()
  })

  it('搜索高亮先转义正文：对方消息里的标签不会变成 DOM', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [message('m-1', 'u-peer', '在吗')], hasMore: false }]))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      searchKeyword: string
      highlightKeyword: (body: string) => string
    }
    vm.searchKeyword = 'img'
    const html = vm.highlightKeyword('<img src=x onerror="alert(1)"> hello img')
    expect(html).toContain('&lt;')
    expect(html).not.toContain('<img')
    expect(html).toContain('onerror=&quot;alert(1)&quot;')
    expect(html).toContain('<span')
    wrapper.unmount()
  })
})
