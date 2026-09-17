/**
 * T5.6: IM 实时通道 WebSocket 封装
 *
 * 功能:
 *  - 基于 Taro.connectSocket 的跨端 WebSocket 客户端
 *  - 握手阶段携带 JWT token 鉴权
 *  - 30s 心跳保活（ping/pong）
 *  - 断线重连指数退避（1s, 2s, 4s, 8s...，上限 30s）
 *  - 重连后通知调用方拉取离线消息
 *
 * 契约参考: docs/superpowers/specs/contracts.md §3 SSE/WebSocket 事件契约
 *  事件类型: chat_message（新聊天消息推送）
 */

import { ref, onUnmounted } from 'vue'
import Taro from '@tarojs/taro'
import { BASE_URL } from '@/services/api/core'
import { useAuthStore } from '@/stores/auth'

/**
 * WebSocket 消息事件类型 —— 对齐 ChatWebSocketHandler 实际下发协议:
 * message(新私信,平铺字段) / read_receipt / recall / pong / heartbeat / error / blocked
 * 以及 feige:ws:push 中继过来的通知类(remind/order_status/payment/system...)。
 * (string & {}) 保留未来新增类型的兼容。
 */
export type WsEventType =
  | 'message'
  | 'read_receipt'
  | 'recall'
  | 'pong'
  | 'heartbeat'
  | 'error'
  | 'blocked'
  | 'remind'
  | 'system_notice'
  | (string & {})

/** WebSocket 收到的消息结构（后端为平铺 JSON，无 data 包络；data 仅作未知类型兜底） */
export interface WsMessage {
  type: WsEventType
  data?: Record<string, unknown>
  messageId?: string
  senderId?: string
  receiverId?: string
  content?: string
  timestamp?: string
  readerId?: string
  recallerId?: string
}

/** 连接状态 */
export type WsConnectionState = 'disconnected' | 'connecting' | 'connected'

/** 心跳间隔（毫秒） */
const HEARTBEAT_INTERVAL = 30_000
/** 最大重连延迟（毫秒） */
const MAX_RECONNECT_DELAY = 30_000
/** 初始重连延迟（毫秒） */
const INITIAL_RECONNECT_DELAY = 1_000

/**
 * 将 HTTP base URL 转为 WebSocket URL
 * http:// → ws://, https:// → wss://
 */
function httpToWsUrl(httpUrl: string, path: string): string {
  let wsUrl = httpUrl
  if (wsUrl.startsWith('https://')) {
    wsUrl = 'wss://' + wsUrl.slice(8)
  } else if (wsUrl.startsWith('http://')) {
    wsUrl = 'ws://' + wsUrl.slice(7)
  }
  // 移除末尾斜杠
  wsUrl = wsUrl.replace(/\/$/, '')
  return `${wsUrl}${path}`
}

/**
 * IM 实时通道 composable
 *
 * @param onMessage 收到消息的回调
 * @param onReconnect 重连成功后的回调（用于拉取离线消息）
 */
export function useChatWebSocket(
  onMessage: (msg: WsMessage) => void,
  onReconnect?: () => void,
) {
  const authStore = useAuthStore()
  const connectionState = ref<WsConnectionState>('disconnected')

  let socketTask: Taro.SocketTask | null = null
  let heartbeatTimer: ReturnType<typeof setInterval> | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let reconnectAttempts = 0
  let manualClose = false
  let hasConnectedOnce = false
  // BUG-4修复: 连接代际计数 — disconnect 或新一轮 connect 会使进行中的握手过期，
  // 防止 disconnect 与 await Taro.connectSocket 竞态产生"关闭不了的幽灵连接"
  let connectGen = 0

  /** 发送心跳 */
  const sendHeartbeat = () => {
    if (socketTask && connectionState.value === 'connected') {
      try {
        socketTask.send({ data: JSON.stringify({ type: 'ping' }) })
      } catch {
        // 心跳发送失败，连接可能已断开
        handleDisconnect()
      }
    }
  }

  /** 启动心跳定时器 */
  const startHeartbeat = () => {
    stopHeartbeat()
    heartbeatTimer = setInterval(sendHeartbeat, HEARTBEAT_INTERVAL)
  }

  /** 停止心跳 */
  const stopHeartbeat = () => {
    if (heartbeatTimer) {
      clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
  }

  /** 处理断开连接 */
  const handleDisconnect = () => {
    stopHeartbeat()
    connectionState.value = 'disconnected'

    if (manualClose) return

    // F9修复: 指数退避 + 随机抖动，防止大规模断线时雪崩重连
    const baseDelay = Math.min(
      INITIAL_RECONNECT_DELAY * Math.pow(2, reconnectAttempts),
      MAX_RECONNECT_DELAY,
    )
    // 添加 ±30% 随机抖动，打散同步重连
    const jitter = baseDelay * (0.7 + Math.random() * 0.6)
    reconnectAttempts++

    if (reconnectTimer) clearTimeout(reconnectTimer)
    reconnectTimer = setTimeout(() => {
      connect()
    }, jitter)
  }

  /** 连接 WebSocket */
  const connect = async () => {
    if (connectionState.value === 'connected' || connectionState.value === 'connecting') {
      return
    }

    const token = authStore.accessToken
    if (!token) {
      console.warn('[WS] 无 token，跳过连接')
      return
    }

    const gen = ++connectGen
    // BUG-4修复: 主动发起新连接即重置手动关闭标记（如页面重新 show 的 wsConnect），
    // 避免 disconnect 遗留的 manualClose 误杀新一轮握手
    manualClose = false
    const wsUrl = httpToWsUrl(BASE_URL, '/ws/chat')
    connectionState.value = 'connecting'

    try {
      const task = await Taro.connectSocket({
        url: wsUrl,
        header: {
          Authorization: `Bearer ${token}`,
        },
        success: () => {
          // 连接创建成功，等待 onOpen
        },
        fail: () => {
          // BUG-4修复: 过期代际的失败回调不得驱动重连（可能已有新连接在途）
          if (gen === connectGen && !manualClose) handleDisconnect()
        },
      })

      // BUG-4修复: 握手期间若发生 disconnect 或新一轮 connect，本次握手已过期，
      // 直接关闭丢弃，避免建立页面已不需要的幽灵连接
      if (gen !== connectGen || manualClose) {
        try { task?.close({}) } catch { /* 忽略关闭错误 */ }
        return
      }

      if (task) {
        socketTask = task
        socketTask.onOpen(() => {
          // BUG-4修复: onOpen 异步回调触发时可能已 disconnect / 过期，校验后再接管
          if (gen !== connectGen || manualClose) {
            try { socketTask?.close({}) } catch { /* 忽略关闭错误 */ }
            return
          }
          connectionState.value = 'connected'
          reconnectAttempts = 0
          startHeartbeat()

          // 如果是重连（之前已连过一次），通知拉取离线消息
          if (hasConnectedOnce && onReconnect) {
            onReconnect()
          }
          hasConnectedOnce = true
        })

        socketTask.onMessage((res) => {
          try {
            const msg = JSON.parse(res.data as string) as WsMessage
            if (msg.type === 'pong') {
              // 心跳回应，不做处理
              return
            }
            onMessage(msg)
          } catch {
            // 非 JSON 消息，忽略
          }
        })

        socketTask.onClose(() => {
          // BUG-4修复: 过期连接（已被 disconnect/重连取代）的关闭事件不驱动重连
          if (gen !== connectGen || manualClose) return
          handleDisconnect()
        })

        socketTask.onError(() => {
          if (gen !== connectGen || manualClose) return
          handleDisconnect()
        })
      }
    } catch {
      // BUG-4修复: 过期代际的握手异常不得触发重连
      if (gen === connectGen && !manualClose) handleDisconnect()
    }
  }

  /** 主动关闭连接 */
  const disconnect = () => {
    // BUG-4修复: 递增代际使进行中的 connectSocket 握手过期，握手完成后会被主动关闭
    connectGen++
    manualClose = true
    stopHeartbeat()
    if (reconnectTimer) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (socketTask) {
      try {
        socketTask.close({})
      } catch {
        // 忽略关闭错误
      }
      socketTask = null
    }
    connectionState.value = 'disconnected'
  }

  /** 主动发送消息 */
  const send = (data: Record<string, unknown>): boolean => {
    if (!socketTask || connectionState.value !== 'connected') {
      return false
    }
    try {
      socketTask.send({ data: JSON.stringify(data) })
      return true
    } catch {
      return false
    }
  }

  onUnmounted(() => {
    disconnect()
  })

  return {
    connectionState,
    connect,
    disconnect,
    send,
  }
}
