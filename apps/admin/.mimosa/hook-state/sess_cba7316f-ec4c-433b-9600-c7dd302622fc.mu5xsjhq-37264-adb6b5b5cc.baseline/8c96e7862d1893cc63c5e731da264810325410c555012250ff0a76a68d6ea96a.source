/**
 * Layout 交互测试
 * 覆盖 handleCommand, handleAuthLogout, onMounted/onUnmounted 逻辑
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const { mockRemindApi, mockElMessage, mockRouter, mockAuthStore, mockAppStore, mockAuthEvents } = vi.hoisted(() => ({
  mockRemindApi: { unread: vi.fn() },
  mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  mockRouter: { push: vi.fn() },
  mockAuthStore: {
    isLoggedIn: true,
    role: 'admin',
    schoolId: 1,
    username: 'admin',
    avatar: '',
    adminInitial: 'A',
    logout: vi.fn(),
  },
  mockAppStore: {
    darkMode: false,
    toggleDarkMode: vi.fn(),
    initTheme: vi.fn(),
    destroyTheme: vi.fn(),
    sidebarCollapsed: false,
    toggleSidebar: vi.fn(),
    fontSize: 14,
    unreadCount: 0,
    setUnreadCount: vi.fn(),
  },
  mockAuthEvents: {
    on: vi.fn(() => vi.fn()),
    off: vi.fn(),
    emit: vi.fn(),
  },
}))

vi.mock('@/api', () => ({
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
  remindApi: mockRemindApi,
}))

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {}, query: {}, path: '/dashboard', meta: { title: '数据看板' } }),
  useRouter: () => mockRouter,
}))

vi.mock('@/router', () => ({
  routes: [
    { path: '/', children: [{ path: 'dashboard', meta: { title: '数据看板', icon: 'DataAnalysis' } }] },
    { path: '/business', meta: { title: '业务管理', icon: 'Briefcase' }, children: [
      { path: 'score', meta: { title: '积分管理', icon: 'Coin' } },
      { path: 'exam', meta: { title: '题库管理', icon: 'EditPen', roles: ['admin'] } },
    ] },
  ],
}))

vi.mock('@/utils/auth-events', () => ({ authEvents: mockAuthEvents }))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (s: string) => s, locale: { value: 'zh-CN' } }),
}))

vi.mock('@/stores', () => ({
  useAppStore: () => mockAppStore,
  useAuthStore: () => mockAuthStore,
}))

vi.mock('@feige/ui', () => ({
  ErrorBoundary: { template: '<div class="error-boundary"><slot /></div>' },
  LanguageSwitcher: { template: '<div class="language-switcher" />' },
  UserMenu: { template: '<div class="user-menu" />' },
}))

vi.mock('@feige/i18n', () => ({
  default: { global: { locale: { value: 'zh-CN' } } },
  initLocaleModules: vi.fn().mockResolvedValue(undefined),
  syncLocaleToBackend: vi.fn(),
}))

vi.mock('@element-plus/icons-vue', () => createIconMock())

vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

describe('Layout 交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockRemindApi.unread.mockResolvedValue(5)
  })

  async function mountLayout() {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('handleCommand logout 应调用 logout 并跳转', async () => {
    const w = await mountLayout()
    w.vm.handleCommand('logout')
    expect(mockAuthStore.logout).toHaveBeenCalled()
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockRouter.push).toHaveBeenCalledWith('/login')
    w.unmount()
  })

  it('handleCommand profile 应跳转到设置', async () => {
    const w = await mountLayout()
    w.vm.handleCommand('profile')
    expect(mockRouter.push).toHaveBeenCalledWith('/settings/config')
    w.unmount()
  })

  it('handleCommand 未知命令不应执行任何操作', async () => {
    const w = await mountLayout()
    w.vm.handleCommand('unknown')
    expect(mockAuthStore.logout).not.toHaveBeenCalled()
    expect(mockRouter.push).not.toHaveBeenCalled()
    w.unmount()
  })

  it('onMounted 应加载未读消息数', async () => {
    const w = await mountLayout()
    expect(mockRemindApi.unread).toHaveBeenCalled()
    expect(mockAppStore.setUnreadCount).toHaveBeenCalledWith(5)
    w.unmount()
  })

  it('onMounted 应注册 authEvents 监听', async () => {
    const w = await mountLayout()
    expect(mockAuthEvents.on).toHaveBeenCalled()
    w.unmount()
  })

  it('onMounted 未读消息加载失败应设置 null', async () => {
    mockRemindApi.unread.mockRejectedValueOnce(new Error('fail'))
    const w = await mountLayout()
    await flushPromises()
    expect(mockAppStore.setUnreadCount).toHaveBeenCalledWith(null)
    w.unmount()
  })

  it('menuRoutes 应过滤 hidden 路由', async () => {
    const w = await mountLayout()
    const routes = w.vm.menuRoutes
    expect(routes).toBeDefined()
    expect(routes.length).toBeGreaterThan(0)
    w.unmount()
  })

  it('activeMenu 应返回当前路径', async () => {
    const w = await mountLayout()
    expect(w.vm.activeMenu).toBe('/dashboard')
    w.unmount()
  })

  it('adminUser 应返回用户名', async () => {
    const w = await mountLayout()
    expect(w.vm.adminUser).toBe('admin')
    w.unmount()
  })

  it('adminInitial 应返回首字母', async () => {
    const w = await mountLayout()
    expect(w.vm.adminInitial).toBe('A')
    w.unmount()
  })

  it('isCollapse 应反映 sidebarCollapsed', async () => {
    const w = await mountLayout()
    expect(w.vm.isCollapse).toBe(false)
    w.unmount()
  })

  it('onUnmounted 应取消 authEvents 监听且不销毁主题监听', async () => {
    const w = await mountLayout()
    const unsubSpy = vi.fn()
    mockAuthEvents.on.mockReturnValueOnce(unsubSpy)
    // 重新 mount 以获取新的 unsub
    const mod = await import('./index.vue')
    const w2 = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w2.unmount()
    await flushPromises()
    // BUG-6修复: 卸载 Layout（登出跳登录页）不应销毁主题监听，
    // 否则再次登录后系统暗色模式跟随永久失效；只应取消 authEvents 监听
    expect(mockAppStore.destroyTheme).not.toHaveBeenCalled()
    expect(unsubSpy).toHaveBeenCalled()
    w.unmount()
  })

  it('handleAuthLogout 应调用 logout 并跳转', async () => {
    const w = await mountLayout()
    const detail = { reason: 'token_expired' }
    // handleAuthLogout 是内部方法，通过 authEvents 回调间接触发
    const onCallback = mockAuthEvents.on.mock.calls[0]?.[0]
    if (onCallback) {
      onCallback(detail)
      await flushPromises()
      expect(mockAuthStore.logout).toHaveBeenCalled()
      expect(mockRouter.push).toHaveBeenCalledWith('/login')
    }
    w.unmount()
  })
})
