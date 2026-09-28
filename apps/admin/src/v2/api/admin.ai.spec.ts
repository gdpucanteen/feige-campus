import { afterEach, describe, expect, it, vi } from 'vitest'
import { apiClient, createMemoryTokenStore } from './client'
import {
  aiMessagesRequest,
  parseAiSse,
  streamAiMessage,
} from './admin'

const conversationId = '018f3f31-7b4c-7cc1-9f4f-111111111111'
const clientMessageId = '018f3f31-7b4c-7cc1-9f4f-222222222222'

describe('admin AI V2 SSE', () => {
  afterEach(() => vi.restoreAllMocks())

  it('parses multiline data and preserves event type, id and JSON payload', () => {
    const events = parseAiSse([
      'id: 018f3f31-7b4c-7cc1-9f4f-333333333333',
      'event: ai.chunk',
      'data: {"type":"ai.',
      'data: chunk","text":"hello"}',
      '',
      'event: ai.done',
      'data: {"type":"ai.done","eventId":"018f3f31-7b4c-7cc1-9f4f-444444444444"}',
      '',
    ].join('\n'))

    expect(events).toEqual([
      { type: 'ai.chunk', eventId: '018f3f31-7b4c-7cc1-9f4f-333333333333', text: 'hello' },
      { type: 'ai.done', eventId: '018f3f31-7b4c-7cc1-9f4f-444444444444' },
    ])
  })

  it('builds the V2 request with idempotency and resume headers', () => {
    const request = aiMessagesRequest(conversationId, {
      clientMessageId,
      content: 'hello',
      ragEnabled: true,
    }, {
      idempotencyKey: 'ai-key-12345678',
      lastEventId: '018f3f31-7b4c-7cc1-9f4f-555555555555',
      accessToken: 'access-token',
      clientVersion: '2.3.0',
    })

    expect(request.path).toBe(`/api/v2/ai/conversations/${conversationId}/messages`)
    expect(request.headers).toMatchObject({
      Accept: 'text/event-stream',
      Authorization: 'Bearer access-token',
      'X-Client-Version': '2.3.0',
      'Idempotency-Key': 'ai-key-12345678',
      'Last-Event-ID': '018f3f31-7b4c-7cc1-9f4f-555555555555',
    })
    expect(request.body.clientMessageId).toBe(clientMessageId)
  })

  it('reconnects once with the same idempotency key and last event id', async () => {
    const calls: RequestInit[] = []
    const firstBody = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode('id: 018f3f31-7b4c-7cc1-9f4f-666666666666\nevent: ai.chunk\ndata: {"type":"ai.chunk","eventId":"018f3f31-7b4c-7cc1-9f4f-666666666666","text":"part"}\n\n'))
        setTimeout(() => controller.error(new TypeError('connection reset')), 0)
      },
    })
    const responses = [
      new Response(firstBody, { status: 200 }),
      new Response('event: ai.done\ndata: {"type":"ai.done","eventId":"018f3f31-7b4c-7cc1-9f4f-777777777777"}\n\n', { status: 200 }),
    ]
    vi.stubGlobal('fetch', vi.fn(async (_url: string, init: RequestInit) => {
      calls.push(init)
      return responses[calls.length - 1]
    }))

    const client = apiClient
    const original = client.currentAccessToken()
    const result = await streamAiMessage(conversationId, {
      clientMessageId,
      content: 'hello',
      ragEnabled: true,
    }, { idempotencyKey: 'ai-key-12345678', maxReconnects: 1, accessToken: original ?? 'access-token' })

    expect(result.events.at(-1)?.type).toBe('ai.done')
    expect(calls).toHaveLength(2)
    expect(calls[0].headers).toMatchObject({ 'Idempotency-Key': 'ai-key-12345678' })
    expect(calls[1].headers).toMatchObject({
      'Idempotency-Key': 'ai-key-12345678',
      'Last-Event-ID': '018f3f31-7b4c-7cc1-9f4f-666666666666',
    })
  })

  it('delivers chunks while the stream is open and resumes after premature EOF', async () => {
    const received: string[] = []
    const headers: HeadersInit[] = []
    const responses = [
      new Response('id: event-one\nevent: ai.chunk\ndata: {"type":"ai.chunk","eventId":"event-one","text":"first"}\n\n', { status: 200 }),
      new Response('id: event-two\nevent: ai.done\ndata: {"type":"ai.done","eventId":"event-two"}\n\n', { status: 200 }),
    ]
    vi.stubGlobal('fetch', vi.fn(async (_url: string, init: RequestInit) => {
      headers.push(init.headers!)
      return responses[headers.length - 1]
    }))

    const result = await streamAiMessage(conversationId, { clientMessageId, content: 'hello', ragEnabled: true }, {
      idempotencyKey: 'same-key-12345678',
      onEvent: (event) => received.push(event.type),
    })

    expect(received).toEqual(['ai.chunk', 'ai.done'])
    expect(result.events).toHaveLength(2)
    expect(headers[1]).toMatchObject({ 'Last-Event-ID': 'event-one', 'Idempotency-Key': 'same-key-12345678' })
  })

  it('stops on ai.error without retrying or treating it as a successful answer', async () => {
    const onEvent = vi.fn()
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      'event: ai.error\ndata: {"type":"ai.error","eventId":"event-error","error":{"code":"CAPABILITY_NOT_CONFIGURED","number":1,"httpStatus":503,"message":"unavailable","traceId":"trace","retryable":false}}\n\n',
      { status: 200 },
    )))
    const result = await streamAiMessage(conversationId, { clientMessageId, content: 'hello', ragEnabled: true }, { onEvent })
    expect(result.events.at(-1)?.type).toBe('ai.error')
    expect(onEvent).toHaveBeenCalledTimes(1)
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it('times out a stalled stream without sending a second request', async () => {
    vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => new Promise((_resolve, reject) => {
      init.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
    })))
    await expect(streamAiMessage(conversationId, { clientMessageId, content: 'hello', ragEnabled: true }, {
      timeoutMs: 10,
      maxReconnects: 1,
    })).rejects.toMatchObject({ name: 'TimeoutError' })
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it.each([401, 403, 429, 500, 503])('surfaces HTTP %s without duplicate generation', async (status) => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({ code: status === 429 ? 'RATE_LIMITED' : 'ACCESS_DENIED', number: 1, httpStatus: status, message: 'failed', traceId: 'trace', retryable: status >= 500 || status === 429 }),
      { status, headers: { 'Content-Type': 'application/json' } },
    )))

    await expect(streamAiMessage(conversationId, {
      clientMessageId,
      content: 'hello',
      ragEnabled: true,
    }, { idempotencyKey: 'ai-key-12345678', maxReconnects: 0, accessToken: 'access-token' }))
      .rejects.toMatchObject({ httpStatus: status })
    expect(fetch).toHaveBeenCalledTimes(1)
  })
})
