/**
 * #55：通知实时帧的消费端。钉四件事——
 * ① 帧识别（通知帧与聊天帧共用 type，判据只能是负载键）；
 * ② 去重与多订阅者隔离（一个订阅者抛错不得带走通道）；
 * ③ 生命周期（未登录不连、重复 start 不开第二条、stop 之后晚到的帧一律作废、
 *    旧代次连接到手即弃、退避到点人已登出就停手）；
 * ④ 面板侧的消费动作（帧到即回源，连号通知合并成一次请求）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { clientStub } = vi.hoisted(() => ({
  clientStub: {
    currentAccessToken: vi.fn(() => 'token-1'),
    V2_BASE_URL: 'http://localhost:8092',
  },
}))

vi.mock('./api/client', () => clientStub)
vi.mock('@tarojs/taro', () => ({ default: { connectSocket: vi.fn() } }))

import {
  notificationOf,
  onRealtimeNotification,
  startRealtimeNotifications,
  stopRealtimeNotifications,
  type NotifySocket,
  type RealtimeDeps,
  type RealtimeNotification,
} from './realtime-notify'

type FakeTask = NotifySocket & {
  frames: (event: { data?: unknown }) => void
  opened: () => void
  errored: () => void
  closed: () => void
  sent: string[]
  closeCalls: () => number
}

function fakeTask(): FakeTask {
  let onOpen: (() => void) | undefined
  let onMessage: ((event: { data?: unknown }) => void) | undefined
  let onError: ((error?: unknown) => void) | undefined
  let onClose: ((detail?: unknown) => void) | undefined
  const sends: string[] = []
  let closes = 0
  const handlers = {
    onOpen: (cb: () => void) => {
      onOpen = cb
    },
    onMessage: (cb: (event: { data?: unknown }) => void) => {
      onMessage = cb
    },
    onError: (cb: (error?: unknown) => void) => {
      onError = cb
    },
    onClose: (cb: (detail?: unknown) => void) => {
      onClose = cb
    },
    send: (options: { data: string }) => {
      sends.push(options.data)
    },
    close: () => {
      closes += 1
    },
  }
  return Object.assign(handlers, {
    frames: (event: { data?: unknown }) => onMessage?.(event),
    opened: () => onOpen?.(),
    errored: () => onError?.(),
    closed: () => onClose?.(),
    get sent() {
      return sends
    },
    closeCalls: () => closes,
  }) as unknown as FakeTask
}

/** 服务端真实帧形状（V2RealtimeJson.chatPush 包 RedisWsNotificationChannelAdapter.toJson）。 */
function notificationFrame(id: string, extra: Record<string, unknown> = {}): string {
  return JSON.stringify({
    type: 'chat.message',
    eventId: id,
    message: {
      notificationId: id,
      tenantId: 9701,
      recipientId: 'acc-1',
      kind: 'REPORT_OUTCOME',
      title: '举报已处理',
      body: '你的举报已核实',
      route: '/v2/pages/reports/index',
      masked: false,
      traceId: 'trace-1',
      ...extra,
    },
  })
}

function chatFrame(conversationId: string): string {
  return JSON.stringify({
    type: 'chat.message',
    eventId: 'evt-1',
    message: { conversationId, messageId: 'm-1', body: '你好' },
  })
}

let captured: RealtimeNotification[] = []
let unsubscribe: (() => void) | null = null
let timers: { cb: () => void; ms: number }[] = []
/** 假计时器也记"被取消的那些"：stop 必须真的把心跳/退避摘掉，不然断开后还会发 ping。 */
let cancelled: number[] = []

function depsWith(task: FakeTask | FakeTask[], token: string | null = 'token-1'): RealtimeDeps {
  const queue = Array.isArray(task) ? [...task] : [task]
  return {
    connect: () => queue.shift() ?? fakeTask(),
    token: () => token,
    setTimer: (cb, ms) => {
      timers.push({ cb, ms })
      return timers.length - 1
    },
    clearTimer: (handle) => {
      cancelled.push(Number(handle))
    },
  }
}

it('同源 H5 的空 API base 也传入绝对 websocket URL', async () => {
  const configured = clientStub.V2_BASE_URL
  clientStub.V2_BASE_URL = ''
  const connect = vi.fn(() => fakeTask())
  try {
    startRealtimeNotifications({ connect, token: () => 'token' })
    await settle()
    expect(connect).toHaveBeenCalledWith(location.origin.replace(/^http/, 'ws') + '/api/v2/ws/chat', 'token')
  } finally { stopRealtimeNotifications(); clientStub.V2_BASE_URL = configured }
})

it('非学生角色不发起必然 403 的握手，也不进入重连', async () => {
  const claims = btoa(JSON.stringify({ sub: 'u-1', role: 'SCHOOL_ADMIN', exp: 9999999999 }))
  const token = `h.${claims}.s`
  const connect = vi.fn(() => fakeTask())
  startRealtimeNotifications({ connect, token: () => token })
  await settle()
  expect(connect).not.toHaveBeenCalled()
  expect(timers).toHaveLength(0)
})

it('学生角色照常建连（角色门只拦职工账号）', async () => {
  const claims = btoa(JSON.stringify({ sub: 'u-2', role: 'STUDENT', exp: 9999999999 }))
  const token = `h.${claims}.s`
  const connect = vi.fn(() => fakeTask())
  startRealtimeNotifications({ connect, token: () => token })
  await settle()
  expect(connect).toHaveBeenCalledTimes(1)
})

function fireTimer(index: number): void {
  timers[index]?.cb()
}

/** open() 的回调注册在 Promise.then 里（Taro.connectSocket 可能返回 Promise），先把它冲掉。 */
async function settle(): Promise<void> {
  for (let i = 0; i < 4; i += 1) await Promise.resolve()
}

beforeEach(() => {
  timers = []
  captured = []
  cancelled = []
  clientStub.currentAccessToken.mockReturnValue('token-1')
})

afterEach(() => {
  stopRealtimeNotifications()
  unsubscribe?.()
  unsubscribe = null
})

describe('notificationOf：帧识别只认负载键，不认 type', () => {
  it('真通知帧取出 notificationId 与 route', () => {
    const frame = notificationOf(notificationFrame('n-100'))
    expect(frame).not.toBeNull()
    expect(frame?.notificationId).toBe('n-100')
    expect(frame?.route).toBe('/v2/pages/reports/index')
    expect(frame?.kind).toBe('REPORT_OUTCOME')
  })

  it('聊天帧（有 conversationId、无 notificationId）不算通知', () => {
    expect(notificationOf(chatFrame('c-1'))).toBeNull()
  })

  it('两种键同现时让聊天页处理（宁可漏一帧，也不把聊天内容当通知刷新）', () => {
    expect(notificationOf(notificationFrame('n-101', { conversationId: 'c-9' }))).toBeNull()
  })

  it('坏帧/非字符串/缺 notificationId/空 notificationId 全部判 null', () => {
    expect(notificationOf('{"message":')).toBeNull()
    expect(notificationOf(undefined)).toBeNull()
    expect(notificationOf(42)).toBeNull()
    expect(notificationOf(JSON.stringify({ type: 'chat.message', message: { kind: 'X' } }))).toBeNull()
    expect(notificationOf(JSON.stringify({ type: 'chat.message', message: { notificationId: '' } }))).toBeNull()
    expect(notificationOf(JSON.stringify({ type: 'ping' }))).toBeNull()
  })
})

describe('通道生命周期与派发', () => {
  it('未登录（没有令牌）时一条连接都不发起', () => {
    const connect = vi.fn()
    startRealtimeNotifications({
      connect,
      token: () => null,
      setTimer: (cb) => {
        timers.push({ cb, ms: 0 })
        return timers.length - 1
      },
      clearTimer: (handle) => {
        cancelled.push(Number(handle))
      },
    })
    expect(connect).not.toHaveBeenCalled()
  })

  it('重复 start 不开第二条 socket（服务端每账号只有 3 条上限）', async () => {
    const task = fakeTask()
    const connect = vi.fn(() => task)
    startRealtimeNotifications({ ...depsWith(task), connect })
    await settle()
    startRealtimeNotifications({ ...depsWith(task), connect })
    expect(connect).toHaveBeenCalledTimes(1)
  })

  it('通知帧派发给订阅者；同一 ID 重投只给一次；聊天帧不打扰', async () => {
    const task = fakeTask()
    startRealtimeNotifications(depsWith(task))
    await settle()
    unsubscribe = onRealtimeNotification((n) => captured.push(n))
    task.opened()
    task.frames({ data: notificationFrame('n-200') })
    task.frames({ data: notificationFrame('n-200') })
    task.frames({ data: chatFrame('c-1') })
    task.frames({ data: 'not json' })
    expect(captured).toHaveLength(1)
    expect(captured[0]?.route).toBe('/v2/pages/reports/index')
  })

  it('一个订阅者抛错不得带走通道（另一个订阅者仍收到、后续帧仍能收到）', async () => {
    const task = fakeTask()
    startRealtimeNotifications(depsWith(task))
    await settle()
    unsubscribe = onRealtimeNotification(() => {
      throw new Error('订阅者自己的错')
    })
    const second: RealtimeNotification[] = []
    const offSecond = onRealtimeNotification((n) => second.push(n))
    task.opened()
    task.frames({ data: notificationFrame('n-300') })
    task.frames({ data: notificationFrame('n-301') })
    offSecond()
    expect(second).toHaveLength(2)
    task.frames({ data: notificationFrame('n-302') })
    expect(second).toHaveLength(2)
  })

  it('心跳：连上之后排一跳，到点真的发出 {"type":"ping"} 并自续', async () => {
    const task = fakeTask()
    startRealtimeNotifications(depsWith(task))
    await settle()
    task.opened()
    const pingIndex = timers.findIndex((t) => t.ms === 30_000)
    expect(pingIndex).toBeGreaterThanOrEqual(0)
    fireTimer(pingIndex)
    expect(task.sent).toContain(JSON.stringify({ type: 'ping' }))
    expect(timers.filter((t) => t.ms === 30_000).length).toBe(2)
  })

  it('断开后按退避重连；重连成功的新 socket 才是派发对象', async () => {
    const first = fakeTask()
    const second = fakeTask()
    const deps = depsWith([first, second])
    startRealtimeNotifications(deps)
    await settle()
    first.opened()
    unsubscribe = onRealtimeNotification((n) => captured.push(n))
    first.errored()
    const backoff = timers.find((t) => t.ms >= 1_000 && t.ms < 1_250)
    expect(backoff).toBeDefined()
    fireTimer(timers.findIndex((t) => t.ms >= 1_000 && t.ms < 1_250))
    await settle()
    second.opened()
    second.frames({ data: notificationFrame('n-400') })
    expect(captured).toHaveLength(1)
  })

  it('退避到点时人已登出 ⇒ 停手，不再发起新的连接', async () => {
    const task = fakeTask()
    let token: string | null = 'token-1'
    const connect = vi.fn(() => task)
    startRealtimeNotifications({ ...depsWith(task), connect, token: () => token })
    await settle()
    expect(connect).toHaveBeenCalledTimes(1)
    task.opened()
    token = null
    task.closed()
    fireTimer(timers.findIndex((t) => t.ms >= 1_000 && t.ms < 1_250))
    await settle()
    // 停手 = 不再有新连接（连接已被系统拆掉，所以这里不要求再去 close 一次）；旧帧也不再派发
    expect(connect).toHaveBeenCalledTimes(1)
    unsubscribe = onRealtimeNotification((n) => captured.push(n))
    task.frames({ data: notificationFrame('n-500') })
    expect(captured).toHaveLength(0)
  })

  it('stop 之后晚到的连接到手即关，旧帧不再派发', async () => {
    const task = fakeTask()
    startRealtimeNotifications(depsWith(task))
    await settle()
    task.opened()
    unsubscribe = onRealtimeNotification((n) => captured.push(n))
    const pingIndex = timers.findIndex((t) => t.ms === 30_000)
    expect(pingIndex).toBeGreaterThanOrEqual(0)
    stopRealtimeNotifications()
    // stop 不只是置位：心跳真的被摘掉，否则断开后还会继续发 ping
    expect(cancelled).toContain(pingIndex)
    expect(task.closeCalls()).toBe(1)
    task.frames({ data: notificationFrame('n-600') })
    expect(captured).toHaveLength(0)
  })

  it('URL 由 V2_BASE_URL 换成 ws 协议，令牌走子协议头不进 query', () => {
    const task = fakeTask()
    const connect = vi.fn(() => task)
    startRealtimeNotifications({ ...depsWith(task), connect })
    expect(connect).toHaveBeenCalledWith('ws://localhost:8092/api/v2/ws/chat', 'token-1')
  })
})
