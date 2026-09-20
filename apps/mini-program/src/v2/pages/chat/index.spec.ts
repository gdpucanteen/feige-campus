/**
 * V2 私聊会话页用例：加载五态 + 发送幂等（clientMessageId 复用）+ 私信权限错误文案。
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
    navigateTo: vi.fn(),
  },
  identity: { me: vi.fn() },
  contentApi: {
    listDmMessages: vi.fn(),
    sendDmMessage: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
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

function message(id: string, senderUserId: string, body: string): Record<string, unknown> {
  return {
    id,
    conversationId: 'c-1',
    kind: 'TEXT',
    body,
    senderUserId,
    sentAt: '2026-09-19T08:00:00Z',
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
  identity.me.mockResolvedValue({ userId: 'u-me', nickname: '我', role: 'STUDENT', verification: 'VERIFIED', tenantId: 't-1' })
})

describe('v2 私聊会话页', () => {
  it('无会话参数 → empty 态，不请求消息列表', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string }
    expect(vm.state).toBe('empty')
    expect(contentApi.listDmMessages).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('加载失败（网络中断）→ error 态展示网络文案；空会话 → empty 态', async () => {
    contentApi.listDmMessages.mockRejectedValueOnce(new NetworkError('断网'))
    const failed = await mountPage()
    expect((failed.vm as unknown as { state: string }).state).toBe('error')
    expect((failed.vm as unknown as { errorText: string }).errorText).toBe('网络不稳定，请检查网络后重试')
    failed.unmount()

    contentApi.listDmMessages.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
    const emptyChat = await mountPage()
    expect((emptyChat.vm as unknown as { state: string }).state).toBe('empty')
    emptyChat.unmount()
  })

  it('有历史消息 → success 态；发送失败保留 clientMessageId（重试不换 ID，幂等去重）', async () => {
    contentApi.listDmMessages.mockResolvedValue({
      items: [message('m-1', 'u-other', '在吗')],
      nextCursor: null,
      hasMore: false,
    })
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

  it('CONTENT_VISIBILITY_DENIED 发送失败 → 私信权限专属文案', async () => {
    contentApi.listDmMessages.mockResolvedValue({
      items: [message('m-1', 'u-other', '在吗')],
      nextCursor: null,
      hasMore: false,
    })
    contentApi.sendDmMessage.mockRejectedValue(apiError('CONTENT_VISIBILITY_DENIED', '无权限'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { draft: string; sendError: string; handleSend: () => Promise<void> }
    vm.draft = '你好'
    await vm.handleSend()
    await flushPromises()
    expect(vm.sendError).toBe('对方设置了私信权限，无法发送')
    wrapper.unmount()
  })
})
