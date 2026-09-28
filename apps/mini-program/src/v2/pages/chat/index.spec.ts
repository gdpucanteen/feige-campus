/**
 * V2 私聊会话页用例：加载五态 + 发送幂等（clientMessageId 复用）+ 私信准入稳定码
 * + 已读回执（进入会话即上报对端未读）+ 历史分页前插 + 撤回确认流。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, identity, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
  },
  identity: { me: vi.fn() },
  contentApi: {
    dmMessagesPager: vi.fn(),
    markDmMessageRead: vi.fn(),
    recallDmMessage: vi.fn(),
    sendDmMessage: vi.fn(),
  },
}))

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

  it('有历史消息 → success；发送失败保留 clientMessageId（重试不换 ID，幂等去重）', async () => {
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
      sendingId: string
      sendError: string
      handleSend: () => Promise<void>
    }
    expect(vm.state).toBe('success')

    vm.draft = '在的'
    await vm.handleSend()
    await flushPromises()
    // NetworkError 走网络专属文案（优先于页面 fallback），消息草稿/幂等 ID 均保留
    expect(vm.sendError).toBe('网络不稳定，请检查网络后重试')
    const firstClientMessageId = vm.sendingId
    expect(firstClientMessageId).not.toBe('')

    await vm.handleSend()
    await flushPromises()
    const calls = contentApi.sendDmMessage.mock.calls
    expect(calls[0][1].clientMessageId).toBe(firstClientMessageId)
    expect(calls[1][1].clientMessageId).toBe(firstClientMessageId)
    expect(vm.sendingId).toBe('')
    expect(vm.draft).toBe('')
    wrapper.unmount()
  })

  it('ACCESS_DENIED 发送失败（§13.3 私信准入统一码）→ 私信权限专属文案', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      { items: [message('m-1', 'u-other', '在吗')], hasMore: false },
    ]))
    contentApi.sendDmMessage.mockRejectedValue(apiError('ACCESS_DENIED', '对方设置了私信准入范围'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { draft: string; sendError: string; handleSend: () => Promise<void> }
    vm.draft = '你好'
    await vm.handleSend()
    await flushPromises()
    expect(vm.sendError).toBe('对方设置了私信权限，无法发送')
    wrapper.unmount()
  })

  it('已读回执：进入会话即上报对端未读消息；自己的消息与已读消息不触发', async () => {
    contentApi.dmMessagesPager.mockReturnValue(makePager([
      {
        items: [
          message('m-peer-unread', 'u-other', '没读的'),
          message('m-peer-read', 'u-other', '读过的', { readAt: '2026-09-19T08:00:30Z' }),
          message('m-self', 'u-me', '我自己发的'),
        ],
        hasMore: false,
      },
    ]))
    const wrapper = await mountPage()
    await flushPromises()
    const calls = contentApi.markDmMessageRead.mock.calls.map((call) => call[0])
    expect(calls).toEqual(['m-peer-unread'])
    const vm = wrapper.vm as unknown as { messages: Array<{ id: string; readAt?: string }> }
    expect(vm.messages.find((item) => item.id === 'm-peer-unread')?.readAt).toBeDefined()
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
})
