/**
 * Layout 基础挂载测试
 * 深度交互测试见 layout-interactions.spec.ts
 * 这里仅验证组件可挂载、关键 DOM 存在、App.vue 暴露全局方法
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

vi.mock('@/api', () => ({
  ossApi: { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') },
  remindApi: { unread: vi.fn().mockResolvedValue(0) },
}))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }, ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: {}, query: {}, path: '/dashboard', meta: { title: '数据看板' } }), useRouter: () => ({ push: vi.fn() }), createRouter: vi.fn(() => ({ beforeEach: vi.fn() })), createWebHistory: vi.fn(), RouterView: { template: '<div class="router-view" />' } }))
vi.mock('@/router', () => ({ routes: [{ path: '/', children: [{ path: 'dashboard', meta: { title: '数据看板', icon: 'DataAnalysis' } }] }] }))
vi.mock('@/utils/auth-events', () => ({ authEvents: { on: vi.fn(() => vi.fn()), off: vi.fn(), emit: vi.fn() } }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s, locale: { value: 'zh-CN' } }) }))
vi.mock('@/stores', () => ({ useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn(), destroyTheme: vi.fn(), sidebarCollapsed: false, toggleSidebar: vi.fn(), fontSize: 14, unreadCount: 0, setUnreadCount: vi.fn() }), useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, username: 'admin', avatar: '', adminInitial: 'A', logout: vi.fn() }) }))
vi.mock('@feige/ui', () => ({ ErrorBoundary: { template: '<div class="error-boundary"><slot /></div>' }, LanguageSwitcher: { template: '<div class="language-switcher" />' }, UserMenu: { template: '<div class="user-menu" />' } }))
vi.mock('@feige/i18n', () => ({ default: { global: { locale: { value: 'zh-CN' } } }, initLocaleModules: vi.fn().mockResolvedValue({ initialized: true }), syncLocaleToBackend: vi.fn() }))
vi.mock('element-plus/es/locale/lang/zh-cn', () => ({ default: { name: 'zh-cn' } }))
vi.mock('element-plus/es/locale/lang/zh-tw', () => ({ default: { name: 'zh-tw' } }))
vi.mock('element-plus/es/locale/lang/en', () => ({ default: { name: 'en' } }))
vi.mock('element-plus/es/locale/lang/ja', () => ({ default: { name: 'ja' } }))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({ default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) }, init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) }))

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
    // 验证未读消息 API 被调用
    const { remindApi } = await import('@/api')
    expect(remindApi.unread).toHaveBeenCalled()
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
