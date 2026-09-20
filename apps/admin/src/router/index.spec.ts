import { describe, it, expect, vi, beforeEach } from 'vitest'

// 禁用 clearMocks 以保留模块加载期间的 mock 调用记录（router.beforeEach 在 import 时执行）
vi.setConfig({ clearMocks: false, restoreMocks: false, mockReset: false })

// 使用 vi.hoisted 提升 mock 变量
const { mockRouter, mockAuthStore, mockV2Session } = vi.hoisted(() => {
  const router = {
    beforeEach: vi.fn(),
    push: vi.fn(),
  }
  const authStore = {
    isLoggedIn: false,
    role: '' as string | undefined,
    schoolId: 0,
  }
  // V2 是独立会话域：守卫要问的是"有没有 v2_access_token"，不是 V1 的 isLoggedIn
  const v2Session = { has: false }
  return { mockRouter: router, mockAuthStore: authStore, mockV2Session: v2Session }
})

vi.mock('@/v2/api/session', () => ({ hasV2SessionToken: () => mockV2Session.has }))

vi.mock('vue-router', () => ({
  createRouter: vi.fn(() => mockRouter),
  createWebHistory: vi.fn(),
}))

vi.mock('@/stores', () => ({
  useAuthStore: () => mockAuthStore,
}))

// Mock lazy imports to prevent actual file loading
vi.mock('@/layout/index.vue', () => ({ default: { name: 'Layout' } }))
vi.mock('@/views/login/index.vue', () => ({ default: { name: 'Login' } }))
vi.mock('@/views/dashboard/index.vue', () => ({ default: { name: 'Dashboard' } }))
vi.mock('@/views/content/index.vue', () => ({ default: { name: 'ContentIndex' } }))
vi.mock('@/views/content/review.vue', () => ({ default: { name: 'ContentReview' } }))
vi.mock('@/views/content/plates.vue', () => ({ default: { name: 'Plates' } }))
vi.mock('@/views/content/reports.vue', () => ({ default: { name: 'Reports' } }))
vi.mock('@/views/content/comments.vue', () => ({ default: { name: 'Comments' } }))
vi.mock('@/views/content/sensitive-words.vue', () => ({ default: { name: 'SensitiveWords' } }))
vi.mock('@/views/users/index.vue', () => ({ default: { name: 'UserList' } }))
vi.mock('@/views/users/roles.vue', () => ({ default: { name: 'Roles' } }))
vi.mock('@/views/users/verification-review.vue', () => ({ default: { name: 'VerificationReview' } }))
vi.mock('@/views/user/badges.vue', () => ({ default: { name: 'Badges' } }))
vi.mock('@/views/business/errand.vue', () => ({ default: { name: 'Errand' } }))
vi.mock('@/views/business/secondhand.vue', () => ({ default: { name: 'Secondhand' } }))
vi.mock('@/views/business/party.vue', () => ({ default: { name: 'Party' } }))
vi.mock('@/views/business/lottery.vue', () => ({ default: { name: 'Lottery' } }))
vi.mock('@/views/business/rating.vue', () => ({ default: { name: 'Rating' } }))
vi.mock('@/views/business/reward.vue', () => ({ default: { name: 'Reward' } }))
vi.mock('@/views/business/task-order.vue', () => ({ default: { name: 'TaskOrder' } }))
vi.mock('@/views/business/payment.vue', () => ({ default: { name: 'Payment' } }))
vi.mock('@/views/business/signup.vue', () => ({ default: { name: 'Signup' } }))
vi.mock('@/views/business/rider.vue', () => ({ default: { name: 'Rider' } }))
vi.mock('@/views/business/clock-in.vue', () => ({ default: { name: 'ClockIn' } }))
vi.mock('@/views/business/seven-day.vue', () => ({ default: { name: 'SevenDay' } }))
vi.mock('@/views/business/ai.vue', () => ({ default: { name: 'AI' } }))
vi.mock('@/views/business/course.vue', () => ({ default: { name: 'Course' } }))
vi.mock('@/views/business/score.vue', () => ({ default: { name: 'Score' } }))
vi.mock('@/views/business/wallet.vue', () => ({ default: { name: 'Wallet' } }))
vi.mock('@/views/business/activity.vue', () => ({ default: { name: 'Activity' } }))
vi.mock('@/views/business/invite-lottery.vue', () => ({ default: { name: 'InviteLottery' } }))
vi.mock('@/views/business/ad-manage.vue', () => ({ default: { name: 'AdManage' } }))
vi.mock('@/views/business/exam.vue', () => ({ default: { name: 'Exam' } }))
vi.mock('@/views/business/block.vue', () => ({ default: { name: 'Block' } }))
vi.mock('@/views/business/vip.vue', () => ({ default: { name: 'Vip' } }))
vi.mock('@/views/business/infocard.vue', () => ({ default: { name: 'InfoCard' } }))
vi.mock('@/views/page-builder/list.vue', () => ({ default: { name: 'PageBuilderList' } }))
vi.mock('@/views/page-builder/editor.vue', () => ({ default: { name: 'PageBuilderEditor' } }))
vi.mock('@/views/mini-program/settings.vue', () => ({ default: { name: 'MiniAppSettings' } }))
vi.mock('@/views/mini-program/decoration.vue', () => ({ default: { name: 'MiniAppDecoration' } }))
vi.mock('@/views/mini-program/pay-config.vue', () => ({ default: { name: 'PayConfig' } }))
vi.mock('@/views/settings/config.vue', () => ({ default: { name: 'SystemConfig' } }))
vi.mock('@/views/settings/operation-config.vue', () => ({ default: { name: 'OperationConfig' } }))
vi.mock('@/views/settings/schools.vue', () => ({ default: { name: 'SchoolManage' } }))
vi.mock('@/views/settings/announcements.vue', () => ({ default: { name: 'AnnouncementManage' } }))
vi.mock('@/views/settings/logs.vue', () => ({ default: { name: 'LogManage' } }))
vi.mock('@/views/data/analysis.vue', () => ({ default: { name: 'DataAnalysis' } }))
vi.mock('@/views/data/monitor.vue', () => ({ default: { name: 'SystemMonitor' } }))
vi.mock('@/views/share-config/index.vue', () => ({ default: { name: 'ShareConfig' } }))
vi.mock('@/views/error/404.vue', () => ({ default: { name: 'NotFound' } }))

import { routes, default as router } from './index'

describe('router', () => {
  it('应导出 routes 数组', () => {
    expect(routes).toBeDefined()
    expect(Array.isArray(routes)).toBe(true)
    expect(routes.length).toBeGreaterThan(0)
  })

  it('应包含 /login 路由', () => {
    const loginRoute = routes.find(r => r.path === '/login')
    expect(loginRoute).toBeDefined()
    expect(loginRoute!.name).toBe('Login')
  })

  it('应包含根路由重定向到 /dashboard', () => {
    const root = routes.find(r => r.path === '/')
    expect(root).toBeDefined()
    expect(root!.redirect).toBe('/dashboard')
  })

  it('应包含 /content 路由及其子路由', () => {
    const content = routes.find(r => r.path === '/content')
    expect(content).toBeDefined()
    const childPaths = content!.children!.map(c => c.path)
    expect(childPaths).toContain('list')
    expect(childPaths).toContain('review')
    expect(childPaths).toContain('plates')
  })

  it('应包含 /business 路由及其所有子路由', () => {
    const business = routes.find(r => r.path === '/business')
    expect(business).toBeDefined()
    expect(business!.children!.length).toBeGreaterThanOrEqual(20)
  })

  it('应包含 /page-builder 路由', () => {
    const pb = routes.find(r => r.path === '/page-builder')
    expect(pb).toBeDefined()
    expect(pb!.redirect).toBe('/page-builder/list')
  })

  it('应包含 /mini-program 路由', () => {
    const mp = routes.find(r => r.path === '/mini-program')
    expect(mp).toBeDefined()
    expect(mp!.children!.length).toBe(3)
  })

  it('应包含 /settings 路由', () => {
    const settings = routes.find(r => r.path === '/settings')
    expect(settings).toBeDefined()
    expect(settings!.children!.length).toBe(6)
  })

  it('应包含 /data 路由', () => {
    const data = routes.find(r => r.path === '/data')
    expect(data).toBeDefined()
    expect(data!.children!.length).toBe(2)
  })

  it('应包含 /share-config 路由', () => {
    const sc = routes.find(r => r.path === '/share-config')
    expect(sc).toBeDefined()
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

  describe('路由守卫逻辑', () => {
    let guard: (to: any, from: any, next: any) => void

    beforeEach(() => {
      guard = mockRouter.beforeEach.mock.calls[0][0]
    })

    it('访问 /login 应直接放行', () => {
      mockAuthStore.isLoggedIn = false
      const next = vi.fn()
      guard({ path: '/login' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('未登录访问非 /login 应跳转登录页', () => {
      mockAuthStore.isLoggedIn = false
      const next = vi.fn()
      guard({ path: '/dashboard' }, {}, next)
      expect(next).toHaveBeenCalledWith('/login')
    })

    it('已登录无角色要求应放行', () => {
      mockAuthStore.isLoggedIn = true
      mockAuthStore.role = 'admin'
      const next = vi.fn()
      guard({ path: '/dashboard', meta: {} }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('已登录但角色不匹配应跳转 dashboard', () => {
      mockAuthStore.isLoggedIn = true
      mockAuthStore.role = 'user'
      const next = vi.fn()
      guard({ path: '/settings/config', meta: { roles: ['admin'] } }, {}, next)
      expect(next).toHaveBeenCalledWith('/dashboard')
    })

    it('已登录且角色匹配应放行', () => {
      mockAuthStore.isLoggedIn = true
      mockAuthStore.role = 'admin'
      const next = vi.fn()
      guard({ path: '/settings/config', meta: { roles: ['admin'] } }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('schoolId 不匹配应跳转 dashboard', () => {
      mockAuthStore.isLoggedIn = true
      mockAuthStore.role = 'admin'
      mockAuthStore.schoolId = 1
      const next = vi.fn()
      guard({ path: '/some-page', meta: { schoolId: 2 } }, {}, next)
      expect(next).toHaveBeenCalledWith('/dashboard')
    })

    it('schoolId 匹配应放行', () => {
      mockAuthStore.isLoggedIn = true
      mockAuthStore.role = 'admin'
      mockAuthStore.schoolId = 1
      const next = vi.fn()
      guard({ path: '/some-page', meta: { schoolId: 1 } }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    /*
     * 浏览器复验（2026-09-21）抓到的那条：守卫原来只认 V1 登录态，
     * 结果 /v2/session 自己也被弹回 /login —— 12 个 V2 页面在真实浏览器里一个都打不开，
     * 而单测直接 mount 组件，永远照不到这一层。
     */
    it('V2 登录页在两侧都没会话时也必须进得去', () => {
      mockAuthStore.isLoggedIn = false
      mockV2Session.has = false
      const next = vi.fn()
      guard({ path: '/v2/session' }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('V2 业务页没有 V2 会话时回 V2 登录页，而不是 V1 的 /login', () => {
      mockAuthStore.isLoggedIn = false
      mockV2Session.has = false
      const next = vi.fn()
      guard({ path: '/v2/users', name: 'V2Users' }, {}, next)
      expect(next).toHaveBeenCalledWith('/v2/session')
    })

    it('V2 会话有效就放行，哪怕 V1 未登录（两个会话域互不接管）', () => {
      mockAuthStore.isLoggedIn = false
      mockAuthStore.role = undefined
      mockV2Session.has = true
      const next = vi.fn()
      guard({ path: '/v2/audit-logs', name: 'V2AuditLogs', meta: { roles: ['admin'] } }, {}, next)
      expect(next).toHaveBeenCalledWith()
    })

    it('反面对照：V1 路由依旧要 V1 登录态，V2 令牌不算数', () => {
      mockAuthStore.isLoggedIn = false
      mockV2Session.has = true
      const next = vi.fn()
      guard({ path: '/dashboard' }, {}, next)
      expect(next).toHaveBeenCalledWith('/login')
    })
  })
})
