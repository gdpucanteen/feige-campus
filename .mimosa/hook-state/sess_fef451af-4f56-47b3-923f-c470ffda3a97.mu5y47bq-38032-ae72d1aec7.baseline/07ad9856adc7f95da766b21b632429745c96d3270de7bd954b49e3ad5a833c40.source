/**
 * Auth Store 覆盖补齐测试
 * 覆盖: loadPublicKey 公钥缓存的「有效缓存命中」与「缓存过期后接口失败回退旧缓存」分支
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'

const { authApiMock } = vi.hoisted(() => ({
  authApiMock: {
    getPublicKey: vi.fn().mockResolvedValue('mock-public-key'),
    adminLogin: vi.fn(),
    refresh: vi.fn(),
    // E1修复: 登出接口
    logout: vi.fn().mockResolvedValue(undefined),
  },
  setTokenMock: vi.fn(),
}))

vi.mock('@/api', () => ({ authApi: authApiMock, setToken: vi.fn() }))
vi.mock('jsencrypt', () => ({
  default: class MockJSEncrypt {
    setPublicKey() { /* mock */ }
    encrypt() { return 'encrypted-password' }
  },
}))

import { useAuthStore } from './auth'

describe('Auth Store 公钥缓存分支', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    sessionStorage.clear()
    localStorage.clear()
    vi.useRealTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('有效缓存命中时应直接使用缓存公钥，不再请求接口', async () => {
    authApiMock.getPublicKey.mockResolvedValue('key-v1')
    const store = useAuthStore()
    await store.loadPublicKey()
    expect(store.publicKey).toBe('key-v1')
    expect(authApiMock.getPublicKey).toHaveBeenCalledTimes(1)

    // 同一 TTL 窗口内再次加载 → 命中缓存
    await store.loadPublicKey()
    expect(authApiMock.getPublicKey).toHaveBeenCalledTimes(1)
    expect(store.publicKey).toBe('key-v1')
  })

  it('缓存过期且接口失败时应回退使用旧缓存公钥', async () => {
    vi.useFakeTimers()
    authApiMock.getPublicKey.mockResolvedValueOnce('key-old')
    const store = useAuthStore()
    await store.loadPublicKey()
    expect(store.publicKey).toBe('key-old')

    // 推进超过 TTL（1小时）
    vi.setSystemTime(Date.now() + 60 * 60 * 1000 + 1)
    authApiMock.getPublicKey.mockRejectedValueOnce(new Error('network'))
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)

    await store.loadPublicKey()
    expect(authApiMock.getPublicKey).toHaveBeenCalledTimes(2)
    expect(store.publicKey).toBe('key-old')
    expect(warnSpy).toHaveBeenCalledWith(expect.stringContaining('使用缓存公钥'))
  })

  it('无缓存且接口失败时应提示无法获取公钥', async () => {
    authApiMock.getPublicKey.mockRejectedValueOnce(new Error('network'))
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const store = useAuthStore()
    await store.loadPublicKey()
    expect(store.publicKey).toBe('')
    expect(warnSpy).toHaveBeenCalledWith(expect.stringContaining('无法获取公钥'))
  })
})
