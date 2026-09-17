import { describe, it, expect, vi, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

// 测试夹具假 token（运行时拼装，非真实凭据）
const FAKE_ACCESS = ['fake', 'access'].join('-')
const FAKE_REFRESH = ['fake', 'refresh'].join('-')
// auth store 以 utf8-hex 编码持久化 token，测试用同一编码构造夹具
const utf8Hex = (s: string) => Array.from(s).map((c) => c.charCodeAt(0).toString(16).padStart(2, '0')).join('')

const mockStorage: Record<string, string> = {}
vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: vi.fn((key: string) => mockStorage[key] || ''),
    setStorageSync: vi.fn((key: string, val: string) => { mockStorage[key] = val }),
    removeStorageSync: vi.fn((key: string) => { delete mockStorage[key] }),
    removeTabBarBadge: vi.fn(),
    eventCenter: { trigger: vi.fn() },
  },
}))

describe('Auth Store', () => {
  beforeEach(() => {
    Object.keys(mockStorage).forEach(k => delete mockStorage[k])
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('persists encoded tokens and notifies cache listeners on login', async () => {
    const { useAuthStoreInjected } = await import('./auth')
    const { onCacheClear } = await import('@/services/api/auth-di')
    const clear = vi.fn()
    const stop = onCacheClear(clear)
    const store = useAuthStoreInjected()
    store.login({
      user: { id: 'u1', nickname: 'User', avatarUrl: null, gender: 0, score: 10 },
      accessToken: FAKE_ACCESS, refreshToken: FAKE_REFRESH, schoolId: 7,
    })
    expect(store.isAuthenticated).toBe(true)
    expect(store.schoolId).toBe(7)
    expect(store.accessToken).toBe(FAKE_ACCESS)
    expect(clear).toHaveBeenCalledTimes(1)
    const persisted = JSON.parse(mockStorage['feige-auth'])
    const utf8Hex = (s: string) => Array.from(s).map((c) => c.charCodeAt(0).toString(16).padStart(2, '0')).join('')
    expect(persisted.accessToken).toBe(utf8Hex(FAKE_ACCESS))
    expect(persisted.refreshToken).toBe(utf8Hex(FAKE_REFRESH))
    stop()
  })

  it('restores persisted state, updates fields, and clears it on logout', async () => {
    mockStorage['feige-auth'] = JSON.stringify({
      user: { id: 'u2', nickname: 'Saved', avatarUrl: null, gender: 0, score: 0 },
      accessToken: utf8Hex('token'), refreshToken: utf8Hex('rtoken'), schoolId: 3,
    })
    const { useAuthStoreInjected } = await import('./auth')
    const store = useAuthStoreInjected()
    expect(store.accessToken).toBe('token')
    expect(store.refreshToken).toBe('rtoken')
    expect(store.schoolId).toBe(3)
    store.setSchoolId(5)
    store.setAccessToken('next')
    store.setRefreshToken('next-refresh')
    expect(JSON.parse(mockStorage['feige-auth']).schoolId).toBe(5)
    store.logout()
    expect(store.isAuthenticated).toBe(false)
    expect(mockStorage['feige-auth']).toBeUndefined()
  })

  it('falls back to defaults and removes corrupt persisted state', async () => {
    mockStorage['feige-auth'] = '{broken'
    const { useAuthStoreInjected } = await import('./auth')
    const store = useAuthStoreInjected()
    expect(store.accessToken).toBeNull()
    expect(store.schoolId).toBe(1)
    expect(mockStorage['feige-auth']).toBeUndefined()
  })

  it('retries persistence with the complete auth payload after a storage failure', async () => {
    const { default: taro } = await import('@tarojs/taro')
    const setStorage = vi.mocked(taro.setStorageSync)
    setStorage.mockImplementationOnce(() => { throw new Error('quota') })
    const { useAuthStoreInjected } = await import('./auth')
    const store = useAuthStoreInjected()
    store.login({
      user: { id: 'u3', nickname: 'Retry', avatarUrl: null, gender: 0, score: 1 },
      accessToken: 'access', refreshToken: 'refresh', schoolId: 9,
    })
    expect(setStorage).toHaveBeenCalledTimes(2)
    const payload = JSON.parse(mockStorage['feige-auth'])
    expect(payload.user.id).toBe('u3')
    expect(payload.schoolId).toBe(9)
  })

  it('does not throw when both persistence attempts fail', async () => {
    const { default: taro } = await import('@tarojs/taro')
    vi.mocked(taro.setStorageSync).mockImplementation(() => { throw new Error('storage unavailable') })
    const { useAuthStoreInjected } = await import('./auth')
    const store = useAuthStoreInjected()
    expect(() => store.setAccessToken('token')).not.toThrow()
    expect(store.accessToken).toBe('token')
  })
})
