/**
 * useErrorHandler composable 单元测试
 * 覆盖错误捕获、友好提示、安全执行、重试弹窗
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock Taro
const mockShowToast = vi.fn()
const mockShowModal = vi.fn()
const mockEventCenterTrigger = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    showToast: (...args: unknown[]) => mockShowToast(...args),
    showModal: (...args: unknown[]) => mockShowModal(...args),
    eventCenter: { on: vi.fn(), trigger: (...args: unknown[]) => mockEventCenterTrigger(...args) },
  },
}))

import { useErrorHandler } from './useErrorHandler'

describe('useErrorHandler', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('captureError 应记录错误到队列', () => {
    const { captureError, errorQueue } = useErrorHandler()
    const err = new Error('测试错误')
    const appError = captureError(err)

    expect(errorQueue.value).toHaveLength(1)
    expect(appError.message).toBe('测试错误')
    expect(appError.timestamp).toBeGreaterThan(0)
  })

  it('captureError 应支持自定义消息', () => {
    const { captureError } = useErrorHandler()
    const appError = captureError(new Error('orig'), '自定义消息')
    expect(appError.message).toBe('自定义消息')
  })

  it('captureError 应提取 error code', () => {
    const { captureError } = useErrorHandler()
    const err = Object.assign(new Error('forbidden'), { code: 403 })
    const appError = captureError(err)
    expect(appError.code).toBe(403)
  })

  it('captureError 应触发 analytics 上报', () => {
    const { captureError } = useErrorHandler()
    captureError(new Error('test'))
    expect(mockEventCenterTrigger).toHaveBeenCalledWith('analytics:error', expect.objectContaining({
      message: 'test',
    }))
  })

  it('showError 应显示 Toast', () => {
    const { showError } = useErrorHandler()
    showError(new Error('测试'))
    expect(mockShowToast).toHaveBeenCalledWith(expect.objectContaining({
      title: '测试',
      icon: 'none',
    }))
  })

  it('showError 应使用友好消息映射', () => {
    const { showError } = useErrorHandler()
    const err = Object.assign(new Error('orig'), { code: 401 })
    showError(err)
    expect(mockShowToast).toHaveBeenCalledWith(expect.objectContaining({
      title: '请先登录',
    }))
  })

  it('showErrorWithRetry 应显示重试弹窗', () => {
    const { showErrorWithRetry } = useErrorHandler()
    const retryFn = vi.fn()
    showErrorWithRetry(new Error('测试'), retryFn)

    expect(mockShowModal).toHaveBeenCalledWith(expect.objectContaining({
      title: '操作失败',
      confirmText: '重试',
    }))
  })

  it('showErrorWithRetry 确认后应调用 retryFn', () => {
    const { showErrorWithRetry } = useErrorHandler()
    const retryFn = vi.fn()
    showErrorWithRetry(new Error('测试'), retryFn)

    const modalArgs = mockShowModal.mock.calls[0][0]
    modalArgs.success({ confirm: true })
    expect(retryFn).toHaveBeenCalled()
  })

  it('safeRun 成功时应返回结果', async () => {
    const { safeRun } = useErrorHandler()
    const result = await safeRun(async () => 'success')
    expect(result).toBe('success')
  })

  it('safeRun 失败时应返回 null 并显示错误', async () => {
    const { safeRun } = useErrorHandler()
    const result = await safeRun(async () => { throw new Error('fail') })
    expect(result).toBeNull()
    expect(mockShowToast).toHaveBeenCalled()
  })

  it('clearErrors 应清空错误队列', () => {
    const { captureError, clearErrors, errorQueue } = useErrorHandler()
    captureError(new Error('err1'))
    captureError(new Error('err2'))
    expect(errorQueue.value.length).toBeGreaterThan(0)
    clearErrors()
    expect(errorQueue.value).toHaveLength(0)
  })

  it('getFriendlyMessage 应返回已知 code 的友好消息', () => {
    const { getFriendlyMessage } = useErrorHandler()
    expect(getFriendlyMessage(404)).toBe('请求的内容不存在')
    expect(getFriendlyMessage(500)).toBe('服务器开小差了，请稍后重试')
  })

  it('getFriendlyMessage 未知 code 应使用 fallback', () => {
    const { getFriendlyMessage } = useErrorHandler()
    expect(getFriendlyMessage(999, '自定义消息')).toBe('自定义消息')
  })

  it('getFriendlyMessage 未知 code 无 fallback 应返回默认', () => {
    const { getFriendlyMessage } = useErrorHandler()
    expect(getFriendlyMessage(999)).toBe('操作失败，请重试')
  })
})
