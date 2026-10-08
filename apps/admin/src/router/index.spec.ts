import { describe, it, expect, vi, beforeEach } from 'vitest'

// 禁用 clearMocks 以保留模块加载期间的 mock 调用记录（router.beforeEach 在 import 时执行）
vi.setConfig({ clearMocks: false, restoreMocks: false, mockReset: false })

// 使用 vi.hoisted 提升 mock 变量
const { mockRouter, mockV2Session } = vi.hoisted(() => {
  const router = {
    beforeEach: vi.fn(),
    push: vi.fn(),
  }
  // V2 是唯一会话域：守卫要问的是"有没有 v2_access_token"
  const v2Session = { has: false }
  return { mockRouter: router, mockV2Session: v2Session }
})

vi.mock('@/v2/api/session', () => ({
  hasV2SessionToken: () => mockV2Session.has,
  V2_SESSION_PATH: '/v2/session',
}))

vi.mock('vue-router', () => ({
  createRouter: vi.fn(() => mockRouter),
  createWebHistory: vi.fn(),
}))

// Mock lazy imports to prevent actual file loading
vi.mock('@/layout/index.vue', () => ({ default: { name: 'Layout' } }))
vi.mock('@/v2/views/login/index.vue', () => ({ default: { name: 'V2Session' } }))
vi.mock('@/v2/views/overview/index.vue', () => ({ default: { name: 'V2Overview' } }))
vi.mock('@/v2/views/roles/index.vue', () => ({ default: { name: 'V2Roles' } }))
vi.mock('@/v2/views/settings/payment.vue', () => ({ default: { name: 'V2PaymentSettings' } }))
vi.mock('@/v2/views/users/index.vue', () => ({ default: { name: 'V2Users' } }))
vi.mock('@/v2/views/content-review/index.vue', () => ({ default: { name: 'V2Contents' } }))
vi.mock('@/v2/views/orders/index.vue', () => ({ default: { name: 'V2Orders' } }))
vi.mock('@/v2/views/verification-review/index.vue', () => ({ default: { name: 'V2Verifications' } }))
vi.mock('@/v2/views/page-release/index.vue', () => ({ default: { name: 'V2Pages' } }))
vi.mock('@/v2/views/announcements/index.vue', () => ({ default: { name: 'V2Announcements' } }))
vi.mock('@/v2/views/feedback/index.vue', () => ({ default: { name: 'V2Feedback' } }))
vi.mock('@/v2/views/ratings/index.vue', () => ({ default: { name: 'V2Ratings' } }))
vi.mock('@/v2/views/courses/index.vue', () => ({ default: { name: 'V2Courses' } }))
vi.mock('@/v2/views/boards/index.vue', () => ({ default: { name: 'V2Boards' } }))
vi.mock('@/v2/views/activities/index.vue', () => ({ default: { name: 'V2Activities' } }))
vi.mock('@/v2/views/audit-logs/index.vue', () => ({ default: { name: 'V2AuditLogs' } }))
vi.mock('@/v2/views/ai/index.vue', () => ({ default: { name: 'V2Ai' } }))
vi.mock('@/v2/views/dashboard/index.vue', () => ({ default: { name: 'V2Dashboard' } }))
vi.mock('@/v2/views/access-policy/index.vue', () => ({ default: { name: 'V2AccessPolicy' } }))
vi.mock('@/v2/views/security/index.vue', () => ({ default: { name: 'V2Security' } }))

import { routes, default as router } from './index'

describe('router (V2-only)', () => {
  it('应导出 routes 数组', () => {
    expect(routes).toBeDefined()
    expect(Array.isArray(routes)).toBe(true)
    expect(routes.length).toBeGreaterThan(0)
  })

  it('/login 只剩一条兼容跳转：重定向到 V2 会话页（V1 登录页已删除）', () => {
    const loginRoute = routes.find(r => r.path === '/login')
    expect(loginRoute).toBeDefined()
    expect(loginRoute!.redirect).toBe('/v2/session')
  })

  it('应包含根路由重定向到 /v2', () => {
    const root = routes.find(r => r.path === '/')
    expect(root).toBeDefined()
    expect(root!.redirect).toBe('/v2')
  })

  it('应包含 /v2 路由及其全部子页面', () => {
    const v2 = routes.find(r => r.path === '/v2')
    expect(v2).toBeDefined()
    // 落地页 = 运营概况（左侧第一栏）；匿名访问由守卫弹到会话页
    expect(v2!.redirect).toBe('/v2/overview')
    const childPaths = v2!.children!.map(c => c.path)
    for (const p of ['overview', 'dashboard', 'security', 'users', 'roles', 'contents', 'orders', 'verifications', 'pages',
      'announcements', 'feedback', 'ratings', 'courses', 'boards', 'activities', 'audit-logs', 'ai', 'access-policy',
      'settings/payment']) {
      expect(childPaths).toContain(p)
    }
  })

  it('登录页是顶层独立路由（不在后台壳内），匿名守卫的落点', () => {
    const session = routes.find(r => r.path === '/v2/session')
    expect(session).toBeDefined()
    expect(session!.name).toBe('V2Session')
    expect(session!.meta?.hidden).toBe(true)
    // /v2 children 里不应再出现 session（登录页不是后台内的一页）
    const v2 = routes.find(r => r.path === '/v2')!
    expect(v2.children!.map(c => c.path)).not.toContain('session')
  })

  it('不得再出现任何 V1 路由家族', () => {
    const v1Prefixes = ['/content', '/users', '/business', '/page-builder', '/mini-program',
      '/settings', '/data', '/share-config', '/dashboard']
    for (const r of routes) {
      for (const prefix of v1Prefixes) {
        expect(r.path.startsWith(prefix)).toBe(false)
      }
    }
  })

  it('应包含 404 兜底路由', () => {
    const notFound = routes.find(r => r.path === '/:pathMatch(.*)*')
    expect(notFound).toBeDefined()
    expect(notFound!.name).toBe('NotFound')
  })

  it('router 应已注册 beforeEach 守卫', () => {
    expect(mockRouter.beforeEach).toHaveBeenCalled()
  })

  it('router 应是导出的默认路由对象', () => {
    expect(router).toBe(mockRouter)
  })

  describe('路由守卫逻辑（V2 会话门）', () => {
    let guard: (to: any, from: any, next: any) => void

    beforeEach(() => {
      guard = mockRouter.beforeEach.mock.calls[0][0]
    })

    it('V2 会话页永远放行（否则没令牌的人连登录页都进不去）', () => {
      mockV2Session.has = false
      const next = vi.fn()
      guard({ path: '/v2/session' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('没有 V2 会话访问业务页应回 V2 会话页', () => {
      mockV2Session.has = false
      const next = vi.fn()
      guard({ path: '/v2/users', name: 'V2Users' }, {}, next)
      expect(next).toHaveBeenCalledWith('/v2/session')
    })

    it('没有 V2 会话访问根路径也应回 V2 会话页', () => {
      mockV2Session.has = false
      const next = vi.fn()
      guard({ path: '/' }, {}, next)
      expect(next).toHaveBeenCalledWith('/v2/session')
    })

    it('有 V2 会话应放行业务页', () => {
      mockV2Session.has = true
      const next = vi.fn()
      guard({ path: '/v2/audit-logs', name: 'V2AuditLogs' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('角色授权不再由前端复判：有会话就放行（服务端 401/403 裁决）', () => {
      mockV2Session.has = true
      const next = vi.fn()
      guard({ path: '/v2/users', meta: {} }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })
  })
})
