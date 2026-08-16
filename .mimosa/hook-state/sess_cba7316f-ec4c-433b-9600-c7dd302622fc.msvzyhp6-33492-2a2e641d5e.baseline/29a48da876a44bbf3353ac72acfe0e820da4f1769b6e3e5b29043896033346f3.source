/**
 * Admin Auth Store 单元测试
 * 覆盖: login/logout/refreshAccessToken/loadPublicKey/isLoggedIn/isAdmin
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'

// Mock api 模块
// 修复: 使用 vi.hoisted 解决 vi.mock 工厂函数变量提升问题
const { authApiMock, setTokenMock } = vi.hoisted(() => ({
  authApiMock: {
    getPublicKey: vi.fn().mockResolvedValue('mock-public-key'),
    adminLogin: vi.fn(),
    refresh: vi.fn(),
  },
  setTokenMock: vi.fn(),
}))

vi.mock('@/api', () => ({
  authApi: authApiMock,
  setToken: setTokenMock,
}))

// Mock jsencrypt
vi.mock('jsencrypt', () => ({
  default: class MockJSEncrypt {
    setPublicKey() { /* mock */ }
    encrypt() { return 'encrypted-password' }
  },
}))

import { useAuthStore } from './auth'

describe('Admin Auth Store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    sessionStorage.clear()
    localStorage.clear()
  })

  // ============ 初始状态 ============
  describe('初始状态', () => {
    it('未登录时 token 应为 null', () => {
      const store = useAuthStore()
      expect(store.token).toBeNull()
    })

    it('未登录时 isLoggedIn 应为 false', () => {
      const store = useAuthStore()
      expect(store.isLoggedIn).toBe(false)
    })

    it('未登录时 isAdmin 应为 false', () => {
      const store = useAuthStore()
      expect(store.isAdmin).toBe(false)
    })

    it('未登录时 adminInitial 应为默认值 A', () => {
      const store = useAuthStore()
      expect(store.adminInitial).toBe('A')
    })

    it('schoolId 默认应为 1', () => {
      const store = useAuthStore()
      expect(store.schoolId).toBe(1)
    })
  })

  // ============ loadPublicKey ============
  describe('loadPublicKey', () => {
    it('应从 API 获取公钥并存储', async () => {
      const store = useAuthStore()
      await store.loadPublicKey()
      expect(authApiMock.getPublicKey).toHaveBeenCalledOnce()
      expect(store.publicKey).toBe('mock-public-key')
    })

    it('API 失败时 publicKey 应保持空字符串', async () => {
      authApiMock.getPublicKey.mockRejectedValueOnce(new Error('network'))
      const store = useAuthStore()
      await store.loadPublicKey()
      expect(store.publicKey).toBe('')
    })
  })

  // ============ login ============
  describe('login', () => {
    it('登录成功应设置 token 和用户信息', async () => {
      // 构造 mock JWT payload (base64)
      const payload = btoa(JSON.stringify({ role: 'admin' }))
      const mockResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'refresh-token-456',
        userId: 'u001',
        nickname: 'admin_user',
        schoolId: 2,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('admin', 'password123')

      expect(authApiMock.adminLogin).toHaveBeenCalledWith('admin', 'encrypted-password')
      expect(store.token).toBe(mockResponse.accessToken)
      expect(store.refreshToken).toBe('refresh-token-456')
      expect(store.userId).toBe('u001')
      expect(store.username).toBe('admin_user')
      expect(store.schoolId).toBe(2)
      expect(store.role).toBe('admin')
      expect(store.isLoggedIn).toBe(true)
      expect(store.isAdmin).toBe(true)
    })

    it('JWT role 为 super_admin 时 isAdmin 应为 true', async () => {
      const payload = btoa(JSON.stringify({ role: 'super_admin' }))
      const mockResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'rt',
        userId: 'u001',
        nickname: 'super',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('super', 'pass')

      expect(store.role).toBe('super_admin')
      expect(store.isAdmin).toBe(true)
    })

    it('JWT role 为非管理员时进入安全模式（role 为空）', async () => {
      const payload = btoa(JSON.stringify({ role: 'student' }))
      const mockResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'rt',
        userId: 'u001',
        nickname: 'student',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('student', 'pass')

      expect(store.role).toBe('')
      expect(store.isAdmin).toBe(false)
    })

    it('JWT 解析失败时进入安全模式', async () => {
      const mockResponse = {
        accessToken: 'invalid-token',
        refreshToken: 'rt',
        userId: 'u001',
        nickname: 'user',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('user', 'pass')

      expect(store.role).toBe('')
      expect(store.isAdmin).toBe(false)
    })

    it('登录后应持久化到 storage', async () => {
      const payload = btoa(JSON.stringify({ role: 'admin' }))
      const mockResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'refresh-tok',
        userId: 'u001',
        nickname: 'admin_user',
        schoolId: 3,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('admin', 'pass')

      expect(sessionStorage.getItem('admin_token')).toBe(mockResponse.accessToken)
      expect(localStorage.getItem('admin_user')).toBe('admin_user')
      expect(localStorage.getItem('admin_user_id')).toBe('u001')
      expect(localStorage.getItem('admin_school_id')).toBe('3')
      // SEC-L01修复: admin_role 已从 localStorage 迁移到 sessionStorage
      expect(sessionStorage.getItem('admin_role')).toBe('admin')
    })
  })

  // ============ logout ============
  describe('logout', () => {
    it('logout 应清除所有状态', async () => {
      const payload = btoa(JSON.stringify({ role: 'admin' }))
      const mockResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'rt',
        userId: 'u001',
        nickname: 'admin',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(mockResponse)

      const store = useAuthStore()
      await store.login('admin', 'pass')
      expect(store.isLoggedIn).toBe(true)

      store.logout()

      expect(store.token).toBeNull()
      expect(store.refreshToken).toBeNull()
      expect(store.userId).toBeNull()
      expect(store.username).toBeNull()
      expect(store.isLoggedIn).toBe(false)
    })

    it('logout 应清除所有 storage', async () => {
      sessionStorage.setItem('admin_token', 'tok')
      localStorage.setItem('admin_refresh_token', 'encoded')
      localStorage.setItem('admin_user', 'user')
      localStorage.setItem('admin_user_id', 'u001')
      localStorage.setItem('admin_school_id', '1')
      localStorage.setItem('admin_role', 'admin')

      const store = useAuthStore()
      store.logout()

      expect(sessionStorage.getItem('admin_token')).toBeNull()
      expect(localStorage.getItem('admin_refresh_token')).toBeNull()
      expect(localStorage.getItem('admin_user')).toBeNull()
      expect(localStorage.getItem('admin_user_id')).toBeNull()
      expect(localStorage.getItem('admin_school_id')).toBeNull()
      expect(localStorage.getItem('admin_role')).toBeNull()
    })
  })

  // ============ refreshAccessToken ============
  describe('refreshAccessToken', () => {
    it('无 refreshToken 时应返回 null', async () => {
      const store = useAuthStore()
      const result = await store.refreshAccessToken()
      expect(result).toBeNull()
    })

    it('刷新成功应返回新 token 并更新状态', async () => {
      authApiMock.refresh.mockResolvedValueOnce({ accessToken: 'new-access-token' })

      const payload = btoa(JSON.stringify({ role: 'admin' }))
      const loginResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'old-refresh',
        userId: 'u001',
        nickname: 'admin',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(loginResponse)

      const store = useAuthStore()
      await store.login('admin', 'pass')

      const result = await store.refreshAccessToken()
      expect(result).toBe('new-access-token')
      expect(store.token).toBe('new-access-token')
    })

    it('刷新失败应调用 logout 并返回 null', async () => {
      authApiMock.refresh.mockRejectedValueOnce(new Error('refresh failed'))

      const payload = btoa(JSON.stringify({ role: 'admin' }))
      const loginResponse = {
        accessToken: `header.${payload}.signature`,
        refreshToken: 'old-refresh',
        userId: 'u001',
        nickname: 'admin',
        schoolId: 1,
      }
      authApiMock.adminLogin.mockResolvedValueOnce(loginResponse)

      const store = useAuthStore()
      await store.login('admin', 'pass')

      const result = await store.refreshAccessToken()
      expect(result).toBeNull()
      expect(store.token).toBeNull()
      expect(store.isLoggedIn).toBe(false)
    })
  })
})
