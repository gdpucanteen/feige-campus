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
import { REPORT_GUARD_STORAGE_KEY } from '../shared/report-guard'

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
      setClipboardData: vi.fn(),
      navigateTo: vi.fn(),
      redirectTo: vi.fn(),
      getWindowInfo: () => ({ windowHeight: 500 }),
      createSelectorQuery: () => {
        const query = {
          select: () => query, selectAll: () => query, fields: () => query,
          boundingClientRect: () => query,
          exec: (cb: (data: unknown[]) => void) => cb([{ top: 0, bottom: 500 }, null,
            ['m-peer-old', 'm-peer-new', 'm-1'].map(id => ({ dataset: { msgId: id }, top: 10, bottom: 40 }))]),
        }
        return query
      },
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
    getDmConversation: vi.fn(),
    getDmMessageContext: vi.fn(),
    dmMessagesPager: vi.fn(),
    searchDmMessages: vi.fn(),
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
    reportDirectMessage: vi.fn(() => Promise.resolve({ reportId: 'r-dm-1', status: 'RECEIVED', createdAt: '2026-09-19T08:00:00Z' })),
    },
  }
})

vi.mock('@tarojs/taro', () => ({
  default: { ...taro, stopPullDownRefresh: vi.fn(() => Promise.resolve()) },
  usePullDownRefresh: vi.fn(),
  // 聊天页 2026-11-29 挂载了 chat-bottom-slot 低代码宿主，LowcodeShell 会注册这两个生命周期。
  // 不补会让整页 mount 时报 “No useDidHide export”，不是产品路径失败。
  useDidShow: vi.fn(),
  useDidHide: vi.fn(),
  usePageScroll: vi.fn(),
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
    global: {
      config: { warnHandler: () => undefined },
      // 本文件测聊天业务状态机；chat-shell/chat-bottom-slot 的低代码取数与渲染由
      // shell-slots.spec 和低代码宿主用例覆盖，避免异步壳把 API mock 抢走。
      stubs: { LowcodeShell: true },
    },
  })
  await flushPromises()
  return wrapper
}

beforeEach(async () => {
  const { stopRealtimeNotifications } = await import('../../services/realtime-notify')
  stopRealtimeNotifications()
  contentApi.getDmConversation.mockResolvedValue({ id: 'c-1', peerUserId: 'peer-u-1', peerHandle: '同学小李',
    pendingRequest: false, requestRole: 'NONE', muted: false })
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1' } } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  identity.me.mockResolvedValue({ userId: 'u-me', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: 't-1' })
  contentApi.markDmMessageRead.mockResolvedValue({ messageId: 'm-x', readAt: '2026-09-19T08:01:00Z' })
})

it('单商品咨询的到期卡片重新核验读权后打开只读摘要', async () => {
  const detail = {
    id: 'c-1', peerUserId: 'peer-u-1', listingId: 'ls-expired',
    listingHistory: { title: '原咨询教材', priceAmountMinor: 2500, currency: 'CNY' },
  }
  contentApi.getDmConversation.mockResolvedValue(detail)
  contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const wrapper = await mountPage()
  const card = wrapper.get('.v2-chat__listing')
  expect(card.text()).toContain('原咨询教材')
  expect(card.text()).toContain('查看历史商品')
  await card.trigger('tap')
  await flushPromises()
  expect(contentApi.getDmConversation).toHaveBeenLastCalledWith('c-1', { skipCache: true })
  expect(taro.showModal).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
    title: '原咨询教材', content: expect.stringContaining('¥25'), showCancel: false,
  }))
  expect(taro.navigateTo).not.toHaveBeenCalled()

  contentApi.getDmConversation.mockResolvedValueOnce({
    ...detail, listingHistory: undefined, historyRestriction: { action: 'secondhand.dm.history' },
  })
  await card.trigger('tap')
  await flushPromises()
  expect(taro.showModal).toHaveBeenCalledTimes(1)
  expect(wrapper.find('.v2-chat__listing').exists()).toBe(false)
  wrapper.unmount()
})

it('咨询页面停留期间商品到期，点击时用新摘要替代购买跳转', async () => {
  const detail = { id: 'c-1', peerUserId: 'peer-u-1', listingId: 'ls-live', historyRestriction: {} }
  contentApi.getDmConversation.mockResolvedValueOnce(detail).mockResolvedValueOnce({
    ...detail, listingHistory: { title: '刚到期的教材', priceAmountMinor: 1500, currency: 'CNY' },
  })
  contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
  const wrapper = await mountPage()
  expect(wrapper.get('.v2-chat__listing').text()).toContain('去购买')
  await wrapper.get('.v2-chat__listing').trigger('tap')
  await flushPromises()
  expect(taro.showModal).toHaveBeenCalledWith(expect.objectContaining({ title: '刚到期的教材' }))
  expect(wrapper.get('.v2-chat__listing').text()).toContain('查看历史商品')
  expect(taro.navigateTo).not.toHaveBeenCalled()
  wrapper.unmount()
})

describe('v2 私聊会话页', () => {
  it('应用通知已连接时进入聊天复用同一 socket', async () => {
    const realtime = await import('../../services/realtime-notify')
    taro.getStorageSync.mockImplementation((key: string) => key.includes('access') ? 'test-token' : '')
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    realtime.startRealtimeNotifications()
    const page = await mountPage()
    expect(taro.connectSocket).toHaveBeenCalledTimes(1)
    page.unmount()
    expect(sockets.created.at(-1)!.task.close).not.toHaveBeenCalled()
    realtime.stopRealtimeNotifications()
  })

  it('隐藏和第51位的会话直接从详情加载对端与额度', async () => {
    contentApi.getDmConversation.mockResolvedValueOnce({ id: 'c-1', peerUserId: 'deep-peer', peerHandle: '深链',
      pendingRequest: true, requestRole: 'OPENER', requestRemaining: 1 })
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { peerUserId: string; requestRemaining: number }
    expect(vm.peerUserId).toBe('deep-peer')
    expect(vm.requestRemaining).toBe(1)
    expect(contentApi.listDmConversations).not.toHaveBeenCalled()
    wrapper.unmount()
  })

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

  it('长按对方私信可举报具体消息，提交时使用消息 ID 而非用户 ID', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-report-1', 'u-other', '骚扰消息')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<Record<string, unknown>>
      messageSheetActions: Array<{ key: string }>
      reportSheetOpen: boolean
      onMessageLongPress: (message: Record<string, unknown>) => void
      onMessageSheetSelect: (key: string) => Promise<void>
      submitReport: (reason: string) => Promise<void>
    }
    vm.onMessageLongPress(vm.messages[0]!)
    expect(vm.messageSheetActions.map(action => action.key)).toContain('reportMessage')
    expect(vm.messageSheetActions.map(action => action.key)).not.toContain('tradeSupport')
    await vm.onMessageSheetSelect('reportMessage')
    expect(vm.reportSheetOpen).toBe(true)
    await vm.submitReport('HARASSMENT')
    expect(contentApi.reportDirectMessage).toHaveBeenCalledWith('m-report-1', { reason: 'HARASSMENT' },
      expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(contentApi.reportUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('商品咨询中的骚扰消息可联系二手客服，跳转只带后端确认的商品来源', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1', listingId: 'different-listing' } } })
    const detail = { id: 'c-1', peerUserId: 'u-other', listingId: 'listing-for-chat' }
    contentApi.getDmConversation.mockResolvedValue(detail)
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('message-private', 'u-other', '私密消息正文')], hasMore: false },
    ]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<Record<string, unknown>>
      messageSheetActions: Array<{ key: string }>
      onMessageLongPress: (message: Record<string, unknown>) => void
      onMessageSheetSelect: (key: string) => Promise<void>
    }
    vm.onMessageLongPress(vm.messages[0]!)
    expect(vm.messageSheetActions.map(action => action.key)).toEqual(expect.arrayContaining(['reportMessage', 'tradeSupport']))
    await vm.onMessageSheetSelect('tradeSupport')
    expect(taro.navigateTo).toHaveBeenCalledWith({
      url: '/v2/pages/feedback/index?sourceType=SECONDHAND_LISTING&sourceId=listing-for-chat&category=ABUSE&__lc=native',
    })
    expect(contentApi.reportDirectMessage).not.toHaveBeenCalled()
    contentApi.getDmConversation.mockResolvedValueOnce({ ...detail, historyRestriction: { action: 'secondhand.dm.history' } })
    await vm.onMessageSheetSelect('tradeSupport')
    expect(taro.navigateTo).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('带引用的消息失败重试：占位保留 replyToMessageId，重发体回填引用不丢上下文（LD-06）', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-quote-1', 'u-other', '被引用的原消息')], hasMore: false },
    ]))
    contentApi.sendDmMessage
      .mockRejectedValueOnce(new NetworkError('弱网'))
      .mockResolvedValueOnce(message('m-quote-2', 'u-me', '回复你', { replyToMessageId: 'm-quote-1' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      messages: Array<Record<string, unknown>>
      draft: string
      replyTarget: Record<string, unknown> | null
      onMessageLongPress: (m: Record<string, unknown>) => void
      onMessageSheetSelect: (k: string) => Promise<void>
      handleSend: () => Promise<void>
      retryFailed: (t: Record<string, unknown>) => Promise<void>
    }
    vm.onMessageLongPress(vm.messages[0])
    await vm.onMessageSheetSelect('quote')
    expect(vm.replyTarget?.id).toBe('m-quote-1')

    vm.draft = '回复你'
    await vm.handleSend()
    await flushPromises()
    const failedRow = vm.messages.find((item) => item.failed)
    expect(failedRow).toBeDefined()
    expect(failedRow!.replyToMessageId).toBe('m-quote-1')

    await vm.retryFailed(failedRow!)
    await flushPromises()
    const calls = contentApi.sendDmMessage.mock.calls
    expect(calls[1][1].replyToMessageId).toBe('m-quote-1')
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

  it('商品咨询催问限频时保留草稿及发送键，并显示可重试时间', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.sendDmMessage
      .mockRejectedValueOnce(new V2ApiError({
        code: 'RATE_LIMITED', number: 70_001, httpStatus: 429, message: '商品咨询发送过快',
        traceId: 'trace-chat-cooldown', retryable: true, envelope: true,
        details: { scope: 'secondhand.consultation.follow_up', retryAfterSeconds: 35 },
      }))
      .mockResolvedValueOnce(message('m-cooldown', 'u-me', '还有这本书吗？'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      draft: string; sendError: string; messages: Array<{ id: string; failed?: boolean }>;
      handleSend: () => Promise<void>;
    }
    vm.draft = '还有这本书吗？'
    await vm.handleSend()
    expect(vm.draft).toBe('还有这本书吗？')
    expect(vm.sendError).toContain('35')
    expect(vm.messages.some((item) => item.failed)).toBe(false)

    await vm.handleSend()
    expect(vm.draft).toBe('')
    expect(vm.messages.map((item) => item.id)).toContain('m-cooldown')
    expect(contentApi.sendDmMessage.mock.calls[0][1].clientMessageId)
      .toBe(contentApi.sendDmMessage.mock.calls[1][1].clientMessageId)
    wrapper.unmount()
  })

  it('达到商品首联日上限时保留输入并提示次日可继续', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.sendDmMessage.mockRejectedValueOnce(new V2ApiError({
      code: 'RATE_LIMITED', number: 70_001, httpStatus: 429, message: '超出首联上限',
      traceId: 'trace-chat-first-contact', retryable: true, envelope: true,
      details: { scope: 'secondhand.consultation.first_contact', retryAfterSeconds: 4300 },
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { draft: string; sendError: string; handleSend: () => Promise<void> }
    vm.draft = '请问还能自提吗？'
    await vm.handleSend()
    expect(vm.draft).toBe('请问还能自提吗？')
    expect(vm.sendError).toBe('今天发起新商品咨询的次数已达上限，明天可继续')
    wrapper.unmount()
  })

  it.each(['SCHOOL_ACTION_DENIED', 'CONTACT_UNAVAILABLE'])('%s 拒发保留草稿与原历史', async code => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [message('m-1', 'u-other', '原有消息')], hasMore: false }]))
    contentApi.sendDmMessage.mockRejectedValue(apiError(code, '暂时无法发送'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { draft: string; messages: Array<{ id: string; failed?: boolean }>;
      handleSend: () => Promise<void> }
    vm.draft = '保留这段输入'
    await vm.handleSend()
    expect(vm.draft).toBe('保留这段输入')
    expect(vm.messages.map(row => row.id)).toEqual(['m-1'])
    expect(wrapper.text()).toContain('帮助与客服')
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
          message('out-of-view', 'u-other', '屏幕以外', { sentAt: '2026-09-20T00:00:00Z' }),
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
    expect(contentApi.createDmConversation).toHaveBeenCalledWith({ peerUserId: 'peer-u-1', source: 'PROFILE' }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(taro.redirectTo).toHaveBeenCalledWith({ url: '/v2/pages/chat/index?id=c-new' })
    expect(contentApi.dmMessagesPager).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('商品上下文：入口带 listingId/listingTitle → 顶部钉住商品条，点击回商品页', async () => {
    contentApi.getDmConversation.mockResolvedValue({ id: 'c-1', peerUserId: 'peer', listingId: 'l-9' })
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
    await flushPromises()
    expect(contentApi.getDmConversation).toHaveBeenLastCalledWith('c-1', { skipCache: true })
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/secondhand-order/index?listingId=l-9' })
    wrapper.unmount()
  })

  it('旧混合会话展示历史不可拆分提示，不伪造商品上下文', async () => {
    contentApi.getDmConversation.mockResolvedValueOnce({
      id: 'c-legacy', peerUserId: 'peer', legacyMixedContext: true,
    })
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-legacy' } } })
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))

    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('这是旧版共用聊天')
    expect(wrapper.find('.v2-chat__listing').exists()).toBe(false)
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
    expect(contentApi.recallDmMessage).toHaveBeenCalledWith('m-mine', expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.messages[0].recalled).toBe(true)
    wrapper.unmount()
  })

  it('对方名片卡（Threads 会话页口径）：反查会话得昵称/对端 ID、粉丝数 99+ 口径；关注以 setFollow 返回为准', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getDmConversation.mockResolvedValue({
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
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
    expect(contentApi.setFollow).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', follow: true }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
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
      rSocket.handlers.open?.()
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

  it('订单聊天发送：WS 消息帧携带订单 ID', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'v2_access_token' ? 'tok-1' : ''))
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1', orderId: 'so-7' } } })
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    await flushPromises()
    const socket = sockets.created.at(-1)!
    socket.handlers.open?.()
    const vm = wrapper.vm as unknown as { draft: string; handleSend: () => Promise<void>; sendingId: string }
    vm.draft = '这笔订单在哪里交接？'
    const pending = vm.handleSend()
    const sentFrame = JSON.parse((socket.task.send as ReturnType<typeof vi.fn>).mock.calls[0][0].data)
    expect(sentFrame.orderId).toBe('so-7')
    socket.handlers.message?.({ data: JSON.stringify({ type: 'chat.ack',
      clientMessageId: sentFrame.clientMessageId, messageId: 'm-order-ws' }) })
    await pending
    await flushPromises()
    wrapper.unmount()
  })

  it('订单聊天 REST 回退：请求体保留订单 ID', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { id: 'c-1', orderId: 'so-7' } } })
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.sendDmMessage.mockResolvedValueOnce(message('m-order-rest', 'u-me', '这笔订单在哪里交接？'))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { draft: string; handleSend: () => Promise<void> }
    vm.draft = '这笔订单在哪里交接？'
    await vm.handleSend()
    await flushPromises()
    expect(contentApi.sendDmMessage).toHaveBeenCalledWith('c-1', expect.objectContaining({ orderId: 'so-7' }),
      expect.anything())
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
    contentApi.getDmConversation.mockResolvedValue({
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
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
    expect(contentApi.setUserBlocked).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', blocked: true }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.peerBlocked).toBe(true)
    expect(vm.menuActions.some((action) => action.key === 'unblock')).toBe(true)

    // 解除拉黑：立即执行（无确认框）
    await vm.toggleBlockPeer(false)
    expect(contentApi.setUserBlocked).toHaveBeenLastCalledWith({ targetUserId: 'peer-u-1', blocked: false }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.peerBlocked).toBe(false)

    // 限制（V68）：确认框取消不写；确认后 setUserRestricted(true) 且菜单翻转为"取消限制"
    expect(vm.menuActions.some((action) => action.key === 'restrict' && action.label === '限制')).toBe(true)
    taro.showModal.mockResolvedValueOnce({ confirm: true })
    await vm.toggleRestrictPeer(true)
    expect(contentApi.setUserRestricted).toHaveBeenCalledWith({ targetUserId: 'peer-u-1', restricted: true }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.peerRestricted).toBe(true)
    expect(vm.menuActions.some((action) => action.key === 'restrict' && action.label === '取消限制')).toBe(true)

    // 解除限制：立即执行（无确认框）
    await vm.toggleRestrictPeer(false)
    expect(contentApi.setUserRestricted).toHaveBeenLastCalledWith({ targetUserId: 'peer-u-1', restricted: false }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.peerRestricted).toBe(false)

    // 举报：菜单开理由抽屉；选中理由即提交并回执
    await vm.onMenuSelect('report')
    expect(vm.reportSheetOpen).toBe(true)
    await vm.submitReport('FRAUD')
    expect(contentApi.reportUser).toHaveBeenCalledWith('peer-u-1', { reason: 'FRAUD' }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    wrapper.unmount()
  })

  it('限制/举报失败路径：服务端拒绝如实 toast，状态不翻转、不伪装成功', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getDmConversation.mockResolvedValue({
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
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

  it('举报冷却窗内：打开举报向导先提示，不开抽屉、不发举报（LD-07，与其余三入口同口径）', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getDmConversation.mockResolvedValue({ id: 'c-1', peerUserId: 'peer-u-1', peerHandle: 'yuki_12_13', lastMessageAt: '2026-09-19T08:00:00Z', unreadCount: 0 })
    taro.getStorageSync.mockImplementation((key: string) => (key === REPORT_GUARD_STORAGE_KEY ? Date.now() : ''))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { reportSheetOpen: boolean; onMenuSelect: (key: string) => Promise<void> }
    await vm.onMenuSelect('report')
    expect(vm.reportSheetOpen).toBe(false)
    expect(contentApi.reportUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('陌生消息请求门槛（Threads 口径）：pendingRequest 会话按剩余名额折算，3 条用尽锁发送', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.getDmConversation.mockResolvedValue({
        id: 'c-1',
        peerUserId: 'peer-u-1',
        peerHandle: 'yuki_12_13',
        lastMessageAt: '2026-09-19T08:00:00Z',
        unreadCount: 0,
        pendingRequest: true, requestRole: 'OPENER', requestRemaining: 3,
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
    contentApi.getDmConversation.mockResolvedValue({ id: 'c-1', peerUserId: 'peer-u-1', pendingRequest: true,
      requestRole: 'OPENER', requestRemaining: 0 })
    await (vm as unknown as { load: () => Promise<void> }).load()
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

  it('搜索代次守卫：旧关键词慢回包不得覆盖新关键词结果', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    let resolveOld: (value: unknown) => void = () => undefined
    contentApi.searchDmMessages.mockImplementation((_id: string, { keyword }: { keyword: string }) => {
      if (keyword === 'old') return new Promise((resolve) => { resolveOld = resolve })
      return Promise.resolve({ items: [message('m-new', 'u-peer', '新词命中')], hasMore: false })
    })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      searchKeyword: string
      searchResults: Array<{ id: string }>
      runSearch: () => Promise<void>
    }

    vm.searchKeyword = 'old'
    const oldRun = vm.runSearch()
    await flushPromises()
    expect(contentApi.searchDmMessages).toHaveBeenCalledWith('c-1', { keyword: 'old', limit: 30 })

    vm.searchKeyword = 'new'
    await vm.runSearch()
    await flushPromises()
    expect(vm.searchResults.map((row) => row.id)).toEqual(['m-new'])

    resolveOld({ items: [message('m-old', 'u-peer', '旧词残留')], hasMore: false })
    await oldRun
    await flushPromises()
    // 过期代次的旧回包被丢弃，面板仍是新词结果
    expect(vm.searchResults.map((row) => row.id)).toEqual(['m-new'])
    wrapper.unmount()
  })

  it('搜索预算未找到结果但仍有更早历史时显示继续扫描入口', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    contentApi.searchDmMessages
      .mockResolvedValueOnce({ items: [], hasMore: true, nextCursor: 'older-cursor' })
      .mockResolvedValueOnce({ items: [message('m-old', 'u-peer', '更早命中')], hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { searchOpen: boolean; searchKeyword: string; searchResults: Array<{ id: string }>; runSearch: (more?: boolean) => Promise<void> }
    vm.searchOpen = true
    vm.searchKeyword = '更早'
    await vm.runSearch()
    await flushPromises()

    expect(wrapper.find('.v2-chat__search-status').text()).toContain('仍有更早的聊天记录待扫描')
    const more = wrapper.find('.v2-chat__search-status button')
    expect(more.exists()).toBe(true)
    await more.trigger('tap')
    await flushPromises()
    expect(contentApi.searchDmMessages).toHaveBeenLastCalledWith('c-1', {
      keyword: '更早', limit: 30, cursor: 'older-cursor',
    })
    expect(vm.searchResults.map((row) => row.id)).toEqual(['m-old'])
    wrapper.unmount()
  })

  it('首屏 load 代次守卫：并发两次装载，旧会话慢回包不得覆盖新消息流', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      messages: Array<{ id: string }>
      load: () => Promise<void>
    }
    let resolveOld: (value: unknown) => void = () => undefined
    const oldNext = vi.fn(() => new Promise((resolve) => { resolveOld = resolve }))
    const newNext = vi.fn(() => Promise.resolve({ items: [message('m-new', 'u-peer', '新会话消息')], hasMore: false }))
    contentApi.dmMessagesPager
      .mockReturnValueOnce({ next: oldNext })
      .mockReturnValueOnce({ next: newNext })

    const oldRun = vm.load()
    await flushPromises()
    await vm.load()
    await flushPromises()
    expect(vm.messages.map((row) => row.id)).toEqual(['m-new'])

    resolveOld({ items: [message('m-old', 'u-peer', '旧会话残留')], hasMore: false })
    await oldRun
    await flushPromises()
    expect(vm.messages.map((row) => row.id)).toEqual(['m-new'])
    wrapper.unmount()
  })

  it('卸载时清理在途搜索防抖定时器：卸载后快进超时不再触发消息搜索', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { searchKeyword: string; scheduleSearch: () => void }
    vi.useFakeTimers()
    try {
      vm.searchKeyword = '在途关键词'
      vm.scheduleSearch()
      expect(contentApi.searchDmMessages).not.toHaveBeenCalled()
      wrapper.unmount()
      vi.advanceTimersByTime(400)
    } finally {
      vi.useRealTimers()
    }
    await flushPromises()
    expect(contentApi.searchDmMessages).not.toHaveBeenCalled()
  })
})

describe('消息复制（J-9：统一剪贴板出口）', () => {
  it('复制正文走 copyTextWithToast：成功弹"已复制"，失败给可执行指引而不是只有"复制失败"', async () => {
    contentApi.dmMessagesPager.mockReturnValueOnce(makePager([{ items: [], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { copyMessage: (message: { body?: string | null }) => Promise<void> }

    taro.setClipboardData.mockResolvedValue(undefined)
    await vm.copyMessage({ body: '周五晚上七点老地方' })
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: '周五晚上七点老地方' })
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '已复制' }))

    // 失败：非安全上下文/被拒绝都必须说下一步怎么做（长按选择），不再是一句无从下手的"复制失败"
    taro.setClipboardData.mockRejectedValueOnce(new Error('clipboard blocked'))
    await vm.copyMessage({ body: '第二条' })
    expect(taro.showToast).toHaveBeenLastCalledWith(expect.objectContaining({ title: expect.stringContaining('长按') }))
    wrapper.unmount()
  })
})


describe('评审回归：会话历史与实时写入隔离', () => {
  it('普通历史分页读权被拒后清掉已显示的正文和名片', async () => {
    const next = vi.fn().mockResolvedValueOnce({ items: [message('old', 'peer', '私信原文')], hasMore: true })
      .mockRejectedValueOnce(apiError('STUDENT_VERIFICATION_REQUIRED', '认证已到期'))
    contentApi.dmMessagesPager.mockReturnValue({ next })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { loadEarlier(): Promise<void>; state: string; messages: unknown[]; peerHandle: string }
    await vm.loadEarlier()
    expect(vm.state).toBe('error')
    expect(vm.messages).toEqual([])
    expect(vm.peerHandle).toBe('')
    wrapper.unmount()
  })
  it('上翻后收到撤回帧按消息 ID 抹掉旧正文', async () => {
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? 'token' : '')
    contentApi.dmMessagesPager.mockReturnValue(makePager([{ items: [message('old', 'peer', '应清除')], hasMore: false }]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { loadEarlier(): Promise<void>; messages: Array<{id: string; body?: string; recalled?: boolean}> }
    await vm.loadEarlier()
    sockets.created.at(-1)!.handlers.message({data: JSON.stringify({type: 'chat.message', eventId: 'recall:old',
      message: {conversationId: 'c-1', messageId: 'old', kind: 'TEXT'}})})
    await flushPromises()
    expect(vm.messages.find(row => row.id === 'old')).toMatchObject({ recalled: true })
    expect(wrapper.text()).not.toContain('应清除')
    wrapper.unmount()
  })
  it('搜寻浮层打开期间即使视口有气泡也不发送已读', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-chat__icon-btn')[0].trigger('tap')
    const vm = wrapper.vm as unknown as { messages: unknown[]; markPeerMessagesRead(): Promise<void> }
    vm.messages = [message('m-peer-new', 'peer', '遮罩后的消息')]
    contentApi.markDmMessageRead.mockClear()
    await vm.markPeerMessagesRead()
    expect(contentApi.markDmMessageRead).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('对端首次回复后原地同步服务端额度并保留草稿', async () => {
    contentApi.getDmConversation.mockResolvedValueOnce({id:'c-1', peerUserId:'peer', requestRole:'OPENER', requestRemaining:0, availableActions:[]})
    contentApi.dmMessagesPager.mockReturnValueOnce(makePager([{items:[], hasMore:false}]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { draft:string; pendingOpener:boolean; refreshLatest():Promise<void> }
    vm.draft = '尚未发送'
    contentApi.getDmConversation.mockResolvedValue({id:'c-1', peerUserId:'peer', requestRole:'NONE', availableActions:['send']})
    contentApi.dmMessagesPager.mockReturnValueOnce(makePager([{items:[message('peer-first','peer','已接受')],hasMore:false}]))
    await vm.refreshLatest()
    expect(vm.pendingOpener).toBe(false)
    expect(vm.draft).toBe('尚未发送')
    wrapper.unmount()
  })
  it('限制操作等待最终发送时，离开原页面使在途写入失效', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {toggleRestrictPeer(value:boolean):Promise<void>}
    let send: (() => void) | undefined
    let committed = false
    contentApi.setUserRestricted.mockImplementationOnce((...args: unknown[]) => new Promise(resolve => {
      send = () => {
        try {
          ;(args[1] as { assertCurrent?: () => void } | undefined)?.assertCurrent?.()
          committed = true
        } catch { /* identity changed before transport */ }
        resolve({ targetUserId: 'peer', restricted: true })
      }
    }))
    const action = vm.toggleRestrictPeer(false)
    await flushPromises()
    wrapper.unmount()
    send!()
    await action
    expect(committed).toBe(false)
  })
})

describe('复审回归：首次从 HTTP 或 WS 得知撤权与撤回', () => {
  it('WS chat.error 认证撤权立即清掉现有会话，保留普通拒发既有语义', async () => {
    taro.getStorageSync.mockImplementation((key: string) => key === 'v2_access_token' ? 'token' : '')
    contentApi.dmMessagesPager.mockReturnValue(makePager([{items:[message('old','peer','失效前可见')],hasMore:false}]))
    const wrapper = await mountPage()
    const socket = sockets.created.at(-1)!
    socket.handlers.open?.()
    const vm = wrapper.vm as unknown as {draft:string; state:string; messages:unknown[]; handleSend():Promise<void>}
    vm.draft = '新消息'
    const done = vm.handleSend()
    const sent = JSON.parse((socket.task.send as ReturnType<typeof vi.fn>).mock.calls.at(-1)![0].data)
    socket.handlers.message?.({data:JSON.stringify({type:'chat.error', clientMessageId:sent.clientMessageId,
      code:'STUDENT_VERIFICATION_REQUIRED',message:'当前无法查看此会话'})})
    await done
    expect(vm.messages).toEqual([])
    expect(vm.state).toBe('error')
    expect(wrapper.text()).not.toContain('失效前可见')
    wrapper.unmount()
  })
  it('HTTP 搜索先发现撤回，已显示的旧消息副本立即抹掉正文', async () => {
    const row = message('http-search-recalled', 'peer', '撤回前正文')
    contentApi.dmMessagesPager.mockReturnValue(makePager([{items:[row],hasMore:false}]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {messages:Array<{id:string; body?:string; recalled?:boolean}>; searchKeyword:string; runSearch():Promise<void>}
    contentApi.searchDmMessages.mockResolvedValueOnce({items:[{ ...row, recalled:true }], hasMore:false})
    vm.searchKeyword = '撤回'
    await vm.runSearch()
    expect(vm.messages[0]).toMatchObject({id:'http-search-recalled',recalled:true})
    expect(vm.messages[0].body).not.toBe('撤回前正文')
    wrapper.unmount()
  })
})

it('末页在搜索打开后返回，立即撤回原文，退出后继续对账且失败游标可恢复', async () => {
  const old = message('old', 'peer', '旧正文')
  contentApi.dmMessagesPager.mockReturnValueOnce(makePager([{ items: [old], hasMore: false }]))
  const wrapper = await mountPage()
  const vm = wrapper.vm as unknown as { messages:Array<{id:string; body?:string; recalled?:boolean}>; refreshLatest():Promise<void> }
  type Page = {items:Array<Record<string, unknown>>; hasMore:boolean; nextCursor?:string}
  let finish!: (page: Page) => void
  const inflight = vi.fn().mockImplementationOnce(() => new Promise<Page>(resolve => { finish = resolve })).mockResolvedValue(null)
  contentApi.dmMessagesPager.mockReturnValueOnce({next:inflight})
  const syncing = vm.refreshLatest()
  await wrapper.find('.v2-chat__icon-btn').trigger('tap')
  finish({items:[{...old, recalled:true}, message('late','peer','新消息')], hasMore:false})
  await syncing
  expect(vm.messages.find(row=>row.id === 'old')).toMatchObject({recalled:true})
  expect(vm.messages.some(row=>row.id === 'late')).toBe(false)
  await wrapper.find('.v2-chat__search-cancel').trigger('tap')
  await flushPromises()
  expect(vm.messages.map(m=>m.id)).toContain('late')
  expect(inflight).toHaveBeenCalledTimes(1)
  const resumed = vi.fn()
    .mockResolvedValueOnce({items:[message('latest','peer','末端')], hasMore:true, nextCursor:'more'})
    .mockRejectedValueOnce(new Error('断网'))
    .mockResolvedValueOnce({items:[message('bridge','peer','中间'),old], hasMore:false})
  contentApi.dmMessagesPager.mockReturnValueOnce({next:resumed})
  await vm.refreshLatest()
  await vm.refreshLatest()
  expect(resumed).toHaveBeenCalledTimes(3)
  expect(vm.messages.map(m=>m.id)).toEqual(expect.arrayContaining(['old','late','bridge','latest']))
  expect(vm.messages.find(m=>m.id==='old')?.body).not.toBe('旧正文')
  wrapper.unmount()
})
