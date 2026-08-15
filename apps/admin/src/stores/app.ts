import { defineStore } from 'pinia'
import { ref } from 'vue'

/**
 * P2: 暗色模式偏好类型
 * auto = 跟随系统, light = 强制亮色, dark = 强制暗色
 */
type ThemePreference = 'auto' | 'light' | 'dark'

/**
 * 应用全局状态管理
 * 侧边栏折叠、未读消息数、暗色模式等
 */
export const useAppStore = defineStore('app', () => {
  const sidebarCollapsed = ref(false)
  const unreadCount = ref<number | null>(0)

  // ===== P2: 暗色模式状态同步 =====
  const themePreference = ref<ThemePreference>(
    (localStorage.getItem('admin_theme_pref') as ThemePreference) || 'auto'
  )
  const isDark = ref(false)

  /** 应用暗色模式到 DOM */
  function applyDarkMode(dark: boolean) {
    isDark.value = dark
    const html = document.documentElement
    if (dark) {
      html.classList.add('dark')
    } else {
      html.classList.remove('dark')
    }
  }

  /** 初始化暗色模式（从存储恢复 + 监听系统变化） */
  // P1修复: 将 handleMediaChange 和 mediaQuery 提升到 store 作用域，
  // 防止 initTheme() 多次调用时叠加注册监听器，并提供 destroyTheme 移除监听
  let _mediaQuery: MediaQueryList | null = null
  let _handleMediaChange: ((e: MediaQueryListEvent) => void) | null = null

  function initTheme() {
    const pref = themePreference.value
    if (pref === 'dark') {
      applyDarkMode(true)
    } else if (pref === 'light') {
      applyDarkMode(false)
    } else {
      // auto: 跟随系统
      applyDarkMode(window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false)
    }

    // P1修复: 先移除旧监听，再注册新监听，防止多次调用叠加
    if (_mediaQuery && _handleMediaChange) {
      _mediaQuery.removeEventListener('change', _handleMediaChange)
    }

    _mediaQuery = window.matchMedia?.('(prefers-color-scheme: dark)') ?? null
    _handleMediaChange = (e: MediaQueryListEvent) => {
      if (themePreference.value === 'auto') {
        applyDarkMode(e.matches)
      }
    }

    // 监听系统暗色模式变化（仅 auto 模式生效）
    _mediaQuery?.addEventListener('change', _handleMediaChange)
  }

  /** P1修复: 移除 matchMedia 监听器，防止内存泄漏 */
  function destroyTheme() {
    if (_mediaQuery && _handleMediaChange) {
      _mediaQuery.removeEventListener('change', _handleMediaChange)
      _mediaQuery = null
      _handleMediaChange = null
    }
  }

  /** 设置暗色模式偏好 */
  function setThemePreference(pref: ThemePreference) {
    themePreference.value = pref
    localStorage.setItem('admin_theme_pref', pref)
    if (pref === 'dark') {
      applyDarkMode(true)
    } else if (pref === 'light') {
      applyDarkMode(false)
    } else {
      applyDarkMode(window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false)
    }
  }

  /** 切换暗色模式（auto -> dark -> light -> auto 循环） */
  function toggleDarkMode() {
    if (themePreference.value === 'auto') setThemePreference('dark')
    else if (themePreference.value === 'dark') setThemePreference('light')
    else setThemePreference('auto')
  }

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
  }

  function setUnreadCount(count: number | null) {
    unreadCount.value = count
  }

  return {
    sidebarCollapsed,
    unreadCount,
    isDark,
    themePreference,
    toggleSidebar,
    setUnreadCount,
    initTheme,
    setThemePreference,
    toggleDarkMode,
    destroyTheme,
  }
})
