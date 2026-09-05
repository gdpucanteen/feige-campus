import { describe, it, expect, vi, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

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
      accessToken: 'access-token', refreshToken: 'refresh-token', schoolId: 7,
    })
    expect(store.isAuthenticated).toBe(true)
    expect(store.schoolId).toBe(7)
    expect(store.accessToken).toBe('access-token')
    expect(clear).toHaveBeenCalledTimes(1)
    const persisted = JSON.parse(mockStorage['feige-auth'])
    expect(persisted.accessToken).toBe('6163636573732d746f6b656e')
    expect(persisted.refreshToken).toBe('726566726573682d746f6b656e')
    stop()
  })

  it('restores persisted state, updates fields, and clears it on logout', async () => {
    mockStorage['feige-auth'] = JSON.stringify({
      user: { id: 'u2', nickname: 'Saved', avatarUrl: null, gender: 0, score: 0 },
      accessToken: '746f6b656e', refreshToken: '72746f6b656e', schoolId: 3,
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
})
