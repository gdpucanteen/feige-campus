/**
 * 全局错误处理 composable — 统一错误捕获 + 用户友好提示 + 错误上报
 */
import Taro from '@tarojs/taro'
import { ref } from 'vue'

export interface AppError {
  code: number
  message: string
  detail?: unknown
  timestamp: number
}

// 全局错误队列（最多保留 50 条）
const errorQueue = ref<AppError[]>([])
const MAX_ERRORS = 50

// 错误码到用户友好提示的映射
const FRIENDLY_MESSAGES: Record<number, string> = {
  400: '请求参数有误',
  401: '请先登录',
  403: '没有权限执行此操作',
  404: '请求的内容不存在',
  408: '请求超时，请检查网络后重试',
  409: '操作冲突，请刷新后重试',
  429: '操作过于频繁，请稍后再试',
  500: '服务器开小差了，请稍后重试',
  502: '网关错误，请稍后重试',
  503: '服务暂不可用，请稍后重试',
  504: '网关超时，请稍后重试',
}

function getFriendlyMessage(code: number, fallback?: string): string {
  return FRIENDLY_MESSAGES[code] || fallback || '操作失败，请重试'
}

export function useErrorHandler() {
  /** 记录错误 */
  const captureError = (error: unknown, customMessage?: string) => {
    const appError: AppError = {
      code: error instanceof Error && 'code' in error
        ? (error as { code: number }).code
        : 0,
      message: customMessage || (error instanceof Error ? error.message : String(error)),
      detail: error,
      timestamp: Date.now(),
    }

    // 加入队列
    errorQueue.value.unshift(appError)
    if (errorQueue.value.length > MAX_ERRORS) {
      errorQueue.value = errorQueue.value.slice(0, MAX_ERRORS)
    }

    // 上报到 analytics（如果有）
    try {
      Taro.eventCenter.trigger('analytics:error', {
        code: appError.code,
        message: appError.message,
      })
    } catch { /* ignore */ }

    return appError
  }

  /** 显示错误提示 */
  const showError = (error: unknown, customMessage?: string) => {
    const appError = captureError(error, customMessage)
    const msg = getFriendlyMessage(appError.code, appError.message)
    Taro.showToast({ title: msg, icon: 'none', duration: 2000 })
  }

  /** 显示确认弹窗 */
  const showErrorWithRetry = (
    error: unknown,
    retryFn: () => void | Promise<void>,
    customMessage?: string,
  ) => {
    const appError = captureError(error, customMessage)
    const msg = getFriendlyMessage(appError.code, appError.message)
    Taro.showModal({
      title: '操作失败',
      content: msg,
      confirmText: '重试',
      cancelText: '取消',
      success: (res) => {
        if (res.confirm) retryFn()
      },
    })
  }

  /** 安全执行 async 函数，自动捕获错误 */
  const safeRun = async <T>(
    fn: () => Promise<T>,
    customMessage?: string,
  ): Promise<T | null> => {
    try {
      return await fn()
    } catch (error) {
      showError(error, customMessage)
      return null
    }
  }

  /** 清空错误队列 */
  const clearErrors = () => { errorQueue.value = [] }

  return {
    errorQueue,
    captureError,
    showError,
    showErrorWithRetry,
    safeRun,
    clearErrors,
    getFriendlyMessage,
  }
}
