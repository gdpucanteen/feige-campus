/**
 * 审核 SSE 订阅助手：钉住"401 不许静默空转重连"这条纪律。
 *
 * 旧行为的缺陷（真机可见）：令牌过期后 fetch 一直 401，旧实现 catch{} 后按指数退避
 * 永远重连，既不会刷新令牌也不再收到任何推送，控制台侧完全无感——审核提醒静默死亡。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { subscribeReviewNotifications, type ReviewNotificationStatus } from './reviewNotifications'

vi.mock('../api/client', () => ({
  apiClient: { options: { clientVersion: '2.7.1' } },
}))

vi.mock('../api/session', () => ({
  createSessionTokenStore: () => ({ getAccessToken: () => 'tok-1' }),
}))

function flush(times = 3): Promise<void> {
  let chain = Promise.resolve()
  for (let i = 0; i < times; i += 1) chain = chain.then(() => new Promise<void>((resolve) => setTimeout(resolve, 0)))
  return chain
}

function sseResponse(frames: string[]): Response {
  const encoder = new TextEncoder()
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const frame of frames) controller.enqueue(encoder.encode(frame))
      controller.close()
    },
  })
  return new Response(stream, { status: 200, headers: { 'content-type': 'text/event-stream' } })
}

function statusResponse(status: number): Response {
  return new Response('', { status })
}

const fetchMock = vi.fn()

beforeEach(() => {
  vi.resetAllMocks()
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('subscribeReviewNotifications', () => {
  it('握手携带共享客户端版本，通过版本门禁后才能收到审核推送', async () => {
    fetchMock.mockImplementation((_url: string, init: RequestInit) => {
      const headers = new Headers(init.headers)
      if (headers.get('X-Client-Version') !== '2.7.1') return statusResponse(426)
      return sseResponse([
        'event: review-queue\ndata: {"type":"admin.review.queue","tenantId":"101","contentId":"version-gated"}\n\n',
      ])
    })
    const onEvent = vi.fn()
    const sub = subscribeReviewNotifications('http://localhost:8082', onEvent)
    try {
      await flush()
      expect(onEvent).toHaveBeenCalledWith({
        type: 'admin.review.queue', tenantId: '101', contentId: 'version-gated',
      })
      const headers = new Headers(fetchMock.mock.calls[0][1].headers)
      expect(headers.get('Authorization')).toBe('Bearer tok-1')
      expect(headers.get('Accept')).toBe('text/event-stream')
    } finally {
      sub.stop()
    }
  })

  it('SSE 帧解析：合法 review-queue 帧回调 onEvent，状态 open', async () => {
    fetchMock.mockResolvedValueOnce(sseResponse([
      'event: review-queue\ndata: {"type":"admin.review.queue","tenantId":"101","contentId":"c-1"}\n\n',
      'event: review-queue\ndata: not-json\n\n',
      'event: other\ndata: {"type":"admin.review.queue"}\n\n',
    ]))
    const events: Array<{ contentId: string }> = []
    const statuses: ReviewNotificationStatus[] = []
    const sub = subscribeReviewNotifications('http://localhost:8082', (event) => events.push(event), {
      onStatusChange: (status) => statuses.push(status),
    })
    await flush()
    expect(events).toEqual([{ type: 'admin.review.queue', tenantId: '101', contentId: 'c-1' }])
    expect(statuses).toContain('open')
    expect(sub.status()).toBe('reconnecting')
    sub.stop()
  })

  it('401：停止重连、报告 auth-failed，不再按退避空转', async () => {
    fetchMock.mockResolvedValue(statusResponse(401))
    const onAuthError = vi.fn(async () => false)
    const statuses: ReviewNotificationStatus[] = []
    const sub = subscribeReviewNotifications('http://localhost:8082', vi.fn(), {
      onStatusChange: (status) => statuses.push(status),
      onAuthError,
    })
    await flush()
    expect(onAuthError).toHaveBeenCalledTimes(1)
    expect(statuses).toContain('auth-failed')
    expect(sub.status()).toBe('auth-failed')
    // 退避下限 750ms：等一会儿也不许出现第二次握手（旧实现会无限重连）。
    await new Promise((resolve) => setTimeout(resolve, 40))
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('401 且刷新成功（onAuthError→true）：换新令牌自动重连并恢复推送', async () => {
    fetchMock
      .mockResolvedValueOnce(statusResponse(401))
      .mockResolvedValueOnce(sseResponse([
        'event: review-queue\ndata: {"type":"admin.review.queue","tenantId":"101","contentId":"c-2"}\n\n',
      ]))
    const events: Array<{ contentId: string }> = []
    const sub = subscribeReviewNotifications('http://localhost:8082', (event) => events.push(event), {
      onAuthError: async () => true,
    })
    await flush(6)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(events.map((event) => event.contentId)).toContain('c-2')
    sub.stop()
  })

  it('stop() 关闭连接并把状态置为 stopped', async () => {
    fetchMock.mockReturnValue(new Promise<Response>(() => { /* 永不返回：模拟长连 */ }))
    const statuses: ReviewNotificationStatus[] = []
    const sub = subscribeReviewNotifications('http://localhost:8082', vi.fn(), {
      onStatusChange: (status) => statuses.push(status),
    })
    await flush()
    sub.stop()
    expect(sub.status()).toBe('stopped')
    expect(statuses.at(-1)).toBe('stopped')
  })
})
