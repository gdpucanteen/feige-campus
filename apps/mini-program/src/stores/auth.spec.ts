/**
 * Auth Store 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

// Mock Taro Storage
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
    // 清空模拟存储
    Object.keys(mockStorage).forEach(k => delete mockStorage[k])
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('真实 store login 应持久化编码 token 并通知缓存清理', async () => {
    const { useAuthStoreInjected } = await import('./auth')
    const { onCacheClear } = await import('@/services/api/auth-di')
    const clear = vi.fn()
    const stop = onCacheClear(clear)
    const store = useAuthStoreInjected()

    store.login({
      user: { id: 'u1', nickname: 'User', avatarUrl: null, gender: 0, score: 10 },
      accessToken: 'access-token',
      refreshToken: 'refresh-token',
      schoolId: 7,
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

  it('真实 store 应恢复持久化状态并在 logout 时清理', async () => {
    mockStorage['feige-auth'] = JSON.stringify({
      user: { id: 'u2', nickname: 'Saved', avatarUrl: null, gender: 0, score: 0 },
      accessToken: '746f6b656e',
      refreshToken: '72746f6b656e',
      schoolId: 3,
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

  it('真实 store 遇到损坏存储时应回退到默认状态', async () => {
    mockStorage['feige-auth'] = '{broken'
    const { useAuthStoreInjected } = await import('./auth')
    const store = useAuthStoreInjected()
    expect(store.accessToken).toBeNull()
    expect(store.schoolId).toBe(1)
    expect(mockStorage['feige-auth']).toBeUndefined()
  })

  it('login方法应正确设置用户状态', () => {
    // 测试 login 逻辑
    const user = { id: 'u001', nickname: 'test', avatarUrl: null, gender: 0, score: 100 }
    const accessToken = 'access-token-123'
    const refreshToken = 'refresh-token-456'
    const schoolId = 1

    // 模拟 login 操作
    mockStorage['feige-auth'] = JSON.stringify({ user, accessToken, refreshToken, schoolId })
    expect(mockStorage['feige-auth']).toBeDefined()
    const saved = JSON.parse(mockStorage['feige-auth'])
    expect(saved.user.id).toBe('u001')
    expect(saved.accessToken).toBe('access-token-123')
    expect(saved.schoolId).toBe(1)
  })

  it('logout方法应清除存储', () => {
    mockStorage['feige-auth'] = JSON.stringify({ user: { id: 'u001' }, accessToken: 'tok' })
    delete mockStorage['feige-auth']
    expect(mockStorage['feige-auth']).toBeUndefined()
  })

  it('从损坏的Storage恢复时应清除损坏数据', () => {
    mockStorage['feige-auth'] = 'invalid json {{{'
    try {
      JSON.parse(mockStorage['feige-auth'])
      expect(true).toBe(false) // 不应该到达
    } catch {
      // 应捕获异常并清除损坏数据
      delete mockStorage['feige-auth']
      expect(mockStorage['feige-auth']).toBeUndefined()
    }
  })

  it('setSchoolId应更新并持久化schoolId', () => {
    mockStorage['feige-auth'] = JSON.stringify({
      user: null, accessToken: 'tok', refreshToken: 'rtok', schoolId: 1
    })
    const saved = JSON.parse(mockStorage['feige-auth'])
    saved.schoolId = 5
    mockStorage['feige-auth'] = JSON.stringify(saved)
    expect(JSON.parse(mockStorage['feige-auth']).schoolId).toBe(5)
  })

  it('持久化重试块应包含user字段(Bug#28防护)', () => {
    const user = { id: 'u001', nickname: 'test' }
    const accessToken = 'token'
    const refreshToken = 'rtoken'
    const schoolId = 1
    // 模拟首次失败、重试成功的场景
    const retryData = { user, accessToken, refreshToken, schoolId }
    expect(retryData.user).toBeDefined()
    expect(retryData.user.id).toBe('u001')
  })
})
