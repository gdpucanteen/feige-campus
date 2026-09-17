/**
 * auth-events 单元测试
 * 覆盖: on/emit/clear、监听器异常隔离、取消订阅
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { authEvents, type AuthEventDetail } from './auth-events'

describe('auth-events', () => {
  beforeEach(() => {
    authEvents.clear()
  })

  it('on 注册的监听器应在 emit 时被调用', () => {
    const handler = vi.fn()
    authEvents.on(handler)
    authEvents.emit({ reason: 'unauthorized' })
    expect(handler).toHaveBeenCalledWith({ reason: 'unauthorized' })
  })

  it('on 返回的取消订阅函数应移除监听器', () => {
    const handler = vi.fn()
    const unsub = authEvents.on(handler)
    unsub()
    authEvents.emit({ reason: 'manual_logout' })
    expect(handler).not.toHaveBeenCalled()
  })

  it('多个监听器都应被触发', () => {
    const h1 = vi.fn()
    const h2 = vi.fn()
    authEvents.on(h1)
    authEvents.on(h2)
    authEvents.emit({ reason: 'token_refresh_failed' })
    expect(h1).toHaveBeenCalledWith({ reason: 'token_refresh_failed' })
    expect(h2).toHaveBeenCalledWith({ reason: 'token_refresh_failed' })
  })

  it('监听器抛异常不应影响其他监听器', () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => undefined)
    const failingHandler = vi.fn(() => { throw new Error('listener error') })
    const normalHandler = vi.fn()

    authEvents.on(failingHandler)
    authEvents.on(normalHandler)
    authEvents.emit({ reason: 'unauthorized' })

    expect(failingHandler).toHaveBeenCalled()
    expect(normalHandler).toHaveBeenCalledWith({ reason: 'unauthorized' })
    expect(errorSpy).toHaveBeenCalledWith(
      '[auth-events] 监听器执行异常:',
      expect.any(Error)
    )
    errorSpy.mockRestore()
  })

  it('clear 应移除所有监听器', () => {
    const h1 = vi.fn()
    const h2 = vi.fn()
    authEvents.on(h1)
    authEvents.on(h2)
    authEvents.clear()
    authEvents.emit({ reason: 'manual_logout' })
    expect(h1).not.toHaveBeenCalled()
    expect(h2).not.toHaveBeenCalled()
  })

  it('同一监听器注册多次应各自独立', () => {
    const handler = vi.fn()
    authEvents.on(handler)
    authEvents.on(handler)
    authEvents.emit({ reason: 'unauthorized' })
    // Set 去重，同一函数只执行一次
    expect(handler).toHaveBeenCalledTimes(1)
  })

  it('所有 reason 类型都应正确传递', () => {
    const handler = vi.fn()
    authEvents.on(handler)

    const reasons: AuthEventDetail['reason'][] = [
      'token_refresh_failed',
      'unauthorized',
      'manual_logout',
    ]

    for (const reason of reasons) {
      handler.mockClear()
      authEvents.emit({ reason })
      expect(handler).toHaveBeenCalledWith({ reason })
    }
  })
})
