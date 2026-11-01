/**
 * Layout 交互测试（V2-only）
 * 覆盖 handleCommand、signOut、onMounted 身份加载逻辑
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

const { mockV2Auth, mockV2Session, mockElMessage, mockRouter, mockAppStore } = vi.hoisted(() => ({
  mockV2Auth: {
    me: vi.fn(),
    logout: vi.fn(),
  },
  mockV2Session: {
    store: { clear: vi.fn(), saveTokens: vi.fn(), getAccessToken: vi.fn(() => null), getRefreshToken: vi.fn(() => null) },
    V2_SESSION_PATH: '/v2/session',
  },
  mockElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  mockRouter: { push: vi.fn() },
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
}))

vi.mock('@/v2/api/auth', () => ({
  me: mockV2Auth.me,
  logout: mockV2Auth.logout,
  // 右上角校区切换器（V69）：单测不触发下拉，桩到"不调用"即可
  switchSchool: vi.fn(),
}))

vi.mock('@/v2/api/admin', () => ({
  // 校区列表只在切换器首次展开时拉取（lazy）；默认桩为空集
  listCampuses: vi.fn().mockResolvedValue({ items: [] }),
  getApprovalSummary: vi.fn().mockResolvedValue({ pendingCount: 0 }),
}))

// V72 RBAC：Layout 挂载会拉有效权限点；单测按"未加载=全部可见"的降级口径打桩。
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
  createSessionTokenStore: () => mockV2Session.store,
  V2_SESSION_PATH: mockV2Session.V2_SESSION_PATH,
}))

vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {}, query: {}, path: '/v2/users', meta: { title: '用户管理' } }),
  useRouter: () => mockRouter,
}))

vi.mock('@/router', () => ({
  routes: [
    { path: '/', redirect: '/v2', meta: { hidden: true } },
    { path: '/v2', meta: { title: '管理功能', icon: 'Connection' }, children: [
      { path: 'session', meta: { title: '会话/登录', icon: 'Key' } },
      { path: 'users', meta: { title: '用户管理', icon: 'UserFilled' } },
    ] },
  ],
}))

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (s: string) => s, te: () => false, locale: { value: 'zh-CN' } }),
  createI18n: () => ({ global: { locale: { value: 'zh-CN' } } }),
}))

vi.mock('@/stores', () => ({
  useAppStore: () => mockAppStore,
}))

vi.mock('@feige/ui', () => ({
  ErrorBoundary: { template: '<div class="error-boundary"><slot /></div>' },
  LanguageSwitcher: { template: '<div class="language-switcher" />' },
}))

vi.mock('@element-plus/icons-vue', () => createIconMock())

describe('Layout 交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockV2Auth.me.mockResolvedValue({ nickname: 'admin' })
  })

  async function mountLayout() {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  it('handleCommand logout 应撤销 V2 会话、清本地令牌并回会话页', async () => {
    mockV2Auth.logout.mockResolvedValue(undefined)
    const w = await mountLayout()
    w.vm.handleCommand('logout')
    await flushPromises()
    expect(mockV2Auth.logout).toHaveBeenCalledWith({ scope: 'CURRENT_SESSION' })
    expect(mockV2Session.store.clear).toHaveBeenCalled()
    expect(mockRouter.push).toHaveBeenCalledWith('/v2/session')
    w.unmount()
  })

  it('服务端撤销失败也必须清本地令牌并回会话页', async () => {
    mockV2Auth.logout.mockRejectedValueOnce(new Error('network'))
    const w = await mountLayout()
    w.vm.handleCommand('logout')
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockV2Session.store.clear).toHaveBeenCalled()
    expect(mockRouter.push).toHaveBeenCalledWith('/v2/session')
    w.unmount()
  })

  it('handleCommand profile 应跳转到 V2 会话页', async () => {
    const w = await mountLayout()
    w.vm.handleCommand('profile')
    expect(mockRouter.push).toHaveBeenCalledWith('/v2/session')
    w.unmount()
  })

  it('handleCommand 未知命令不应执行任何操作', async () => {
    const w = await mountLayout()
    w.vm.handleCommand('unknown')
    expect(mockV2Auth.logout).not.toHaveBeenCalled()
    expect(mockRouter.push).not.toHaveBeenCalled()
    w.unmount()
  })

  it('onMounted 应通过 me() 加载身份并展示昵称', async () => {
    const w = await mountLayout()
    expect(mockV2Auth.me).toHaveBeenCalled()
    expect(w.vm.adminUser).toBe('admin')
    expect(w.vm.adminInitial).toBe('A')
    w.unmount()
  })

  it('me() 失败不应拦路，只回退默认文案', async () => {
    mockV2Auth.me.mockRejectedValueOnce(new Error('401'))
    const w = await mountLayout()
    await flushPromises()
    expect(w.vm.adminUser).toBe('admin.administrator')
    w.unmount()
  })

  it('侧边栏按业务模块分组渲染（menu.ts 为唯一菜单事实源）', async () => {
    const w = await mountLayout()
    // ElSubMenu 测试桩不渲染 #title 插槽，因此断言各组的叶子菜单文案都进了 DOM
    const html = w.html()
    expect(html).toContain('运营概况')
    expect(html).toContain('内容审核')
    expect(html).toContain('跑腿工作台')
    expect(html).toContain('商品审核')
    expect(html).toContain('页面装修编辑器')
    expect(html).toContain('支付渠道配置')
    w.unmount()
  })

  it('activeMenu 应返回当前路径', async () => {
    const w = await mountLayout()
    expect(w.vm.activeMenu).toBe('/v2/users')
    w.unmount()
  })

  it('isCollapse 应反映 sidebarCollapsed', async () => {
    const w = await mountLayout()
    expect(w.vm.isCollapse).toBe(false)
    w.unmount()
  })

  it('卸载 Layout 不销毁主题监听（BUG-6 回归防护）', async () => {
    const w = await mountLayout()
    w.unmount()
    await flushPromises()
    expect(mockAppStore.destroyTheme).not.toHaveBeenCalled()
  })
})
