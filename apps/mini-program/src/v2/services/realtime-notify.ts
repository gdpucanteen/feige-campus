/**
 * 通知实时帧的消费端（卡 #55）。
 *
 * 服务端早就把通知扇进私信那条 WebSocket（`RedisWsNotificationChannelAdapter` → Redis
 * `feige.v2.ws.notify.<tenantId>` → `RedisWsNotifySubscriber` → `ChatWebSocketHandler.pushTo`），
 * 负载里带 `notificationId`/`kind`/`title`/`body`/`route`。此前全仓没有任何一行代码读它：
 * 唯一的 socket 消费者是私信页，而通知帧与聊天帧**共用 `type: "chat.message"`**（两种推送都走
 * `V2RealtimeJson.chatPush`），私信页按 `message.conversationId === 当前会话` 过滤 ⇒ 通知帧没有
 * conversationId，在那条判据上被静默丢掉。于是"实时"只到服务端，用户侧仍要等下一次
 * `GET /notifications`。本模块把这一翼接上：识别通知帧 → 交给订阅者（面板即刻回源，
 * 未读数与结论不再过夜）。
 *
 * 三条口径：
 * - **按负载识别，不按 type**：`message.notificationId` 是通知负载的自有键；一旦同一负载里
 *   出现 `conversationId` 就当聊天帧让路（宁可漏一帧，也不把聊天内容当通知刷新列表）。
 * - **未登录不空转**：没有令牌就不连，也不排重连（私信页同一口径）；由调用方在登录后再次 start。
 * - **降级不留痕**：连不上只是没有实时刷新，REST 轮询/进页拉取照旧是主路径。因此这里
 *   不弹错、不置状态位——把"实时通道没通"渲染成用户可见的报错，反而是把噪音当事实。
 *
 * 通道开关在服务端：`WS_NOTIFY_ENABLED`（`application.yml:406`，部署缺省 false）。开关关着时
 * 本模块连不上通知帧，行为与今天一致；打开后无需再改前端。
 */
import Taro from '@tarojs/taro'

import { currentAccessToken, V2_BASE_URL } from './api/client'
import { forumDraftScope } from '../stores/forum-draft-owner'

export type RealtimeNotification = {
  notificationId: string
  kind?: string
  title?: string
  body?: string
  route?: string
}

export type NotifySocket = {
  onOpen?: (cb: () => void) => void
  onMessage?: (cb: (event: { data?: unknown }) => void) => void
  onError?: (cb: (error?: unknown) => void) => void
  onClose?: (cb?: (detail?: unknown) => void) => void
  send?: (options: { data: string }) => void
  close?: (options: Record<string, unknown>) => void
}

/**
 * 句柄类型要写成"两个宿主都接受"的形状：本仓 tsconfig 同时挂了 DOM 与 Node 的定时器声明
 * （`ReturnType<typeof setTimeout>` 在这里会是 `number | NodeJS.Timeout`），
 * 单测注入的是假计时器，句柄只用来回传给同一个 clearHandle。
 */
export type TimerHandle = number | ReturnType<typeof setTimeout>

export type RealtimeDeps = {
  /** 注入点：默认走 Taro.connectSocket；单测用它换假 socket。 */
  connect?: (url: string, token: string) => NotifySocket | Promise<NotifySocket>
  token?: () => string | null
  setTimer?: (cb: () => void, ms: number) => TimerHandle
  clearTimer?: (handle: TimerHandle) => void
}

const PING_INTERVAL_MS = 30_000
const BACKOFF_BASE_MS = 1_000
const BACKOFF_CAP_MS = 60_000
/** 去重窗口的上界：只防"同一帧短时间重投"，不当历史缓存用。 */
const SEEN_CAP = 512

type ChannelState = 'open' | 'fallback' | 'connecting'
const chatListeners = new Set<(data: string) => void>()
const stateListeners = new Set<(state: ChannelState) => void>()
let state: ChannelState = 'fallback'
let owner = ''
let activeToken = ''
function setState(value: ChannelState) {
    state = value
    for (const listener of stateListeners) listener(value)
}
export function subscribeRealtimeChat(frame: (data: string) => void, status: (state: ChannelState) => void) {
    chatListeners.add(frame)
    stateListeners.add(status)
    status(state)
    return () => { chatListeners.delete(frame); stateListeners.delete(status) }
}
const handlers = new Set<(notification: RealtimeNotification) => void>()
const seenIds: string[] = []

let socket: NotifySocket | null = null
export function sendRealtimeChat(data: string): boolean {
    if (state !== 'open' || !socket?.send || forumDraftScope().session !== owner) return false
    try { socket.send({ data }); return true } catch { return false }
}

let running = false
/** 每次 start/stop 递增：晚到的回调属于旧代次，一律丢弃（私信页同一手法）。 */
let generation = 0
let attempt = 0
let pingTimer: TimerHandle | null = null
let reconnectTimer: TimerHandle | null = null
/**
 * start 时记下的清理器：stop 可能在没有 deps 的调用点（登出、卸载）执行，
 * 而单测注入的是假计时器——用真实的 clearTimeout 去摘假句柄会把清理吞掉。
 */
let clearHandle: (handle: TimerHandle) => void = (handle) => clearTimeout(handle as number)

/**
 * 从一帧原始文本里取出通知负载；不是通知帧就返回 null。
 * 纯函数，单测直接打真帧形状（含坏帧、非字符串、聊天帧）。
 */
export function notificationOf(data: unknown): RealtimeNotification | null {
    if (typeof data !== 'string') return null
    let frame: unknown
    try {
        frame = JSON.parse(data)
    } catch {
        return null
    }
    const message = (frame as { message?: Record<string, unknown> } | null)?.message
    if (!message || typeof message !== 'object') return null
    const notificationId = message.notificationId
    if (typeof notificationId !== 'string' || notificationId === '') return null
    // 聊天帧与通知帧同一个 type，靠 conversationId 划界：两者同现时让聊天页处理。
    if (typeof message.conversationId === 'string' && message.conversationId !== '') return null
    const text = (key: string): string | undefined => {
        const value = message[key]
        return typeof value === 'string' ? value : undefined
    }
    return {
        notificationId,
        kind: text('kind'),
        title: text('title'),
        body: text('body'),
        route: text('route'),
    }
}

/** 订阅通知帧；返回退订函数。订阅者抛错不得带走别的订阅者。 */
export function onRealtimeNotification(handler: (notification: RealtimeNotification) => void): () => void {
    handlers.add(handler)
    return () => {
        handlers.delete(handler)
    }
}

function dispatch(notification: RealtimeNotification): void {
    if (seenIds.includes(notification.notificationId)) return
    seenIds.push(notification.notificationId)
    if (seenIds.length > SEEN_CAP) seenIds.shift()
    for (const handler of [...handlers]) {
        try {
            handler(notification)
        } catch {
            // 订阅者的异常不该让这条通道看起来"坏了"：列表刷新自身有错误态。
        }
    }
}

function scheduleReconnect(gen: number, deps: RealtimeDeps, minimumMs = 0): void {
    if (!running || gen !== generation || reconnectTimer !== null) return
    const setTimer = deps.setTimer ?? setTimeout
    const wait = Math.max(minimumMs, Math.min(BACKOFF_BASE_MS * 2 ** attempt + Math.floor(Math.random() * 250), BACKOFF_CAP_MS))
    attempt += 1
    reconnectTimer = setTimer(() => {
        reconnectTimer = null
        if (!running || gen !== generation) return
        const token = (deps.token ?? currentAccessToken)()
        // 退避到点时人已登出：停手，不留一个只会 401 的循环。
        if (!token) {
            stopRealtimeNotifications()
            return
        }
        open(token, gen, deps)
    }, wait)
}

/** 心跳用 setTimeout 自续（不是 setInterval）：每一跳发完再排下一跳，断开即自然停。 */
function armPing(gen: number, deps: RealtimeDeps): void {
    if (!running || gen !== generation) return
    const setTimer = deps.setTimer ?? setTimeout
    if (pingTimer !== null) clearHandle(pingTimer)
    pingTimer = setTimer(() => {
        pingTimer = null
        if (!running || gen !== generation) return
        try {
            socket?.send?.({ data: JSON.stringify({ type: 'ping' }) })
        } catch {
            // 发送失败由 onError/onClose 收敛，这里不重复处置
        }
        armPing(gen, deps)
    }, PING_INTERVAL_MS)
}

function open(token: string, gen: number, deps: RealtimeDeps): void {
    const connect = deps.connect
        ?? ((url: string, protocol: string) =>
            Taro.connectSocket({ url, protocols: [protocol] }) as unknown as NotifySocket)
    const origin = V2_BASE_URL || (typeof location === 'undefined' ? '' : location.origin)
    const url = `${origin.replace(/^http/, 'ws')}/api/v2/ws/chat`
    setState('connecting')
    let pending: NotifySocket | Promise<NotifySocket>
    try {
        pending = connect(url, token)
    } catch {
        scheduleReconnect(gen, deps)
        return
    }
    void Promise.resolve(pending).then((task) => {
        if (!running || gen !== generation) {
            try {
                task.close?.({})
            } catch {
                // 旧代次连接关不掉也不影响正确性：判据在 generation 上。
            }
            return
        }
        socket = task
        task.onOpen?.(() => {
            if (!running || gen !== generation) return
            if (socket !== task) return
            setState('open')
            attempt = 0
            armPing(gen, deps)
        })
        task.onMessage?.((event) => {
            if (!running || gen !== generation) return
            if (socket !== task || forumDraftScope().session !== owner) return
            const notification = notificationOf(event.data)
            if (notification) dispatch(notification)
            else if (typeof event.data === 'string') {
                for (const listener of chatListeners) listener(event.data)
            }
        })
        const dropped = (detail?: unknown) => {
            if (!running || gen !== generation || socket !== task) return
            setState('fallback')
            if (pingTimer !== null) {
                clearHandle(pingTimer)
                pingTimer = null
            }
            socket = null
            scheduleReconnect(gen, deps, (detail as { code?: number } | undefined)?.code === 1008 ? 30_000 : 0)
        }
        task.onError?.(dropped)
        task.onClose?.(dropped)
    }).catch(() => {
        scheduleReconnect(gen, deps)
    })
}

/**
 * 从 access token 的 JWT 载荷读角色（只读，不验签；验签仍由服务端握手完成）。
 *
 * 聊天通道契约是 `x-roles: [STUDENT]`，SCHOOL_ADMIN 等职工账号握手必然 403。
 * 端侧若照样连，浏览器只会把它报成“handshake failed”，随后指数退避无限重连，
 * 每个页面都刷两条 403（staging 42 页采集里每页都有）。这里先按声明拒绝，
 * 把“策略不允许”与“网络抖动”分开；解析失败时不拦截，交回服务端裁决。
 */
function tokenRole(token: string): string | null {
    const payload = token.split('.')[1]
    if (!payload) return null
    try {
        const base64 = payload.replace(/-/g, '+').replace(/_/g, '/')
        const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4)
        const binary = typeof atob === 'function'
            ? atob(padded)
            : (() => {
                const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
                let out = ''
                for (let i = 0; i < padded.length; i += 4) {
                    const a = chars.indexOf(padded[i])
                    const b = chars.indexOf(padded[i + 1])
                    const c = chars.indexOf(padded[i + 2])
                    const d = chars.indexOf(padded[i + 3])
                    out += String.fromCharCode((a << 2) | (b >> 4))
                    if (c >= 0) out += String.fromCharCode(((b & 15) << 4) | (c >> 2))
                    if (d >= 0) out += String.fromCharCode(((c & 3) << 6) | d)
                }
                return out
            })()
        const claims = JSON.parse(binary) as { role?: unknown }
        return typeof claims.role === 'string' ? claims.role : null
    } catch {
        return null
    }
}

/** 幂等启动：已经连着就不再开第二条 socket（同一账号每用户 3 条上限在服务端）。 */
export function startRealtimeNotifications(deps: RealtimeDeps = {}): void {
    const token = (deps.token ?? currentAccessToken)()
    if (!token) return
    // 非学生角色没有聊天通道权限：不发起注定 403 的握手，也不进入重连循环。
    const role = tokenRole(token)
    if (role !== null && role !== 'STUDENT') return
    const session = forumDraftScope().session
    if (running && owner === session && token === activeToken) return
    if (running) stopRealtimeNotifications()
    owner = session
    activeToken = token
    running = true
    generation += 1
    attempt = 0
    clearHandle = deps.clearTimer ?? ((handle) => clearTimeout(handle as number))
    open(token, generation, deps)
}

/** 登出/卸载/单测复位用；调用后一切晚到的回调都作废。 */
export function stopRealtimeNotifications(): void {
    running = false
    seenIds.length = 0
    activeToken = ''
    owner = ''
    setState('fallback')
    generation += 1
    attempt = 0
    if (pingTimer !== null) {
        clearHandle(pingTimer)
        pingTimer = null
    }
    if (reconnectTimer !== null) {
        clearHandle(reconnectTimer)
        reconnectTimer = null
    }
    const task = socket
    socket = null
    try {
        task?.close?.({})
    } catch {
        // 关不掉也不追：状态位已复位，下一代会开新连接
    }
}
