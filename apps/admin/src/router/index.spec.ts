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
  // V72：权限守卫的动态 import 会把 api/auth→api/client→session 链拉进来，
  // client 模块初始化要 createSessionTokenStore——mock 必须补齐，否则守卫的
  // 权限层永远加载失败（fail-open 虽不炸页面，但权限复判分支就测不到了）。
  createSessionTokenStore: () => ({
    getAccessToken: () => null,
    saveTokens: vi.fn(),
    clear: vi.fn(),
  }),
}))

// 权限模块 mock：守卫动态 import 的是这份，三个用例各自覆盖其返回值。
const mockPermModule = {
  reloadPermissions: vi.fn(() => Promise.resolve()),
  resetPermissions: vi.fn(),
  usePermissions: vi.fn(() => ({
    keys: { value: new Set<string>() },
    source: { value: null },
    loaded: { value: false },
    has: () => true,
    reloadPermissions: mockPermModule_reload,
    resetPermissions: mockPermModule_reset,
  })),
}
function mockPermModule_reload(force = false) { return mockPermModule.reloadPermissions(force) }
function mockPermModule_reset() { return mockPermModule.resetPermissions() }
vi.mock('@/v2/shared/permissions', () => mockPermModule)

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
import { allMenuLeaves } from '../layout/menu'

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

    it('有 V2 会话应放行业务页（权限层尚未加载时 fail-open，服务端 403 兜底）', async () => {
      mockV2Session.has = true
      const next = vi.fn()
      await guard({ path: '/v2/audit-logs', name: 'V2AuditLogs' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('V72 权限复判：有会话但未持有该页权限键 → 重定向到运营概况', async () => {
      mockV2Session.has = true
      mockPermModule.usePermissions.mockReturnValue({
        keys: { value: new Set(['overview.read']) },
        source: { value: 'BUILTIN' },
        loaded: { value: true },
        has: (key: string | undefined) => key === undefined || key === 'overview.read',
        reloadPermissions: mockPermModule.reloadPermissions,
        resetPermissions: mockPermModule.resetPermissions,
      } as never)
      const next = vi.fn()
      await guard({ path: '/v2/users', name: 'V2Users' }, {}, next)
      expect(next).toHaveBeenCalledWith('/v2/overview')
      // 有权限的页面照常放行
      const nextOk = vi.fn()
      await guard({ path: '/v2/overview', name: 'V2Overview' }, {}, nextOk)
      expect(nextOk).toHaveBeenCalledWith()
    })

    it('V72 概况自身也无权（MODERATOR：只有 forum.*）：落点不许是自指向的 /v2/overview → /v2/overview', async () => {
      mockV2Session.has = true
      // 内置角色 MODERATOR 的有效键集（AdminPermissionCatalog.MODERATOR_KEYS）：四枚 forum.*，
      // 不含 overview.read ⇒ 守卫旧写法会把 /v2/overview 重定向到 /v2/overview（prod 无熔断，卡死）。
      const forumKeys = new Set(['forum.contents', 'forum.reports', 'forum.topics', 'forum.boards'])
      mockPermModule.usePermissions.mockReturnValue({
        keys: { value: forumKeys },
        source: { value: 'BUILTIN' },
        loaded: { value: true },
        has: (key: string | undefined) => key === undefined || forumKeys.has(key),
        reloadPermissions: mockPermModule.reloadPermissions,
        resetPermissions: mockPermModule.resetPermissions,
      } as never)

      // 无权页 → 概况（这一段照旧）
      const nextUsers = vi.fn()
      await guard({ path: '/v2/users', name: 'V2Users' }, {}, nextUsers)
      expect(nextUsers).toHaveBeenCalledWith('/v2/overview')

      // 概况（登录页的固定落点）→ 该账号第一个有权限的菜单叶子，且绝不等于自己
      const nextOverview = vi.fn()
      await guard({ path: '/v2/overview', name: 'V2Overview' }, {}, nextOverview)
      expect(nextOverview).toHaveBeenCalledWith('/v2/contents')
      const redirectTarget = nextOverview.mock.calls[0][0]
      expect(redirectTarget, '概况无权时仍重定向到概况 = 自指向死循环').not.toBe('/v2/overview')
      // 落点必须是该账号真持有权限的菜单叶子（下一跳守卫会放行，因此不成环）
      const landingLeaf = allMenuLeaves().find(leaf => leaf.path === redirectTarget)
      expect(landingLeaf?.permission, `落点 ${redirectTarget} 不是菜单叶子`).toBeDefined()
      expect(forumKeys.has(landingLeaf!.permission!), '落点这一页该账号根本无权').toBe(true)
      const nextLanding = vi.fn()
      await guard({ path: redirectTarget }, {}, nextLanding)
      expect(nextLanding).toHaveBeenCalledWith()
    })

    it('V72 一枚菜单权限键都没有：不重定向、放行概况（服务端拦截器才是裁决者）', async () => {
      mockV2Session.has = true
      mockPermModule.usePermissions.mockReturnValue({
        keys: { value: new Set<string>() },
        source: { value: 'BUILTIN' },
        loaded: { value: true },
        has: (key: string | undefined) => key === undefined,
        reloadPermissions: mockPermModule.reloadPermissions,
        resetPermissions: mockPermModule.resetPermissions,
      } as never)
      const next = vi.fn()
      await guard({ path: '/v2/overview', name: 'V2Overview' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('V72 持有 overview.read 的账号（PLATFORM_ADMIN 等）仍落 /v2/overview', async () => {
      mockV2Session.has = true
      const keys = new Set(['overview.read', 'forum.contents'])
      mockPermModule.usePermissions.mockReturnValue({
        keys: { value: keys },
        source: { value: 'BUILTIN' },
        loaded: { value: true },
        has: (key: string | undefined) => key === undefined || keys.has(key),
        reloadPermissions: mockPermModule.reloadPermissions,
        resetPermissions: mockPermModule.resetPermissions,
      } as never)
      const next = vi.fn()
      await guard({ path: '/v2/overview', name: 'V2Overview' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('V72 权限层加载失败仍放行（fail-open，与 store 同一口径）', async () => {
      mockV2Session.has = true
      mockPermModule.reloadPermissions.mockRejectedValueOnce(new Error('boom'))
      const next = vi.fn()
      await guard({ path: '/v2/users', name: 'V2Users' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })
  })
})
