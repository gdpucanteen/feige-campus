/**
 * Layout 基础挂载测试（V2-only）
 * 深度交互测试见 layout-interactions.spec.ts
 * 这里仅验证组件可挂载、关键 DOM 存在、App.vue 暴露全局方法
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'
import * as authApi from '@/v2/api/auth'

vi.mock('@/v2/api/auth', () => ({
  me: vi.fn().mockResolvedValue({ nickname: 'admin' }),
  logout: vi.fn().mockResolvedValue(undefined),
  // V72 RBAC / V69 校区切换器：Layout 挂载依赖的其余 auth 出口按"不调用"打桩
  myPermissions: vi.fn().mockResolvedValue({ source: 'BUILTIN', keys: [] }),
  switchSchool: vi.fn(),
}))
vi.mock('@/v2/api/admin', () => ({
  // 校区列表只在切换器首次展开时拉取（lazy）；挂载测试桩为空集
  listCampuses: vi.fn().mockResolvedValue({ items: [] }),
  getApprovalSummary: vi.fn().mockResolvedValue({ pendingCount: 0 }),
}))
vi.mock('@/v2/shared/permissions', () => ({
  usePermissions: () => ({
    keys: { value: new Set<string>() },
    source: { value: null },
    loaded: { value: false },
    has: () => true,
    reloadPermissions: () => Promise.resolve(),
    resetPermissions: vi.fn(),
  }),
  reloadPermissions: () => Promise.resolve(),
  resetPermissions: vi.fn(),
}))
vi.mock('@/v2/api/session', () => ({
  createSessionTokenStore: () => ({ clear: vi.fn(), saveTokens: vi.fn(), getAccessToken: vi.fn(() => null), getRefreshToken: vi.fn(() => null) }),
  V2_SESSION_PATH: '/v2/session',
}))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }, ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {}, path: '/v2/users', meta: { title: '用户管理' } }), useRouter: () => ({ push: vi.fn() }), createRouter: vi.fn(() => ({ beforeEach: vi.fn() })), createWebHistory: vi.fn(), RouterView: { template: '<div class="router-view" />' } }))
vi.mock('@/router', () => ({ routes: [{ path: '/v2', meta: { title: '管理功能', icon: 'Connection' }, children: [{ path: 'users', meta: { title: '用户管理', icon: 'UserFilled' } }] }] }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s, te: () => false, locale: { value: 'zh-CN' } }) }))
vi.mock('@/stores', () => ({ useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn(), destroyTheme: vi.fn(), sidebarCollapsed: false, toggleSidebar: vi.fn(), fontSize: 14, unreadCount: 0, setUnreadCount: vi.fn() }) }))
vi.mock('@feige/ui', () => ({ ErrorBoundary: { template: '<div class="error-boundary"><slot /></div>' }, LanguageSwitcher: { template: '<div class="language-switcher" />' } }))
vi.mock('@feige/i18n', () => ({ default: { global: { locale: { value: 'zh-CN' } } }, initLocaleModules: vi.fn().mockResolvedValue({ initialized: true }), syncLocaleToBackend: vi.fn() }))
vi.mock('element-plus/es/locale/lang/zh-cn', () => ({ default: { name: 'zh-cn' } }))
vi.mock('element-plus/es/locale/lang/zh-tw', () => ({ default: { name: 'zh-tw' } }))
vi.mock('element-plus/es/locale/lang/en', () => ({ default: { name: 'en' } }))
vi.mock('element-plus/es/locale/lang/ja', () => ({ default: { name: 'ja' } }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

describe('Layout 组件挂载测试', () => {
  beforeEach(() => vi.clearAllMocks())

  it('layout/index 应成功挂载并渲染侧边栏和顶栏', async () => {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 验证关键 DOM 结构存在
    expect(w.find('.layout-container').exists()).toBe(true)
    expect(w.find('.layout-sider').exists()).toBe(true)
    expect(w.find('.layout-header').exists()).toBe(true)
    // V1 未读消息铃铛已随 V1 清除删除，顶栏不应再出现 badge
    expect(w.find('.header-icon-btn').exists()).toBe(false)
    // 挂载必须真实拉取身份（不是"打了桩就算过"）：me({skipCache:true}) 是顶栏展示
    // 与切校器可见性的唯一事实源，参数写错会让缓存命中陈旧身份。
    expect(authApi.me).toHaveBeenCalledWith({ skipCache: true })
    w.unmount()
  })
})

describe('App.vue 组件挂载测试', () => {
  beforeEach(() => vi.clearAllMocks())

  it('App 应成功挂载', async () => {
    const mod = await import('../App.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm).toBeDefined()
    w.unmount()
  })

  it('App 应暴露 __toggleDarkMode 全局方法', async () => {
    const mod = await import('../App.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect((window as any).__toggleDarkMode).toBeDefined()
    expect(typeof (window as any).__toggleDarkMode).toBe('function')
    w.unmount()
  })
})
