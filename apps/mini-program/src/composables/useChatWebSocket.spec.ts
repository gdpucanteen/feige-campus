/**
 * useChatWebSocket composable 单元测试
 * 覆盖 WebSocket 连接、心跳、断线重连、消息处理
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

// Mock Taro
const mockConnectSocket = vi.fn()
const mockEventCenterOn = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    connectSocket: (...args: unknown[]) => mockConnectSocket(...args),
    eventCenter: { on: (...args: unknown[]) => mockEventCenterOn(...args), trigger: vi.fn() },
  },
}))

// Mock @/stores/auth — 使用 vi.hoisted 确保在 vi.mock 提升时可访问
const { mockAuth } = vi.hoisted(() => ({
  mockAuth: {
    accessToken: ['test', 'token'].join('-'),
    refreshToken: ['test', 'refresh'].join('-'),
    schoolId: 1,
    setAccessToken: vi.fn(),
    logout: vi.fn(),
  },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => mockAuth,
}))

// Mock @/services/api/core
vi.mock('@/services/api/core', () => ({
  BASE_URL: 'http://localhost:8082',
}))

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { useChatWebSocket } from './useChatWebSocket'

describe('useChatWebSocket', () => {
  let socketTask: {
    onOpen: (cb: () => void) => void
    onMessage: (cb: (res: { data: string }) => void) => void
    onClose: (cb: () => void) => void
    onError: (cb: () => void) => void
    send: (opts: { data: string }) => void
    close: (opts: Record<string, unknown>) => void
    _onOpen?: () => void
    _onMessage?: (res: { data: string }) => void
    _onClose?: () => void
    _onError?: () => void
  }

  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()

    socketTask = {
      onOpen: vi.fn((cb: () => void) => { socketTask._onOpen = cb }),
      onMessage: vi.fn((cb: (res: { data: string }) => void) => { socketTask._onMessage = cb }),
      onClose: vi.fn((cb: () => void) => { socketTask._onClose = cb }),
      onError: vi.fn((cb: () => void) => { socketTask._onError = cb }),
      send: vi.fn(),
      close: vi.fn(),
    }

    mockConnectSocket.mockImplementation((opts: { success: () => void }) => {
      opts.success()
      return Promise.resolve(socketTask)
    })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('初始 connectionState 应为 disconnected', () => {
    const { connectionState } = useChatWebSocket(vi.fn())
    expect(connectionState.value).toBe('disconnected')
  })

  it('connect 后应设置 connecting 状态', async () => {
    const { connectionState, connect } = useChatWebSocket(vi.fn())
    connect()
    expect(connectionState.value).toBe('connecting')
  })

  it('连接成功后应设置 connected 状态', async () => {
    const { connectionState, connect } = useChatWebSocket(vi.fn())
    await connect()
    // 触发 onOpen
    if (socketTask._onOpen) socketTask._onOpen()
    expect(connectionState.value).toBe('connected')
  })

  it('连接成功后应启动心跳', async () => {
    const { connect } = useChatWebSocket(vi.fn())
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()

    // 推进心跳定时器
    vi.advanceTimersByTime(30000)
    expect(socketTask.send).toHaveBeenCalledWith({ data: JSON.stringify({ type: 'ping' }) })
  })

  it('收到消息应调用 onMessage 回调', async () => {
    const onMessage = vi.fn()
    const { connect } = useChatWebSocket(onMessage)
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()

    const testMsg = { type: 'chat_message', data: { content: 'hello' } }
    if (socketTask._onMessage) {
      socketTask._onMessage({ data: JSON.stringify(testMsg) })
    }
    expect(onMessage).toHaveBeenCalledWith(testMsg)
  })

  it('收到 pong 消息不应调用 onMessage', async () => {
    const onMessage = vi.fn()
    const { connect } = useChatWebSocket(onMessage)
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()

    if (socketTask._onMessage) {
      socketTask._onMessage({ data: JSON.stringify({ type: 'pong', data: {} }) })
    }
    expect(onMessage).not.toHaveBeenCalled()
  })

  it('断线后应自动重连', async () => {
    const { connect, connectionState } = useChatWebSocket(vi.fn())
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()
    expect(connectionState.value).toBe('connected')

    // 模拟断线
    if (socketTask._onClose) socketTask._onClose()
    expect(connectionState.value).toBe('disconnected')

    // 推进重连定时器
    vi.advanceTimersByTime(2000)
    expect(mockConnectSocket).toHaveBeenCalledTimes(2) // 初始 + 重连
  })

  it('disconnect 后不应自动重连', async () => {
    const { connect, disconnect, connectionState } = useChatWebSocket(vi.fn())
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()

    disconnect()
    expect(connectionState.value).toBe('disconnected')

    vi.advanceTimersByTime(10000)
    expect(mockConnectSocket).toHaveBeenCalledTimes(1) // 不应重连
  })

  it('send 在已连接时应返回 true', async () => {
    const { connect, send } = useChatWebSocket(vi.fn())
    await connect()
    if (socketTask._onOpen) socketTask._onOpen()

    const result = send({ type: 'chat', data: { msg: 'hi' } })
    expect(result).toBe(true)
    expect(socketTask.send).toHaveBeenCalled()
  })

  it('send 在未连接时应返回 false', () => {
    const { send } = useChatWebSocket(vi.fn())
    const result = send({ type: 'chat', data: {} })
    expect(result).toBe(false)
  })

  it('无 token 时不应连接', async () => {
    const originalToken = mockAuth.accessToken
    mockAuth.accessToken = ''

    const { connect, connectionState } = useChatWebSocket(vi.fn())
    await connect()
    expect(connectionState.value).toBe('disconnected')

    // 恢复 token
    mockAuth.accessToken = originalToken
  })

  it('重连成功后应调用 onReconnect 回调', async () => {
    const onReconnect = vi.fn()
    const { connect } = useChatWebSocket(vi.fn(), onReconnect)
    await connect()
    if (socketTask._onOpen) socketTask._onOpen() // 首次连接

    // 断线
    if (socketTask._onClose) socketTask._onClose()

    // 重连 — advanceTimersByTimeAsync 等待定时器与 connect() 内部 await 完成，
    // 确保新代际的回调已重新注册到（mock 复用的）socketTask 上
    await vi.advanceTimersByTimeAsync(2000)
    if (socketTask._onOpen) socketTask._onOpen() // 重连成功
    expect(onReconnect).toHaveBeenCalled()
  })

  it('ignores malformed messages and returns false when send throws', async () => {
    const onMessage = vi.fn()
    const { connect, send } = useChatWebSocket(onMessage)
    await connect()
    socketTask._onOpen?.()
    socketTask._onMessage?.({ data: '{malformed' })
    expect(onMessage).not.toHaveBeenCalled()
    vi.mocked(socketTask.send).mockImplementation(() => { throw new Error('closed') })
    expect(send({ type: 'chat', data: {} })).toBe(false)
  })

  it('schedules reconnect after socket errors and handles connect rejection', async () => {
    const { connect, connectionState } = useChatWebSocket(vi.fn())
    await connect()
    socketTask._onOpen?.()
    socketTask._onError?.()
    expect(connectionState.value).toBe('disconnected')
    vi.advanceTimersByTime(2000)
    expect(mockConnectSocket).toHaveBeenCalledTimes(2)

    mockConnectSocket.mockRejectedValueOnce(new Error('offline'))
    const second = useChatWebSocket(vi.fn())
    await second.connect()
    expect(second.connectionState.value).toBe('disconnected')
  })

  // BUG-4修复回归: 握手进行中 disconnect，迟到的握手结果必须被关闭丢弃（不产生幽灵连接）
  it('closes the late-arriving socket task when disconnect happens during handshake', async () => {
    let resolveConnect!: (task: typeof socketTask) => void
    mockConnectSocket.mockImplementationOnce((opts: { success: () => void }) => {
      opts.success()
      return new Promise<typeof socketTask>((resolve) => { resolveConnect = resolve })
    })

    const { connect, disconnect, connectionState } = useChatWebSocket(vi.fn())
    const pending = connect()

    // 握手期间 disconnect
    disconnect()
    // 握手结果迟到
    resolveConnect(socketTask)
    await pending

    // 迟到的连接必须被关闭，不得注册回调/标记已连接
    expect(connectionState.value).toBe('disconnected')
    expect(socketTask.close).toHaveBeenCalled()
    expect(socketTask.onOpen).not.toHaveBeenCalled()

    // disconnect 后再次 connect 应能正常建立连接（页面重新进入场景）
    await connect()
    expect(connectionState.value).toBe('connecting')
    socketTask._onOpen?.()
    expect(connectionState.value).toBe('connected')
  })

  it('ignores stale onClose handlers after reconnect supersedes the connection', async () => {
    const { connect, disconnect, connectionState } = useChatWebSocket(vi.fn())
    await connect()
    socketTask._onOpen?.()
    expect(connectionState.value).toBe('connected')

    // 手动断开后，旧连接的 onClose 不应触发重连调度
    disconnect()
    socketTask._onClose?.()
    vi.advanceTimersByTime(30000)
    expect(mockConnectSocket).toHaveBeenCalledTimes(1)
    expect(connectionState.value).toBe('disconnected')
  })
})
