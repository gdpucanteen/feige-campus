import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import zhCN from '../../../../../../packages/i18n/src/locales/zh-CN/admin.json'
import enUS from '../../../../../../packages/i18n/src/locales/en-US/admin.json'
import jaJP from '../../../../../../packages/i18n/src/locales/ja-JP/admin.json'
import zhTW from '../../../../../../packages/i18n/src/locales/zh-TW/admin.json'

const mockAi = { createAiConversation: vi.fn(), streamAiMessage: vi.fn(), listAiUsage: vi.fn() }
vi.mock('../../api/admin', () => mockAi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

const conversationId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const eventId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  sessionStorage.clear()
  sessionStorage.setItem('v2_access_token', 'ai-test-token')
  mockAi.createAiConversation.mockResolvedValue({ id: conversationId, scene: 'RAG_QA', state: 'ACTIVE', createdAt: '2026-09-26T00:00:00Z' })
  mockAi.streamAiMessage.mockImplementation(async (_id, _body, options) => {
    const events = [{ type: 'ai.chunk', eventId, text: 'answer' }, { type: 'ai.done', eventId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003' }]
    events.forEach(options.onEvent)
    return { events, lastEventId: events[1].eventId }
  })
})

describe('admin AI V2 page', () => {
  it('has every AI workspace label in each supported locale', () => {
    const labels = ['title', 'newConversation', 'empty', 'user', 'assistant', 'stopped', 'streaming',
      'placeholder', 'rag', 'retry', 'stop', 'send', 'capability', 'auth', 'access', 'rate', 'failed', 'network']
    for (const locale of [zhCN, enUS, jaJP, zhTW]) {
      for (const key of labels) expect(locale.admin.v2.ai?.[key], key).toBeTruthy()
    }
  })

  it('shows an AI error event as the terminal result without retrying a completed turn', async () => {
    mockAi.streamAiMessage.mockImplementationOnce(async (_id, _body, options) => {
      const event = { type: 'ai.error', eventId, error: { code: 'CAPABILITY_NOT_CONFIGURED', httpStatus: 503 } }
      options.onEvent(event)
      return { events: [event], lastEventId: eventId }
    })
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    await wrapper.vm.send()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('AI 服务尚未配置')
    expect(wrapper.vm.pending).toBeNull()
    expect(mockAi.streamAiMessage).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('creates a conversation, sends a live message and preserves the conversation for later turns', async () => {
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    await wrapper.vm.send()
    expect(mockAi.createAiConversation).toHaveBeenCalledWith({ scene: 'RAG_QA', contextTargetType: 'NONE' }, { idempotencyKey: expect.any(String) })
    expect(mockAi.streamAiMessage).toHaveBeenCalledWith(conversationId,
      expect.objectContaining({ content: 'question', ragEnabled: true, clientMessageId: expect.stringMatching(/-7[0-9a-f]{3}-[89ab]/) }),
      expect.objectContaining({ idempotencyKey: expect.any(String), onEvent: expect.any(Function), signal: expect.any(AbortSignal) }))
    expect(wrapper.vm.messages.map((row: { text: string }) => row.text)).toEqual(['question', 'answer'])
    expect(wrapper.vm.phase).toBe('done')
    wrapper.vm.draft = 'second question'
    await wrapper.vm.send()
    expect(mockAi.createAiConversation).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('rejects a duplicate submit while a turn is in flight', async () => {
    mockAi.createAiConversation.mockImplementation(() => new Promise(() => undefined))
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    void wrapper.vm.send()
    void wrapper.vm.send()
    expect(mockAi.createAiConversation).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.phase).toBe('streaming')
    wrapper.unmount()
  })

  it('retries the same turn with the same id and key after a network failure', async () => {
    mockAi.streamAiMessage.mockRejectedValueOnce(new TypeError('offline'))
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    await wrapper.vm.send()
    expect(wrapper.vm.phase).toBe('error')
    const original = mockAi.streamAiMessage.mock.calls[0]
    await wrapper.vm.retry()
    const replay = mockAi.streamAiMessage.mock.calls[1]
    expect(replay[1].clientMessageId).toBe(original[1].clientMessageId)
    expect(replay[2].idempotencyKey).toBe(original[2].idempotencyKey)
    expect(wrapper.vm.phase).toBe('done')
    wrapper.unmount()
  })

  it('stops generation and leaves a recoverable turn for refresh', async () => {
    mockAi.streamAiMessage.mockImplementation((_id, _body, options) => new Promise((_resolve, reject) => {
      options.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
    }))
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    const pending = wrapper.vm.send()
    await flushPromises()
    wrapper.vm.stop()
    await pending
    expect(wrapper.vm.phase).toBe('stopped')
    wrapper.unmount()
  })

  it('resumes an unfinished turn after a page refresh without creating another conversation', async () => {
    mockAi.streamAiMessage.mockImplementationOnce((_id, _body, options) => {
      options.onEvent({ type: 'ai.chunk', eventId, text: 'partial' })
      return new Promise((_resolve, reject) => {
        options.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
      })
    })
    const first = await mountPage()
    first.vm.draft = 'question'
    void first.vm.send()
    await flushPromises()
    const original = mockAi.streamAiMessage.mock.calls[0]
    first.unmount()
    const second = await mountPage()
    await flushPromises()
    const replay = mockAi.streamAiMessage.mock.calls[1]
    expect(mockAi.createAiConversation).toHaveBeenCalledTimes(1)
    expect(replay[0]).toBe(conversationId)
    expect(replay[1].clientMessageId).toBe(original[1].clientMessageId)
    expect(replay[2].idempotencyKey).toBe(original[2].idempotencyKey)
    expect(replay[2].lastEventId).toBe(eventId)
    expect(second.vm.phase).toBe('done')
    second.unmount()
  })

  const EXPECTED_ERROR_TEXT: Record<number, string> = {
    401: '登录已失效，请重新登录',
    403: '没有访问 AI 服务的权限',
    429: '请求过于频繁，请稍后重试',
    503: 'AI 服务尚未配置',
  }

  it.each([401, 403, 429, 503])('surfaces HTTP %i without automatic resubmission', async (status) => {
    mockAi.streamAiMessage.mockRejectedValueOnce(new V2ApiError({ code: status === 503 ? 'CAPABILITY_NOT_CONFIGURED' : 'ACCESS_DENIED', number: 1,
      httpStatus: status, message: 'error', traceId: 'trace', retryable: false, envelope: true, details: {} }))
    const wrapper = await mountPage()
    wrapper.vm.draft = 'question'
    await wrapper.vm.send()
    expect(wrapper.vm.phase).toBe('error')
    expect(mockAi.streamAiMessage).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.errorText).toContain(EXPECTED_ERROR_TEXT[status])
    wrapper.unmount()
  })

  it('用量记录：按需首屏 20 条、续页带游标、失败如实上屏', async () => {
    const record = {
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004',
      occurredAt: '2026-11-01T02:00:00Z',
      conversationId,
      scene: 'RAG_QA',
      model: 'doubao-pro',
      inputUnits: 120,
      outputUnits: 40,
      chargedUnits: 12,
      refundedUnits: 0,
      status: 'CHARGED',
    }
    mockAi.listAiUsage
      .mockResolvedValueOnce({ items: [record], nextCursor: 'usage-1', hasMore: true })
      .mockResolvedValueOnce({ items: [{ ...record, id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0005', status: 'REFUNDED' }], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    // 抽屉打开前不得拉取：这是计费事实表，不该在进页面时就产生一次查询。
    expect(mockAi.listAiUsage).not.toHaveBeenCalled()
    await wrapper.vm.openUsage()
    expect(mockAi.listAiUsage).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.vm.usageRows).toHaveLength(1)
    await wrapper.vm.loadMoreUsage()
    expect(mockAi.listAiUsage).toHaveBeenLastCalledWith({ limit: 20, cursor: 'usage-1' })
    expect(wrapper.vm.usageRows).toHaveLength(2)
    expect(wrapper.vm.usageRows[1].status).toBe('REFUNDED')
    wrapper.unmount()

    mockAi.listAiUsage.mockRejectedValueOnce(new Error('账本读取失败'))
    const failed = await mountPage()
    await failed.vm.openUsage()
    expect(failed.vm.usageRows).toHaveLength(0)
    expect(failed.vm.usageError).toContain('账本读取失败')
    failed.unmount()
  })

  it('用量续页失败：表里已有行时 usageError 区块不渲染，必须同时弹 toast 才可见', async () => {
    const record = {
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0004',
      occurredAt: '2026-11-01T02:00:00Z',
      conversationId,
      scene: 'RAG_QA',
      model: 'doubao-pro',
      inputUnits: 120,
      outputUnits: 40,
      chargedUnits: 12,
      refundedUnits: 0,
      status: 'CHARGED',
    }
    mockAi.listAiUsage
      .mockResolvedValueOnce({ items: [record], nextCursor: 'usage-1', hasMore: true })
      .mockRejectedValueOnce(new Error('第二页失败'))
    const wrapper = await mountPage()
    await wrapper.vm.openUsage()
    expect(wrapper.vm.usageRows).toHaveLength(1)
    await wrapper.vm.loadMoreUsage()
    expect(wrapper.vm.usageRows).toHaveLength(1) // 失败页不追加
    expect(wrapper.vm.usageError).toContain('第二页失败')
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('第二页失败'))
    wrapper.unmount()
  })
})
