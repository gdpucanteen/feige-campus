/**
 * Admin App Store 单元测试
 * 覆盖: sidebarCollapsed/toggleSidebar, unreadCount/setUnreadCount
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { useAppStore } from './app'

describe('Admin App Store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
  })

  it('初始状态 sidebarCollapsed 应为 false', () => {
    const store = useAppStore()
    expect(store.sidebarCollapsed).toBe(false)
  })

  it('初始状态 unreadCount 应为 0', () => {
    const store = useAppStore()
    expect(store.unreadCount).toBe(0)
  })

  it('toggleSidebar 应切换折叠状态', () => {
    const store = useAppStore()
    expect(store.sidebarCollapsed).toBe(false)
    store.toggleSidebar()
    expect(store.sidebarCollapsed).toBe(true)
    store.toggleSidebar()
    expect(store.sidebarCollapsed).toBe(false)
  })

  it('setUnreadCount 应设置未读消息数', () => {
    const store = useAppStore()
    store.setUnreadCount(5)
    expect(store.unreadCount).toBe(5)
  })

  it('setUnreadCount(null) 应清除未读消息数', () => {
    const store = useAppStore()
    store.setUnreadCount(10)
    expect(store.unreadCount).toBe(10)
    store.setUnreadCount(null)
    expect(store.unreadCount).toBeNull()
  })

  // ============ Theme (暗色模式) ============
  describe('Theme 暗色模式', () => {
    it('初始 themePreference 应为 auto', () => {
      const store = useAppStore()
      expect(store.themePreference).toBe('auto')
    })

    it('初始 isDark 应为 false', () => {
      const store = useAppStore()
      expect(store.isDark).toBe(false)
    })

    it('initTheme 时 auto 模式应跟随系统', () => {
      const store = useAppStore()
      // Mock matchMedia 返回非暗色
      const mockMatchMedia = vi.fn().mockReturnValue({
        matches: false,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      })
      vi.stubGlobal('matchMedia', mockMatchMedia)

      store.initTheme()
      expect(store.isDark).toBe(false)

      // 模拟系统暗色
      mockMatchMedia.mockReturnValue({
        matches: true,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      })
      store.initTheme()
      expect(store.isDark).toBe(true)

      vi.unstubAllGlobals()
    })

    it('setThemePreference(dark) 应强制暗色模式', () => {
      const store = useAppStore()
      vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({
        matches: false,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      }))

      store.setThemePreference('dark')
      expect(store.themePreference).toBe('dark')
      expect(store.isDark).toBe(true)
      expect(localStorage.getItem('admin_theme_pref')).toBe('dark')

      vi.unstubAllGlobals()
    })

    it('setThemePreference(light) 应强制亮色模式', () => {
      const store = useAppStore()
      store.setThemePreference('light')
      expect(store.themePreference).toBe('light')
      expect(store.isDark).toBe(false)
      expect(localStorage.getItem('admin_theme_pref')).toBe('light')
    })

    it('toggleDarkMode 应循环 auto -> dark -> light -> auto', () => {
      const store = useAppStore()
      vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({
        matches: false,
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
      }))

      store.setThemePreference('auto')
      store.toggleDarkMode()
      expect(store.themePreference).toBe('dark')

      store.toggleDarkMode()
      expect(store.themePreference).toBe('light')

      store.toggleDarkMode()
      expect(store.themePreference).toBe('auto')

      vi.unstubAllGlobals()
    })

    it('destroyTheme 应移除 matchMedia 监听器', () => {
      const store = useAppStore()
      const removeSpy = vi.fn()
      vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({
        matches: false,
        addEventListener: vi.fn(),
        removeEventListener: removeSpy,
      }))

      store.initTheme()
      store.destroyTheme()
      expect(removeSpy).toHaveBeenCalled()

      vi.unstubAllGlobals()
    })

    it('initTheme 多次调用不应叠加监听器', () => {
      const store = useAppStore()
      const addSpy = vi.fn()
      const removeSpy = vi.fn()
      vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({
        matches: false,
        addEventListener: addSpy,
        removeEventListener: removeSpy,
      }))

      store.initTheme()
      store.initTheme()
      store.initTheme()

      // 每次 init 应先移除旧的再注册新的
      expect(addSpy).toHaveBeenCalledTimes(3)
      expect(removeSpy).toHaveBeenCalledTimes(2)

      vi.unstubAllGlobals()
    })
  })
})
