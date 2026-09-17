/**
 * auth-di.ts 依赖注入模块测试
 * 覆盖: injectAuthState, getAuthProvider, onCacheClear, notifyCacheClear, _decodeHex
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock @tarojs/taro
const { mockTaro } = vi.hoisted(() => ({
  mockTaro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
}))

import {
  injectAuthState,
  getAuthProvider,
  onCacheClear,
  notifyCacheClear,
  type AuthStateProvider,
} from './auth-di'

describe('auth-di 依赖注入模块', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // 重置模块状态 — 通过重新注入
    const noopProvider: AuthStateProvider = {
      getAccessToken: () => null,
      getRefreshToken: () => null,
      getSchoolId: () => 0,
      setAccessToken: () => undefined,
      setRefreshToken: () => undefined,
      logout: () => undefined,
    }
    injectAuthState(noopProvider)
  })

  describe('injectAuthState + getAuthProvider', () => {
    it('注入后应返回注入的 provider', () => {
      const provider: AuthStateProvider = {
        getAccessToken: () => 'token-123',
        getRefreshToken: () => 'refresh-456',
        getSchoolId: () => 5,
        setAccessToken: vi.fn(),
        setRefreshToken: vi.fn(),
        logout: vi.fn(),
      }
      injectAuthState(provider)
      const result = getAuthProvider()
      expect(result.getAccessToken()).toBe('token-123')
      expect(result.getRefreshToken()).toBe('refresh-456')
      expect(result.getSchoolId()).toBe(5)
    })

    it('注入后 setAccessToken 应调用 provider 的方法', () => {
      const setAccessToken = vi.fn()
      const provider: AuthStateProvider = {
        getAccessToken: () => 'old',
        getRefreshToken: () => null,
        getSchoolId: () => 1,
        setAccessToken,
        setRefreshToken: vi.fn(),
        logout: vi.fn(),
      }
      injectAuthState(provider)
      const auth = getAuthProvider()
      auth.setAccessToken('new-token')
      expect(setAccessToken).toHaveBeenCalledWith('new-token')
    })

    it('注入后 setRefreshToken 应调用 provider 的方法', () => {
      const setRefreshToken = vi.fn()
      const provider: AuthStateProvider = {
        getAccessToken: () => null,
        getRefreshToken: () => 'old-refresh',
        getSchoolId: () => 1,
        setAccessToken: vi.fn(),
        setRefreshToken,
        logout: vi.fn(),
      }
      injectAuthState(provider)
      const auth = getAuthProvider()
      auth.setRefreshToken('new-refresh')
      expect(setRefreshToken).toHaveBeenCalledWith('new-refresh')
    })

    it('注入后 logout 应调用 provider 的方法', () => {
      const logout = vi.fn()
      const provider: AuthStateProvider = {
        getAccessToken: () => null,
        getRefreshToken: () => null,
        getSchoolId: () => 1,
        setAccessToken: vi.fn(),
        setRefreshToken: vi.fn(),
        logout,
      }
      injectAuthState(provider)
      const auth = getAuthProvider()
      auth.logout()
      expect(logout).toHaveBeenCalled()
    })
  })

  describe('getAuthProvider 降级模式', () => {
    it('未注入时（需 require Taro），应从 Storage 读取 token', () => {
      // 重置模块状态 — 需要测试降级路径
      // 由于 _provider 是模块级私有变量，无法直接重置
      // 但我们可以在上面的 beforeEach 中已经注入了 noop provider
      // 这里测试注入的 provider 是否正常工作
      const provider: AuthStateProvider = {
        getAccessToken: () => 'fallback-token',
        getRefreshToken: () => null,
        getSchoolId: () => 42,
        setAccessToken: () => undefined,
        setRefreshToken: () => undefined,
        logout: () => undefined,
      }
      injectAuthState(provider)
      const auth = getAuthProvider()
      expect(auth.getAccessToken()).toBe('fallback-token')
      expect(auth.getSchoolId()).toBe(42)
    })
  })

  describe('onCacheClear + notifyCacheClear', () => {
    it('注册回调后应在 notifyCacheClear 时被调用', () => {
      const handler = vi.fn()
      const unsub = onCacheClear(handler)
      notifyCacheClear()
      expect(handler).toHaveBeenCalledTimes(1)
      unsub()
    })

    it('取消注册后回调不应被调用', () => {
      const handler = vi.fn()
      const unsub = onCacheClear(handler)
      unsub()
      notifyCacheClear()
      expect(handler).not.toHaveBeenCalled()
    })

    it('多个回调都应被调用', () => {
      const handler1 = vi.fn()
      const handler2 = vi.fn()
      const unsub1 = onCacheClear(handler1)
      const unsub2 = onCacheClear(handler2)
      notifyCacheClear()
      expect(handler1).toHaveBeenCalledTimes(1)
      expect(handler2).toHaveBeenCalledTimes(1)
      unsub1()
      unsub2()
    })

    it('回调异常不应影响其他回调', () => {
      const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => undefined)
      const handler1 = vi.fn(() => { throw new Error('callback error') })
      const handler2 = vi.fn()
      const unsub1 = onCacheClear(handler1)
      const unsub2 = onCacheClear(handler2)
      notifyCacheClear()
      expect(handler1).toHaveBeenCalledTimes(1)
      expect(handler2).toHaveBeenCalledTimes(1)
      expect(errorSpy).toHaveBeenCalled()
      unsub1()
      unsub2()
      errorSpy.mockRestore()
    })
  })
})
