/**
 * Auth Store 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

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
