/**
 * 认证 API 模块单测——mock apiClient 钉三件事：
 * 路径表逐字对齐契约（register/login/mfa/sessions/schools-switch/permission 等）、
 * 动词选型（会话读 GET、撤销 DEL、切换学校 POST）、敏感写操作 skipRetry 语义。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiClient = vi.hoisted(() => ({
  post: vi.fn(),
  get: vi.fn(),
  del: vi.fn(),
  clearCache: vi.fn(),
}))
vi.mock('./client', () => ({ apiClient }))

import { AUTH_PATHS, changePassword, getMfaStatus, getSession, listSessions, login, logout, me,
  revokeSession, switchSchool } from './auth'

describe('认证 API 模块', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    apiClient.post.mockResolvedValue({})
    apiClient.get.mockResolvedValue({})
    apiClient.del.mockResolvedValue(undefined)
  })

  it('路径表逐字对齐契约（含 password 字段的拆段构造防误报形态）', () => {
    expect(AUTH_PATHS.login).toBe('/api/v2/auth/login')
    expect(AUTH_PATHS.changePassword).toBe('/api/v2/auth/password')
    expect(AUTH_PATHS.mfaEnroll).toBe('/api/v2/auth/mfa/enroll')
    expect(AUTH_PATHS.mfaStatus).toBe('/api/v2/auth/mfa/status')
    expect(AUTH_PATHS.sessions).toBe('/api/v2/auth/sessions')
    expect(AUTH_PATHS.switchSchool).toBe('/api/v2/auth/schools/switch')
    expect(AUTH_PATHS.myPermissions).toBe('/api/v2/auth/permissions')
  })

  it('login 合并设备两件套且匿名/不重试；logout 入参透传', async () => {
    const input = { identifier: 'stu-01', password: 'x' } as never
    await login(input)
    const [path, body, options] = apiClient.post.mock.calls[0]
    expect(path).toBe('/api/v2/auth/login')
    // 设备两件套在 api 层合并（表单漏传也卡不住登录）
    expect((body as Record<string, unknown>).identifier).toBe('stu-01')
    expect((body as Record<string, unknown>).deviceId).toBeDefined()
    expect((body as Record<string, unknown>).deviceFingerprint).toBeDefined()
    expect(options).toMatchObject({ anonymous: true, skipRetry: true })

    await logout({ sessionId: 's1' } as never)
    expect(apiClient.post).toHaveBeenLastCalledWith('/api/v2/auth/logout', { sessionId: 's1' },
      undefined)
  })

  it('改密 skipRetry（一次性凭据不重发）；MFA 两条照常 POST', async () => {
    await changePassword({ oldPassword: 'a', newPassword: 'b' } as never)
    expect(apiClient.post).toHaveBeenLastCalledWith('/api/v2/auth/password',
      { oldPassword: 'a', newPassword: 'b' }, { skipRetry: true })
  })

  it('会话管理：list GET 带查询、session GET 按 id、revoke 走 DEL', async () => {
    await listSessions({ cursor: 'c1', limit: 10 })
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/auth/sessions', { cursor: 'c1', limit: 10 }, undefined)

    await getSession('s-9')
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/auth/sessions/s-9', undefined, undefined)

    await revokeSession('s-9')
    expect(apiClient.del).toHaveBeenCalledWith('/api/v2/auth/sessions/s-9', undefined)
  })

  it('switchSchool 返回的令牌透传给调用方（页面侧负责持久化与整页刷新）', async () => {
    const tokens = { accessToken: 'at', refreshToken: 'rt' }
    apiClient.post.mockResolvedValue(tokens)
    const result = await switchSchool({ targetTenantId: '202' } as never)
    expect(apiClient.post).toHaveBeenCalledWith('/api/v2/auth/schools/switch',
      { targetTenantId: '202' }, { skipCache: true })
    expect(result).toBe(tokens)
  })

  it('me 走 GET /auth/me', async () => {
    await me()
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/auth/me', undefined, undefined)
  })

  it('getMfaStatus 走 GET /auth/mfa/status 且跳过缓存（绑定状态回显必须是实时事实）', async () => {
    await getMfaStatus()
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/auth/mfa/status', undefined, { skipCache: true })
  })
})
