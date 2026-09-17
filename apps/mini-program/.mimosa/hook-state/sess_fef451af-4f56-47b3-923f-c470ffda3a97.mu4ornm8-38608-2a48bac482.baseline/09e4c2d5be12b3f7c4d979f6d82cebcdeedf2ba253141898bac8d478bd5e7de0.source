/**
 * 全局 Toast 通知 composable — 统一消息提示 + 动画 + 队列管理
 * 支持 success / error / warning / info 四种类型
 * 自动消失 + 手动关闭 + 最大同时显示数
 */
import { reactive } from 'vue'

export type ToastType = 'success' | 'error' | 'warning' | 'info'

export interface ToastItem {
  id: number
  type: ToastType
  message: string
  duration: number
  visible: boolean
}

const toasts = reactive<ToastItem[]>([])
const MAX_VISIBLE = 3
let toastId = 0

const TYPE_ICONS: Record<ToastType, string> = {
  success: '✓',
  error: '✕',
  warning: '⚠',
  info: 'ℹ',
}

const TYPE_COLORS: Record<ToastType, string> = {
  success: '#52c41a',
  error: '#ff4d4f',
  warning: '#faad14',
  info: '#4f46e5',
}

function removeToast(id: number) {
  const index = toasts.findIndex(t => t.id === id)
  if (index >= 0) {
    toasts[index].visible = false
    setTimeout(() => {
      const i = toasts.findIndex(t => t.id === id)
      if (i >= 0) toasts.splice(i, 1)
    }, 300) // 等动画结束
  }
}

function show(type: ToastType, message: string, duration = 2500) {
  const id = ++toastId
  const toast: ToastItem = {
    id,
    type,
    message,
    duration,
    visible: true,
  }

  // 超过最大显示数，移除最旧的
  if (toasts.length >= MAX_VISIBLE) {
    toasts.splice(0, toasts.length - MAX_VISIBLE + 1)
  }

  toasts.push(toast)

  if (duration > 0) {
    setTimeout(() => removeToast(id), duration)
  }

  return id
}

export function useToast() {
  return {
    toasts,
    typeIcons: TYPE_ICONS,
    typeColors: TYPE_COLORS,
    show,
    success: (msg: string, duration?: number) => show('success', msg, duration),
    error: (msg: string, duration?: number) => show('error', msg, duration),
    warning: (msg: string, duration?: number) => show('warning', msg, duration),
    info: (msg: string, duration?: number) => show('info', msg, duration),
    remove: removeToast,
  }
}
