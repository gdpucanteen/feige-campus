/**
 * 人工审核队列推送（V82）：管理端控制台的 SSE 订阅助手。
 *
 * 服务端：GET /api/v2/admin/review-notifications/stream（text/event-stream）。
 * 为什么不用浏览器原生 EventSource：它带不了 Authorization 头，而这条路由要求管理员令牌——
 * 因此用 fetch + ReadableStream 手解 SSE 帧（event/data 两行 + 空行分帧）。
 *
 * 事件负载：{"type":"admin.review.queue","tenantId":"101","contentId":"..."}
 * （tenantId 按契约 TenantId 以十进制字符串传输——number 在 2^53 以上会静默失真）
 * 语义：一条内容进入人工审核。收到后调用方应弹提醒并刷新待办队列。
 *
 * 鉴权失败（HTTP 401）**不是普通断线**：拿过期令牌无限重连只会把订阅变成静默死信。
 * 这里停下重连、把状态置为 auth-failed，并按调用方给的 onAuthError 回调去刷新/重登；
 * 回调返回 true（会话已恢复）才用新令牌重连，返回 false/不返回则保持 auth-failed 等人工处理。
 *
 * 断线指数退避重连（1s 起、封顶 30s、带 ±25% 抖动）；stop() 关闭连接并停止重连。
 * 单副本 fan-out：多副本部署时只有连到发布副本的控制台能收到——staging 单副本可接受，
 * 多副本部署需换成经 Redis 扇出（与服务端注释一致）。
 */
import { apiClient } from '../api/client'
import { createSessionTokenStore } from '../api/session'

const STREAM_PATH = '/api/v2/admin/review-notifications/stream'
const RECONNECT_BASE_MS = 1_000
const RECONNECT_MAX_MS = 30_000
const JITTER_RATIO = 0.25

export interface ReviewQueueEvent {
  type: 'admin.review.queue'
  tenantId: string
  contentId: string
}

/** 订阅连接状态：调用方据此在界面上如实展示"推送是否还活着"。 */
export type ReviewNotificationStatus = 'connecting' | 'open' | 'reconnecting' | 'auth-failed' | 'stopped'

export interface ReviewNotificationHandlers {
  onEvent: (event: ReviewQueueEvent) => void
  /** 每次状态迁移都会回调一次（初值为 connecting）；用于 UI 角标/告警。 */
  onStatusChange?: (status: ReviewNotificationStatus) => void
  /**
   * 401 时的恢复钩子：调用方应触发令牌刷新/重登流程并返回是否已恢复。
   * 返回 true → 用新令牌自动重连；false/undefined → 停在 auth-failed，不再空转重连。
   */
  onAuthError?: () => Promise<boolean> | boolean | void
}

export interface ReviewNotificationSubscription {
  stop: () => void
  status: () => ReviewNotificationStatus
}

export function subscribeReviewNotifications(
  baseUrl: string,
  onEvent: (event: ReviewQueueEvent) => void,
  handlers: Omit<ReviewNotificationHandlers, 'onEvent'> = {},
): ReviewNotificationSubscription {
  const tokens = createSessionTokenStore()
  let stopped = false
  let attempt = 0
  let state: ReviewNotificationStatus = 'connecting'
  // 多消费者共享同一份令牌存储：每次（重）连读最新 access token，过期由 401 走 onAuthError。
  let controller: AbortController | null = null

  function setState(next: ReviewNotificationStatus): void {
    if (state === next) return
    state = next
    handlers.onStatusChange?.(next)
  }

  /** 断线退避（±25% 抖动，避免同一断网窗口的多控制台同时重连）。 */
  function reconnectDelay(count: number): number {
    const capped = Math.min(RECONNECT_MAX_MS, RECONNECT_BASE_MS * 2 ** Math.min(count, 6))
    const jitter = capped * JITTER_RATIO
    return Math.round(capped - jitter + Math.random() * jitter * 2)
  }

  async function connect(): Promise<void> {
    while (!stopped) {
      controller = new AbortController()
      let authFailed = false
      try {
        const accessToken = tokens.getAccessToken()
        const response = await fetch(baseUrl + STREAM_PATH, {
          headers: {
            Accept: 'text/event-stream',
            'X-Client-Version': apiClient.options.clientVersion,
            ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
          },
          signal: controller.signal,
        })
        if (response.status === 401) {
          authFailed = true
          throw new Error('SSE 握手鉴权失败: 401')
        }
        if (!response.ok || !response.body) {
          throw new Error(`SSE 握手失败: ${response.status}`)
        }
        attempt = 0
        setState('open')
        await readFrames(response.body, onEvent)
        // 服务端正常关流（超时轮换）：按断线处理，走重连。
      } catch {
        // 停止/页面关闭引发的 AbortError 直接退出；其余按断线或鉴权失败分类处理。
      }
      if (stopped) return

      if (authFailed) {
        // 401：先用恢复钩子刷新/重登，恢复了才继续；否则停下并保持 auth-failed。
        setState('auth-failed')
        let recovered: boolean
        try {
          recovered = (await handlers.onAuthError?.()) === true
        } catch {
          recovered = false
        }
        if (stopped) return
        if (recovered) {
          attempt = 0
          setState('connecting')
          continue
        }
        stopped = true
        return
      }

      setState('reconnecting')
      await sleep(reconnectDelay(attempt))
      attempt += 1
    }
  }

  function sleep(ms: number): Promise<void> {
    return new Promise((resolve) => {
      setTimeout(resolve, ms)
    })
  }

  void connect()

  return {
    stop: () => {
      stopped = true
      controller?.abort()
      setState('stopped')
    },
    status: () => state,
  }
}

/** 手解 SSE 帧：event:/data: 两类行，空行分帧；只认 event: review-queue 的 data 帧。 */
async function readFrames(
  body: ReadableStream<Uint8Array>,
  onEvent: (event: ReviewQueueEvent) => void,
): Promise<void> {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) return
      buffer += decoder.decode(value, { stream: true })
      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0) {
        const frame = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        dispatchFrame(frame, onEvent)
        boundary = buffer.indexOf('\n\n')
      }
    }
  } finally {
    reader.releaseLock()
  }
}

function dispatchFrame(frame: string, onEvent: (event: ReviewQueueEvent) => void): void {
  let eventName = ''
  const dataLines: string[] = []
  for (const line of frame.split('\n')) {
    if (line.startsWith('event:')) eventName = line.slice(6).trim()
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
  }
  if (eventName !== 'review-queue' || dataLines.length === 0) return
  try {
    const payload = JSON.parse(dataLines.join('\n')) as ReviewQueueEvent
    if (payload?.type === 'admin.review.queue') onEvent(payload)
  } catch {
    // 半帧/非 JSON data 忽略：长连里出现脏帧不该让订阅崩掉。
  }
}
